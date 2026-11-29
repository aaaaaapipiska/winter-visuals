package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.gui.hud.InGameOverlayRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameOverlayRenderer.class)
public class InGameOverlayRendererMixin {

    @Inject(method = "renderFireOverlay", at = @At("HEAD"), cancellable = true)
    private static void snowless$hideFireOverlay(CallbackInfo ci) {
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.noFireOverlay) {
            ci.cancel();
        }
    }
}