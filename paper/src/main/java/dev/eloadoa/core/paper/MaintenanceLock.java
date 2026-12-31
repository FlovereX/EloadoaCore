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
        AtomicFile.write(file,locked?"locked\n":"open\n",false);
    }
}
