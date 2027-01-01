package dev.eloadoa.core.proxy;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.eloadoa.core.api.*;
import dev.eloadoa.core.protocol.Wire;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;
import java.io.IOException;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static dev.eloadoa.core.proxy.CoreStore.require;

public final class EloadoaCoreProxy {
    private static final MinecraftChannelIdentifier CHANNEL=MinecraftChannelIdentifier.from(Wire.CHANNEL);
    private static final MinecraftChannelIdentifier WAIT_CHANNEL=MinecraftChannelIdentifier.from(WaitWire.CHANNEL);
    private final ProxyServer proxy;
    private final Logger log;
    private final Path folder;
    private final Object lock=new Object();
    private final MessageGate gate=new MessageGate(()->System.nanoTime()/1_000_000L);
    private final MuteChecks mutes=new MuteChecks(()->System.nanoTime()/1_000_000L);
    private final Map<UUID,Long> mutations=new HashMap<>(),chatTimes=new HashMap<>();
    private CoreConfig config;
    private CoreStore store;
    private SocialService social;
    private volatile boolean ready;
    private volatile MaintenanceWaiting waiting;
    /** A crash loses at most this much activity. */
    private static final long SAVE_SECONDS=5;
    private static final int SAVE_WARNINGS=60;
    private volatile int failedSaves;
    @Inject public EloadoaCoreProxy(ProxyServer proxy,Logger logger,@DataDirectory Path folder){this.proxy=proxy;this.log=logger;this.folder=folder;}
    @Subscribe public void initialize(ProxyInitializeEvent event){
        // Register even if data loading fails so clients cannot pass messages through this channel.
        proxy.getChannelRegistrar().register(CHANNEL,WAIT_CHANNEL);
        try{
            config=CoreConfig.read(folder);
            store=new CoreStore(folder.resolve("profiles.properties"),Clock.systemUTC(),config.friendLimit(),config.xpPerMinute(),config.dailyCap(),e->log.error("Core data save failed",e));
            social=new SocialService(store,Clock.systemUTC(),config.inviteSeconds(),config.partyLimit());
        }catch(IOException|RuntimeException e){log.error("EloadoaCore could not initialize; existing data left intact",e);return;}
        register("friend",List.of("friends","efriend"));register("party",List.of("eparty"));
        register("pchat",List.of("partychat"));register("networkprofile",List.of("nprofile"));
        if(config.waitingEnabled()){
            var smp=proxy.getServer(config.waitingSmp());
            var lobby=proxy.getServer(config.waitingLobby());
            if(smp.isPresent()&&lobby.isPresent()&&!smp.get().equals(lobby.get())&&config.allowed(smp.get().getServerInfo().getName())){
                try{waiting=new MaintenanceWaiting(proxy,this,log,smp.get(),lobby.get());}
                catch(RuntimeException e){log.warn("Maintenance waiting unavailable; existing server routing unchanged.",e);}
            }else log.warn("Maintenance waiting disabled: check maintenance-wait.smp/lobby and enabled-servers in config.properties.");
        }
        ready=true;
        proxy.getScheduler().buildTask(this,gate::prune).repeat(1,TimeUnit.MINUTES).schedule();
        proxy.getScheduler().buildTask(this,this::save).repeat(SAVE_SECONDS,TimeUnit.SECONDS).schedule();
        log.info("EloadoaCore 0.2.0 enabled: {} profiles; enabled backends {}",store.size(),config.servers());
    }
    private void register(String name,List<String> aliases){
        var manager=proxy.getCommandManager();
        if(manager.hasCommand(name)){log.warn("Command /{} already exists; use /ec{}",name,name);name="ec"+name;}
        if(manager.hasCommand(name)){log.warn("Core command /{} cannot be registered without overwriting an existing command.",name);return;}
        List<String> available=aliases.stream().filter(a->!manager.hasCommand(a)).toList();
        String canonical=name.startsWith("ec")?name.substring(2):name;
        manager.register(manager.metaBuilder(name).aliases(available.toArray(String[]::new)).plugin(this).build(),new CoreCommand(canonical));
    }
    /** Runs on a scheduler thread, without the plugin lock. */
    private void save(){
        if(!ready)return;
        try{
            if(store.save()&&failedSaves>0){failedSaves=0;log.info("Core data saved again. Nothing was lost.");}
        }catch(IOException e){
            // Once, then about every five minutes.
            if(failedSaves++%SAVE_WARNINGS==0)log.error("Core data save failed. Recent activity is kept in memory and saving is retried every "+SAVE_SECONDS+" seconds.",e);
        }
    }
    @Subscribe public void shutdown(ProxyShutdownEvent event){
        boolean loaded;synchronized(lock){loaded=ready;ready=false;}
        if(loaded)try{store.flush();}
            catch(IOException e){log.error("Core data save failed while stopping. Activity since the last save is lost.",e);}
        if(waiting!=null)waiting.close();
    }
    @Subscribe public void kicked(KickedFromServerEvent event){if(ready&&waiting!=null)waiting.kicked(event);}
    private boolean onAllowed(Player p){return ready&&p.getCurrentServer().map(s->config.allowed(s.getServerInfo().getName())).orElse(false);}
    private boolean canUse(Player p){return onAllowed(p)&&p.getPermissionValue("eloadoa.core.use")!=Tristate.FALSE;}
    private boolean online(UUID id){return proxy.getPlayer(id).filter(this::canUse).isPresent();}
    private UUID id(Player p){return p.getUniqueId();}
    private void ensure(Player p){require(ready,"Network Core is unavailable.");require(canUse(p),"Core is unavailable on this server or you do not have access.");store.register(id(p),p.getUsername());}
    @Subscribe public void connected(ServerPostConnectEvent event){
        if(!ready)return;
        if(waiting!=null)waiting.connected(event.getPlayer());
        synchronized(lock){
            if(!ready)return;
            Player p=event.getPlayer();
            try{
                if(canUse(p)){store.register(id(p),p.getUsername());shield(id(p));}
                else{social.disconnected(id(p));store.seen(id(p));}
            }catch(CoreStore.Denied e){log.warn("Core could not update connected player {}",p.getUsername());}
        }
    }
    @Subscribe public void disconnected(DisconnectEvent event){
        if(!ready)return;
        if(waiting!=null)waiting.disconnected(event.getPlayer());
        synchronized(lock){
            if(!ready)return;
            UUID id=id(event.getPlayer());
            // A refused duplicate login also ends in this event while the real player stays online.
            if(proxy.getPlayer(id).filter(current->current!=event.getPlayer()).isPresent())return;
            mutes.drop(id);social.disconnected(id);mutations.remove(id);chatTimes.remove(id);
            try{store.seen(id);}catch(CoreStore.Denied e){log.warn("Could not save last seen for {}",id);}
        }
    }
    @Subscribe public void message(PluginMessageEvent event){
        if(WAIT_CHANNEL.equals(event.getIdentifier())){
            // Consume client and backend traffic on this private channel; only a correlated reply
            // from the authenticated registered verification connection may affect a waiting ticket.
            event.setResult(PluginMessageEvent.ForwardResult.handled());
            if(ready&&waiting!=null&&event.getSource() instanceof ServerConnection connection&&event.getTarget() instanceof Player p)
                waiting.waitReply(connection,p,event.getData());
            return;
        }
        if(!CHANNEL.equals(event.getIdentifier()))return;
        // Consume both directions first. Clients never get to impersonate the proxy or backend.
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if(!ready||!(event.getSource() instanceof ServerConnection connection)||!(event.getTarget() instanceof Player p))return;
        if(!connection.getPlayer().getUniqueId().equals(id(p)))return;
        if(!config.allowed(connection.getServerInfo().getName()))return;
        synchronized(lock){
            if(!canUse(p)||p.getCurrentServer().filter(connection::equals).isEmpty())return;
            try{
                if(Wire.isMuteReply(event.getData())){muteAnswer(p,connection,Wire.readMuteReply(event.getData()));return;}
                Wire.Request request=Wire.readRequest(event.getData());
                if(!gate.allow(id(p),request))return;
                if(request.kind()!=Wire.Kind.PROFILE&&p.getPermissionValue("eloadoa.core.earn") == Tristate.FALSE)return;
                store.register(id(p),p.getUsername());
                switch(request.kind()){
                    case PROFILE -> {
                        shield(id(p));
                        connection.sendPluginMessage(CHANNEL,Wire.response(new Wire.Response(request.nonce(),social.snapshot(id(p),this::online))));
                    }
                    case ACTIVE -> {
                        CoreStore.Activity a=store.active(id(p));
                        if(a.newLevel()>a.oldLevel())send(p,"Network level "+a.newLevel()+" reached!",NamedTextColor.GREEN);
                    }
                    case KILL -> store.combat(id(p),true);
                    case DEATH -> store.combat(id(p),false);
                }
            }catch(IOException e){/* malformed or incompatible payload: intentionally no relay or response */}
            catch(CoreStore.Denied e){send(p,e.getMessage(),NamedTextColor.RED);}
            catch(RuntimeException e){log.error("Core message handling failed",e);}
        }
    }
    private static Component prefix(){return Component.text("ELOADOA",NamedTextColor.GOLD).append(Component.text(" » ",NamedTextColor.DARK_GRAY));}
    private static void send(Player p,String text,NamedTextColor color){p.sendMessage(prefix().append(Component.text(text,color)));}
    private static void msg(Player p,String text){send(p,text,NamedTextColor.GRAY);}
    private void notify(UUID u,String text){proxy.getPlayer(u).filter(this::canUse).ifPresent(p->msg(p,text));}
    private void partyNotify(SocialService.Party party,String text){party.members().forEach(u->notify(u,text));}
    /** Tells the player's server who may not hurt them. Repeated with every profile request, so a lost message does not last. */
    private void shield(UUID u){
        proxy.getPlayer(u).flatMap(Player::getCurrentServer).filter(s->config.allowed(s.getServerInfo().getName())).ifPresent(s->
            s.sendPluginMessage(CHANNEL,Wire.partyShield(new Wire.PartyShield(u,social.party(u).filter(g->!g.friendlyFire()).map(SocialService.Party::id)))));
    }
    private static String fire(SocialService.Party g){return "Friendly fire: "+(g.friendlyFire()?"on. Party members can hurt each other.":"off. Party members are protected from each other.");}
    private String name(UUID u){return store.find(u).map(CoreStore.Profile::name).orElse("Unknown");}
    private static void need(String[] a,int n,String usage){require(a.length==n,"Usage: "+usage);}
    private UUID target(String input){
        Player p=proxy.getPlayer(input).filter(this::canUse).orElseThrow(()->new CoreStore.Denied("That player must be online on an enabled server."));
        ensure(p);return id(p);
    }
    private UUID requestedTarget(String input,List<UUID> candidates){
        List<UUID> matches=candidates.stream().filter(u->name(u).equalsIgnoreCase(input)||u.toString().equalsIgnoreCase(input)).toList();
        require(matches.size()==1,"Choose a named player from your pending invitations or party.");return matches.getFirst();
    }
    private void throttle(Player p,Map<UUID,Long> times,long min){
        long now=System.nanoTime()/1_000_000L;Long before=times.get(id(p));
        require(before==null||now-before>=min,"Slow down a little.");times.put(id(p),now);
    }
    private final class CoreCommand implements SimpleCommand {
        private final String command;
        CoreCommand(String command){this.command=command;}
        @Override public void execute(Invocation invocation){
            if(!(invocation.source() instanceof Player p)){invocation.source().sendMessage(Component.text("This command is player-only."));return;}
            synchronized(lock){
                try{
                    ensure(p);String[] a=invocation.arguments();
                    switch(command){case "friend"->friend(p,a);case "party"->party(p,a);case "pchat"->chat(p,String.join(" ",a));case "networkprofile"->profile(p,a);default->{}}
                }catch(CoreStore.Denied e){send(p,e.getMessage(),NamedTextColor.RED);}
                catch(RuntimeException e){log.error("Core command failed",e);send(p,"Network Core error. Contact staff.",NamedTextColor.RED);}
            }
        }
        @Override public List<String> suggest(Invocation invocation){
            if(!(invocation.source() instanceof Player p)||!canUse(p))return List.of();
            synchronized(lock){
                String[] args=invocation.arguments();
                List<String> options=new ArrayList<>();
                if(args.length==0)return List.of();
                if(args.length==1){
                    switch(command){
                        case "friend"->options.addAll(List.of("add","accept","deny","remove","list","requests","privacy","help"));
                        case "party"->options.addAll(List.of("invite","accept","deny","requests","list","leave","kick","promote","disband","rally","follow","friendlyfire","chat","help"));
                        case "networkprofile"->proxy.getAllPlayers().stream().filter(EloadoaCoreProxy.this::canUse).map(Player::getUsername).forEach(options::add);
                        default->{}
                    }
                }else if(args.length==2&&store.find(id(p)).isPresent()){
                    String a=args[0].toLowerCase(Locale.ROOT);
                    if(a.equals("add")||a.equals("invite"))proxy.getAllPlayers().stream().filter(q->canUse(q)&&!id(q).equals(id(p))).map(Player::getUsername).forEach(options::add);
                    if(command.equals("friend")&&Set.of("accept","deny").contains(a))social.requests(id(p)).stream().map(EloadoaCoreProxy.this::name).forEach(options::add);
                    if(command.equals("friend")&&a.equals("remove"))store.profile(id(p)).friends().stream().map(EloadoaCoreProxy.this::name).forEach(options::add);
                    if(command.equals("party")&&Set.of("accept","deny").contains(a))social.partyInviters(id(p)).stream().map(EloadoaCoreProxy.this::name).forEach(options::add);
                    if(command.equals("party")&&Set.of("kick","promote").contains(a))social.party(id(p)).ifPresent(g->g.members().stream().filter(u->!u.equals(id(p))).map(EloadoaCoreProxy.this::name).forEach(options::add));
                    if(command.equals("party")&&a.equals("disband"))options.add("confirm");
                    if(command.equals("party")&&Set.of("friendlyfire","ff").contains(a))options.addAll(List.of("on","off"));
                }
                String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
                return options.stream().filter(x->x.toLowerCase(Locale.ROOT).startsWith(prefix)).distinct().sorted(String.CASE_INSENSITIVE_ORDER).limit(50).toList();
            }
        }
    }
    private void friend(Player p,String[] a){
        UUID me=id(p);String action=a.length==0?"list":a[0].toLowerCase(Locale.ROOT);
        if(Set.of("add","accept","deny","remove","privacy").contains(action))throttle(p,mutations,800);
        switch(action){
            case "help"->msg(p,"/friend add|accept|deny|remove <player> • /friend list • /friend requests • /friend privacy");
            case "list"->{
                var contacts=social.snapshot(me,this::online).friends();
                msg(p,"Friends ("+contacts.size()+"/"+store.friendLimit()+")");
                for(var friend:contacts)send(p,(friend.online()?"● ":"○ ")+friend.name(),friend.online()?NamedTextColor.GREEN:NamedTextColor.GRAY);
                if(contacts.isEmpty())msg(p,"Use /friend add <online player> to send a request.");
            }
            case "requests"->{var list=social.requests(me);msg(p,list.isEmpty()?"No pending friend requests.":"Friend requests: "+String.join(", ",list.stream().map(this::name).toList()));}
            case "add"->{need(a,2,"/friend add <online player>");UUID other=target(a[1]);social.friendRequest(me,other);msg(p,"Friend request sent to "+name(other));notify(other,p.getUsername()+" sent a friend request. /friend accept "+p.getUsername());}
            case "accept"->{need(a,2,"/friend accept <player>");UUID other=requestedTarget(a[1],social.requests(me));social.acceptFriend(me,other);send(p,"You are now friends with "+name(other)+"!",NamedTextColor.GREEN);notify(other,p.getUsername()+" accepted your friend request.");}
            case "deny"->{need(a,2,"/friend deny <player>");UUID other=requestedTarget(a[1],social.requests(me));social.declineFriend(me,other);msg(p,"Friend request declined.");}
            case "remove"->{need(a,2,"/friend remove <player>");UUID other=requestedTarget(a[1],List.copyOf(store.profile(me).friends()));social.removeFriend(me,other);msg(p,"Removed "+name(other)+".");}
            case "privacy"->{need(a,1,"/friend privacy");msg(p,"Incoming friend requests: "+(social.togglePrivacy(me)?"enabled":"disabled"));}
            default->msg(p,"Unknown action. /friend help");
        }
    }
    private void party(Player p,String[] a){
        UUID me=id(p);String action=a.length==0?"list":a[0].toLowerCase(Locale.ROOT);
        if(Set.of("invite","accept","deny","leave","kick","promote","disband","rally","follow").contains(action)||a.length>1&&Set.of("friendlyfire","ff").contains(action))throttle(p,mutations,800);
        switch(action){
            case "help"->msg(p,"/party invite|accept|deny|kick|promote <player> • /party list|requests|leave|rally|follow • /party friendlyfire [on|off] • /party disband confirm • /pchat <message>");
            case "list"->{
                var group=social.party(me);
                if(group.isEmpty()){msg(p,"No party. Use /party invite <online player>.");return;}
                var g=group.get();msg(p,"Party ("+g.members().size()+"/"+config.partyLimit()+")");
                for(UUID u:g.members())send(p,(g.leader().equals(u)?"★ ":"• ")+name(u)+(online(u)?"":" (offline)"),g.leader().equals(u)?NamedTextColor.GOLD:NamedTextColor.GRAY);
                msg(p,fire(g));
            }
            case "requests"->{var list=social.partyInviters(me);msg(p,list.isEmpty()?"No pending party invites.":"Party invites from: "+String.join(", ",list.stream().map(this::name).toList()));}
            case "invite"->{need(a,2,"/party invite <online player>");UUID other=target(a[1]);social.invite(me,other);msg(p,"Party invite sent to "+name(other));notify(other,p.getUsername()+" invited you to a party. /party accept "+p.getUsername());}
            case "accept"->{need(a,2,"/party accept <leader>");UUID leader=requestedTarget(a[1],social.partyInviters(me));var g=social.acceptParty(me,leader);g.members().forEach(this::shield);partyNotify(g,p.getUsername()+" joined the party.");if(g.friendlyFire())send(p,"Friendly fire is on in this party. Members can hurt each other.",NamedTextColor.RED);}
            case "deny"->{need(a,2,"/party deny <leader>");social.declineParty(me,requestedTarget(a[1],social.partyInviters(me)));msg(p,"Party invitation declined.");}
            case "leave"->{need(a,1,"/party leave");social.leave(me).ifPresent(g->partyNotify(g,p.getUsername()+" left the party. Leader: "+name(g.leader())));shield(me);msg(p,"You left the party.");}
            case "kick"->{need(a,2,"/party kick <member>");var old=group(me);UUID other=requestedTarget(a[1],old.members());var g=social.kick(me,other);shield(other);notify(other,"You were removed from the party.");partyNotify(g,name(other)+" was removed.");}
            case "promote"->{need(a,2,"/party promote <member>");var g=social.transfer(me,requestedTarget(a[1],group(me).members()));partyNotify(g,name(g.leader())+" is now the party leader.");}
            case "disband"->{need(a,2,"/party disband confirm");require(a[1].equalsIgnoreCase("confirm"),"Use /party disband confirm.");var g=social.disband(me);g.members().forEach(this::shield);partyNotify(g,"The party was disbanded.");}
            case "friendlyfire","ff"->{
                if(a.length==1){msg(p,fire(group(me)));return;}
                need(a,2,"/party friendlyfire [on|off]");boolean on=a[1].equalsIgnoreCase("on");require(on||a[1].equalsIgnoreCase("off"),"Usage: /party friendlyfire [on|off]");
                var g=social.friendlyFire(me,on);g.members().forEach(this::shield);
                for(UUID u:g.members())proxy.getPlayer(u).filter(this::canUse).ifPresent(q->send(q,"Friendly fire is now "+(on?"on. Party members can hurt each other.":"off. Party members are protected from each other."),on?NamedTextColor.RED:NamedTextColor.GREEN));
            }
            case "rally"->{need(a,1,"/party rally");var g=group(me);require(g.leader().equals(me),"Only the party leader can rally.");String server=p.getCurrentServer().orElseThrow().getServerInfo().getName();partyNotify(g,"Party rally at "+server+". Use /party follow to join the leader's server.");}
            case "follow"->{
                need(a,1,"/party follow");require(p.getPermissionValue("eloadoa.core.party.follow")!=Tristate.FALSE&&p.getPermissionValue("velocity.command.server")!=Tristate.FALSE,"You cannot switch servers.");var g=group(me);require(!g.leader().equals(me),"You are the party leader.");
                Player leader=proxy.getPlayer(g.leader()).filter(this::canUse).orElseThrow(()->new CoreStore.Denied("Your leader is unavailable."));
                RegisteredServer server=leader.getCurrentServer().orElseThrow().getServer();
                require(config.allowed(server.getServerInfo().getName()),"That server is not enabled for Core.");
                require(p.getCurrentServer().map(s->!s.getServerInfo().getName().equals(server.getServerInfo().getName())).orElse(true),"You are already on your leader's server.");
                msg(p,"Connecting to "+server.getServerInfo().getName()+"...");
                p.createConnectionRequest(server).connect().whenComplete((result,error)->{
                    if(error!=null||result==null||!result.isSuccessful())send(p,"Could not join your leader's server.",NamedTextColor.RED);
                    else msg(p,"Joined your leader's server.");
                });
            }
            case "chat"->chat(p,String.join(" ",Arrays.copyOfRange(a,1,a.length)));
            default->msg(p,"Unknown action. /party help");
        }
    }
    private SocialService.Party group(UUID member){return social.party(member).orElseThrow(()->new CoreStore.Denied("You are not in a party."));}
    private void chat(Player p,String input){
        require(p.getPermissionValue("eloadoa.core.party.chat")!=Tristate.FALSE,"Party chat is disabled for you.");
        String text=input.strip();require(!text.isEmpty()&&text.length()<=250&&text.codePoints().noneMatch(Character::isISOControl),"Usage: /pchat <1-250 characters>");
        var group=group(id(p));throttle(p,chatTimes,1000);
        // EssentialsX mutes exist only on the player's Paper server, so hold the message until it answers.
        ServerConnection connection=p.getCurrentServer().orElseThrow(()->new CoreStore.Denied(MUTE_UNKNOWN));
        MuteChecks.Pending check=mutes.open(id(p),connection,group.id(),text);
        if(!connection.sendPluginMessage(CHANNEL,Wire.muteQuery(new Wire.MuteQuery(check.nonce(),check.player())))){
            mutes.cancel(check);throw new CoreStore.Denied(MUTE_UNKNOWN);
        }
        proxy.getScheduler().buildTask(this,()->{
            synchronized(lock){if(mutes.cancel(check)&&ready)send(p,MUTE_UNKNOWN,NamedTextColor.RED);}
        }).delay(MuteChecks.TIMEOUT_MS,TimeUnit.MILLISECONDS).schedule();
    }
    private static final String MUTE_UNKNOWN="Your mute status could not be checked, so the message was not sent. Try again or contact staff.";
    /** Called with the plugin lock held, for the player's current and enabled backend connection only. */
    private void muteAnswer(Player p,ServerConnection connection,Wire.MuteReply reply){
        MuteChecks.Pending check=mutes.accept(id(p),connection,reply).orElse(null);
        if(check==null)return;
        require(reply.state()!=Wire.MuteState.MUTED,"You are muted and cannot use party chat.");
        require(reply.state()==Wire.MuteState.CLEAR,MUTE_UNKNOWN);
        require(p.getPermissionValue("eloadoa.core.party.chat")!=Tristate.FALSE,"Party chat is disabled for you.");
        var group=group(id(p));require(group.id().equals(check.party()),"You changed party, so the message was not sent.");
        Component line=Component.text("PARTY",NamedTextColor.LIGHT_PURPLE).append(Component.text(" » ",NamedTextColor.DARK_GRAY))
            .append(Component.text(p.getUsername()+": ",NamedTextColor.GOLD)).append(Component.text(check.text(),NamedTextColor.WHITE));
        for(UUID u:group.members())proxy.getPlayer(u).filter(this::canUse).ifPresent(q->q.sendMessage(line));
    }
    private void profile(Player p,String[] a){
        require(a.length<=1,"Usage: /networkprofile [player]");
        CoreStore.Profile profile;
        if(a.length==0||a[0].equalsIgnoreCase(p.getUsername()))profile=store.profile(id(p));
        else{
            var online=proxy.getPlayer(a[0]).filter(this::canUse);
            if(online.isPresent()){ensure(online.get());profile=store.profile(id(online.get()));}
            else profile=store.byName(a[0]).orElseThrow(()->new CoreStore.Denied("Network player not found or name ambiguous."));
        }
        msg(p,profile.name()+" • Level "+Progression.level(profile.xp())+" • "+profile.xp()+" XP");
        msg(p,"Active play: "+profile.minutes()+" minutes | Kills: "+profile.kills()+" | Deaths: "+profile.deaths());
        if(profile.id().equals(id(p)))msg(p,"Today's XP: "+store.earnedToday(id(p))+"/"+store.dailyCap()+" | /profile for your Paper dashboard");
    }
}
