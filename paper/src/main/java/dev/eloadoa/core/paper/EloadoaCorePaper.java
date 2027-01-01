package dev.eloadoa.core.paper;

import dev.eloadoa.core.api.*;
import dev.eloadoa.core.protocol.Wire;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import java.io.IOException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class EloadoaCorePaper extends JavaPlugin implements Listener,PluginMessageListener,CommandExecutor {
    private static final String USE="eloadoa.core.use",EARN="eloadoa.core.earn";
    private static final TextColor GOLD=TextColor.color(0xE9B75B),PURPLE=TextColor.color(0xB18DF4);
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("MMM d, uuuu",Locale.US).withZone(ZoneId.of("America/New_York"));
    private static long now(){return System.nanoTime()/1_000_000L;}
    private final ProfileCache cache=new ProfileCache(EloadoaCorePaper::now);
    private final ActiveSampler sampler=new ActiveSampler();
    private final PartyShield shield=new PartyShield();
    private Set<String> survivalWorlds=Set.of();
    private boolean statsEnabled;
    private Runnable unregisterPlaceholders;
    private ForemanContext foreman;
    private boolean guildHook;
    private MarketMenu market;
    private Maintenance maintenance;
    private SleepManager sleep;
    /** Read-only main-thread snapshot for the optional signed Discord bridge. */
    public String maintenanceStatus(){return maintenance==null?"null":maintenance.snapshot();}
    private FileConfiguration settings;
    /** Bukkit would load an unreadable config.yml as empty; settings come from the checked copy instead. */
    @Override public FileConfiguration getConfig(){return settings!=null?settings:super.getConfig();}
    @Override public void onEnable(){
        SafeConfig.Loaded checked=SafeConfig.load(this);settings=checked.settings();
        // First, so no later failure can leave a locked server open.
        maintenance=new Maintenance(this,checked.problem());
        // Mute questions from the proxy are answered in every mode.
        getServer().getMessenger().registerOutgoingPluginChannel(this,Wire.CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this,Wire.CHANNEL,this);
        for(String name:List.of("profile","market","sleepstatus"))Objects.requireNonNull(getCommand(name)).setExecutor((sender,command,label,args)->{
            sender.sendMessage("This Eloadoa feature is unavailable. Contact staff.");return true;
        });
        if(!checked.valid()){
            getLogger().severe("config.yml has a mistake and was left unchanged: "+checked.problem()
                +". EloadoaCore is in safe mode: joins are closed to everyone without maintenance bypass, and profiles, market, sleep and restarts are off."
                +" Fix the file, restart, then run /maintenance off.");
            return;
        }
        optional("Profiles",this::startProfiles);
        optional("Market",()->market=new MarketMenu(this,Set.copyOf(getConfig().getStringList("market.survival-worlds")),
                this::foremanPhase,getConfig().getBoolean("market.enabled",true)));
        // Sleep is opt-in and Paper-only; never enables on unlisted worlds.
        optional("Sleep",()->{
            if(getConfig().getBoolean("sleep.enabled",false))sleep=new SleepManager(this);
            else Objects.requireNonNull(getCommand("sleepstatus")).setExecutor((sender,command,label,args)->{
                sender.sendMessage("Eloadoa Sleep is disabled.");return true;
            });
        });
        getLogger().info("EloadoaCore Paper enabled. Waiting for the Velocity Core bridge.");
    }
    /** An exception escaping onEnable makes Paper disable Core, and with it the maintenance lock. */
    private void optional(String feature,Runnable start){
        try{start.run();}
        catch(RuntimeException|LinkageError e){getLogger().log(Level.SEVERE,feature+" could not start and is unavailable. Maintenance controls keep working.",e);}
    }
    private void startProfiles(){
        survivalWorlds=Set.copyOf(getConfig().getStringList("stats.survival-worlds"));
        statsEnabled=getConfig().getBoolean("stats.enabled",true);
        getServer().getPluginManager().registerEvents(this,this);
        if(getConfig().getBoolean("party.friendly-fire-protection",true))getServer().getPluginManager().registerEvents(shield,this);
        getServer().getServicesManager().register(EloadoaCoreApi.class,cache,this,ServicePriority.Normal);
        if(getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")){
            try{unregisterPlaceholders=CorePlaceholders.install(cache,getPluginMeta().getVersion());if(unregisterPlaceholders!=null)getLogger().info("Core PlaceholderAPI expansion registered.");}
            catch(RuntimeException|LinkageError e){getLogger().log(Level.WARNING,"Core placeholders unavailable",e);}
            guildHook=getServer().getPluginManager().isPluginEnabled("EloadoaGuilds");
        }
        if(getServer().getPluginManager().isPluginEnabled("Skript")&&getConfig().getBoolean("integrations.foreman",true)){
            try{foreman=new ForemanContext(Objects.requireNonNull(getServer().getPluginManager().getPlugin("Skript")));}
            catch(RuntimeException|ReflectiveOperationException|LinkageError e){getLogger().log(Level.WARNING,"Optional Foreman display unavailable",e);}
        }
        getServer().getScheduler().runTaskTimer(this,this::sample,1200L,1200L);
        // Keep cached profile/online friend status fresh for placeholders; no disk writes for reads.
        getServer().getScheduler().runTaskTimer(this,()->Bukkit.getOnlinePlayers().forEach(this::request),60L,900L);
        Objects.requireNonNull(getCommand("profile")).setExecutor(this);
    }
    @Override public void onDisable(){
        if(sleep!=null){sleep.close();sleep=null;}
        if(maintenance!=null){maintenance.close();maintenance=null;}
        if(market!=null)market.close();
        for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu)p.closeInventory();
        if(unregisterPlaceholders!=null)unregisterPlaceholders.run();
        getServer().getServicesManager().unregisterAll(this);
        getServer().getMessenger().unregisterIncomingPluginChannel(this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this);
        cache.clear();sampler.clear();
    }
    private boolean enabled(Player p){return p.hasPermission(USE);}
    private boolean survival(Player p){return statsEnabled&&enabled(p)&&p.hasPermission(EARN)&&p.getGameMode()==GameMode.SURVIVAL&&survivalWorlds.contains(p.getWorld().getName());}
    private boolean eligible(Player p){return survival(p)&&!p.isDead()&&!p.isFlying();}
    private void mark(Player p){if(eligible(p))sampler.mark(p.getUniqueId(),now());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void move(PlayerMoveEvent e){
        if(e instanceof PlayerTeleportEvent||e.getTo()==null)return;
        Location a=e.getFrom(),b=e.getTo();
        if(a.getBlockX()!=b.getBlockX()||a.getBlockY()!=b.getBlockY()||a.getBlockZ()!=b.getBlockZ())mark(e.getPlayer());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void place(BlockPlaceEvent e){mark(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void breakBlock(BlockBreakEvent e){mark(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void interact(PlayerInteractEvent e){if(e.getClickedBlock()!=null&&e.getHand()==EquipmentSlot.HAND)mark(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void teleport(PlayerTeleportEvent e){sampler.reset(e.getPlayer().getUniqueId());}
    @EventHandler public void changedWorld(PlayerChangedWorldEvent e){sampler.reset(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void gameMode(PlayerGameModeChangeEvent e){sampler.reset(e.getPlayer().getUniqueId());}
    @EventHandler public void respawn(PlayerRespawnEvent e){sampler.reset(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void death(PlayerDeathEvent e){
        Player victim=e.getEntity();sampler.reset(victim.getUniqueId());
        if(!survival(victim))return;
        send(victim,Wire.Kind.DEATH);
        Player killer=victim.getKiller();
        if(killer!=null&&!killer.getUniqueId().equals(victim.getUniqueId())&&survival(killer)&&victim.getWorld().equals(killer.getWorld()))send(killer,Wire.Kind.KILL);
    }
    @EventHandler public void join(PlayerJoinEvent e){
        Player p=e.getPlayer();cache.reset(p.getUniqueId());sampler.reset(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(this,()->{if(p.isOnline())request(p);},40L);
    }
    @EventHandler public void quit(PlayerQuitEvent e){UUID id=e.getPlayer().getUniqueId();cache.reset(id);sampler.reset(id);}
    private void sample(){
        long time=now();for(Player p:Bukkit.getOnlinePlayers()){
            UUID id=p.getUniqueId();
            if(!eligible(p)){sampler.reset(id);continue;}
            if(sampler.sample(id,p.getWorld().getName(),time))send(p,Wire.Kind.ACTIVE);
        }
    }
    private void send(Player p,Wire.Kind kind){if(p.isOnline())p.sendPluginMessage(this,Wire.CHANNEL,Wire.request(new Wire.Request(kind,UUID.randomUUID())));}
    private void request(Player p){
        if(!p.isOnline())return;
        if(!enabled(p)){shield.set(p.getUniqueId(),Optional.empty());return;}
        UUID id=p.getUniqueId();cache.request(id).ifPresent(req->{
            p.sendPluginMessage(this,Wire.CHANNEL,Wire.request(req));
            Bukkit.getScheduler().runTaskLater(this,()->{
                if(!p.isOnline()||!cache.expire(id,req.nonce()))return;
                InventoryHolder holder=p.getOpenInventory().getTopInventory().getHolder();
                if(holder instanceof Menu m&&m.viewer.equals(id)&&cache.cachedProfile(id).isEmpty())openUnavailable(p);
            },170L);
        });
    }
    @Override public void onPluginMessageReceived(String channel,Player player,byte[] data){
        if(!Wire.CHANNEL.equals(channel)||data.length>Wire.MAX_BYTES)return;
        byte[] copy=data.clone();
        Runnable process=()->{
            if(Wire.isMuteQuery(copy)){answerMute(player,copy);return;}
            if(!player.isOnline()||!enabled(player))return;
            try{
                if(Wire.isPartyShield(copy)){
                    Wire.PartyShield s=Wire.readPartyShield(copy);
                    if(s.player().equals(player.getUniqueId()))shield.set(s.player(),s.group());
                    return;
                }
                if(!cache.accept(player.getUniqueId(),Wire.readResponse(copy)))return;
                if(player.getOpenInventory().getTopInventory().getHolder() instanceof Menu m&&m.viewer.equals(player.getUniqueId())&&m.kind==Screen.PROFILE)openProfile(player,false);
            }catch(IOException ignored){/* malformed/incompatible packet; no state change */}
        };
        if(Bukkit.isPrimaryThread())process.run();else if(isEnabled())Bukkit.getScheduler().runTask(this,process);
    }
    /** Server thread. Answers only about the player whose own connection carried the question. */
    private void answerMute(Player player,byte[] data){
        try{
            Wire.MuteQuery query=Wire.readMuteQuery(data);
            if(player.isOnline()&&query.player().equals(player.getUniqueId()))
                player.sendPluginMessage(this,Wire.CHANNEL,Wire.muteReply(new Wire.MuteReply(query.nonce(),query.player(),MuteCheck.of(query.player()))));
        }catch(IOException ignored){/* malformed packet; the proxy refuses the message when no answer arrives */}
    }
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(!(sender instanceof Player p)){sender.sendMessage("This command is player-only.");return true;}
        if(!enabled(p)){msg(p,"You do not have access to Core.");return true;}
        if(args.length!=0){msg(p,"Use /profile for your dashboard or /networkprofile <name> for public stats.");return true;}
        openProfile(p,true);return true;
    }
    private static Component text(String s,TextColor color){return Component.text(s,color).decoration(TextDecoration.ITALIC,false);}
    private static void msg(Player p,String s){p.sendMessage(text("ELOADOA",GOLD).decorate(TextDecoration.BOLD).append(text(" » ",NamedTextColor.DARK_GRAY)).append(text(s,NamedTextColor.GRAY)));}
    private enum Screen { PROFILE, FRIENDS, PARTY }
    private static final class Menu implements InventoryHolder {
        final UUID viewer;final Screen kind;final Map<Integer,Consumer<Player>> actions=new HashMap<>();
        Inventory inventory;
        Menu(UUID viewer,Screen kind){this.viewer=viewer;this.kind=kind;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private Menu menu(Player p,Screen kind,String title,int size){
        Menu m=new Menu(p.getUniqueId(),kind);m.inventory=Bukkit.createInventory(m,size,text("ELOADOA / ",GOLD).append(text(title,PURPLE).decorate(TextDecoration.BOLD)));return m;
    }
    private static ItemStack item(Material material,String title,TextColor color,List<Component> lore){
        var item=new ItemStack(material);ItemMeta meta=item.getItemMeta();
        meta.displayName(text(title,color).decorate(TextDecoration.BOLD));meta.lore(lore);item.setItemMeta(meta);return item;
    }
    private static void put(Menu m,int slot,Material material,String label,TextColor color,Consumer<Player> action,String... lore){
        m.inventory.setItem(slot,item(material,label,color,Arrays.stream(lore).map(s->text(s,NamedTextColor.GRAY)).toList()));
        if(action!=null)m.actions.put(slot,action);
    }
    private static void frame(Menu m){
        for(int i=0;i<m.inventory.getSize();i++)if(i<9||i>=m.inventory.getSize()-9||i%9==0||i%9==8)
            put(m,i,Material.GRAY_STAINED_GLASS_PANE," ",NamedTextColor.GRAY,null);
    }
    private static void prompt(Player p,String command){p.closeInventory();msg(p,command);}
    private static Component bar(NetworkProfile p){
        int filled=p.progressPercent()/5;
        return text("|".repeat(filled),NamedTextColor.GREEN).append(text("|".repeat(20-filled),NamedTextColor.DARK_GRAY)).append(text(" "+p.progressPercent()+"%",NamedTextColor.WHITE));
    }
    private void openUnavailable(Player p){
        Menu m=menu(p,Screen.PROFILE,"PROFILE",27);frame(m);
        put(m,13,Material.REDSTONE,"Profile unavailable",NamedTextColor.RED,null,"The network Core proxy has not responded.","Your existing data is not changed.");
        put(m,18,Material.ARROW,"Retry",GOLD,v->openProfile(v,true));put(m,26,Material.BARRIER,"Close",NamedTextColor.RED,Player::closeInventory);p.openInventory(m.inventory);
    }
    private void openProfile(Player p,boolean refresh){
        Optional<NetworkProfile> snapshot=cache.cachedProfile(p.getUniqueId());
        if(snapshot.isEmpty()){
            Menu m=menu(p,Screen.PROFILE,"PROFILE",27);frame(m);
            put(m,13,Material.CLOCK,"Loading profile",PURPLE,null,"Waiting for the Velocity Core bridge.");
            put(m,18,Material.ARROW,"Retry",GOLD,v->openProfile(v,true));put(m,26,Material.BARRIER,"Close",NamedTextColor.RED,Player::closeInventory);p.openInventory(m.inventory);
            if(refresh)request(p);return;
        }
        NetworkProfile v=snapshot.get();Menu m=menu(p,Screen.PROFILE,"PLAYER PROFILE",54);frame(m);
        var lore=new ArrayList<Component>();lore.add(bar(v));lore.add(text(v.xp()+" total network XP",NamedTextColor.GRAY));
        lore.add(text("Today's XP: "+v.dailyXp()+"/"+v.dailyCap(),NamedTextColor.GRAY));
        lore.add(text(v.level()==50?"Maximum network level":(Progression.threshold(v.level()+1)-v.xp())+" XP to next level",GOLD));
        m.inventory.setItem(13,item(Material.EXPERIENCE_BOTTLE,p.getName()+" • Level "+v.level(),GOLD,lore));
        put(m,20,Material.CLOCK,"Active playtime",PURPLE,null,duration(v.activeMinutes()),"Eligible active survival minutes.");
        put(m,21,Material.IRON_SWORD,"Player kills",GOLD,null,Long.toString(v.kills()),"Survival player kills on enabled backends.");
        put(m,22,Material.SKELETON_SKULL,"Deaths",NamedTextColor.RED,null,Long.toString(v.deaths()),"Survival deaths on enabled backends.");
        put(m,23,Material.PLAYER_HEAD,"Friends",PURPLE,u->openFriends(u,0),v.friends().size()+" friends",v.friends().stream().filter(NetworkProfile.Contact::online).count()+" online","Click to view.");
        put(m,24,Material.COMPASS,"Party",GOLD,this::openParty,v.party().isEmpty()?"Not in a party":v.party().size()+" party members","Click to view.");
        String guild=guild(p);if(guild!=null)put(m,29,Material.SHIELD,"Guild",PURPLE,u->prompt(u,"Use /guild to open your guild dashboard."),guild.isEmpty()?"Not in a guild":guild);
        Long materials=foreman(p);if(materials!=null)put(m,31,Material.BRICKS,"Community Foreman",NamedTextColor.GREEN,u->prompt(u,"Use /project to view the community project."),materials+" materials donated","Read-only personal contribution.");
        put(m,33,Material.BOOK,"Network member",GOLD,null,"Joined: "+DATE.format(Instant.ofEpochMilli(v.joinedAt())),"XP earned through active survival play.","Daily cap resets at midnight Eastern.");
        if(market!=null&&getConfig().getBoolean("market.enabled",true)&&p.hasPermission("eloadoa.core.market"))put(m,38,Material.GOLD_INGOT,"Market",GOLD,u->market.open(u,0),"Server buyback prices and player trades.");
        put(m,45,Material.ARROW,"Refresh",GOLD,u->openProfile(u,true));put(m,49,Material.PAPER,"Commands",PURPLE,u->prompt(u,"/friend help • /party help • /networkprofile <name>"));
        put(m,53,Material.BARRIER,"Close",NamedTextColor.RED,Player::closeInventory);
        p.openInventory(m.inventory);if(refresh)request(p);
    }
    private String guild(Player p){
        if(!guildHook)return null;
        try{return GuildContext.guild(p);}catch(RuntimeException|LinkageError e){guildHook=false;getLogger().log(Level.WARNING,"Optional guild display disabled",e);return null;}
    }
    private int foremanPhase(){
        if(foreman==null)return -1;
        try{return foreman.phase();}catch(ReflectiveOperationException|RuntimeException|LinkageError e){return -1;}
    }
    private Long foreman(Player p){
        if(foreman==null)return null;
        try{return foreman.count(p.getUniqueId());}catch(ReflectiveOperationException|RuntimeException|LinkageError e){foreman=null;getLogger().log(Level.WARNING,"Optional Foreman display disabled",e);return null;}
    }
    private static String duration(long minutes){return (minutes/60)+"h "+(minutes%60)+"m";}
    private void openFriends(Player p,int requested){
        var current=cache.cachedProfile(p.getUniqueId());if(current.isEmpty()){openProfile(p,true);return;}
        NetworkProfile v=current.get();var contacts=v.friends();int last=Math.max(0,(contacts.size()-1)/45),page=Math.clamp(requested,0,last);
        Menu m=menu(p,Screen.FRIENDS,"FRIENDS",54);
        for(int i=page*45;i<Math.min((page+1)*45,contacts.size());i++){
            var contact=contacts.get(i);put(m,i%45,contact.online()?Material.PLAYER_HEAD:Material.SKELETON_SKULL,contact.name(),contact.online()?NamedTextColor.GREEN:NamedTextColor.GRAY,null,contact.online()?"Online on a Core-enabled server":"Offline");
        }
        if(contacts.isEmpty())put(m,22,Material.BOOK,"No friends yet",PURPLE,null,"Type /friend add <online player>.");
        put(m,45,Material.ARROW,"Back",GOLD,u->openProfile(u,true));if(page>0)put(m,47,Material.SPECTRAL_ARROW,"Previous page",GOLD,u->openFriends(u,page-1));
        put(m,48,Material.PAPER,"Add friend",NamedTextColor.GREEN,u->prompt(u,"/friend add <online player>"));
        put(m,49,Material.BOOK,"Requests",PURPLE,u->prompt(u,"/friend requests • /friend accept <player> • /friend deny <player>"),"Incoming requests: "+(v.acceptsRequests()?"enabled":"disabled"),"Page "+(page+1)+"/"+(last+1));
        if(page<last)put(m,51,Material.SPECTRAL_ARROW,"Next page",GOLD,u->openFriends(u,page+1));
        put(m,53,Material.BARRIER,"Close",NamedTextColor.RED,Player::closeInventory);p.openInventory(m.inventory);
    }
    private void openParty(Player p){
        var current=cache.cachedProfile(p.getUniqueId());if(current.isEmpty()){openProfile(p,true);return;}
        NetworkProfile v=current.get();Menu m=menu(p,Screen.PARTY,"PARTY",36);frame(m);
        int[] slots={10,11,12,13,14,15,16,22};int i=0;
        for(var member:v.party())put(m,slots[i++],member.leader()?Material.GOLDEN_HELMET:Material.PLAYER_HEAD,member.name(),member.leader()?GOLD:PURPLE,null,member.leader()?"Leader":"Member");
        if(v.party().isEmpty())put(m,13,Material.COMPASS,"No party",PURPLE,null,"Invite friends to play together.");
        put(m,20,Material.PAPER,"Invite",NamedTextColor.GREEN,u->prompt(u,"/party invite <online player>"));
        put(m,24,Material.ENDER_PEARL,"Travel",GOLD,u->prompt(u,"/party rally (leader) • /party follow (member)"),"Opt-in server switching only.");
        put(m,27,Material.ARROW,"Back",GOLD,u->openProfile(u,true));put(m,31,Material.WRITABLE_BOOK,"Party chat",PURPLE,u->prompt(u,"/pchat <message>"));
        put(m,35,Material.BARRIER,"Close",NamedTextColor.RED,Player::closeInventory);p.openInventory(m.inventory);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;
        e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.viewer)||!enabled(p)||e.getClick()!=ClickType.LEFT
            ||e.getRawSlot()<0||e.getRawSlot()>=m.inventory.getSize())return;
        Consumer<Player> action=m.actions.get(e.getRawSlot());if(action==null)return;
        Bukkit.getScheduler().runTask(this,()->{
            if(p.isOnline()&&enabled(p)&&p.getOpenInventory().getTopInventory().getHolder()==m)action.accept(p);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
}
