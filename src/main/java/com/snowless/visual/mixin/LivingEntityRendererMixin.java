package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.HitColorTracker;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.model.EntityModel;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {

    @Shadow
    protected EntityModel<?> model;

    @Unique
    private int snowless$entityId = -1;

    @Unique
    private boolean snowless$invisible = false;

    @Inject(
            method = "updateRenderState(Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;F)V",
            at = @At("HEAD")
    )
    private void snowless$captureEntity(LivingEntity entity, LivingEntityRenderState state, float tickDelta, CallbackInfo ci) {
        this.snowless$entityId = entity.getId();
        this.snowless$invisible = entity.isInvisible();
    }

    /** В меню модель своего игрока можно крутить мышью: меняем только снимок для отрисовки, не сущность. */
    @Inject(
            method = "updateRenderState(Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;F)V",
            at = @At("TAIL")
    )
    private void snowless$menuSpin(LivingEntity entity, LivingEntityRenderState state, float tickDelta, CallbackInfo ci) {
        // Толпа: у дальних игроков не рисуем ник (текст с тенью — заметная доля кадра при 50+ игроках)
        if (entity instanceof net.minecraft.entity.player.PlayerEntity
                && com.snowless.visual.util.CrowdCulling.isLiteFar(entity.getId(), state.squaredDistanceToCamera)) {
            state.displayName = null;
        }
        float spin = com.snowless.visual.util.InspectCamera.getModelSpin();
        if (spin == 0.0f) return;
        if (entity != net.minecraft.client.MinecraftClient.getInstance().player) return;
        state.bodyYaw += spin;
    }

    @Inject(
            method = "render(Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/math/MatrixStack;pop()V")
    )
    private void snowless$renderHitColor(LivingEntityRenderState state, MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.hitColor) return;
        if (this.snowless$invisible || this.model == null) return;

        float intensity = HitColorTracker.getIntensity(this.snowless$entityId);
        if (intensity <= 0.01f) return;

        int rgb = SnowlessClient.CONFIG.getHitColor() & 0x00FFFFFF;
        int alpha = Math.max(0, Math.min(255, Math.round(intensity * 205f)));
        int argb = (alpha << 24) | rgb;

        matrices.push();
        matrices.translate(0.0f, 0.75f, 0.0f);
        matrices.scale(1.012f, 1.008f, 1.012f);
        matrices.translate(0.0f, -0.75f, 0.0f);

        VertexConsumer vc = vertexConsumers.getBuffer(RenderLayer.getEntityTranslucent(HitColorTracker.getWhiteTexture()));
        this.model.render(matrices, vc, LightmapTextureManager.MAX_LIGHT_COORDINATE, OverlayTexture.DEFAULT_UV, argb);

        matrices.pop();
    }
}