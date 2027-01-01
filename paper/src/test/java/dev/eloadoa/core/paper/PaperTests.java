package dev.eloadoa.core.paper;

import dev.eloadoa.core.api.*;
import dev.eloadoa.core.protocol.Wire;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class PaperTests {
    private static int checks;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    public static void main(String[] args)throws Exception{
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        ActiveSampler sampler=new ActiveSampler();
        sampler.mark(a,0);yes(!sampler.sample(a,"world",1000),"first sample baseline");
        sampler.mark(a,30000);yes(sampler.sample(a,"world",61000),"qualifying active minute");
        yes(!sampler.sample(a,"world",121000),"AFK not counted");
        sampler.mark(a,130000);yes(!sampler.sample(a,"world_nether",181000),"world transition baseline");
        sampler.mark(a,200000);yes(!sampler.sample(a,"world_nether",211000),"rapid sample denied");
        sampler.mark(a,233000);yes(!sampler.sample(a,"world_nether",340000),"lag no catch-up");
        sampler.mark(a,350000);yes(!sampler.sample(a,null,400000),"ineligible resets");
        sampler.mark(a,410000);yes(!sampler.sample(a,"world",460000),"new baseline");
        sampler.mark(a,470000);yes(sampler.sample(a,"world",520000),"active after baseline");
        sampler.reset(a);yes(!sampler.sample(a,"world",580000),"reset preserves no partial time");
        var clock=new AtomicLong(100);
        ProfileCache cache=new ProfileCache(clock::get);
        var profile=new NetworkProfile(a,"Alice",50,5,2,3,0,0,50,1200,true,List.of(new NetworkProfile.Contact(b,"Bob",true)),List.of());
        var wrong=new NetworkProfile(b,"Bob",0,0,0,0,0,0,0,1200,true,List.of(),List.of());
        yes(cache.cachedProfile(a).isEmpty(),"no fabricated data");
        var r=cache.request(a).orElseThrow();
        yes(cache.request(a).isEmpty(),"coalesces pending request");
        yes(!cache.accept(a,new Wire.Response(UUID.randomUUID(),profile)),"mismatched nonce denied");
        yes(!cache.accept(a,new Wire.Response(r.nonce(),wrong)),"mismatched UUID denied");
        yes(cache.accept(a,new Wire.Response(r.nonce(),profile))&&cache.cachedProfile(a).orElseThrow().equals(profile),"valid response");
        yes(!cache.accept(a,new Wire.Response(r.nonce(),profile)),"duplicate response denied");
        yes(cache.apiVersion()==1,"API version");
        var second=cache.request(a).orElseThrow();clock.addAndGet(8001);
        yes(!cache.accept(a,new Wire.Response(second.nonce(),profile)),"late response rejected");
        yes(cache.expire(a,second.nonce()),"timeout cleared");
        yes(cache.request(a).isPresent(),"retry allowed");
        clock.addAndGet(90001);yes(cache.cachedProfile(a).isEmpty(),"expired snapshots hidden");
        var third=cache.request(a).orElseThrow();cache.reset(a);
        yes(!cache.accept(a,new Wire.Response(third.nonce(),profile)),"logout invalidates token");
        cache.request(a);cache.clear();yes(cache.cachedProfile(a).isEmpty()&&cache.request(a).isPresent(),"shutdown clears cache");
        market();
        maintenance();
        restart();
        // Sleep votes exclude AFK/spectators before counting, round up, and require actual deep sleep.
        var solo=new SleepVote.Tally(1,1,1,0,1);
        yes(solo.required(51)==1&&solo.deepQuorum(51),"solo sleep");
        var empty=new SleepVote.Tally(0,0,0,3,1);
        yes(!empty.quorum(51)&&empty.required(51)==0,"no active voters cannot skip");
        yes(new SleepVote.Tally(10,5,5,0,5).required(51)==6,"strict majority rounds up");
        yes(!new SleepVote.Tally(10,5,5,0,5).quorum(51),"half is insufficient");
        var majority=new SleepVote.Tally(10,6,6,0,6);
        yes(majority.deepQuorum(51)&&majority.nativePercentage(51,10)==51,"majority native quorum");
        var afk=new SleepVote.Tally(2,2,2,8,3);
        yes(afk.required(51)==2&&afk.nativePercentage(51,10)==20,"AFK exclusion needs adjusted native percentage");
        yes(!new SleepVote.Tally(2,1,1,8,5).quorum(51),"AFK sleepers do not add votes");
        var shallow=new SleepVote.Tally(3,2,1,0,2);
        yes(shallow.quorum(51)&&!shallow.deepQuorum(51),"shallow sleep never arms");
        SleepVote.Countdown vote=new SleepVote.Countdown();
        yes(vote.remaining(majority,51,100,10)==100,"countdown starts");
        yes(!vote.ready(majority,51,100,109),"must wait full countdown");
        yes(vote.ready(majority,51,100,110),"countdown ready at boundary");
        yes(!vote.ready(new SleepVote.Tally(11,5,5,0,5),51,100,111),"join or leave invalidates quorum");
        yes(vote.remaining(majority,51,100,115)==100,"restored quorum starts fresh");
        yes(!vote.ready(shallow,51,100,215),"countdown cannot bypass deep sleep");
        yes(vote.ready(majority,51,100,215),"deep quorum allows native sleep");
        vote.reset();
        yes(!vote.ready(empty,51,0,220),"zero countdown still requires real sleepers");
        yes(vote.ready(solo,51,0,225),"zero countdown with real deep sleep");
        System.out.println("PASS: "+checks+" Paper sampler, profile cache, market, sleep, restart and maintenance checks.");
        PluginTest.run();
    }
    private static void maintenance(){
        yes(ShutdownPlan.parse("30s").orElseThrow()==30,"minimum shutdown duration");
        yes(ShutdownPlan.parse("5m").orElseThrow()==300,"minute syntax");
        yes(ShutdownPlan.parse("24h").orElseThrow()==86400,"maximum shutdown duration");
        for(String bad:List.of("0s","29s","25h","-5m","99999h","1","5.5m","cancel","999999m","5ms"))
            yes(ShutdownPlan.parse(bad).isEmpty(),"invalid duration "+bad);
        var plan=new ShutdownPlan(300,1000,100000,false);
        yes(plan.remaining(1000)==300&&plan.deadlineMs==400000&&!plan.previouslyLocked,"initial plan");
        yes(plan.remaining(1500)==300&&plan.remaining(2000)==299,"ceil seconds");
        yes(!plan.warning(299)&&plan.warning(180)&&!plan.warning(180),"threshold only once");
        yes(plan.warning(59)&&!plan.warning(58),"lag crosses threshold without replay");
        yes(plan.warning(5)&&plan.warning(4)&&plan.warning(3)&&plan.warning(2)&&plan.warning(1),"final countdown");
        yes(!plan.warning(0)&&plan.remaining(301000)==0&&plan.remaining(999999)==0,"bounded expiry");
        yes(ShutdownPlan.display(3661).equals("01:01:01"),"duration formatting");
        var locked=new ShutdownPlan(30,0,0,true);
        yes(locked.previouslyLocked,"cancel preserves prior lock");
        try{
            java.nio.file.Path dir=java.nio.file.Files.createTempDirectory("eloadoa-maintenance-test");
            java.nio.file.Path file=dir.resolve("maintenance-state.txt");
            try{
                yes(!MaintenanceLock.read(file),"missing lock defaults open");
                MaintenanceLock.write(file,true);
                yes(MaintenanceLock.read(file),"lock persists across reload");
                MaintenanceLock.write(file,false);
                yes(!MaintenanceLock.read(file),"explicit reopen persists");
                java.nio.file.Files.writeString(file,"broken");
                try{MaintenanceLock.read(file);throw new AssertionError("invalid lock accepted");}catch(java.io.IOException expected){yes(true,"corrupt lock rejected");}
                MaintenanceLock.write(file,true);
                yes(MaintenanceLock.read(file),"explicit repair works");
            }finally{java.nio.file.Files.deleteIfExists(file);java.nio.file.Files.deleteIfExists(dir);}
        }catch(java.io.IOException e){throw new AssertionError(e);}
    }
    private static void restart(){
        var plan=new ShutdownPlan(30,100,10000,false,true);
        yes(plan.restart&&plan.action().equals("restart")&&!plan.previouslyLocked,"restart distinct from shutdown");
        yes(!new ShutdownPlan(30,0,0,true).restart,"shutdown does not restart");
        long now=2000000;
        String token="aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
        var open=new RestartHandoff.Intent(token,false,now);
        yes(RestartHandoff.parse(open.encode(),token,now).orElseThrow().equals(open),"bound wrapper marker");
        yes(RestartHandoff.parse(open.encode(),"bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee",now).isEmpty(),"another launch cannot resume");
        yes(RestartHandoff.parse(open.encode(),null,now).isEmpty(),"manual start cannot consume wrapper resume");
        yes(RestartHandoff.parse(open.encode(),token,now+RestartHandoff.MAX_AGE_MS+1).isEmpty(),"expired handoff rejected");
        yes(RestartHandoff.parse(open.encode(),token,now-1).isEmpty(),"future handoff rejected");
        var panel=new RestartHandoff.Intent(RestartHandoff.PANEL,true,now);
        yes(RestartHandoff.parse(panel.encode(),"panel",now).orElseThrow().previouslyLocked(),"prior lock persists after panel restart");
        for(String bad:List.of("panel invalid 2000000","panel open -2000000","panel open 2000000 extra","panel open 99999999999999999","panel open 0","panel open 2000000\nextra"))
            yes(RestartHandoff.parse(bad,"panel",now).isEmpty(),"invalid restart marker");
        try {
            var dir=java.nio.file.Files.createTempDirectory("eloadoa-restart-test");
            var path=dir.resolve(RestartHandoff.PANEL_FILE);
            try{
                yes(RestartHandoff.consume(path,"panel",now).isEmpty(),"no request no reopen");
                RestartHandoff.write(path,panel);
                yes(RestartHandoff.consume(path,"panel",now).orElseThrow().equals(panel),"consume panel intent");
                yes(!java.nio.file.Files.exists(path)&&RestartHandoff.consume(path,"panel",now).isEmpty(),"one use only");
                RestartHandoff.write(path,open);
                yes(RestartHandoff.consume(path,"panel",now).isEmpty()&&!java.nio.file.Files.exists(path),"unmatched consumed without approval");
                java.nio.file.Files.writeString(path,"b".repeat(200));
                yes(RestartHandoff.consume(path,"panel",now).isEmpty()&&!java.nio.file.Files.exists(path),"oversized marker rejected");
            }finally{java.nio.file.Files.deleteIfExists(path);java.nio.file.Files.deleteIfExists(dir);}
        }catch(java.io.IOException e){throw new AssertionError(e);}
        var zone=java.time.ZoneId.of("America/New_York");
        var start=java.time.ZonedDateTime.of(2027,1,1,5,0,0,0,zone);
        var daily=new DailyRestart(zone,java.time.LocalTime.of(6,0),300);
        daily.start(start.toInstant());
        yes(daily.next().contains("2027-01-01T06:00"),"next local restart");
        yes(!daily.due(start.plusMinutes(54).toInstant()),"before warning");
        yes(daily.due(start.plusMinutes(55).toInstant()),"warning window triggers");
        yes(!daily.due(start.plusMinutes(55).plusSeconds(1).toInstant()),"same daily occurrence never replays");
        yes(daily.next().contains("2027-01-02T06:00"),"next day after trigger");
        daily.start(start.plusMinutes(56).toInstant());
        yes(daily.next().contains("2027-01-02T06:00"),"startup inside warning skips occurrence");
        daily.start(start.toInstant());
        yes(!daily.due(start.plusMinutes(56).toInstant()),"missed window not caught up");
        var dst=java.time.ZonedDateTime.of(2027,3,13,7,0,0,0,zone);
        daily.start(dst.toInstant());
        yes(daily.next().contains("2027-03-14T06:00-04:00"),"daily schedule follows Eastern daylight saving");
    }
    private static void market(){
        var clock=new AtomicLong(0);
        var price=new java.util.concurrent.atomic.AtomicReference<>(new java.math.BigDecimal("0.50"));
        var opened=new AtomicLong(0);
        var fail=new java.util.concurrent.atomic.AtomicBoolean(false);
        MarketCatalog catalog=new MarketCatalog(List.of("DIAMOND","RAW_COPPER","RAW_COPPER","DIRT","FREE","SWORD"),clock::get,()->{
            opened.incrementAndGet();
            return material->{
                if(fail.get())throw new IllegalStateException("provider unavailable");
                return switch(material){
                    case "RAW_COPPER" -> new MarketCatalog.Price(material,price.get(),64,false,"$",false);
                    case "DIAMOND" -> new MarketCatalog.Price(material,new java.math.BigDecimal("25"),64,false,"$",false);
                    case "FREE" -> new MarketCatalog.Price(material,java.math.BigDecimal.ZERO,64,false,"$",false);
                    case "SWORD" -> new MarketCatalog.Price(material,new java.math.BigDecimal("2.125"),1,true," coins",true);
                    default -> null;
                };
            };
        },15000);
        yes(catalog.snapshot().state()==MarketCatalog.State.UNAVAILABLE,"no invented initial price");
        catalog.request();catalog.request();
        yes(opened.get()==1&&catalog.loading(),"one scan shared between players");
        while(catalog.loading())catalog.tick();
        var snapshot=catalog.snapshot();
        yes(snapshot.state()==MarketCatalog.State.READY,"live price scan ready");
        yes(snapshot.prices().size()==4,"only configured prices, deduplicated; free prices included");
        yes(snapshot.prices().get(0).material().equals("DIAMOND"),"stable alphabetic catalog");
        var copper=snapshot.prices().stream().filter(p->p.material().equals("RAW_COPPER")).findFirst().orElseThrow();
        yes(copper.format(copper.unit()).equals("$0.50")&&copper.format(copper.stack()).equals("$32.00"),"exact unit and stack prices");
        var sword=snapshot.prices().stream().filter(p->p.material().equals("SWORD")).findFirst().orElseThrow();
        yes(sword.stackSize()==1&&sword.stackOnly()&&sword.format(sword.stack()).equals("2.125 coins"),"nonstandard stack, suffix, fractional price");
        yes(snapshot.lastPage(3)==1&&snapshot.page(0,3).size()==3&&snapshot.page(1,3).size()==1,"pagination");
        yes(snapshot.page(100,3).size()==1&&snapshot.page(-1,3).size()==3,"page bounds");
        price.set(new java.math.BigDecimal("0.75"));catalog.request();
        yes(opened.get()==1,"cooldown prevents repeated reads");
        clock.set(15000);catalog.request();
        yes(catalog.snapshot().prices().isEmpty()&&catalog.loading(),"no stale prices during refresh");
        while(catalog.loading())catalog.tick();
        yes(catalog.snapshot().prices().stream().anyMatch(p->p.material().equals("RAW_COPPER")&&p.unit().equals(price.get())),"live price change appears");
        fail.set(true);clock.set(30000);catalog.request();while(catalog.loading())catalog.tick();
        yes(catalog.snapshot().state()==MarketCatalog.State.UNAVAILABLE&&catalog.snapshot().prices().isEmpty()&&catalog.failure()!=null,"failure clears partial and old prices");
        catalog.request();yes(opened.get()==3,"failure retry cooldown");
        fail.set(false);clock.set(45000);catalog.request();while(catalog.loading())catalog.tick();
        yes(catalog.snapshot().state()==MarketCatalog.State.READY,"recovers on next eligible request");
        catalog.invalidate();yes(!catalog.loading()&&catalog.snapshot().prices().isEmpty(),"dependency disable clears catalog");
        var empty=new MarketCatalog(List.of("DIRT"),clock::get,()->m->null,15000);
        empty.request();while(empty.loading())empty.tick();
        yes(empty.snapshot().state()==MarketCatalog.State.READY&&empty.snapshot().prices().isEmpty(),"true empty list distinguished from failure");
        var many=new MarketCatalog(java.util.stream.IntStream.range(0,200).mapToObj(Integer::toString).toList(),clock::get,()->m->null,15000);
        many.request();yes(!many.tick()&&many.loading(),"large scan spread across ticks");
        while(many.loading())many.tick();
        yes(many.snapshot().state()==MarketCatalog.State.READY,"bounded scan completes");
        boolean rejected=false;try{new MarketCatalog.Price("BAD",java.math.BigDecimal.ONE.negate(),64,false,"$",false);}catch(IllegalArgumentException e){rejected=true;}
        yes(rejected,"negative prices cannot enter catalog");
    }
}
