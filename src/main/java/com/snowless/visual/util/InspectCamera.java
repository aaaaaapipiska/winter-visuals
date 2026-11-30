package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;

public final class InspectCamera {
    private static boolean active = false;
    private static float progress = 0.0f; // 0 = 1-е лицо, 1 = полностью выдвинута
    private static float camYaw = 0.0f;
    private static float camPitch = 12.0f;
    private static long lastNanos = System.nanoTime();

    private InspectCamera() {}

    public static void toggle(ClientPlayerEntity player) {
        if (player == null) return;
        if (!active) {
            if (progress <= 0.02f) {
                camYaw = MathHelper.wrapDegrees(player.getYaw() + 180.0f);
                camPitch = 12.0f;
            }
            active = true;
        } else {
            active = false;
        }
        lastNanos = System.nanoTime();
    }

    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null) {
            active = false;
            progress = 0.0f;
            return;
        }
        if (SnowlessClient.CONFIG != null && !SnowlessClient.CONFIG.inspectCamera) {
            active = false;
        }
    }

    public static void updateFrame(ClientPlayerEntity player) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        if (active) {
            progress = Math.min(1.0f, progress + dt * 3.6f);
        } else if (progress > 0.0f) {
            float yawDiff = MathHelper.wrapDegrees(player.getYaw() - camYaw);
            float pitchDiff = player.getPitch() - camPitch;

            // Плавно облетаем за спину игрока и выравниваем взгляд
            camYaw += yawDiff * Math.min(1.0f, dt * 8.5f);
            camPitch += pitchDiff * Math.min(1.0f, dt * 8.5f);

            // Пока камера заходит за спину — держим дистанцию, затем плавно заезжаем в 1-е лицо
            float align = 1.0f - Math.min(1.0f, Math.abs(yawDiff) / 95.0f);
            float closeSpeed = 0.45f + 3.1f * align * align;
            progress = Math.max(0.0f, progress - dt * closeSpeed);
            if (progress <= 0.002f) {
                progress = 0.0f;
            }
        }
    }

    public static void addMouseDelta(float dx, float dy) {
        camYaw = MathHelper.wrapDegrees(camYaw + dx * 0.15f);
        camPitch = MathHelper.clamp(camPitch + dy * 0.15f, -89.0f, 89.0f);
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isRendering() {
        return active || progress > 0.002f;
    }

    public static float getProgress() {
        return progress;
    }

    public static float getEasedProgress() {
        float t = MathHelper.clamp(progress, 0.0f, 1.0f);
        return 1.0f - (float) Math.pow(1.0f - t, 3);
    }

    public static float getYaw() {
        return camYaw;
    }

    public static float getPitch() {
        return camPitch;
    }
}