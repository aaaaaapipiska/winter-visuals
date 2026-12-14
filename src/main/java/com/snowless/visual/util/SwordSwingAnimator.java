package com.snowless.visual.util;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;

/**
 * Анимации меча в первом лице на пружинах вместо сырого swingProgress.
 * <p>
 * Ванильный прогресс удара при повторном клике посреди анимации прыгает назад к нулю —
 * из-за этого меч дёргался, а полный оборот Mode 3 обрывался на полпути. Здесь каждый удар
 * лишь «толкает» пружину: повторные клики плавно продолжают движение, без скачков.
 * Состояние своё у каждой руки, время реальное — от частоты кадров ничего не зависит.
 */
public final class SwordSwingAnimator {
    private static final float SUBSTEP = 1.0f / 240.0f;

    // Удар Default / Mode 1: критически задемпфированный импульс — быстрый выпад и мягкий возврат
    private static final float PULSE_W = 15.0f;
    // Mode 2: недодемпфированный маятник — клинок качается вниз, возвращается с перехлёстом и затухает
    private static final float ROCK_W = (float) (Math.PI * 2.0 * 1.85);
    private static final float ROCK_ZETA = 0.30f;
    private static final float ROCK_KICK = 470.0f;
    private static final float ROCK_LIMIT = 42.0f;
    // Mode 3: каждый удар добавляет полный оборот, угол догоняет цель критически задемпфированно
    private static final float SPIN_W = 12.0f;
    private static final float SPIN_MAX_AHEAD = 540.0f;

    private static final class State {
        long lastNanos = 0L;
        boolean lastSwinging = false;
        int lastTicks = 0;
        float pulse, pulseVel;
        float rock, rockVel;
        float spin, spinVel, spinTarget;
        float idle;
    }

    private static final State[] STATES = {new State(), new State()};

    private SwordSwingAnimator() {}

    private static State of(Arm arm) {
        return STATES[arm == Arm.LEFT ? 1 : 0];
    }

    /** Вызывается раз за кадр для каждой отрисованной руки: ловит начало удара и двигает пружины. */
    public static void update(LivingEntity player, Hand hand, Arm arm) {
        State s = of(arm);
        long now = System.nanoTime();
        float dt = s.lastNanos == 0L ? 0.0f : Math.min(0.05f, Math.max(0.0f, (now - s.lastNanos) / 1_000_000_000f));
        s.lastNanos = now;

        boolean swinging = player.handSwinging && player.preferredHand == hand;
        int ticks = player.handSwingTicks;
        // Новый удар: анимация только началась или ванилла перезапустила её посреди прошлой
        if (swinging && (!s.lastSwinging || ticks < s.lastTicks)) kick(s);
        s.lastSwinging = swinging;
        s.lastTicks = swinging ? ticks : 0;

        if (dt <= 0.0f) return;
        s.idle = (s.idle + dt) % 1000.0f;
        int steps = Math.max(1, Math.min(12, (int) Math.ceil(dt / SUBSTEP)));
        float h = dt / steps;
        for (int i = 0; i < steps; i++) step(s, h);

        // Когда оборот закончился, угол возвращается в 0..360, чтобы числа не росли бесконечно
        if (Math.abs(s.spinTarget - s.spin) < 0.05f && Math.abs(s.spinVel) < 0.5f && s.spinTarget >= 360.0f) {
            float wrap = (float) Math.floor(s.spinTarget / 360.0f) * 360.0f;
            s.spinTarget -= wrap;
            s.spin -= wrap;
        }
    }

    private static void kick(State s) {
        // Пик импульса ≈ 1; повторные удары добавляют меньше, чтобы амплитуда не разгонялась
        float room = 1.0f - 0.55f * MathHelper.clamp(s.pulse, 0.0f, 1.0f);
        s.pulseVel += PULSE_W * (float) Math.E * room;

        float rockRoom = 1.0f - 0.6f * MathHelper.clamp(Math.abs(s.rock) / ROCK_LIMIT, 0.0f, 1.0f);
        s.rockVel -= ROCK_KICK * rockRoom;

        if (s.spinTarget - s.spin < SPIN_MAX_AHEAD) s.spinTarget += 360.0f;
    }

    private static void step(State s, float h) {
        // Полу-неявный Эйлер: устойчиво при любых шагах
        float pa = -PULSE_W * PULSE_W * s.pulse - 2.0f * PULSE_W * s.pulseVel;
        s.pulseVel += pa * h;
        s.pulse += s.pulseVel * h;

        float ra = -ROCK_W * ROCK_W * s.rock - 2.0f * ROCK_ZETA * ROCK_W * s.rockVel;
        s.rockVel += ra * h;
        s.rock += s.rockVel * h;

        float sa = SPIN_W * SPIN_W * (s.spinTarget - s.spin) - 2.0f * SPIN_W * s.spinVel;
        s.spinVel += sa * h;
        s.spin += s.spinVel * h;
    }

    /** 0..~1: огибающая удара для Default и Mode 1 (мягко ограничена сверху). */
    public static float pulse(Arm arm) {
        float p = Math.max(0.0f, of(arm).pulse);
        return p <= 1.0f ? p : 1.0f + (p - 1.0f) * 0.25f;
    }

    /** Угол покачивания Mode 2 в градусах (отрицательный — клинок вниз), мягко ограничен. */
    public static float rock(Arm arm) {
        float r = of(arm).rock;
        return ROCK_LIMIT * (float) Math.tanh(r / ROCK_LIMIT);
    }

    /** Текущий угол оборота Mode 3 в градусах. */
    public static float spin(Arm arm) {
        return of(arm).spin;
    }

    /** 0..1: насколько быстро сейчас крутится меч (для подачи к центру экрана во время оборота). */
    public static float spinSpeed(Arm arm) {
        return MathHelper.clamp(Math.abs(of(arm).spinVel) / 1300.0f, 0.0f, 1.0f);
    }

    /** Секунды для лёгкого «дыхания» меча в покое. */
    public static float idleTime(Arm arm) {
        return of(arm).idle;
    }
}
