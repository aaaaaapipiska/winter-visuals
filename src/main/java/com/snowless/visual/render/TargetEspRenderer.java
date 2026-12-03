package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.TargetTracker;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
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

    private TargetEspRenderer() {}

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

        int style = SnowlessClient.CONFIG.getTargetEspStyle();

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

            if (style == 0) {
                // 0: Две светящиеся сферы со шлейфами
                renderDualSpheres(buf, m, camRight, camUp, cx, cy, cz, radius, timeSec, cr, cg, cb, alphaAnim);
            } else if (style == 1) {
                // 1: Разряды молний, окутывающие цель
                renderLightningAura(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, alphaAnim);
            } else if (style == 2) {
                // 2: 3D-кристаллы острым концом к игроку (горизонталь + диагональ)
                renderPointingCrystals(buf, m, cx, cy, cz, radius, timeSec, cr, cg, cb, alphaAnim);
            } else if (style == 3) {
                // 3: Круг со звездой под игроком + спираль пепла снизу вверх
                renderStarAndAsh(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, alphaAnim);
            } else {
                // 4: Вращающиеся неоновые уголки по центру цели
                renderRotatingCorners(buf, m, camRight, camUp, cx, cy, cz, radius, timeSec, fadeTarget.hurtTime, cr, cg, cb, alphaAnim);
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

    // ==================== 1. РАЗРЯДЫ МОЛНИЙ ====================
    private static void renderLightningAura(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                            float fx, float fy, float fz, float h, float radius, float timeSec,
                                            int cr, int cg, int cb, float alpha) {
        long seed = System.currentTimeMillis() / 55L;
        Random rnd = new Random(seed * 31337L);

        int boltCount = 4;
        int steps = 11;
        float wrapR = radius * 0.92f;

        for (int b = 0; b < boltCount; b++) {
            float baseAngle = timeSec * 2.1f + (float) (b * Math.PI * 2.0 / boltCount);
            float dir = (b % 2 == 0) ? 1f : -1f;
            float twist = (1.25f + rnd.nextFloat() * 0.8f) * dir;
            float yStart = fy + 0.08f + rnd.nextFloat() * 0.25f;
            float yEnd = fy + h - 0.05f;

            Vector3f prev = null;
            for (int s = 0; s <= steps; s++) {
                float t = (float) s / (float) steps;
                float a = baseAngle + t * twist * (float) Math.PI;
                float jitterR = (s == 0 || s == steps) ? 0f : (rnd.nextFloat() - 0.5f) * 0.26f;
                float jitterY = (s == 0 || s == steps) ? 0f : (rnd.nextFloat() - 0.5f) * 0.14f;
                float curR = wrapR + jitterR;

                Vector3f cur = new Vector3f(
                        fx + (float) Math.cos(a) * curR,
                        yStart + (yEnd - yStart) * t + jitterY,
                        fz + (float) Math.sin(a) * curR
                );

                if (prev != null) {
                    drawBeamSegment(buf, m, prev, cur, 0.048f, cr, cg, cb, Math.round(135f * alpha));
                    drawBeamSegment(buf, m, prev, cur, 0.017f, 255, 255, 255, Math.round(240f * alpha));

                    if (s > 1 && s < steps - 1 && rnd.nextFloat() < 0.28f) {
                        Vector3f fork = new Vector3f(
                                cur.x + (rnd.nextFloat() - 0.5f) * 0.42f,
                                cur.y + (rnd.nextFloat() - 0.5f) * 0.35f,
                                cur.z + (rnd.nextFloat() - 0.5f) * 0.42f
                        );
                        drawBeamSegment(buf, m, cur, fork, 0.026f, cr, cg, cb, Math.round(115f * alpha));
                        drawBeamSegment(buf, m, cur, fork, 0.010f, 255, 255, 255, Math.round(205f * alpha));
                    }
                }
                prev = cur;
            }
        }

        for (int i = 0; i < 6; i++) {
            float a = rnd.nextFloat() * 6.283f;
            float sy = fy + 0.2f + rnd.nextFloat() * (h - 0.35f);
            float sr = wrapR * (0.85f + rnd.nextFloat() * 0.25f);
            float sx = fx + (float) Math.cos(a) * sr;
            float sz = fz + (float) Math.sin(a) * sr;
            drawGlowDisc(buf, m, right, up, sx, sy, sz, 0.16f, cr, cg, cb, Math.round(125f * alpha));
            drawGlowDisc(buf, m, right, up, sx, sy, sz, 0.06f, 255, 255, 255, Math.round(220f * alpha));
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

    // ==================== 4. ВРАЩАЮЩИЕСЯ НЕОНОВЫЕ УГОЛКИ ====================
    private static void renderRotatingCorners(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                              float cx, float cy, float cz, float radius, float timeSec,
                                              int hurtTime, int cr, int cg, int cb, float alpha) {
        float hurtT = MathHelper.clamp(hurtTime / 10.0f, 0.0f, 1.0f);
        int r = Math.round(cr + (255 - cr) * hurtT * 0.75f);
        int g = Math.round(cg + (55 - cg) * hurtT * 0.55f);
        int b = Math.round(cb + (70 - cb) * hurtT * 0.55f);

        float spin = timeSec * 1.65f + (float) Math.sin(timeSec * 2.2f) * 0.28f;
        float pulse = 1.0f + 0.06f * (float) Math.sin(timeSec * 4.8f) + hurtT * 0.16f;
        float half = Math.max(0.46f, radius * 0.76f) * pulse * (0.78f + 0.22f * alpha);
        float armLen = half * 0.52f;

        float cs = (float) Math.cos(spin);
        float sn = (float) Math.sin(spin);
        Vector3f u = new Vector3f(right.x * cs + up.x * sn, right.y * cs + up.y * sn, right.z * cs + up.z * sn);
        Vector3f v = new Vector3f(-right.x * sn + up.x * cs, -right.y * sn + up.y * cs, -right.z * sn + up.z * cs);

        int[][] corners = {{1, 1}, {-1, 1}, {-1, -1}, {1, -1}};
        for (int[] c : corners) {
            float sx = c[0];
            float sy = c[1];

            // Мягкое неоновое свечение в точке уголка
            float gx = cx + u.x * (sx * half) + v.x * (sy * half);
            float gy = cy + u.y * (sx * half) + v.y * (sy * half);
            float gz = cz + u.z * (sx * half) + v.z * (sy * half);
            drawGlowDisc(buf, m, right, up, gx, gy, gz, 0.12f * pulse, r, g, b, Math.round(85f * alpha));

            // 3 слоя без нахлёста на сгибе: ореол -> неон -> яркое белое ядро
            drawCornerBracket(buf, m, u, v, cx, cy, cz, sx, sy, half, armLen, 0.044f, r, g, b, Math.round(68f * alpha));
            drawCornerBracket(buf, m, u, v, cx, cy, cz, sx, sy, half, armLen, 0.021f, r, g, b, Math.round(200f * alpha));
            drawCornerBracket(buf, m, u, v, cx, cy, cz, sx, sy, half, armLen, 0.008f, 255, 255, 255, Math.round(240f * alpha));
        }
    }

    private static void drawCornerBracket(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                          float cx, float cy, float cz, float sx, float sy,
                                          float half, float armLen, float thick,
                                          int r, int g, int b, int a) {
        if (a <= 1) return;
        // Горизонтальное плечо включает сам угол
        drawBillboardRect(buf, m, u, v, cx, cy, cz,
                sx * (half - armLen), sy * half - thick,
                sx * (half + thick), sy * half + thick,
                r, g, b, a);
        // Вертикальное плечо стыкуется точно к внутреннему краю угла без перекрытия
        drawBillboardRect(buf, m, u, v, cx, cy, cz,
                sx * half - thick, sy * (half - armLen),
                sx * half + thick, sy * (half - thick),
                r, g, b, a);
    }

    private static void drawBillboardRect(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                          float cx, float cy, float cz,
                                          float x0, float y0, float x1, float y1,
                                          int r, int g, int b, int a) {
        float ax = cx + u.x * x0 + v.x * y0, ay = cy + u.y * x0 + v.y * y0, az = cz + u.z * x0 + v.z * y0;
        float bx = cx + u.x * x1 + v.x * y0, by = cy + u.y * x1 + v.y * y0, bz = cz + u.z * x1 + v.z * y0;
        float dx = cx + u.x * x1 + v.x * y1, dy = cy + u.y * x1 + v.y * y1, dz = cz + u.z * x1 + v.z * y1;
        float ex = cx + u.x * x0 + v.x * y1, ey = cy + u.y * x0 + v.y * y1, ez = cz + u.z * x0 + v.z * y1;

        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);

        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);
        buf.vertex(m, ex, ey, ez).color(r, g, b, a);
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