package com.snowless.visual.render;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.RotationAxis;

public final class FirstPersonMotion {
    private static final TurnResponse turn=new TurnResponse();
    private static float weight, roll, speed, sway, phase, previousYaw;
    private static long sampled;

    public static void keyframe(MatrixStack m,net.minecraft.util.Arm arm,float swing) {
        float t=Math.clamp(swing,0f,1f)*4;
        int i=Math.min(3,(int)t);
        t-=i;
        t=t*t*(3-2*t);
        var keys=SnowlessClient.CONFIG.swingKeys;
        float[] a=keys[i],b=keys[i+1];
        float sign=arm==net.minecraft.util.Arm.LEFT?-1:1;
        m.translate(sign*(a[3]+(b[3]-a[3])*t),a[4]+(b[4]-a[4])*t,a[5]+(b[5]-a[5])*t);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(a[0]+(b[0]-a[0])*t));
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(sign*(a[1]+(b[1]-a[1])*t)));
        m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(sign*(a[2]+(b[2]-a[2])*t)));
    }

    static float blurX, blurY;
    private static int playerId;
    private static long previous, elapsed, onTarget;
    private static int score=-1;

    private FirstPersonMotion() {}

    public static void sample(Camera camera,Entity subject,boolean thirdPerson) {
        var cfg=SnowlessClient.CONFIG;
        var mc=MinecraftClient.getInstance();
        weight=blurX=blurY=0;
        if (cfg==null || thirdPerson || mc.player==null || subject!=mc.player || !subject.isAlive()
                || mc.currentScreen!=null || mc.isPaused() || InspectCamera.isRendering()
                || ZoomController.isZoomed() || mc.player.isUsingSpyglass()) {
            sampled=0; roll=sway=speed=0;
            turn.reset();
            clearPractice();
            return;
        }
        if (playerId!=subject.getId()) {
            playerId=subject.getId();
            sampled=0; roll=sway=speed=0;
            turn.reset();
            clearPractice();
        }
        if (!cfg.practiceAim) clearPractice();
        long now=System.nanoTime();
        float dt=sampled==0?0:Math.clamp((now-sampled)*1e-9f,0f,.08f);
        sampled=now;
        float rate=dt==0?0:net.minecraft.util.math.MathHelper.wrapDegrees(camera.getYaw()-previousYaw)/dt;
        previousYaw=camera.getYaw();
        float v=(float)subject.getVelocity().horizontalLength();
        float blend=(float)-Math.expm1(-10*dt);
        speed+=((dt==0?0:v)-speed)*blend;
        roll+=(Math.clamp(-rate/320,-1f,1f)*cfg.cameraRoll-roll)*blend;
        float tilt=Math.clamp((speed-v)*cfg.cameraLag*6,-3f,3f);
        camera.getRotation().rotateZ((float)Math.toRadians(roll)).rotateX((float)Math.toRadians(tilt));
        phase=(phase+dt*cfg.swayRate*7f)%6.2831855f;
        sway+=(Math.min(1f,v*5)*cfg.swayAmplitude-sway)*(float)-Math.expm1(-dt/(.025+cfg.swaySmooth*.28));
        if (cfg.handInertia<=0 && cfg.turnBlur<=0) { turn.reset(); return; }
        var velocity=subject.getVelocity();
        double yaw=Math.toRadians(camera.getYaw());
        float lateral=(float)(velocity.x*Math.cos(yaw)+velocity.z*Math.sin(yaw));
        turn.update(System.nanoTime(),camera.getYaw(),camera.getPitch(),lateral,(float)velocity.y);
        weight=Math.clamp(cfg.handInertia,0,100)*.01f;
        if (cfg.turnBlur>0 && turn.blurX*turn.blurX+turn.blurY*turn.blurY>.004f) {
            float strength=Math.min(100,cfg.turnBlur)*.00008f*SnowlessClient.perfScale();
            blurX=turn.blurX*strength;
            blurY=turn.blurY*strength;
        }
    }

    public static void apply(MatrixStack matrices) {
        if (sway>.001f) matrices.translate(Math.sin(phase)*.034*sway,Math.sin(phase*2)*.018*sway,0);
        if (weight<=0) return;
        float x=turn.x*weight, y=turn.y*weight;
        matrices.translate(x*.045f,y*.034f,0);
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-x*3.5f));
    }

    private static void clearPractice() {
        previous=elapsed=onTarget=0;
        score=-1;
    }

    public static void practice(DrawContext ctx,MinecraftClient mc) {
        if (!mc.isInSingleplayer() || mc.currentScreen!=null || mc.isPaused()
                || !mc.options.getPerspective().isFirstPerson() || mc.getCameraEntity()!=mc.player
                || InspectCamera.isRendering() || ZoomController.isZoomed() || mc.player.isUsingSpyglass()
                || !mc.player.isAlive()) { clearPractice(); return; }
        long now=System.nanoTime();
        long dt=now-previous;
        if (dt>250_000_000L) clearPractice();
        if (previous!=0) {
            elapsed+=dt;
            if (mc.crosshairTarget instanceof EntityHitResult hit && hit.getEntity() instanceof LivingEntity e
                    && e.isAlive()) onTarget+=dt;
            if (elapsed>=1_000_000_000L) {
                score=Math.round(100f*onTarget/elapsed);
                elapsed=onTarget=0;
            }
        }
        previous=now;
        ctx.drawCenteredTextWithShadow(mc.textRenderer,"На цели за 1 с · "+(score<0?"…":score+"%"),
                ctx.getScaledWindowWidth()/2,ctx.getScaledWindowHeight()/2+24,0xffeeeeee);
    }
}
