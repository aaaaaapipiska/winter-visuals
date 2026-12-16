package com.snowless.visual.mixin;

import com.snowless.visual.render.CustomSkyRenderer;
import net.minecraft.client.render.WorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldRenderer.class)
public class WorldRendererMixin {
    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void snowless$skipClouds(CallbackInfo ci) {
        if (CustomSkyRenderer.replacesVanillaLayers()) ci.cancel();
    }
}
