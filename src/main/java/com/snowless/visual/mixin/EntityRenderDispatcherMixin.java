package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.util.TargetTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import com.snowless.visual.util.CrowdCulling;
import com.snowless.visual.util.OcclusionCache;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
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
        // Скрываем только заменённую эффектом модель погибшего
        if (KillEffectRenderer.isHidden(entity)) {
            cir.setReturnValue(false);
            return;
        }
        // Толпа: лишние и «стопочные» игроки (решение принято в тике)
        if (CrowdCulling.isHidden(entity)) {
            cir.setReturnValue(false);
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || entity == mc.player) return;

        // Своё отсечение — только для мобов, игроков, дропа и снарядов. Декор сервера
        // (display-модели, стойки, рамки) не трогаем: у больших моделей центр далеко
        // от видимой части, и они пропадали (текстуры на данжах).
        boolean living = entity instanceof LivingEntity && !(entity instanceof ArmorStandEntity);
        if (!living && !(entity instanceof ItemEntity) && !(entity instanceof ExperienceOrbEntity)
                && !(entity instanceof ProjectileEntity)) return;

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

        // 3. За глухими стенами дальше 14 блоков (кэш раз в 3 тика, стекло и решётки не прячут)
        if (SnowlessClient.CONFIG.occlusionCulling
                && living
                && distSq > 196.0
                && mc.world != null
                && entity != TargetTracker.getTarget()
                && entity != TargetTracker.getEspTarget()
                && OcclusionCache.isOccluded(mc.world, entity, x, y, z)) {
            cir.setReturnValue(false);
        }
    }
}
