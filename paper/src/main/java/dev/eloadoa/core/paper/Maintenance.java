package dev.eloadoa.core.paper;

import net.kyori.adventure.text.Component;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import dev.eloadoa.core.protocol.MaintenanceSignal;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.boss.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.scheduler.BukkitTask;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.logging.Level;

/** Main-thread only. Never changes the server whitelist, player identity or proxy routes. */
final class Maintenance implements Listener,TabExecutor {
    static final String ADMIN="eloadoa.core.maintenance.admin", BYPASS="eloadoa.core.maintenance.bypass";
    private final EloadoaCorePaper plugin;
    private final Path file;
    private final BossBar bar;
    private final BukkitTask task;
    private volatile boolean locked, stopping;
    private final boolean advertiseWaiting;
    private volatile boolean active=true,serverReady;
    private ShutdownPlan plan;
    Maintenance(EloadoaCorePaper plugin){
        this.plugin=plugin;advertiseWaiting=plugin.getConfig().getBoolean("maintenance.advertise-wait-state",true);file=plugin.getDataFolder().toPath().resolve("maintenance-state.txt");
        try{locked=MaintenanceLock.read(file);}
        catch(IOException|RuntimeException e){locked=true;plugin.getLogger().log(Level.SEVERE,"Maintenance state unreadable; locking admissions. Use maintenance off to repair.",e);}
        bar=Bukkit.createBossBar("Eloadoa SMP | Maintenance",BarColor.YELLOW,BarStyle.SOLID);
        bar.setVisible(false);
        Bukkit.getPluginManager().registerEvents(this,plugin);
        for(String name:List.of("shutdown","maintenance")){
            var command=Objects.requireNonNull(plugin.getCommand(name));command.setExecutor(this);command.setTabCompleter(this);
        }
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1,20);
        if(locked)plugin.getLogger().info("Maintenance lock active. Run maintenance off when ready to admit players.");
    }
    private static long now(){return System.nanoTime()/1_000_000L;}
    private static Component reason(){return Component.text(MaintenanceSignal.KICK_REASON,NamedTextColor.GOLD);}
    private boolean persist(boolean value,CommandSender sender){
        try{MaintenanceLock.write(file,value);locked=value;return true;}
        catch(IOException|RuntimeException e){sender.sendMessage("Maintenance state could not be saved. No change applied.");plugin.getLogger().log(Level.SEVERE,"Could not save maintenance lock",e);return false;}
    }
    private void say(String message){Bukkit.broadcast(Component.text("ELOADOA | ",NamedTextColor.GOLD).append(Component.text(message,NamedTextColor.YELLOW)));}
    private void showBar(){
        if(plan==null)return;
        int left=plan.remaining(now());
        bar.setTitle("Eloadoa SMP | Shutdown in "+ShutdownPlan.display(left));
        bar.setProgress(Math.clamp((double)left/plan.duration,0,1));
        bar.setColor(left<=30?BarColor.RED:BarColor.YELLOW);
        for(Player player:Bukkit.getOnlinePlayers())bar.addPlayer(player);
        bar.setVisible(true);
    }
    private void clearBar(){bar.setVisible(false);bar.removeAll();}
    @EventHandler public void loaded(ServerLoadEvent event){serverReady=true;}
    /** Status pings may run asynchronously: only immutable/volatile data is read. */
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void backendStatus(PaperServerListPingEvent event){
        if(advertiseWaiting)event.setVersion(MaintenanceSignal.advertise(event.getVersion(),active&&serverReady&&!locked&&!stopping));
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void admission(PlayerLoginEvent event){
        // Never turn an existing whitelist, ban or other denial into an allow.
        if(event.getResult()==PlayerLoginEvent.Result.ALLOWED&&(stopping||locked&&!event.getPlayer().hasPermission(BYPASS)))
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER,reason());
    }
    @EventHandler public void join(PlayerJoinEvent event){
        if(plan!=null){bar.addPlayer(event.getPlayer());event.getPlayer().sendMessage(reason());}
    }
    @EventHandler public void quit(PlayerQuitEvent event){bar.removePlayer(event.getPlayer());}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(!sender.hasPermission(ADMIN)){sender.sendMessage("You do not have permission.");return true;}
        boolean shutdown=command.getName().equals("shutdown");
        if(args.length!=1){sender.sendMessage(shutdown?"Usage: /shutdown <30s-24h|cancel|status>":"Usage: /maintenance <on|off|status>");return true;}
        String arg=args[0].toLowerCase(Locale.ROOT);
        if(arg.equals("status")){
            sender.sendMessage("Eloadoa SMP: "+(stopping?"stopping":plan!=null?"shutdown in "+ShutdownPlan.display(plan.remaining(now())):locked?"maintenance locked":"normal admissions")+"; whitelist still applies.");
            return true;
        }
        if(stopping){sender.sendMessage("Shutdown has already begun.");return true;}
        if(shutdown){
            if(arg.equals("cancel")){
                if(plan==null){sender.sendMessage("There is no scheduled shutdown.");return true;}
                if(!persist(plan.previouslyLocked,sender))return true;
                plan=null;clearBar();say("Scheduled shutdown canceled. "+(locked?"Maintenance remains active.":"Normal admissions restored."));return true;
            }
            if(plan!=null){sender.sendMessage("Cancel the current shutdown before scheduling another.");return true;}
            var seconds=ShutdownPlan.parse(arg);
            if(seconds.isEmpty()){sender.sendMessage("Choose a duration from 30s to 24h, for example /shutdown 5m.");return true;}
            boolean previous=locked;
            if(!persist(true,sender))return true;
            plan=new ShutdownPlan(seconds.getAsInt(),now(),System.currentTimeMillis(),previous);
            showBar();say("Server shutdown in "+ShutdownPlan.display(plan.duration)+". New non-staff joins are paused. Please finish your activities.");
            plugin.getLogger().info("Scheduled shutdown by "+sender.getName()+" in "+plan.duration+" seconds.");
        }else{
            if(!Set.of("on","off").contains(arg)){sender.sendMessage("Usage: /maintenance <on|off|status>");return true;}
            if(plan!=null){sender.sendMessage("Cancel the scheduled shutdown before changing maintenance mode.");return true;}
            boolean target=arg.equals("on");
            if(!persist(target,sender))return true;
            say(locked?"Maintenance enabled. Current players may remain; new non-staff joins are paused.":"Maintenance ended. Normal admissions restored.");
            plugin.getLogger().info("Maintenance lock "+(locked?"enabled":"disabled")+" by "+sender.getName());
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
        if(!sender.hasPermission(ADMIN)||args.length!=1)return List.of();
        return (command.getName().equals("shutdown")?List.of("5m","10m","30s","cancel","status"):List.of("on","off","status")).stream().filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
    private void tick(){
        if(plan==null)return;
        int left=plan.remaining(now());
        if(left==0){finish();return;}
        showBar();
        if(plan.warning(left)){
            say("Server shutdown in "+ShutdownPlan.display(left)+".");
            if(left<=5)for(Player p:Bukkit.getOnlinePlayers()){
                p.showTitle(Title.title(Component.text("SERVER MAINTENANCE",NamedTextColor.RED),Component.text(left+" second"+(left==1?"":"s"),NamedTextColor.GOLD),Title.Times.times(Duration.ZERO,Duration.ofMillis(850),Duration.ofMillis(100))));
                p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_PLING,0.6f,1f);
            }
        }
    }
    private void finish(){
        plan=null;clearBar();stopping=true;
        say("Maintenance starting. Saving worlds and player data.");
        try{
            Bukkit.savePlayers();
            for(World world:Bukkit.getWorlds())world.save();
        }catch(RuntimeException e){
            stopping=false;plugin.getLogger().log(Level.SEVERE,"Shutdown canceled because saving failed; maintenance remains locked.",e);
            say("Shutdown stopped because saving failed. Staff will investigate.");return;
        }
        // The normal server shutdown saves again and runs plugin shutdown hooks.
        for(Player p:List.copyOf(Bukkit.getOnlinePlayers())){
            try{p.kick(reason());}catch(RuntimeException e){plugin.getLogger().warning("Could not send maintenance disconnect message.");}
        }
        Bukkit.shutdown();
    }
    String snapshot(){
        return "{\"mode\":\""+(plan!=null?"countdown":locked?"locked":"open")+"\",\"deadline\":"+(plan!=null?plan.deadlineMs:0)+"}";
    }
    void close(){active=false;task.cancel();clearBar();}
}
