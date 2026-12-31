package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.MaintenanceSignal;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;

final class MaintenanceKick {
    private MaintenanceKick(){}
    static boolean eligible(boolean exactBackend,boolean established,boolean previouslyAdmitted,boolean permitted,Component reason){
        return exactBackend&&established&&previouslyAdmitted&&permitted&&reason!=null&&maintenanceReason(reason);
    }
    /** Match the original backend's exact text, regardless of serialization styles.
     * Never treat generic kicks, bans, login denials or connection failures as maintenance. */
    static boolean maintenanceReason(Component reason){
        StringBuilder text=new StringBuilder();
        return flatten(reason,text,0)&&text.toString().equals(MaintenanceSignal.KICK_REASON);
    }
    private static boolean flatten(Component c,StringBuilder text,int depth){
        if(depth>8||!(c instanceof TextComponent t))return false;
        if(t.content().length()>MaintenanceSignal.KICK_REASON.length()-text.length())return false;
        text.append(t.content());
        if(c.children().size()>16)return false;
        for(Component child:c.children())if(!flatten(child,text,depth+1))return false;
        return true;
    }
}
