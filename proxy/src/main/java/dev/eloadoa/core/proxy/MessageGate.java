package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.Wire;
import java.util.*;
import java.util.function.LongSupplier;

/** Bounds duplicate/replayed reports and their frequency across current connections. */
final class MessageGate {
    private static final long HISTORY=120_000L;
    private static final int MAX_RECENT=256;
    private record State(Map<UUID,Long> recent,EnumMap<Wire.Kind,Long> last){}
    private final Map<UUID,State> states=new HashMap<>();
    private final LongSupplier clock;
    MessageGate(LongSupplier clock){this.clock=clock;}
    synchronized boolean allow(UUID player,Wire.Request request){
        long now=clock.getAsLong();
        State s=states.computeIfAbsent(player,k->new State(new HashMap<>(),new EnumMap<>(Wire.Kind.class)));
        s.recent().entrySet().removeIf(e->now-e.getValue()>HISTORY);
        if(s.recent().containsKey(request.nonce())||s.recent().size()>=MAX_RECENT)return false;
        long min=switch(request.kind()){case PROFILE->500L;case ACTIVE->55_000L;case KILL,DEATH->0L;};
        Long prev=s.last().get(request.kind());
        if(prev!=null&&(now-prev<min||now<prev))return false;
        s.last().put(request.kind(),now);s.recent().put(request.nonce(),now);return true;
    }
    // Preserve the short activity rate window across reconnects; purge idle users periodically.
    synchronized void prune(){
        long now=clock.getAsLong();
        states.values().removeIf(s->s.last().values().stream().allMatch(t->now-t>HISTORY));
    }
}
