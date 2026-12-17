package com.snowless.visual.util;

import net.minecraft.entity.player.PlayerEntity;
import java.lang.ref.WeakReference;

/** Local health packets are independent of scoreboard health and HUD blinking. */
public final class LocalHealth {
    private static WeakReference<PlayerEntity> owner = new WeakReference<>(null);
    private static float reported;
    private static int tick;

    public static void update(PlayerEntity player, float health) {
        if (player == null || !Float.isFinite(health)) return;
        if (owner.get() != player) owner = new WeakReference<>(player);
        reported = Math.max(0, health);
        tick = player.age;
    }

    public static float read(PlayerEntity player) {
        float hp = player.getHealth();
        // Keep a newer damage packet visible through a late metadata update.
        if (owner.get() == player && player.age >= tick && player.age - tick <= 10)
            hp = Math.min(hp, reported);
        return Math.max(0, hp);
    }
}
