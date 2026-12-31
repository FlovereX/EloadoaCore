package dev.eloadoa.core.paper;

import java.time.*;

/** A missed daily window is skipped, never caught up immediately after startup or maintenance. */
final class DailyRestart {
    private final ZoneId zone;
    private final LocalTime time;
    final int warningSeconds;
    private ZonedDateTime target;
    DailyRestart(ZoneId zone,LocalTime time,int warningSeconds){
        if(warningSeconds<30||warningSeconds>3600)throw new IllegalArgumentException("Daily restart warning must be 30 to 3600 seconds");
        this.zone=zone;this.time=time;this.warningSeconds=warningSeconds;
    }
    private ZonedDateTime after(Instant now){
        LocalDate day=now.atZone(zone).toLocalDate();
        ZonedDateTime candidate=day.atTime(time).atZone(zone);
        while(!candidate.toInstant().minusSeconds(warningSeconds).isAfter(now)){
            day=day.plusDays(1);candidate=day.atTime(time).atZone(zone);
        }
        return candidate;
    }
    void start(Instant now){target=after(now);}
    String next(){return target==null?"Waiting for server startup":target.toString();}
    boolean due(Instant now){
        if(target==null){start(now);return false;}
        Instant begins=target.toInstant().minusSeconds(warningSeconds);
        if(now.isBefore(begins))return false;
        // Advance before the caller attempts scheduling, including if locked.
        target=after(now);
        return !now.isAfter(begins.plusSeconds(15));
    }
}
