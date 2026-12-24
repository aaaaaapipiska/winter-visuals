package com.snowless.visual.util;

import static com.snowless.visual.util.BrewControl.Switch.*;

public final class BrewControlTest {
    public static void main(String[] args) {
        assert BrewControl.columns(9,0,0,0,-2,-2)==10;
        assert BrewControl.columns(0,0,-9,2,-2,0)==10;
        assert BrewControl.columns(0,0,0,-2,-2,0)==1;
        assert BrewControl.columns(9,0,1,0,-2,2)==0;
        assert BrewControl.columns(9,0,0,2,-2,0)==0;
        assert BrewControl.columns(0,0,9,2,-1,0)==0;
        for (boolean pause:new boolean[]{true,false}) {
            var control=new BrewControl();
            assert control.lever(!pause,pause,true)==WAIT;
            assert control.lever(!pause,pause,false)==WAIT;
            assert control.lever(!pause,pause,true)==TOGGLE;
            assert control.lever(!pause,pause,true)==FAILED;
            assert control.lever(pause,pause,true)==DONE;
        }
        assert BrewControl.deficit(6,7,0)==0;
        assert BrewControl.deficit(6,0,4)==2;
        int delivered=0;
        for(int i=0;i<20;i++) {
            int sent=0;
            while (BrewControl.deficit(6,0,sent)>0 && sent<100) sent++;
            delivered+=sent;
        }
        assert delivered==120;
        System.out.println("Brewing geometry, lever and draining hoppers OK");
    }
}
