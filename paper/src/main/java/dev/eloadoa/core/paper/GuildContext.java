package dev.eloadoa.core.paper;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.entity.Player;

/** Read-only optional bridge to existing EloadoaGuilds. */
final class GuildContext {
    static String guild(Player player){
        String result=PlaceholderAPI.setPlaceholders(player,"%eloadoaguilds_name%");
        if(result==null||result.isBlank()||result.contains("%eloadoaguilds_"))return "";
        return result.substring(0,Math.min(40,result.length()));
    }
}
