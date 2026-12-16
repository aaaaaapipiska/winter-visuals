package com.snowless.visual.mixin;

import com.snowless.visual.render.HandMaterialRenderer;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerEntityRenderer.class)
public class PlayerArmMixin {
    // Vanilla already reset the arm and applied roll. Keep the original draw as fallback.
    @Inject(method = "renderArm", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/RenderLayer;getEntityTranslucent(Lnet/minecraft/util/Identifier;)Lnet/minecraft/client/render/RenderLayer;"),
            cancellable = true, require = 0)
    private void snowless$arm(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                              Identifier skin, ModelPart arm, boolean sleeve, CallbackInfo ci) {
        if (HandMaterialRenderer.draw(matrices, arm)) ci.cancel();
    }
}
