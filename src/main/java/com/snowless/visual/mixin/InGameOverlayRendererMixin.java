package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.gui.hud.InGameOverlayRenderer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameOverlayRenderer.class)
public class InGameOverlayRendererMixin {

    @Unique
    private static boolean snowless$pushedFire = false;

    @Inject(method = "renderFireOverlay", at = @At("HEAD"), cancellable = true)
    private static void snowless$fireOverlayHead(MatrixStack matrices, VertexConsumerProvider vertexConsumers, CallbackInfo ci) {
        snowless$pushedFire = false;
        if (SnowlessClient.CONFIG == null) return;
        if (SnowlessClient.CONFIG.noFireOverlay) {
            ci.cancel();
            return;
        }
        if (SnowlessClient.CONFIG.smallFire) {
            matrices.push();
            matrices.translate(0.0f, -0.26f, 0.0f);
            matrices.scale(1.0f, 0.62f, 1.0f);
            snowless$pushedFire = true;
        }
    }

    @Inject(method = "renderFireOverlay", at = @At("RETURN"))
    private static void snowless$fireOverlayReturn(MatrixStack matrices, VertexConsumerProvider vertexConsumers, CallbackInfo ci) {
        if (snowless$pushedFire) {
            matrices.pop();
            snowless$pushedFire = false;
        }
    }
}