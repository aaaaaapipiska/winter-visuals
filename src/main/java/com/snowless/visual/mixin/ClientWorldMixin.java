package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.CustomSkyRenderer;
import com.snowless.visual.util.HitSounds;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.client.render.DimensionEffects;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientWorld.class)
public class ClientWorldMixin {

    @Inject(method = "playSound(DDDLnet/minecraft/sound/SoundEvent;Lnet/minecraft/sound/SoundCategory;FFZJ)V",
            at = @At("HEAD"), cancellable = true)
    private void snowless$hitSound(double x, double y, double z, SoundEvent sound, SoundCategory category,
                                   float volume, float pitch, boolean delayed, long seed, CallbackInfo ci) {
        SoundEvent replacement = HitSounds.replace(sound, x, y, z);
        if (replacement == null) return;
        ci.cancel();
        ((ClientWorld) (Object) this).playSound(x, y, z, replacement, category,
                volume * SnowlessClient.CONFIG.getHitSoundVolume(), 1.0f, delayed);
    }

    @Inject(method = "getSkyBrightness", at = @At("RETURN"), cancellable = true)
    private void snowless$stormLighting(float tickDelta, CallbackInfoReturnable<Float> cir) {
        var cfg = SnowlessClient.CONFIG;
        if (cfg == null) return;
        float light = cir.getReturnValue();
        int weather = CustomSkyRenderer.weatherSky();
        if (weather == 3) light *= 0.42f + 0.38f * com.snowless.visual.render.WeatherRenderer.getLightningFlash();
        else if (weather != 0) light *= weather == 1 ? 0.78f : 0.86f;
        if (cfg.stormMood) light = Math.max(0.22f, light * 0.56f);
        if (cfg.canEditSky() && cfg.getSkyLightScale() != 1f
                && ((ClientWorld) (Object) this).getDimensionEffects().getSkyType() == DimensionEffects.SkyType.NORMAL) {
            light = Math.min(1f, light * cfg.getSkyLightScale());
        }
        if (light != cir.getReturnValue()) cir.setReturnValue(light);
    }

    // Ванильное небо (и всё, что берёт от него цвет) получает ту же палитру, что и купол
    @Inject(method = "getSkyColor", at = @At("RETURN"), cancellable = true, require = 0)
    private void snowless$customSkyColor(Vec3d cameraPos, float tickDelta, CallbackInfoReturnable<Integer> cir) {
        if (CustomSkyRenderer.hasPanorama()) return;
        CustomSkyRenderer.Palette sky = CustomSkyRenderer.palette(tickDelta);
        if (sky != null) cir.setReturnValue(sky.mid());
    }
}
