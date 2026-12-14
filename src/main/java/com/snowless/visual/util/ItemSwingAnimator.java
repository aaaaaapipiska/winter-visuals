package com.snowless.visual.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;

/**
 * Тайминг анимаций удара предметом в первом лице.
 * <p>
 * Ванильный swingProgress при каждом новом ударе прыгает к нулю, а при добыче блока перезапускается
 * каждые 3 тика — отсюда дёрганье. Здесь у каждой руки своя фаза циклов: удар запускает один
 * полный цикл (поза плавно уходит из покоя и возвращается), клик во второй половине цикла ставит
 * следующий в очередь, а зажатая ЛКМ (добыча блока) крутит циклы без остановки, пока её не отпустят.
 * Внутри цикла поза задаётся гладкими функциями фазы — в начале и в конце скорость нулевая,
 * поэтому стыки циклов и старт/остановка проходят без рывков. Время реальное, от FPS не зависит.
 */
public final class ItemSwingAnimator {
    /** Сколько циклов в секунду для каждого стиля: Default, Mode 1, Mode 2, Mode 3. */
    private static final float[] RATE = {3.3f, 1.65f, 1.9f, 1.6f};
    /** Default во время добычи — чуть спокойнее одиночного удара. */
    private static final float DEFAULT_HOLD_RATE = 2.5f;
    /** С какой доли цикла новый клик ставит следующий цикл в очередь (раньше — удар ещё идёт). */
    private static final float[] RETRIGGER = {0.45f, 0.55f, 0.5f, 0.5f};
    /** Mode 3: доля цикла, занятая оборотом; остаток — пауза, она идёт только при зажатой ЛКМ. */
    public static final float SPIN_PART = 0.66f;
    /** Удар не дольше этого назад — значит ЛКМ всё ещё что-то добывает. */
    private static final long HOLD_WINDOW_NS = 450_000_000L;

    private static final class State {
        long lastNanos;
        boolean lastSwinging;
        int lastTicks;
        double phase;
        long target;
        long lastKickNanos;
        int kicksSinceDown;
        boolean hold;
        /** Плавный вес зажатой ЛКМ 0..1: поза перетекает в непрерывное качание и обратно без рывков. */
        float holdW;
    }

    private static final State[] STATES = {new State(), new State()};

    private ItemSwingAnimator() {}

    private static State of(Arm arm) {
        return STATES[arm == Arm.LEFT ? 1 : 0];
    }

    /** Раз за кадр для каждой отрисованной руки: ловит удары, зажатую ЛКМ и двигает фазу. */
    public static void update(LivingEntity player, Hand hand, Arm arm, int style) {
        State s = of(arm);
        long now = System.nanoTime();
        float dt = s.lastNanos == 0L ? 0.0f : Math.min(0.1f, Math.max(0.0f, (now - s.lastNanos) / 1_000_000_000f));
        s.lastNanos = now;
        int st = Math.floorMod(style, RATE.length);

        boolean swinging = player.handSwinging && player.preferredHand == hand;
        int ticks = player.handSwingTicks;
        // Новый удар: анимация только началась или ванилла перезапустила её посреди прошлой
        boolean kick = swinging && (!s.lastSwinging || ticks < s.lastTicks);
        s.lastSwinging = swinging;
        s.lastTicks = swinging ? ticks : 0;

        MinecraftClient mc = MinecraftClient.getInstance();
        boolean keyDown = hand == Hand.MAIN_HAND && mc.currentScreen == null && mc.options.attackKey.isPressed();
        if (!keyDown) s.kicksSinceDown = 0;
        if (kick) {
            s.lastKickNanos = now;
            if (keyDown) s.kicksSinceDown++;
        }
        // Зажатая ЛКМ: ванилла сама повторяет удары, пока ломается блок. Один клик в воздух — не зажим.
        s.hold = keyDown && s.kicksSinceDown >= 2 && now - s.lastKickNanos < HOLD_WINDOW_NS;
        s.holdW += ((s.hold ? 1.0f : 0.0f) - s.holdW) * (1.0f - (float) Math.exp(-dt * 6.0f));
        if (s.holdW < 0.001f) s.holdW = 0.0f;

        long cycle = (long) Math.floor(s.phase);
        if (kick) {
            if (s.phase >= s.target) {
                s.target = cycle + 1;
            } else if (s.phase - cycle >= RETRIGGER[st]) {
                s.target = Math.max(s.target, cycle + 2);
            }
        }
        if (s.hold) s.target = Math.max(s.target, cycle + 2);

        if (s.phase < s.target) {
            float rate = RATE[st];
            if (st == 0 && s.hold) rate = DEFAULT_HOLD_RATE;
            s.phase = Math.min(s.target, s.phase + dt * rate);
            // Mode 3 без зажатия: пауза после оборота не нужна — сразу к следующему обороту или в покой
            double frac = s.phase - Math.floor(s.phase);
            if (st == 3 && !s.hold && frac >= SPIN_PART) {
                s.phase = Math.min(s.target, Math.floor(s.phase) + 1.0);
            }
        }
        if (s.phase >= s.target) {
            s.phase = 0.0;
            s.target = 0L;
        }
    }

    /** Доля текущего цикла 0..1; 0 — рука в покое. */
    public static float cycle(Arm arm) {
        State s = of(arm);
        if (s.phase >= s.target) return 0.0f;
        return (float) (s.phase - Math.floor(s.phase));
    }

    /** Плавный вес зажатой ЛКМ (0 — одиночные удары, 1 — непрерывная добыча). */
    public static float holdWeight(Arm arm) {
        return of(arm).holdW;
    }

    /** Идёт ли сейчас анимация (цикл не закончен). */
    public static boolean active(Arm arm) {
        State s = of(arm);
        return s.phase < s.target;
    }

    /** Зажата ли ЛКМ с непрерывными ударами (добыча блока). */
    public static boolean holding(Arm arm) {
        return of(arm).hold;
    }
}
