package com.snowless.visual.util;

/**
 * Общее время анимаций в секундах. Раньше бралось как currentTimeMillis() % 100000 —
 * раз в 100 секунд время прыгало на ноль и все анимации дёргались. Теперь — от старта
 * клиента по nanoTime, оборот раз в час (float при 3600 с ещё точен до долей миллисекунды).
 */
public final class AnimTime {
    private static final long START = System.nanoTime();

    private AnimTime() {}

    public static float sec() {
        return (float) (((System.nanoTime() - START) / 1_000_000_000.0) % 3600.0);
    }
}
