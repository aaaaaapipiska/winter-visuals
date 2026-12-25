package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.HandOutlineRenderer;
import com.snowless.visual.render.VideoPostProcessor;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Unique
    private boolean snowless$pushedTotem = false;

    @Inject(method = "renderWorld", at = @At("TAIL"))
    private void snowless$applyVideoPostFx(RenderTickCounter tickCounter, CallbackInfo ci) {
        VideoPostProcessor.applyWorldColorGrade();
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void snowless$applyZoomFov(Camera camera, float tickDelta, boolean changingFov, CallbackInfoReturnable<Float> cir) {
        var cfg=SnowlessClient.CONFIG;
        var mc=MinecraftClient.getInstance();
        if (cfg!=null && cfg.separateFov && mc.player!=null && !mc.player.isUsingSpyglass()) {
            float base=changingFov ? mc.options.getFov().getValue() : 70f;
            cir.setReturnValue(Math.clamp(cir.getReturnValue()*(changingFov?cfg.worldFov:cfg.handFov)/base,1f,165f));
        }
        if (!changingFov) return;
        ZoomController.updateFrame();
        double mult = ZoomController.getFovMultiplier();
        if (mult < 0.999) {
            // Magnification scales the projected image, not the angle in degrees.
            double half = Math.toRadians(cir.getReturnValue()) * .5;
            if (half > 0 && half < Math.PI * .5)
                cir.setReturnValue((float)Math.toDegrees(2 * Math.atan(Math.tan(half) * mult)));
        }
    }

    @Inject(method = "getBasicProjectionMatrix", at = @At("RETURN"))
    private void snowless$aspect43(float fovDegrees, CallbackInfoReturnable<Matrix4f> cir) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.aspect43) return;
        Matrix4f m = cir.getReturnValue();
        if (m == null) return;

        MinecraftClient client = MinecraftClient.getInstance();
        float w = Math.max(1f, client.getWindow().getFramebufferWidth());
        float h = Math.max(1f, client.getWindow().getFramebufferHeight());
        float currentAspect = w / h;
        float targetAspect = 4.0f / 3.0f;
        if (currentAspect > targetAspect) {
            m.m00(m.m00() * (currentAspect / targetAspect));
        }
    }

    @Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
    private void snowless$hideHandDuringInspect(CallbackInfo ci) {
        if (InspectCamera.isRendering()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderHand", at = @At("TAIL"))
    private void snowless$drawHandOutline(CallbackInfo ci) {
        HandOutlineRenderer.renderOutline();
    }

    @Inject(method = "renderFloatingItem", at = @At("HEAD"), cancellable = true)
    private void snowless$totemOverlayHead(DrawContext context, float tickDelta, CallbackInfo ci) {
        this.snowless$pushedTotem = false;
        if (SnowlessClient.CONFIG == null) return;
        if (!SnowlessClient.CONFIG.renderTotem) {
            ci.cancel();
            return;
        }
        if (SnowlessClient.CONFIG.smallTotem) {
            MatrixStack matrices = context.getMatrices();
            matrices.push();
            float cx = context.getScaledWindowWidth() * 0.5f;
            float cy = context.getScaledWindowHeight() * 0.5f;
            matrices.translate(cx, cy + 28.0f, 0.0f);
            matrices.scale(0.45f, 0.45f, 1.0f);
            matrices.translate(-cx, -cy, 0.0f);
            this.snowless$pushedTotem = true;
        }
    }

    @Inject(method = "renderFloatingItem", at = @At("RETURN"))
    private void snowless$totemOverlayReturn(DrawContext context, float tickDelta, CallbackInfo ci) {
        if (this.snowless$pushedTotem) {
            context.getMatrices().pop();
            this.snowless$pushedTotem = false;
        }
    }
}