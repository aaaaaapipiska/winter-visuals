package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityMixin {

    @Shadow public abstract float getYaw();
    @Shadow public abstract void setYaw(float yaw);

    @Unique
    private boolean snowless$swappedVelYaw = false;
    @Unique
    private float snowless$savedVelYaw;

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

    @Inject(method = "updateVelocity", at = @At("HEAD"))
    private void snowless$syncVelocityYaw(float speed, Vec3d movementInput, CallbackInfo ci) {
        this.snowless$swappedVelYaw = false;
        boolean useFlex = FlexAuraController.isMotionSyncActive();
        boolean useCrush = !useFlex
                && SnowlessClient.CONFIG != null
                && SnowlessClient.CONFIG.crushAuraMoveFix
                && CrushAuraController.hasActiveSilentYaw();
        if (!useFlex && !useCrush) return;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || (Object) this != client.player) return;

        this.snowless$savedVelYaw = this.getYaw();
        this.setYaw(useFlex ? FlexAuraController.getFocusYaw() : CrushAuraController.getSilentYaw());
        this.snowless$swappedVelYaw = true;
    }

    @Inject(method = "updateVelocity", at = @At("TAIL"))
    private void snowless$restoreYawAfterVelocity(float speed, Vec3d movementInput, CallbackInfo ci) {
        if (this.snowless$swappedVelYaw) {
            this.setYaw(this.snowless$savedVelYaw);
            this.snowless$swappedVelYaw = false;
        }
    }
}