package com.snowless.visual.util;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

/**
 * Скрытие сущностей за стенами — дёшево и без ложных срабатываний.
 *  - Проверка раз в 3 тика на сущность (со сдвигом по id), а не каждый кадр.
 *  - Луч идёт по сетке блоков и останавливают его только полные непрозрачные блоки:
 *    стекло, решётки, заборы, плиты, листва больше не прячут мобов и игроков.
 *  - Видна хоть одна из трёх точек (голова, центр, ноги) — сущность видна.
 *  - После того как сущность была видна, она не пропадает ещё полсекунды (без мерцания).
 */
public final class OcclusionCache {
    private static final class Rec { long checked = Long.MIN_VALUE; long visibleUntil; boolean occluded; }

    private static final Int2ObjectOpenHashMap<Rec> CACHE = new Int2ObjectOpenHashMap<>();
    private static final BlockPos.Mutable POS = new BlockPos.Mutable();
    private static Object worldRef;
    private static long lastPurge;

    private OcclusionCache() {}

    public static boolean isOccluded(ClientWorld world, Entity e, double cx, double cy, double cz) {
        if (worldRef != world) { worldRef = world; CACHE.clear(); }
        long tick = world.getTime();
        if (tick - lastPurge > 200) { lastPurge = tick; CACHE.int2ObjectEntrySet().removeIf(en -> tick - en.getValue().checked > 100); }

        Rec r = CACHE.get(e.getId());
        if (r == null) { r = new Rec(); CACHE.put(e.getId(), r); }
        if (tick - r.checked >= 3 || tick < r.checked) {
            r.checked = tick;
            double h = e.getHeight();
            boolean visible = clear(world, cx, cy, cz, e.getX(), e.getY() + h * 0.9, e.getZ())
                    || clear(world, cx, cy, cz, e.getX(), e.getY() + h * 0.5, e.getZ())
                    || clear(world, cx, cy, cz, e.getX(), e.getY() + 0.15, e.getZ());
            if (visible) r.visibleUntil = tick + 10;
            r.occluded = !visible;
        }
        return r.occluded && tick > r.visibleUntil;
    }

    /** Луч по сетке блоков (Amanatides–Woo). true — ни одного полного непрозрачного блока по пути. */
    private static boolean clear(ClientWorld w, double x0, double y0, double z0, double x1, double y1, double z1) {
        int ix = MathHelper.floor(x0), iy = MathHelper.floor(y0), iz = MathHelper.floor(z0);
        int ex = MathHelper.floor(x1), ey = MathHelper.floor(y1), ez = MathHelper.floor(z1);
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double tdx = dx == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dx);
        double tdy = dy == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dy);
        double tdz = dz == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dz);
        double tx = dx == 0 ? Double.MAX_VALUE : (sx > 0 ? (ix + 1 - x0) : (x0 - ix)) * tdx;
        double ty = dy == 0 ? Double.MAX_VALUE : (sy > 0 ? (iy + 1 - y0) : (y0 - iy)) * tdy;
        double tz = dz == 0 ? Double.MAX_VALUE : (sz > 0 ? (iz + 1 - z0) : (z0 - iz)) * tdz;
        for (int n = 0; n < 384; n++) {
            if (tx < ty && tx < tz) { if (tx > 1) return true; ix += sx; tx += tdx; }
            else if (ty < tz) { if (ty > 1) return true; iy += sy; ty += tdy; }
            else { if (tz > 1) return true; iz += sz; tz += tdz; }
            if (ix == ex && iy == ey && iz == ez) return true;
            BlockState st = w.getBlockState(POS.set(ix, iy, iz));
            if (st.isOpaqueFullCube()) return false;
        }
        return true;
    }
}
