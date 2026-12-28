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
    private static final java.util.regex.Pattern PLAYER_NAME = java.util.regex.Pattern.compile(
        "[A-Za-z0-9_]{1,16}|\\.[\\p{L}\\p{M}\\p{N}_]+(?:#[0-9]{1,14})?");
    /** Names are display/lookup labels, not credentials. The default Floodgate dot prefix
     * separates Bedrock gamertags from Java names; bounded length keeps snapshots small. */
    public static boolean validName(String name){
        return name!=null&&name.length()<=33&&PLAYER_NAME.matcher(name).matches();
    }
    public static String requireName(String name){
        if(!validName(name))throw new IllegalArgumentException("Invalid Minecraft profile name");
        return name;
    }
    public int level(){return Progression.level(xp);}
    public int progressPercent(){return Progression.percent(xp);}
}
