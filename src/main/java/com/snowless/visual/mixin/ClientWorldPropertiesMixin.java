package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientWorld.Properties.class)
public class ClientWorldPropertiesMixin {

    @Inject(method = "getTimeOfDay", at = @At("HEAD"), cancellable = true)
    private void snowless$overrideClientTime(CallbackInfoReturnable<Long> cir) {
        if (SnowlessClient.CONFIG == null) return;
        int mode = SnowlessClient.CONFIG.timeMode;
        if (mode == 1) {
            cir.setReturnValue(6000L);
        } else if (mode == 2) {
            cir.setReturnValue(18000L);
        }
    }
}