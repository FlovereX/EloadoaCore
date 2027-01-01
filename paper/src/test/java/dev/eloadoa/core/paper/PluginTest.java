package dev.eloadoa.core.paper;

import dev.eloadoa.core.protocol.Wire;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.server.ServerLoadEvent;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Regression checks that drive the real Paper plugin through startup, commands, joins and restarts. */
public final class PluginTest {
    private static int checks;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    static void run()throws Exception{
        Path root=Files.createTempDirectory("core-plugin-");
        restarts(root);
        safeMode(root);
        config(root);
        startup(root);
        mutes(root);
        FriendlyFireTest.run(root);
        System.out.println("PASS: "+checks+" Core plugin startup, safe mode, restart, mute and compatibility checks.");
    }
    private static final List<String> MARKERS=List.of(RestartHandoff.PANEL_FILE,RestartHandoff.RESUME,RestartHandoff.REQUEST);
    private static FakePaper boot(Path folder)throws Exception{return boot(folder,FakePaper.build());}
    private static FakePaper boot(Path folder,URL source)throws Exception{
        Files.createDirectories(folder);FakePaper p=new FakePaper(folder).essentials().enable(source);
        p.fire(new ServerLoadEvent(ServerLoadEvent.LoadType.STARTUP));return p;
    }
    private static boolean admits(FakePaper paper,boolean bypass)throws Exception{
        var visitor=paper.join(bypass?"Staff":"Visitor");if(!bypass)visitor.denied.add(Maintenance.BYPASS);
        var login=new PlayerLoginEvent(visitor.player,"localhost",InetAddress.getLoopbackAddress());
        paper.fire(login);paper.quit(visitor);return login.getResult()==PlayerLoginEvent.Result.ALLOWED;
    }
    private static String lock(Path folder)throws Exception{Path f=folder.resolve("maintenance-state.txt");return Files.exists(f)?Files.readString(f).strip():"none";}
    /** Moves the running countdown to its end instead of waiting thirty seconds. */
    private static void finishCountdown(FakePaper paper)throws Exception{
        var field=paper.plugin.getClass().getDeclaredField("maintenance");field.setAccessible(true);Object maintenance=field.get(paper.plugin);
        var planField=maintenance.getClass().getDeclaredField("plan");planField.setAccessible(true);Object plan=planField.get(maintenance);
        var start=plan.getClass().getDeclaredField("startMs");start.setAccessible(true);start.setLong(plan,start.getLong(plan)-60_000);
        paper.tick(21);
        yes(paper.shutdown,"countdown ends in a normal shutdown");paper.disable();
    }
    /** The panel-assisted workflow must keep working exactly as released. */
    private static void restarts(Path root)throws Exception{
        Path open=root.resolve("panel-open");FakePaper p=boot(open);var staff=p.join("Admin");
        yes(p.plugin.isEnabled()&&admits(p,false),"normal start admits players "+p.enableFailure+p.log);
        p.run(staff,"smprestart 30s");yes(lock(open).equals("locked")&&!admits(p,false),"countdown pauses joins");
        finishCountdown(p);yes(staff.kicked&&Files.exists(open.resolve(RestartHandoff.PANEL_FILE)),"requested restart leaves one handoff");
        p=boot(open);yes(admits(p,false)&&lock(open).equals("open")&&!Files.exists(open.resolve(RestartHandoff.PANEL_FILE)),"panel Start restores open admissions once");
        p.disable();
        Path locked=root.resolve("panel-locked");p=boot(locked);staff=p.join("Admin");p.run(staff,"maintenance on");p.run(staff,"smprestart 30s");finishCountdown(p);
        p=boot(locked);yes(!admits(p,false)&&admits(p,true),"restart keeps an earlier maintenance lock");p.disable();
        Path stop=root.resolve("plain-stop");p=boot(stop);staff=p.join("Admin");p.run(staff,"shutdown 30s");finishCountdown(p);
        yes(!Files.exists(stop.resolve(RestartHandoff.PANEL_FILE)),"shutdown never writes a handoff");p=boot(stop);yes(!admits(p,false),"shutdown stays locked");p.disable();
        Path early=root.resolve("early-stop");p=boot(early);p.run(p.join("Admin"),"smprestart 30s");p.disable();
        p=boot(early);yes(!admits(p,false),"stopping during the countdown stays locked");p.disable();
        Path stale=root.resolve("stale");Files.createDirectories(stale);MaintenanceLock.write(stale.resolve("maintenance-state.txt"),true);
        RestartHandoff.write(stale.resolve(RestartHandoff.PANEL_FILE),new RestartHandoff.Intent("panel",false,System.currentTimeMillis()-RestartHandoff.MAX_AGE_MS-1000));
        p=boot(stale);yes(!admits(p,false)&&!Files.exists(stale.resolve(RestartHandoff.PANEL_FILE)),"late panel Start stays locked");p.disable();
        Path damaged=root.resolve("damaged-lock");Files.createDirectories(damaged);Files.writeString(damaged.resolve("maintenance-state.txt"),"");
        RestartHandoff.write(damaged.resolve(RestartHandoff.PANEL_FILE),new RestartHandoff.Intent("panel",false,System.currentTimeMillis()));
        p=boot(damaged);yes(!admits(p,false),"unreadable lock is not reopened by a handoff");p.disable();
        // State written by 0.1.7 and by this build must be readable both ways.
        URL old=FakePaper.released("EloadoaCore-Paper-0.1.7.jar");
        Path mixed=root.resolve("upgrade");p=boot(mixed,old);p.run(p.join("Admin"),"smprestart 30s");finishCountdown(p);
        p=boot(mixed);yes(admits(p,false),"handoff from 0.1.7 is honoured after updating");p.run(p.join("Admin"),"maintenance on");p.disable();
        p=boot(mixed,old);yes(!admits(p,false),"lock is honoured after rolling back to 0.1.7");p.disable();
    }
    private static final String CUSTOM="# our server\nstats:\n  survival-worlds:\n    - custom_world\nmaintenance:\n  advertise-wait-state: false\n";
    private static void safeMode(Path root)throws Exception{
        Map<String,byte[]> malformed=new LinkedHashMap<>();
        malformed.put("tab",(CUSTOM+"restart:\n\tenabled: false\n").getBytes(StandardCharsets.UTF_8));
        malformed.put("section",(CUSTOM+"sleep: true\n").getBytes(StandardCharsets.UTF_8));
        malformed.put("encoding",(CUSTOM+"note: caf\u00e9\n").getBytes(StandardCharsets.ISO_8859_1));
        for(var bad:malformed.entrySet()){
            String name=bad.getKey();Path folder=root.resolve("safe-"+name),file=folder.resolve("config.yml");Files.createDirectories(folder);
            Files.write(file,bad.getValue());MaintenanceLock.write(folder.resolve("maintenance-state.txt"),false);
            // A valid restart handoff is waiting: without the mistake this start would reopen.
            RestartHandoff.write(folder.resolve(RestartHandoff.PANEL_FILE),new RestartHandoff.Intent("panel",false,System.currentTimeMillis()));
            Files.writeString(folder.resolve(RestartHandoff.RESUME),"x");Files.writeString(folder.resolve(RestartHandoff.REQUEST),"x");
            FakePaper p=boot(folder);
            yes(Arrays.equals(bad.getValue(),Files.readAllBytes(file)),"malformed config kept byte for byte: "+name);
            yes(p.plugin.isEnabled()&&!admits(p,false),"safe mode refuses players: "+name);
            yes(admits(p,true),"staff with bypass can still join: "+name);
            yes(lock(folder).equals("locked"),"safe mode lock is saved: "+name);
            yes(MARKERS.stream().noneMatch(m->Files.exists(folder.resolve(m))),"safe mode discards restart handoffs: "+name);
            yes(p.log.stream().anyMatch(l->l.startsWith("SEVERE")&&l.contains("config.yml")),"safe mode is logged: "+name);
            var staff=p.join("Admin");
            yes(p.run(staff,"maintenance off").toString().contains("config.yml")&&!admits(p,false),"staff cannot reopen before the file is fixed: "+name);
            yes(p.run(staff,"maintenance status").toString().contains("config.yml"),"status explains safe mode: "+name);
            yes(p.run(staff,"smprestart 30s").toString().contains("config.yml")&&!p.log.toString().contains("Scheduled restart"),"restarts are off in safe mode: "+name);
            for(String feature:List.of("profile","market","sleepstatus"))yes(p.run(staff,feature).toString().contains("unavailable"),feature+" is off in safe mode: "+name);
            p.run(staff,"shutdown 30s");p.run(staff,"shutdown cancel");
            yes(!admits(p,false),"cancelling a shutdown does not reopen safe mode: "+name);
            p.run(staff,"shutdown 30s");finishCountdown(p);
            // Same mistake again, then repaired. Only staff reopen.
            p=boot(folder);yes(!admits(p,false),"still closed on the next start: "+name);p.disable();
            Files.writeString(file,CUSTOM);p=boot(folder);staff=p.join("Admin");
            yes(!admits(p,false),"repairing the file does not reopen by itself: "+name);
            p.run(staff,"maintenance off");yes(admits(p,false)&&lock(folder).equals("open"),"staff reopen after the repair: "+name);
            yes(Files.readString(file).contains("custom_world"),"custom settings survive the repair: "+name);p.disable();
        }
    }
    private static void config(Path root)throws Exception{
        Path fresh=root.resolve("fresh");boot(fresh).disable();
        String defaults=Files.readString(fresh.resolve("config.yml"));yes(defaults.contains("mode: panel"),"first start writes defaults");
        byte[] complete=defaults.replace("percentage: 51","percentage:   60 # ours").getBytes(StandardCharsets.UTF_8);
        Path same=root.resolve("complete");Files.createDirectories(same);Files.write(same.resolve("config.yml"),complete);boot(same).disable();
        yes(Arrays.equals(complete,Files.readAllBytes(same.resolve("config.yml"))),"complete config is never rewritten");
        Path old=root.resolve("older");Files.createDirectories(old);Files.writeString(old.resolve("config.yml"),CUSTOM);boot(old).disable();
        String upgraded=Files.readString(old.resolve("config.yml"));
        yes(upgraded.contains("# our server")&&upgraded.contains("custom_world")&&upgraded.contains("advertise-wait-state: false")&&upgraded.contains("mode: panel"),"older config keeps settings and gains new ones");
        for(String[] c:new String[][]{{"18:00","18:00"},{"'18:00'","18:00"},{"06:00","06:00"},{"6:30","06:30"},{"1080","18:00"},{"18:30:15","18:30:15"},{"0:30","00:30"}}){
            var yaml=new org.bukkit.configuration.file.YamlConfiguration();yaml.loadFromString("restart:\n  time: "+c[0]+"\n");
            yes(java.time.LocalTime.parse(c[1]).equals(DailyRestart.time(yaml.get("restart.time"))),"restart.time: "+c[0]+" means "+c[1]);
        }
        for(Object bad:new Object[]{"25:00","soon",6,2000,90000,-5,1.5,true,null}){
            boolean refused=false;try{DailyRestart.time(bad);}catch(RuntimeException e){refused=true;}
            yes(refused,"restart.time refuses "+bad);
        }
        // Clock changes: one restart per local day, never two and never none.
        var zone=java.time.ZoneId.of("America/New_York");
        for(String[] c:new String[][]{{"2027-03-14","02:30"},{"2027-11-07","01:30"}}){
            var daily=new DailyRestart(zone,java.time.LocalTime.parse(c[1]),300);var from=java.time.LocalDate.parse(c[0]).atStartOfDay(zone).toInstant();
            daily.start(from);int due=0;for(int second=0;second<25*3600;second++)if(daily.due(from.plusSeconds(second)))due++;
            yes(due==1,"one restart on clock-change day "+c[0]);
        }
        yes(new CorePlaceholders(null,"9.8.7").getVersion().equals("9.8.7"),"placeholder expansion reports the plugin version");
    }
    /** A failure in an optional feature must not take the maintenance lock down with it. */
    private static void startup(Path root)throws Exception{
        for(String feature:List.of("MarketMenu","SleepManager","EloadoaCorePaper")){
            Path folder=root.resolve("fail-"+feature);Files.createDirectories(folder);MaintenanceLock.write(folder.resolve("maintenance-state.txt"),true);
            Files.writeString(folder.resolve("config.yml"),"sleep:\n  enabled: true\n");
            FakePaper p=new FakePaper(folder).essentials();p.failListener=l->l.getClass().getSimpleName().equals(feature);p.enable();
            yes(p.plugin.isEnabled()&&!admits(p,false),"maintenance lock holds when "+feature+" fails to start");
            p.run(p.join("Admin"),"maintenance off");yes(admits(p,false)&&lock(folder).equals("open"),"maintenance commands work when "+feature+" fails to start");
            p.disable();
        }
    }
    private static void mutes(Path root)throws Exception{
        FakePaper p=boot(root.resolve("mutes"));var player=p.join("Talker");UUID nonce=UUID.randomUUID();
        yes(ask(p,player,nonce,player.id).equals(new Wire.MuteReply(nonce,player.id,Wire.MuteState.CLEAR)),"unmuted player reported clear");
        p.muted.add(player.id);yes(ask(p,player,nonce,player.id).state()==Wire.MuteState.MUTED,"muted player reported muted");
        player.denied.add("eloadoa.core.use");yes(ask(p,player,nonce,player.id).state()==Wire.MuteState.MUTED,"answer does not depend on Core access");
        p.essentialsBroken=true;yes(ask(p,player,nonce,player.id).state()==Wire.MuteState.UNAVAILABLE,"EssentialsX error is not reported as clear");p.essentialsBroken=false;
        yes(ask(p,player,nonce,UUID.randomUUID())==null,"question about another player is ignored");
        byte[] valid=Wire.muteQuery(new Wire.MuteQuery(nonce,player.id));
        for(byte[] junk:List.of(new byte[0],new byte[]{1},Arrays.copyOf(valid,valid.length-1),Arrays.copyOf(valid,valid.length+1))){
            player.sent.clear();((org.bukkit.plugin.messaging.PluginMessageListener)p.plugin).onPluginMessageReceived(Wire.CHANNEL,player.player,junk);
            yes(player.sent.isEmpty(),"malformed question is ignored");
        }
        p.essentialsThreads.clear();player.sent.clear();
        Thread network=new Thread(()->((org.bukkit.plugin.messaging.PluginMessageListener)p.plugin).onPluginMessageReceived(Wire.CHANNEL,player.player,valid));network.start();network.join();
        yes(player.sent.isEmpty()&&p.essentialsThreads.isEmpty(),"off-thread question waits for the server thread");
        p.tick(1);yes(player.sent.size()==1&&!p.essentialsThreads.isEmpty()&&p.essentialsThreads.stream().allMatch(t->t==p.main),"EssentialsX is only called on the server thread");
        p.disable();
        FakePaper none=new FakePaper(root.resolve("mutes-none"));none.enable();var other=none.join("Talker");
        yes(ask(none,other,nonce,other.id).state()==Wire.MuteState.UNAVAILABLE,"missing EssentialsX is not reported as clear");none.disable();
        Path broken=root.resolve("mutes-safe");Files.createDirectories(broken);Files.writeString(broken.resolve("config.yml"),"a:\n\tb");
        FakePaper safe=boot(broken);var staff=safe.join("Admin");safe.muted.add(staff.id);
        yes(ask(safe,staff,nonce,staff.id).state()==Wire.MuteState.MUTED,"mute checks still work in safe mode");safe.disable();
        // Released Paper build with a newer proxy: the unknown question is ignored, never answered or fatal.
        FakePaper old=boot(root.resolve("mutes-old"),FakePaper.released("EloadoaCore-Paper-0.1.7.jar"));var legacy=old.join("Talker");
        yes(old.plugin.isEnabled()&&ask(old,legacy,nonce,legacy.id)==null&&old.log.stream().noneMatch(l->l.startsWith("SEVERE")),"Paper 0.1.7 safely ignores mute questions");old.disable();
    }
    private static Wire.MuteReply ask(FakePaper p,FakePaper.Client via,UUID nonce,UUID about)throws Exception{
        via.sent.clear();
        ((org.bukkit.plugin.messaging.PluginMessageListener)p.plugin).onPluginMessageReceived(Wire.CHANNEL,via.player,Wire.muteQuery(new Wire.MuteQuery(nonce,about)));
        return via.sent.isEmpty()?null:Wire.readMuteReply(via.sent.getFirst());
    }
}
