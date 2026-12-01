package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.util.OffhandSwapManager;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {

    @Shadow
    protected abstract void applyEquipOffset(MatrixStack matrices, Arm arm, float equipProgress);

    @Shadow
    protected abstract void applySwingOffset(MatrixStack matrices, Arm arm, float swingProgress);

    @Unique
    private ItemStack snowless$currentItem = ItemStack.EMPTY;

    @Unique
    private float snowless$lastSwing = 0.0f;

    @Unique
    private boolean snowless$hmiAlt = false;

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    private void snowless$customFirstPersonItems(
            AbstractClientPlayerEntity player, float tickDelta, float pitch, Hand hand,
            float swingProgress, ItemStack item, float equipProgress,
            MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light,
            CallbackInfo ci
    ) {
        if (SnowlessClient.CONFIG == null) return;

        if (item.isOf(Items.SHIELD) && !SnowlessClient.CONFIG.renderShield) {
            ci.cancel();
            return;
        }
        if (item.isOf(Items.TOTEM_OF_UNDYING) && !SnowlessClient.CONFIG.renderTotem) {
            ci.cancel();
            return;
        }

        this.snowless$currentItem = item;

        boolean customSword = item.isIn(ItemTags.SWORDS) && SnowlessClient.CONFIG.getSwordStyle() > 0;
        boolean customApple = (item.isOf(Items.GOLDEN_APPLE) || item.isOf(Items.ENCHANTED_GOLDEN_APPLE))
                && SnowlessClient.CONFIG.getAppleStyle() > 0;

        if (customSword || customApple) {
            Arm arm = (hand == Hand.MAIN_HAND) ? player.getMainArm() : player.getMainArm().getOpposite();
            int side = (arm == Arm.RIGHT) ? 1 : -1;

            matrices.push();
            if (customApple && player.isUsingItem() && player.getActiveHand() == hand) {
                float left = (float) player.getItemUseTimeLeft() - tickDelta + 1.0f;
                float prog = left / (float) Math.max(1, item.getMaxUseTime(player));
                if (prog < 0.8f) {
                    float bob = MathHelper.abs(MathHelper.cos(left / 4.0f * (float) Math.PI) * 0.09f);
                    matrices.translate(0.0f, bob, 0.0f);
                }
                float ease = 1.0f - (float) Math.pow(MathHelper.clamp(prog, 0.0f, 1.0f), 27.0);
                matrices.translate(side * (0.56f - ease * 0.34f), -0.52f + ease * 0.14f, -0.72f + ease * 0.14f);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * ease * 45.0f));
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(ease * 12.0f));
            } else {
                this.applyEquipOffset(matrices, arm, equipProgress);
                this.applySwingOffset(matrices, arm, swingProgress);
            }

            if (customSword) {
                CosmeticsRenderer.renderCustomSword3D(matrices, false, side);
            } else {
                CosmeticsRenderer.renderCustomApple3D(matrices, false);
            }

            matrices.pop();
            this.snowless$currentItem = ItemStack.EMPTY;
            ci.cancel();
        }
    }

    @Inject(method = "renderFirstPersonItem", at = @At("RETURN"))
    private void snowless$clearCurrentItem(CallbackInfo ci) {
        this.snowless$currentItem = ItemStack.EMPTY;
    }

    @Inject(method = "applyEquipOffset", at = @At("TAIL"))
    private void snowless$viewModelAndSmallItems(MatrixStack matrices, Arm arm, float equipProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null) return;
        int side = (arm == Arm.RIGHT) ? 1 : -1;

        if (arm == Arm.LEFT) {
            float swapAnim = OffhandSwapManager.consumeEquipAnimation();
            if (swapAnim > 0.001f) {
                matrices.translate(0.0f, -0.32f * swapAnim, -0.14f * swapAnim);
            }
        }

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

        if (SnowlessClient.CONFIG.customSwing
                && SnowlessClient.CONFIG.getSwingStyle() == 2
                && this.snowless$currentItem.isIn(ItemTags.SWORDS)) {
            matrices.translate(side * -0.08f, -0.16f, -0.06f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * 56.0f));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-76.0f));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 22.0f));
        }
    }

    @Inject(method = "applySwingOffset", at = @At("HEAD"), cancellable = true)
    private void snowless$customSwingAnimations(MatrixStack matrices, Arm arm, float swingProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSwing) return;

        ci.cancel();
        if (swingProgress <= 0.0f) {
            this.snowless$lastSwing = 0.0f;
            return;
        }

        if (this.snowless$lastSwing <= 0.0f || swingProgress < this.snowless$lastSwing - 0.18f) {
            this.snowless$hmiAlt = !this.snowless$hmiAlt;
        }
        this.snowless$lastSwing = swingProgress;

        int side = (arm == Arm.RIGHT) ? 1 : -1;
        int style = SnowlessClient.CONFIG.getSwingStyle();
        float smooth = MathHelper.sin(MathHelper.sqrt(swingProgress) * (float) Math.PI);
        float punch = MathHelper.sin(swingProgress * swingProgress * (float) Math.PI);
        float sweep = MathHelper.sin(swingProgress * (float) Math.PI);

        if (style == 0) {
            matrices.translate(side * (-0.22f * smooth), -0.02f * smooth, -0.20f * smooth);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (42.0f * smooth)));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-72.0f * smooth - 10.0f * punch));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (-32.0f * smooth)));
        } else if (style == 1) {
            matrices.translate(side * (-0.08f * smooth), 0.02f * punch, -0.10f * smooth);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (24.0f * smooth)));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (-20.0f * punch)));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-48.0f * smooth));
        } else if (style == 2) {
            matrices.translate(side * (-0.11f * smooth), -0.04f * smooth, -0.15f * smooth);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-24.0f * smooth));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (18.0f * smooth)));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (-14.0f * punch)));
        } else {
            if (!this.snowless$hmiAlt) {
                matrices.translate(side * (-0.36f * smooth), 0.06f * smooth - 0.08f * sweep, -0.24f * smooth);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (72.0f * smooth)));
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-80.0f * smooth));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (-44.0f * sweep)));
            } else {
                matrices.translate(side * (-0.26f * smooth), -0.14f * sweep, -0.20f * smooth);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (-52.0f * smooth)));
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-62.0f * smooth));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (66.0f * sweep)));
            }
        }
    }
}