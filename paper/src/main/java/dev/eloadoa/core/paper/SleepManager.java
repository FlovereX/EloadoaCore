package dev.eloadoa.core.paper;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.world.TimeSkipEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import java.util.*;

/**
 * Survival-only sleep vote. Gate vanilla sleep until the active-player quorum
 * has remained satisfied for the countdown, then let the native NIGHT_SKIP run.
 * Never simulates a night, teleports players, forces bed entry or changes time directly.
 */
final class SleepManager implements Listener,CommandExecutor,AutoCloseable {
    private static final int HOLD=101,STEP=5,DEEP_TICKS=100,ARM_TIMEOUT_TICKS=20;
    private static final TextColor GOLD=TextColor.color(0xE9B75B);
    private final EloadoaCorePaper plugin;
    private final Set<String> worlds;
    private final int percent,countdownTicks;
    private final boolean excludeAfk,actionBar;
    private final Map<UUID,State> states=new HashMap<>();
    private final BukkitTask task;
    private long tick;
    private boolean closed,afkWarned,ruleWarned;
    private static final class State {
        final SleepVote.Countdown countdown=new SleepVote.Countdown();
        boolean armed;
        long lastBar=-20,armedAt=-1;
        TimeSkipEvent approved;
        void reset(){countdown.reset();armed=false;armedAt=-1;approved=null;}
    }

    SleepManager(EloadoaCorePaper plugin){
        this.plugin=plugin;
        var config=plugin.getConfig();
        worlds=Set.copyOf(config.getStringList("sleep.worlds"));
        percent=Math.max(1,Math.min(100,config.getInt("sleep.percentage",51)));
        countdownTicks=20*Math.max(0,Math.min(30,config.getInt("sleep.countdown-seconds",5)));
        excludeAfk=config.getBoolean("sleep.exclude-afk",true);
        actionBar=config.getBoolean("sleep.action-bar",true);
        Bukkit.getPluginManager().registerEvents(this,plugin);
        // On a clean or crash restart, restore the configured safe rule before accepting votes.
        for(World world:Bukkit.getWorlds())if(managed(world))rule(world,percent);
        Objects.requireNonNull(plugin.getCommand("sleepstatus")).setExecutor(this);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,STEP);
        plugin.getLogger().info("Eloadoa Sleep enabled for "+worlds+"; "+percent+"% active-player quorum; "+countdownTicks/20+"s countdown.");
    }

    private boolean managed(World world){
        return !closed&&world.getEnvironment()==World.Environment.NORMAL&&worlds.contains(world.getName());
    }
    private boolean afk(Player player){
        if(!excludeAfk)return false;
        Plugin essentials=Bukkit.getPluginManager().getPlugin("Essentials");
        if(essentials!=null&&essentials.isEnabled())try{
            Object user=essentials.getClass().getMethod("getUser",UUID.class).invoke(essentials,player.getUniqueId());
            if(user!=null){
                Object result=user.getClass().getMethod("isAfk").invoke(user);
                if(result instanceof Boolean value)return value;
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
        if(!afkWarned){afkWarned=true;plugin.getLogger().warning("Sleep AFK status unavailable; affected players remain included in the quorum.");}
        return false;
    }
    private SleepVote.Tally tally(World world){
        int eligible=0,sleeping=0,deep=0,afk=0,actual=0;
        for(Player player:world.getPlayers()){
            if(player.getGameMode()==GameMode.SPECTATOR||player.isDead()||!player.isOnline())continue;
            boolean asleep=player.isSleeping();
            if(asleep)actual++;
            if(afk(player)){afk++;continue;}
            eligible++;
            if(asleep){sleeping++;if(player.getSleepTicks()>=DEEP_TICKS)deep++;}
        }
        return new SleepVote.Tally(eligible,sleeping,deep,afk,actual);
    }
    private boolean advances(World world){return Boolean.TRUE.equals(world.getGameRuleValue(GameRules.ADVANCE_TIME));}
    private boolean rule(World world,int target){
        if(Objects.equals(world.getGameRuleValue(GameRules.PLAYERS_SLEEPING_PERCENTAGE),target))return true;
        boolean changed=world.setGameRule(GameRules.PLAYERS_SLEEPING_PERCENTAGE,target);
        boolean confirmed=changed&&Objects.equals(world.getGameRuleValue(GameRules.PLAYERS_SLEEPING_PERCENTAGE),target);
        if(!confirmed&&!ruleWarned){ruleWarned=true;plugin.getLogger().warning("Sleep could not set its managed sleeping percentage; check competing sleep plugins or world rules.");}
        return confirmed;
    }

    private void tick(){
        if(closed)return;
        tick+=STEP;
        for(World world:Bukkit.getWorlds()){
            if(!managed(world))continue;
            State state=states.computeIfAbsent(world.getUID(),id->new State());
            // No vote => no AFK lookups or permanent hold rule. The configured percentage is the safe vanilla fallback.
            if(world.getPlayers().stream().noneMatch(p->p.isSleeping()&&p.getGameMode()!=GameMode.SPECTATOR)){
                state.reset();rule(world,percent);continue;
            }
            SleepVote.Tally vote=tally(world);
            if(!advances(world)||!vote.quorum(percent)){
                state.reset();
                rule(world,HOLD);
                if(actionBar&&tick-state.lastBar>=20){state.lastBar=tick;sendBar(world,vote,-1,!advances(world));}
                continue;
            }
            int remaining=state.countdown.remaining(vote,percent,countdownTicks,tick);
            if(remaining==0&&vote.deepQuorum(percent)){
                // Arm for at most one second; do not leave a lowered native quorum indefinitely.
                if(state.armed&&tick-state.armedAt>=ARM_TIMEOUT_TICKS){
                    state.reset();rule(world,HOLD);remaining=countdownTicks;
                }else{
                    if(!state.armed)state.armedAt=tick;
                    state.armed=true;
                    if(!rule(world,vote.nativePercentage(percent,world.getPlayers().size()))){
                        state.reset();rule(world,HOLD);
                    }
                }
            }else{
                state.armed=false;state.armedAt=-1;rule(world,HOLD);
            }
            if(actionBar&&tick-state.lastBar>=20){state.lastBar=tick;sendBar(world,vote,remaining,false);}
        }
    }

    private Component bar(SleepVote.Tally tally,int remaining,boolean frozen){
        int required=tally.required(percent),filled=required==0?0:Math.min(10,tally.sleeping()*10/required);
        Component line=Component.text("ELOADOA SLEEP ",GOLD)
            .append(Component.text("["+"|".repeat(filled),NamedTextColor.GREEN))
            .append(Component.text("|".repeat(10-filled)+"] ",NamedTextColor.DARK_GRAY))
            .append(Component.text(tally.sleeping()+"/"+required+" required",NamedTextColor.WHITE));
        String detail=frozen?"Daylight cycle disabled":required==0?"No active voters":
            remaining>0?"Skipping in "+((remaining+19)/20)+"s":
            remaining==0?"Waiting for deep sleep":"Waiting for "+Math.max(0,required-tally.sleeping())+" more";
        return line.append(Component.text("  |  "+detail,NamedTextColor.GRAY))
            .append(tally.afk()>0?Component.text("  ("+tally.afk()+" AFK)",NamedTextColor.DARK_GRAY):Component.empty());
    }
    private void sendBar(World world,SleepVote.Tally tally,int remaining,boolean frozen){
        Component line=bar(tally,remaining,frozen);
        for(Player player:world.getPlayers())if(player.getGameMode()!=GameMode.SPECTATOR)player.sendActionBar(line);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void nightSkip(TimeSkipEvent event){
        World world=event.getWorld();
        if(!managed(world)||event.getSkipReason()!=TimeSkipEvent.SkipReason.NIGHT_SKIP)return;
        State state=states.computeIfAbsent(world.getUID(),id->new State());
        SleepVote.Tally vote=tally(world);
        boolean allowed=!event.isCancelled()&&event.getSkipAmount()>0&&state.armed&&advances(world)
            &&vote.deepQuorum(percent)&&state.countdown.ready(vote,percent,countdownTicks,tick);
        boolean wasArmed=state.armed;
        // Never leave an unrestricted rule after a native skip attempt.
        state.armed=false;state.armedAt=-1;
        rule(world,HOLD);
        if(!allowed){
            event.setCancelled(true);
            if(wasArmed)state.countdown.reset();
            return;
        }
        state.approved=event;
        state.countdown.reset();
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void skipped(TimeSkipEvent event){
        if(event.getSkipReason()!=TimeSkipEvent.SkipReason.NIGHT_SKIP)return;
        State state=states.get(event.getWorld().getUID());
        if(state==null||state.approved!=event)return;
        state.approved=null;
        if(event.isCancelled())return;
        World world=event.getWorld();
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!managed(world))return;
            rule(world,percent);
            if(actionBar)for(Player player:world.getPlayers())
                if(player.getGameMode()!=GameMode.SPECTATOR)
                    player.sendActionBar(Component.text("ELOADOA SLEEP ",GOLD).append(Component.text("Good morning!",NamedTextColor.GREEN)));
        });
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void unload(WorldUnloadEvent event){
        World world=event.getWorld();
        if(managed(world)){states.remove(world.getUID());rule(world,percent);}
    }

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(!(sender instanceof Player player)||!managed(player.getWorld())){
            sender.sendMessage("Eloadoa Sleep is available in the configured survival world only.");return true;
        }
        if(args.length!=0){sender.sendMessage("Usage: /sleepstatus");return true;}
        World world=player.getWorld();SleepVote.Tally vote=tally(world);
        sender.sendMessage(Component.text("ELOADOA SLEEP ",GOLD)
            .append(Component.text(vote.sleeping()+"/"+vote.required(percent)+" sleeping; "+vote.eligible()+" active; "+vote.afk()+" AFK excluded. "+percent+"% required.",NamedTextColor.WHITE)));
        if(!advances(world))sender.sendMessage("Night skipping is unavailable while the daylight cycle is disabled.");
        return true;
    }
    @Override public void close(){
        if(closed)return;
        task.cancel();
        for(World world:Bukkit.getWorlds())if(managed(world))rule(world,percent);
        closed=true;states.clear();
        HandlerList.unregisterAll(this);
    }
}
