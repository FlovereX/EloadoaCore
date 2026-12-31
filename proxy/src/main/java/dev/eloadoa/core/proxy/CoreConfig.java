package dev.eloadoa.core.proxy;

import java.io.*;
import java.nio.file.*;
import java.util.*;

record CoreConfig(Set<String> servers,int friendLimit,int partyLimit,int inviteSeconds,int xpPerMinute,int dailyCap,boolean waitingEnabled,String waitingSmp,String waitingLobby) {
    CoreConfig {servers=Set.copyOf(servers);if(servers.isEmpty()||servers.stream().anyMatch(s->!s.matches("[A-Za-z0-9_-]{1,64}"))
        ||friendLimit<1||friendLimit>100||partyLimit<2||partyLimit>8||inviteSeconds<30||inviteSeconds>3600
        ||xpPerMinute<1||xpPerMinute>1000||dailyCap<1||dailyCap>100000
        ||!waitingSmp.matches("[A-Za-z0-9_-]{1,64}")||!waitingLobby.matches("[A-Za-z0-9_-]{1,64}")||waitingSmp.equalsIgnoreCase(waitingLobby))throw new IllegalArgumentException("Invalid core configuration");}
    static CoreConfig read(Path folder)throws IOException{
        Files.createDirectories(folder);Path file=folder.resolve("config.properties");
        Properties p=new Properties();
        if(Files.notExists(file)){
            try(InputStream in=Objects.requireNonNull(CoreConfig.class.getResourceAsStream("/config.properties"))){Files.copy(in,file);}
        }
        try(InputStream in=Files.newInputStream(file)){p.load(in);}
        try{
            Set<String> servers=new HashSet<>();
            for(String server:p.getProperty("enabled-servers","eloadoa").split(","))if(!server.isBlank())servers.add(server.strip().toLowerCase(Locale.ROOT));
            return new CoreConfig(servers,number(p,"friend-limit","50"),number(p,"party-limit","8"),number(p,"invite-seconds","300"),number(p,"xp-per-active-minute","10"),number(p,"daily-xp-cap","1200"),bool(p,"maintenance-wait.enabled","true"),p.getProperty("maintenance-wait.smp","eloadoa").strip(),p.getProperty("maintenance-wait.lobby","verify").strip());
        }catch(RuntimeException e){throw new IOException("Invalid EloadoaCore configuration; check config.properties",e);}
    }
    private static boolean bool(Properties p,String k,String d){
        return switch(p.getProperty(k,d).strip().toLowerCase(Locale.ROOT)){case "true"->true;case "false"->false;default->throw new IllegalArgumentException("Invalid boolean "+k);};
    }
    private static int number(Properties p,String k,String d){return Integer.parseInt(p.getProperty(k,d).strip());}
    boolean allowed(String server){return servers.contains(server.toLowerCase(Locale.ROOT));}
}
