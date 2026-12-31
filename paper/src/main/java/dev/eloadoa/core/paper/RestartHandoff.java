package dev.eloadoa.core.paper;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Single-use restart intent. No arbitrary command can be supplied through a marker. */
final class RestartHandoff {
    static final String PANEL="panel", REQUEST="restart-request.txt", RESUME="restart-resume.txt", PANEL_FILE="restart-panel.txt";
    static final long MAX_AGE_MS=15*60*1000L;
    private static final Pattern TOKEN=Pattern.compile("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}");
    record Intent(String token,boolean previouslyLocked,long issuedAt){
        String encode(){return token+" "+(previouslyLocked?"locked":"open")+" "+issuedAt+"\n";}
    }
    static boolean validToken(String token){return token!=null&&TOKEN.matcher(token).matches();}
    static boolean validIntentToken(String token){return PANEL.equals(token)||validToken(token);}
    static Optional<Intent> parse(String line,String expected,long now){
        if(line==null||line.length()>128||!validIntentToken(expected))return Optional.empty();
        String[] fields=line.strip().split(" ",-1);
        if(fields.length!=3||!expected.equals(fields[0])||!Set.of("open","locked").contains(fields[1])
            ||!fields[2].matches("[0-9]{1,16}"))return Optional.empty();
        long issued=Long.parseLong(fields[2]);
        if(issued<=0||issued>now||now-issued>MAX_AGE_MS)return Optional.empty();
        return Optional.of(new Intent(expected,fields[1].equals("locked"),issued));
    }
    static void write(Path path,Intent intent)throws IOException{
        if(!validIntentToken(intent.token())||intent.issuedAt()<=0)throw new IOException("Invalid restart intent");
        Files.createDirectories(path.getParent());
        Path tmp=Files.createTempFile(path.getParent(),"restart-",".tmp");
        try{
            Files.writeString(tmp,intent.encode(),StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    /** Delete before reopening. A failed, expired or malformed marker never opens admission. */
    static Optional<Intent> consume(Path path,String expected,long now)throws IOException{
        if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS))return Optional.empty();
        Optional<Intent> intent=Optional.empty();
        if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)<=128)
            intent=parse(Files.readString(path),expected,now);
        Files.delete(path);
        return intent;
    }
}
