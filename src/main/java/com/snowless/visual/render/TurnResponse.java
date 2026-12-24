package com.snowless.visual.render;

// Purely visual response in seconds, independent of render frequency.
final class TurnResponse {
    private long last;
    private float yaw, pitch;
    float x, y, blurX, blurY;

    void reset() {
        last=0;
        x=y=blurX=blurY=0;
    }

    void update(long now,float heading,float elevation,float strafe,float vertical) {
        float dt=(now-last)*1e-9f;
        float dx=(heading-yaw)%360f, dy=elevation-pitch;
        if (dx>180) dx-=360;
        if (dx< -180) dx+=360;
        boolean cut=last==0 || dt<=0 || dt>.15f || Math.abs(dx)>85 || Math.abs(dy)>65;
        last=now;
        yaw=heading;
        pitch=elevation;
        if (cut) { x=y=blurX=blurY=0; return; }
        float vx=dx/dt, vy=dy/dt;
        float follow=(float)-Math.expm1(-17*dt);
        x+=(Math.clamp(-vx/420f-strafe*2,-1f,1f)-x)*follow;
        y+=(Math.clamp(vy/400f-vertical,-1f,1f)-y)*follow;
        float speed=(float)Math.sqrt(vx*vx+vy*vy);
        float gain=Math.clamp((speed-75)/440f,0f,1f)/Math.max(1f,speed);
        float shutter=(float)-Math.expm1(-36*dt);
        blurX+=(vx*gain-blurX)*shutter;
        blurY+=(vy*gain-blurY)*shutter;
    }
}
