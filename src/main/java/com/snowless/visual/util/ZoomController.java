package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.util.math.MathHelper;

public final class ZoomController {
    private static boolean active = false;
    private static boolean applyingLook = false;
    private static double currentMultiplier = 1.0;
    private static long lastNanos = System.nanoTime();

    private ZoomController() {}

    public static void setActive(boolean pressed) {
        active = pressed;
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isZoomed() {
        return currentMultiplier < 0.985;
    }

    public static boolean isApplyingLook() {
        return applyingLook;
    }

    public static void setApplyingLook(boolean flag) {
        applyingLook = flag;
    }

    public static void updateFrame() {
        long now = System.nanoTime();
        double dt = Math.min(0.05, Math.max(0.0005, (now - lastNanos) / 1_000_000_000.0));
        lastNanos = now;

        double target = active
                ? (SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getZoomFovFactor() : 0.25)
                : 1.0;

        double speed = (active ? 16.0 : 14.0) / Math.max(.1f,SnowlessClient.CONFIG.zoomSmooth);
        currentMultiplier += (target - currentMultiplier) * (1.0 - Math.exp(-speed * dt));

        if (Math.abs(currentMultiplier - target) < 0.001) {
            currentMultiplier = target;
        }
    }

    public static double getFovMultiplier() {
        return MathHelper.clamp(currentMultiplier, 0.05, 1.0);
    }

    public static double getSensitivityMultiplier() {
        return MathHelper.clamp((0.25 + currentMultiplier * 0.75)*SnowlessClient.CONFIG.zoomSensitivity, .025, 2.0);
    }
}