package com.snowless.visual.render;

/** Время в секундах, длина в блоках. Все траектории зависят от возраста, а не от частоты кадров. */
final class DeathMotion {
    static final float SOUL_END = 2.45f;
    static final float FREEZE_END = 0.78f;
    static final float FALL_START = 1.57f;
    static final float SHARDS_END = 1.78f;
    static final float BURN_END = 0.30f;
    static final float ASH_START = 0.40f;
    static final float ASH_SWEEP = 0.44f;
    static final float EMBER_END = ASH_START + ASH_SWEEP + 0.60f;
    static final float SHATTER_END = 1.65f;
    private static final float G = 18f;

    private DeathMotion() {}

    static float smooth(float start, float end, float age) {
        float t = Math.clamp((age - start) / (end - start), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    static float soulLift(float age) {
        float t = age / SOUL_END;
        return 0.08f + t * (0.65f + 3.65f * t);
    }

    static float impact(float drop) {
        return FALL_START + Math.max(0.56f, (float) Math.sqrt(2f * drop / G));
    }

    static float fall(float age, float impact) {
        float t = Math.clamp((age - FALL_START) / (impact - FALL_START), 0f, 1f);
        return t * (0.20f + 0.80f * t);
    }

    static float ashAt(float height, float side) {
        return ASH_START + ASH_SWEEP * Math.clamp(0.79f - 0.72f * height + 0.54f * side, 0f, 1f);
    }

    // Два участка параболы и один короткий отскок. Контакт рассчитывается при создании.
    static final class Flight {
        final float height, velocity, contact, rebound, stop;

        Flight(float height, float velocity) {
            this.height = Math.max(0, height);
            this.velocity = velocity;
            float landingSpeed = (float) Math.sqrt(velocity * velocity + 2f * G * this.height);
            contact = (velocity + landingSpeed) / G;
            rebound = Math.min(1.3f, landingSpeed * 0.24f);
            stop = contact + 2f * rebound / G;
        }

        float y(float age) {
            if (age >= stop) return 0;
            if (age < contact) return Math.max(0f, height + age * (velocity - 0.5f * G * age));
            float t = age - contact;
            return Math.max(0f, t * (rebound - 0.5f * G * t));
        }

        float travel(float age) {
            return Math.min(age, contact) + 0.42f * Math.max(0f, Math.min(age, stop) - contact);
        }
    }
}
