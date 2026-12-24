package com.snowless.visual.util;

import java.util.Arrays;
import java.util.Locale;

/** One sample per world frame. Hysteresis prevents rapid preset changes. */
public final class FrameBudget {
    private static final long[] samples=new long[512], sorted=new long[512];
    private static long previous, window, candidateSince;
    private static int count, index, level=2, candidate=2;
    private static String label="";

    private FrameBudget() {}

    public static void reset() {
        previous=window=candidateSince=0;
        count=index=0;
        level=candidate=2;
        label="";
    }

    public static float scale() { return level==2 ? 1f : level==1 ? .55f : .30f; }
    public static int reflectionSteps(int quality,float scale) {
        if (scale<.5f) return 6;
        if (scale<1f) return quality==0 ? 6 : 8;
        return quality==0 ? 8 : quality==1 ? 12 : 18;
    }
    public static String label() { return label; }

    public static void frame(long now,int fps,boolean monitor,boolean adaptive) {
        long dt=now-previous;
        if (previous==0 || dt<=0 || dt>2_000_000_000L) {
            reset();
            previous=window=now;
            return;
        }
        previous=now;
        if (!adaptive) level=candidate=2;
        else if (fps>0) {
            int next=switch (level) {
                case 0 -> fps>=53 ? 2 : fps>=38 ? 1 : 0;
                case 1 -> fps<33 ? 0 : fps>=53 ? 2 : 1;
                default -> fps<33 ? 0 : fps<48 ? 1 : 2;
            };
            if (next!=candidate) { candidate=next; candidateSince=now; }
            if (next!=level && now-candidateSince >= (next<level ? 550_000_000L : 1_500_000_000L))
                level=next;
        }
        if (!monitor) { count=index=0; label=""; window=now; return; }
        samples[index++]=dt;
        index%=samples.length;
        count=Math.min(count+1,samples.length);
        if (now-window<1_000_000_000L) return;
        System.arraycopy(samples,0,sorted,0,count);
        Arrays.sort(sorted,0,count);
        label=String.format(Locale.ROOT,"%d FPS   p50 %.1f ms   p95 %.1f ms   FX %d%%",
                fps,sorted[(count-1)/2]*1e-6,sorted[(count*95-1)/100]*1e-6,Math.round(scale()*100));
        count=index=0;
        window=now;
    }
}
