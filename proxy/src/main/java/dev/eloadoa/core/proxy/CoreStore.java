package dev.eloadoa.core.proxy;

import dev.eloadoa.core.api.*;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Proxy-authoritative persistent profiles and symmetric friendships. Every save replaces the whole file atomically.
 * Friend and privacy changes are saved before they take effect. Activity, combat, names and last-seen times change
 * memory first and wait for the next {@link #save()}, because each save costs more as more players join.
 */
class CoreStore {
    static final int MAX_PROFILES=50000;
    private static final ZoneId ZONE=ZoneId.of("America/New_York");
    static final class Denied extends RuntimeException {private static final long serialVersionUID=1;Denied(String message){super(message);}}
    record Profile(UUID id,String name,long xp,long minutes,long kills,long deaths,long joined,long seen,LocalDate day,int daily,
                   boolean accepts,Set<UUID> friends){
        Profile {
            Objects.requireNonNull(id);NetworkProfile.requireName(name);Objects.requireNonNull(day);
            if(xp<0||xp>Progression.MAX_XP||minutes<0||kills<0||deaths<0||joined<0||seen<joined||daily<0||friends.size()>100||friends.contains(id))
                throw new IllegalArgumentException("Invalid profile");
            friends=Set.copyOf(friends);
        }
        Profile identity(String newName,long time){return new Profile(id,newName,xp,minutes,kills,deaths,joined,Math.max(seen,time),day,daily,accepts,friends);}
        Profile activity(LocalDate now,int amount){return new Profile(id,name,xp+amount,Math.addExact(minutes,1),kills,deaths,joined,seen,now,(day.equals(now)?daily:0)+amount,accepts,friends);}
        Profile combat(boolean kill){return new Profile(id,name,xp,minutes,Math.addExact(kills,kill?1:0),Math.addExact(deaths,kill?0:1),joined,seen,day,daily,accepts,friends);}
        Profile privacy(boolean accept){return new Profile(id,name,xp,minutes,kills,deaths,joined,seen,day,daily,accept,friends);}
        Profile friendship(UUID other,boolean add){var updated=new HashSet<>(friends);if(add)updated.add(other);else updated.remove(other);
            return new Profile(id,name,xp,minutes,kills,deaths,joined,seen,day,daily,accepts,updated);}
    }
    record Activity(int awarded,int oldLevel,int newLevel){}
    private final Path path;
    private final Clock clock;
    private final int friendLimit,awardXp,dailyCap;
    private final Consumer<IOException> errors;
    private Map<UUID,Profile> profiles;
    /** Counts changes in memory. Guarded by this. */
    private long version;
    /** Held while writing. May be taken while holding this, never the other way round. */
    private final ReentrantLock disk=new ReentrantLock();
    /** The version on disk. Written only while holding disk. */
    private volatile long saved;
    CoreStore(Path path,Clock clock,int friendLimit,int awardXp,int dailyCap,Consumer<IOException> errors)throws IOException{
        if(friendLimit<1||friendLimit>100||awardXp<1||awardXp>1000||dailyCap<1||dailyCap>100000)throw new IllegalArgumentException("Invalid limits");
        this.path=path;this.clock=clock;this.friendLimit=friendLimit;this.awardXp=awardXp;this.dailyCap=dailyCap;this.errors=errors;
        profiles=load();
    }
    static void require(boolean ok,String message){if(!ok)throw new Denied(message);}
    LocalDate date(){return clock.instant().atZone(ZONE).toLocalDate();}
    int friendLimit(){return friendLimit;}
    int dailyCap(){return dailyCap;}
    synchronized int size(){return profiles.size();}
    synchronized Optional<Profile> find(UUID id){return Optional.ofNullable(profiles.get(id));}
    synchronized Profile profile(UUID id){return find(id).orElseThrow(()->new Denied("Profile unavailable. Join Eloadoa first."));}
    synchronized Optional<Profile> byName(String name){
        // Never resolve a transferred/reused name ambiguously; social relationships use UUIDs.
        List<Profile> found=profiles.values().stream().filter(p->p.name().equalsIgnoreCase(name)).limit(2).toList();
        return found.size()==1?Optional.of(found.getFirst()):Optional.empty();
    }
    synchronized Optional<Profile> friendByName(UUID actor,String name){
        var found=profile(actor).friends().stream().map(profiles::get).filter(p->p.name().equalsIgnoreCase(name)).limit(2).toList();
        return found.size()==1?Optional.of(found.getFirst()):Optional.empty();
    }
    synchronized Profile register(UUID id,String name){
        require(NetworkProfile.validName(name),"Unsupported player name. Contact staff.");Profile prior=profiles.get(id);
        if(prior!=null&&prior.name().equals(name))return prior;
        require(prior!=null||profiles.size()<MAX_PROFILES,"Network profile limit reached. Contact staff.");
        long now=clock.millis();Profile updated=prior==null?new Profile(id,name,0,0,0,0,now,now,date(),0,true,Set.of()):prior.identity(name,now);
        replace(updated);return updated;
    }
    synchronized void seen(UUID id){
        Profile p=profiles.get(id);if(p==null)return;
        replace(p.identity(p.name(),clock.millis()));
    }
    synchronized Activity active(UUID id){
        Profile p=profile(id);LocalDate now=date();
        // Clock rewind cannot reopen a prior day's XP allowance.
        if(now.isBefore(p.day()))now=p.day();
        int daily=p.day().equals(now)?p.daily():0;
        int earned=(int)Math.min(Progression.MAX_XP-p.xp(),Math.min(awardXp,Math.max(0,dailyCap-daily)));
        Profile updated=p.activity(now,earned);replace(updated);
        return new Activity(earned,Progression.level(p.xp()),Progression.level(updated.xp()));
    }
    synchronized void combat(UUID id,boolean kill){replace(profile(id).combat(kill));}
    synchronized int earnedToday(UUID id){Profile p=profile(id);return date().isBefore(p.day())||p.day().equals(date())?p.daily():0;}
    synchronized boolean togglePrivacy(UUID id){Profile p=profile(id);var next=new LinkedHashMap<>(profiles);next.put(id,p.privacy(!p.accepts()));saveNow(next);return !p.accepts();}
    synchronized void checkFriendPossible(UUID a,UUID b){
        require(!a.equals(b),"You cannot friend yourself.");Profile left=profile(a),right=profile(b);
        require(!left.friends().contains(b),"You are already friends.");
        require(left.friends().size()<friendLimit&&right.friends().size()<friendLimit,"One of you has a full friends list.");
    }
    synchronized void addFriend(UUID a,UUID b){
        checkFriendPossible(a,b);
        Profile left=profile(a),right=profile(b);var next=new LinkedHashMap<>(profiles);
        next.put(a,left.friendship(b,true));next.put(b,right.friendship(a,true));saveNow(next);
    }
    synchronized void removeFriend(UUID a,UUID b){
        Profile left=profile(a),right=profile(b);require(left.friends().contains(b),"That player is not your friend.");
        var next=new LinkedHashMap<>(profiles);next.put(a,left.friendship(b,false));next.put(b,right.friendship(a,false));saveNow(next);
    }
    private void replace(Profile p){profiles.put(p.id(),p);version++;}
    /** Saves this state, waiting changes included, or changes nothing. */
    private void saveNow(Map<UUID,Profile> next){
        disk.lock();
        try{write(next.values());saved=version+1;}
        catch(IOException e){errors.accept(e);throw new Denied("Could not save network data; nothing was changed.");}
        finally{disk.unlock();}
        profiles=next;version++;
    }
    /** Saves waiting changes without blocking players. False when there was nothing to do or a save is already running. */
    boolean save()throws IOException{return save(false);}
    /** Saves waiting changes, after any save that is already running. */
    void flush()throws IOException{save(true);}
    private boolean save(boolean wait)throws IOException{
        List<Profile> all;long at;
        synchronized(this){
            if(version==saved)return false;
            all=List.copyOf(profiles.values());at=version;
        }
        if(wait)disk.lock();else if(!disk.tryLock())return false;
        try{
            // A friend change may have saved newer data in the meantime.
            if(at<=saved)return false;
            write(all);saved=at;return true;
        }finally{disk.unlock();}
    }
    private Map<UUID,Profile> load()throws IOException{
        if(Files.notExists(path))return new LinkedHashMap<>();
        Properties prop=new Properties();
        try(InputStream in=Files.newInputStream(path)){prop.load(in);}
        catch(IllegalArgumentException e){throw new IOException("Invalid profile data",e);}
        try{
            if(!"1".equals(prop.getProperty("schema")))throw new IllegalArgumentException("Unknown schema");
            Map<UUID,Profile> map=new LinkedHashMap<>();
            for(String raw:Objects.requireNonNull(prop.getProperty("players")).split(",")){
                if(raw.isEmpty())continue;
                UUID id=UUID.fromString(raw);String key="p."+id+".";
                var friends=new HashSet<UUID>();for(String f:Objects.requireNonNull(prop.getProperty(key+"friends")).split(",")){
                    if(!f.isEmpty()&&!friends.add(UUID.fromString(f)))throw new IllegalArgumentException("Duplicate friend");
                }
                String privacy=prop.getProperty(key+"accepts");
                if(!"true".equals(privacy)&&!"false".equals(privacy))throw new IllegalArgumentException("Invalid privacy");
                Profile p=new Profile(id,prop.getProperty(key+"name"),number(prop,key+"xp"),number(prop,key+"minutes"),
                    number(prop,key+"kills"),number(prop,key+"deaths"),number(prop,key+"joined"),number(prop,key+"seen"),
                    LocalDate.parse(prop.getProperty(key+"day")),Integer.parseInt(prop.getProperty(key+"daily")),Boolean.parseBoolean(privacy),friends);
                if(map.put(id,p)!=null||map.size()>MAX_PROFILES)throw new IllegalArgumentException("Duplicate or too many profiles");
            }
            for(Profile p:map.values())for(UUID f:p.friends()){
                Profile other=map.get(f);if(other==null||!other.friends().contains(p.id()))throw new IllegalArgumentException("Friendship is not symmetric");
            }
            return map;
        }catch(RuntimeException e){throw new IOException("Network profile data invalid. Refusing to replace it.",e);}
    }
    private static long number(Properties p,String key){return Long.parseLong(p.getProperty(key));}
    void write(Collection<Profile> data)throws IOException{
        Properties p=new Properties();p.setProperty("schema","1");
        p.setProperty("players",ids(data.stream().map(Profile::id).toList()));
        for(Profile v:data){
            String k="p."+v.id()+".";
            p.setProperty(k+"name",v.name());p.setProperty(k+"xp",Long.toString(v.xp()));p.setProperty(k+"minutes",Long.toString(v.minutes()));
            p.setProperty(k+"kills",Long.toString(v.kills()));p.setProperty(k+"deaths",Long.toString(v.deaths()));p.setProperty(k+"joined",Long.toString(v.joined()));
            p.setProperty(k+"seen",Long.toString(v.seen()));p.setProperty(k+"day",v.day().toString());p.setProperty(k+"daily",Integer.toString(v.daily()));
            p.setProperty(k+"accepts",Boolean.toString(v.accepts()));p.setProperty(k+"friends",ids(v.friends()));
        }
        Path dest=path.toAbsolutePath(),parent=dest.getParent();Files.createDirectories(parent);
        Path tmp=Files.createTempFile(parent,"profiles-",".tmp");
        try{
            try(FileOutputStream out=new FileOutputStream(tmp.toFile())){p.store(out,"EloadoaCore - stop proxy before editing");out.getFD().sync();}
            Files.move(tmp,dest,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        }finally{try{Files.deleteIfExists(tmp);}catch(IOException ignored){}}
    }
    private static String ids(Collection<UUID> ids){return String.join(",",ids.stream().map(UUID::toString).sorted().toList());}
}
