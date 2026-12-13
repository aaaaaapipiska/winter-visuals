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
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Random;

public final class TargetEspRenderer {
    private static LivingEntity fadeTarget = null;
    private static float alphaAnim = 0f;
    private static long lastNanos = System.nanoTime();
    private static long previewUntilMs = 0L;

    private TargetEspRenderer() {}

    /** Предпросмотр из меню: показать текущий стиль ESP на своём игроке */
    public static void previewCurrent(long ms) {
        previewUntilMs = System.currentTimeMillis() + ms;
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.targetEsp) {
            alphaAnim = 0f;
            fadeTarget = null;
            return;
        }

        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, (nowNanos - lastNanos) / 1_000_000_000f);
        lastNanos = nowNanos;

        LivingEntity active = TargetTracker.getEspTarget();
        // Предпросмотр: ESP показывается на самом игроке, пока не истечёт таймер
        if (System.currentTimeMillis() < previewUntilMs) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null && mc.player != null && !mc.player.isRemoved()) active = mc.player;
        }
        if (active != null && active.isAlive() && !active.isRemoved()) {
            fadeTarget = active;
            alphaAnim = Math.min(1f, alphaAnim + dt * 10.0f);
        } else {
            alphaAnim = Math.max(0f, alphaAnim - dt * 6.0f);
            if (alphaAnim <= 0.01f) {
                fadeTarget = null;
                return;
            }
        }

        if (fadeTarget == null || fadeTarget.isRemoved()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);

        float feetX = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevX, fadeTarget.getX()) - cam.x);
        float feetY = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevY, fadeTarget.getY()) - cam.y);
        float feetZ = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevZ, fadeTarget.getZ()) - cam.z);

        float entH = Math.max(1.2f, fadeTarget.getHeight());
        float cx = feetX;
        float cy = feetY + entH * 0.52f;
        float cz = feetZ;
        float radius = Math.max(0.62f, fadeTarget.getWidth() * 0.94f);

        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;
        int col = SnowlessClient.CONFIG.getTargetEspColor();
        int cr = (col >> 16) & 0xFF;
        int cg = (col >> 8) & 0xFF;
        int cb = col & 0xFF;
        // Прозрачность ESP из редактора цвета в меню
        float effAlpha = alphaAnim * (((SnowlessClient.CONFIG.targetEspColor >>> 24) & 0xFF) / 255f);

        int style = SnowlessClient.CONFIG.getTargetEspStyle();

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();

            if (style == 4) {
                // 4: Скруглённые неоновые уголки поверх модели цели (как на видео)
                renderVideoStyleCorners(m, camRight, camUp, cx, cy, cz, radius, timeSec, fadeTarget.hurtTime, cr, cg, cb, effAlpha);
            } else {
                RenderSystem.enableDepthTest();
                RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);

                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                if (style == 0) {
                    renderDualSpheres(buf, m, camRight, camUp, cx, cy, cz, radius, timeSec, cr, cg, cb, effAlpha);
                } else if (style == 1) {
                    renderLightningAura(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, effAlpha);
                } else if (style == 2) {
                    renderPointingCrystals(buf, m, cx, cy, cz, radius, timeSec, cr, cg, cb, effAlpha);
                } else if (style == 3) {
                    renderStarAndAsh(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, effAlpha);
                } else {
                    renderVoidVortex(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, effAlpha);
                }
                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            }
        } finally {
            RenderSystem.enableDepthTest();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== 0. ДВЕ СФЕРЫ ====================
    private static void renderDualSpheres(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                          float cx, float cy, float cz, float radius, float timeSec,
                                          int cr, int cg, int cb, float alpha) {
        float theta = timeSec * 4.2f;
        float precess = timeSec * 0.85f;
        float tiltA = (float) Math.toRadians(44.0);
        float tiltB = (float) Math.toRadians(-44.0);
        float rollA = (float) Math.toRadians(18.0);
        float rollB = (float) Math.toRadians(-18.0);

        drawGhostComet(buf, m, right, up, cx, cy, cz, radius, theta, tiltA, rollA, precess, cr, cg, cb, alpha);
        drawGhostComet(buf, m, right, up, cx, cy, cz, radius, theta + (float) Math.PI, tiltB, rollB, precess + 0.6f, cr, cg, cb, alpha);
    }

    private static void drawGhostComet(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                       float cx, float cy, float cz, float orbitR,
                                       float headAngle, float tiltX, float tiltZ, float precess,
                                       int cr, int cg, int cb, float alphaMult) {
        int samples = 24;
        float step = 0.095f;
        for (int i = samples - 1; i >= 0; i--) {
            float progress = 1.0f - (float) i / (float) (samples - 1);
            float a = headAngle - i * step;
            Vector3f p = orbitPoint(cx, cy, cz, orbitR, a, tiltX, tiltZ, precess);

            float glowR = (0.07f + 0.25f * progress) * (0.85f + 0.15f * alphaMult);
            int glowA = Math.round(92f * progress * progress * alphaMult);
            drawGlowDisc(buf, m, right, up, p.x, p.y, p.z, glowR, cr, cg, cb, glowA);

            if (progress > 0.2f) {
                float coreT = (progress - 0.2f) / 0.8f;
                float coreR = 0.03f + 0.12f * coreT;
                int coreA = Math.round(145f * coreT * coreT * alphaMult);
                int wr = Math.min(255, cr + (255 - cr) * 3 / 4);
                int wg = Math.min(255, cg + (255 - cg) * 3 / 4);
                int wb = Math.min(255, cb + (255 - cb) * 3 / 4);
                drawGlowDisc(buf, m, right, up, p.x, p.y, p.z, coreR, wr, wg, wb, coreA);
            }
        }
        Vector3f head = orbitPoint(cx, cy, cz, orbitR, headAngle, tiltX, tiltZ, precess);
        drawGlowDisc(buf, m, right, up, head.x, head.y, head.z, 0.34f, cr, cg, cb, Math.round(135f * alphaMult));
        drawGlowDisc(buf, m, right, up, head.x, head.y, head.z, 0.16f, 255, 255, 255, Math.round(235f * alphaMult));
    }

    // ==================== 1. МЯГКИЕ МОЛНИИ (плавные текучие дуги вместо рваных зигзагов) ====================
    private static void renderLightningAura(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                            float fx, float fy, float fz, float h, float radius, float timeSec,
                                            int cr, int cg, int cb, float alpha) {
        int boltCount = 4;
        int steps = 16;
        float wrapR = radius * 0.92f;

        for (int b = 0; b < boltCount; b++) {
            float baseAngle = timeSec * 1.4f + (float) (b * Math.PI * 2.0 / boltCount);
            float dir = (b % 2 == 0) ? 1f : -1f;
            float phase = b * 1.7f;
            float twist = (float) Math.PI * (0.9f + 0.25f * (float) Math.sin(phase));
            float yStart = fy + 0.10f;
            float yEnd = fy + h - 0.06f;

            // Мягкая двойная волна вместо резкого рандома: дуги плавные и текучие
            Vector3f prev = null;
            Vector3f wispPrev = null;
            for (int s = 0; s <= steps; s++) {
                float t = (float) s / steps;
                float a = baseAngle + t * dir * twist;
                float envelope = (float) Math.sin(t * Math.PI); // сходится к концам дуги
                float smoothJitter = (float) Math.sin(t * 5.5f + timeSec * 2.2f + phase) * 0.10f
                        + (float) Math.sin(t * 11.0f - timeSec * 1.4f + phase * 2.0f) * 0.045f;
                float curR = wrapR + smoothJitter * envelope;

                Vector3f cur = new Vector3f(
                        fx + (float) Math.cos(a) * curR,
                        yStart + (yEnd - yStart) * t,
                        fz + (float) Math.sin(a) * curR
                );

                if (prev != null) {
                    // Трёхслойный мягкий луч: широкий ореол -> тело -> тонкое яркое ядро
                    drawBeamSegment(buf, m, prev, cur, 0.075f, cr, cg, cb, Math.round(55f * alpha));
                    drawBeamSegment(buf, m, prev, cur, 0.036f, cr, cg, cb, Math.round(115f * alpha));
                    drawBeamSegment(buf, m, prev, cur, 0.013f, 255, 255, 255, Math.round(195f * alpha));
                }
                prev = cur;

                // Тонкая дуга-искрытка, плавно обвивающая основную
                if (s >= 2 && s <= steps - 2) {
                    float wa = a + dir * 0.5f + (float) Math.sin(t * 7.0f + timeSec * 3.0f + phase) * 0.35f;
                    float wr = wrapR * (0.82f + 0.10f * (float) Math.sin(t * 9.0f - timeSec * 2.4f));
                    Vector3f wCur = new Vector3f(
                            fx + (float) Math.cos(wa) * wr,
                            yStart + (yEnd - yStart) * t + envelope * 0.10f,
                            fz + (float) Math.sin(wa) * wr
                    );
                    if (wispPrev != null) {
                        int wA = Math.round(70f * alpha * envelope);
                        drawBeamSegment(buf, m, wispPrev, wCur, 0.020f, cr, cg, cb, wA);
                        drawBeamSegment(buf, m, wispPrev, wCur, 0.007f, 255, 255, 255, Math.round(140f * alpha * envelope));
                    }
                    wispPrev = wCur;
                }
            }
        }

        // Мягкие светлые искры с плавным мерцанием вместо резких точек
        for (int i = 0; i < 6; i++) {
            float a = timeSec * 1.8f + (float) (i * Math.PI * 2.0 / 6.0);
            float sy = fy + 0.2f + (float) (0.5 + 0.5 * Math.sin(timeSec * 2.6f + i * 2.1f)) * (h - 0.4f);
            float sr = wrapR * (0.88f + 0.10f * (float) Math.sin(timeSec * 3.1f + i));
            float sx = fx + (float) Math.cos(a) * sr;
            float sz = fz + (float) Math.sin(a) * sr;
            float tw = 0.6f + 0.4f * (float) Math.sin(timeSec * 4.0f + i * 1.7f);
            drawGlowDisc(buf, m, right, up, sx, sy, sz, 0.15f, cr, cg, cb, Math.round(105f * tw * alpha));
            drawGlowDisc(buf, m, right, up, sx, sy, sz, 0.055f, 255, 255, 255, Math.round(200f * tw * alpha));
        }
    }

    // ==================== 2. КРИСТАЛЛЫ ОСТРЫМ КОНЦОМ К ИГРОКУ ====================
    private static void renderPointingCrystals(BufferBuilder buf, Matrix4f m,
                                               float cx, float cy, float cz, float radius, float timeSec,
                                               int cr, int cg, int cb, float alpha) {
        float orbitR = radius + 0.34f;
        Vector3f center = new Vector3f(cx, cy, cz);

        int horizCount = 4;
        float horizAngle = timeSec * 2.2f;
        for (int i = 0; i < horizCount; i++) {
            float a = horizAngle + (float) (i * Math.PI * 2.0 / horizCount);
            float bob = (float) Math.sin(timeSec * 3.5f + i * 1.57f) * 0.09f;
            Vector3f pos = new Vector3f(
                    cx + (float) Math.cos(a) * orbitR,
                    cy + bob,
                    cz + (float) Math.sin(a) * orbitR
            );
            drawPointedCrystal(buf, m, pos, center, 0.24f, 0.11f, 0.075f, cr, cg, cb, alpha);
        }

        int diagCount = 4;
        float diagAngle = -timeSec * 2.65f;
        float tilt = (float) Math.toRadians(42.0);
        float precess = timeSec * 0.7f;
        for (int i = 0; i < diagCount; i++) {
            float a = diagAngle + (float) (i * Math.PI * 2.0 / diagCount);
            Vector3f pos = orbitPoint(cx, cy, cz, orbitR + 0.06f, a, tilt, 0f, precess);
            drawPointedCrystal(buf, m, pos, center, 0.22f, 0.10f, 0.068f, cr, cg, cb, alpha);
        }
    }

    private static void drawPointedCrystal(BufferBuilder buf, Matrix4f m, Vector3f pos, Vector3f targetCenter,
                                           float tipLen, float tailLen, float halfWidth,
                                           int cr, int cg, int cb, float alpha) {
        Vector3f dir = new Vector3f(targetCenter).sub(pos);
        if (dir.lengthSquared() < 1e-6f) return;
        dir.normalize();

        Vector3f refUp = Math.abs(dir.y) > 0.92f ? new Vector3f(1f, 0f, 0f) : new Vector3f(0f, 1f, 0f);
        Vector3f u = new Vector3f(dir).cross(refUp).normalize();
        Vector3f v = new Vector3f(dir).cross(u).normalize();

        drawCrystalMesh(buf, m, pos, dir, u, v, tipLen * 1.28f, tailLen * 1.25f, halfWidth * 1.45f,
                cr, cg, cb, Math.round(78f * alpha));
        drawCrystalMesh(buf, m, pos, dir, u, v, tipLen, tailLen, halfWidth,
                cr, cg, cb, Math.round(215f * alpha));
        drawCrystalMesh(buf, m, pos, dir, u, v, tipLen * 0.72f, tailLen * 0.65f, halfWidth * 0.55f,
                255, 255, 255, Math.round(235f * alpha));
    }

    private static void drawCrystalMesh(BufferBuilder buf, Matrix4f m, Vector3f pos,
                                        Vector3f dir, Vector3f u, Vector3f v,
                                        float tipLen, float tailLen, float w,
                                        int r, int g, int b, int a) {
        if (a <= 1) return;
        Vector3f tip = new Vector3f(pos).fma(tipLen, dir);
        Vector3f tail = new Vector3f(pos).fma(-tailLen, dir);

        Vector3f[] ring = {
                new Vector3f(pos).fma(w, u),
                new Vector3f(pos).fma(w, v),
                new Vector3f(pos).fma(-w, u),
                new Vector3f(pos).fma(-w, v)
        };

        for (int i = 0; i < 4; i++) {
            Vector3f p1 = ring[i];
            Vector3f p2 = ring[(i + 1) & 3];
            float shade = (i % 2 == 0) ? 1.0f : 0.76f;
            int sr = Math.round(r * shade);
            int sg = Math.round(g * shade);
            int sb = Math.round(b * shade);

            buf.vertex(m, tip.x, tip.y, tip.z).color(255, 255, 255, a);
            buf.vertex(m, p1.x, p1.y, p1.z).color(sr, sg, sb, a);
            buf.vertex(m, p2.x, p2.y, p2.z).color(sr, sg, sb, a);

            buf.vertex(m, tail.x, tail.y, tail.z).color(sr / 2, sg / 2, sb / 2, a / 2);
            buf.vertex(m, p2.x, p2.y, p2.z).color(sr, sg, sb, a);
            buf.vertex(m, p1.x, p1.y, p1.z).color(sr, sg, sb, a);
        }
    }

    // ==================== 3. КРУГ СО ЗВЕЗДОЙ + СПИРАЛЬ ПЕПЛА ====================
    private static void renderStarAndAsh(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                         float fx, float fy, float fz, float h, float radius, float timeSec,
                                         int cr, int cg, int cb, float alpha) {
        float y = fy + 0.04f;
        float ringR = radius + 0.28f;
        float rot = timeSec * 1.15f;

        drawFlatRing(buf, m, fx, y, fz, ringR - 0.055f, ringR + 0.055f, cr, cg, cb, Math.round(145f * alpha), 40);
        drawFlatRing(buf, m, fx, y + 0.004f, fz, ringR - 0.016f, ringR + 0.016f, 255, 255, 255, Math.round(225f * alpha), 40);
        drawFlatRing(buf, m, fx, y, fz, ringR * 0.84f, ringR * 0.88f, cr, cg, cb, Math.round(95f * alpha), 32);

        Vector3f[] starPts = new Vector3f[5];
        float starR = ringR * 0.94f;
        for (int i = 0; i < 5; i++) {
            float a = rot + (float) (i * 2.0 * Math.PI / 5.0);
            starPts[i] = new Vector3f(fx + (float) Math.cos(a) * starR, y + 0.008f, fz + (float) Math.sin(a) * starR);
        }
        for (int i = 0; i < 5; i++) {
            Vector3f a = starPts[i];
            Vector3f b = starPts[(i + 2) % 5];
            drawFlatRibbonLine(buf, m, a, b, 0.048f, cr, cg, cb, Math.round(145f * alpha));
            drawFlatRibbonLine(buf, m, a, b, 0.015f, 255, 255, 255, Math.round(230f * alpha));
        }

        int ashCount = 34;
        for (int i = 0; i < ashCount; i++) {
            float seed = i * 1.6180339f;
            float speed = 0.38f + (i % 5) * 0.07f;
            float progress = (timeSec * speed + seed) % 1.0f;

            float spiralAngle = rot * 1.4f + progress * 6.8f + (float) (i * Math.PI * 2.0 / 6.0);
            float curR = ringR * (0.94f - 0.28f * progress) + (float) Math.sin(progress * 9.0f + seed) * 0.06f;
            float px = fx + (float) Math.cos(spiralAngle) * curR;
            float py = y + progress * (h + 0.35f);
            float pz = fz + (float) Math.sin(spiralAngle) * curR;

            float fade = progress < 0.16f
                    ? (progress / 0.16f)
                    : (progress > 0.70f ? (1.0f - (progress - 0.70f) / 0.30f) : 1.0f);
            float ashSize = (0.045f + (i % 3) * 0.018f) * (1.0f - 0.35f * progress);

            drawGlowDisc(buf, m, right, up, px, py, pz, ashSize * 2.2f, cr, cg, cb, Math.round(115f * fade * alpha));
            drawGlowDisc(buf, m, right, up, px, py, pz, ashSize * 0.85f, 255, 245, 240, Math.round(195f * fade * alpha));
        }
    }

    // ==================== 4. СКРУГЛЁННЫЕ НЕОНОВЫЕ УГОЛКИ (КАК НА ВИДЕО) ====================
    private static void renderVideoStyleCorners(Matrix4f m, Vector3f right, Vector3f up,
                                                float cx, float cy, float cz, float radius, float timeSec,
                                                int hurtTime, int cr, int cg, int cb, float alpha) {
        float ease = 1.0f - (float) Math.pow(1.0f - MathHelper.clamp(alpha, 0.0f, 1.0f), 3.0);
        float hurtT = MathHelper.clamp(hurtTime / 10.0f, 0.0f, 1.0f);

        // Два гармоничных оттенка по углам + красная вспышка при получении урона
        int rA = Math.round(cr + (255 - cr) * hurtT * 0.85f);
        int gA = Math.round(cg + (48 - cg) * hurtT * 0.78f);
        int bA = Math.round(cb + (66 - cb) * hurtT * 0.78f);

        int rB = Math.min(255, Math.round(rA + (255 - rA) * 0.28f));
        int gB = Math.min(255, Math.round(gA + (220 - gA) * 0.18f));
        int bB = Math.min(255, Math.round(bA + (255 - bA) * 0.32f));

        // Плавное вращение с лёгкой пульсацией размера и ударом
        float spin = timeSec * 1.95f + (float) Math.sin(timeSec * 2.0f) * 0.38f;
        float breathe = 1.0f + 0.055f * (float) Math.sin(timeSec * 4.4f) + hurtT * 0.13f;
        float half = Math.max(0.50f, radius * 0.84f) * breathe * (0.62f + 0.38f * ease);
        float cornerR = half * 0.27f;
        float armLen = half * 0.43f;

        // Строим опорную кривую одного скруглённого уголка (квадрант +X, +Y)
        int arcSegs = 7;
        int ptCount = arcSegs + 3;
        float[] px = new float[ptCount];
        float[] py = new float[ptCount];
        float[] nx = new float[ptCount];
        float[] ny = new float[ptCount];

        // 0: конец горизонтального плеча
        px[0] = half - cornerR - armLen;
        py[0] = half;
        nx[0] = 0.0f;
        ny[0] = 1.0f;

        // 1..arcSegs+1: гладкая четверть окружности на сгибе
        float arcCx = half - cornerR;
        float arcCy = half - cornerR;
        for (int j = 0; j <= arcSegs; j++) {
            float ang = (float) (Math.PI * 0.5 * (1.0 - (double) j / arcSegs));
            float c = (float) Math.cos(ang);
            float s = (float) Math.sin(ang);
            px[1 + j] = arcCx + c * cornerR;
            py[1 + j] = arcCy + s * cornerR;
            nx[1 + j] = c;
            ny[1 + j] = s;
        }

        // Последняя точка: конец вертикального плеча
        px[ptCount - 1] = half;
        py[ptCount - 1] = half - cornerR - armLen;
        nx[ptCount - 1] = 1.0f;
        ny[ptCount - 1] = 0.0f;

        float coreW = half * 0.082f;
        float rimW = half * 0.185f;
        float haloW = half * 0.34f;
        float bloomW = half * 0.48f;

        // Поверх модели врага без обрезки руками и бронёй
        RenderSystem.disableDepthTest();

        // ПРОХОД 1 (обычный alpha-blend): насыщенный цветной ореол (виден даже на снегу) + сочное белое ядро
        RenderSystem.defaultBlendFunc();
        BufferBuilder solidBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        for (int k = 0; k < 4; k++) {
            float rot = spin + (float) (k * Math.PI * 0.5);
            Vector3f u = rotatedAxisU(right, up, rot);
            Vector3f v = rotatedAxisV(right, up, rot);

            int r = (k % 2 == 0) ? rA : rB;
            int g = (k % 2 == 0) ? gA : gB;
            int b = (k % 2 == 0) ? bA : bB;

            // Широкая цветная подложка + яркая неоновая окантовка
            drawFeatheredBracket(solidBuf, m, u, v, cx, cy, cz, px, py, nx, ny, ptCount,
                    haloW, Math.min(haloW, cornerR * 0.95f), r, g, b, Math.round(115f * ease));
            drawFeatheredBracket(solidBuf, m, u, v, cx, cy, cz, px, py, nx, ny, ptCount,
                    rimW, Math.min(rimW, cornerR * 0.95f), r, g, b, Math.round(215f * ease));

            // Чёткое плотное белое скруглённое ядро с мягким сглаживанием по краю
            drawSolidCoreBracket(solidBuf, m, u, v, cx, cy, cz, px, py, nx, ny, ptCount,
                    coreW, coreW * 1.28f, 255, 255, 255, Math.round(248f * ease));
        }
        BuiltBuffer solidBuilt = solidBuf.endNullable();
        if (solidBuilt != null) BufferRenderer.drawWithGlobalProgram(solidBuilt);

        // ПРОХОД 2 (аддитивный): мягкое неоновое свечение и засветка вокруг уголков
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BufferBuilder glowBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        for (int k = 0; k < 4; k++) {
            float rot = spin + (float) (k * Math.PI * 0.5);
            Vector3f u = rotatedAxisU(right, up, rot);
            Vector3f v = rotatedAxisV(right, up, rot);

            int r = (k % 2 == 0) ? rA : rB;
            int g = (k % 2 == 0) ? gA : gB;
            int b = (k % 2 == 0) ? bA : bB;

            drawFeatheredBracket(glowBuf, m, u, v, cx, cy, cz, px, py, nx, ny, ptCount,
                    bloomW, Math.min(bloomW, cornerR * 0.95f), r, g, b, Math.round(92f * ease));
            drawFeatheredBracket(glowBuf, m, u, v, cx, cy, cz, px, py, nx, ny, ptCount,
                    coreW * 1.9f, coreW * 1.9f, 255, 245, 255, Math.round(85f * ease));
        }
        BuiltBuffer glowBuilt = glowBuf.endNullable();
        if (glowBuilt != null) BufferRenderer.drawWithGlobalProgram(glowBuilt);
    }

    private static Vector3f rotatedAxisU(Vector3f right, Vector3f up, float ang) {
        float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
        return new Vector3f(right.x * cs + up.x * sn, right.y * cs + up.y * sn, right.z * cs + up.z * sn);
    }

    private static Vector3f rotatedAxisV(Vector3f right, Vector3f up, float ang) {
        float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
        return new Vector3f(-right.x * sn + up.x * cs, -right.y * sn + up.y * cs, -right.z * sn + up.z * cs);
    }

    // Мягкий градиентный шлейф (alpha = centerA в центре -> 0 на краю) по всей длине скруглённого уголка + торцы
    private static void drawFeatheredBracket(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                             float cx, float cy, float cz,
                                             float[] px, float[] py, float[] nx, float[] ny, int n,
                                             float outerW, float innerW, int r, int g, int b, int centerA) {
        if (centerA <= 1) return;

        for (int i = 0; i < n - 1; i++) {
            float x0 = px[i], y0 = py[i], x1 = px[i + 1], y1 = py[i + 1];
            float ox0 = x0 + nx[i] * outerW, oy0 = y0 + ny[i] * outerW;
            float ox1 = x1 + nx[i + 1] * outerW, oy1 = y1 + ny[i + 1] * outerW;
            float ix0 = x0 - nx[i] * innerW, iy0 = y0 - ny[i] * innerW;
            float ix1 = x1 - nx[i + 1] * innerW, iy1 = y1 - ny[i + 1] * innerW;

            // Внешняя градиентная полоса (центр -> внешний край)
            putBillboardGradQuad(buf, m, u, v, cx, cy, cz, x0, y0, x1, y1, ox1, oy1, ox0, oy0, r, g, b, centerA, 0);
            // Внутренняя градиентная полоса (центр -> внутренний край)
            putBillboardGradQuad(buf, m, u, v, cx, cy, cz, x0, y0, ix0, iy0, ix1, iy1, x1, y1, r, g, b, centerA, 0);
        }

        // Полукруглые скруглённые торцы (слева на горизонтальном плече и снизу на вертикальном)
        drawFeatheredCap(buf, m, u, v, cx, cy, cz, px[0], py[0], outerW, innerW, true, r, g, b, centerA);
        drawFeatheredCap(buf, m, u, v, cx, cy, cz, px[n - 1], py[n - 1], outerW, innerW, false, r, g, b, centerA);
    }

    private static void drawFeatheredCap(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                         float cx, float cy, float cz, float capX, float capY,
                                         float outerW, float innerW, boolean leftEnd,
                                         int r, int g, int b, int centerA) {
        int segs = 8;
        float startA = leftEnd ? (float) (Math.PI * 0.5) : 0.0f;
        float endA = leftEnd ? (float) (Math.PI * 1.5) : (float) (-Math.PI);

        for (int i = 0; i < segs; i++) {
            float a0 = MathHelper.lerp((float) i / segs, startA, endA);
            float a1 = MathHelper.lerp((float) (i + 1) / segs, startA, endA);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            float rad0 = leftEnd
                    ? (s0 >= 0f ? outerW : MathHelper.lerp(-s0, outerW, innerW))
                    : (c0 >= 0f ? outerW : MathHelper.lerp(-c0, outerW, innerW));
            float rad1 = leftEnd
                    ? (s1 >= 0f ? outerW : MathHelper.lerp(-s1, outerW, innerW))
                    : (c1 >= 0f ? outerW : MathHelper.lerp(-c1, outerW, innerW));

            putBillboardVert(buf, m, u, v, cx, cy, cz, capX, capY, r, g, b, centerA);
            putBillboardVert(buf, m, u, v, cx, cy, cz, capX + c0 * rad0, capY + s0 * rad0, r, g, b, 0);
            putBillboardVert(buf, m, u, v, cx, cy, cz, capX + c1 * rad1, capY + s1 * rad1, r, g, b, 0);
        }
    }

    // Плотное ярко-белое ядро с округлыми концами и тонким антиалиасингом по контуру
    private static void drawSolidCoreBracket(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                             float cx, float cy, float cz,
                                             float[] px, float[] py, float[] nx, float[] ny, int n,
                                             float coreW, float aaW, int r, int g, int b, int a) {
        if (a <= 1) return;

        for (int i = 0; i < n - 1; i++) {
            float x0 = px[i], y0 = py[i], x1 = px[i + 1], y1 = py[i + 1];

            float ocx0 = x0 + nx[i] * coreW, ocy0 = y0 + ny[i] * coreW;
            float ocx1 = x1 + nx[i + 1] * coreW, ocy1 = y1 + ny[i + 1] * coreW;
            float icx0 = x0 - nx[i] * coreW, icy0 = y0 - ny[i] * coreW;
            float icx1 = x1 - nx[i + 1] * coreW, icy1 = y1 - ny[i + 1] * coreW;

            // Плотная белая середина
            putBillboardGradQuad(buf, m, u, v, cx, cy, cz, icx0, icy0, icx1, icy1, ocx1, ocy1, ocx0, ocy0, r, g, b, a, a);

            // Мягкая 1-пиксельная каёмка антиалиасинга снаружи и изнутри
            float oax0 = x0 + nx[i] * aaW, oay0 = y0 + ny[i] * aaW;
            float oax1 = x1 + nx[i + 1] * aaW, oay1 = y1 + ny[i + 1] * aaW;
            float iax0 = x0 - nx[i] * aaW, iay0 = y0 - ny[i] * aaW;
            float iax1 = x1 - nx[i + 1] * aaW, iay1 = y1 - ny[i + 1] * aaW;

            putBillboardGradQuad(buf, m, u, v, cx, cy, cz, ocx0, ocy0, ocx1, ocy1, oax1, oay1, oax0, oay0, r, g, b, a, 0);
            putBillboardGradQuad(buf, m, u, v, cx, cy, cz, icx0, icy0, iax0, iay0, iax1, iay1, icx1, icy1, r, g, b, a, 0);
        }

        drawSolidCoreCap(buf, m, u, v, cx, cy, cz, px[0], py[0], coreW, aaW, true, r, g, b, a);
        drawSolidCoreCap(buf, m, u, v, cx, cy, cz, px[n - 1], py[n - 1], coreW, aaW, false, r, g, b, a);
    }

    private static void drawSolidCoreCap(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                         float cx, float cy, float cz, float capX, float capY,
                                         float coreW, float aaW, boolean leftEnd,
                                         int r, int g, int b, int a) {
        int segs = 8;
        float startA = leftEnd ? (float) (Math.PI * 0.5) : 0.0f;
        float endA = leftEnd ? (float) (Math.PI * 1.5) : (float) (-Math.PI);

        for (int i = 0; i < segs; i++) {
            float a0 = MathHelper.lerp((float) i / segs, startA, endA);
            float a1 = MathHelper.lerp((float) (i + 1) / segs, startA, endA);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            float ix0 = capX + c0 * coreW, iy0 = capY + s0 * coreW;
            float ix1 = capX + c1 * coreW, iy1 = capY + s1 * coreW;
            float ox0 = capX + c0 * aaW, oy0 = capY + s0 * aaW;
            float ox1 = capX + c1 * aaW, oy1 = capY + s1 * aaW;

            putBillboardVert(buf, m, u, v, cx, cy, cz, capX, capY, r, g, b, a);
            putBillboardVert(buf, m, u, v, cx, cy, cz, ix0, iy0, r, g, b, a);
            putBillboardVert(buf, m, u, v, cx, cy, cz, ix1, iy1, r, g, b, a);

            putBillboardGradQuad(buf, m, u, v, cx, cy, cz, ix0, iy0, ix1, iy1, ox1, oy1, ox0, oy0, r, g, b, a, 0);
        }
    }

    private static void putBillboardGradQuad(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                             float cx, float cy, float cz,
                                             float ax, float ay, float bx, float by,
                                             float dx, float dy, float ex, float ey,
                                             int r, int g, int b, int a1, int a2) {
        putBillboardVert(buf, m, u, v, cx, cy, cz, ax, ay, r, g, b, a1);
        putBillboardVert(buf, m, u, v, cx, cy, cz, bx, by, r, g, b, a1);
        putBillboardVert(buf, m, u, v, cx, cy, cz, dx, dy, r, g, b, a2);

        putBillboardVert(buf, m, u, v, cx, cy, cz, ax, ay, r, g, b, a1);
        putBillboardVert(buf, m, u, v, cx, cy, cz, dx, dy, r, g, b, a2);
        putBillboardVert(buf, m, u, v, cx, cy, cz, ex, ey, r, g, b, a2);
    }

    private static void putBillboardVert(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                         float cx, float cy, float cz, float lx, float ly,
                                         int r, int g, int b, int a) {
        buf.vertex(m,
                cx + u.x * lx + v.x * ly,
                cy + u.y * lx + v.y * ly,
                cz + u.z * lx + v.z * ly
        ).color(r, g, b, a);
    }

    // ==================== 5. ВИХРЬ БЕЗДЫ (симметричный: зеркальные кольца + равные спирали) ====================
    private static void renderVoidVortex(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                          float fx, float fy, float fz, float h, float radius, float timeSec,
                                          int cr, int cg, int cb, float alpha) {
        int wr = Math.min(255, cr + (255 - cr) * 2 / 3);
        int wg = Math.min(255, cg + (255 - cg) * 2 / 3);
        int wb = Math.min(255, cb + (255 - cb) * 2 / 3);
        float centerY = fy + h * 0.5f;

        // 1. Два зеркальных гироскопических кольца: симметричные наклоны, встречное вращение
        drawTiltedRing(buf, m, fx, centerY, fz, radius + 0.42f, timeSec * 1.6f, 0.85f, 0.30f, cr, cg, cb, alpha);
        drawTiltedRing(buf, m, fx, centerY, fz, radius + 0.42f, -timeSec * 1.6f, -0.85f, -0.30f, wr, wg, wb, alpha * 0.9f);

        // 2. Четыре равные дуги у ног — полная симметрия вокруг модели
        float spin = timeSec * 2.2f;
        for (int k = 0; k < 4; k++) {
            float a0 = spin + (float) (k * Math.PI * 0.5);
            drawArcRibbon(buf, m, fx, fy + 0.06f, fz, radius + 0.24f, a0, 1.10f, cr, cg, cb, alpha);
        }

        // 3. Спираль из четырёх равных рукавов, засасывающих энергию к ядру
        int armCount = 4;
        int dotsPerArm = 6;
        for (int arm = 0; arm < armCount; arm++) {
            float armBase = (float) (arm * Math.PI * 2.0 / armCount) + timeSec * 1.3f;
            for (int i = 0; i < dotsPerArm; i++) {
                float seed = i * 0.166f;
                float progress = (timeSec * 0.62f + seed + arm * 0.04f) % 1.0f;
                float ang = armBase + progress * 4.6f;
                float r = (radius + 0.55f) * (1.0f - progress * 0.92f);
                float py = fy + 0.08f + progress * (h + 0.25f);
                float px = fx + (float) Math.cos(ang) * r;
                float pz = fz + (float) Math.sin(ang) * r;

                float fade = progress < 0.15f ? (progress / 0.15f) : (1.0f - progress * 0.55f);
                float size = (0.05f + (i % 3) * 0.016f) * (1.0f - progress * 0.45f);
                drawGlowDisc(buf, m, right, up, px, py, pz, size * 2.1f, cr, cg, cb, Math.round(100f * fade * alpha));
                drawGlowDisc(buf, m, right, up, px, py, pz, size * 0.8f, 255, 255, 255, Math.round(195f * fade * alpha));
            }
        }

        // 4. Симметричное пульсирующее ядро на высоте груди
        float pulse = 0.82f + 0.18f * (float) Math.sin(timeSec * 5.2f);
        float coreY = fy + h * 0.55f;
        drawGlowDisc(buf, m, right, up, fx, coreY, fz, (radius + 0.30f) * pulse, cr, cg, cb, Math.round(115f * alpha));
        drawGlowDisc(buf, m, right, up, fx, coreY, fz, (radius + 0.10f) * pulse, wr, wg, wb, Math.round(205f * alpha));
        drawGlowDisc(buf, m, right, up, fx, coreY, fz, 0.14f * pulse, 255, 255, 255, Math.round(245f * alpha));
    }

    // Кольцо в наклонной плоскости (как гироскоп), с бегущей волной яркости
    private static void drawTiltedRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                        float r, float spin, float tiltX, float tiltZ,
                                        int cr, int cg, int cb, float alpha) {
        int segs = 30;
        Vector3f prev = null;
        for (int i = 0; i <= segs; i++) {
            float a = spin + (float) (i * Math.PI * 2.0 / segs);
            Vector3f p = vortexRingPoint(cx, cy, cz, r, a, tiltX, tiltZ);
            if (prev != null) {
                float wave = 0.65f + 0.35f * (float) Math.sin(a * 3.0 + spin * 2.0);
                drawBeamSegment(buf, m, prev, p, 0.035f * wave, cr, cg, cb, Math.round(190f * alpha * wave));
                drawBeamSegment(buf, m, prev, p, 0.012f * wave, 255, 255, 255, Math.round(225f * alpha * wave));
            }
            prev = p;
        }
    }

    private static Vector3f vortexRingPoint(float cx, float cy, float cz, float r, float a, float tiltX, float tiltZ) {
        float lx = (float) Math.cos(a) * r;
        float lz = (float) Math.sin(a) * r;
        float cosX = (float) Math.cos(tiltX), sinX = (float) Math.sin(tiltX);
        float y1 = -lz * sinX;
        float z1 = lz * cosX;
        float cosZ = (float) Math.cos(tiltZ), sinZ = (float) Math.sin(tiltZ);
        float x2 = lx * cosZ - y1 * sinZ;
        float y2 = lx * sinZ + y1 * cosZ;
        return new Vector3f(cx + x2, cy + y2, cz + z1);
    }

    // Дуга-ribbon на земле с затуханием к концам
    private static void drawArcRibbon(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                       float r, float startA, float sweep,
                                       int cr, int cg, int cb, float alpha) {
        int segs = 10;
        Vector3f prev = null;
        for (int i = 0; i <= segs; i++) {
            float a = startA + sweep * ((float) i / segs);
            Vector3f p = new Vector3f(cx + (float) Math.cos(a) * r, cy, cz + (float) Math.sin(a) * r);
            if (prev != null) {
                float edge = (float) Math.sin((float) i / segs * Math.PI);
                drawBeamSegment(buf, m, prev, p, 0.045f, cr, cg, cb, Math.round(160f * alpha * edge));
                drawBeamSegment(buf, m, prev, p, 0.015f, 255, 255, 255, Math.round(220f * alpha * edge));
            }
            prev = p;
        }
    }

    // ==================== ОБЩИЕ ВСПОМОГАТЕЛЬНЫЕ МЕТОДЫ ====================
    private static void drawBeamSegment(BufferBuilder buf, Matrix4f m, Vector3f p1, Vector3f p2,
                                        float halfW, int r, int g, int b, int a) {
        if (a <= 1) return;
        Vector3f tangent = new Vector3f(p2).sub(p1);
        if (tangent.lengthSquared() < 1e-6f) return;
        tangent.normalize();

        Vector3f mid = new Vector3f(p1).add(p2).mul(0.5f);
        Vector3f view = new Vector3f(-mid.x, -mid.y, -mid.z);
        if (view.lengthSquared() < 1e-6f) view.set(0f, 0f, 1f);
        else view.normalize();

        Vector3f side = new Vector3f(tangent).cross(view);
        if (side.lengthSquared() < 1e-6f) side.set(0f, 1f, 0f);
        else side.normalize();
        side.mul(halfW);

        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p1.x - side.x, p1.y - side.y, p1.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);

        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x + side.x, p2.y + side.y, p2.z + side.z).color(r, g, b, a);
    }

    private static void drawFlatRibbonLine(BufferBuilder buf, Matrix4f m, Vector3f a, Vector3f b,
                                           float halfW, int r, int g, int bl, int alpha) {
        if (alpha <= 1) return;
        float dx = b.x - a.x;
        float dz = b.z - a.z;
        float len = (float) Math.hypot(dx, dz);
        if (len < 1e-5f) return;
        float nx = -dz / len * halfW;
        float nz = dx / len * halfW;

        buf.vertex(m, a.x + nx, a.y, a.z + nz).color(r, g, bl, alpha);
        buf.vertex(m, a.x - nx, a.y, a.z - nz).color(r, g, bl, alpha);
        buf.vertex(m, b.x - nx, b.y, b.z - nz).color(r, g, bl, alpha);

        buf.vertex(m, a.x + nx, a.y, a.z + nz).color(r, g, bl, alpha);
        buf.vertex(m, b.x - nx, b.y, b.z - nz).color(r, g, bl, alpha);
        buf.vertex(m, b.x + nx, b.y, b.z + nz).color(r, g, bl, alpha);
    }

    private static void drawFlatRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                     float rIn, float rOut, int r, int g, int b, int a, int segs) {
        if (a <= 1) return;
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
        if (centerAlpha <= 1) return;
        int segs = 12;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);

            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;

            float x0 = x + right.x * c0 + up.x * s0;
            float y0 = y + right.y * c0 + up.y * s0;
            float z0 = z + right.z * c0 + up.z * s0;

            float x1 = x + right.x * c1 + up.x * s1;
            float y1 = y + right.y * c1 + up.y * s1;
            float z1 = z + right.z * c1 + up.z * s1;

            buf.vertex(m, x, y, z).color(r, g, b, centerAlpha);
            buf.vertex(m, x0, y0, z0).color(r, g, b, 0);
            buf.vertex(m, x1, y1, z1).color(r, g, b, 0);
        }
    }

    private static Vector3f orbitPoint(float cx, float cy, float cz, float r, float a,
                                       float tiltX, float tiltZ, float precess) {
        float lx = (float) Math.cos(a) * r;
        float ly = (float) Math.sin(a * 2.0f) * 0.14f;
        float lz = (float) Math.sin(a) * r;

        float cosX = (float) Math.cos(tiltX), sinX = (float) Math.sin(tiltX);
        float y1 = ly * cosX - lz * sinX;
        float z1 = ly * sinX + lz * cosX;

        float cosZ = (float) Math.cos(tiltZ), sinZ = (float) Math.sin(tiltZ);
        float x2 = lx * cosZ - y1 * sinZ;
        float y2 = lx * sinZ + y1 * cosZ;

        float cosY = (float) Math.cos(precess), sinY = (float) Math.sin(precess);
        float fx = x2 * cosY - z1 * sinY;
        float fz = x2 * sinY + z1 * cosY;

        return new Vector3f(cx + fx, cy + y2, cz + fz);
    }
}