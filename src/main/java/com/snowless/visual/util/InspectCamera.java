package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;

public final class InspectCamera {
    private static boolean active = false;
    private static float progress = 0.0f;
    private static float camYaw = 0.0f;
    private static float camPitch = 9.0f;
    private static boolean initialized = false;
    private static long lastNanos = System.nanoTime();

    private InspectCamera() {}

    public static void toggle(ClientPlayerEntity player) {
        if (player == null) return;
        if (!active) {
            if (!initialized && progress <= 0.01f) {
                camYaw = player.getYaw();
                camPitch = player.getPitch();
                initialized = true;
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
            initialized = false;
            progress = 0.0f;
            return;
        }
        if (SnowlessClient.CONFIG != null && !SnowlessClient.CONFIG.inspectCamera) {
            active = false;
        }
    }

    // Разворот камеры при открытии меню полностью отключён
    public static boolean isMenuPreviewActive(MinecraftClient client) {
        return false;
    }

    public static void addMenuDrag(float dx, float dy) {}

    public static void updateFrame(ClientPlayerEntity player) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;

        if (active && !initialized) {
            camYaw = player.getYaw();
            camPitch = player.getPitch();
            initialized = true;
        }

        if (active) {
            progress = Math.min(1.0f, progress + dt * 3.0f);
            if (progress < 0.98f) {
                float targetYaw = MathHelper.wrapDegrees(player.getYaw() + 180.0f);
                float r = 1.0f - (float) Math.exp(-6.5f * dt);
                camYaw += MathHelper.wrapDegrees(targetYaw - camYaw) * r;
                camPitch += (11.0f - camPitch) * r;
            }
        } else if (progress > 0.0f) {
            float yawDiff = MathHelper.wrapDegrees(player.getYaw() - camYaw);
            float pitchDiff = player.getPitch() - camPitch;
            float returnRate = 1.0f - (float) Math.exp(-9.5f * dt);
            camYaw += yawDiff * returnRate;
            camPitch += pitchDiff * returnRate;

            float align = 1.0f - Math.min(1.0f, Math.abs(yawDiff) / 110.0f);
            progress = Math.max(0.0f, progress - dt * (0.55f + 2.65f * align * align));
            if (progress <= 0.002f) {
                progress = 0.0f;
                initialized = false;
            }
        }
    }

    public static void addMouseDelta(float dx, float dy) {
        camYaw = MathHelper.wrapDegrees(camYaw + dx * 0.16f);
        camPitch = MathHelper.clamp(camPitch + dy * 0.16f, -85.0f, 85.0f);
    }

    public static boolean isActive() { return active; }
    public static boolean isRendering() { return active || progress > 0.002f; }
    public static float getProgress() { return progress; }
    public static float getEasedProgress() {
        float t = MathHelper.clamp(progress, 0.0f, 1.0f);
        return t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f);
    }
    public static float getSideOffset() { return 0.0f; }
    public static float getYaw() { return camYaw; }
    public static float getPitch() { return camPitch; }
}