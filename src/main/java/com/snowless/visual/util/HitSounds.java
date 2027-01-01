package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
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

    private static final SoundEvent HIT = pvp("hit"), CRIT = pvp("crit");
    private static final SoundEvent EAT = pvp("eat"), DRINK = pvp("drink");

    private static SoundEvent pvp(String name) {
        return SoundEvent.of(Identifier.of("snowless", "pvp." + name));
    }

    public static boolean consumption(SoundEvent event) {
        return event == EAT || event == DRINK;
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
        var cfg = SnowlessClient.CONFIG;
        if (cfg == null) return null;
        if (cfg.template() == SnowlessConfig.Template.PVP
                && (sound == SoundEvents.ENTITY_GENERIC_EAT.value() || sound == SoundEvents.ENTITY_GENERIC_DRINK.value())) {
            PlayerEntity local = MinecraftClient.getInstance().player;
            if (local == null || local.squaredDistanceTo(x, y, z) > .04) return null;
            return sound == SoundEvents.ENTITY_GENERIC_EAT.value() ? EAT : DRINK;
        }
        if (origin == null || (sound != SoundEvents.ENTITY_PLAYER_ATTACK_CRIT
                && sound != SoundEvents.ENTITY_PLAYER_ATTACK_STRONG && sound != SoundEvents.ENTITY_PLAYER_ATTACK_WEAK
                && sound != SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP)) return null;
        PlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null || player.getId() != playerId || player.age < tick || player.age - tick > 12) return null;
        if (origin.squaredDistanceTo(x, y, z) > 0.64 && player.squaredDistanceTo(x, y, z) > 0.25) return null;
        origin = null;
        int style = cfg.getHitSoundStyle();
        if (style == SnowlessConfig.HIT_PVP)
            return sound == SoundEvents.ENTITY_PLAYER_ATTACK_CRIT ? CRIT : HIT;
        return RELAX[style];
    }
}
