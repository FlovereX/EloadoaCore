package dev.eloadoa.core.proxy;

import dev.eloadoa.core.api.*;
import dev.eloadoa.core.protocol.Wire;
import dev.eloadoa.core.protocol.MaintenanceSignal;
import dev.eloadoa.core.protocol.MaintenanceSignal.Status;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class ProxyTests {
    private static int checks;
    static final class TestClock extends Clock{
        Instant time=Instant.parse("2026-12-28T04:59:00Z");
        public Instant instant(){return time;}
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
    }
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    private static void deny(Runnable r,String label){try{r.run();throw new AssertionError("Expected denial: "+label);}catch(CoreStore.Denied e){checks++;}}
    private interface Checked {void run()throws Exception;}
    private static void invalid(Checked r,String label)throws Exception{try{r.run();throw new AssertionError("Expected rejection: "+label);}catch(IOException|IllegalArgumentException e){checks++;}}
    private static void waiting()throws Exception{
        for(Status status:Status.values()){
            yes(FreshArrival.mayQueue(true,status)==(status==Status.LOCKED||status==Status.UNREACHABLE),"fresh join requires last-listed membership and outage");
            yes(!FreshArrival.mayQueue(false,status),"unknown or unlisted UUID cannot enroll");
        }
        UUID nonce=UUID.randomUUID();
        for(byte kind=WaitWire.REQUEST;kind<=WaitWire.UNKNOWN;kind++){
            var packet=WaitWire.decode(WaitWire.encode(kind,nonce));
            yes(packet.kind()==kind&&packet.nonce().equals(nonce),"wire correlation");
        }
        invalid(()->WaitWire.decode(new byte[17]),"short waiting response");
        invalid(()->WaitWire.decode(new byte[19]),"oversized waiting response");
        byte[] invalidVersion=WaitWire.encode(WaitWire.ELIGIBLE,nonce);invalidVersion[0]=2;
        invalid(()->WaitWire.decode(invalidVersion),"wrong waiting version");
        invalid(()->WaitWire.encode((byte)5,nonce),"wrong kind");
        String open=MaintenanceSignal.advertise("Paper 1.21.11",true);
        String locked=MaintenanceSignal.advertise("Paper 1.21.11",false);
        yes(MaintenanceSignal.parse(open)==Status.OPEN,"explicit open marker");
        yes(MaintenanceSignal.parse(locked)==Status.LOCKED,"explicit locked marker");
        yes(MaintenanceSignal.advertise(open,false).equals(locked),"marker replaced, not accumulated");
        for(String invalid:new String[]{null,"Paper 1.21.11","OPEN",open+" suffix","Paper [EloadCoreWait/2:OPEN]",locked+MaintenanceSignal.OPEN})
            yes(MaintenanceSignal.parse(invalid)==Status.UNKNOWN,"unknown/conflicting status fails closed");
        String reason=MaintenanceSignal.KICK_REASON;
        yes(MaintenanceKick.maintenanceReason(Component.text(reason,NamedTextColor.GOLD)),"exact backend reason");
        yes(MaintenanceKick.maintenanceReason(Component.empty().append(Component.text(reason.substring(0,12))).append(Component.text(reason.substring(12)))),"serialized split text");
        yes(!MaintenanceKick.maintenanceReason(Component.text("Banned")),"moderation kick never qualifies");
        yes(!MaintenanceKick.maintenanceReason(Component.text(reason+" extra")),"lookalike reason never qualifies");
        yes(!MaintenanceKick.maintenanceReason(Component.translatable(reason)),"not a literal reason");
        Component maintenanceReason=Component.text(reason);
        yes(MaintenanceKick.eligible(true,true,true,true,maintenanceReason),"only established admitted SMP player qualifies");
        yes(!MaintenanceKick.eligible(false,true,true,true,maintenanceReason),"wrong backend cannot create ticket");
        yes(!MaintenanceKick.eligible(true,false,true,true,maintenanceReason),"login denial never qualifies");
        yes(!MaintenanceKick.eligible(true,true,false,true,maintenanceReason),"unapproved or never-admitted lobby player cannot qualify");
        yes(!MaintenanceKick.eligible(true,true,true,false,maintenanceReason),"explicit transfer permission denial respected");
        yes(!MaintenanceKick.eligible(true,true,true,true,null),"ordinary disconnect does not create ticket");
        yes(!MaintenanceKick.eligible(true,true,true,true,Component.text("Kicked by staff")),"moderation kick cannot create ticket");
        var pending=new ReturnTicket(0);
        yes(!pending.observe(Status.OPEN,0,10000)&&!pending.attempt(10000),"no lobby arrival, no return");
        yes(pending.expired(ReturnTicket.ARRIVE_TIMEOUT)&&!pending.arrive(ReturnTicket.ARRIVE_TIMEOUT),"expired displacement discarded");
        var t=new ReturnTicket(0);
        yes(t.arrive(1000)&&t.stage()==ReturnTicket.Stage.WAITING,"arrived on lobby");
        yes(!t.arrive(1001),"no second arrival");
        yes(!t.observe(Status.OPEN,999,2000),"probe before arrival cannot qualify");
        yes(!t.observe(Status.UNKNOWN,2000,2000)&&!t.attempt(2000),"old backend status cannot return");
        yes(!t.observe(Status.UNREACHABLE,3000,3000)&&!t.attempt(3000),"offline never returns");
        yes(!t.observe(Status.LOCKED,4000,4000)&&!t.attempt(4000),"explicit lock never returns");
        yes(t.observe(Status.OPEN,5000,5000)&&t.stage()==ReturnTicket.Stage.CONFIRMING,"first open announces countdown");
        yes(!t.attempt(5000),"first open no transfer");
        yes(!t.observe(Status.OPEN,6000,14999)&&!t.attempt(14999),"wait full warning period");
        yes(!t.observe(Status.LOCKED,15000,15000)&&t.stage()==ReturnTicket.Stage.WAITING,"relock cancels readiness");
        yes(t.observe(Status.OPEN,25000,25000),"new confirmation after relock");
        yes(!t.observe(Status.OPEN,35000,35000)&&t.stage()==ReturnTicket.Stage.READY,"second open after countdown");
        yes(t.attempt(35000)&&t.stage()==ReturnTicket.Stage.ATTEMPTING,"one normal connection attempt");
        yes(!t.attempt(35001)&&!t.observe(Status.OPEN,45000,45000),"no retries or duplicate attempts");
        yes(t.expired(65000),"hung connection expires");
        var longWait=new ReturnTicket(0);yes(longWait.arrive(0)&&longWait.expired(ReturnTicket.WAIT_TIMEOUT),"bounded queue lifetime");
        Path configDir=Files.createTempDirectory("eloadoa-wait-config");
        try{
            var file=configDir.resolve("config.properties");
            Files.writeString(file,"enabled-servers=eloadoa\n");
            CoreConfig config=CoreConfig.read(configDir);
            yes(config.waitingEnabled()&&config.waitingSmp().equals("eloadoa")&&config.waitingLobby().equals("verify"),"existing config gets compatible defaults");
            Files.writeString(file,"maintenance-wait.enabled=false\n");
            yes(!CoreConfig.read(configDir).waitingEnabled(),"explicit waiting opt-out");
            Files.writeString(file,"maintenance-wait.smp=verify\nmaintenance-wait.lobby=verify\n");
            invalid(()->CoreConfig.read(configDir),"same backend not an eligible fallback");
            Files.writeString(file,"maintenance-wait.enabled=maybe\n");
            invalid(()->CoreConfig.read(configDir),"invalid boolean rejected");
        }finally{Files.deleteIfExists(configDir.resolve("config.properties"));Files.deleteIfExists(configDir);}
    }
    public static void main(String[] args)throws Exception{
        waiting();
        FriendlyFireTest.run();
        for(int i=1;i<=Progression.MAX_LEVEL;i++){
            yes(Progression.level(Progression.threshold(i))==i,"level threshold "+i);
            if(i>1)yes(Progression.level(Progression.threshold(i)-1)==i-1,"prior level "+i);
        }
        yes(Progression.percent(50)==50,"halfway progress");
        yes(Progression.percent(Progression.MAX_XP)==100,"max level");
        Path root=Files.createTempDirectory("eloadoacore-test");
        Path file=root.resolve("profiles.properties");
        var errors=new AtomicInteger();var clock=new TestClock();
        var s=new CoreStore(file,clock,2,10,25,e->errors.incrementAndGet());
        var social=new SocialService(s,clock,60,3);
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID(),d=UUID.randomUUID(),e=UUID.randomUUID();
        s.register(a,"Alice");s.register(b,"Bob");s.register(c,"Cara");s.register(d,"Dan");s.register(e,"Eve");
        yes(s.size()==5&&s.profile(a).xp()==0&&s.profile(a).joined()==clock.millis(),"registration");
        long first=s.profile(a).joined();
        s.register(a,"AliceNew");yes(s.profile(a).name().equals("AliceNew")&&s.profile(a).joined()==first,"UUID identity rename keeps join date");
        deny(()->social.friendRequest(a,a),"no self friendship");
        social.friendRequest(a,b);yes(social.requests(b).equals(List.of(a)),"incoming request");
        deny(()->social.friendRequest(a,b),"no duplicate");
        deny(()->social.friendRequest(b,a),"reverse request not duplicated");
        deny(()->social.acceptFriend(c,a),"no unsolicited accept");
        social.acceptFriend(b,a);yes(s.profile(a).friends().contains(b)&&s.profile(b).friends().contains(a),"mutual friendship");
        deny(()->social.friendRequest(a,b),"existing friend");
        yes(!social.togglePrivacy(c),"privacy disabled");
        deny(()->social.friendRequest(a,c),"privacy enforced");
        yes(social.togglePrivacy(c),"privacy enabled");
        social.friendRequest(a,c);social.declineFriend(c,a);yes(social.requests(c).isEmpty(),"decline removes request");
        social.friendRequest(a,c);clock.time=clock.time.plusSeconds(61);deny(()->social.acceptFriend(c,a),"expired request");
        social.friendRequest(a,c);social.acceptFriend(c,a);
        deny(()->social.friendRequest(a,d),"friend cap");
        social.removeFriend(a,c);yes(!s.profile(c).friends().contains(a)&&!s.profile(a).friends().contains(c),"remove mutual");
        social.friendRequest(a,d);social.disconnected(a);deny(()->social.acceptFriend(d,a),"disconnect cancels request");
        social.friendRequest(d,e);social.togglePrivacy(e);deny(()->social.acceptFriend(e,d),"privacy cancels outstanding request");
        social.togglePrivacy(e);
        // Party creation, capacity, leader-only actions, transfer, kick and disband.
        var party=social.invite(a,b);yes(party.members().equals(List.of(a)),"leader auto creates party");
        deny(()->social.invite(a,b),"duplicate party invite");
        social.acceptParty(b,a);deny(()->social.invite(b,c),"member cannot invite");
        social.invite(a,c);social.acceptParty(c,a);
        deny(()->social.invite(a,d),"party full");
        deny(()->social.kick(b,c),"nonleader kick");
        deny(()->social.leave(d),"nonmember leave");
        social.kick(a,c);yes(social.party(c).isEmpty(),"kick removed membership");
        social.invite(a,d);social.transfer(a,b);
        deny(()->social.acceptParty(d,a),"old leader's invites invalidated");
        social.invite(b,d);social.acceptParty(d,b);
        social.disconnected(b);yes(social.party(a).orElseThrow().leader().equals(a),"disconnect transfers leadership");
        yes(social.party(b).isEmpty(),"disconnect removes party membership");
        deny(()->social.disband(d),"member cannot disband");
        social.disband(a);yes(social.party(d).isEmpty(),"disband clears roster");
        social.invite(a,c);clock.time=clock.time.plusSeconds(61);deny(()->social.acceptParty(c,a),"expired party invite");social.leave(a);
        // XP cap, partial award, reset and max-level behavior.
        yes(s.active(a).awarded()==10&&s.active(a).awarded()==10&&s.active(a).awarded()==5,"partial award at cap");
        yes(s.active(a).awarded()==0&&s.profile(a).minutes()==4&&s.profile(a).xp()==25,"active minutes continue after cap");
        s.combat(a,true);s.combat(a,false);s.combat(b,false);
        s.seen(a);s.flush();
        var restored=new CoreStore(file,clock,2,10,25,e2->{});
        yes(restored.profile(a).friends().contains(b)&&restored.profile(b).friends().contains(a),"friendship survives restart");
        yes(restored.profile(a).minutes()==4&&restored.profile(a).kills()==1&&restored.profile(a).deaths()==1,"stats survive restart");
        yes(restored.earnedToday(a)==25&&restored.active(a).awarded()==0,"XP ledger survives restart");
        yes(restored.profile(a).joined()==first&&restored.profile(a).seen()>=first,"timestamps preserved");
        clock.time=clock.time.plusSeconds(86400);
        yes(restored.earnedToday(a)==0&&restored.active(a).awarded()==10,"Eastern daily reset");
        clock.time=clock.time.minusSeconds(86400);
        yes(restored.earnedToday(a)==10&&restored.active(a).awarded()==10,"clock rewind doesn't reset ledger");
        var snapshot=new SocialService(restored,clock,60,3).snapshot(a,u->u.equals(b));
        yes(snapshot.friends().size()==1&&snapshot.friends().getFirst().online(),"snapshot contacts");
        yes(snapshot.party().isEmpty(),"parties not persisted");
        UUID nonce=UUID.randomUUID();
        var request=new Wire.Request(Wire.Kind.ACTIVE,nonce);
        yes(Wire.readRequest(Wire.request(request)).equals(request),"request round trip");
        var response=new Wire.Response(nonce,snapshot);
        yes(Wire.readResponse(Wire.response(response)).equals(response),"response round trip");
        invalid(()->Wire.readRequest(new byte[Wire.MAX_BYTES+1]),"oversize");
        invalid(()->Wire.readRequest(new byte[]{2,0}),"version mismatch");
        invalid(()->Wire.readRequest(new byte[]{1,100}),"unknown opcode");
        invalid(()->Wire.readRequest(Arrays.copyOf(Wire.request(request),5)),"truncated");
        invalid(()->Wire.readRequest(Arrays.copyOf(Wire.request(request),19)),"trailing data");
        invalid(()->Wire.readResponse(Wire.request(request)),"wrong packet direction");
        invalid(()->Wire.readResponse(Arrays.copyOf(Wire.response(response),Wire.response(response).length-1)),"truncated response");
        invalid(()->new NetworkProfile(a,"Alice",0,0,0,0,0,0,0,10,true,List.of(new NetworkProfile.Contact(a,"Alice",true)),List.of()),"self contact");
        invalid(()->new NetworkProfile(a,"Alice",0,0,0,0,0,0,0,10,true,List.of(),List.of(new NetworkProfile.PartyMember(b,"Bob",true))),"party missing self");
        var time=new AtomicLong(1000);var gate=new MessageGate(time::get);
        yes(gate.allow(a,request),"first activity accepted");
        yes(!gate.allow(a,request),"nonce replay denied");
        yes(!gate.allow(a,new Wire.Request(Wire.Kind.ACTIVE,UUID.randomUUID())),"activity flood denied");
        time.addAndGet(55_000);yes(gate.allow(a,new Wire.Request(Wire.Kind.ACTIVE,UUID.randomUUID())),"next eligible interval");
        var read=new Wire.Request(Wire.Kind.PROFILE,UUID.randomUUID());
        yes(gate.allow(a,read)&&!gate.allow(a,read),"profile nonce replay");
        time.addAndGet(500);yes(gate.allow(a,new Wire.Request(Wire.Kind.PROFILE,UUID.randomUUID())),"profile rate interval");
        time.addAndGet(121_000);gate.prune();yes(gate.allow(a,request),"old short-window history removed");
        // Atomic write failure leaves both sides unchanged.
        Files.delete(file);Files.createDirectory(file);
        long before=restored.profile(a).xp();
        deny(()->restored.removeFriend(a,b),"failed friendship write");
        yes(restored.profile(a).xp()==before&&restored.profile(a).friends().contains(b)&&restored.profile(b).friends().contains(a),"failure leaves memory intact");
        Files.delete(file);
        Path corrupt=root.resolve("bad.properties");Files.writeString(corrupt,"schema=1\nplayers=wrong\n");
        invalid(()->new CoreStore(corrupt,clock,2,10,25,x->{}),"refuses corrupt file");
        yes(Files.readString(corrupt).equals("schema=1\nplayers=wrong\n"),"corrupt data left untouched");
        // Large test reward, use 1000 XP/min and new simulated days to reach cap.
        var max=new CoreStore(root.resolve("max.properties"),clock,2,1000,100000,x->{});max.register(a,"Alice");
        for(int day=0;day<3;day++){for(int n=0;n<100;n++)max.active(a);clock.time=clock.time.plusSeconds(86400);}
        yes(max.profile(a).xp()==Progression.MAX_XP,"XP capped at max level");
        yes(max.active(a).awarded()==0&&max.profile(a).minutes()==301,"max continues activity tracking");
        // Default Floodgate names remain separate from their Java counterparts.
        Path crossFile=root.resolve("cross.properties");
        var cross=new CoreStore(crossFile,clock,100,10,25,x->{});
        var crossSocial=new SocialService(cross,clock,60,8);
        cross.register(a,"Alice");cross.register(b,".Alice");cross.register(c,".한글_Name");
        yes(cross.byName("Alice").orElseThrow().id().equals(a)&&cross.byName(".alice").orElseThrow().id().equals(b),"distinct Java and Bedrock names");
        cross.active(b);crossSocial.friendRequest(a,b);crossSocial.acceptFriend(b,a);
        crossSocial.invite(b,a);crossSocial.acceptParty(a,b);
        var bedrock=crossSocial.snapshot(b,u->true);
        var javaProfile=crossSocial.snapshot(a,u->true);
        yes(Wire.readResponse(Wire.response(new Wire.Response(nonce,bedrock))).profile().equals(bedrock),"Bedrock profile and mixed party round trip");
        yes(Wire.readResponse(Wire.response(new Wire.Response(nonce,javaProfile))).profile().equals(javaProfile),"Java profile with Bedrock contact round trip");
        cross.register(b,".New_Name");cross.flush();var crossRestart=new CoreStore(crossFile,clock,100,10,25,x->{});
        yes(crossRestart.profile(b).name().equals(".New_Name")&&crossRestart.profile(b).xp()==10&&crossRestart.profile(b).friends().contains(a),"Bedrock rename and XP/friends persist");
        yes(crossRestart.profile(c).name().equals(".한글_Name")&&crossRestart.profile(a).name().equals("Alice"),"Unicode and Java names persist unchanged");
        for(String unsupported:List.of(".","..Name","Name With Space",".Name Space",".Bad\nName",".Bad§Name",".Bad&Name","A".repeat(17),"."+"A".repeat(33))) {
            invalid(()->NetworkProfile.requireName(unsupported),"invalid name "+unsupported);
            deny(()->crossRestart.register(b,unsupported),"invalid rename refused");
        }
        yes(crossRestart.profile(b).name().equals(".New_Name"),"invalid renames do not corrupt stored profile");
        yes(NetworkProfile.validName(".Name#1234")&&NetworkProfile.validName("Java_Player"),"supported tag suffix and Java name");
        String longName="."+"한".repeat(32);
        List<NetworkProfile.Contact> contacts=new ArrayList<>();
        for(int i=0;i<100;i++)contacts.add(new NetworkProfile.Contact(UUID.randomUUID(),longName,true));
        List<NetworkProfile.PartyMember> members=new ArrayList<>();
        members.add(new NetworkProfile.PartyMember(a,longName,true));
        for(int i=0;i<7;i++)members.add(new NetworkProfile.PartyMember(UUID.randomUUID(),longName,false));
        var full=new NetworkProfile(a,longName,0,0,0,0,0,0,0,10,true,contacts,members);
        yes(Wire.readResponse(Wire.response(new Wire.Response(nonce,full))).profile().equals(full),"maximum bounded Floodgate roster fits wire");
        System.out.println("PASS: "+checks+" proxy, storage, social, protocol, progression and waiting checks.");
        PartyChatTest.run();
        ProfileSavingTest.run();
    }
}
