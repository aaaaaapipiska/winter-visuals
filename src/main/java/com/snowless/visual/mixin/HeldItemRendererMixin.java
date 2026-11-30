package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HeldItemRenderer.class)
public class HeldItemRendererMixin {

    @Unique
    private ItemStack snowless$currentItem = ItemStack.EMPTY;

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    private void snowless$filterShieldAndTotem(
            AbstractClientPlayerEntity player, float tickDelta, float pitch, Hand hand,
            float swingProgress, ItemStack item, float equipProgress,
            MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light,
            CallbackInfo ci
    ) {
        if (SnowlessClient.CONFIG != null) {
            if (item.isOf(Items.SHIELD) && !SnowlessClient.CONFIG.renderShield) {
                ci.cancel();
                return;
            }
            if (item.isOf(Items.TOTEM_OF_UNDYING) && !SnowlessClient.CONFIG.renderTotem) {
                ci.cancel();
                return;
            }
        }
        this.snowless$currentItem = item;
    }

    @Inject(method = "renderFirstPersonItem", at = @At("RETURN"))
    private void snowless$clearCurrentItem(CallbackInfo ci) {
        this.snowless$currentItem = ItemStack.EMPTY;
    }

    @Inject(method = "applyEquipOffset", at = @At("TAIL"))
    private void snowless$viewModelAndSmallItems(MatrixStack matrices, Arm arm, float equipProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null) return;
        int side = (arm == Arm.RIGHT) ? 1 : -1;

        if (SnowlessClient.CONFIG.viewModel) {
            float dist = SnowlessClient.CONFIG.getHandDistance();
            float scale = SnowlessClient.CONFIG.getHandScale();
            matrices.translate(side * (dist * 0.24f), -dist * 0.14f, -dist * 0.72f);
            matrices.scale(scale, scale, scale);
        }

        if (this.snowless$currentItem.isOf(Items.SHIELD) && SnowlessClient.CONFIG.smallShield) {
            matrices.translate(side * 0.04f, -0.18f, -0.12f);
            matrices.scale(0.62f, 0.62f, 0.62f);
        } else if (this.snowless$currentItem.isOf(Items.TOTEM_OF_UNDYING) && SnowlessClient.CONFIG.smallTotem) {
            matrices.translate(side * 0.05f, -0.15f, -0.08f);
            matrices.scale(0.62f, 0.62f, 0.62f);
        }
    }

    @Inject(method = "applySwingOffset", at = @At("HEAD"), cancellable = true)
    private void snowless$smoothPvpSwing(MatrixStack matrices, Arm arm, float swingProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSwing) return;

        ci.cancel();
        if (swingProgress <= 0.0f) return;

        int side = (arm == Arm.RIGHT) ? 1 : -1;
        float smooth = MathHelper.sin(MathHelper.sqrt(swingProgress) * (float) Math.PI);
        float punch = MathHelper.sin(swingProgress * swingProgress * (float) Math.PI);

        matrices.translate(side * (-0.16f * smooth), 0.03f * smooth, -0.18f * smooth);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (36.0f * smooth)));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-68.0f * smooth - 12.0f * punch));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (-28.0f * smooth)));
    }
}