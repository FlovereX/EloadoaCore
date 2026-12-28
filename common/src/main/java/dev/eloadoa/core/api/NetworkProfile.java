package dev.eloadoa.core.api;

import java.util.*;

/** Immutable, versioned read model. No live player or platform objects. */
public record NetworkProfile(UUID id,String name,long xp,long activeMinutes,long kills,long deaths,
                             long joinedAt,long seenAt,int dailyXp,int dailyCap,
                             boolean acceptsRequests,List<Contact> friends,List<PartyMember> party) {
    public record Contact(UUID id,String name,boolean online) {
        public Contact {Objects.requireNonNull(id);requireName(name);}
    }
    public record PartyMember(UUID id,String name,boolean leader) {
        public PartyMember {Objects.requireNonNull(id);requireName(name);}
    }
    public NetworkProfile {
        Objects.requireNonNull(id);requireName(name);
        if(xp<0||xp>Progression.MAX_XP||activeMinutes<0||kills<0||deaths<0||joinedAt<0||seenAt<joinedAt
            ||dailyXp<0||dailyCap<1||dailyCap>100000||friends.size()>100||party.size()>8)throw new IllegalArgumentException("Invalid profile");
        friends=List.copyOf(friends);party=List.copyOf(party);
        Set<UUID> seen=new HashSet<>();
        for(Contact c:friends)if(c.id().equals(id)||!seen.add(c.id()))throw new IllegalArgumentException("Duplicate/self friend");
        seen.clear();
        for(PartyMember m:party)if(!seen.add(m.id()))throw new IllegalArgumentException("Duplicate party member");
        if(!party.isEmpty()&&(!seen.contains(id)||party.stream().filter(PartyMember::leader).count()!=1))throw new IllegalArgumentException("Invalid party");
    }
    public static String requireName(String name){
        if(name==null||!name.matches("[A-Za-z0-9_]{1,16}"))throw new IllegalArgumentException("Invalid Minecraft profile name");
        return name;
    }
    public int level(){return Progression.level(xp);}
    public int progressPercent(){return Progression.percent(xp);}
}
