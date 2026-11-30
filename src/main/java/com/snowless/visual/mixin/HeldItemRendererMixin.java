package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Arm;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HeldItemRenderer.class)
public class HeldItemRendererMixin {

    @Inject(method = "applyEquipOffset", at = @At("TAIL"))
    private void snowless$viewModel(MatrixStack matrices, Arm arm, float equipProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.viewModel) return;

        int side = (arm == Arm.RIGHT) ? 1 : -1;
        float dist = SnowlessClient.CONFIG.getHandDistance();
        float scale = SnowlessClient.CONFIG.getHandScale();

        // Отдаляем руки и чуть опускаем, чтобы не загораживали экран
        matrices.translate(side * (dist * 0.24f), -dist * 0.14f, -dist * 0.72f);
        matrices.scale(scale, scale, scale);
    }

    @Inject(method = "applySwingOffset", at = @At("HEAD"), cancellable = true)
    private void snowless$smoothPvpSwing(MatrixStack matrices, Arm arm, float swingProgress, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSwing) return;

        ci.cancel();
        if (swingProgress <= 0.0f) return;

        int side = (arm == Arm.RIGHT) ? 1 : -1;
        float smooth = MathHelper.sin(MathHelper.sqrt(swingProgress) * (float) Math.PI);
        float punch = MathHelper.sin(swingProgress * swingProgress * (float) Math.PI);

        // Плавный рубяще-диагональный взмах меча как на 2-м видео
        matrices.translate(side * (-0.16f * smooth), 0.03f * smooth, -0.18f * smooth);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (36.0f * smooth)));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-68.0f * smooth - 12.0f * punch));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (-28.0f * smooth)));
    }
}