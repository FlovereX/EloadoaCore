package dev.eloadoa.core.paper;

import dev.eloadoa.core.api.*;
import dev.eloadoa.core.protocol.Wire;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Thread-safe immutable snapshots; request nonces never carry authority on the proxy. */
final class ProfileCache implements EloadoaCoreApi {
    private record Cached(NetworkProfile profile,long receipt){}
    private record Pending(UUID nonce,long requested){}
    static final long TTL=90_000L,REQUEST_TIMEOUT=8_000L;
    private final Map<UUID,Cached> cache=new ConcurrentHashMap<>();
    private final Map<UUID,Pending> pending=new HashMap<>(); // synchronized
    private final LongSupplier clock;
    ProfileCache(LongSupplier clock){this.clock=clock;}
    @Override public Optional<NetworkProfile> cachedProfile(UUID id){
        Cached current=cache.get(id);if(current==null)return Optional.empty();
        long age=clock.getAsLong()-current.receipt();
        if(age<0||age>TTL){cache.remove(id,current);return Optional.empty();}
        return Optional.of(current.profile());
    }
    synchronized Optional<Wire.Request> request(UUID id){
        long now=clock.getAsLong();Pending old=pending.get(id);
        if(old!=null&&now-old.requested()<REQUEST_TIMEOUT)return Optional.empty();
        UUID nonce=UUID.randomUUID();pending.put(id,new Pending(nonce,now));
        return Optional.of(new Wire.Request(Wire.Kind.PROFILE,nonce));
    }
    synchronized boolean accept(UUID player,Wire.Response response){
        Pending p=pending.get(player);long now=clock.getAsLong();
        if(p==null||!p.nonce().equals(response.nonce())||!response.profile().id().equals(player)||now-p.requested()<0||now-p.requested()>REQUEST_TIMEOUT)return false;
        pending.remove(player);cache.put(player,new Cached(response.profile(),now));return true;
    }
    synchronized boolean expire(UUID player,UUID nonce){
        Pending p=pending.get(player);if(p==null||!p.nonce().equals(nonce))return false;
        if(clock.getAsLong()-p.requested()<REQUEST_TIMEOUT)return false;
        pending.remove(player);return true;
    }
    synchronized void reset(UUID player){pending.remove(player);cache.remove(player);}
    synchronized void clear(){cache.clear();pending.clear();}
}
