package dev.eloadoa.core.paper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** A crash or power loss leaves either the old file or the complete new one, already on disk. */
final class AtomicFile {
    private AtomicFile(){}
    static void write(Path target,String text,boolean keepMode)throws IOException{
        Path folder=target.toAbsolutePath().getParent();Files.createDirectories(folder);
        Path temp=Files.createTempFile(folder,"eloadoa-",".tmp");
        try{
            if(keepMode)try{Files.setPosixFilePermissions(temp,Files.getPosixFilePermissions(target));}
            catch(UnsupportedOperationException ignored){/* not a POSIX file system */}
            try(FileChannel out=FileChannel.open(temp,StandardOpenOption.WRITE)){
                ByteBuffer data=ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
                while(data.hasRemaining())out.write(data);
                out.force(true);
            }
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
        syncFolder(folder);
    }
    /** Makes a rename or deletion itself durable. Best effort: some file systems cannot do this. */
    static void syncFolder(Path folder){
        try(FileChannel directory=FileChannel.open(folder,StandardOpenOption.READ)){directory.force(true);}
        catch(IOException ignored){/* the data itself is already safe */}
    }
}
