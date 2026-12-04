package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {

    @Unique
    private boolean snowless$fixedJumpYaw = false;
    @Unique
    private float snowless$savedJumpYaw;

    @Inject(method = "jump", at = @At("HEAD"))
    private void snowless$syncJumpYawHead(CallbackInfo ci) {
        this.snowless$fixedJumpYaw = false;
        boolean useFlex = FlexAuraController.isMotionSyncActive();
        boolean useCrush = !useFlex
                && SnowlessClient.CONFIG != null
                && SnowlessClient.CONFIG.crushAuraMoveFix
                && CrushAuraController.hasActiveSilentYaw();
        if (!useFlex && !useCrush) return;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || (Object) this != client.player) return;

        LivingEntity self = (LivingEntity) (Object) this;
        this.snowless$savedJumpYaw = self.getYaw();
        self.setYaw(useFlex ? FlexAuraController.getFocusYaw() : CrushAuraController.getSilentYaw());
        this.snowless$fixedJumpYaw = true;
    }

    @Inject(method = "jump", at = @At("TAIL"))
    private void snowless$syncJumpYawTail(CallbackInfo ci) {
        if (this.snowless$fixedJumpYaw) {
            LivingEntity self = (LivingEntity) (Object) this;
            self.setYaw(this.snowless$savedJumpYaw);
            this.snowless$fixedJumpYaw = false;
        }
    }
}