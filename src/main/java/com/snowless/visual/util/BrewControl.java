package com.snowless.visual.util;

/** Pure decisions shared by the client tick and the farm simulation. */
final class BrewControl {
    private boolean previous = true;
    private boolean sent;

    enum Switch { WAIT, TOGGLE, DONE, FAILED }

    Switch lever(boolean powered, boolean pause, boolean lamp) {
        if (powered==pause) return Switch.DONE;
        if (sent) return Switch.FAILED;
        boolean edge=lamp && !previous;
        previous=lamp;
        if (!edge) return Switch.WAIT;
        sent=true;
        return Switch.TOGGLE;
    }

    static int columns(int x,int y,int z,int dx,int dy,int dz) {
        int length=Math.abs(x)+Math.abs(z);
        if (length>31 || y!=0 || x*z!=0 || dy!=-2 || Math.abs(dx)+Math.abs(dz)!=2
                || dx*dz!=0 || dx*x+dz*z!=0) return 0;
        return length+1;
    }

    static int deficit(int target,int present,int delivered) {
        // Hoppers may remove a bottle between two clicks. Never chase a draining slot.
        return Math.max(0,target-Math.max(present,delivered));
    }
}
