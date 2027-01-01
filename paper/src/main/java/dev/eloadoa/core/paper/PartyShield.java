package dev.eloadoa.core.paper;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.potion.*;
import java.util.*;

/** Stops party members from hurting each other. The proxy decides who is protected; this only applies it. Server thread only. */
final class PartyShield implements Listener {
    private final Map<UUID,UUID> groups=new HashMap<>();
    void set(UUID player,Optional<UUID> group){
        if(group.isPresent())groups.put(player,group.get());else groups.remove(player);
    }
    private boolean covers(UUID attacker,Entity victim){
        if(attacker==null||!(victim instanceof Player)||attacker.equals(victim.getUniqueId()))return false;
        // Both must agree, so leaving a party ends protection even before the other server message arrives.
        UUID group=groups.get(attacker);return group!=null&&group.equals(groups.get(victim.getUniqueId()));
    }
    /** The player behind an attack: arrows, TNT, crystals and potions name them; pets and lightning do not. */
    private static UUID attacker(EntityDamageByEntityEvent e){
        if(e.getDamageSource().getCausingEntity() instanceof Player p)return p.getUniqueId();
        return switch(e.getDamager()){
            case Tameable pet -> pet.getOwnerUniqueId();
            case LightningStrike bolt when bolt.getCausingEntity() instanceof Player p -> p.getUniqueId();
            default -> null;
        };
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true) public void damage(EntityDamageByEntityEvent e){
        if(!covers(attacker(e),e.getEntity()))return;
        e.setCancelled(true);
        if(e.getDamager() instanceof Player p)p.sendActionBar(Component.text(e.getEntity().getName()+" is in your party",NamedTextColor.GRAY));
    }
    /** Poison and similar effects hurt later without naming an attacker, so they are stopped here. */
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true) public void splash(PotionSplashEvent e){
        if(!(e.getPotion().getShooter() instanceof Player thrower)||!harmful(e.getPotion().getEffects()))return;
        for(LivingEntity hit:e.getAffectedEntities())if(covers(thrower.getUniqueId(),hit))e.setIntensity(hit,0);
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true) public void linger(AreaEffectCloudApplyEvent e){
        if(!(e.getEntity().getSource() instanceof Player thrower))return;
        var effects=new ArrayList<>(e.getEntity().getCustomEffects());
        PotionType base=e.getEntity().getBasePotionType();if(base!=null)effects.addAll(base.getPotionEffects());
        if(harmful(effects))e.getAffectedEntities().removeIf(hit->covers(thrower.getUniqueId(),hit));
    }
    /** Mixed potions such as Turtle Master still reach the party. */
    private static boolean harmful(Collection<PotionEffect> effects){
        return effects.stream().anyMatch(x->x.getType().getCategory()==PotionEffectTypeCategory.HARMFUL)
            &&effects.stream().noneMatch(x->x.getType().getCategory()==PotionEffectTypeCategory.BENEFICIAL);
    }
    @EventHandler public void join(PlayerJoinEvent e){groups.remove(e.getPlayer().getUniqueId());}
    @EventHandler public void quit(PlayerQuitEvent e){groups.remove(e.getPlayer().getUniqueId());}
}
