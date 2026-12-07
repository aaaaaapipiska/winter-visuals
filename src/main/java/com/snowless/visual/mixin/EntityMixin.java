package com.snowless.visual.mixin;

import com.snowless.visual.util.FlexAuraController;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Entity.class)
public abstract class EntityMixin {

    @Redirect(
            method = "updateVelocity",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getYaw()F")
    )
    private float snowless$redirectUpdateVelocityYaw(Entity instance) {
        if ((Object) this instanceof ClientPlayerEntity && FlexAuraController.isMoveFixActive()) {
            return FlexAuraController.getMoveFixYaw();
        }
        return instance.getYaw();
    }
}