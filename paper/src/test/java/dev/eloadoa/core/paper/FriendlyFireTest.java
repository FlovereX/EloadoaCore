package dev.eloadoa.core.paper;

import dev.eloadoa.core.protocol.Wire;
import net.kyori.adventure.text.Component;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import java.net.URL;
import java.nio.file.*;
import java.util.*;

/** Applies the proxy's party decision to damage. Potions need a real server and are covered by the live test. */
final class FriendlyFireTest {
    private static int checks;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    private static void tell(FakePaper p,FakePaper.Client via,UUID about,UUID group){
        ((org.bukkit.plugin.messaging.PluginMessageListener)p.plugin).onPluginMessageReceived(Wire.CHANNEL,via.player,Wire.partyShield(new Wire.PartyShield(about,Optional.ofNullable(group))));
    }
    @SuppressWarnings("UnstableApiUsage")
    private static boolean hurts(FakePaper p,Entity direct,Entity causing,Entity victim)throws Exception{
        DamageSource source=FakePaper.stub(DamageSource.class,Map.of("getDirectEntity",a->direct,"getCausingEntity",a->causing));
        return !p.fire(new EntityDamageByEntityEvent(direct,victim,EntityDamageEvent.DamageCause.ENTITY_ATTACK,source,4d)).isCancelled();
    }
    private static boolean hits(FakePaper p,FakePaper.Client a,FakePaper.Client b)throws Exception{return hurts(p,a.player,a.player,b.player);}
    private static FakePaper boot(Path folder,String config,URL build)throws Exception{
        Files.createDirectories(folder);if(config!=null)Files.writeString(folder.resolve("config.yml"),config);
        return new FakePaper(folder).essentials().enable(build);
    }
    static void run(Path root)throws Exception{
        FakePaper p=boot(root.resolve("ff"),null,FakePaper.build());var a=p.join("Alice");var b=p.join(".Bedrock");var c=p.join("Carol");UUID party=UUID.randomUUID();
        yes(hits(p,a,b),"players without a party can fight");
        tell(p,a,a.id,party);yes(hits(p,a,b)&&hits(p,b,a),"protection needs the same answer for both players");
        tell(p,b,b.id,party);yes(!hits(p,a,b)&&!hits(p,b,a),"party members cannot hurt each other");
        yes(a.saw(".Bedrock is in your party"),"the attacker is told why");
        yes(hits(p,a,c)&&hits(p,c,a),"everyone else can still fight");
        tell(p,c,c.id,UUID.randomUUID());yes(hits(p,a,c),"different parties can fight");
        yes(hurts(p,a.player,a.player,a.player),"damage to yourself is unchanged");
        Entity arrow=FakePaper.stub(Arrow.class,Map.of()),tnt=FakePaper.stub(TNTPrimed.class,Map.of()),zombie=FakePaper.stub(Zombie.class,Map.of());
        yes(!hurts(p,arrow,a.player,b.player)&&!hurts(p,tnt,a.player,b.player),"arrows and TNT count as their owner's");
        yes(hurts(p,arrow,a.player,c.player),"arrows still hurt others");
        yes(hurts(p,zombie,zombie,b.player)&&hurts(p,a.player,a.player,zombie),"mobs are unaffected");
        yes(hurts(p,tnt,null,b.player),"TNT without an owner is unaffected");
        Entity wolf=FakePaper.stub(Wolf.class,Map.of("getOwnerUniqueId",x->a.id)),stray=FakePaper.stub(Wolf.class,Map.of("getOwnerUniqueId",x->null));
        yes(!hurts(p,wolf,wolf,b.player)&&hurts(p,wolf,wolf,c.player)&&hurts(p,stray,stray,b.player),"pets count as their owner's");
        Entity bolt=FakePaper.stub(LightningStrike.class,Map.of("getCausingEntity",x->a.player));
        yes(!hurts(p,bolt,null,b.player)&&hurts(p,bolt,null,c.player),"trident lightning counts as its owner's");
        // Nobody but the player's own connection can speak about them, and bad data changes nothing.
        tell(p,c,a.id,null);yes(!hits(p,a,b),"a message about someone else is ignored");
        byte[] cut=Wire.partyShield(new Wire.PartyShield(a.id,Optional.empty()));
        ((org.bukkit.plugin.messaging.PluginMessageListener)p.plugin).onPluginMessageReceived(Wire.CHANNEL,a.player,Arrays.copyOf(cut,cut.length-1));
        yes(!hits(p,a,b),"malformed message is ignored");
        tell(p,a,a.id,null);yes(hits(p,a,b)&&hits(p,b,a),"protection ends as soon as one of them is released");
        tell(p,a,a.id,party);yes(!hits(p,a,b),"protected again");
        p.fire(new PlayerQuitEvent(b.player,Component.empty(),PlayerQuitEvent.QuitReason.DISCONNECTED));yes(hits(p,a,b),"quitting clears it");
        tell(p,b,b.id,party);yes(!hits(p,a,b),"protected after returning");
        b.denied.add("eloadoa.core.use");p.tick(1000);yes(hits(p,a,b),"losing Core access clears it");
        p.disable();
        FakePaper off=boot(root.resolve("ff-off"),"party:\n  friendly-fire-protection: false\n",FakePaper.build());var e=off.join("Alice");var f=off.join("Bob");
        tell(off,e,e.id,party);tell(off,f,f.id,party);yes(hits(off,e,f),"a server can switch the feature off");off.disable();
        FakePaper old=boot(root.resolve("ff-old"),null,FakePaper.released("EloadoaCore-Paper-0.1.8.jar"));var g=old.join("Alice");var h=old.join("Bob");
        tell(old,g,g.id,party);tell(old,h,h.id,party);yes(hits(old,g,h)&&old.log.stream().noneMatch(l->l.startsWith("SEVERE")),"Paper 0.1.8 ignores the new message");old.disable();
        System.out.println("PASS: "+checks+" party friendly fire protection checks.");
    }
}
