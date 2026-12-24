package com.snowless.visual.render;

public final class TurnResponseTest {
    public static void main(String[] args) {
        for (int fps : new int[]{30,60,144}) {
            TurnResponse response=new TurnResponse();
            long start=1_000_000_000L;
            for (int i=0;i<=fps;i++) {
                float yaw=160+210f*i/fps;
                if (yaw>180) yaw-=360;
                response.update(start+i*start/fps,yaw,0,0,0);
                assert response.x<=0 && response.x>=-.501f;
            }
            System.out.printf("%d fps  hand %.6f  blur %.6f%n",fps,response.x,response.blurX);
            assert Math.abs(response.x+.5f)<.0001f;
            assert Math.abs(response.blurX-135f/440)<.0001f;
            for (int i=1;i<=fps;i++) response.update(2*start+i*start/fps,10,0,0,0);
            assert Math.abs(response.x)<.0001f && Math.abs(response.blurX)<.0001f;
            response.update(3*start+20_000_000L,15,4,0,0);
            assert response.x<0 && response.y>0;
            response.update(4*start,18,3,0,0);
            assert response.x==0 && response.y==0 && response.blurX==0 && response.blurY==0;
            response.update(4*start+20_000_000L,158,0,0,0);
            assert response.blurX==0 && response.x==0;
        }
    }
}
