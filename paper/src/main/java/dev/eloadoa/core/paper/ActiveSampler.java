package dev.eloadoa.core.paper;

import java.util.*;

/** Qualifying sampled minutes, never offline catch-up; activity alone is only a heuristic. */
final class ActiveSampler {
    private record Sample(String world,long time){}
    private final Map<UUID,Sample> samples=new HashMap<>();
    private final Map<UUID,Long> active=new HashMap<>();
    void mark(UUID id,long now){active.put(id,now);}
    void reset(UUID id){samples.remove(id);active.remove(id);}
    void clear(){samples.clear();active.clear();}
    boolean sample(UUID id,String world,long now){
        if(world==null){reset(id);return false;}
        Sample prior=samples.put(id,new Sample(world,now));
        Long evidence=active.remove(id);
        if(prior==null||!world.equals(prior.world()))return false;
        long elapsed=now-prior.time();
        return elapsed>=55000&&elapsed<=90000&&evidence!=null&&evidence>prior.time()&&evidence<=now;
    }
}
