package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.Wire;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;

/** When profiles reach the disk, and what a failure may cost. */
public final class ProfileSavingTest {
    private static int checks;
    private static Path root;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    static void run()throws Exception{
        root=Files.createTempDirectory("core-saving-");
        burst();stopping();outage();friends();slowDisk();ordering();versions();
        System.out.println("PASS: "+checks+" profile saving, outage, shutdown and ordering checks.");
    }
    private static Path data(String name){return root.resolve(name).resolve("profiles.properties");}
    private static FakeVelocity boot(String name)throws Exception{return new FakeVelocity(root.resolve(name),FakeVelocity.build());}
    private static void kill(FakeVelocity v,FakeVelocity.Client c)throws Exception{v.deliver(c.connection,c.player,Wire.request(new Wire.Request(Wire.Kind.KILL,UUID.randomUUID())));}
    private static long errors(FakeVelocity v){return v.log.stream().filter(l->l.startsWith("ERROR")).count();}
    /** Every save replaces the file, so a new key or time means a new save. */
    private static String stamp(Path file)throws IOException{
        if(Files.notExists(file))return "none";
        var a=Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class);return a.fileKey()+"@"+a.lastModifiedTime().toInstant();
    }
    private static CoreStore open(Path file)throws IOException{return new CoreStore(file,Clock.systemUTC(),50,10,1200,e->{});}
    private static void burst()throws Exception{
        var v=boot("burst");var a=v.join("Alice");v.pass(5000);Path file=data("burst");
        var stamps=new HashSet<String>();stamps.add(stamp(file));
        for(int i=0;i<100;i++){kill(v,a);stamps.add(stamp(file));}
        yes(stamps.size()==1,"100 events write nothing at once, not "+(stamps.size()-1)+" saves");
        yes(v.run(a,"networkprofile").toString().contains("Kills: 100"),"players see unsaved activity at once");
        v.pass(5000);yes(stamps.add(stamp(file))&&open(file).profile(a.id).kills()==100,"one save stores all 100");
        v.pass(5000);v.pass(60000);yes(!stamps.add(stamp(file)),"nothing new means no save");
    }
    private static void stopping()throws Exception{
        var v=boot("stop");var a=v.join("Alice");kill(v,a);v.stop();
        yes(open(data("stop")).profile(a.id).kills()==1,"stopping the proxy saves recent activity");
        var w=boot("crash");var b=w.join("Bob");kill(w,b);w.pass(5000);kill(w,b);
        yes(open(data("crash")).profile(b.id).kills()==1,"a crash keeps everything up to the last save");
    }
    private static void outage()throws Exception{
        var v=boot("outage");var a=v.join("Alice");v.pass(5000);Path file=data("outage"),aside=file.resolveSibling("aside");
        Files.move(file,aside);Files.createDirectory(file);Files.writeString(file.resolve("x"),"x");
        a.seen.clear();kill(v,a);yes(a.seen.isEmpty(),"players are not bothered by a background problem");
        for(int i=0;i<20;i++)v.pass(5000);
        yes(errors(v)==1,"a long outage is logged once, not "+errors(v)+" times");
        kill(v,a);Files.delete(file.resolve("x"));Files.delete(file);Files.move(aside,file);v.pass(5000);
        yes(open(file).profile(a.id).kills()==2,"everything from the outage is saved once the disk works");
        yes(v.log.stream().anyMatch(l->l.contains("saved again")),"recovery is logged");
        try(var left=Files.list(file.getParent())){yes(left.noneMatch(f->f.toString().endsWith(".tmp")),"failed saves leave no files behind");}
        Files.delete(file);Files.createDirectory(file);Files.writeString(file.resolve("x"),"x");kill(v,a);long before=errors(v);v.stop();
        yes(errors(v)>before,"activity lost while stopping is reported");
    }
    private static void friends()throws Exception{
        var v=boot("friends");var a=v.join("Alice");var b=v.join("Bob");Path file=data("friends");
        kill(v,a);v.run(a,"friend add Bob");v.run(b,"friend accept Alice");
        var now=open(file);yes(now.profile(a.id).friends().contains(b.id)&&now.profile(b.id).friends().contains(a.id),"friendship is on disk as soon as players are told");
        yes(now.profile(a.id).kills()==1,"an immediate save carries recent activity");
        var s=open(file);s.combat(a.id,true);Files.delete(file);Files.createDirectory(file);Files.writeString(file.resolve("x"),"x");
        boolean refused=false;try{s.removeFriend(a.id,b.id);}catch(CoreStore.Denied e){refused=true;}
        yes(refused&&s.profile(a.id).friends().contains(b.id)&&s.profile(b.id).friends().contains(a.id),"a failed friend change is refused on both sides");
        Files.delete(file.resolve("x"));Files.delete(file);s.flush();
        yes(open(file).profile(a.id).kills()==2&&open(file).profile(a.id).friends().contains(b.id),"a refused friend change does not lose activity");
    }
    /** Updating from 0.1.8 and rolling back to it must both keep every profile. */
    private static void versions()throws Exception{
        var old=new FakeVelocity(root.resolve("versions"),FakeVelocity.released("EloadoaCore-Velocity-0.1.8.jar"));var a=old.join("Alice");var b=old.join("Bob");
        kill(old,a);old.run(a,"friend add Bob");old.run(b,"friend accept Alice");
        var now=boot("versions");now.online.put(a.id,a);yes(now.run(a,"networkprofile").toString().contains("Kills: 1")&&now.run(a,"friend list").toString().contains("Bob"),"0.1.8 profiles load after updating");
        kill(now,a);now.stop();
        var back=new FakeVelocity(root.resolve("versions"),FakeVelocity.released("EloadoaCore-Velocity-0.1.8.jar"));back.online.put(a.id,a);
        yes(back.run(a,"networkprofile").toString().contains("Kills: 2")&&back.run(a,"friend list").toString().contains("Bob"),"profiles load after rolling back to 0.1.8");
    }
    /** The reason for this design: a slow disk must not hold up chat, parties or profiles. */
    private static void slowDisk()throws Exception{
        var writing=new CountDownLatch(1);var release=new CountDownLatch(1);
        var s=new CoreStore(data("slow"),Clock.systemUTC(),50,10,1200,e->{}){
            @Override void write(Collection<Profile> all)throws IOException{writing.countDown();try{release.await();}catch(InterruptedException e){throw new IOException(e);}super.write(all);}
        };
        UUID a=UUID.randomUUID();s.register(a,"Alice");
        try(var pool=Executors.newCachedThreadPool()){
            var save=pool.submit(s::save);yes(writing.await(5,TimeUnit.SECONDS),"save started");
            var play=pool.submit(()->{s.combat(a,true);return s.profile(a).kills();});
            try{yes(play.get(5,TimeUnit.SECONDS)==1,"activity continues while the disk is busy");}
            catch(TimeoutException e){throw new AssertionError("a slow disk blocks activity");}
            finally{release.countDown();}
            save.get();
        }
        yes(open(data("slow")).profile(a).kills()==0,"the running save holds the state it started with");
        yes(s.save()&&open(data("slow")).profile(a).kills()==1,"a change made during a save goes into the next one");
    }
    /** A background save that started earlier must never replace a newer immediate one. */
    private static void ordering()throws Exception{
        Path file=data("order");var s=open(file);UUID a=UUID.randomUUID(),b=UUID.randomUUID();s.register(a,"Alice");s.register(b,"Bob");
        var stop=new java.util.concurrent.atomic.AtomicBoolean();
        try(var pool=Executors.newCachedThreadPool()){
            var savers=new ArrayList<Future<?>>();
            for(int i=0;i<3;i++)savers.add(pool.submit(()->{while(!stop.get()){s.combat(a,true);s.save();s.flush();}return null;}));
            try{for(int i=0;i<150;i++){
                s.addFriend(a,b);yes(open(file).profile(a).friends().contains(b),"older save replaced a new friendship");
                s.removeFriend(a,b);yes(open(file).profile(b).friends().isEmpty(),"older save restored a removed friendship");
            }}finally{stop.set(true);}
            for(var f:savers)f.get();
        }
        s.flush();yes(open(file).profile(a).equals(s.profile(a)),"disk and memory agree at the end");
    }
}
