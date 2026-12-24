package com.snowless.visual.mixin;

import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
public abstract class InspectMouseMixin {
    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void snowless$orbitScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (!InspectCamera.isActive()) return;
        var mc = MinecraftClient.getInstance();
        if (window != mc.getWindow().getHandle() || mc.currentScreen != null || mc.getOverlay() != null
                || mc.player == null || mc.world == null) return;
        InspectCamera.scroll(vertical);
        ci.cancel();
    }
}
