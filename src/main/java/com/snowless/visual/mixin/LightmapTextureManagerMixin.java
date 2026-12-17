package com.snowless.visual.mixin;

import com.snowless.visual.util.XRayController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.client.render.LightmapTextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.snowless.visual.util.AutoWarden;

@Mixin(LightmapTextureManager.class)
public class LightmapTextureManagerMixin {

    @Inject(method = "getDarknessFactor", at = @At("HEAD"), cancellable = true)
    private void snowless$wardenLight(float delta, CallbackInfoReturnable<Float> cir) {
        if (AutoWarden.clearVision()) cir.setReturnValue(0f);
    }

    @Redirect(
            method = "update",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/option/SimpleOption;getValue()Ljava/lang/Object;")
    )
    private Object snowless$fullbrightGamma(SimpleOption<?> option) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.options != null && option == mc.options.getGamma() && XRayController.isFullbrightActive()) {
            return 16.0;
        }
        return option.getValue();
    }
}
