package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.Wire;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Party messages waiting for a mute answer. Each is tied to one player, one backend connection and one
 * nonce, is used at most once and expires. Not thread-safe: the plugin lock guards every call.
 */
final class MuteChecks {
    static final long TIMEOUT_MS=2000L;
    static final int MAX_PENDING=256;
    record Pending(UUID nonce,UUID player,Object connection,UUID party,String text,long asked){}
    private final Map<UUID,Pending> pending=new HashMap<>();
    private final LongSupplier clock;
    MuteChecks(LongSupplier clock){this.clock=clock;}
    private boolean expired(Pending p){long age=clock.getAsLong()-p.asked();return age<0||age>=TIMEOUT_MS;}
    /** One question per player and a fixed total, whatever players type. */
    Pending open(UUID player,Object connection,UUID party,String text){
        pending.values().removeIf(this::expired);
        CoreStore.require(!pending.containsKey(player),"Your last message is still being checked.");
        CoreStore.require(pending.size()<MAX_PENDING,"Party chat is busy. Try again in a moment.");
        Pending p=new Pending(UUID.randomUUID(),player,connection,party,text,clock.getAsLong());
        pending.put(player,p);return p;
    }
    /** Anything but the exact expected answer is ignored and leaves the real question open. */
    Optional<Pending> accept(UUID player,Object connection,Wire.MuteReply reply){
        Pending p=pending.get(player);
        if(p==null||expired(p)||p.connection()!=connection||!reply.player().equals(player)||!reply.nonce().equals(p.nonce()))return Optional.empty();
        pending.remove(player);return Optional.of(p);
    }
    /** True if this question was still open, so the player has not been told anything yet. */
    boolean cancel(Pending p){return pending.remove(p.player(),p);}
    void drop(UUID player){pending.remove(player);}
    int size(){return pending.size();}
}
