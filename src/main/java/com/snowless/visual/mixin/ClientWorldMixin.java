package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientWorld.class)
public class ClientWorldMixin {

    @Inject(method = "getSkyBrightness", at = @At("RETURN"), cancellable = true)
    private void snowless$stormLighting(float tickDelta, CallbackInfoReturnable<Float> cir) {
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.stormMood) {
            float original = cir.getReturnValue();
            float moody = Math.max(0.22f, original * 0.56f);
            cir.setReturnValue(moody);
        }
    }
}