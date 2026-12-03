package com.snowless.visual.mixin;

import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public class EntityMixin {

    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void snowless$handleLookDirection(double cursorDeltaX, double cursorDeltaY, CallbackInfo ci) {
        if (ImpactModeController.isApplyingRotation() || ZoomController.isApplyingLook()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || (Object) this != client.player) return;

        if (InspectCamera.isActive()) {
            InspectCamera.addMouseDelta((float) cursorDeltaX, (float) cursorDeltaY);
            ci.cancel();
            return;
        }

        if (ImpactModeController.isTracking()) {
            if (ImpactModeController.onUserMouseMove(client.player, cursorDeltaX, cursorDeltaY)) {
                ci.cancel();
                return;
            }
        }

        if (ZoomController.isZoomed()) {
            double mult = ZoomController.getSensitivityMultiplier();
            ZoomController.setApplyingLook(true);
            try {
                client.player.changeLookDirection(cursorDeltaX * mult, cursorDeltaY * mult);
            } finally {
                ZoomController.setApplyingLook(false);
            }
            ci.cancel();
        }
    }
}