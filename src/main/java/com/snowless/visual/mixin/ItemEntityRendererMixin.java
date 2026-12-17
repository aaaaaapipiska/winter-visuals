package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.render.entity.ItemEntityRenderer;
import net.minecraft.client.render.entity.state.ItemEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.ItemEntity;
import net.minecraft.util.math.MathHelper;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.WeakHashMap;

/** Replace only vanilla bob and spin, leaving stack copies, lighting and labels intact. */
@Mixin(ItemEntityRenderer.class)
public abstract class ItemEntityRendererMixin {
    @Unique private final WeakHashMap<ItemEntity, Integer> snowless$landings = new WeakHashMap<>();
    @Unique private boolean snowless$physics;
    @Unique private float snowless$height, snowless$yaw, snowless$pitch;
    @Unique private float snowless$dx, snowless$dy, snowless$dz;

    @Inject(method = "updateRenderState(Lnet/minecraft/entity/ItemEntity;Lnet/minecraft/client/render/entity/state/ItemEntityRenderState;F)V",
            at = @At("TAIL"))
    private void snowless$pose(ItemEntity item, ItemEntityRenderState state, float delta, CallbackInfo ci) {
        snowless$physics = SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.itemPhysics
                && !state.itemRenderState.isEmpty() && !item.isTouchingWater() && !item.isInLava();
        if (!snowless$physics) return;
        boolean ground = item.isOnGround();
        Integer landing = snowless$landings.get(item);
        if (!ground && landing != null) snowless$landings.remove(item);
        if (ground && landing == null) {
            landing = item.age;
            snowless$landings.put(item, landing);
        }

        // Freeze the air phase at contact. Settle toward the nearest flat face.
        float t = ground ? Math.max(0, item.age - landing + delta) : 0;
        float age = ground ? landing : item.age + delta;
        boolean block = state.itemRenderState.hasDepth();
        var model = state.itemRenderState.getTransformation();
        float speed = .29f + .06f * MathHelper.sin(item.uniqueOffset);
        float tilt = (age * speed + item.uniqueOffset) % MathHelper.TAU;
        float rest = block ? 0 : MathHelper.HALF_PI;
        float error = MathHelper.wrapDegrees((tilt - rest) * MathHelper.DEGREES_PER_RADIAN)
                * MathHelper.RADIANS_PER_DEGREE;
        float decay = ground && t < 10 ? (float)Math.exp(-.6f*t) : 0;
        snowless$pitch = ground ? rest + error * decay * MathHelper.cos(t*.68f) : tilt;
        snowless$yaw = item.uniqueOffset + age*.14f + (ground ? .24f*(1-decay) : 0);
        float thickness = block ? .5f * Math.abs(model.scale.y)
                : Math.abs(model.scale.z) * (.03125f + .046875f * (state.renderedAmount-1));
        float upright = Math.abs(MathHelper.cos(snowless$pitch));
        float edge = Math.abs(MathHelper.sin(snowless$pitch));
        snowless$height = .012f + (block ? thickness*(upright+edge)
                : .45f*Math.abs(model.scale.y)*upright + thickness*edge);
        snowless$height += .065f * decay * Math.abs(MathHelper.sin(t*1.1f));
        snowless$dx = model.translation.x;
        snowless$dy = model.translation.y;
        snowless$dz = model.translation.z;
    }

    @Redirect(method = "render(Lnet/minecraft/client/render/entity/state/ItemEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/math/MatrixStack;translate(FFF)V"))
    private void snowless$groundHeight(MatrixStack matrices, float x, float y, float z) {
        matrices.translate(x, snowless$physics ? snowless$height : y, z);
    }

    @Redirect(method = "render(Lnet/minecraft/client/render/entity/state/ItemEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/math/MatrixStack;multiply(Lorg/joml/Quaternionf;)V"))
    private void snowless$spin(MatrixStack matrices, Quaternionf rotation) {
        if (snowless$physics) rotation.rotationYXZ(snowless$yaw, snowless$pitch, 0);
        matrices.multiply(rotation);
        if (snowless$physics) matrices.translate(-snowless$dx,-snowless$dy,-snowless$dz);
    }
}
