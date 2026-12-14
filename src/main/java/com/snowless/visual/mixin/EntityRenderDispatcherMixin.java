package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.ShatterEffect;
import com.snowless.visual.util.TargetTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
public class EntityRenderDispatcherMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void snowless$cullInvisibleAndFogged(
            E entity, Frustum frustum, double x, double y, double z, CallbackInfoReturnable<Boolean> cir
    ) {
        if (SnowlessClient.CONFIG == null) return;
        // Тело, разлетевшееся эффектом «Распад», не рисуется
        if (ShatterEffect.isHidden(entity)) {
            cir.setReturnValue(false);
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || entity == mc.player) return;

        double dx = entity.getX() - x;
        double dy = (entity.getY() + entity.getHeight() * 0.5) - y;
        double dz = entity.getZ() - z;
        double distSq = dx * dx + dy * dy + dz * dz;

        // 1. Всё, что находится за туманом — не отрисовывается вовсе
        if (SnowlessClient.CONFIG.fogCulling && SnowlessClient.CONFIG.customFog) {
            float fogCutoff = SnowlessClient.CONFIG.getFogCutoffDistance();
            if (distSq > (double) fogCutoff * fogCutoff) {
                cir.setReturnValue(false);
                return;
            }
        }

        // 2. Ограничение дальности рендера сущностей из меню оптимизации
        float viewDist = mc.options.getClampedViewDistance() * 16.0f;
        float maxEntDist = Math.max(12.0f, viewDist * SnowlessClient.CONFIG.entityDistancePct);
        if (distSq > (double) maxEntDist * maxEntDist) {
            cir.setReturnValue(false);
            return;
        }

        // 3. Отсечение невидимых целей за глухими стенами на расстоянии > 14 блоков
        if (SnowlessClient.CONFIG.occlusionCulling
                && distSq > 196.0
                && mc.world != null
                && entity instanceof LivingEntity living
                && living != TargetTracker.getTarget()
                && living != TargetTracker.getEspTarget()) {
            Vec3d camPos = new Vec3d(x, y, z);
            Vec3d targetMid = new Vec3d(entity.getX(), entity.getY() + entity.getHeight() * 0.55, entity.getZ());
            BlockHitResult hit = mc.world.raycast(new RaycastContext(
                    camPos, targetMid,
                    RaycastContext.ShapeType.VISUAL,
                    RaycastContext.FluidHandling.NONE,
                    mc.player
            ));
            if (hit.getType() == HitResult.Type.BLOCK) {
                cir.setReturnValue(false);
            }
        }
    }
}