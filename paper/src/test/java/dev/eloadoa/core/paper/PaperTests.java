package dev.eloadoa.core.paper;

import dev.eloadoa.core.api.*;
import dev.eloadoa.core.protocol.Wire;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class PaperTests {
    private static int checks;
    private static void yes(boolean condition,String label){checks++;if(!condition)throw new AssertionError(label);}
    public static void main(String[] args){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        ActiveSampler sampler=new ActiveSampler();
        sampler.mark(a,0);yes(!sampler.sample(a,"world",1000),"first sample baseline");
        sampler.mark(a,30000);yes(sampler.sample(a,"world",61000),"qualifying active minute");
        yes(!sampler.sample(a,"world",121000),"AFK not counted");
        sampler.mark(a,130000);yes(!sampler.sample(a,"world_nether",181000),"world transition baseline");
        sampler.mark(a,200000);yes(!sampler.sample(a,"world_nether",211000),"rapid sample denied");
        sampler.mark(a,233000);yes(!sampler.sample(a,"world_nether",340000),"lag no catch-up");
        sampler.mark(a,350000);yes(!sampler.sample(a,null,400000),"ineligible resets");
        sampler.mark(a,410000);yes(!sampler.sample(a,"world",460000),"new baseline");
        sampler.mark(a,470000);yes(sampler.sample(a,"world",520000),"active after baseline");
        sampler.reset(a);yes(!sampler.sample(a,"world",580000),"reset preserves no partial time");
        var clock=new AtomicLong(100);
        ProfileCache cache=new ProfileCache(clock::get);
        var profile=new NetworkProfile(a,"Alice",50,5,2,3,0,0,50,1200,true,List.of(new NetworkProfile.Contact(b,"Bob",true)),List.of());
        var wrong=new NetworkProfile(b,"Bob",0,0,0,0,0,0,0,1200,true,List.of(),List.of());
        yes(cache.cachedProfile(a).isEmpty(),"no fabricated data");
        var r=cache.request(a).orElseThrow();
        yes(cache.request(a).isEmpty(),"coalesces pending request");
        yes(!cache.accept(a,new Wire.Response(UUID.randomUUID(),profile)),"mismatched nonce denied");
        yes(!cache.accept(a,new Wire.Response(r.nonce(),wrong)),"mismatched UUID denied");
        yes(cache.accept(a,new Wire.Response(r.nonce(),profile))&&cache.cachedProfile(a).orElseThrow().equals(profile),"valid response");
        yes(!cache.accept(a,new Wire.Response(r.nonce(),profile)),"duplicate response denied");
        yes(cache.apiVersion()==1,"API version");
        var second=cache.request(a).orElseThrow();clock.addAndGet(8001);
        yes(!cache.accept(a,new Wire.Response(second.nonce(),profile)),"late response rejected");
        yes(cache.expire(a,second.nonce()),"timeout cleared");
        yes(cache.request(a).isPresent(),"retry allowed");
        clock.addAndGet(90001);yes(cache.cachedProfile(a).isEmpty(),"expired snapshots hidden");
        var third=cache.request(a).orElseThrow();cache.reset(a);
        yes(!cache.accept(a,new Wire.Response(third.nonce(),profile)),"logout invalidates token");
        cache.request(a);cache.clear();yes(cache.cachedProfile(a).isEmpty()&&cache.request(a).isPresent(),"shutdown clears cache");
        System.out.println("PASS: "+checks+" Paper sampler and profile cache checks.");
    }
}
