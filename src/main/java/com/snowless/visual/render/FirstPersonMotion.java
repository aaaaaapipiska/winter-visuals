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
    private static float weight;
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
            turn.reset();
            clearPractice();
            return;
        }
        if (playerId!=subject.getId()) {
            playerId=subject.getId();
            turn.reset();
            clearPractice();
        }
        if (!cfg.practiceAim) clearPractice();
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
