package dev.eloadoa.core.paper;

import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.UUID;

/** Only reads the existing Skript contribution counter; never changes it. */
final class ForemanContext {
    private final Method getter;
    ForemanContext(Plugin skript)throws ReflectiveOperationException{
        getter=Class.forName("ch.njol.skript.variables.Variables",true,skript.getClass().getClassLoader()).getMethod("getVariable",String.class,Event.class,boolean.class);
    }
    int phase()throws ReflectiveOperationException{
        Object value=getter.invoke(null,"eloadoa::foreman-v2::phase::built",null,false);
        if(!(value instanceof Number n))return -1;
        int phase=new BigDecimal(n.toString()).intValueExact();
        return phase>=1&&phase<=5?phase:-1;
    }
    long count(UUID id)throws ReflectiveOperationException{
        Object value=getter.invoke(null,"eloadoa::foreman-v2::players::"+id+"::total",null,false);
        if(value==null)return 0;
        if(!(value instanceof Number n))throw new IllegalArgumentException("Invalid Foreman data");
        long amount=new BigDecimal(n.toString()).longValueExact();
        if(amount<0)throw new IllegalArgumentException("Negative Foreman amount");return amount;
    }
}
