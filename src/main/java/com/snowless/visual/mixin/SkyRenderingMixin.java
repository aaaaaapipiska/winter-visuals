package com.snowless.visual.mixin;

import com.snowless.visual.render.CustomSkyRenderer;
import net.minecraft.client.render.SkyRendering;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRendering.class)
public class SkyRenderingMixin {
    @Inject(method = "renderSky", at = @At("HEAD"), cancellable = true)
    private void snowless$drawSky(CallbackInfo ci) {
        if (CustomSkyRenderer.renderBase()) ci.cancel();
    }

    @Inject(method = {"renderGlowingSky", "renderCelestialBodies", "renderSkyDark"},
            at = @At("HEAD"), cancellable = true)
    private void snowless$skipLayers(CallbackInfo ci) {
        if (CustomSkyRenderer.replacesVanillaLayers()) ci.cancel();
    }
}
