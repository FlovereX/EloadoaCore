package dev.eloadoa.core.api;

/** Network progression is cosmetic only and independent of guild XP. */
public final class Progression {
    public static final int MAX_LEVEL=50;
    public static final long MAX_XP=100L*(MAX_LEVEL-1)*(MAX_LEVEL-1);
    private Progression(){}
    public static long threshold(int level){
        if(level<1||level>MAX_LEVEL)throw new IllegalArgumentException("Level outside 1-50");
        return 100L*(level-1)*(level-1);
    }
    public static int level(long xp){
        if(xp<0||xp>MAX_XP)throw new IllegalArgumentException("Invalid XP");
        int level=1;while(level<MAX_LEVEL&&xp>=threshold(level+1))level++;return level;
    }
    public static int percent(long xp){
        int level=level(xp);if(level==MAX_LEVEL)return 100;
        return (int)((xp-threshold(level))*100/(threshold(level+1)-threshold(level)));
    }
}
