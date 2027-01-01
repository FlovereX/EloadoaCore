package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.Wire;
import java.nio.file.*;
import java.util.*;

/** Which party, if any, the proxy tells each player's Paper server to protect. */
public final class FriendlyFireTest {
    private static int checks;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    /** The latest instruction for this player. Null when none was sent since the last call to forget. */
    private static Optional<UUID> shield(FakeVelocity.Client c)throws Exception{
        Optional<UUID> last=null;
        for(byte[] b:c.toBackend)if(Wire.isPartyShield(b)){var s=Wire.readPartyShield(b);yes(s.player().equals(c.id),"instruction is about the player who carries it");last=s.group();}
        return last;
    }
    private static boolean together(FakeVelocity.Client a,FakeVelocity.Client b)throws Exception{var s=shield(a);return s!=null&&s.isPresent()&&s.equals(shield(b));}
    private static boolean open(FakeVelocity.Client c)throws Exception{var s=shield(c);return s!=null&&s.isEmpty();}
    /** Party commands have a short cooldown per player. */
    private static List<String> after(FakeVelocity v,FakeVelocity.Client c,String line)throws Exception{Thread.sleep(820);return v.run(c,line);}
    static void run()throws Exception{
        Path root=Files.createTempDirectory("core-ff-");wire();
        var v=new FakeVelocity(root,FakeVelocity.build());var a=v.join("Alice");var b=v.join(".Bedrock");var c=v.join("Carol");
        v.run(a,"party invite .Bedrock");yes(shield(b)==null||open(b),"an invitation protects nobody");
        v.run(b,"party accept Alice");yes(together(a,b),"a new party is protected by default");
        yes(v.run(c,"party list").toString().contains("No party"),"outsider");
        yes(v.run(b,"party list").toString().contains("Friendly fire: off"),"members can see the setting");
        // Only the leader changes it, and everyone is told.
        yes(after(v,b,"party friendlyfire on").toString().contains("Only the party leader")&&together(a,b),"members cannot change it");
        yes(v.run(c,"party friendlyfire on").toString().contains("not in a party"),"outsiders cannot change it");
        b.seen.clear();after(v,a,"party friendlyfire on");
        yes(open(a)&&open(b),"turning it on removes protection for everyone");yes(b.saw("Friendly fire is now on"),"members are told when it is turned on");
        yes(v.run(b,"party friendlyfire").toString().contains("Friendly fire: on"),"state without an argument");
        yes(after(v,a,"party friendlyfire maybe").toString().contains("Usage")&&open(a),"unknown value refused");
        // The setting survives joins, promotions and departures.
        after(v,a,"party invite Carol");v.run(c,"party accept Alice");yes(open(c)&&c.saw("Friendly fire is on"),"a new member is warned");
        after(v,a,"party promote .Bedrock");yes(v.run(a,"party list").toString().contains("Friendly fire: on"),"promotion keeps the setting");
        after(v,b,"party ff off");yes(together(a,b)&&together(b,c),"the new leader turns it off again");
        // Every way out ends protection for the player who left, and only for them.
        after(v,c,"party leave");yes(open(c)&&together(a,b),"leaving ends protection at once");
        after(v,b,"party invite Carol");v.run(c,"party accept .Bedrock");yes(together(b,c),"rejoined");
        after(v,b,"party kick Carol");yes(open(c)&&together(a,b),"kicking ends protection at once");
        // A lost message is corrected by the regular profile request, in both directions.
        for(var p:List.of(a,c)){p.toBackend.clear();v.deliver(p.connection,p.player,Wire.request(new Wire.Request(Wire.Kind.PROFILE,UUID.randomUUID())));}
        yes(together(a,b)&&open(c),"a profile request repeats the current state");
        yes(Wire.readResponse(a.toBackend.getLast()).profile().id().equals(a.id),"the profile answer still arrives");
        // Changing server starts empty there, so the new one must be told.
        a.toBackend.clear();a.connection=v.connection(a,"eloadoa");v.call("connected",new com.velocitypowered.api.event.player.ServerPostConnectEvent(a.player,null));
        yes(together(a,b),"the next server is told after a switch");
        a.toBackend.clear();a.connection=v.connection(a,"sevencrowns");v.call("connected",new com.velocitypowered.api.event.player.ServerPostConnectEvent(a.player,null));
        yes(shield(a)==null,"servers without Core are never contacted");
        after(v,b,"party disband confirm");yes(open(b),"disbanding ends protection");
        // A client can never set this: messages from players are consumed by the proxy.
        int before=c.toBackend.size();byte[] forged=Wire.partyShield(new Wire.PartyShield(c.id,Optional.of(UUID.randomUUID())));
        yes(v.deliver(c.player,c.connection,forged)&&c.toBackend.size()==before,"forged instruction is dropped");
        v.deliver(c.connection,c.player,forged);yes(v.log.stream().noneMatch(l->l.startsWith("ERROR")),"instruction from a backend is ignored");
        var old=new FakeVelocity(root.resolve("old"),FakeVelocity.released("EloadoaCore-Velocity-0.1.8.jar"));var d=old.join("Dave");
        yes(old.run(d,"party friendlyfire on").toString().contains("Unknown action"),"Velocity 0.1.8 has no such setting");
        System.out.println("PASS: "+checks+" party friendly fire decisions, messages and compatibility checks.");
    }
    private static void wire()throws Exception{
        UUID p=UUID.randomUUID(),g=UUID.randomUUID();
        for(var s:List.of(new Wire.PartyShield(p,Optional.of(g)),new Wire.PartyShield(p,Optional.empty()))){
            byte[] b=Wire.partyShield(s);yes(Wire.isPartyShield(b)&&Wire.readPartyShield(b).equals(s),"round trip");
            byte[] flag=b.clone();flag[18]=2;
            for(byte[] bad:List.of(Arrays.copyOf(b,b.length-1),Arrays.copyOf(b,b.length+1),flag)){
                boolean refused=false;try{Wire.readPartyShield(bad);}catch(java.io.IOException e){refused=true;}yes(refused,"malformed instruction refused");
            }
        }
    }
}
