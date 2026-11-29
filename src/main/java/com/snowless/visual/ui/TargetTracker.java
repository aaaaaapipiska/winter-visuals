package com.snowless.visual.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;

public class TargetTracker {
    private static LivingEntity currentTarget;
    private static long lastHitTimeMs;
    private static final long TIMEOUT_MS = 4500L;

    public static void setTarget(LivingEntity entity) {
        currentTarget = entity;
        lastHitTimeMs = System.currentTimeMillis();
    }

    public static void tick(MinecraftClient client) {
        if (currentTarget == null) return;
        if (client.world == null || !currentTarget.isAlive() || currentTarget.isRemoved()) {
            currentTarget = null;
            return;
        }
        if (System.currentTimeMillis() - lastHitTimeMs > TIMEOUT_MS) {
            currentTarget = null;
        }
    }

    public static LivingEntity getTarget() {
        return currentTarget;
    }

    public static float getFadeAlpha() {
        if (currentTarget == null) return 0f;
        long elapsed = System.currentTimeMillis() - lastHitTimeMs;
        if (elapsed > TIMEOUT_MS - 600L) {
            return Math.max(0f, (TIMEOUT_MS - elapsed) / 600f);
        }
        return 1f;
    }
}