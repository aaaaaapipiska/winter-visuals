package com.snowless.visual.mixin;

import com.snowless.visual.util.BestAura;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
public class ClientPlayerEntityMixin {

    @Unique
    private float snowless$savedYaw;

    @Unique
    private float snowless$savedPitch;

    @Unique
    private boolean snowless$rotatedPacket = false;

    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void snowless$applySilentRotation(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        BestAura.preparePacketRotation(self);

        if (BestAura.isSilentRotating()) {
            this.snowless$savedYaw = self.getYaw();
            this.snowless$savedPitch = self.getPitch();
            self.setYaw(BestAura.getServerYaw());
            self.setPitch(BestAura.getServerPitch());
            this.snowless$rotatedPacket = true;
        } else {
            this.snowless$rotatedPacket = false;
        }
    }

    @Inject(method = "sendMovementPackets", at = @At("RETURN"))
    private void snowless$restoreCameraRotation(CallbackInfo ci) {
        if (this.snowless$rotatedPacket) {
            ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
            self.setYaw(this.snowless$savedYaw);
            self.setPitch(this.snowless$savedPitch);
            this.snowless$rotatedPacket = false;
        }
    }
}