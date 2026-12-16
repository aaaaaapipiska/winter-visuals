package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.entity.Entity;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Предикты снарядов: физика один в один с 1.21.4 и мягкая отрисовка лентами.
 *
 * Порядок шага в ванилле разный:
 *  - стрела (PersistentProjectileEntity): сдвиг → сопротивление (0.99 / вода 0.6) → гравитация 0.05;
 *  - брошенное (ThrownEntity: перл, зелье, снежок): гравитация → сопротивление (0.99 / вода 0.8) → сдвиг.
 * Старт у всех — глаза стрелка минус 0.1 по высоте, без смещения вбок.
 */
public final class TrajectoryFx {
    private static final float RAD = MathHelper.RADIANS_PER_DEGREE;

    private TrajectoryFx() {}

    public enum Order { ARROW, THROWN }

    public static final class Sim {
        public final List<Vec3d> points = new ArrayList<>(96);
        public Vec3d impact;
        public Direction face;
        public Entity entity;
    }

    /** Как ProjectileEntity.setVelocity(shooter, pitch, yaw, roll, speed, 0): roll влияет только на высоту. */
    public static Vec3d launch(Entity shooter, float pitch, float yaw, float roll, float speed, boolean addShooterMotion) {
        float x = -MathHelper.sin(yaw * RAD) * MathHelper.cos(pitch * RAD);
        float y = -MathHelper.sin((pitch + roll) * RAD);
        float z = MathHelper.cos(yaw * RAD) * MathHelper.cos(pitch * RAD);
        Vec3d v = new Vec3d(x, y, z).normalize().multiply(speed);
        if (addShooterMotion) {
            Vec3d m = shooter.getVelocity();
            v = v.add(m.x, shooter.isOnGround() ? 0.0 : m.y, m.z);
        }
        return v;
    }

    public static Sim simulate(World w, Entity owner, Vec3d start, Vec3d vel, double gravity,
                               double drag, double waterDrag, Order order, int maxSteps) {
        Sim s = new Sim();
        Vec3d pos = start;
        s.points.add(pos);
        for (int i = 0; i < maxSteps; i++) {
            if (order == Order.THROWN) {
                vel = vel.add(0.0, -gravity, 0.0).multiply(inWater(w, pos) ? waterDrag : drag);
            }
            Vec3d next = pos.add(vel);
            BlockHitResult bh = w.raycast(new RaycastContext(pos, next, RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE, owner));
            Vec3d end = bh.getType() != HitResult.Type.MISS ? bh.getPos() : next;

            Entity best = null;
            Vec3d bestHit = null;
            double bestD = pos.squaredDistanceTo(end);
            for (Entity e : w.getOtherEntities(owner, new Box(pos, end).expand(1.0), TrajectoryFx::hittable)) {
                Optional<Vec3d> h = e.getBoundingBox().expand(0.3).raycast(pos, end);
                if (h.isPresent()) {
                    double d = pos.squaredDistanceTo(h.get());
                    if (d < bestD) { bestD = d; best = e; bestHit = h.get(); }
                }
            }
            if (best != null) {
                s.points.add(bestHit);
                s.impact = bestHit;
                s.entity = best;
                return s;
            }
            if (bh.getType() != HitResult.Type.MISS) {
                s.points.add(end);
                s.impact = end;
                s.face = bh.getSide();
                return s;
            }
            pos = next;
            s.points.add(pos);
            if (pos.y < w.getBottomY() - 32) break;
            if (order == Order.ARROW) {
                vel = vel.multiply(inWater(w, pos) ? waterDrag : drag).add(0.0, -gravity, 0.0);
            }
        }
        return s;
    }

    private static boolean hittable(Entity e) {
        return e.isAlive() && !e.isSpectator() && e.canHit();
    }

    private static boolean inWater(World w, Vec3d p) {
        return w.getFluidState(BlockPos.ofFloored(p)).isIn(FluidTags.WATER);
    }

    // ================================================================ отрисовка

    private static float[] SX = new float[256], SY = new float[256], SZ = new float[256], SW = new float[256], SA = new float[256];

    private static void ensure(int n) {
        if (SX.length >= n) return;
        int c = Math.max(n, SX.length * 2);
        SX = new float[c]; SY = new float[c]; SZ = new float[c]; SW = new float[c]; SA = new float[c];
    }

    /** Постоянная толщина на экране. Ширина задаётся в пикселях при высоте окна 720. */
    public static void drawPath(BufferBuilder buf, Matrix4f m, Vec3d cam, List<Vec3d> pts, int rgb,
                                float alpha, float pixels) {
        int n = pts.size();
        if (n < 2 || alpha <= 0.01f) return;
        ensure(n);
        int height = Math.max(1, MinecraftClient.getInstance().getWindow().getFramebufferHeight());
        float focal = Math.max(0.1f, Math.abs(RenderSystem.getProjectionMatrix().m11()));
        float slope = 2f * pixels * MathHelper.clamp(height / 720f, 0.85f, 2f) / (height * focal);
        for (int i = 0; i < n; i++) {
            Vec3d p = pts.get(i);
            float x = SX[i] = (float) (p.x - cam.x);
            float y = SY[i] = (float) (p.y - cam.y);
            float z = SZ[i] = (float) (p.z - cam.z);
            float distance = (float) Math.sqrt(x*x + y*y + z*z);
            SA[i] = smooth(0.35f, 1.65f, distance);
            SW[i] = Math.max(0.0001f, distance * slope);
        }
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        strip(buf, m, n, r, g, b, 102f * alpha, 2.15f);
        strip(buf, m, n, lighten(r), lighten(g), lighten(b), 240f * alpha, 1f);
    }

    /** Неподвижная метка на поверхности попадания. */
    public static void drawImpact(BufferBuilder buf, Matrix4f m, Vec3d cam, Vec3d p, Direction face, int rgb,
                                  float alpha, float radius) {
        Direction d = face != null ? face : Direction.UP;
        float nx = d.getOffsetX(), ny = d.getOffsetY(), nz = d.getOffsetZ();
        // Базис плоскости грани
        float ux, uy, uz, vx, vy, vz;
        if (Math.abs(ny) > 0.5f) { ux = 1; uy = 0; uz = 0; vx = 0; vy = 0; vz = 1; }
        else { ux = -nz; uy = 0; uz = nx; vx = 0; vy = 1; vz = 0; }
        float cx = (float) (p.x - cam.x) + nx * 0.02f, cy = (float) (p.y - cam.y) + ny * 0.02f, cz = (float) (p.z - cam.z) + nz * 0.02f;
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;

        disc(buf, m, cx, cy, cz, ux, uy, uz, vx, vy, vz, radius, r, g, b, Math.round(80f * alpha));
        ring(buf, m, cx, cy, cz, ux, uy, uz, vx, vy, vz, radius * 0.92f, radius * 0.16f, lighten(r), lighten(g), lighten(b), Math.round(230f * alpha));
        disc(buf, m, cx, cy, cz, ux, uy, uz, vx, vy, vz, radius * 0.22f, 255, 255, 255, Math.round(200f * alpha));
    }

    /** Попадание в сущность: кольцо вокруг неё на высоте удара. */
    public static void drawEntityHit(BufferBuilder buf, Matrix4f m, Vec3d cam, Entity e, Vec3d hit, int rgb, float alpha) {
        float rad = Math.max(0.45f, e.getWidth() * 0.85f);
        float cx = (float) (e.getX() - cam.x), cy = (float) (hit.y - cam.y), cz = (float) (e.getZ() - cam.z);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        ring(buf, m, cx, cy, cz, 1, 0, 0, 0, 0, 1, rad, 0.07f, lighten(r), lighten(g), lighten(b), Math.round(235f * alpha));
        float hx = (float) (hit.x - cam.x), hz = (float) (hit.z - cam.z);
        disc(buf, m, hx, cy, hz, 1, 0, 0, 0, 1, 0, 0.12f, 255, 255, 255, Math.round(220f * alpha));
    }

    /** Зона действия на земле: прозрачная заливка, мягкая кромка и волна от центра. */
    public static void drawZone(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz, float radius, int rgb,
                                float alpha, float time) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        disc(buf, m, cx, cy, cz, 1, 0, 0, 0, 0, 1, radius, r, g, b, Math.round(40f * alpha));
        ring(buf, m, cx, cy, cz, 1, 0, 0, 0, 0, 1, radius, 0.16f, lighten(r), lighten(g), lighten(b), Math.round(220f * alpha));
        float ph = (time * 0.6f) % 1f;
        ring(buf, m, cx, cy, cz, 1, 0, 0, 0, 0, 1, radius * ph, 0.12f, r, g, b, Math.round(150f * alpha * (1f - ph)));
    }

    /**
     * Контур блока-объёма (трапка, пласт) мягкими рёбрами. Грани заливаются только если камера
     * снаружи — изнутри заливка красила весь экран.
     */
    public static void drawVolume(BufferBuilder buf, Matrix4f m, float x0, float y0, float z0, float x1, float y1, float z1,
                                  int rgb, float alpha, boolean grid) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        boolean inside = x0 < 0 && x1 > 0 && y0 < 0 && y1 > 0 && z0 < 0 && z1 > 0;
        if (!inside) {
            int fa = Math.round(19f * alpha);
            quad(buf, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, fa);
            quad(buf, m, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, fa);
            quad(buf, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, fa);
            quad(buf, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, fa);
            quad(buf, m, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, fa);
            quad(buf, m, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, fa);
        }
        int lr = lighten(r), lg = lighten(g), lb = lighten(b), ea = Math.round(230f * alpha);
        float w = 0.035f;
        float[][] c = {{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}, {x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}};
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] e : edges) beam(buf, m, c[e[0]][0], c[e[0]][1], c[e[0]][2], c[e[1]][0], c[e[1]][1], c[e[1]][2], w, lr, lg, lb, ea);
        if (grid) {
            int ga = Math.round(94f * alpha);
            // Сетка видимой горизонтальной грани, включая потолок при взгляде снизу.
            float cap = y0 >= 0 ? y0 : y1;
            for (float gx = x0 + 1f; gx < x1 - 0.01f; gx += 1f)
                beam(buf, m, gx, cap, z0, gx, cap, z1, 0.012f, lr, lg, lb, ga);
            for (float gz = z0 + 1f; gz < z1 - 0.01f; gz += 1f)
                beam(buf, m, x0, cap, gz, x1, cap, gz, 0.012f, lr, lg, lb, ga);
            for (float gx = x0 + 1f; gx < x1 - 0.01f; gx += 1f) {
                beam(buf, m, gx, y0, z0, gx, y1, z0, 0.015f, r, g, b, ga);
                beam(buf, m, gx, y0, z1, gx, y1, z1, 0.015f, r, g, b, ga);
            }
            for (float gz = z0 + 1f; gz < z1 - 0.01f; gz += 1f) {
                beam(buf, m, x0, y0, gz, x0, y1, gz, 0.015f, r, g, b, ga);
                beam(buf, m, x1, y0, gz, x1, y1, gz, 0.015f, r, g, b, ga);
            }
            if (inside) {
                for (float gx = x0 + 1f; gx < x1 - 0.01f; gx += 1f)
                    beam(buf, m, gx, y0, z0, gx, y0, z1, 0.012f, lr, lg, lb, ga);
                for (float gz = z0 + 1f; gz < z1 - 0.01f; gz += 1f)
                    beam(buf, m, x0, y0, gz, x1, y0, gz, 0.012f, lr, lg, lb, ga);
            }
            for (float gy = y0 + 1f; gy < y1 - 0.01f; gy += 1f) {
                beam(buf, m, x0, gy, z0, x1, gy, z0, 0.015f, r, g, b, ga);
                beam(buf, m, x0, gy, z1, x1, gy, z1, 0.015f, r, g, b, ga);
                beam(buf, m, x0, gy, z0, x0, gy, z1, 0.015f, r, g, b, ga);
                beam(buf, m, x1, gy, z0, x1, gy, z1, 0.015f, r, g, b, ga);
            }
        }
    }

    // ---------------------------------------------------------------- примитивы

    private static int lighten(int c) { return Math.min(255, c + (255 - c) * 3 / 5); }

    private static float smooth(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    /** Лента по точкам SX/SY/SZ (относительно камеры): середина яркая, края прозрачные. */
    private static void strip(BufferBuilder buf, Matrix4f m, int n, int r, int g, int b, float maxA, float wMul) {
        float pLx = 0, pLy = 0, pLz = 0, pRx = 0, pRy = 0, pRz = 0, pCx = 0, pCy = 0, pCz = 0;
        int pA = 0;
        float lastX = 0, lastY = 0, lastZ = 0;
        for (int i = 0; i < n; i++) {
            int i0 = Math.max(0, i - 1);
            int i1 = Math.min(n - 1, i + 1);
            float tx = SX[i1] - SX[i0], ty = SY[i1] - SY[i0], tz = SZ[i1] - SZ[i0];
            float vx = -SX[i], vy = -SY[i], vz = -SZ[i];
            float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
            float l = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            // У вершины дуги касательная может совпасть с лучом камеры или сменить знак.
            // Сохраняем сторону ленты, иначе треугольники перекручиваются и мерцают.
            if (l < 1e-6f) {
                sx = lastX; sy = lastY; sz = lastZ;
                if (i == 0) { sx = 1; sy = 0; sz = 0; }
                l = 1;
            } else if (sx * lastX + sy * lastY + sz * lastZ < 0f) {
                sx = -sx; sy = -sy; sz = -sz;
            }
            lastX = sx / l; lastY = sy / l; lastZ = sz / l;
            float k = SW[i] * wMul / l;
            sx *= k; sy *= k; sz *= k;
            float cx = SX[i], cy = SY[i], cz = SZ[i];
            int a = Math.round(MathHelper.clamp(SA[i], 0f, 1f) * maxA);
            if (i > 0 && (a > 1 || pA > 1)) {
                buf.vertex(m, pLx, pLy, pLz).color(r, g, b, 0);
                buf.vertex(m, pCx, pCy, pCz).color(r, g, b, pA);
                buf.vertex(m, cx, cy, cz).color(r, g, b, a);
                buf.vertex(m, pLx, pLy, pLz).color(r, g, b, 0);
                buf.vertex(m, cx, cy, cz).color(r, g, b, a);
                buf.vertex(m, cx + sx, cy + sy, cz + sz).color(r, g, b, 0);
                buf.vertex(m, pCx, pCy, pCz).color(r, g, b, pA);
                buf.vertex(m, pRx, pRy, pRz).color(r, g, b, 0);
                buf.vertex(m, cx - sx, cy - sy, cz - sz).color(r, g, b, 0);
                buf.vertex(m, pCx, pCy, pCz).color(r, g, b, pA);
                buf.vertex(m, cx - sx, cy - sy, cz - sz).color(r, g, b, 0);
                buf.vertex(m, cx, cy, cz).color(r, g, b, a);
            }
            pLx = cx + sx; pLy = cy + sy; pLz = cz + sz;
            pRx = cx - sx; pRy = cy - sy; pRz = cz - sz;
            pCx = cx; pCy = cy; pCz = cz;
            pA = a;
        }
    }

    /** Мягкий отрезок, повёрнутый к камере. */
    private static void beam(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                             float halfW, int r, int g, int b, int a) {
        if (a <= 1) return;
        float tx = bx - ax, ty = by - ay, tz = bz - az;
        float vx = -(ax + bx) * 0.5f, vy = -(ay + by) * 0.5f, vz = -(az + bz) * 0.5f;
        float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
        float l = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (l < 1e-7f) return;
        float k = halfW / l;
        sx *= k; sy *= k; sz *= k;
        buf.vertex(m, ax + sx, ay + sy, az + sz).color(r, g, b, 0);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, ax + sx, ay + sy, az + sz).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, bx + sx, by + sy, bz + sz).color(r, g, b, 0);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, ax - sx, ay - sy, az - sz).color(r, g, b, 0);
        buf.vertex(m, bx - sx, by - sy, bz - sz).color(r, g, b, 0);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx - sx, by - sy, bz - sz).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
    }

    private static void disc(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                             float ux, float uy, float uz, float vx, float vy, float vz,
                             float radius, int r, int g, int b, int a) {
        if (a <= 1 || radius <= 0.001f) return;
        int segs = 32;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            float c0 = MathHelper.cos(a0) * radius, s0 = MathHelper.sin(a0) * radius;
            float c1 = MathHelper.cos(a1) * radius, s1 = MathHelper.sin(a1) * radius;
            buf.vertex(m, cx, cy, cz).color(r, g, b, a);
            buf.vertex(m, cx + ux * c0 + vx * s0, cy + uy * c0 + vy * s0, cz + uz * c0 + vz * s0).color(r, g, b, 0);
            buf.vertex(m, cx + ux * c1 + vx * s1, cy + uy * c1 + vy * s1, cz + uz * c1 + vz * s1).color(r, g, b, 0);
        }
    }

    /** Кольцо радиуса radius с мягкими краями ширины 2*halfW. */
    private static void ring(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                             float ux, float uy, float uz, float vx, float vy, float vz,
                             float radius, float halfW, int r, int g, int b, int a) {
        if (a <= 1 || radius <= 0.001f) return;
        int segs = Math.max(24, Math.min(96, Math.round(radius * 18f)));
        float ri = Math.max(0f, radius - halfW), ro = radius + halfW;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
            float[] rs = {ri, radius, ro};
            int[] as = {0, a, 0};
            for (int k = 0; k < 2; k++) {
                float q0 = rs[k], q1 = rs[k + 1];
                float x00 = cx + (ux * c0 + vx * s0) * q0, y00 = cy + (uy * c0 + vy * s0) * q0, z00 = cz + (uz * c0 + vz * s0) * q0;
                float x01 = cx + (ux * c0 + vx * s0) * q1, y01 = cy + (uy * c0 + vy * s0) * q1, z01 = cz + (uz * c0 + vz * s0) * q1;
                float x10 = cx + (ux * c1 + vx * s1) * q0, y10 = cy + (uy * c1 + vy * s1) * q0, z10 = cz + (uz * c1 + vz * s1) * q0;
                float x11 = cx + (ux * c1 + vx * s1) * q1, y11 = cy + (uy * c1 + vy * s1) * q1, z11 = cz + (uz * c1 + vz * s1) * q1;
                buf.vertex(m, x00, y00, z00).color(r, g, b, as[k]);
                buf.vertex(m, x01, y01, z01).color(r, g, b, as[k + 1]);
                buf.vertex(m, x11, y11, z11).color(r, g, b, as[k + 1]);
                buf.vertex(m, x00, y00, z00).color(r, g, b, as[k]);
                buf.vertex(m, x11, y11, z11).color(r, g, b, as[k + 1]);
                buf.vertex(m, x10, y10, z10).color(r, g, b, as[k]);
            }
        }
    }

    private static void quad(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz, int r, int g, int b, int a) {
        if (a <= 1) return;
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }
}
