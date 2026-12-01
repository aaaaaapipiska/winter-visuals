package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.ClickGuiScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;

public final class InspectCamera {
    private static boolean active = false;
    private static float progress = 0.0f;
    private static float camYaw = 0.0f;
    private static float camPitch = 10.0f;
    private static float sideOffset = 0.0f;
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
            sideOffset = 0.0f;
            return;
        }
        if (SnowlessClient.CONFIG != null && !SnowlessClient.CONFIG.inspectCamera) {
            active = false;
        }

        boolean menuOpen = isMenuPreviewActive(client);
        if (menuOpen && !initialized && progress <= 0.01f) {
            camYaw = client.player.getYaw();
            camPitch = client.player.getPitch();
            initialized = true;
        }
    }

    public static boolean isMenuPreviewActive(MinecraftClient client) {
        return SnowlessClient.CONFIG != null
                && SnowlessClient.CONFIG.menuCameraTurn
                && client != null
                && client.currentScreen instanceof ClickGuiScreen;
    }

    public static void updateFrame(ClientPlayerEntity player) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;

        MinecraftClient client = MinecraftClient.getInstance();
        boolean menuMode = isMenuPreviewActive(client);
        boolean wantOpen = active || menuMode;

        if (wantOpen && !initialized) {
            camYaw = player.getYaw();
            camPitch = player.getPitch();
            initialized = true;
        }

        float smoothRate = 1.0f - (float) Math.exp(-8.5f * dt);
        float targetSide = menuMode ? 1.12f : 0.0f;
        sideOffset += (targetSide - sideOffset) * smoothRate;

        if (wantOpen) {
            progress = Math.min(1.0f, progress + dt * 2.85f);

            // В режиме меню камера плавно облетает по дуге лицом к игроку (с лёгким 3/4 поворотом)
            if (menuMode) {
                float targetYaw = MathHelper.wrapDegrees(player.getYaw() + 166.0f);
                float targetPitch = 8.5f;
                camYaw += MathHelper.wrapDegrees(targetYaw - camYaw) * smoothRate;
                camPitch += (targetPitch - camPitch) * smoothRate;
            } else if (progress < 0.98f) {
                float targetYaw = MathHelper.wrapDegrees(player.getYaw() + 180.0f);
                float targetPitch = 11.0f;
                camYaw += MathHelper.wrapDegrees(targetYaw - camYaw) * (1.0f - (float) Math.exp(-6.5f * dt));
                camPitch += (targetPitch - camPitch) * (1.0f - (float) Math.exp(-6.5f * dt));
            }
        } else if (progress > 0.0f) {
            float yawDiff = MathHelper.wrapDegrees(player.getYaw() - camYaw);
            float pitchDiff = player.getPitch() - camPitch;

            float returnRate = 1.0f - (float) Math.exp(-9.5f * dt);
            camYaw += yawDiff * returnRate;
            camPitch += pitchDiff * returnRate;

            float align = 1.0f - Math.min(1.0f, Math.abs(yawDiff) / 110.0f);
            float closeSpeed = 0.55f + 2.55f * (align * align);
            progress = Math.max(0.0f, progress - dt * closeSpeed);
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

    public static boolean isActive() {
        return active;
    }

    public static boolean isRendering() {
        MinecraftClient client = MinecraftClient.getInstance();
        return active || isMenuPreviewActive(client) || progress > 0.002f;
    }

    public static float getProgress() {
        return progress;
    }

    // Квинтический smoothstep (мягкий старт и мягкая остановка без рывков)
    public static float getEasedProgress() {
        float t = MathHelper.clamp(progress, 0.0f, 1.0f);
        return t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f);
    }

    public static float getSideOffset() {
        return sideOffset * getEasedProgress();
    }

    public static float getYaw() {
        return camYaw;
    }

    public static float getPitch() {
        return camPitch;
    }
}