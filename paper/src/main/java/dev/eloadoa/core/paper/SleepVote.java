package dev.eloadoa.core.paper;

/** Pure quorum/countdown policy. Only actual eligible sleepers count as votes. */
final class SleepVote {
    private SleepVote(){}
    record Tally(int eligible,int sleeping,int deep,int afk,int actualSleepers) {
        Tally {
            if(eligible<0||sleeping<0||deep<0||afk<0||actualSleepers<sleeping||sleeping>eligible||deep>sleeping)
                throw new IllegalArgumentException("Invalid sleep tally");
        }
        int required(int percent){return eligible==0?0:(int)Math.max(1L,(eligible*(long)percent+99L)/100L);}
        boolean quorum(int percent){return eligible>0&&sleeping>=required(percent);}
        boolean deepQuorum(int percent){return quorum(percent)&&deep>=required(percent);}
        // Use no lower native percentage than necessary; the event still enforces the actual quorum.
        int nativePercentage(int percent,int worldPlayers){
            if(!deepQuorum(percent)||worldPlayers<eligible)throw new IllegalArgumentException("Cannot arm without deep quorum");
            return Math.min(percent,(int)(100L*required(percent)/Math.max(1,worldPlayers)));
        }
    }
    static final class Countdown {
        private long started=-1;
        void reset(){started=-1;}
        int remaining(Tally tally,int percent,int durationTicks,long tick){
            if(!tally.quorum(percent)){reset();return -1;}
            if(started<0||tick<started)started=tick;
            return (int)Math.max(0,durationTicks-(tick-started));
        }
        boolean ready(Tally tally,int percent,int durationTicks,long tick){
            return remaining(tally,percent,durationTicks,tick)==0&&tally.deepQuorum(percent);
        }
    }
}
