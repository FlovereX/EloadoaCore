package dev.eloadoa.core.proxy;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.permission.Tristate;
import dev.eloadoa.core.protocol.MaintenanceSignal;
import dev.eloadoa.core.protocol.MaintenanceSignal.Status;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Tracks only trusted maintenance kicks of players already connected to the SMP.
 * No persistent entitlement, no forwarding bypass, no RCON, no new network port. */
final class MaintenanceWaiting implements AutoCloseable {
    private static final int MAX_IN_FLIGHT=4;
    private static final String RETURN_PERMISSION="eloadoa.core.maintenance.return";
    private final ProxyServer proxy;
    private final RegisteredServer smp,lobby;
    private final ScheduledTask task;
    // Player object identity ties tickets to a live proxy session, never an offline UUID.
    private final Set<Player> admitted=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Player,Seat> tickets=new IdentityHashMap<>();
    private final Set<Seat> inFlight=Collections.newSetFromMap(new IdentityHashMap<>());
    private final String command;
    private boolean closed,probing;
    private static long now(){return System.nanoTime()/1_000_000L;}
    private static final class Seat {
        final Player player;
        final ReturnTicket ticket;
        BossBar bar;
        Seat(Player player,long now){this.player=player;ticket=new ReturnTicket(now);}
        void show(String label,BossBar.Color color){
            if(bar==null){
                bar=BossBar.bossBar(Component.text(label),1f,color,BossBar.Overlay.PROGRESS);
                player.showBossBar(bar);
            }else{bar.name(Component.text(label));bar.color(color);}
        }
        void hide(){if(bar!=null){player.hideBossBar(bar);bar=null;}}
    }
    MaintenanceWaiting(ProxyServer proxy,Object plugin,Logger log,RegisteredServer smp,RegisteredServer lobby){
        this.proxy=proxy;this.smp=smp;this.lobby=lobby;
        var manager=proxy.getCommandManager();
        command=manager.hasCommand("smpwait")?"ecsmpwait":"smpwait";
        if(manager.hasCommand(command))throw new IllegalStateException("No free maintenance waiting command");
        manager.register(manager.metaBuilder(command).plugin(plugin).build(),new SimpleCommand(){
            @Override public void execute(Invocation invocation){
                if(!(invocation.source() instanceof Player p)){invocation.source().sendMessage(Component.text("Player-only command."));return;}
                String[] args=invocation.arguments();
                if(args.length==0||args.length==1&&args[0].equalsIgnoreCase("status"))status(p);
                else if(args.length==1&&args[0].equalsIgnoreCase("cancel"))cancel(p);
                else send(p,"Usage: /"+command+" status or /"+command+" cancel",NamedTextColor.GRAY);
            }
            @Override public List<String> suggest(Invocation invocation){
                if(invocation.arguments().length>1)return List.of();
                String prefix=invocation.arguments().length==0?"":invocation.arguments()[0].toLowerCase(Locale.ROOT);
                return List.of("status","cancel").stream().filter(s->s.startsWith(prefix)).toList();
            }
        });
        task=proxy.getScheduler().buildTask(plugin,this::probe).repeat(10,TimeUnit.SECONDS).schedule();
        log.info("Eloadoa maintenance waiting enabled: {} -> {}",smp.getServerInfo().getName(),lobby.getServerInfo().getName());
    }
    private static void send(Player p,String text,NamedTextColor color){
        p.sendMessage(Component.text("ELOADOA | ",NamedTextColor.GOLD).append(Component.text(text,color)));
    }
    private static boolean on(Player p,RegisteredServer server){
        return p.getCurrentServer().map(s->s.getServer().equals(server)).orElse(false);
    }
    private static boolean permitted(Player p){
        return p.getPermissionValue(RETURN_PERMISSION)!=Tristate.FALSE&&p.getPermissionValue("velocity.command.server")!=Tristate.FALSE;
    }
    synchronized void kicked(KickedFromServerEvent event){
        if(closed)return;
        Player p=event.getPlayer();
        if(!MaintenanceKick.eligible(event.getServer().equals(smp),!event.kickedDuringServerConnect()&&!event.kickedDuringLogin(),
                admitted.contains(p),permitted(p),event.getServerKickReason().orElse(null)))return;
        admitted.remove(p);
        remove(p);
        tickets.put(p,new Seat(p,now()));
        // Do not alter the kick or redirect result. The existing Velocity fallback must land in the configured lobby.
    }
    synchronized void connected(Player p){
        if(closed)return;
        if(on(p,smp)){
            admitted.add(p);
            Seat seat=tickets.get(p);
            boolean returned=seat!=null&&seat.ticket.stage()==ReturnTicket.Stage.ATTEMPTING;
            remove(p);
            if(returned)send(p,"Welcome back to Eloadoa SMP!",NamedTextColor.GREEN);
            return;
        }
        admitted.remove(p);
        Seat seat=tickets.get(p);
        if(seat==null)return;
        if(!on(p,lobby)||!permitted(p)){remove(p);return;}
        if(seat.ticket.stage()!=ReturnTicket.Stage.PENDING)return;
        if(!seat.ticket.arrive(now())){remove(p);return;}
        seat.show("Eloadoa SMP | Waiting for maintenance",BossBar.Color.YELLOW);
        send(p,"You were moved here for SMP maintenance. We'll check the SMP every 10 seconds.",NamedTextColor.YELLOW);
        send(p,"You can close the verification menu; your access is unchanged. /"+command+" cancel to stay here.",NamedTextColor.GRAY);
        send(p,"You will automatically return when staff reopen the SMP.",NamedTextColor.GRAY);
    }
    synchronized void disconnected(Player p){admitted.remove(p);remove(p);}
    private void remove(Player p){
        Seat seat=tickets.remove(p);if(seat!=null)seat.hide();
        // Keep outstanding requests counted until completion or a bounded timeout.
    }
    private synchronized void cancel(Player p){
        Seat seat=tickets.get(p);
        if(seat==null){send(p,"You are not in the maintenance return queue.",NamedTextColor.GRAY);return;}
        if(seat.ticket.stage()==ReturnTicket.Stage.ATTEMPTING){send(p,"Return has already started. Wait for the connection result.",NamedTextColor.YELLOW);return;}
        remove(p);send(p,"Automatic return canceled. You can use /server "+smp.getServerInfo().getName()+" when it reopens.",NamedTextColor.GRAY);
    }
    private synchronized void status(Player p){
        Seat seat=tickets.get(p);
        if(seat==null){send(p,"No active maintenance return. Use the usual verification or server access process.",NamedTextColor.GRAY);return;}
        String message=switch(seat.ticket.stage()){
            case PENDING,WAITING -> "Waiting for confirmed SMP readiness.";
            case CONFIRMING,READY -> "SMP reports ready. Waiting for the next confirmation and a return slot.";
            case ATTEMPTING -> "Connecting to the SMP.";
        };
        send(p,message+" /"+command+" cancel to opt out before transfer.",NamedTextColor.YELLOW);
    }
    private void prune(long time){
        for(Seat seat:new ArrayList<>(tickets.values())){
            Player p=seat.player;
            boolean alive=proxy.getPlayer(p.getUniqueId()).filter(x->x==p).isPresent();
            boolean pending=seat.ticket.stage()==ReturnTicket.Stage.PENDING;
            if(!alive||!permitted(p)||(!pending&&!on(p,lobby))||seat.ticket.expired(time)){
                if(alive&&on(p,lobby)&&seat.ticket.expired(time))send(p,"Automatic return expired. Use /server "+smp.getServerInfo().getName()+" when ready.",NamedTextColor.YELLOW);
                remove(p);
            }
        }
        inFlight.removeIf(seat->seat.ticket.expired(time));
    }
    private void probe(){
        long started=now();
        synchronized(this){
            if(closed)return;
            prune(started);
            if(probing||tickets.values().stream().noneMatch(s->s.ticket.stage()!=ReturnTicket.Stage.PENDING&&s.ticket.stage()!=ReturnTicket.Stage.ATTEMPTING))return;
            probing=true;
        }
        try{
            // Only the registered private SMP backend is pinged, never the proxy or lobby.
            smp.ping().orTimeout(5,TimeUnit.SECONDS).whenComplete((ping,error)->{
                Status status=error!=null||ping==null?Status.UNREACHABLE:MaintenanceSignal.parse(ping.getVersion()==null?null:ping.getVersion().getName());
                observed(status,started);
            });
        }catch(RuntimeException e){observed(Status.UNREACHABLE,started);}
    }
    private void observed(Status status,long started){
        List<Seat> attempts=new ArrayList<>();
        synchronized(this){
            probing=false;
            if(closed)return;
            long time=now();
            prune(time);
            for(Seat seat:tickets.values().stream().sorted(Comparator.comparingLong(s->s.ticket.arrivalTime())).toList()){
                if(seat.ticket.stage()==ReturnTicket.Stage.PENDING||seat.ticket.stage()==ReturnTicket.Stage.ATTEMPTING||started<seat.ticket.arrivalTime())continue;
                if(seat.ticket.observe(status,started,time)){
                    seat.player.showTitle(Title.title(Component.text("ELOADOA SMP IS READY",NamedTextColor.GREEN),Component.text("Returning after the next confirmation",NamedTextColor.GRAY),Title.Times.times(Duration.ofMillis(200),Duration.ofSeconds(3),Duration.ofMillis(400))));
                    send(seat.player,"SMP reports ready. Return begins after a fresh check in at least 10 seconds. /"+command+" cancel to opt out.",NamedTextColor.GREEN);
                }
                switch(status){
                    case UNREACHABLE -> seat.show("Eloadoa SMP | Offline or unreachable",BossBar.Color.RED);
                    case UNKNOWN -> seat.show("Eloadoa SMP | Readiness unconfirmed",BossBar.Color.YELLOW);
                    case LOCKED -> seat.show("Eloadoa SMP | Under maintenance",BossBar.Color.YELLOW);
                    case OPEN -> seat.show("Eloadoa SMP | Ready - waiting to return",BossBar.Color.GREEN);
                }
                if(status==Status.OPEN&&inFlight.size()<MAX_IN_FLIGHT&&seat.ticket.attempt(time)){
                    inFlight.add(seat);attempts.add(seat);
                    seat.show("Eloadoa SMP | Connecting...",BossBar.Color.GREEN);
                }
            }
        }
        for(Seat seat:attempts)transfer(seat);
    }
    private void transfer(Seat seat){
        Player p=seat.player;
        synchronized(this){
            if(closed||tickets.get(p)!=seat||!on(p,lobby)||!permitted(p)){
                inFlight.remove(seat);if(tickets.get(p)==seat)remove(p);return;
            }
        }
        try{
            // Normal Velocity connection flow: all pre-connect hooks and Paper admission checks still apply.
            // Keep failed attempts quiet; never retry an authorization failure automatically.
            p.createConnectionRequest(smp).connect().whenComplete((result,error)->{
                boolean success=error==null&&result!=null&&result.isSuccessful();
                completed(seat,success);
            });
        }catch(RuntimeException e){completed(seat,false);}
    }
    private synchronized void completed(Seat seat,boolean success){
        inFlight.remove(seat);
        Player p=seat.player;
        if(closed||tickets.get(p)!=seat)return;
        if(success&&!on(p,smp))return; // ServerPostConnect confirms success; expiry handles an absent event.
        remove(p);
        if(success)send(p,"Welcome back to Eloadoa SMP!",NamedTextColor.GREEN);
        else if(on(p,lobby))send(p,"Automatic return could not be confirmed. Use /server "+smp.getServerInfo().getName()+" when ready, or contact staff.",NamedTextColor.YELLOW);
    }
    @Override public synchronized void close(){
        closed=true;task.cancel();
        for(Seat seat:tickets.values())seat.hide();
        tickets.clear();admitted.clear();inFlight.clear();
    }
}
