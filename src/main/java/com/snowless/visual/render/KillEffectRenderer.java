package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.TargetTracker;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class KillEffectRenderer {
    private static final long TRACK_MS = 4500L;
    private static final long COOLDOWN_MS = 3500L;
    private static final Random RANDOM = new Random();

    private static class TrackedVictim {
        LivingEntity entity;
        Vec3d lastPos;
        long lastHitMs;
    }

    private static class Spark {
        double x, y, z;
        double vx, vy, vz;
        float size;
        float maxLife;
    }

    private static class ActiveKill {
        final double x, y, z;
        final int style; // 0 = Молния, 1 = Солнце
        final long startMs;
        final long durationMs;
        final int colorRgb;
        final List<Spark> sparks = new ArrayList<>();

        ActiveKill(double x, double y, double z, int style, int colorRgb) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.style = style;
            this.startMs = System.currentTimeMillis();
            this.durationMs = (style == 0) ? 1350L : 1550L;
            this.colorRgb = colorRgb;

            int count = (style == 0) ? 34 : 26;
            for (int i = 0; i < count; i++) {
                Spark s = new Spark();
                double angle = RANDOM.nextDouble() * Math.PI * 2.0;
                double speed = (style == 0) ? (1.4 + RANDOM.nextDouble() * 2.6) : (0.5 + RANDOM.nextDouble() * 1.4);
                s.x = (RANDOM.nextDouble() - 0.5) * 0.45;
                s.y = RANDOM.nextDouble() * 1.4;
                s.z = (RANDOM.nextDouble() - 0.5) * 0.45;
                s.vx = Math.cos(angle) * speed;
                s.vy = (style == 0) ? (0.8 + RANDOM.nextDouble() * 2.6) : (1.1 + RANDOM.nextDouble() * 1.8);
                s.vz = Math.sin(angle) * speed;
                s.size = 0.06f + RANDOM.nextFloat() * 0.07f;
                s.maxLife = 0.65f + RANDOM.nextFloat() * 0.35f;
                sparks.add(s);
            }
        }
    }

    private static final Map<Integer, TrackedVictim> TRACKED = new LinkedHashMap<>();
    private static final Map<Integer, Long> TRIGGERED = new LinkedHashMap<>();
    private static final List<ActiveKill> ACTIVE = new ArrayList<>();
    private static Object lastWorldRef = null;

    private KillEffectRenderer() {}

    public static void onAttack(LivingEntity target) {
        if (target == null) return;
        long now = System.currentTimeMillis();
        TrackedVictim tv = TRACKED.computeIfAbsent(target.getId(), k -> new TrackedVictim());
        tv.entity = target;
        tv.lastPos = target.getPos();
        tv.lastHitMs = now;
    }

    public static void tick(MinecraftClient client) {
        if (client.world == null || client.player == null) {
            TRACKED.clear();
            TRIGGERED.clear();
            ACTIVE.clear();
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            TRACKED.clear();
            TRIGGERED.clear();
            ACTIVE.clear();
        }

        long now = System.currentTimeMillis();

        // Также отслеживаем текущую цель из TargetTracker
        LivingEntity curTarget = TargetTracker.getTarget();
        if (curTarget != null && curTarget != client.player) {
            TrackedVictim tv = TRACKED.computeIfAbsent(curTarget.getId(), k -> new TrackedVictim());
            tv.entity = curTarget;
            tv.lastPos = curTarget.getPos();
            tv.lastHitMs = now;
        }

        TRIGGERED.entrySet().removeIf(e -> now - e.getValue() > COOLDOWN_MS);
        ACTIVE.removeIf(k -> now - k.startMs >= k.durationMs);

        List<Integer> toRemove = new ArrayList<>();
        for (Map.Entry<Integer, TrackedVictim> entry : TRACKED.entrySet()) {
            int id = entry.getKey();
            TrackedVictim tv = entry.getValue();

            if (now - tv.lastHitMs > TRACK_MS) {
                toRemove.add(id);
                continue;
            }

            Entity worldEnt = client.world.getEntityById(id);
            LivingEntity live = (worldEnt instanceof LivingEntity le) ? le : tv.entity;
            if (live != null && !live.isRemoved()) {
                tv.lastPos = live.getPos();
            }

            boolean died = (live != null) && (live.isDead() || live.getHealth() <= 0.0f || live.deathTime > 0);
            if (died && !TRIGGERED.containsKey(id)) {
                TRIGGERED.put(id, now);
                toRemove.add(id);
                if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.killEffect) {
                    int style = SnowlessClient.CONFIG.getKillEffectStyle();
                    int col = (style == 0) ? SnowlessClient.CONFIG.getTargetEspColor() : 0xFFD25A;
                    ACTIVE.add(new ActiveKill(tv.lastPos.x, tv.lastPos.y, tv.lastPos.z, style, col));
                }
            }
        }
        for (Integer id : toRemove) {
            TRACKED.remove(id);
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.killEffect || ACTIVE.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);

        long now = System.currentTimeMillis();

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            for (ActiveKill kill : ACTIVE) {
                float elapsedSec = (now - kill.startMs) / 1000.0f;
                float t = Math.max(0f, Math.min(1f, (float) (now - kill.startMs) / (float) kill.durationMs));
                if (t >= 1f) continue;

                float bx = (float) (kill.x - cam.x);
                float by = (float) (kill.y - cam.y);
                float bz = (float) (kill.z - cam.z);

                if (kill.style == 0) {
                    renderLightningKill(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                } else {
                    renderSunHaloKill(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                }
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== 0. ЭФФЕКТ УБИЙСТВА «МОЛНИЯ» ====================
    private static void renderLightningKill(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                            ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        int cr = (kill.colorRgb >> 16) & 0xFF;
        int cg = (kill.colorRgb >> 8) & 0xFF;
        int cb = kill.colorRgb & 0xFF;

        // 1. Резкий энергетический луч с небес (резко бьёт и быстро схлопывается за 0.65 длительности)
        if (t < 0.68f) {
            float bt = t / 0.68f;
            float beamAlpha = (float) Math.pow(1.0f - bt, 1.45);
            float beamWidth = 0.55f * (1.0f - bt * 0.72f);
            float skyH = 38.0f;

            drawVerticalColumn(buf, m, bx, by, bz, skyH, beamWidth * 1.65f, beamWidth * 1.15f,
                    cr, cg, cb, Math.round(130f * beamAlpha));
            drawVerticalColumn(buf, m, bx, by, bz, skyH, beamWidth * 0.68f, beamWidth * 0.45f,
                    255, 255, 255, Math.round(240f * beamAlpha));

            // Две ломаные молнии, обвивающие столб энергии
            Random boltRnd = new Random((kill.startMs / 45L) + (System.currentTimeMillis() / 45L) * 19L);
            for (int f = 0; f < 2; f++) {
                Vector3f prev = new Vector3f(bx, by + skyH, bz);
                int segs = 14;
                for (int s = 1; s <= segs; s++) {
                    float st = (float) s / (float) segs;
                    float spread = (s == segs) ? 0f : (0.75f * (1.0f - bt * 0.5f));
                    Vector3f cur = new Vector3f(
                            bx + (boltRnd.nextFloat() - 0.5f) * spread * 2f,
                            by + skyH * (1.0f - st),
                            bz + (boltRnd.nextFloat() - 0.5f) * spread * 2f
                    );
                    drawCameraBeam(buf, m, prev, cur, 0.085f * beamAlpha, cr, cg, cb, Math.round(160f * beamAlpha));
                    drawCameraBeam(buf, m, prev, cur, 0.032f * beamAlpha, 255, 255, 255, Math.round(245f * beamAlpha));
                    prev = cur;
                }
            }

            // Вспышка и ударная волна на земле
            float ringR = 0.35f + bt * 2.4f;
            drawFlatRing(buf, m, bx, by + 0.06f, bz, ringR - 0.14f, ringR + 0.14f, cr, cg, cb, Math.round(170f * beamAlpha), 36);
            drawGlowDisc(buf, m, right, up, bx, by + 0.7f, bz, 1.8f * beamAlpha, 255, 255, 255, Math.round(180f * beamAlpha));
        }

        // 2. Разлетающиеся и исчезающие энергетические частицы на месте гибели
        for (Spark s : kill.sparks) {
            float st = t / s.maxLife;
            if (st >= 1.0f) continue;
            float fade = (float) Math.pow(1.0f - st, 1.35);
            float drag = 1.0f - 0.42f * st;
            float px = bx + (float) (s.x + s.vx * sec * drag);
            float py = by + (float) (s.y + s.vy * sec * drag - 0.65 * sec * sec);
            if (py < by + 0.05f) py = by + 0.05f;
            float pz = bz + (float) (s.z + s.vz * sec * drag);

            float sz = s.size * (0.4f + 0.6f * fade);
            drawGlowDisc(buf, m, right, up, px, py, pz, sz * 2.5f, cr, cg, cb, Math.round(145f * fade));
            drawGlowDisc(buf, m, right, up, px, py, pz, sz * 1.0f, 255, 255, 255, Math.round(230f * fade));
        }
    }

    // ==================== 1. ЭФФЕКТ УБИЙСТВА «СОЛНЦЕ» (ЛУЧ + НИМБ) ====================
    private static void renderSunHaloKill(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                          ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        float fade = t < 0.12f ? (t / 0.12f) : (float) Math.pow(1.0f - (t - 0.12f) / 0.88f, 1.25);

        int sunR = 255, sunG = 216, sunB = 112;
        int warmR = 255, warmG = 185, warmB = 64;

        // 1. Резкий столб солнечного света с небес (слегка расширяется книзу)
        float beamFade = t < 0.78f ? (t < 0.08f ? t / 0.08f : (float) Math.pow(1.0f - (t - 0.08f) / 0.70f, 1.3)) : 0f;
        if (beamFade > 0.01f) {
            float baseW = 0.72f + t * 0.45f;
            float topW = 0.42f;
            drawVerticalColumn(buf, m, bx, by, bz, 36.0f, baseW * 1.45f, topW * 1.35f,
                    warmR, warmG, warmB, Math.round(82f * beamFade));
            drawVerticalColumn(buf, m, bx, by, bz, 36.0f, baseW * 0.72f, topW * 0.68f,
                    sunR, sunG, sunB, Math.round(145f * beamFade));
            drawVerticalColumn(buf, m, bx, by, bz, 36.0f, baseW * 0.28f, topW * 0.24f,
                    255, 252, 235, Math.round(215f * beamFade));
        }

        // 2. Круглое сияющее свечение в форме нимба над местом гибели
        float haloY = by + 1.15f + t * 0.55f;
        float haloR = 0.68f + t * 0.48f;
        drawFlatRing(buf, m, bx, haloY, bz, haloR - 0.16f, haloR + 0.16f, warmR, warmG, warmB, Math.round(135f * fade), 44);
        drawFlatRing(buf, m, bx, haloY + 0.008f, bz, haloR - 0.06f, haloR + 0.06f, sunR, sunG, sunB, Math.round(215f * fade), 44);
        drawFlatRing(buf, m, bx, haloY + 0.014f, bz, haloR - 0.022f, haloR + 0.022f, 255, 255, 245, Math.round(250f * fade), 44);

        // Второе тонкое солнечное кольцо у самой земли
        float groundR = 0.55f + t * 1.15f;
        drawFlatRing(buf, m, bx, by + 0.06f, bz, groundR - 0.08f, groundR + 0.08f, sunR, sunG, sunB, Math.round(125f * fade), 36);

        // Центральный тёплый ореол
        drawGlowDisc(buf, m, right, up, bx, haloY, bz, 1.15f * (0.7f + 0.3f * fade), warmR, warmG, warmB, Math.round(115f * fade));
        drawGlowDisc(buf, m, right, up, bx, by + 0.55f, bz, 1.35f * fade, sunR, sunG, sunB, Math.round(120f * fade));

        // 3. Восходящие золотые пылинки света
        for (Spark s : kill.sparks) {
            float st = t / s.maxLife;
            if (st >= 1.0f) continue;
            float sFade = (float) Math.pow(1.0f - st, 1.25);
            float px = bx + (float) (s.x + s.vx * sec * 0.55);
            float py = by + (float) (s.y * 0.6 + s.vy * sec * 0.95);
            float pz = bz + (float) (s.z + s.vz * sec * 0.55);

            float sz = s.size * (0.5f + 0.5f * sFade);
            drawGlowDisc(buf, m, right, up, px, py, pz, sz * 2.2f, warmR, warmG, warmB, Math.round(125f * sFade));
            drawGlowDisc(buf, m, right, up, px, py, pz, sz * 0.9f, 255, 255, 240, Math.round(220f * sFade));
        }
    }

    private static void drawVerticalColumn(BufferBuilder buf, Matrix4f m, float bx, float by, float bz,
                                           float height, float botR, float topR,
                                           int r, int g, int b, int alpha) {
        if (alpha <= 1) return;
        int segs = 16;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            buf.vertex(m, bx + c0 * botR, by, bz + s0 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * botR, by, bz + s1 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * topR, by + height, bz + s1 * topR).color(r, g, b, alpha / 4);

            buf.vertex(m, bx + c0 * botR, by, bz + s0 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * topR, by + height, bz + s1 * topR).color(r, g, b, alpha / 4);
            buf.vertex(m, bx + c0 * topR, by + height, bz + s0 * topR).color(r, g, b, alpha / 4);
        }
    }

    private static void drawCameraBeam(BufferBuilder buf, Matrix4f m, Vector3f p1, Vector3f p2,
                                       float halfW, int r, int g, int b, int a) {
        if (a <= 1 || halfW <= 0.001f) return;
        Vector3f tangent = new Vector3f(p2).sub(p1);
        if (tangent.lengthSquared() < 1e-6f) return;
        tangent.normalize();

        Vector3f mid = new Vector3f(p1).add(p2).mul(0.5f);
        Vector3f view = new Vector3f(-mid.x, -mid.y, -mid.z);
        if (view.lengthSquared() < 1e-6f) view.set(0f, 0f, 1f);
        else view.normalize();

        Vector3f side = new Vector3f(tangent).cross(view);
        if (side.lengthSquared() < 1e-6f) side.set(1f, 0f, 0f);
        else side.normalize();
        side.mul(halfW);

        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p1.x - side.x, p1.y - side.y, p1.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);

        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x + side.x, p2.y + side.y, p2.z + side.z).color(r, g, b, a);
    }

    private static void drawFlatRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                     float rIn, float rOut, int r, int g, int b, int a, int segs) {
        if (a <= 1 || rOut <= 0.01f) return;
        rIn = Math.max(0.01f, rIn);
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rOut, cy, cz + s0 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);

            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rIn, cy, cz + s1 * rIn).color(r, g, b, a);
        }
    }

    private static void drawGlowDisc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                     float x, float y, float z, float radius,
                                     int r, int g, int b, int centerAlpha) {
        if (centerAlpha <= 1 || radius <= 0.005f) return;
        int segs = 12;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);

            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;

            buf.vertex(m, x, y, z).color(r, g, b, centerAlpha);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
        }
    }
}