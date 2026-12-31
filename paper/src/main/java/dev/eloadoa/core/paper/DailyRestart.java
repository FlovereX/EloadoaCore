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
    /** YAML reads an unquoted 18:00 as 18*60 and 18:30:15 as seconds, so both forms are accepted. */
    static LocalTime time(Object value){
        if(value instanceof Integer n){
            // One hour or more: smaller numbers cannot come from an unquoted time and are probably mistakes.
            if(n>=60&&n<1440)return LocalTime.ofSecondOfDay(n*60L);
            if(n>=3600&&n<86400)return LocalTime.ofSecondOfDay(n);
            throw new IllegalArgumentException("Not a time of day: "+n);
        }
        String text=String.valueOf(value);
        return LocalTime.parse(text.matches("[0-9]:.*")?"0"+text:text);
    }
    String time(){return time+" "+zone;}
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
