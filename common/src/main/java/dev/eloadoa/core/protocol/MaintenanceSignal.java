package dev.eloadoa.core.protocol;

/** Read-only private backend status marker. Never an authorization credential. */
public final class MaintenanceSignal {
    private MaintenanceSignal(){}
    public static final String KICK_REASON="Eloadoa SMP is under maintenance. Please check Discord for updates.";
    public static final String OPEN=" [EloadCoreWait/1:OPEN]";
    public static final String LOCKED=" [EloadCoreWait/1:LOCKED]";
    public enum Status { OPEN, LOCKED, UNKNOWN, UNREACHABLE }
    public static String advertise(String version,boolean open){
        if(version==null)version="";
        if(version.endsWith(OPEN))version=version.substring(0,version.length()-OPEN.length());
        if(version.endsWith(LOCKED))version=version.substring(0,version.length()-LOCKED.length());
        return version+(open?OPEN:LOCKED);
    }
    public static Status parse(String version){
        if(version==null)return Status.UNKNOWN;
        if(version.endsWith(OPEN))return version.substring(0,version.length()-OPEN.length()).contains("[EloadCoreWait/")?Status.UNKNOWN:Status.OPEN;
        if(version.endsWith(LOCKED))return version.substring(0,version.length()-LOCKED.length()).contains("[EloadCoreWait/")?Status.UNKNOWN:Status.LOCKED;
        return Status.UNKNOWN;
    }
}
