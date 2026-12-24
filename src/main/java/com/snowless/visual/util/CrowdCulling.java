package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Разгрузка в толпе (спавн FunTime). Раз в тик решает, каких игроков не рисовать:
 *  - «стопки»: несколько игроков стоят в одной точке (только зашли на сервер) — рисуем одного;
 *  - режим «только ближайшие»: остальные дальше N-го ближайшего или вне радиуса не рисуются.
 * Решение принимается раз в тик, а проверка при отрисовке — один поиск в хеш-множестве.
 * Цель (таргет) не прячется никогда.
 */
public final class CrowdCulling {
    private static final IntOpenHashSet HIDDEN = new IntOpenHashSet();
    private static final Long2IntOpenHashMap CELLS = new Long2IntOpenHashMap();
    private static final List<PlayerEntity> SORTED = new ArrayList<>();

    private CrowdCulling() {}

    public static void tick(MinecraftClient mc) {
        HIDDEN.clear();
        SORTED.clear();
        SnowlessConfig c = SnowlessClient.CONFIG;
        if (c == null || mc.world == null || mc.player == null) return;
        if (!c.crowdMode && !c.hideStacked) return;

        LivingEntity target = TargetTracker.getTarget(), esp = TargetTracker.getEspTarget();
        double r2 = (double)c.crowdRadius*c.crowdRadius;
        for (AbstractClientPlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player || p == target || p == esp || p.isRemoved()) continue;
            if (c.crowdMode && p.squaredDistanceTo(mc.player)>r2) HIDDEN.add(p.getId());
            else SORTED.add(p);
        }
        if (SORTED.isEmpty()) return;
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        SORTED.sort((a, b) -> Double.compare(a.squaredDistanceTo(px, py, pz), b.squaredDistanceTo(px, py, pz)));

        // 1. Стопки: игроки, стоящие почти в одной точке (ячейка 0.4 блока), рисуем только ближайшего
        if (c.hideStacked) {
            CELLS.clear();
            for (PlayerEntity p : SORTED) {
                long key = cellKey(p);
                if (CELLS.containsKey(key)) HIDDEN.add(p.getId());
                else CELLS.put(key, p.getId());
            }
        }

        // 2. Только ближайшие N в радиусе
        if (c.crowdMode) {
            int shown = 0;
            for (PlayerEntity p : SORTED) {
                if (HIDDEN.contains(p.getId())) continue;
                if (shown >= c.crowdMaxPlayers) HIDDEN.add(p.getId());
                else shown++;
            }
        }
        SORTED.clear();
    }

    private static long cellKey(Entity e) {
        long x = (long) Math.floor(e.getX() / 0.4), y = (long) Math.floor(e.getY() / 0.6), z = (long) Math.floor(e.getZ() / 0.4);
        return (x & 0x1FFFFFL) | ((y & 0x3FFFL) << 21) | ((z & 0x1FFFFFL) << 35);
    }

    public static boolean isHidden(Entity e) {
        return !HIDDEN.isEmpty() && e instanceof PlayerEntity && HIDDEN.contains(e.getId());
    }

    /** Дальний чужой игрок, у которого можно не рисовать броню и ник. */
    public static boolean isLiteFar(int entityId, double sqDistToCamera) {
        SnowlessConfig c = SnowlessClient.CONFIG;
        if (c == null || !c.crowdLite || sqDistToCamera <= (double) c.crowdLiteDist * c.crowdLiteDist) return false;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null && entityId == mc.player.getId()) return false;
        LivingEntity t = TargetTracker.getTarget();
        return t == null || t.getId() != entityId;
    }
}
