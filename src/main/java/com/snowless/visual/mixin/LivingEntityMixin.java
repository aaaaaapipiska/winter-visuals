package com.snowless.visual.mixin;

import com.snowless.visual.util.FlexAuraController;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {

    @Redirect(
            method = "jump",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/LivingEntity;getYaw()F")
    )
    private float snowless$redirectJumpYaw(LivingEntity instance) {
        if ((Object) this instanceof ClientPlayerEntity && FlexAuraController.isMoveFixActive()) {
            return FlexAuraController.getMoveFixYaw();
        }
        return instance.getYaw();
    }
}