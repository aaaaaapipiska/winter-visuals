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
import net.minecraft.util.math.RotationAxis;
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

    private static class VoxelShard {
        double x, y, z;
        double vx, vy, vz;
        float size;
        float rotX, rotY, rotZ;
        float vRotX, vRotY;
        float maxLife;
        int shadeMode; // 0 = цвет акцента, 1 = тёмно-серый, 2 = светлый
    }

    private static class ActiveKill {
        final double x, y, z;
        final int style; // 0 = Молния, 1 = Луч света, 2 = Распад
        final long startMs;
        final long durationMs;
        final int colorRgb;
        final List<VoxelShard> shards = new ArrayList<>();

        ActiveKill(double x, double y, double z, int style, int colorRgb) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.style = style;
            this.startMs = System.currentTimeMillis();
            this.durationMs = (style == 2) ? 1650L : 1450L;
            this.colorRgb = colorRgb;

            int count = (style == 2) ? 56 : 36;
            for (int i = 0; i < count; i++) {
                VoxelShard s = new VoxelShard();
                double angle = RANDOM.nextDouble() * Math.PI * 2.0;
                double speed = (style == 2) ? (1.1 + RANDOM.nextDouble() * 2.5) : (1.2 + RANDOM.nextDouble() * 2.4);
                s.x = (RANDOM.nextDouble() - 0.5) * 0.55;
                s.y = 0.1 + RANDOM.nextDouble() * 1.75;
                s.z = (RANDOM.nextDouble() - 0.5) * 0.55;
                s.vx = Math.cos(angle) * speed;
                s.vy = (style == 2) ? (1.2 + RANDOM.nextDouble() * 2.8) : (1.0 + RANDOM.nextDouble() * 2.4);
                s.vz = Math.sin(angle) * speed;
                s.size = (style == 2) ? (0.065f + RANDOM.nextFloat() * 0.065f) : (0.055f + RANDOM.nextFloat() * 0.06f);
                s.rotX = RANDOM.nextFloat() * 6.28f;
                s.rotY = RANDOM.nextFloat() * 6.28f;
                s.rotZ = RANDOM.nextFloat() * 6.28f;
                s.vRotX = (RANDOM.nextFloat() - 0.5f) * 9.0f;
                s.vRotY = (RANDOM.nextFloat() - 0.5f) * 9.0f;
                s.maxLife = 0.65f + RANDOM.nextFloat() * 0.35f;
                s.shadeMode = i % 3;
                shards.add(s);
            }
        }
    }

    private static final Map<Integer, TrackedVictim> TRACKED = new LinkedHashMap<>();
    private static final Map<Integer, Long> TRIGGERED = new LinkedHashMap<>();
    private static final List<ActiveKill> ACTIVE = new ArrayList<>();
    private static Object lastWorldRef = null;
    private static long lastPreviewMs = 0L;

    private KillEffectRenderer() {}

    // Демонстрация выбранного эффекта прямо на игроке при открытом меню
    public static void triggerPreview(boolean force) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastPreviewMs < 1350L) return;
        lastPreviewMs = now;
        ACTIVE.removeIf(k -> now - k.startMs > 250L);
        int style = SnowlessClient.CONFIG.getKillEffectStyle();
        int col = (style == 1) ? 0xFFD25A : SnowlessClient.CONFIG.getTargetEspColor();
        ACTIVE.add(new ActiveKill(mc.player.getX(), mc.player.getY(), mc.player.getZ(), style, col));
    }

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
                    int col = (style == 1) ? 0xFFD25A : SnowlessClient.CONFIG.getTargetEspColor();
                    ACTIVE.add(new ActiveKill(tv.lastPos.x, tv.lastPos.y, tv.lastPos.z, style, col));
                }
            }
        }
        for (Integer id : toRemove) TRACKED.remove(id);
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
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            for (ActiveKill kill : ACTIVE) {
                float elapsedSec = (now - kill.startMs) / 1000.0f;
                float t = Math.max(0f, Math.min(1f, (float) (now - kill.startMs) / (float) kill.durationMs));
                if (t >= 1f) continue;

                float bx = (float) (kill.x - cam.x);
                float by = (float) (kill.y - cam.y);
                float bz = (float) (kill.z - cam.z);

                if (kill.style == 0) {
                    RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                    Matrix4f m = matrices.peek().getPositionMatrix();
                    BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                    renderMassiveLightning(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                    BuiltBuffer built = buf.endNullable();
                    if (built != null) BufferRenderer.drawWithGlobalProgram(built);
                } else if (kill.style == 1) {
                    RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                    Matrix4f m = matrices.peek().getPositionMatrix();
                    BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                    renderSunBeam(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                    BuiltBuffer built = buf.endNullable();
                    if (built != null) BufferRenderer.drawWithGlobalProgram(built);
                } else {
                    RenderSystem.defaultBlendFunc();
                    renderDisintegration(matrices, kill, bx, by, bz, t, elapsedSec);
                }
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== 0. ОГРОМНАЯ МОЛНИЯ С НЕБЕС ====================
    private static void renderMassiveLightning(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                               ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        int cr = (kill.colorRgb >> 16) & 0xFF, cg = (kill.colorRgb >> 8) & 0xFF, cb = kill.colorRgb & 0xFF;

        if (t < 0.72f) {
            float bt = t / 0.72f;
            float beamAlpha = (float) Math.pow(1.0f - bt, 1.35);
            float w = 0.85f * (1.0f - bt * 0.65f);
            float skyH = 54.0f;

            drawVerticalColumn(buf, m, bx, by, bz, skyH, w * 1.9f, w * 1.3f, cr, cg, cb, Math.round(145f * beamAlpha));
            drawVerticalColumn(buf, m, bx, by, bz, skyH, w * 0.85f, w * 0.55f, 255, 255, 255, Math.round(250f * beamAlpha));

            Random rnd = new Random((kill.startMs / 40L) + (System.currentTimeMillis() / 40L) * 23L);
            for (int f = 0; f < 3; f++) {
                Vector3f prev = new Vector3f(bx, by + skyH, bz);
                int segs = 16;
                for (int s = 1; s <= segs; s++) {
                    float st = (float) s / segs;
                    float spread = (s == segs) ? 0f : 1.05f * (1.0f - bt * 0.4f);
                    Vector3f cur = new Vector3f(
                            bx + (rnd.nextFloat() - 0.5f) * spread * 2f,
                            by + skyH * (1.0f - st),
                            bz + (rnd.nextFloat() - 0.5f) * spread * 2f
                    );
                    drawCameraBeam(buf, m, prev, cur, 0.11f * beamAlpha, cr, cg, cb, Math.round(170f * beamAlpha));
                    drawCameraBeam(buf, m, prev, cur, 0.04f * beamAlpha, 255, 255, 255, Math.round(250f * beamAlpha));
                    prev = cur;
                }
            }

            float ringR = 0.4f + bt * 3.1f;
            drawFlatRing(buf, m, bx, by + 0.06f, bz, ringR - 0.18f, ringR + 0.18f, cr, cg, cb, Math.round(185f * beamAlpha), 36);
            drawGlowDisc(buf, m, right, up, bx, by + 0.8f, bz, 2.2f * beamAlpha, 255, 255, 255, Math.round(200f * beamAlpha));
        }

        for (VoxelShard s : kill.shards) {
            float st = t / s.maxLife;
            if (st >= 1.0f) continue;
            float fade = (float) Math.pow(1.0f - st, 1.3);
            float drag = 1.0f - 0.4f * st;
            float px = bx + (float) (s.x + s.vx * sec * drag);
            float py = Math.max(by + 0.05f, by + (float) (s.y + s.vy * sec * drag - 0.7 * sec * sec));
            float pz = bz + (float) (s.z + s.vz * sec * drag);
            drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 2.6f * fade, cr, cg, cb, Math.round(150f * fade));
            drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 1.0f * fade, 255, 255, 255, Math.round(235f * fade));
        }
    }

    // ==================== 1. ЛУЧ СВЕТА С НЕБЕС ====================
    private static void renderSunBeam(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                      ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        float fade = t < 0.12f ? (t / 0.12f) : (float) Math.pow(1.0f - (t - 0.12f) / 0.88f, 1.25);
        int sunR = 255, sunG = 222, sunB = 120;
        int warmR = 255, warmG = 185, warmB = 64;

        float baseW = 0.95f + t * 0.55f;
        float topW = 0.52f;
        drawVerticalColumn(buf, m, bx, by, bz, 52.0f, baseW * 1.5f, topW * 1.4f, warmR, warmG, warmB, Math.round(90f * fade));
        drawVerticalColumn(buf, m, bx, by, bz, 52.0f, baseW * 0.78f, topW * 0.72f, sunR, sunG, sunB, Math.round(160f * fade));
        drawVerticalColumn(buf, m, bx, by, bz, 52.0f, baseW * 0.32f, topW * 0.28f, 255, 255, 240, Math.round(230f * fade));

        float haloY = by + 1.15f + t * 0.65f;
        float haloR = 0.75f + t * 0.55f;
        drawFlatRing(buf, m, bx, haloY, bz, haloR - 0.16f, haloR + 0.16f, warmR, warmG, warmB, Math.round(150f * fade), 40);
        drawFlatRing(buf, m, bx, haloY + 0.01f, bz, haloR - 0.03f, haloR + 0.03f, 255, 255, 245, Math.round(245f * fade), 40);
        drawGlowDisc(buf, m, right, up, bx, by + 0.6f, bz, 1.6f * fade, sunR, sunG, sunB, Math.round(135f * fade));

        for (VoxelShard s : kill.shards) {
            float st = t / s.maxLife;
            if (st >= 1.0f) continue;
            float sFade = (float) Math.pow(1.0f - st, 1.25);
            float px = bx + (float) (s.x + s.vx * sec * 0.5);
            float py = by + (float) (s.y * 0.5 + s.vy * sec * 1.1);
            float pz = bz + (float) (s.z + s.vz * sec * 0.5);
            drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 2.2f * sFade, warmR, warmG, warmB, Math.round(130f * sFade));
            drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 0.9f * sFade, 255, 255, 240, Math.round(225f * sFade));
        }
    }

    // ==================== 2. РАСПАД НА ВРАЩАЮЩИЕСЯ 3D-КУБИКИ (КАК НА ВИДЕО) ====================
    private static void renderDisintegration(MatrixStack matrices, ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        int cr = (kill.colorRgb >> 16) & 0xFF, cg = (kill.colorRgb >> 8) & 0xFF, cb = kill.colorRgb & 0xFF;
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        for (VoxelShard s : kill.shards) {
            float st = t / s.maxLife;
            if (st >= 1.0f) continue;
            float fade = (float) Math.pow(1.0f - st, 1.15);
            float drag = 1.0f - 0.35f * st;

            float px = bx + (float) (s.x + s.vx * sec * drag);
            float rawY = by + (float) (s.y + s.vy * sec * drag - 3.6 * sec * sec);
            float py = Math.max(by + s.size, rawY);
            float pz = bz + (float) (s.z + s.vz * sec * drag);

            int r, g, b;
            if (s.shadeMode == 0) {
                r = cr; g = cg; b = cb;
            } else if (s.shadeMode == 1) {
                r = 36; g = 42; b = 54;
            } else {
                r = Math.min(255, cr + (255 - cr) * 2 / 3);
                g = Math.min(255, cg + (255 - cg) * 2 / 3);
                b = Math.min(255, cb + (255 - cb) * 2 / 3);
            }

            matrices.push();
            matrices.translate(px, py, pz);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotation(s.rotY + s.vRotY * sec));
            matrices.multiply(RotationAxis.POSITIVE_X.rotation(s.rotX + s.vRotX * sec));
            Matrix4f m = matrices.peek().getPositionMatrix();
            drawSolidCube(buf, m, s.size * (0.45f + 0.55f * fade), r, g, b, Math.round(240f * fade));
            matrices.pop();
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void drawSolidCube(BufferBuilder buf, Matrix4f m, float s, int r, int g, int b, int a) {
        if (a <= 1 || s <= 0.002f) return;
        int tr = Math.min(255, Math.round(r * 1.25f)), tg = Math.min(255, Math.round(g * 1.25f)), tb = Math.min(255, Math.round(b * 1.25f));
        int br = Math.round(r * 0.65f), bg = Math.round(g * 0.65f), bb = Math.round(b * 0.65f);
        quad(buf, m, -s, s, -s, -s, s, s, s, s, s, s, s, -s, tr, tg, tb, a);
        quad(buf, m, -s, -s, -s, s, -s, -s, s, -s, s, -s, -s, s, br, bg, bb, a);
        quad(buf, m, -s, -s, s, s, -s, s, s, s, s, -s, s, s, r, g, b, a);
        quad(buf, m, -s, -s, -s, -s, s, -s, s, s, -s, s, -s, -s, r, g, b, a);
        quad(buf, m, s, -s, -s, s, s, -s, s, s, s, s, -s, s, br, bg, bb, a);
        quad(buf, m, -s, -s, -s, -s, -s, s, -s, s, s, -s, s, -s, br, bg, bb, a);
    }

    private static void quad(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, bx, by, bz).color(r, g, b, a); buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, cx, cy, cz).color(r, g, b, a); buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }

    private static void drawVerticalColumn(BufferBuilder buf, Matrix4f m, float bx, float by, float bz, float height, float botR, float topR, int r, int g, int b, int alpha) {
        if (alpha <= 1) return;
        int segs = 16;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.vertex(m, bx + c0 * botR, by, bz + s0 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * botR, by, bz + s1 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * topR, by + height, bz + s1 * topR).color(r, g, b, alpha / 4);
            buf.vertex(m, bx + c0 * botR, by, bz + s0 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * topR, by + height, bz + s1 * topR).color(r, g, b, alpha / 4);
            buf.vertex(m, bx + c0 * topR, by + height, bz + s0 * topR).color(r, g, b, alpha / 4);
        }
    }

    private static void drawCameraBeam(BufferBuilder buf, Matrix4f m, Vector3f p1, Vector3f p2, float halfW, int r, int g, int b, int a) {
        if (a <= 1 || halfW <= 0.001f) return;
        Vector3f tangent = new Vector3f(p2).sub(p1);
        if (tangent.lengthSquared() < 1e-6f) return;
        tangent.normalize();
        Vector3f mid = new Vector3f(p1).add(p2).mul(0.5f);
        Vector3f view = new Vector3f(-mid.x, -mid.y, -mid.z);
        if (view.lengthSquared() < 1e-6f) view.set(0f, 0f, 1f); else view.normalize();
        Vector3f side = new Vector3f(tangent).cross(view);
        if (side.lengthSquared() < 1e-6f) side.set(1f, 0f, 0f); else side.normalize();
        side.mul(halfW);
        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p1.x - side.x, p1.y - side.y, p1.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x + side.x, p2.y + side.y, p2.z + side.z).color(r, g, b, a);
    }

    private static void drawFlatRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz, float rIn, float rOut, int r, int g, int b, int a, int segs) {
        if (a <= 1 || rOut <= 0.01f) return;
        rIn = Math.max(0.01f, rIn);
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rOut, cy, cz + s0 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rIn, cy, cz + s1 * rIn).color(r, g, b, a);
        }
    }

    private static void drawGlowDisc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up, float x, float y, float z, float radius, int r, int g, int b, int centerAlpha) {
        if (centerAlpha <= 1 || radius <= 0.005f) return;
        int segs = 10;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;
            buf.vertex(m, x, y, z).color(r, g, b, centerAlpha);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
        }
    }
}