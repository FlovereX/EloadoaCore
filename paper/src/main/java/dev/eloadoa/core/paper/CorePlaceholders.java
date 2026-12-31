package dev.eloadoa.core.paper;

import dev.eloadoa.core.api.EloadoaCoreApi;
import dev.eloadoa.core.api.NetworkProfile;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import java.util.Locale;

/** Kept in separate class so Paper can load Core without PlaceholderAPI. */
final class CorePlaceholders extends PlaceholderExpansion {
    private final EloadoaCoreApi api;
    private final String version;
    CorePlaceholders(EloadoaCoreApi api,String version){this.api=api;this.version=version;}
    static Runnable install(EloadoaCoreApi api,String version){
        CorePlaceholders e=new CorePlaceholders(api,version);return e.register()?()->e.unregister():null;
    }
    @Override public String getIdentifier(){return "eloadoacore";}
    @Override public String getAuthor(){return "Eloadoa Network";}
    @Override public String getVersion(){return version;}
    @Override public boolean persist(){return true;}
    @Override public String onRequest(OfflinePlayer player,String params){return value(player==null?null:api.cachedProfile(player.getUniqueId()).orElse(null),params);}
    static String value(NetworkProfile p,String key){
        key=key.toLowerCase(Locale.ROOT);
        if(!java.util.Set.of("level","xp","active_minutes","kills","deaths","friends","party_size","daily_xp","daily_cap").contains(key))return null;
        if(p==null)return "";
        return switch(key){
            case "level"->Integer.toString(p.level());case "xp"->Long.toString(p.xp());case "active_minutes"->Long.toString(p.activeMinutes());
            case "kills"->Long.toString(p.kills());case "deaths"->Long.toString(p.deaths());case "friends"->Integer.toString(p.friends().size());
            case "party_size"->Integer.toString(p.party().size());case "daily_xp"->Integer.toString(p.dailyXp());case "daily_cap"->Integer.toString(p.dailyCap());
            default->null;
        };
    }
}
