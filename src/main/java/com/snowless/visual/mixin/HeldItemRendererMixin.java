package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.util.OffhandSwapManager;
import com.snowless.visual.util.SwordSwingAnimator;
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
        Arm arm = (hand == Hand.MAIN_HAND) ? player.getMainArm() : player.getMainArm().getOpposite();
        // Пружины анимации идут всегда, даже без меча в руке, — так при смене предмета нет рывков
        SwordSwingAnimator.update(player, hand, arm);

        // Место под будущие 3D-модели предметов в руке (мечи, яблоки): пока моделей нет — рисует ванилла
        if (CosmeticsRenderer.hasHeldModel(item)) {
            matrices.push();
            this.applyEquipOffset(matrices, arm, equipProgress);
            this.applySwingOffset(matrices, arm, swingProgress);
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
        // Ванильный рывок всей руки при ударе убираем всегда: именно он уносил меч за край экрана.
        // Дальше всё движение задаёт только наша анимация, и она не выходит за пределы кадра.
        snowless$undoVanillaBob(matrices, side, MathHelper.clamp(swingProgress, 0.0f, 1.0f));

        switch (SnowlessClient.CONFIG.getSwingStyle()) {
            case 1 -> snowless$swingMode1(matrices, side, SwordSwingAnimator.pulse(arm));
            case 2 -> snowless$swingMode2(matrices, arm, side);
            case 3 -> snowless$swingMode3(matrices, arm, side);
            default -> snowless$swingDefault(matrices, side, SwordSwingAnimator.pulse(arm));
        }
    }

    /**
     * Ванилла перед applyEquipOffset сдвигает руку при ударе влево-вверх-вперёд (до 0.4 блока).
     * Компенсируем ровно этот сдвиг; делим на масштаб ViewModel, который применён после него.
     */
    @Unique
    private void snowless$undoVanillaBob(MatrixStack matrices, int side, float sp) {
        if (sp <= 0.0f) return;
        float sq = MathHelper.sqrt(sp);
        float bx = -0.4f * MathHelper.sin(sq * (float) Math.PI);
        float by = 0.2f * MathHelper.sin(sq * (float) (Math.PI * 2.0));
        float bz = -0.2f * MathHelper.sin(sp * (float) Math.PI);
        float sc = SnowlessClient.CONFIG.viewModel ? SnowlessClient.CONFIG.getHandScale() : 1.0f;
        if (sc < 1e-3f) sc = 1.0f;
        matrices.translate(-side * bx / sc, -by / sc, -bz / sc);
    }

    /** Default: широкий рубящий взмах — клинок уходит влево-вперёд по диагонали и мягко возвращается. */
    @Unique
    private void snowless$swingDefault(MatrixStack matrices, int side, float p) {
        if (p <= 0.0005f) return;
        matrices.translate(side * -0.07f * p, 0.03f * p, -0.05f * p);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * -10.0f * p));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 48.0f * p));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-18.0f * p));
    }

    /** Mode 1: компактный клевок — рука почти на месте, клинок коротко бьёт влево-вниз. */
    @Unique
    private void snowless$swingMode1(MatrixStack matrices, int side, float p) {
        if (p <= 0.0005f) return;
        matrices.translate(side * -0.025f * p, -0.03f * p, -0.04f * p);
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 30.0f * p));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-9.0f * p));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * 4.0f * p));
    }

    /**
     * Mode 2: меч лежит горизонтально (клинок к центру экрана). Удар толкает маятник:
     * клинок качается вниз, возвращается с перехлёстом вверх и затухает. Ось — через рукоять,
     * поэтому рукоять почти не двигается, а лезвие ходит по дуге. В покое — едва заметное «дыхание».
     */
    @Unique
    private void snowless$swingMode2(MatrixStack matrices, Arm arm, int side) {
        float poseX = side * -0.08f, poseY = -0.16f, poseZ = -0.06f;
        Quaternionf pose = new Quaternionf()
                .rotateY((float) Math.toRadians(side * 56.0f))
                .rotateX((float) Math.toRadians(-76.0f))
                .rotateZ((float) Math.toRadians(side * 22.0f));

        float t = SwordSwingAnimator.idleTime(arm);
        float rock = SwordSwingAnimator.rock(arm) + 1.1f * MathHelper.sin(t * 1.7f);
        float p = SwordSwingAnimator.pulse(arm);

        // Точка хвата ванильной модели после позы — вокруг неё и качается клинок
        Vector3f grip = new Vector3f(side * 0.07f, -0.02f, -0.04f);
        pose.transform(grip);
        float pvX = poseX + grip.x, pvY = poseY + grip.y, pvZ = poseZ + grip.z;

        matrices.translate(0.0f, 0.004f * MathHelper.sin(t * 1.7f + 0.9f), -0.03f * p);
        matrices.translate(pvX, pvY, pvZ);
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * rock));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * 6.0f * p));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-4.0f * p));
        matrices.translate(-pvX, -pvY, -pvZ);

        matrices.translate(poseX, poseY, poseZ);
        matrices.multiply(pose);
    }

    /**
     * Mode 3: меч стоит вертикально плоскостью к камере. Каждый удар добавляет полный оборот
     * вокруг центра клинка; угол догоняет цель пружиной — разгон и торможение плавные, а частые
     * клики просто продолжают вращение. Пока меч крутится, он чуть подаётся к центру экрана.
     */
    @Unique
    private void snowless$swingMode3(MatrixStack matrices, Arm arm, int side) {
        float speed = SwordSwingAnimator.spinSpeed(arm);
        float present = speed * speed * (3.0f - 2.0f * speed);
        float t = SwordSwingAnimator.idleTime(arm);
        float sway = 1.2f * MathHelper.sin(t * 1.5f) * (1.0f - present);

        matrices.translate(side * (-0.06f - 0.08f * present), 0.22f + 0.03f * present + 0.004f * MathHelper.sin(t * 1.5f + 1.1f),
                0.02f - 0.05f * present);
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (SwordSwingAnimator.spin(arm) + sway)));

        // Компенсируем поворот firstperson-трансформа ванильной модели: клинок строго вертикально,
        // плоскостью к камере, а его центр — в точке вращения
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(45.0f - 25.0f * side));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(90.0f * side));
        matrices.translate(-side * 1.13f / 16.0f, -3.2f / 16.0f, -1.13f / 16.0f);
    }
}
