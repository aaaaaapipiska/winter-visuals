package com.snowless.visual.util;

public final class FrameBudgetTest {
    private static long now=1_000_000_000L;

    private static void frames(int n,int fps) {
        while (n-->0) FrameBudget.frame(now+=20_000_000L,fps,true,true);
    }

    public static void main(String[] args) {
        FrameBudget.reset();
        frames(51,50);
        assert FrameBudget.label().contains("p50 20.0 ms");
        assert FrameBudget.label().contains("p95 20.0 ms");
        frames(12,21);
        frames(15,55);
        assert FrameBudget.scale()==1f;
        frames(35,25);
        assert FrameBudget.scale()==.30f;
        frames(90,36);
        assert FrameBudget.scale()==.30f;
        frames(90,45);
        assert FrameBudget.scale()==.55f;
        frames(90,51);
        assert FrameBudget.scale()==.55f;
        frames(90,60);
        assert FrameBudget.scale()==1f;
        frames(40,25);
        FrameBudget.frame(now+=20_000_000L,25,false,false);
        assert FrameBudget.scale()==1f && FrameBudget.label().isEmpty();
        for (int q=0;q<3;q++) {
            int min=FrameBudget.reflectionSteps(q,.3f);
            int mid=FrameBudget.reflectionSteps(q,.55f);
            int max=FrameBudget.reflectionSteps(q,1f);
            assert min>=6 && min<=mid && mid<=max && max<=18;
        }
        FrameBudget.reset();
        assert FrameBudget.label().isEmpty() && FrameBudget.scale()==1f;
        System.out.println("Frame budget checks passed");
    }
}
