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
        var cfg=SnowlessClient.CONFIG;
        var world=net.minecraft.client.MinecraftClient.getInstance().world;
        if (cfg.dayCycle && world!=null) {
            cir.setReturnValue((long)(world.getTime()*20.0/Math.max(1f,cfg.dayMinutes)));
            return;
        }
        switch (SnowlessClient.CONFIG.timeMode) {
            case 1 -> cir.setReturnValue(6000L);  // День
            case 2 -> cir.setReturnValue(18000L); // Ночь
            case 3 -> cir.setReturnValue(12550L); // Закат
            case 4 -> cir.setReturnValue(23050L); // Рассвет
            default -> {}
        }
    }
}