package dev.eloadoa.core.proxy;

import com.velocitypowered.api.event.connection.DisconnectEvent;
import dev.eloadoa.core.protocol.Wire;
import dev.eloadoa.core.protocol.Wire.MuteState;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Party chat against EssentialsX mutes, driven through the real proxy plugin. */
public final class PartyChatTest {
    private static int checks,folders;
    private static Path root;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    private record Party(FakeVelocity proxy,FakeVelocity.Client a,FakeVelocity.Client b){
        /** Sends one message and returns the question the backend received, or null. */
        Wire.MuteQuery say(String line)throws Exception{
            int before=a.questions().size();b.seen.clear();proxy.run(a,line);
            var asked=a.questions();return asked.size()==before?null:asked.getLast();
        }
    }
    private static Party party(String... taken)throws Exception{
        FakeVelocity v=new FakeVelocity(root.resolve("p"+folders++),FakeVelocity.build(),taken);
        var a=v.join("Alice");var b=v.join(".Bedrock");
        v.run(a,"party invite .Bedrock");v.run(b,"party accept Alice");
        yes(b.saw("joined the party"),"party set up "+a.seen+b.seen+v.log);return new Party(v,a,b);
    }
    static void run()throws Exception{
        root=Files.createTempDirectory("core-party-");
        bounds();routes();spoofing();spam();changes();failures();duplicateLogin();compatibility();
        System.out.println("PASS: "+checks+" party chat mute, protocol abuse, duplicate login and compatibility checks.");
    }
    private static void bounds(){
        var now=new java.util.concurrent.atomic.AtomicLong(50);MuteChecks m=new MuteChecks(now::get);
        UUID a=UUID.randomUUID(),party=UUID.randomUUID();Object link=new Object();
        var p=m.open(a,link,party,"hi");now.addAndGet(MuteChecks.TIMEOUT_MS);
        yes(m.accept(a,link,new Wire.MuteReply(p.nonce(),a,MuteState.CLEAR)).isEmpty(),"answer at the deadline is too late even before the timer runs");
        m.open(UUID.randomUUID(),link,party,"other");yes(m.cancel(p),"another player's message never hides an expired one from its sender");
        var next=m.open(a,link,party,"again");yes(!next.nonce().equals(p.nonce())&&!m.cancel(p)&&m.cancel(next),"old timer cannot cancel a newer question");
        m=new MuteChecks(now::get);
        for(int i=0;i<MuteChecks.MAX_PENDING;i++)p=m.open(UUID.randomUUID(),link,party,"x");
        boolean full=false;try{m.open(a,link,party,"x");}catch(CoreStore.Denied e){full=true;}
        yes(full&&m.size()==MuteChecks.MAX_PENDING,"open questions are capped network-wide");
        m.cancel(p);m.open(a,link,party,"x");yes(m.size()==MuteChecks.MAX_PENDING,"a finished question frees its space");
    }
    private static void routes()throws Exception{
        for(String route:List.of("pchat","partychat","party chat","eparty chat")){
            Party p=party();var q=p.say(route+" secret words");
            yes(q!=null&&q.player().equals(p.a.id),"/"+route+" asks about the sender");
            yes(!p.b.saw("secret"),"/"+route+" waits for the answer");
            yes(p.a.toBackend.stream().noneMatch(m->new String(m,StandardCharsets.ISO_8859_1).contains("secret")),"/"+route+" text never leaves the proxy");
            p.proxy.answer(p.a,q,MuteState.MUTED);
            yes(!p.b.saw("secret")&&p.a.saw("muted"),"/"+route+" refuses a muted player and says why");
            p=party();q=p.say(route+" secret words");p.proxy.answer(p.a,q,MuteState.CLEAR);
            yes(p.b.saw("Alice: secret words")&&p.a.saw("Alice: secret words"),"/"+route+" delivers for an unmuted player");
        }
        Party p=party("pchat");var q=p.say("ecpchat secret words");yes(q!=null&&!p.b.saw("secret"),"fallback command is checked too");
        // Bedrock names contain a dot; identity is the UUID, never the name.
        p=party();int before=p.b.questions().size();p.proxy.run(p.b,"pchat from bedrock");q=p.b.questions().get(before);
        p.proxy.answer(p.b,q,MuteState.CLEAR);yes(p.a.saw(".Bedrock: from bedrock"),"Bedrock player can chat");
    }
    private static void spoofing()throws Exception{
        Party p=party();var v=p.proxy;var q=p.say("pchat secret words");
        byte[] right=Wire.muteReply(new Wire.MuteReply(q.nonce(),p.a.id,MuteState.CLEAR));
        yes(v.deliver(p.a.player,p.a.connection,right)&&!p.b.saw("secret"),"reply sent by the player's client is dropped and not forwarded");
        v.deliver(p.a.connection,p.a.player,Wire.muteReply(new Wire.MuteReply(UUID.randomUUID(),p.a.id,MuteState.CLEAR)));yes(!p.b.saw("secret"),"wrong nonce rejected");
        v.deliver(p.a.connection,p.a.player,Wire.muteReply(new Wire.MuteReply(q.nonce(),p.b.id,MuteState.CLEAR)));yes(!p.b.saw("secret"),"wrong player rejected");
        v.deliver(p.b.connection,p.b.player,right);yes(!p.b.saw("secret"),"reply over another player's connection rejected");
        v.deliver(v.connection(p.a,"eloadoa"),p.a.player,right);yes(!p.b.saw("secret"),"reply from a connection that is no longer active rejected");
        v.deliver(v.connection(p.a,"sevencrowns"),p.a.player,right);yes(!p.b.saw("secret"),"reply from a backend that is not enabled rejected");
        for(byte[] bad:List.of(Arrays.copyOf(right,right.length-1),Arrays.copyOf(right,right.length+1),new byte[]{1,22}))v.deliver(p.a.connection,p.a.player,bad);
        byte[] state=right.clone();state[state.length-1]=9;v.deliver(p.a.connection,p.a.player,state);yes(!p.b.saw("secret"),"malformed replies rejected");
        v.deliver(p.a.connection,p.a.player,right);yes(p.b.saw("secret"),"none of the bad replies cancelled the real one");
        p.b.seen.clear();v.deliver(p.a.connection,p.a.player,right);yes(!p.b.saw("secret"),"duplicate reply rejected");
        // Moving to a new connection invalidates an answer from the old one, and the new one cannot reuse the nonce.
        p=party();q=p.say("pchat secret words");var old=p.a.connection;p.a.connection=p.proxy.connection(p.a,"eloadoa");
        right=Wire.muteReply(new Wire.MuteReply(q.nonce(),p.a.id,MuteState.CLEAR));
        p.proxy.deliver(old,p.a.player,right);p.proxy.deliver(p.a.connection,p.a.player,right);yes(!p.b.saw("secret"),"question is bound to the connection that carried it");
    }
    private static void spam()throws Exception{
        Party p=party();for(int i=0;i<200;i++)p.proxy.run(p.a,"pchat spam "+i);
        yes(p.a.questions().size()==1,"200 rapid messages cause one question, not "+p.a.questions().size());
        yes(p.proxy.waitingTasks()==1,"rapid messages leave one timer");
        Thread.sleep(1050);p.proxy.run(p.a,"pchat again");
        yes(p.a.questions().size()==1&&p.a.saw("still being checked"),"no second question while one is unanswered");
        p.proxy.answer(p.a,p.a.questions().getFirst(),MuteState.CLEAR);yes(p.b.saw("spam 0")&&!p.b.saw("again"),"only the accepted message is delivered");
        FakeVelocity v=new FakeVelocity(root.resolve("p"+folders++),FakeVelocity.build());var alone=v.join("Alone");
        v.run(alone,"pchat hello");v.run(alone,"party chat "+"x".repeat(251));yes(alone.questions().isEmpty(),"invalid messages cause no backend traffic");
    }
    private static void changes()throws Exception{
        Party p=party();var q=p.say("pchat secret words");Thread.sleep(850);p.proxy.run(p.a,"party leave");p.proxy.answer(p.a,q,MuteState.CLEAR);
        yes(!p.b.saw("secret"),"leaving the party cancels the message");
        p=party();q=p.say("pchat secret words");Thread.sleep(850);p.proxy.run(p.a,"party leave");
        var c=p.proxy.join("Carol");p.proxy.run(c,"party invite Alice");Thread.sleep(850);p.proxy.run(p.a,"party accept Carol");
        yes(p.a.saw("joined the party"),"moved to another party "+p.a.seen);p.proxy.answer(p.a,q,MuteState.CLEAR);
        yes(!c.saw("secret")&&!p.b.saw("secret"),"a message never reaches a different party");
        p=party();q=p.say("pchat secret words");p.a.denied.add("eloadoa.core.party.chat");p.proxy.answer(p.a,q,MuteState.CLEAR);
        yes(!p.b.saw("secret"),"losing chat permission cancels the message");
        p=party();q=p.say("pchat secret words");p.proxy.leave(p.a);p.proxy.answer(p.a,q,MuteState.CLEAR);yes(!p.b.saw("secret"),"disconnecting cancels the message");
    }
    private static void failures()throws Exception{
        Party p=party();var q=p.say("pchat secret words");p.proxy.answer(p.a,q,MuteState.UNAVAILABLE);
        yes(!p.b.saw("secret")&&p.a.saw("could not be checked"),"unknown mute state refuses the message with a reason");
        p=party();q=p.say("pchat secret words");p.proxy.pass(1500);yes(!p.a.saw("could not be checked"),"no early refusal");
        p.proxy.pass(1000);yes(p.a.saw("could not be checked"),"no answer: the player is told");
        p.proxy.answer(p.a,q,MuteState.CLEAR);yes(!p.b.saw("secret"),"late answer rejected");
        p=party();p.a.reachable=false;p.say("pchat secret words");yes(!p.b.saw("secret")&&p.a.saw("could not be checked"),"unreachable backend refuses at once");
        p=party();q=p.say("pchat secret words");p.proxy.answer(p.a,q,MuteState.CLEAR);int told=p.a.seen.size();p.proxy.pass(5000);
        yes(p.a.seen.size()==told,"no false warning after a delivered message");
    }
    private static void duplicateLogin()throws Exception{
        // Velocity reports the refused second login of an online player as a disconnect of the same UUID.
        Party p=party();var refused=p.proxy.client(p.a.id,"Alice",null);
        p.proxy.call("disconnected",new DisconnectEvent(refused.player,DisconnectEvent.LoginStatus.CONFLICTING_LOGIN));
        yes(p.proxy.run(p.a,"party list").toString().contains("Party (2/"),"refused duplicate login keeps the online player's party");
        p.proxy.leave(p.a);yes(!p.proxy.run(p.b,"party list").toString().contains("Alice"),"a real disconnect still leaves the party");
    }
    private static void compatibility()throws Exception{
        // New proxy with Paper 0.1.7, which never answers mute questions: refused, everything else works.
        Party p=party();UUID nonce=UUID.randomUUID();
        p.proxy.deliver(p.a.connection,p.a.player,Wire.request(new Wire.Request(Wire.Kind.PROFILE,nonce)));
        yes(Wire.readResponse(p.a.toBackend.getLast()).nonce().equals(nonce),"profile requests from Paper 0.1.7 still work");
        p.say("pchat secret words");p.proxy.pass(2500);yes(!p.b.saw("secret")&&p.a.saw("could not be checked"),"Paper 0.1.7 cannot confirm mutes, so chat is refused");
        // Released proxy receiving messages from new Paper.
        Path data=root.resolve("rollback");FakeVelocity old=new FakeVelocity(data,FakeVelocity.released("EloadoaCore-Velocity-0.1.7.jar"));var c=old.join("Alice");var d=old.join("Dave");
        yes(old.deliver(c.connection,c.player,Wire.muteReply(new Wire.MuteReply(nonce,c.id,MuteState.CLEAR)))&&old.log.stream().noneMatch(l->l.startsWith("ERROR")),"Velocity 0.1.7 ignores mute answers");
        old.deliver(c.connection,c.player,Wire.request(new Wire.Request(Wire.Kind.PROFILE,nonce)));
        yes(Wire.readResponse(c.toBackend.getLast()).nonce().equals(nonce),"Velocity 0.1.7 still answers new Paper profile requests");
        old.run(c,"party invite Dave");old.run(d,"party accept Alice");d.seen.clear();old.run(c,"pchat hello");
        yes(d.saw("Alice: hello"),"Velocity 0.1.7 with new Paper keeps today's party chat, without mute checks");
        // The same stored profiles load in both directions.
        old.deliver(c.connection,c.player,Wire.request(new Wire.Request(Wire.Kind.KILL,UUID.randomUUID())));
        FakeVelocity now=new FakeVelocity(data,FakeVelocity.build());now.online.put(c.id,c);yes(now.run(c,"networkprofile").toString().contains("Kills: 1"),"0.1.7 profiles load after updating");
        now.deliver(c.connection,c.player,Wire.request(new Wire.Request(Wire.Kind.KILL,UUID.randomUUID())));now.stop();
        FakeVelocity back=new FakeVelocity(data,FakeVelocity.released("EloadoaCore-Velocity-0.1.7.jar"));back.online.put(c.id,c);
        yes(back.run(c,"networkprofile").toString().contains("Kills: 2"),"profiles load after rolling back to 0.1.7");
    }
}
