package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;

public final class AutoCritHelper {
    private static long lastAttackMs = 0L;

    private AutoCritHelper() {}

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.autoCritHold) return;
        if (client == null || client.player == null || client.interactionManager == null) return;
        if (client.currentScreen != null) return;
        if (ImpactModeController.isManagingCrit()) return;

        ClientPlayerEntity player = client.player;
        if (!client.options.attackKey.isPressed() || player.isUsingItem() || player.isSpectator()) return;

        // Проверяем, что прицел наведён на живую цель в радиусе удара
        if (!(client.crosshairTarget instanceof EntityHitResult entityHit)) return;
        Entity rawTarget = entityHit.getEntity();
        if (!(rawTarget instanceof LivingEntity target)
                || target == player
                || !target.isAlive()
                || target instanceof ArmorStandEntity) {
            return;
        }

        // Ждём полного заполнения полоски отката удара (100%)
        if (player.getAttackCooldownProgress(0.5f) < 1.0f) return;

        // Умные криты: если игрок в прыжке ещё летит вверх — ждём начала падения для гарантированного крита
        if (SnowlessClient.CONFIG.smartCrits
                && !player.isOnGround()
                && !player.isTouchingWater()
                && !player.isInLava()
                && !player.isClimbing()
                && !player.hasVehicle()
                && !player.getAbilities().flying) {
            if (player.fallDistance <= 0.0f || player.getVelocity().y >= -0.02) {
                return;
            }
        }

        long now = System.currentTimeMillis();
        if (now - lastAttackMs < 85L) return;
        lastAttackMs = now;

        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
    }
}