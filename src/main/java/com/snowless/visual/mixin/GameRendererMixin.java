package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public class GameRendererMixin {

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
}