package com.snowless.visual.render;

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
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Частицы в мире, написанные заново.
 *
 * Всё движение считается аналитически от реального времени (а не шагами по тикам), поэтому
 * частицы плывут идеально плавно при любом FPS. Рисуются мягкими дисками, повёрнутыми к камере:
 * яркий центр, прозрачный край — без граней и «лесенок».
 *
 *  0 Светлячки — тёплые огоньки блуждают по плавным кривым, медленно разгораются и гаснут,
 *    изредка вспыхивают. Аддитивное свечение.
 *  1 Снегопад  — мягкие хлопья с глубиной резкости: ближние крупные и размытые, дальние мелкие
 *    и чёткие; покачиваются, кружатся и тают, коснувшись блока.
 */
public final class CrystalParticleRenderer {
    private static final Random RANDOM = new Random();

    // ---------------------------------------------------------------- фоновые частицы
    private static final class Mote {
        double x0, y0, z0;          // точка рождения
        float vx, vy, vz;           // медленный дрейф, блоков/с
        float born, life;           // секунды
        float size;
        float ph1, ph2, ph3;        // фазы блуждания
        float f1, f2, f3;           // частоты блуждания
        float amp;                  // размах блуждания
        float twinkle;              // фаза мерцания
        float melt = -1f;           // снег: момент касания блока
    }

    private static final List<Mote> MOTES = new ArrayList<>();
    private static int lastStyle = -1;
    private static Object lastWorld;

    private CrystalParticleRenderer() {}

    private static boolean enabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.whiteCrystals;
    }

    // ================================================================ тик: рождение и смерть

    public static void tick(MinecraftClient client) {
        if (!enabled() || client.player == null || client.world == null) {
            MOTES.clear();
            return;
        }
        int style = SnowlessClient.CONFIG.getParticleStyle();
        if (style != lastStyle || lastWorld != client.world) {
            MOTES.clear();
            lastStyle = style;
            lastWorld = client.world;
        }
        float now = AnimTime.sec();
        double px = client.player.getX(), py = client.player.getY(), pz = client.player.getZ();
        int target = Math.round(SnowlessClient.CONFIG.getAmbientParticleCount() * SnowlessClient.perfScale());
        if (style == 1) target = Math.round(target * 1.6f); // хлопья мельче — их нужно больше

        Iterator<Mote> it = MOTES.iterator();
        while (it.hasNext()) {
            Mote m = it.next();
            float t = age(now, m.born);
            if (t >= m.life) { it.remove(); continue; }
            double x = m.x0 + m.vx * t, y = m.y0 + m.vy * t, z = m.z0 + m.vz * t;
            double dx = x - px, dz = z - pz;
            // Игрок ушёл далеко — частица исчезает (рождается новая рядом)
            if (dx * dx + dz * dz > 20 * 20 || Math.abs(y - py) > 14) { it.remove(); continue; }
            // Снег тает, коснувшись блока
            if (style == 1 && m.melt < 0f && solid(client.world, x, y, z)) m.melt = t;
        }
        // Лишние гаснут сами по жизни; не хватает — добавляем по чуть-чуть, без «вспышки» толпы
        int add = Math.min(6, target - MOTES.size());
        for (int i = 0; i < add; i++) MOTES.add(style == 1 ? newFlake(client, now) : newFirefly(client, now));
        while (MOTES.size() > target + 8) MOTES.remove(0);

    }

    private static float age(float now, float born) {
        float t = now - born;
        return t < 0f ? t + 3600f : t; // AnimTime оборачивается раз в час
    }

    private static boolean solid(ClientWorld w, double x, double y, double z) {
        BlockPos bp = BlockPos.ofFloored(x, y, z);
        return !w.getBlockState(bp).getCollisionShape(w, bp).isEmpty();
    }

    private static Mote newFirefly(MinecraftClient c, float now) {
        Mote m = new Mote();
        double a = RANDOM.nextDouble() * Math.PI * 2.0, d = 2.5 + RANDOM.nextDouble() * 10.0;
        m.x0 = c.player.getX() + Math.cos(a) * d;
        m.z0 = c.player.getZ() + Math.sin(a) * d;
        m.y0 = c.player.getY() + 0.2 + RANDOM.nextDouble() * 3.6;
        m.vx = (RANDOM.nextFloat() - 0.5f) * 0.25f;
        m.vy = (RANDOM.nextFloat() - 0.35f) * 0.10f;
        m.vz = (RANDOM.nextFloat() - 0.5f) * 0.25f;
        m.born = now;
        m.life = 7f + RANDOM.nextFloat() * 6f;
        m.size = 0.035f + RANDOM.nextFloat() * 0.03f;
        m.ph1 = RANDOM.nextFloat() * 6.283f; m.ph2 = RANDOM.nextFloat() * 6.283f; m.ph3 = RANDOM.nextFloat() * 6.283f;
        m.f1 = 0.25f + RANDOM.nextFloat() * 0.35f; m.f2 = 0.20f + RANDOM.nextFloat() * 0.30f; m.f3 = 0.30f + RANDOM.nextFloat() * 0.40f;
        m.amp = 0.35f + RANDOM.nextFloat() * 0.45f;
        m.twinkle = RANDOM.nextFloat() * 6.283f;
        return m;
    }

    private static Mote newFlake(MinecraftClient c, float now) {
        Mote m = new Mote();
        double a = RANDOM.nextDouble() * Math.PI * 2.0, d = Math.sqrt(RANDOM.nextDouble()) * 13.0;
        m.x0 = c.player.getX() + Math.cos(a) * d;
        m.z0 = c.player.getZ() + Math.sin(a) * d;
        m.y0 = c.player.getY() + 2.5 + RANDOM.nextDouble() * 6.0;
        m.vy = -(0.45f + RANDOM.nextFloat() * 0.45f);
        m.vx = 0.08f + RANDOM.nextFloat() * 0.06f;            // общий лёгкий ветер
        m.vz = 0.03f + RANDOM.nextFloat() * 0.04f;
        m.born = now;
        m.life = 9f + RANDOM.nextFloat() * 6f;
        m.size = 0.022f + RANDOM.nextFloat() * 0.03f;
        m.ph1 = RANDOM.nextFloat() * 6.283f; m.ph2 = RANDOM.nextFloat() * 6.283f;
        m.f1 = 0.5f + RANDOM.nextFloat() * 0.5f; m.f2 = 0.4f + RANDOM.nextFloat() * 0.5f;
        m.amp = 0.15f + RANDOM.nextFloat() * 0.2f;
        return m;
    }

    // ================================================================ кадр

    public static void render(WorldRenderContext context) {
        if (!enabled() || MOTES.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;
        var cfg = SnowlessClient.CONFIG;

        float now = AnimTime.sec();
        Vec3d cam = context.camera().getPos();
        Quaternionf rot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(rot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(rot);
        Vec3d look = Vec3d.fromPolar(context.camera().getPitch(), context.camera().getYaw());
        Matrix4f m = matrices.peek().getPositionMatrix();
        boolean cullBehind = cfg.frustumCulling;
        boolean cullFog = cfg.fogCulling && cfg.customFog;
        double fogCut = cfg.getFogCutoffDistance(), fogCutSq = fogCut * fogCut;

        int col = cfg.getParticleColor();
        int ca = (cfg.particleColor >>> 24) & 0xFF;
        float opacity = ca == 0 ? 1f : ca / 255f;
        int style = cfg.getParticleStyle();

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        try {
            // Светлячки и искры — свет, складываются с фоном; снег — обычное смешивание
            if (!MOTES.isEmpty()) {
                if (style == 1) RenderSystem.defaultBlendFunc();
                else RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (Mote p : MOTES) {
                    float t = age(now, p.born);
                    if (t >= p.life) continue;
                    if (style == 1) drawFlake(buf, m, p, t, cam, right, up, look, col, opacity, cullBehind, cullFog, fogCutSq);
                    else drawFirefly(buf, m, p, t, cam, right, up, look, col, opacity, cullBehind, cullFog, fogCutSq);
                }
                draw(buf);
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void draw(BufferBuilder buf) {
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    // ---------------------------------------------------------------- светлячок

    private static void drawFirefly(BufferBuilder buf, Matrix4f m, Mote p, float t, Vec3d cam, Vector3f right, Vector3f up,
                                    Vec3d look, int col, float opacity, boolean cullBehind, boolean cullFog, double fogCutSq) {
        // Блуждание: сумма медленных синусов по трём осям — плавная «живая» траектория
        float wx = p.amp * (MathHelper.sin(t * p.f1 + p.ph1) + 0.45f * MathHelper.sin(t * p.f2 * 2.1f + p.ph2));
        float wy = p.amp * 0.55f * (MathHelper.sin(t * p.f3 + p.ph3) + 0.4f * MathHelper.sin(t * p.f1 * 1.7f + p.ph1));
        float wz = p.amp * (MathHelper.sin(t * p.f2 + p.ph2 + 1.3f) + 0.45f * MathHelper.sin(t * p.f3 * 1.9f + p.ph3));
        float rx = (float) (p.x0 + p.vx * t + wx - cam.x);
        float ry = (float) (p.y0 + p.vy * t + wy - cam.y);
        float rz = (float) (p.z0 + p.vz * t + wz - cam.z);
        if (cullBehind && rx * look.x + ry * look.y + rz * look.z < -0.3) return;
        float d2 = rx * rx + ry * ry + rz * rz;
        if (cullFog && d2 > fogCutSq) return;
        float dist = (float) Math.sqrt(d2);

        // Разгорается и гаснет; мерцание медленное, изредка — короткая яркая вспышка
        float env = smooth(0f, 1.4f, t) * (1f - smooth(p.life - 1.8f, p.life, t));
        float tw = 0.5f + 0.5f * MathHelper.sin(t * 1.3f + p.twinkle);
        float flash = (float) Math.pow(Math.max(0f, MathHelper.sin(t * 0.37f + p.twinkle * 2f)), 24.0);
        float glow = env * (0.45f + 0.40f * tw + 0.6f * flash);
        // Вплотную к камере — гаснет, вдали — плавно уходит
        glow *= smooth(0.6f, 1.6f, dist) * (1f - smooth(14f, 19f, dist));
        glow *= opacity;
        if (glow <= 0.01f) return;

        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        float s = p.size * (1f + 0.35f * flash);
        // Широкий ореол, средний свет и раскалённая сердцевина
        disc(buf, m, right, up, rx, ry, rz, s * 7.0f, r, g, b, Math.round(38f * glow), 10);
        disc(buf, m, right, up, rx, ry, rz, s * 2.6f, r, g, b, Math.round(120f * glow), 10);
        disc(buf, m, right, up, rx, ry, rz, s, lighten(r, 0.75f), lighten(g, 0.75f), lighten(b, 0.75f), Math.round(255f * glow), 8);
    }

    // ---------------------------------------------------------------- снежинка

    private static void drawFlake(BufferBuilder buf, Matrix4f m, Mote p, float t, Vec3d cam, Vector3f right, Vector3f up,
                                  Vec3d look, int col, float opacity, boolean cullBehind, boolean cullFog, double fogCutSq) {
        float sway = p.amp * MathHelper.sin(t * p.f1 + p.ph1);
        float swayZ = p.amp * 0.7f * MathHelper.sin(t * p.f2 + p.ph2);
        float rx = (float) (p.x0 + p.vx * t + sway - cam.x);
        float ry = (float) (p.y0 + p.vy * t - cam.y);
        float rz = (float) (p.z0 + p.vz * t + swayZ - cam.z);
        if (cullBehind && rx * look.x + ry * look.y + rz * look.z < -0.3) return;
        float d2 = rx * rx + ry * ry + rz * rz;
        if (cullFog && d2 > fogCutSq) return;
        float dist = (float) Math.sqrt(d2);

        float env = smooth(0f, 1.2f, t) * (1f - smooth(p.life - 1.5f, p.life, t));
        if (p.melt >= 0f) env *= 1f - smooth(p.melt, p.melt + 0.5f, t); // тает за полсекунды
        // Глубина резкости: вблизи хлопья крупнее и мягче (прозрачнее), вдали — мелкие и чёткие
        float near = 1f - smooth(1.5f, 6f, dist);
        float blur = 1f + 2.2f * near;
        float a = env * opacity * (1f - smooth(15f, 20f, dist)) * smooth(0.35f, 1.0f, dist) / (0.6f + 0.4f * blur);
        if (a <= 0.01f) return;

        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        // Снег почти белый, с лёгким оттенком цвета из меню
        int sr = lighten(r, 0.7f), sg = lighten(g, 0.7f), sb = lighten(b, 0.7f);
        float s = p.size * blur;
        disc(buf, m, right, up, rx, ry, rz, s * 2.2f, sr, sg, sb, Math.round(70f * a), 10);
        disc(buf, m, right, up, rx, ry, rz, s, 255, 255, 255, Math.round(235f * a / blur), 8);
    }

    // ================================================================ примитивы

    /** Мягкий диск к камере: яркий центр → прозрачный край. */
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

    private static float smooth(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static int lighten(int c, float k) {
        return Math.min(255, Math.round(c + (255 - c) * k));
    }
}
