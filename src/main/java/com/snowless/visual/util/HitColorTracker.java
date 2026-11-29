package com.snowless.visual.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class HitColorTracker {
    private static final long DURATION_MS = 1000L;
    private static final Map<Integer, Long> HIT_TIMES = new ConcurrentHashMap<>();
    private static final Identifier WHITE_ID = Identifier.of("snowless", "dynamic_white_hit");
    private static boolean textureRegistered = false;

    private HitColorTracker() {}

    public static void markHit(LivingEntity target) {
        if (target != null) {
            HIT_TIMES.put(target.getId(), System.currentTimeMillis());
        }
    }

    public static float getIntensity(int entityId) {
        Long hitTime = HIT_TIMES.get(entityId);
        if (hitTime == null) return 0f;

        long elapsed = System.currentTimeMillis() - hitTime;
        if (elapsed < 0L || elapsed >= DURATION_MS) {
            HIT_TIMES.remove(entityId);
            return 0f;
        }
        // Первые 0.35 сек — яркая заливка, далее плавно угасает до конца 1-й секунды
        if (elapsed < 350L) return 1.0f;
        return 1.0f - (elapsed - 350L) / 650.0f;
    }

    public static Identifier getWhiteTexture() {
        if (!textureRegistered) {
            textureRegistered = true;
            try {
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, 2, 2, false);
                img.fillRect(0, 0, 2, 2, 0xFFFFFFFF);
                MinecraftClient.getInstance().getTextureManager()
                        .registerTexture(WHITE_ID, new NativeImageBackedTexture(img));
            } catch (Exception ignored) {
                return Identifier.ofVanilla("textures/block/white_concrete.png");
            }
        }
        return WHITE_ID;
    }
}