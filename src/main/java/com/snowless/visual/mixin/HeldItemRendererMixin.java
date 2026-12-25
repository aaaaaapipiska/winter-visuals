package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.ui.HandLayoutScreen;
import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.snowless.visual.util.OffhandSwapManager;
import com.snowless.visual.util.ItemSwingAnimator;
import com.snowless.visual.util.ItemSwingPoses;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {

    @Shadow
    protected abstract void applyEquipOffset(MatrixStack matrices, Arm arm, float equipProgress);

    @Shadow
    protected abstract void applySwingOffset(MatrixStack matrices, Arm arm, float swingProgress);

    @Shadow
    protected abstract void renderArmHoldingItem(MatrixStack matrices, VertexConsumerProvider consumers,
                                                  int light, float equip, float swing, Arm arm);

    // Move the projected image, leaving model axes, normals and animation pivots untouched.
    @WrapMethod(method = "renderFirstPersonItem")
    private void snowless$screenPosition(AbstractClientPlayerEntity player, float delta, float pitch, Hand hand,
            float swing, ItemStack stack, float equip, MatrixStack matrices,
            VertexConsumerProvider consumers, int light, Operation<Void> original) {
        var cfg = SnowlessClient.CONFIG;
        Arm arm = hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        boolean preview = MinecraftClient.getInstance().currentScreen instanceof HandLayoutScreen editor
                && editor.previewArms();
        var pos = cfg == null || !cfg.viewModel ? null : cfg.itemSlot(arm==Arm.LEFT,preview?ItemStack.EMPTY:stack,false);
        if (pos == null || (pos.x == 0 && pos.y == 0 && pos.depth == 0)
                || !(consumers instanceof VertexConsumerProvider.Immediate batch)) {
            original.call(player,delta,pitch,hand,swing,stack,equip,matrices,consumers,light);
            return;
        }

        batch.draw();
        Matrix4f previous = new Matrix4f(RenderSystem.getProjectionMatrix());
        var type = RenderSystem.getProjectionType();
        Matrix4f shifted = new Matrix4f().translation(2f*pos.x,-2f*pos.y,0).mul(previous);
        if (pos.depth != 0) shifted.translate(0,0,pos.depth);
        try {
            RenderSystem.setProjectionMatrix(shifted,type);
            original.call(player,delta,pitch,hand,swing,stack,equip,matrices,consumers,light);
            batch.draw();
        } finally {
            RenderSystem.setProjectionMatrix(previous,type);
        }
    }

    @Inject(method = "renderFirstPersonItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/util/math/MatrixStack;push()V", ordinal = 0, shift = At.Shift.AFTER))
    private void snowless$placeViewModel(AbstractClientPlayerEntity player, float tickDelta, float pitch, Hand hand,
            float swingProgress, ItemStack item, float equipProgress, MatrixStack matrices,
            VertexConsumerProvider consumers, int light, CallbackInfo ci) {
        if (!(MinecraftClient.getInstance().currentScreen instanceof HandLayoutScreen))
            com.snowless.visual.render.FirstPersonMotion.apply(matrices);
    }

    @Unique
    private ItemStack snowless$currentItem = ItemStack.EMPTY;

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    private void snowless$customFirstPersonItems(
            AbstractClientPlayerEntity player, float tickDelta, float pitch, Hand hand,
            float swingProgress, ItemStack item, float equipProgress,
            MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light,
            CallbackInfo ci
    ) {
        if (SnowlessClient.CONFIG == null) return;

        Arm arm = hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        if (MinecraftClient.getInstance().currentScreen instanceof HandLayoutScreen editor
                && (editor.previewArms() || item.isEmpty())) {
            matrices.push();
            try {
                this.renderArmHoldingItem(matrices, vertexConsumers, light, 0f, 0f, arm);
            } finally {
                matrices.pop();
            }
            ci.cancel();
            return;
        }
        if (item.isOf(Items.SHIELD) && !SnowlessClient.CONFIG.renderShield) {
            ci.cancel();
            return;
        }
        if (item.isOf(Items.TOTEM_OF_UNDYING) && !SnowlessClient.CONFIG.renderTotem) {
            ci.cancel();
            return;
        }

        this.snowless$currentItem = item;
        // Фаза анимации идёт всегда, даже с пустой рукой, — так при смене предмета нет рывков
        ItemSwingAnimator.update(player, hand, arm, SnowlessClient.CONFIG.getSwingStyle());

        // Место под будущие 3D-модели предметов в руке (мечи, яблоки): пока моделей нет — рисует ванилла
        if (CosmeticsRenderer.hasHeldModel(item)) {
            matrices.push();
            this.applyEquipOffset(matrices, arm, equipProgress);
            if (SnowlessClient.CONFIG.customSwing && SnowlessClient.CONFIG.swingStyle==4)
                com.snowless.visual.render.FirstPersonMotion.keyframe(matrices,arm,swingProgress);
            else this.applySwingOffset(matrices, arm, swingProgress);
            CosmeticsRenderer.renderHeldModel(matrices, item, (arm == Arm.RIGHT) ? 1 : -1);
            matrices.pop();
            this.snowless$currentItem = ItemStack.EMPTY;
            ci.cancel();
        }
    }

    @Inject(method = "renderFirstPersonItem", at = @At("RETURN"))
    private void snowless$clearCurrentItem(CallbackInfo ci) {
        this.snowless$currentItem = ItemStack.EMPTY;
    }

    /**
     * После удара ванилла опускает предмет вниз, пока перезаряжается атака (equipProgress следует за
     * кулдауном). С нашими анимациями это выглядело как «меч улетает вниз за экран». Смена предмета
     * в руке по-прежнему анимируется — она идёт другой веткой.
     */
    @Redirect(method = "updateHeldItems", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;getAttackCooldownProgress(F)F"))
    private float snowless$noCooldownDip(ClientPlayerEntity player, float baseTime) {
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.customSwing) return 1.0f;
        return player.getAttackCooldownProgress(baseTime);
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
    }

    /**
     * Замена ванильного swingArm для любого предмета в руке (пустая рука сюда не попадает —
     * её удар остаётся ванильным). Ванилла здесь двигает всю руку рывком и рубит предмет вниз
     * на 80°, из-за чего он уходил за край экрана. Вместо этого: та же позиция руки и наша поза
     * выбранного стиля, которая всегда остаётся в кадре.
     */
    @Inject(method = "swingArm", at = @At("HEAD"), cancellable = true)
    private void snowless$customSwing(float swingProgress, float equipProgress, MatrixStack matrices, int armX, Arm arm, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSwing) return;
        ItemStack stack = this.snowless$currentItem;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (stack.isEmpty() || mc.player == null) return;

        ci.cancel();
        this.applyEquipOffset(matrices, arm, equipProgress);
        if (SnowlessClient.CONFIG.swingStyle==4) {
            com.snowless.visual.render.FirstPersonMotion.keyframe(matrices,arm,swingProgress);
            return;
        }
        ItemSwingPoses.apply(matrices, stack, arm, SnowlessClient.CONFIG.getSwingStyle(), mc.player);
    }
}
