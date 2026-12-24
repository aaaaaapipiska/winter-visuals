package com.snowless.visual.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.Optional;

public final class TargetTracker {
    private static final long HUD_KEEP_MS = 3200L;
    private static final long ESP_GRACE_MS = 380L;

    private static LivingEntity hudTarget = null;
    private static long hudLastSeenMs = 0L;

    private static LivingEntity espTarget = null;
    private static long espLastSeenMs = 0L;

    private TargetTracker() {}

    public static void setTarget(LivingEntity target) {
        if (target == null || target instanceof ArmorStandEntity) return;
        long now = System.currentTimeMillis();
        hudTarget = target;
        hudLastSeenMs = now;
        espTarget = target;
        espLastSeenMs = now;
    }

    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null) {
            hudTarget = null;
            espTarget = null;
            return;
        }

        long now = System.currentTimeMillis();
        double reach = Math.max(3.1, client.player.getEntityInteractionRange() + 0.25);

        // 1. Проверяем цель строго под прицелом в пределе дистанции удара
        LivingEntity aimed = null;
        if (client.targetedEntity instanceof LivingEntity direct
                && direct.isAlive()
                && direct != client.player
                && !(direct instanceof ArmorStandEntity)
                && client.player.distanceTo(direct) <= reach + 0.7) {
            aimed = direct;
        } else {
            aimed = findAimedInReach(client, reach);
        }

        if (aimed != null) {
            espTarget = aimed;
            espLastSeenMs = now;
            hudTarget = aimed;
            hudLastSeenMs = now;
        } else if (espTarget != null) {
            boolean expired = (now - espLastSeenMs > ESP_GRACE_MS)
                    || !espTarget.isAlive()
                    || espTarget.isRemoved()
                    || client.player.distanceTo(espTarget) > reach + 1.4;
            if (expired) {
                espTarget = null;
            }
        }

        if (hudTarget != null) {
            boolean expired = (now - hudLastSeenMs > HUD_KEEP_MS)
                    || !hudTarget.isAlive()
                    || hudTarget.isRemoved()
                    || client.player.distanceTo(hudTarget) > 16.0;
            if (expired) {
                hudTarget = null;
            }
        }
    }

    private static LivingEntity findAimedInReach(MinecraftClient client, double reach) {
        Vec3d eye = client.player.getCameraPosVec(1.0f);
        Vec3d look = client.player.getRotationVec(1.0f);
        Vec3d end = eye.add(look.multiply(reach));

        LivingEntity closest = null;
        double closestDistSq = reach * reach;

        Box corridor = new Box(eye, end).expand(0.19);
        for (LivingEntity living : client.world.getEntitiesByClass(LivingEntity.class, corridor, e -> true)) {
            if (living == client.player || !living.isAlive() || living instanceof ArmorStandEntity) continue;
            if (living.squaredDistanceTo(client.player) > (reach + 1.5) * (reach + 1.5)) continue;

            Box box = living.getBoundingBox().expand(0.18);
            Optional<Vec3d> hit = box.raycast(eye, end);
            if (hit.isPresent()) {
                double dSq = eye.squaredDistanceTo(hit.get());
                if (dSq < closestDistSq) {
                    closestDistSq = dSq;
                    closest = living;
                }
            }
        }
        return closest;
    }

    public static LivingEntity getTarget() {
        return hudTarget;
    }

    public static LivingEntity getEspTarget() {
        return espTarget;
    }
}