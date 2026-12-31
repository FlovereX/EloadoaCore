package dev.eloadoa.core.paper;

import dev.eloadoa.core.protocol.Wire.MuteState;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import java.util.UUID;

/** Reads EssentialsX mutes without a compile-time dependency. Anything unverifiable is not "clear". */
final class MuteCheck {
    private MuteCheck(){}
    /** Server thread only: EssentialsX user data is not safe to read elsewhere. */
    static MuteState of(UUID player){
        if(!Bukkit.isPrimaryThread())return MuteState.UNAVAILABLE;
        Plugin essentials=Bukkit.getPluginManager().getPlugin("Essentials");
        if(essentials==null||!essentials.isEnabled())return MuteState.UNAVAILABLE;
        try{
            Object user=essentials.getClass().getMethod("getUser",UUID.class).invoke(essentials,player);
            if(user==null)return MuteState.UNAVAILABLE;
            Object muted=user.getClass().getMethod("isMuted").invoke(user);
            return Boolean.FALSE.equals(muted)?MuteState.CLEAR:Boolean.TRUE.equals(muted)?MuteState.MUTED:MuteState.UNAVAILABLE;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){return MuteState.UNAVAILABLE;}
    }
}
