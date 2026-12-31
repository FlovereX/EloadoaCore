package dev.eloadoa.core.proxy;

import dev.eloadoa.core.protocol.MaintenanceSignal.Status;

/** One displacement, one automatic attempt. All times are monotonic milliseconds. */
final class ReturnTicket {
    static final long ARRIVE_TIMEOUT=30000L, WAIT_TIMEOUT=24*60*60*1000L, ATTEMPT_TIMEOUT=30000L, OPEN_CONFIRM_MS=10000L;
    enum Stage { PENDING, WAITING, CONFIRMING, READY, ATTEMPTING }
    private Stage stage=Stage.PENDING;
    private final long created;
    private long arrived,firstOpen,attempted;
    ReturnTicket(long now){created=now;}
    Stage stage(){return stage;}
    long arrivalTime(){return arrived;}
    boolean arrive(long now){
        if(stage!=Stage.PENDING||expired(now))return false;
        arrived=now;stage=Stage.WAITING;return true;
    }
    boolean expired(long now){
        return switch(stage){
            case PENDING -> now-created>=ARRIVE_TIMEOUT;
            case ATTEMPTING -> now-attempted>=ATTEMPT_TIMEOUT;
            default -> now-arrived>=WAIT_TIMEOUT;
        };
    }
    /** A response to a probe started before arrival cannot qualify the session. */
    boolean observe(Status status,long probeStarted,long now){
        if(stage==Stage.PENDING||stage==Stage.ATTEMPTING||expired(now)||probeStarted<arrived)return false;
        if(status!=Status.OPEN){
            stage=Stage.WAITING;return false;
        }
        if(stage==Stage.WAITING){firstOpen=now;stage=Stage.CONFIRMING;return true;}
        if(stage==Stage.CONFIRMING&&now-firstOpen>=OPEN_CONFIRM_MS)stage=Stage.READY;
        return false;
    }
    boolean attempt(long now){
        if(stage!=Stage.READY||expired(now))return false;
        attempted=now;stage=Stage.ATTEMPTING;return true;
    }
}
