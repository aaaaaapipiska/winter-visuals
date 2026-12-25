package com.snowless.visual.render;

import com.snowless.visual.config.ParticleProfile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.AnimTime;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.EntityHitResult;

import static com.snowless.visual.config.SnowlessConfig.HIT_BLOOD;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Эффекты удара — в одном стиле с частицами в мире: мягкие диски к камере, плавное движение
 * от реального времени (аналитически, без тиков), свечение складывается с фоном.
 *
 *  0 Искры — короткие яркие штрихи разлетаются, тормозят и падают.
 *  1 Волна — вспышка в точке удара и два расходящихся кольца вокруг цели.
 *  2 Рой   — огоньки (как светлячки) выплёскиваются и уходят вверх спиралью вокруг цели.
 *  3 Иней  — ледяные осколки-ромбы кружатся и падают, морозное облачко тает.
 */
public final class HitEffectRenderer {
    private static final Random RANDOM = new Random();

    private static final class Bit {
        int kind;                   // стиль эффекта
        double x0, y0, z0;          // точка рождения (для роя — центр цели)
        float vx, vy, vz;
        float born, delay, life;
        float size, a0, spin, rad, rise;
    }

    private static final List<Bit> BITS = new ArrayList<>();

    private HitEffectRenderer() {}

    public static boolean enabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.hitEffect;
    }

    // ================================================================ рождение

    /** Удар по сущности. */
    public static void onHit(Entity target) {
        if (!enabled()) return;
        if (ParticleStudio.custom(ParticleProfile.HIT)) {
            ParticleStudio.emit(ParticleProfile.HIT,target.getPos().add(0,target.getHeight()*.55,0),14);
            return;
        }
        var mc = MinecraftClient.getInstance();
        if (SnowlessClient.CONFIG.getHitEffectStyle() == HIT_BLOOD && mc.crosshairTarget instanceof EntityHitResult hit
                && hit.getEntity() == target) {
            BloodSpray.spawn(hit.getPos(), target.getWidth(), SnowlessClient.CONFIG.getHitCrystalCount());
            return;
        }
        spawn(target.getX(), target.getY() + target.getHeight() * 0.55, target.getZ(), target.getWidth(), target.getHeight());
    }

    /** Предпросмотр из меню — эффект перед игроком. */
    public static void preview() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || SnowlessClient.CONFIG == null) return;
        if (ParticleStudio.custom(ParticleProfile.HIT)) { ParticleStudio.preview(ParticleProfile.HIT); return; }
        Vec3d look = mc.player.getRotationVec(1f);
        Vec3d p = mc.player.getEyePos().add(look.multiply(2.6));
        spawn(p.x, p.y - 0.2, p.z, 0.6f, 1.8f);
    }

    private static void spawn(double cx, double cy, double cz, float w, float h) {
        var cfg = SnowlessClient.CONFIG;
        int style = cfg.getHitEffectStyle();
        if (style == HIT_BLOOD) {
            BloodSpray.spawn(new Vec3d(cx, cy, cz), w, cfg.getHitCrystalCount());
            return;
        }
        float power = Math.max(1, cfg.getHitCrystalCount()) / 5f; // 5 — обычная сила
        float now = AnimTime.sec();
        switch (style) {
            case 1 -> { // Волна: вспышка + два кольца
                add(1, cx, cy, cz, 0, 0, 0, now, 0f, 0.16f, 0.45f + 0.15f * power, 0, 0, 0, 0);
                add(1, cx, cy, cz, 0, 1, 0, now, 0f, 0.42f, 0.10f, 0, 0, Math.max(0.6f, w * 1.1f) + 0.9f * power, 0);
                add(1, cx, cy - h * 0.18, cz, 0, 1, 0, now, 0.07f, 0.48f, 0.07f, 0, 0, Math.max(0.5f, w * 0.9f) + 0.6f * power, 0);
            }
            case 2 -> { // Рой
                int n = Math.round(7 + 5 * power);
                for (int i = 0; i < n; i++) {
                    float ang = (float) (Math.PI * 2 * i / n) + RANDOM.nextFloat() * 0.6f;
                    float dir = RANDOM.nextBoolean() ? 1f : -1f;
                    add(2, cx, cy - h * 0.25 + RANDOM.nextFloat() * h * 0.35, cz, 0, 0, 0, now, RANDOM.nextFloat() * 0.08f,
                            1.1f + RANDOM.nextFloat() * 0.7f, 0.03f + RANDOM.nextFloat() * 0.025f,
                            ang, dir * (2.2f + RANDOM.nextFloat() * 1.6f), w * 0.6f + 0.35f + RANDOM.nextFloat() * 0.35f,
                            0.7f + RANDOM.nextFloat() * 0.7f);
                }
            }
            case 3 -> { // Иней: облачко + осколки
                add(3, cx, cy, cz, 0, 0, 0, now, 0f, 0.55f, 0.35f + 0.1f * power, 0, 0, -1f, 0);
                int n = Math.round(6 + 5 * power);
                for (int i = 0; i < n; i++) {
                    double u = RANDOM.nextDouble() * 2 - 1, a = RANDOM.nextDouble() * Math.PI * 2, r = Math.sqrt(1 - u * u);
                    float sp = 2.2f + RANDOM.nextFloat() * 2.6f;
                    add(3, cx + (RANDOM.nextDouble() - 0.5) * 0.3, cy + (RANDOM.nextDouble() - 0.5) * 0.4, cz + (RANDOM.nextDouble() - 0.5) * 0.3,
                            (float) (Math.cos(a) * r) * sp, (float) (u * 0.6 + 0.45) * sp, (float) (Math.sin(a) * r) * sp,
                            now, 0f, 0.55f + RANDOM.nextFloat() * 0.35f, 0.045f + RANDOM.nextFloat() * 0.035f,
                            RANDOM.nextFloat() * 6.283f, (RANDOM.nextBoolean() ? 1 : -1) * (5f + RANDOM.nextFloat() * 7f), 0f, 0);
                }
            }
            default -> { // Искры
                int n = Math.round(8 + 6 * power);
                for (int i = 0; i < n; i++) {
                    double u = RANDOM.nextDouble() * 2 - 1, a = RANDOM.nextDouble() * Math.PI * 2, r = Math.sqrt(1 - u * u);
                    float sp = 4.0f + RANDOM.nextFloat() * 5.0f;
                    add(0, cx + (RANDOM.nextDouble() - 0.5) * 0.3, cy + (RANDOM.nextDouble() - 0.5) * 0.4, cz + (RANDOM.nextDouble() - 0.5) * 0.3,
                            (float) (Math.cos(a) * r) * sp, (float) (u * 0.7 + 0.35) * sp, (float) (Math.sin(a) * r) * sp,
                            now, 0f, 0.32f + RANDOM.nextFloat() * 0.28f, 0.018f + RANDOM.nextFloat() * 0.012f, 0, 0, 0, 0);
                }
            }
        }
        while (BITS.size() > 260) BITS.remove(0);
    }

    private static void add(int kind, double x, double y, double z, float vx, float vy, float vz, float now, float delay,
                            float life, float size, float a0, float spin, float rad, float rise) {
        Bit b = new Bit();
        b.kind = kind; b.x0 = x; b.y0 = y; b.z0 = z; b.vx = vx; b.vy = vy; b.vz = vz;
        b.born = now; b.delay = delay; b.life = life; b.size = size; b.a0 = a0; b.spin = spin; b.rad = rad; b.rise = rise;
        BITS.add(b);
    }

    private static float age(float now, float born) {
        float t = now - born;
        return t < 0f ? t + 3600f : t;
    }

    public static void tick(MinecraftClient client) {
        if (!enabled() || client.world == null) { BITS.clear(); BloodSpray.clear(); return; }
        if (SnowlessClient.CONFIG.getHitEffectStyle() == HIT_BLOOD) BloodSpray.tick(client);
        else BloodSpray.clear();
        float now = AnimTime.sec();
        BITS.removeIf(b -> age(now, b.born) >= b.delay + b.life);
    }

    // ================================================================ кадр

    public static void render(WorldRenderContext context) {
        if (!enabled()) return;
        boolean blood = SnowlessClient.CONFIG.getHitEffectStyle() == HIT_BLOOD
                && BloodSpray.visible(MinecraftClient.getInstance().world);
        if (!blood && BITS.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;
        float now = AnimTime.sec();
        Vec3d cam = context.camera().getPos();
        Quaternionf rot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(rot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(rot);
        Matrix4f m = matrices.peek().getPositionMatrix();

        int argb = SnowlessClient.CONFIG.hitEffectColor;
        int col = argb & 0xFFFFFF;
        float opacity = (argb >>> 24) == 0 ? 1f : (argb >>> 24) / 255f;

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        try {
            // Свет (искры, волна, рой) — складывается с фоном
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            BufferBuilder glow = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            boolean anyGlow = false, anyFrost = false;
            for (Bit b : BITS) {
                if (b.kind == 3) { anyFrost = true; continue; }
                float t = age(now, b.born) - b.delay;
                if (t < 0f || t >= b.life) continue;
                anyGlow = true;
                switch (b.kind) {
                    case 1 -> drawWave(glow, m, b, t, cam, right, up, col, opacity);
                    case 2 -> drawSwarm(glow, m, b, t, cam, right, up, col, opacity);
                    default -> drawSpark(glow, m, b, t, cam, col, opacity);
                }
            }
            finish(glow, anyGlow);
            // Иней — обычное смешивание, чтобы белые осколки читались и на светлом фоне
            if (anyFrost || blood) {
                RenderSystem.defaultBlendFunc();
                BufferBuilder frost = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (Bit b : BITS) {
                    if (b.kind != 3) continue;
                    float t = age(now, b.born) - b.delay;
                    if (t < 0f || t >= b.life) continue;
                    drawFrost(frost, m, b, t, cam, right, up, col, opacity);
                }
                if (blood) BloodSpray.draw(frost, m, cam, right, up, context.tickCounter().getTickDelta(false),
                        SnowlessClient.CONFIG.bloodColor);
                finish(frost, true);
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void finish(BufferBuilder buf, boolean any) {
        BuiltBuffer built = buf.endNullable();
        if (built == null) return;
        if (any) BufferRenderer.drawWithGlobalProgram(built);
        else built.close();
    }

    // ---------------------------------------------------------------- 0 искры

    private static final float DRAG = 6.5f, GRAV = 9.0f;

    private static void drawSpark(BufferBuilder buf, Matrix4f m, Bit s, float t, Vec3d cam, int col, float opacity) {
        float e = (float) Math.exp(-DRAG * t), f = (1f - e) / DRAG;
        float g = GRAV * (t / DRAG - (1f - e) / (DRAG * DRAG));
        float hx = (float) (s.x0 + s.vx * f - cam.x), hy = (float) (s.y0 + s.vy * f - g - cam.y), hz = (float) (s.z0 + s.vz * f - cam.z);
        float vx = s.vx * e, vy = s.vy * e - GRAV * (1f - e) / DRAG, vz = s.vz * e;
        float tail = 0.035f;
        float life = t / s.life, a = (1f - life) * (1f - life) * opacity;
        int r = (col >> 16) & 0xFF, gg = (col >> 8) & 0xFF, b = col & 0xFF;
        streak(buf, m, hx - vx * tail, hy - vy * tail, hz - vz * tail, hx, hy, hz, s.size * 2.6f, r, gg, b, Math.round(110f * a));
        streak(buf, m, hx - vx * tail, hy - vy * tail, hz - vz * tail, hx, hy, hz, s.size, lighten(r, 0.8f), lighten(gg, 0.8f), lighten(b, 0.8f), Math.round(255f * a));
    }

    // ---------------------------------------------------------------- 1 волна

    private static void drawWave(BufferBuilder buf, Matrix4f m, Bit w, float t, Vec3d cam, Vector3f right, Vector3f up, int col, float opacity) {
        float x = (float) (w.x0 - cam.x), y = (float) (w.y0 - cam.y), z = (float) (w.z0 - cam.z);
        float u = t / w.life;
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        if (w.rad <= 0f) {
            // Вспышка: мгновенно ярко, быстро гаснет
            float a = (1f - u) * (1f - u) * opacity;
            float s = w.size * (0.6f + 0.6f * easeOut(u));
            disc(buf, m, right, up, x, y, z, s, r, g, b, Math.round(150f * a), 14);
            disc(buf, m, right, up, x, y, z, s * 0.35f, 255, 255, 255, Math.round(230f * a), 10);
            return;
        }
        // Кольцо в горизонтальной плоскости: быстро расходится, тоньше и прозрачнее к краю
        float rad = w.rad * (0.25f + 0.75f * easeOut(u));
        float a = (1f - u) * opacity;
        float half = w.size * (1f - 0.6f * u);
        ringH(buf, m, x, y, z, rad, half * 2.2f, r, g, b, Math.round(90f * a));
        ringH(buf, m, x, y, z, rad, half * 0.7f, lighten(r, 0.7f), lighten(g, 0.7f), lighten(b, 0.7f), Math.round(235f * a));
    }

    // ---------------------------------------------------------------- 2 рой

    private static void drawSwarm(BufferBuilder buf, Matrix4f m, Bit s, float t, Vec3d cam, Vector3f right, Vector3f up, int col, float opacity) {
        // Выплеск наружу, затем спираль вверх с замедлением
        float out = 1f - (float) Math.exp(-5f * t);
        float ang = s.a0 + s.spin * (t - 0.25f * t * t / s.life);
        float rad = s.rad * out * (1f + 0.25f * t);
        float x = (float) (s.x0 + MathHelper.cos(ang) * rad - cam.x);
        float y = (float) (s.y0 + s.rise * t * t * 0.9f + 0.18f * out + 0.05f * MathHelper.sin(t * 7f + s.a0) - cam.y);
        float z = (float) (s.z0 + MathHelper.sin(ang) * rad - cam.z);
        float u = t / s.life;
        float tw = 0.75f + 0.25f * MathHelper.sin(t * 11f + s.a0 * 3f);
        float a = Math.min(1f, t / 0.06f) * (1f - smooth(0.55f, 1f, u)) * tw * opacity;
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        disc(buf, m, right, up, x, y, z, s.size * 6.5f, r, g, b, Math.round(40f * a), 10);
        disc(buf, m, right, up, x, y, z, s.size * 2.4f, r, g, b, Math.round(125f * a), 10);
        disc(buf, m, right, up, x, y, z, s.size, lighten(r, 0.75f), lighten(g, 0.75f), lighten(b, 0.75f), Math.round(255f * a), 8);
    }

    // ---------------------------------------------------------------- 3 иней

    private static void drawFrost(BufferBuilder buf, Matrix4f m, Bit s, float t, Vec3d cam, Vector3f right, Vector3f up, int col, float opacity) {
        float u = t / s.life;
        int r = lighten((col >> 16) & 0xFF, 0.65f), g = lighten((col >> 8) & 0xFF, 0.65f), b = lighten(col & 0xFF, 0.65f);
        if (s.rad < 0f) {
            // Морозное облачко: расползается и тает
            float x = (float) (s.x0 - cam.x), y = (float) (s.y0 + 0.15f * u - cam.y), z = (float) (s.z0 - cam.z);
            float a = (1f - u) * (1f - u) * opacity;
            disc(buf, m, right, up, x, y, z, s.size * (0.6f + 1.2f * easeOut(u)), r, g, b, Math.round(110f * a), 16);
            return;
        }
        float drag = 4.5f, grav = 7.5f;
        float e = (float) Math.exp(-drag * t), f = (1f - e) / drag;
        float gy = grav * (t / drag - (1f - e) / (drag * drag));
        float x = (float) (s.x0 + s.vx * f - cam.x), y = (float) (s.y0 + s.vy * f - gy - cam.y), z = (float) (s.z0 + s.vz * f - cam.z);
        float spin = s.a0 + s.spin * f * drag * 0.6f;
        float a = Math.min(1f, t / 0.04f) * (1f - smooth(0.6f, 1f, u)) * opacity;
        float len = s.size * (1f - 0.35f * u);
        shard(buf, m, right, up, x, y, z, len, len * 0.32f, spin, r, g, b, Math.round(235f * a));
        disc(buf, m, right, up, x, y, z, len * 1.6f, r, g, b, Math.round(45f * a), 8);
    }

    // ================================================================ примитивы

    private static void disc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                             float x, float y, float z, float radius, int r, int g, int b, int a, int segs) {
        if (a <= 1 || radius <= 0.001f) return;
        float pc = 1f, ps = 0f;
        for (int i = 1; i <= segs; i++) {
            float ang = (float) (Math.PI * 2.0 * i / segs);
            float c = MathHelper.cos(ang), s = MathHelper.sin(ang);
            float c0 = pc * radius, s0 = ps * radius, c1 = c * radius, s1 = s * radius;
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
            pc = c; ps = s;
        }
    }

    /** Горизонтальное кольцо с мягкими краями. */
    private static void ringH(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz, float radius, float halfW,
                              int r, int g, int b, int a) {
        if (a <= 1 || radius <= 0.01f) return;
        int segs = Math.max(24, Math.min(64, Math.round(radius * 30f)));
        float ri = Math.max(0f, radius - halfW), ro = radius + halfW;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
            // внутренняя половина: прозрачно → ярко
            buf.vertex(m, cx + c0 * ri, cy, cz + s0 * ri).color(r, g, b, 0);
            buf.vertex(m, cx + c0 * radius, cy, cz + s0 * radius).color(r, g, b, a);
            buf.vertex(m, cx + c1 * radius, cy, cz + s1 * radius).color(r, g, b, a);
            buf.vertex(m, cx + c0 * ri, cy, cz + s0 * ri).color(r, g, b, 0);
            buf.vertex(m, cx + c1 * radius, cy, cz + s1 * radius).color(r, g, b, a);
            buf.vertex(m, cx + c1 * ri, cy, cz + s1 * ri).color(r, g, b, 0);
            // внешняя половина: ярко → прозрачно
            buf.vertex(m, cx + c0 * radius, cy, cz + s0 * radius).color(r, g, b, a);
            buf.vertex(m, cx + c0 * ro, cy, cz + s0 * ro).color(r, g, b, 0);
            buf.vertex(m, cx + c1 * ro, cy, cz + s1 * ro).color(r, g, b, 0);
            buf.vertex(m, cx + c0 * radius, cy, cz + s0 * radius).color(r, g, b, a);
            buf.vertex(m, cx + c1 * ro, cy, cz + s1 * ro).color(r, g, b, 0);
            buf.vertex(m, cx + c1 * radius, cy, cz + s1 * radius).color(r, g, b, a);
        }
    }

    /** Ледяной осколок: вытянутый ромб к камере, повёрнутый на angle; середина ярче концов. */
    private static void shard(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up, float x, float y, float z,
                              float len, float wid, float angle, int r, int g, int b, int a) {
        if (a <= 1) return;
        float c = MathHelper.cos(angle), s = MathHelper.sin(angle);
        float lx = (right.x * c + up.x * s) * len, ly = (right.y * c + up.y * s) * len, lz = (right.z * c + up.z * s) * len;
        float wx = (-right.x * s + up.x * c) * wid, wy = (-right.y * s + up.y * c) * wid, wz = (-right.z * s + up.z * c) * wid;
        int tip = a / 3;
        float[][] q = {{lx, ly, lz}, {wx, wy, wz}, {-lx, -ly, -lz}, {-wx, -wy, -wz}};
        for (int i = 0; i < 4; i++) {
            float[] p0 = q[i], p1 = q[(i + 1) & 3];
            buf.vertex(m, x, y, z).color(255, 255, 255, a);
            buf.vertex(m, x + p0[0], y + p0[1], z + p0[2]).color(r, g, b, (i & 1) == 0 ? tip : a / 2);
            buf.vertex(m, x + p1[0], y + p1[1], z + p1[2]).color(r, g, b, (i & 1) == 0 ? a / 2 : tip);
        }
    }

    private static void streak(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                               float halfW, int r, int g, int b, int a) {
        if (a <= 1) return;
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float sx = dy * -bz - dz * -by, sy = dz * -bx - dx * -bz, sz = dx * -by - dy * -bx;
        float l = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (l < 1e-7f) return;
        float k = halfW / l;
        sx *= k; sy *= k; sz *= k;
        buf.vertex(m, ax, ay, az).color(r, g, b, 0);
        buf.vertex(m, bx + sx, by + sy, bz + sz).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, bx - sx, by - sy, bz - sz).color(r, g, b, 0);
    }

    private static float easeOut(float x) {
        float k = 1f - MathHelper.clamp(x, 0f, 1f);
        return 1f - k * k * k;
    }

    private static float smooth(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static int lighten(int c, float k) {
        return Math.min(255, Math.round(c + (255 - c) * k));
    }
}
