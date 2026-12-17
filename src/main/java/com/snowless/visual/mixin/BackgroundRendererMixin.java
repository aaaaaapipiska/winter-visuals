package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.CustomSkyRenderer;
import com.snowless.visual.util.XRayController;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.FogShape;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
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
        if (XRayController.isEnabled() || SnowlessClient.CONFIG == null) return;
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) return;

        if (CustomSkyRenderer.hasPanorama() || snowless$impairedVision(camera)) return;
        int rgb;
        if (!SnowlessClient.CONFIG.localMist && CustomSkyRenderer.weatherSky() != 0 && SnowlessClient.CONFIG.getWeatherHaze() > 0) {
            rgb = CustomSkyRenderer.palette(tickDelta).bot();
        } else if (SnowlessClient.CONFIG.customFog) {
            rgb = SnowlessClient.CONFIG.getFogColor();
        } else {
            // Свой цвет неба: туман и цвет очистки кадра совпадают с горизонтом купола, шва у края прорисовки нет
            CustomSkyRenderer.Palette sky = CustomSkyRenderer.palette(tickDelta);
            if (sky == null) return;
            rgb = sky.bot();
        }

        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        cir.setReturnValue(new Vector4f(r, g, b, 1.0f));
    }

    @Inject(method = "getFogModifier", at = @At("HEAD"), cancellable = true)
    private static void snowless$wardenVision(net.minecraft.entity.Entity entity, float delta,
                                               CallbackInfoReturnable<Object> cir) {
        if (com.snowless.visual.util.AutoWarden.clearVision() && entity instanceof LivingEntity living
                && (living.hasStatusEffect(StatusEffects.DARKNESS) || living.hasStatusEffect(StatusEffects.BLINDNESS)))
            cir.setReturnValue(null);
    }

    @Unique
    private static boolean snowless$impairedVision(Camera camera) {
        return camera.getFocusedEntity() instanceof LivingEntity living
                && (living.hasStatusEffect(StatusEffects.BLINDNESS) || living.hasStatusEffect(StatusEffects.DARKNESS));
    }

    @Inject(method = "applyFog", at = @At("HEAD"), cancellable = true)
    private static void snowless$customApplyFog(
            Camera camera, BackgroundRenderer.FogType fogType, Vector4f color,
            float viewDistance, boolean thickFog, float tickDelta,
            CallbackInfoReturnable<Fog> cir
    ) {
        CameraSubmersionType submersion = camera.getSubmersionType();

        // Убираем туман при включённом X-Ray
        if (XRayController.isEnabled()) {
            cir.setReturnValue(new Fog(viewDistance * 4.0f, viewDistance * 8.0f, FogShape.SPHERE, color.x, color.y, color.z, 0.0f));
            return;
        }

        // Убираем туман в воде и в лаве
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.clearLiquidFog
                && (submersion == CameraSubmersionType.WATER || submersion == CameraSubmersionType.LAVA)) {
            cir.setReturnValue(new Fog(viewDistance * 4.0f, viewDistance * 8.0f, FogShape.SPHERE, color.x, color.y, color.z, 0.0f));
            return;
        }

        if (SnowlessClient.CONFIG == null || submersion != CameraSubmersionType.NONE) return;
        if (snowless$impairedVision(camera)) return;
        if (SnowlessClient.CONFIG.localMist) return;
        float haze = SnowlessClient.CONFIG.getWeatherHaze();
        if (haze > 0 && CustomSkyRenderer.weatherSky() != 0) {
            if (fogType == BackgroundRenderer.FogType.FOG_TERRAIN && !thickFog) {
                float end = Math.max(12f, viewDistance * (1f - 0.24f * haze));
                float start = end * (0.85f - 0.57f * haze);
                cir.setReturnValue(new Fog(start, end, FogShape.CYLINDER, color.x, color.y, color.z, 1f));
            }
            return;
        }
        if (CustomSkyRenderer.hasPanorama() || !SnowlessClient.CONFIG.customFog) return;
        int rgb = SnowlessClient.CONFIG.getFogColor();
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;

        float startPct = Math.max(0.05f, Math.min(0.85f, SnowlessClient.CONFIG.fogStartPct));
        float endPct = Math.max(startPct + 0.12f, Math.min(1.0f, SnowlessClient.CONFIG.fogEndPct));

        if (fogType == BackgroundRenderer.FogType.FOG_SKY) {
            float skyEnd = Math.max(18.0f, viewDistance * (endPct * 0.78f));
            cir.setReturnValue(new Fog(0.0f, skyEnd, FogShape.SPHERE, r, g, b, 0.98f));
        } else {
            float start = Math.max(4.0f, viewDistance * startPct);
            float end = Math.max(start + 10.0f, viewDistance * endPct);
            cir.setReturnValue(new Fog(start, end, FogShape.SPHERE, r, g, b, 1.0f));
        }
    }
}
