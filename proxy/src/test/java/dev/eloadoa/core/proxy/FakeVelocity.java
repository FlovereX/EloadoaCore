package dev.eloadoa.core.proxy;

import com.velocitypowered.api.command.*;
import com.velocitypowered.api.event.connection.*;
import com.velocitypowered.api.event.proxy.*;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.messages.*;
import com.velocitypowered.api.proxy.server.*;
import com.velocitypowered.api.scheduler.*;
import dev.eloadoa.core.protocol.Wire;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.slf4j.Logger;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

/** Runs the real proxy plugin, from this build or a released JAR, against a tiny fake Velocity. */
public final class FakeVelocity {
    private static final ChannelIdentifier CHANNEL=MinecraftChannelIdentifier.from(Wire.CHANNEL);
    static final class Loader extends URLClassLoader {
        Loader(URL source){super(new URL[]{source},FakeVelocity.class.getClassLoader());}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            synchronized(getClassLoadingLock(name)){
                Class<?> found=findLoadedClass(name);
                if(found==null&&name.startsWith("dev.eloadoa."))try{found=findClass(name);}catch(ClassNotFoundException ignored){}
                return found!=null?found:super.loadClass(name,resolve);
            }
        }
    }
    static final class Client {
        final UUID id;final String name;Player player;ServerConnection connection;boolean reachable=true;
        final List<String> seen=new ArrayList<>();final Set<String> denied=new HashSet<>();
        /** Every plugin message the proxy sent to this player's backend. */
        final List<byte[]> toBackend=new ArrayList<>();
        Client(UUID id,String name){this.id=id;this.name=name;}
        boolean saw(String text){return seen.stream().anyMatch(s->s.contains(text));}
        List<Wire.MuteQuery> questions()throws Exception{
            var list=new ArrayList<Wire.MuteQuery>();for(byte[] b:toBackend)if(Wire.isMuteQuery(b))list.add(Wire.readMuteQuery(b));return list;
        }
    }
    private static final class Task {long due,period;Runnable run;boolean dead;}
    final Map<String,SimpleCommand> commands=new HashMap<>();
    final Map<UUID,Client> online=new LinkedHashMap<>();
    final List<String> log=new ArrayList<>();
    private final List<Task> tasks=new ArrayList<>();
    private long time;
    final Object plugin;
    FakeVelocity(Path folder,URL source,String... taken)throws Exception{
        for(String name:taken)commands.put(name,null);
        CommandManager manager=stub(CommandManager.class,Map.of(
            "hasCommand",a->commands.containsKey(a[0]),
            "metaBuilder",a->{
                List<String> names=new ArrayList<>(List.of((String)a[0]));CommandMeta.Builder[] self=new CommandMeta.Builder[1];
                self[0]=stub(CommandMeta.Builder.class,Map.of("aliases",b->{names.addAll(List.of((String[])b[0]));return self[0];},"plugin",b->self[0],
                    "build",b->stub(CommandMeta.class,Map.of("getAliases",c->names))));return self[0];},
            "register",a->{for(String n:((CommandMeta)a[0]).getAliases())commands.put(n,(SimpleCommand)a[1]);return null;}));
        Scheduler scheduler=stub(Scheduler.class,Map.of("buildTask",a->{
            Task t=new Task();t.run=(Runnable)a[1];Scheduler.TaskBuilder[] self=new Scheduler.TaskBuilder[1];
            self[0]=stub(Scheduler.TaskBuilder.class,Map.of("delay",b->{t.due=time+(b[0] instanceof java.time.Duration d?d.toMillis():((java.util.concurrent.TimeUnit)b[1]).toMillis((Long)b[0]));return self[0];},
                "repeat",b->{t.period=b[0] instanceof java.time.Duration d?d.toMillis():((java.util.concurrent.TimeUnit)b[1]).toMillis((Long)b[0]);return self[0];},"schedule",b->{tasks.add(t);return stub(ScheduledTask.class,Map.of("cancel",c->{t.dead=true;return null;}));}));
            return self[0];}));
        var registrar=stub(ChannelRegistrar.class,Map.of());
        ProxyServer proxy=stub(ProxyServer.class,Map.of("getCommandManager",a->manager,"getScheduler",a->scheduler,"getChannelRegistrar",a->registrar,
            "getAllPlayers",a->online.values().stream().map(c->c.player).toList(),
            "getPlayer",a->online.values().stream().filter(c->a[0].equals(c.id)||a[0].equals(c.name)).map(c->c.player).findFirst()));
        Logger logger=stub(Logger.class,Map.of("error",a->{log.add("ERROR "+Arrays.toString(a));return null;},"warn",a->{log.add("WARN "+Arrays.toString(a));return null;},"info",a->{log.add("INFO "+Arrays.toString(a));return null;}));
        Class<?> type=new Loader(source).loadClass("dev.eloadoa.core.proxy.EloadoaCoreProxy");
        plugin=type.getConstructor(ProxyServer.class,Logger.class,Path.class).newInstance(proxy,logger,folder);
        call("initialize",new ProxyInitializeEvent());
    }
    static URL build()throws Exception{return Path.of(FakeVelocity.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolveSibling("classes").toUri().toURL();}
    /** A released JAR from dist, for checks against what the proxy runs today. */
    static URL released(String name)throws Exception{return Path.of(build().toURI()).resolve("../../../dist/"+name).normalize().toUri().toURL();}
    void call(String method,Object event)throws Exception{
        try{plugin.getClass().getMethod(method,event.getClass()).invoke(plugin,event);}
        catch(InvocationTargetException e){throw new AssertionError("plugin threw from "+method,e.getCause());}
    }
    /** Lets scheduled work run as if this many milliseconds had passed. */
    void pass(long ms){
        time+=ms;for(Task t:List.copyOf(tasks))if(!t.dead&&t.due<=time){if(t.period>0)t.due=time+t.period;else t.dead=true;t.run.run();}
        tasks.removeIf(t->t.dead);
    }
    void stop()throws Exception{call("shutdown",new ProxyShutdownEvent());}
    /** One-off work only. */
    int waitingTasks(){return (int)tasks.stream().filter(t->!t.dead&&t.period==0).count();}
    Client client(UUID id,String name,String server){
        Client c=new Client(id,name);
        c.player=stub(Player.class,Map.of("getUniqueId",a->c.id,"getUsername",a->c.name,"getCurrentServer",a->Optional.ofNullable(c.connection),
            "getPermissionValue",a->c.denied.contains(a[0])?Tristate.FALSE:Tristate.UNDEFINED,
            "sendMessage",a->{c.seen.add(PlainTextComponentSerializer.plainText().serialize((Component)a[0]));return null;}));
        if(server!=null)c.connection=connection(c,server);
        return c;
    }
    ServerConnection connection(Client c,String server){
        var info=new ServerInfo(server,new InetSocketAddress(InetAddress.getLoopbackAddress(),25565));
        return stub(ServerConnection.class,Map.of("getPlayer",a->c.player,"getServerInfo",a->info,"sendPluginMessage",a->{if(c.reachable)c.toBackend.add((byte[])a[1]);return c.reachable;}));
    }
    Client join(String name)throws Exception{
        Client c=client(UUID.randomUUID(),name,"eloadoa");online.put(c.id,c);
        call("connected",new com.velocitypowered.api.event.player.ServerPostConnectEvent(c.player,null));return c;
    }
    void leave(Client c)throws Exception{online.remove(c.id);call("disconnected",new DisconnectEvent(c.player,DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));}
    List<String> run(Client who,String line){
        String[] parts=line.split(" ");SimpleCommand command=commands.get(parts[0]);if(command==null)throw new AssertionError("No command "+parts[0]);
        String[] args=Arrays.copyOfRange(parts,1,parts.length);who.seen.clear();
        command.execute(stub(SimpleCommand.Invocation.class,Map.of("source",a->who.player,"arguments",a->args)));return List.copyOf(who.seen);
    }
    /** Delivers a plugin message as Velocity would. Returns true when the proxy kept it from being forwarded. */
    boolean deliver(ChannelMessageSource from,ChannelMessageSink to,byte[] data)throws Exception{
        PluginMessageEvent event=new PluginMessageEvent(from,to,CHANNEL,data);call("message",event);return !event.getResult().isAllowed();
    }
    void answer(Client c,Wire.MuteQuery q,Wire.MuteState state)throws Exception{deliver(c.connection,c.player,Wire.muteReply(new Wire.MuteReply(q.nonce(),q.player(),state)));}

    interface Call {Object apply(Object[] args)throws Throwable;}
    static <T> T stub(Class<T> type,Map<String,Call> calls){
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(FakeVelocity.class.getClassLoader(),new Class<?>[]{type},(self,method,args)->{
            Call call=calls.get(method.getName());if(call!=null)return call.apply(args==null?new Object[0]:args);
            switch(method.getName()){
                case "equals":return self==args[0];
                case "hashCode":return System.identityHashCode(self);
                case "toString":return "fake "+type.getSimpleName();
                default:
            }
            Class<?> r=method.getReturnType();
            if(r==boolean.class)return false;if(r==int.class)return 0;if(r==long.class)return 0L;if(r==Optional.class)return Optional.empty();
            if(r==String.class)return "";if(r==Collection.class||r==List.class)return List.of();return null;
        }));
    }
}
