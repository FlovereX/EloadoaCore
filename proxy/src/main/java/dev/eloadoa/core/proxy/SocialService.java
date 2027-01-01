package dev.eloadoa.core.proxy;

import dev.eloadoa.core.api.NetworkProfile;
import java.time.Clock;
import java.util.*;
import java.util.function.Predicate;
import static dev.eloadoa.core.proxy.CoreStore.require;

/**
 * Session invitations/parties, persisted friendships. Single monitor serializes
 * membership and permission checks; callers never receive mutable collections.
 */
final class SocialService {
    private static final int INVITES=10,REQUESTS=10;
    record Party(UUID id,UUID leader,List<UUID> members,boolean friendlyFire) {
        Party {members=List.copyOf(members);}
    }
    private record FriendRequest(UUID sender,UUID target,long expires){}
    private record PartyInvite(UUID party,UUID leader,UUID target,long expires){}
    private final CoreStore store;
    private final Clock clock;
    private final long ttl;
    private final int partyLimit;
    private final Map<UUID,Map<UUID,FriendRequest>> requests=new HashMap<>();
    private final Map<UUID,Map<UUID,PartyInvite>> invitations=new HashMap<>();
    private final Map<UUID,Party> parties=new HashMap<>();
    private final Map<UUID,UUID> memberships=new HashMap<>();
    SocialService(CoreStore store,Clock clock,int inviteSeconds,int partyLimit){
        if(inviteSeconds<30||inviteSeconds>3600||partyLimit<2||partyLimit>8)throw new IllegalArgumentException();
        this.store=store;this.clock=clock;this.ttl=inviteSeconds*1000L;this.partyLimit=partyLimit;
    }
    private void prune(){
        long now=clock.millis();
        requests.values().forEach(m->m.values().removeIf(r->r.expires()<=now));requests.values().removeIf(Map::isEmpty);
        invitations.values().forEach(m->m.values().removeIf(i->i.expires()<=now||!parties.containsKey(i.party())||!parties.get(i.party()).leader().equals(i.leader())));
        invitations.values().removeIf(Map::isEmpty);
    }
    synchronized void friendRequest(UUID sender,UUID target){
        prune();store.checkFriendPossible(sender,target);require(store.profile(target).accepts(),"That player is not accepting friend requests.");
        Map<UUID,FriendRequest> incoming=requests.getOrDefault(target,Map.of());
        require(!incoming.containsKey(sender),"Friend request already sent.");
        require(!requests.getOrDefault(sender,Map.of()).containsKey(target),"They already requested you. Use /friend accept.");
        require(incoming.size()<REQUESTS,"That player's request list is full.");
        long outgoing=requests.values().stream().filter(m->m.containsKey(sender)).count();
        require(outgoing<REQUESTS,"You have too many outgoing requests.");
        requests.computeIfAbsent(target,k->new HashMap<>()).put(sender,new FriendRequest(sender,target,clock.millis()+ttl));
    }
    synchronized List<UUID> requests(UUID target){prune();return List.copyOf(requests.getOrDefault(target,Map.of()).keySet());}
    synchronized void acceptFriend(UUID target,UUID sender){
        prune();require(requests.getOrDefault(target,Map.of()).containsKey(sender),"No active friend request from that player.");
        require(store.profile(target).accepts(),"Enable friend requests before accepting.");
        store.addFriend(target,sender);requests.get(target).remove(sender);
        Map<UUID,FriendRequest> reverse=requests.get(sender);if(reverse!=null)reverse.remove(target);
    }
    synchronized void declineFriend(UUID target,UUID sender){
        prune();require(requests.getOrDefault(target,Map.of()).containsKey(sender),"No active friend request from that player.");
        requests.get(target).remove(sender);
    }
    synchronized void removeFriend(UUID target,UUID other){store.removeFriend(target,other);}
    synchronized boolean togglePrivacy(UUID player){
        boolean enabled=store.togglePrivacy(player);
        if(!enabled)requests.remove(player);
        return enabled;
    }
    synchronized Optional<Party> party(UUID member){UUID id=memberships.get(member);return Optional.ofNullable(id==null?null:parties.get(id));}
    private Party requireParty(UUID member){return party(member).orElseThrow(()->new CoreStore.Denied("You are not in a party."));}
    private Party requireLeader(UUID member){Party p=requireParty(member);require(p.leader().equals(member),"Only the party leader can do that.");return p;}
    synchronized Party invite(UUID sender,UUID target){
        prune();store.profile(sender);store.profile(target);require(!sender.equals(target),"You cannot invite yourself.");
        require(party(target).isEmpty(),"That player is already in a party.");
        Party p=party(sender).orElse(null);
        if(p!=null){require(p.leader().equals(sender),"Only the party leader can invite.");require(p.members().size()<partyLimit,"Party is full.");}
        Map<UUID,PartyInvite> incoming=invitations.getOrDefault(target,Map.of());
        require(incoming.size()<INVITES,"That player has too many party invitations.");
        if(p!=null){
            require(!incoming.containsKey(p.id()),"Party invitation already sent.");
            UUID partyId=p.id();long outgoing=invitations.values().stream().filter(m->m.containsKey(partyId)).count();
            require(outgoing<partyLimit*2L,"Your party has too many pending invitations.");
        }
        if(p==null){p=new Party(UUID.randomUUID(),sender,List.of(sender),false);parties.put(p.id(),p);memberships.put(sender,p.id());}
        invitations.computeIfAbsent(target,k->new HashMap<>()).put(p.id(),new PartyInvite(p.id(),sender,target,clock.millis()+ttl));
        return p;
    }
    synchronized List<UUID> partyInviters(UUID target){
        prune();return invitations.getOrDefault(target,Map.of()).values().stream().map(PartyInvite::leader).distinct().toList();
    }
    private PartyInvite invitation(UUID target,UUID leader){
        prune();return invitations.getOrDefault(target,Map.of()).values().stream().filter(i->i.leader().equals(leader)).findFirst()
            .orElseThrow(()->new CoreStore.Denied("No active party invite from that player."));
    }
    synchronized Party acceptParty(UUID target,UUID leader){
        require(party(target).isEmpty(),"Leave your current party first.");PartyInvite i=invitation(target,leader);
        Party p=parties.get(i.party());require(p!=null&&p.members().size()<partyLimit,"Party is full or gone.");
        var members=new ArrayList<>(p.members());members.add(target);Party next=new Party(p.id(),p.leader(),members,p.friendlyFire());
        parties.put(next.id(),next);memberships.put(target,next.id());invitations.remove(target);return next;
    }
    synchronized void declineParty(UUID target,UUID leader){PartyInvite i=invitation(target,leader);invitations.get(target).remove(i.party());}
    synchronized Party transfer(UUID actor,UUID target){
        Party p=requireLeader(actor);require(!actor.equals(target)&&p.members().contains(target),"Choose another party member.");
        Party next=new Party(p.id(),target,p.members(),p.friendlyFire());parties.put(p.id(),next);prune();return next;
    }
    synchronized Party friendlyFire(UUID actor,boolean allowed){
        Party p=requireLeader(actor);Party next=new Party(p.id(),p.leader(),p.members(),allowed);parties.put(p.id(),next);return next;
    }
    synchronized Party kick(UUID actor,UUID target){
        Party p=requireLeader(actor);require(!actor.equals(target)&&p.members().contains(target),"Choose another party member.");
        remove(p,target);return requireParty(actor);
    }
    synchronized Optional<Party> leave(UUID member){Party p=requireParty(member);return remove(p,member);}
    private Optional<Party> remove(Party p,UUID member){
        var members=new ArrayList<>(p.members());members.remove(member);memberships.remove(member);
        if(members.isEmpty()){parties.remove(p.id());prune();return Optional.empty();}
        UUID leader=p.leader().equals(member)?members.getFirst():p.leader();
        Party next=new Party(p.id(),leader,members,p.friendlyFire());parties.put(p.id(),next);prune();return Optional.of(next);
    }
    synchronized Party disband(UUID actor){
        Party p=requireLeader(actor);parties.remove(p.id());p.members().forEach(memberships::remove);prune();return p;
    }
    synchronized void disconnected(UUID id){
        party(id).ifPresent(p->remove(p,id));invitations.remove(id);
        // Friend requests are session-only; requests to/from a disconnected player expire immediately.
        requests.remove(id);requests.values().forEach(m->m.remove(id));prune();
    }
    synchronized NetworkProfile snapshot(UUID id,Predicate<UUID> online){
        CoreStore.Profile p=store.profile(id);
        var friends=p.friends().stream().map(store::profile)
            .map(f->new NetworkProfile.Contact(f.id(),f.name(),online.test(f.id())))
            .sorted(Comparator.comparing(NetworkProfile.Contact::online).reversed().thenComparing(NetworkProfile.Contact::name,String.CASE_INSENSITIVE_ORDER)).toList();
        List<NetworkProfile.PartyMember> roster=party(id).map(group->group.members().stream()
            .map(m->new NetworkProfile.PartyMember(m,store.profile(m).name(),m.equals(group.leader()))).toList()).orElse(List.of());
        return new NetworkProfile(p.id(),p.name(),p.xp(),p.minutes(),p.kills(),p.deaths(),p.joined(),p.seen(),store.earnedToday(id),store.dailyCap(),p.accepts(),friends,roster);
    }
}
