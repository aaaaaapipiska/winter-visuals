package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.render.WeatherRendering;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WeatherRendering.class)
public class WeatherRenderingMixin {
    // Во время локальных осадков не накладываем второй слой ванильного дождя.
    @Inject(method = {
            "renderPrecipitation(Lnet/minecraft/world/World;Lnet/minecraft/client/render/VertexConsumerProvider;IFLnet/minecraft/util/math/Vec3d;)V",
            "addParticlesAndSound"
    }, at = @At("HEAD"), cancellable = true)
    private void snowless$localPrecipitation(CallbackInfo ci) {
        var cfg = SnowlessClient.CONFIG;
        if (cfg != null && cfg.weatherEnabled && cfg.getWeatherMode() != 0) ci.cancel();
    }
}
