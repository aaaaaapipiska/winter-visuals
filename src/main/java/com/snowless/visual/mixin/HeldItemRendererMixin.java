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
import org.joml.Quaternionf;
import org.joml.Vector3f;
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

    /** true, пока рисуется кастомный 3D-меч (ванильный сдвиг руки при ударе тогда не применяется) */
    @Unique
    private boolean snowless$customPath = false;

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
            this.snowless$customPath = true;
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
                CosmeticsRenderer.renderCustomApple3D(matrices, false, item.isOf(Items.ENCHANTED_GOLDEN_APPLE));
            }

            matrices.pop();
            this.snowless$customPath = false;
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

    }

    @Inject(method = "applySwingOffset", at = @At("HEAD"), cancellable = true)
    private void snowless$customSwingAnimations(MatrixStack matrices, Arm arm, float swingProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSwing) return;
        if (!this.snowless$currentItem.isIn(ItemTags.SWORDS)) return;

        ci.cancel();
        int side = (arm == Arm.RIGHT) ? 1 : -1;
        int style = SnowlessClient.CONFIG.getSwingStyle();
        float sp = MathHelper.clamp(swingProgress, 0.0f, 1.0f);

        // Mode 2 / Mode 3 держат меч в собственной позе, поэтому позу надо применять и без удара
        if (style == 2) {
            snowless$undoVanillaBob(matrices, side, sp);
            snowless$swingMode2(matrices, side, sp);
            return;
        }
        if (style == 3) {
            snowless$undoVanillaBob(matrices, side, sp);
            snowless$swingMode3(matrices, side, sp);
            return;
        }

        if (sp <= 0.0f) return;
        float smooth = MathHelper.sin(MathHelper.sqrt(sp) * (float) Math.PI);

        if (style == 0) {
            // Default: широкий удар влево, клинок уходит в диагональ ~50°
            matrices.translate(side * (-0.24f * smooth), 0.05f * smooth, -0.12f * smooth);
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (50.0f * smooth)));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-8.0f * smooth));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (12.0f * smooth)));
        } else {
            // Mode 1: компактный вариант — рука почти на месте, клинок клюёт влево-вниз
            matrices.translate(side * (-0.03f * smooth), -0.04f * smooth, -0.06f * smooth);
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (36.0f * smooth)));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-6.0f * smooth));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (5.0f * smooth)));
        }
    }

    /**
     * Ванилла перед applyEquipOffset сдвигает всю руку при ударе (влево-вверх-вперёд) —
     * именно из-за этого меч «улетал» за экран. Для Mode 2/3 этот сдвиг компенсируется,
     * и всё движение задаёт только наша анимация.
     */
    @Unique
    private void snowless$undoVanillaBob(MatrixStack matrices, int side, float sp) {
        if (this.snowless$customPath || sp <= 0.0f) return;
        float sq = MathHelper.sqrt(sp);
        float bx = -0.4f * MathHelper.sin(sq * (float) Math.PI);
        float by = 0.2f * MathHelper.sin(sq * (float) (Math.PI * 2.0));
        float bz = -0.2f * MathHelper.sin(sp * (float) Math.PI);
        float sc = SnowlessClient.CONFIG.viewModel ? SnowlessClient.CONFIG.getHandScale() : 1.0f;
        if (sc < 1e-3f) sc = 1.0f;
        matrices.translate(-side * bx / sc, -by / sc, -bz / sc);
    }

    /**
     * Mode 2: меч лежит горизонтально (клинок влево). Удар — плавное покачивание клинка
     * вниз и обратно с лёгким перехлёстом вверх. Ось вращения проходит через рукоять,
     * поэтому рукоять почти не двигается, а лезвие ходит по дуге в градусах.
     */
    @Unique
    private void snowless$swingMode2(MatrixStack matrices, int side, float sp) {
        float poseX = side * -0.08f, poseY = -0.16f, poseZ = -0.06f;
        Quaternionf pose = new Quaternionf()
                .rotateY((float) Math.toRadians(side * 56.0f))
                .rotateX((float) Math.toRadians(-76.0f))
                .rotateZ((float) Math.toRadians(side * 22.0f));

        if (sp > 0.0f) {
            // Точка хвата: у ванильной модели она чуть смещена от начала координат
            Vector3f grip = this.snowless$customPath ? new Vector3f() : new Vector3f(side * 0.07f, -0.02f, -0.04f);
            pose.transform(grip);
            float pvX = poseX + grip.x, pvY = poseY + grip.y, pvZ = poseZ + grip.z;

            // Затухающее покачивание: вниз (пик ~24°) -> обратно -> небольшой перехлёст вверх -> 0
            float decay = (float) Math.pow(1.0f - sp, 1.2);
            float rock = 36.0f * MathHelper.sin(sp * (float) Math.PI * 1.6f) * decay;
            float bell = MathHelper.sin(sp * (float) Math.PI);

            matrices.translate(pvX, pvY, pvZ);
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * rock));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * 7.0f * bell));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-4.0f * bell));
            matrices.translate(-pvX, -pvY, -pvZ);
            matrices.translate(0.0f, 0.0f, -0.035f * bell);
        }

        matrices.translate(poseX, poseY, poseZ);
        matrices.multiply(pose);
    }

    /**
     * Mode 3: меч стоит ровно вертикально, плоскостью к камере. Удар — полный оборот
     * вокруг оси взгляда (вперёд) вокруг центра клинка, с плавным разгоном и торможением.
     * Во время оборота меч подаётся к центру экрана, чтобы его было хорошо видно.
     */
    @Unique
    private void snowless$swingMode3(MatrixStack matrices, int side, float sp) {
        float bell = sp > 0.0f ? MathHelper.sin(sp * (float) Math.PI) : 0.0f;
        // smootherstep: мягкий старт и мягкая остановка без рывка в конце
        float e = sp * sp * sp * (sp * (sp * 6.0f - 15.0f) + 10.0f);
        float spin = 360.0f * e;

        matrices.translate(side * (-0.06f - 0.10f * bell), 0.22f + 0.04f * bell, 0.02f - 0.06f * bell);
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * spin));

        if (this.snowless$customPath) {
            // 3D-меч: рукоять в начале координат, клинок вдоль +Y — вращаем вокруг середины клинка
            matrices.translate(0.0f, -0.30f, 0.0f);
            return;
        }
        // Ванильная модель: компенсируем поворот firstperson-трансформа так, чтобы клинок
        // встал строго вертикально плоскостью к камере, а центр модели — в точку вращения
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(45.0f - 25.0f * side));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(90.0f * side));
        matrices.translate(-side * 1.13f / 16.0f, -3.2f / 16.0f, -1.13f / 16.0f);
    }
}
