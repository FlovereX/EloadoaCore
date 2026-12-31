package dev.eloadoa.core.paper;

import java.io.IOException;
import java.nio.file.*;

/** Only a persisted admission lock is restored; countdowns never resume after a process restart. */
final class MaintenanceLock {
    static boolean read(Path file)throws IOException{
        try{
            return switch(Files.readString(file).strip()){
                case "locked" -> true;
                case "open" -> false;
                default -> throw new IOException("Invalid maintenance state");
            };
        }catch(NoSuchFileException e){return false;}
    }
    static void write(Path file,boolean locked)throws IOException{
        Files.createDirectories(file.getParent());
        Path temp=Files.createTempFile(file.getParent(),"maintenance-",".tmp");
        try{
            Files.writeString(temp,locked?"locked\n":"open\n",StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
    }
}
