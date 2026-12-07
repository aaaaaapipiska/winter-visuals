package com.snowless.visual.mixin;

import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import com.snowless.visual.util.ImpactModeController;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
public class ClientPlayerEntityMixin {

    @Unique
    private boolean snowless$applied = false;
    @Unique
    private float snowless$savedYaw;
    @Unique
    private float snowless$savedPitch;
    @Unique
    private float snowless$sentYaw;
    @Unique
    private float snowless$sentPitch;

    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void snowless$applyFocusAngles(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        this.snowless$applied = false;

        boolean useFlex = FlexAuraController.hasActiveFocus();
        boolean useCrush = !useFlex && CrushAuraController.shouldApplySilentRotation();

        if (!useFlex && !useCrush) {
            FlexAuraController.alignCameraOnExitIfNeeded(self);
            CrushAuraController.alignCameraOnExitIfNeeded(self);
            this.snowless$sentYaw = self.getYaw();
            this.snowless$sentPitch = self.getPitch();
            return;
        }

        this.snowless$savedYaw = self.getYaw();
        this.snowless$savedPitch = self.getPitch();
        this.snowless$sentYaw = useFlex ? FlexAuraController.getFocusYaw() : CrushAuraController.getSilentYaw();
        this.snowless$sentPitch = useFlex ? FlexAuraController.getFocusPitch() : CrushAuraController.getSilentPitch();

        self.setYaw(this.snowless$sentYaw);
        self.setPitch(this.snowless$sentPitch);
        this.snowless$applied = true;
    }

    @Inject(method = "sendMovementPackets", at = @At("TAIL"))
    private void snowless$restoreCameraRotation(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        if (this.snowless$applied) {
            self.setYaw(this.snowless$savedYaw);
            self.setPitch(this.snowless$savedPitch);
            this.snowless$applied = false;
        }
        FlexAuraController.onMovementPacketSent(this.snowless$sentYaw, this.snowless$sentPitch, self.isSprinting());
        CrushAuraController.onMovementPacketSent(this.snowless$sentYaw, this.snowless$sentPitch);
        ImpactModeController.onMovementPacketSent(this.snowless$sentYaw, this.snowless$sentPitch, self.isSprinting());
    }
}