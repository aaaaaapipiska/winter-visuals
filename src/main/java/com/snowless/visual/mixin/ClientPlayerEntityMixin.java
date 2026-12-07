package com.snowless.visual.mixin;

import com.snowless.visual.util.FlexAuraController;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
public abstract class ClientPlayerEntityMixin {

    @Unique
    private boolean snowless$swapped = false;
    @Unique
    private float snowless$realYaw = 0.0F;
    @Unique
    private float snowless$realPitch = 0.0F;
    @Unique
    private float snowless$sentYaw = 0.0F;
    @Unique
    private float snowless$sentPitch = 0.0F;

    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void snowless$onSendMovementPacketsHead(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        snowless$swapped = false;

        if (FlexAuraController.isSilentRotating()) {
            snowless$realYaw = self.getYaw();
            snowless$realPitch = self.getPitch();

            snowless$sentYaw = FlexAuraController.getServerYaw();
            snowless$sentPitch = FlexAuraController.getServerPitch();

            self.setYaw(snowless$sentYaw);
            self.setPitch(snowless$sentPitch);
            snowless$swapped = true;
        } else {
            snowless$sentYaw = self.getYaw();
            snowless$sentPitch = self.getPitch();
        }
    }

    @Inject(method = "sendMovementPackets", at = @At("TAIL"))
    private void snowless$onSendMovementPacketsTail(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;

        if (snowless$swapped) {
            self.setYaw(snowless$realYaw);
            self.setPitch(snowless$realPitch);
            snowless$swapped = false;
        }

        FlexAuraController.onServerRotationSent(snowless$sentYaw, snowless$sentPitch, self.isSprinting());
    }
}