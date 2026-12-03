package com.snowless.visual.mixin;

import com.snowless.visual.util.CrushAuraController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftClient.class)
public class MinecraftClientMixin {

    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void snowless$crushAuraIntercept(CallbackInfoReturnable<Boolean> cir) {
        MinecraftClient self = (MinecraftClient) (Object) this;
        if (self.player == null || self.world == null) return;

        // Если прицел уже попал в сущность — работает обычный ванильный удар
        if (self.crosshairTarget != null && self.crosshairTarget.getType() == HitResult.Type.ENTITY) {
            return;
        }

        if (CrushAuraController.tryInterceptMiss(self)) {
            cir.setReturnValue(false);
        }
    }
}