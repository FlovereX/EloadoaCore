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
import java.time.*;
import java.util.*;
import java.util.logging.Level;

/** Main-thread only. Never changes the server whitelist, player identity or proxy routes. */
final class Maintenance implements Listener,TabExecutor {
    static final String ADMIN="eloadoa.core.maintenance.admin", BYPASS="eloadoa.core.maintenance.bypass";
    private static final String REPAIR="EloadoaCore safe mode: config.yml has a mistake, see the console. Admissions stay closed. Fix the file, restart with /shutdown, then run /maintenance off.";
    private final EloadoaCorePaper plugin;
    private final Path file;
    private final BossBar bar;
    private final BukkitTask task;
    private volatile boolean locked, stopping;
    private final boolean advertiseWaiting;
    private volatile boolean active=true,serverReady;
    private ShutdownPlan plan;
    private final Path restartDir;
    private final boolean restartEnabled,wrapperMode;
    private final String launchToken,resumeToken;
    private final DailyRestart daily;
    /** Null in normal operation. Otherwise config.yml is unusable and admissions stay closed. */
    private final String configProblem;
    private boolean lockStateHealthy=true;
    private RestartHandoff.Intent pendingHandoff;
    Maintenance(EloadoaCorePaper plugin,String configProblem){
        this.plugin=plugin;this.configProblem=configProblem;advertiseWaiting=plugin.getConfig().getBoolean("maintenance.advertise-wait-state",true);file=plugin.getDataFolder().toPath().resolve("maintenance-state.txt");
        try{locked=MaintenanceLock.read(file);}
        catch(IOException|RuntimeException e){locked=true;lockStateHealthy=false;plugin.getLogger().log(Level.SEVERE,"Maintenance state unreadable; locking admissions. Use maintenance off to repair.",e);}
        restartDir=plugin.getDataFolder().toPath();
        if(configProblem!=null)closeForRepair();
        restartEnabled=configProblem==null&&plugin.getConfig().getBoolean("restart.enabled",true);
        String mode=plugin.getConfig().getString("restart.mode","panel");
        wrapperMode="wrapper".equalsIgnoreCase(mode);
        launchToken=System.getenv("ELOADOA_RESTART_TOKEN");
        resumeToken=System.getenv("ELOADOA_RESTART_RESUME");
        DailyRestart schedule=null;
        if(restartEnabled&&plugin.getConfig().getBoolean("restart.automatic",false)){
            if(!wrapperMode||!RestartHandoff.validToken(launchToken))
                plugin.getLogger().warning("Automatic restarts require restart.mode: wrapper and the launched restart wrapper. Automatic scheduling is disabled.");
            else try{
                schedule=new DailyRestart(ZoneId.of(plugin.getConfig().getString("restart.timezone","America/New_York")),
                    DailyRestart.time(plugin.getConfig().get("restart.time","06:00")),
                    plugin.getConfig().getInt("restart.countdown-seconds",300));
            }catch(RuntimeException e){plugin.getLogger().warning("Invalid daily restart configuration; automatic scheduling is disabled. "+e.getMessage());}
        }
        daily=schedule;
        if(daily!=null)plugin.getLogger().info("Automatic daily restart at "+daily.time()+".");
        if(!wrapperMode&&!"panel".equalsIgnoreCase(mode))plugin.getLogger().warning("Unknown restart mode; panel-assisted restart will be used.");
        bar=Bukkit.createBossBar("Eloadoa SMP | Maintenance",BarColor.YELLOW,BarStyle.SOLID);
        bar.setVisible(false);
        Bukkit.getPluginManager().registerEvents(this,plugin);
        for(String name:List.of("shutdown","maintenance","smprestart")){
            var command=Objects.requireNonNull(plugin.getCommand(name));command.setExecutor(this);command.setTabCompleter(this);
        }
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1,20);
        if(locked&&configProblem==null)plugin.getLogger().info("Maintenance lock active. A valid requested restart may restore prior admissions at startup; otherwise use maintenance off.");
        if(restartEnabled)plugin.getLogger().info("Eloadoa restart mode: "+(wrapperMode?"wrapper":"panel-assisted")+(wrapperMode&&!RestartHandoff.validToken(launchToken)?" (wrapper unavailable)":"")+".");
    }
    /** The saved lock outlives the repair, so only staff can reopen. Waiting restart handoffs are void. */
    private void closeForRepair(){
        locked=true;
        try{MaintenanceLock.write(file,true);lockStateHealthy=true;}
        catch(IOException|RuntimeException e){plugin.getLogger().log(Level.SEVERE,"Maintenance lock could not be saved. Admissions are closed now, but check maintenance status after the repair.",e);}
        for(String marker:List.of(RestartHandoff.PANEL_FILE,RestartHandoff.RESUME,RestartHandoff.REQUEST))
            try{java.nio.file.Files.deleteIfExists(restartDir.resolve(marker));}
            catch(IOException e){plugin.getLogger().log(Level.SEVERE,"Restart handoff "+marker+" could not be removed. Delete it before the next start.",e);}
        AtomicFile.syncFolder(restartDir);
    }
    private static long now(){return System.nanoTime()/1_000_000L;}
    private static Component reason(){return Component.text(MaintenanceSignal.KICK_REASON,NamedTextColor.GOLD);}
    private boolean persist(boolean value,CommandSender sender){
        try{MaintenanceLock.write(file,value);locked=value;lockStateHealthy=true;return true;}
        catch(IOException|RuntimeException e){sender.sendMessage("Maintenance state could not be saved. No change applied.");plugin.getLogger().log(Level.SEVERE,"Could not save maintenance lock",e);return false;}
    }
    private void say(String message){Bukkit.broadcast(Component.text("ELOADOA | ",NamedTextColor.GOLD).append(Component.text(message,NamedTextColor.YELLOW)));}
    private void showBar(){
        if(plan==null)return;
        int left=plan.remaining(now());
        bar.setTitle("Eloadoa SMP | "+(plan.restart?"Restart":"Shutdown")+" in "+ShutdownPlan.display(left));
        bar.setProgress(Math.clamp((double)left/plan.duration,0,1));
        bar.setColor(left<=30?BarColor.RED:BarColor.YELLOW);
        for(Player player:Bukkit.getOnlinePlayers())bar.addPlayer(player);
        bar.setVisible(true);
    }
    private void clearBar(){bar.setVisible(false);bar.removeAll();}
    @EventHandler public void loaded(ServerLoadEvent event){
        if(event.getType()==ServerLoadEvent.LoadType.STARTUP){
            if(configProblem!=null){serverReady=true;return;}
            // Only a requested restart that reached the shutdown handoff may restore previous admission.
            try{
                Path marker=restartDir.resolve(wrapperMode?RestartHandoff.RESUME:RestartHandoff.PANEL_FILE);
                String expected=wrapperMode?resumeToken:RestartHandoff.PANEL;
                boolean existed=java.nio.file.Files.exists(marker,java.nio.file.LinkOption.NOFOLLOW_LINKS);
                var intent=RestartHandoff.consume(marker,expected,System.currentTimeMillis());
                // Invalidate a handoff left over from a different mode before reopening.
                java.nio.file.Files.deleteIfExists(restartDir.resolve(wrapperMode?RestartHandoff.PANEL_FILE:RestartHandoff.RESUME));
                if(!wrapperMode)java.nio.file.Files.deleteIfExists(restartDir.resolve(RestartHandoff.REQUEST));
                if(intent.isPresent()&&locked&&lockStateHealthy&&!intent.get().previouslyLocked()){
                    if(persist(false,Bukkit.getConsoleSender()))plugin.getLogger().info("Requested restart complete. Normal admissions restored.");
                }else if(existed&&intent.isEmpty())plugin.getLogger().warning("Stale or invalid restart handoff; maintenance lock unchanged.");
            }catch(IOException|RuntimeException e){plugin.getLogger().log(Level.WARNING,"Restart handoff could not be verified; maintenance lock unchanged.",e);}
            if(daily!=null)daily.start(Instant.now());
        }
        serverReady=true;
    }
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
        boolean restart=command.getName().equals("smprestart");
        boolean shutdown=command.getName().equals("shutdown");
        if(args.length!=1){sender.sendMessage(restart?"Usage: /smprestart <30s-24h|cancel|status|next>":shutdown?"Usage: /shutdown <30s-24h|cancel|status>":"Usage: /maintenance <on|off|status>");return true;}
        String arg=args[0].toLowerCase(Locale.ROOT);
        if(restart&&arg.equals("next")){
            sender.sendMessage(daily==null?"Automatic restarts are disabled.":("Next automatic restart: "+daily.next()));return true;
        }
        if(arg.equals("status")){
            sender.sendMessage("Eloadoa SMP: "+(stopping?"stopping":plan!=null?plan.action()+" in "+ShutdownPlan.display(plan.remaining(now())):locked?"maintenance locked":"normal admissions")+"; whitelist still applies.");
            if(configProblem!=null){sender.sendMessage(REPAIR);return true;}
            if(restart)sender.sendMessage("Restart mode: "+(!restartEnabled?"disabled":wrapperMode?(RestartHandoff.validToken(launchToken)?"wrapper":"wrapper unavailable"):"panel-assisted; Start in Nexus after stopping")+".");
            return true;
        }
        if(stopping){sender.sendMessage("Shutdown has already begun.");return true;}
        if(shutdown||restart){
            if(arg.equals("cancel")){
                if(plan==null||plan.restart!=restart){sender.sendMessage("There is no scheduled "+(restart?"restart":"shutdown")+".");return true;}
                if(!persist(plan.previouslyLocked,sender))return true;
                String action=plan.action();
                plan=null;clearBar();say("Scheduled "+action+" canceled. "+(locked?"Maintenance remains active.":"Normal admissions restored."));return true;
            }
            if(plan!=null){sender.sendMessage("Cancel the current "+plan.action()+" before scheduling another.");return true;}
            var seconds=ShutdownPlan.parse(arg);
            if(seconds.isEmpty()){sender.sendMessage("Choose a duration from 30s to 24h, for example /"+(restart?"smprestart":"shutdown")+" 5m.");return true;}
            schedule(sender,seconds.getAsInt(),restart);
        }else{
            if(!Set.of("on","off").contains(arg)){sender.sendMessage("Usage: /maintenance <on|off|status>");return true;}
            if(plan!=null){sender.sendMessage("Cancel the scheduled "+plan.action()+" before changing maintenance mode.");return true;}
            boolean target=arg.equals("on");
            if(!target&&configProblem!=null){sender.sendMessage(REPAIR);return true;}
            if(!persist(target,sender))return true;
            say(locked?"Maintenance enabled. Current players may remain; new non-staff joins are paused.":"Maintenance ended. Normal admissions restored.");
            plugin.getLogger().info("Maintenance lock "+(locked?"enabled":"disabled")+" by "+sender.getName());
        }
        return true;
    }
    private boolean schedule(CommandSender sender,int seconds,boolean restart){
        if(restart&&configProblem!=null){sender.sendMessage(REPAIR);return false;}
        if(restart&&(!restartEnabled||wrapperMode&&!RestartHandoff.validToken(launchToken))){
            sender.sendMessage(restartEnabled?"Restart wrapper is not running. Configure the wrapper or use restart.mode: panel.":"Eloadoa restarts are disabled.");
            return false;
        }
        if(restart&&!serverReady){sender.sendMessage("Wait until server startup is complete.");return false;}
        boolean previous=locked;
        if(!persist(true,sender))return false;
        plan=new ShutdownPlan(seconds,now(),System.currentTimeMillis(),previous,restart);
        showBar();say("Server "+plan.action()+" in "+ShutdownPlan.display(plan.duration)+". New non-staff joins are paused. Please finish your activities.");
        if(restart&&!wrapperMode)sender.sendMessage("Panel-assisted restart: wait for the SMP to stop, then click Start in Nexus. Do not click Stop during the countdown.");
        plugin.getLogger().info("Scheduled "+plan.action()+" by "+sender.getName()+" in "+plan.duration+" seconds.");
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
        if(!sender.hasPermission(ADMIN)||args.length!=1)return List.of();
        List<String> choices=switch(command.getName()){
            case "shutdown"->List.of("5m","10m","30s","cancel","status");
            case "smprestart"->List.of("5m","10m","30s","cancel","status","next");
            default->List.of("on","off","status");
        };
        return choices.stream().filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
    private void tick(){
        if(serverReady&&daily!=null&&daily.due(Instant.now())){
            if(!locked&&plan==null&&!stopping)schedule(Bukkit.getConsoleSender(),daily.warningSeconds,true);
            else plugin.getLogger().info("Skipping daily restart because maintenance or a countdown is already active.");
        }
        if(plan==null)return;
        int left=plan.remaining(now());
        if(left==0){finish();return;}
        showBar();
        if(plan.warning(left)){
            say("Server "+plan.action()+" in "+ShutdownPlan.display(left)+".");
            if(left<=5)for(Player p:Bukkit.getOnlinePlayers()){
                p.showTitle(Title.title(Component.text(plan.restart?"SERVER RESTART":"SERVER MAINTENANCE",NamedTextColor.RED),Component.text(left+" second"+(left==1?"":"s"),NamedTextColor.GOLD),Title.Times.times(Duration.ZERO,Duration.ofMillis(850),Duration.ofMillis(100))));
                p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_PLING,0.6f,1f);
            }
        }
    }
    private void finish(){
        ShutdownPlan completed=plan;
        plan=null;clearBar();stopping=true;
        say((completed.restart?"Restart":"Maintenance")+" starting. Saving worlds and player data.");
        try{
            Bukkit.savePlayers();
            for(World world:Bukkit.getWorlds())world.save();
        }catch(RuntimeException e){
            stopping=false;plugin.getLogger().log(Level.SEVERE,"Shutdown canceled because saving failed; maintenance remains locked.",e);
            say("Shutdown stopped because saving failed. Staff will investigate.");return;
        }
        if(completed.restart){
            // Intent is only published by close() after the explicit save succeeded and
            // normal shutdown has begun. A signal or stop during the countdown cannot create it.
            pendingHandoff=new RestartHandoff.Intent(wrapperMode?launchToken:RestartHandoff.PANEL,
                    completed.previouslyLocked,System.currentTimeMillis());
            if(!wrapperMode)plugin.getLogger().info("Panel-assisted restart: once offline, click Start in Nexus. Core cannot see the exit code in panel mode; if the process crashed or was killed while stopping, check the server before players return.");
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
    void close(){
        active=false;task.cancel();clearBar();
        if(pendingHandoff!=null&&stopping){
            try{
                // Time of the intentional onDisable handoff, not countdown creation.
                RestartHandoff.write(restartDir.resolve(wrapperMode?RestartHandoff.REQUEST:RestartHandoff.PANEL_FILE),
                        new RestartHandoff.Intent(pendingHandoff.token(),pendingHandoff.previouslyLocked(),System.currentTimeMillis()));
                plugin.getLogger().info("Requested restart handoff saved.");
            }catch(IOException|RuntimeException e){plugin.getLogger().log(Level.SEVERE,"Restart handoff could not be saved. Start manually and use maintenance off when ready.",e);}
            pendingHandoff=null;
        }
    }
}
