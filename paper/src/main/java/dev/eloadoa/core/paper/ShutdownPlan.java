package dev.eloadoa.core.paper;

import java.util.Locale;
import java.util.OptionalInt;

/** Countdown uses elapsed time, not tick count or changes to the wall clock. */
final class ShutdownPlan {
    private static final int[] WARNINGS={300,180,60,30,10,5,4,3,2,1};
    final int duration;
    final long deadlineMs;
    final boolean previouslyLocked,restart;
    private final long startMs;
    private int previous;
    ShutdownPlan(int seconds,long monotonicMs,long wallMs,boolean previouslyLocked){
        this(seconds,monotonicMs,wallMs,previouslyLocked,false);
    }
    ShutdownPlan(int seconds,long monotonicMs,long wallMs,boolean previouslyLocked,boolean restart){
        if(seconds<30||seconds>86400)throw new IllegalArgumentException("Duration must be 30 seconds to 24 hours");
        duration=seconds;startMs=monotonicMs;deadlineMs=wallMs+seconds*1000L;
        this.previouslyLocked=previouslyLocked;this.restart=restart;previous=seconds;
    }
    String action(){return restart?"restart":"shutdown";}
    static OptionalInt parse(String input){
        if(input==null||!input.matches("[0-9]{1,5}[smh]"))return OptionalInt.empty();
        long amount=Long.parseLong(input.substring(0,input.length()-1));
        long seconds=amount*switch(input.charAt(input.length()-1)){case 's'->1;case 'm'->60;default->3600;};
        return seconds>=30&&seconds<=86400?OptionalInt.of((int)seconds):OptionalInt.empty();
    }
    int remaining(long now){
        long elapsed=Math.max(0,now-startMs);
        return (int)Math.max(0,(duration*1000L-elapsed+999)/1000);
    }
    /** At most one announcement after lag; never replay skipped warnings. */
    boolean warning(int remaining){
        boolean crossed=false;
        for(int threshold:WARNINGS)if(previous>threshold&&remaining<=threshold)crossed=true;
        previous=Math.min(previous,remaining);
        return remaining>0&&crossed;
    }
    static String display(int seconds){
        return String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds%3600/60,seconds%60);
    }
}
