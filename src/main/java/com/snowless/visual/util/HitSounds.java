package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

public final class HitSounds {
    private static final SoundEvent[] RELAX = new SoundEvent[7];
    static {
        for (int i = 1; i < RELAX.length; i++) {
            RELAX[i] = SoundEvent.of(Identifier.of("snowless", i == 1 ? "hit.relax" : "hit.relax" + (i - 1)));
        }
    }

    private static Vec3d origin;
    private static int tick;
    private static int playerId;

    private HitSounds() {}

    // Server sound packets may arrive after the player has moved away.
    public static void track(PlayerEntity player) {
        if (player != MinecraftClient.getInstance().player || SnowlessClient.CONFIG.getHitSoundStyle() == 0) return;
        origin = player.getPos();
        tick = player.age;
        playerId = player.getId();
    }

    public static SoundEvent replace(SoundEvent sound, double x, double y, double z) {
        if (origin == null || (sound != SoundEvents.ENTITY_PLAYER_ATTACK_CRIT
                && sound != SoundEvents.ENTITY_PLAYER_ATTACK_STRONG && sound != SoundEvents.ENTITY_PLAYER_ATTACK_WEAK
                && sound != SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP)) return null;
        PlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null || player.getId() != playerId || player.age < tick || player.age - tick > 12) return null;
        if (origin.squaredDistanceTo(x, y, z) > 0.64 && player.squaredDistanceTo(x, y, z) > 0.25) return null;
        origin = null;
        return RELAX[SnowlessClient.CONFIG.getHitSoundStyle()];
    }
}
