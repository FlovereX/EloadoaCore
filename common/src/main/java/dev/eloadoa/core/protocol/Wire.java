package dev.eloadoa.core.protocol;

import dev.eloadoa.core.api.NetworkProfile;
import java.io.*;
import java.util.*;

/** Small bounded protocol; identity is taken from the trusted connection, not from a request. */
public final class Wire {
    public static final String CHANNEL="eloadoa:core";
    public static final int MAX_BYTES=16384;
    private static final int VERSION=1, RESPONSE=20, MUTE_QUERY=21, MUTE_REPLY=22, PARTY_SHIELD=23;
    public enum Kind { PROFILE, ACTIVE, KILL, DEATH }
    public record Request(Kind kind,UUID nonce) {
        public Request {Objects.requireNonNull(kind);Objects.requireNonNull(nonce);}
    }
    public record Response(UUID nonce,NetworkProfile profile) {
        public Response {Objects.requireNonNull(nonce);Objects.requireNonNull(profile);}
    }
    /** Party chat runs on the proxy; only the player's Paper server knows EssentialsX mutes. */
    public enum MuteState { CLEAR, MUTED, UNAVAILABLE }
    public record MuteQuery(UUID nonce,UUID player) {
        public MuteQuery {Objects.requireNonNull(nonce);Objects.requireNonNull(player);}
    }
    public record MuteReply(UUID nonce,UUID player,MuteState state) {
        public MuteReply {Objects.requireNonNull(nonce);Objects.requireNonNull(player);Objects.requireNonNull(state);}
    }
    /** Players with the same group cannot hurt each other. No group means no protection. */
    public record PartyShield(UUID player,Optional<UUID> group) {
        public PartyShield {Objects.requireNonNull(player);Objects.requireNonNull(group);}
    }
    private Wire(){}
    @FunctionalInterface private interface Writer {void write(DataOutputStream out)throws IOException;}
    private static byte[] encode(Writer writer){
        try{
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            try(DataOutputStream out=new DataOutputStream(b)){writer.write(out);}
            byte[] bytes=b.toByteArray();if(bytes.length>MAX_BYTES)throw new IllegalArgumentException("Message too large");return bytes;
        }catch(IOException e){throw new IllegalArgumentException("Invalid message",e);}
    }
    private static DataInputStream input(byte[] bytes)throws IOException{
        if(bytes==null||bytes.length<2||bytes.length>MAX_BYTES)throw new IOException("Invalid message length");
        var in=new DataInputStream(new ByteArrayInputStream(bytes));
        if(in.readUnsignedByte()!=VERSION)throw new IOException("Protocol mismatch");
        return in;
    }
    private static void uuid(DataOutputStream out,UUID id)throws IOException{out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());}
    private static UUID uuid(DataInputStream in)throws IOException{return new UUID(in.readLong(),in.readLong());}
    private static void end(DataInputStream in)throws IOException{if(in.read()!=-1)throw new IOException("Trailing data");}
    public static byte[] request(Request request){return encode(out->{out.writeByte(VERSION);out.writeByte(request.kind().ordinal());uuid(out,request.nonce());});}
    public static Request readRequest(byte[] bytes)throws IOException{
        try(DataInputStream in=input(bytes)){
            int op=in.readUnsignedByte();
            if(op>=Kind.values().length)throw new IOException("Unknown request");
            Request r=new Request(Kind.values()[op],uuid(in));end(in);return r;
        }
    }
    public static byte[] response(Response response){return encode(out->{
        out.writeByte(VERSION);out.writeByte(RESPONSE);uuid(out,response.nonce());
        NetworkProfile p=response.profile();uuid(out,p.id());out.writeUTF(p.name());
        out.writeLong(p.xp());out.writeLong(p.activeMinutes());out.writeLong(p.kills());out.writeLong(p.deaths());
        out.writeLong(p.joinedAt());out.writeLong(p.seenAt());out.writeInt(p.dailyXp());out.writeInt(p.dailyCap());out.writeBoolean(p.acceptsRequests());
        out.writeByte(p.friends().size());for(var f:p.friends()){uuid(out,f.id());out.writeUTF(f.name());out.writeBoolean(f.online());}
        out.writeByte(p.party().size());for(var m:p.party()){uuid(out,m.id());out.writeUTF(m.name());out.writeBoolean(m.leader());}
    });}
    public static Response readResponse(byte[] bytes)throws IOException{
        try(DataInputStream in=input(bytes)){
            if(in.readUnsignedByte()!=RESPONSE)throw new IOException("Not a profile response");
            UUID nonce=uuid(in),id=uuid(in);String name=in.readUTF();
            long xp=in.readLong(),minutes=in.readLong(),kills=in.readLong(),deaths=in.readLong(),joined=in.readLong(),seen=in.readLong();
            int daily=in.readInt(),cap=in.readInt();boolean privacy=in.readBoolean();
            int nf=in.readUnsignedByte();if(nf>100)throw new IOException("Too many friends");
            var friends=new ArrayList<NetworkProfile.Contact>();
            for(int i=0;i<nf;i++)friends.add(new NetworkProfile.Contact(uuid(in),in.readUTF(),in.readBoolean()));
            int np=in.readUnsignedByte();if(np>8)throw new IOException("Too many party members");
            var party=new ArrayList<NetworkProfile.PartyMember>();
            for(int i=0;i<np;i++)party.add(new NetworkProfile.PartyMember(uuid(in),in.readUTF(),in.readBoolean()));
            end(in);return new Response(nonce,new NetworkProfile(id,name,xp,minutes,kills,deaths,joined,seen,daily,cap,privacy,friends,party));
        }catch(IllegalArgumentException e){throw new IOException("Invalid profile response",e);}
    }
    private static boolean operation(byte[] bytes,int op){return bytes!=null&&bytes.length>=2&&bytes[0]==VERSION&&(bytes[1]&0xff)==op;}
    public static boolean isMuteQuery(byte[] bytes){return operation(bytes,MUTE_QUERY);}
    public static boolean isMuteReply(byte[] bytes){return operation(bytes,MUTE_REPLY);}
    public static byte[] muteQuery(MuteQuery q){return encode(out->{out.writeByte(VERSION);out.writeByte(MUTE_QUERY);uuid(out,q.nonce());uuid(out,q.player());});}
    public static MuteQuery readMuteQuery(byte[] bytes)throws IOException{
        try(DataInputStream in=input(bytes)){
            if(in.readUnsignedByte()!=MUTE_QUERY)throw new IOException("Not a mute query");
            MuteQuery q=new MuteQuery(uuid(in),uuid(in));end(in);return q;
        }
    }
    public static byte[] muteReply(MuteReply r){return encode(out->{
        out.writeByte(VERSION);out.writeByte(MUTE_REPLY);uuid(out,r.nonce());uuid(out,r.player());out.writeByte(r.state().ordinal());
    });}
    public static MuteReply readMuteReply(byte[] bytes)throws IOException{
        try(DataInputStream in=input(bytes)){
            if(in.readUnsignedByte()!=MUTE_REPLY)throw new IOException("Not a mute reply");
            UUID nonce=uuid(in),player=uuid(in);int state=in.readUnsignedByte();
            if(state>=MuteState.values().length)throw new IOException("Unknown mute state");
            end(in);return new MuteReply(nonce,player,MuteState.values()[state]);
        }
    }
    public static boolean isPartyShield(byte[] bytes){return operation(bytes,PARTY_SHIELD);}
    public static byte[] partyShield(PartyShield s){return encode(out->{
        out.writeByte(VERSION);out.writeByte(PARTY_SHIELD);uuid(out,s.player());out.writeByte(s.group().isPresent()?1:0);
        if(s.group().isPresent())uuid(out,s.group().get());
    });}
    public static PartyShield readPartyShield(byte[] bytes)throws IOException{
        try(DataInputStream in=input(bytes)){
            if(in.readUnsignedByte()!=PARTY_SHIELD)throw new IOException("Not a party shield");
            UUID player=uuid(in);int present=in.readUnsignedByte();if(present>1)throw new IOException("Invalid flag");
            Optional<UUID> group=present==1?Optional.of(uuid(in)):Optional.empty();
            end(in);return new PartyShield(player,group);
        }
    }
}
