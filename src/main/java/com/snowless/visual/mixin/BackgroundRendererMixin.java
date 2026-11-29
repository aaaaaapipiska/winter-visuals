package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.FogShape;
import net.minecraft.client.world.ClientWorld;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BackgroundRenderer.class)
public class BackgroundRendererMixin {

    @Inject(method = "getFogColor", at = @At("HEAD"), cancellable = true)
    private static void snowless$customFogColor(
            Camera camera, float tickDelta, ClientWorld world, int clampedViewDistance, float skyDarkness,
            CallbackInfoReturnable<Vector4f> cir
    ) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customFog) return;
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) return;

        int rgb = SnowlessClient.CONFIG.getFogColor();
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        cir.setReturnValue(new Vector4f(r, g, b, 1.0f));
    }

    @Inject(method = "applyFog", at = @At("HEAD"), cancellable = true)
    private static void snowless$customApplyFog(
            Camera camera, BackgroundRenderer.FogType fogType, Vector4f color,
            float viewDistance, boolean thickFog, float tickDelta,
            CallbackInfoReturnable<Fog> cir
    ) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customFog) return;
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) return;

        int rgb = SnowlessClient.CONFIG.getFogColor();
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;

        if (fogType == BackgroundRenderer.FogType.FOG_SKY) {
            float skyEnd = Math.max(18.0f, viewDistance * 0.65f);
            cir.setReturnValue(new Fog(0.0f, skyEnd, FogShape.SPHERE, r, g, b, 0.96f));
        } else {
            // Плавный плотный туман: вблизи всё чисто, к границе прорисовки уходит в густую дымку
            float start = Math.max(6.0f, viewDistance * 0.16f);
            float end = Math.max(start + 14.0f, viewDistance * 0.82f);
            cir.setReturnValue(new Fog(start, end, FogShape.SPHERE, r, g, b, 0.98f));
        }
    }
}