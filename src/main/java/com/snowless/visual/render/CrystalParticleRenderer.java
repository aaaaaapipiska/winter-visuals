package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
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
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public final class CrystalParticleRenderer {
    private static final Random RANDOM = new Random();
    private static final List<Particle> PARTICLES = new ArrayList<>();

    private static class Particle {
        double x, y, z;
        double vx, vy, vz;
        float size;
        float rotY, rotSpeed;
        float tiltX, tiltZ;
        float phase;
        int age, maxAge;
        boolean burst;
    }

    private CrystalParticleRenderer() {}

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.whiteCrystals || client.player == null || client.world == null) {
            PARTICLES.clear();
            return;
        }

        // 0: Кристаллы, 1: Сферы, 2: Кубы, 3: Снежинки, 4: Атом, 5: Звёзды, 6: Кольца
        int style = SnowlessClient.CONFIG.getParticleStyle();
        int baseCount = SnowlessClient.CONFIG.getAmbientParticleCount();
        int maxAmbient = (style == 4) ? Math.max(0, Math.round(baseCount * 0.6f)) : baseCount;
        // Авто-оптимизация: при низком FPS фоновых частиц становится меньше
        maxAmbient = Math.round(maxAmbient * SnowlessClient.perfScale());

        int ambientCount = 0;
        Iterator<Particle> it = PARTICLES.iterator();
        while (it.hasNext()) {
            Particle p = it.next();
            p.age++;
            if (p.age >= p.maxAge) {
                it.remove();
                continue;
            }

            p.x += p.vx;
            p.y += p.vy;
            p.z += p.vz;
            p.rotY += p.rotSpeed;

            if (p.burst) {
                p.vx *= 0.91;
                p.vy = p.vy * 0.91 - 0.003;
                p.vz *= 0.91;
            } else {
                if (ambientCount >= maxAmbient) {
                    it.remove();
                    continue;
                }
                if (style == 3) {
                    p.vy = -0.015;
                    p.x += Math.sin(p.age * 0.06f + p.phase) * 0.006;
                    p.z += Math.cos(p.age * 0.05f + p.phase) * 0.004;
                } else if (style == 1 || style == 4) {
                    p.vy = Math.sin(p.age * 0.09f + p.phase) * 0.014;
                    p.x += Math.sin(p.age * 0.045f + p.phase * 1.7f) * 0.005;
                } else if (style == 5 || style == 6) {
                    p.vy = Math.sin(p.age * 0.06f + p.phase) * 0.011;
                    p.x += Math.cos(p.age * 0.05f + p.phase) * 0.006;
                    p.z += Math.sin(p.age * 0.04f + p.phase * 0.6f) * 0.006;
                } else {
                    p.vy = Math.sin(p.age * 0.07f + p.phase) * 0.009;
                }
                ambientCount++;
            }
        }

        while (ambientCount < maxAmbient) {
            Particle p = new Particle();
            double angle = RANDOM.nextDouble() * Math.PI * 2.0;
            double dist = 2.0 + RANDOM.nextDouble() * 8.5;
            p.x = client.player.getX() + Math.cos(angle) * dist;
            p.y = client.player.getY() - 0.3 + RANDOM.nextDouble() * 4.8;
            p.z = client.player.getZ() + Math.sin(angle) * dist;
            p.vx = (RANDOM.nextDouble() - 0.5) * (style == 4 ? 0.006 : 0.012);
            p.vy = 0.0;
            p.vz = (RANDOM.nextDouble() - 0.5) * (style == 4 ? 0.006 : 0.012);
            p.size = 0.065f + RANDOM.nextFloat() * 0.06f;
            p.rotY = RANDOM.nextFloat() * 6.283f;
            p.rotSpeed = (RANDOM.nextBoolean() ? 1f : -1f) * (0.035f + RANDOM.nextFloat() * 0.05f);
            p.tiltX = (RANDOM.nextFloat() - 0.5f) * 0.65f;
            p.tiltZ = (RANDOM.nextFloat() - 0.5f) * 0.65f;
            p.phase = RANDOM.nextFloat() * 6.283f;
            p.maxAge = 80 + RANDOM.nextInt(90);
            p.burst = false;
            PARTICLES.add(p);
            ambientCount++;
        }
    }

    public static void spawnHitBurst(LivingEntity target) {
        int count = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getHitCrystalCount() : 5;
        if (count <= 0) return;

        for (int i = 0; i < count; i++) {
            Particle p = new Particle();
            p.x = target.getX() + (RANDOM.nextDouble() - 0.5) * 0.45;
            p.y = target.getY() + target.getHeight() * (0.35 + RANDOM.nextDouble() * 0.45);
            p.z = target.getZ() + (RANDOM.nextDouble() - 0.5) * 0.45;
            double angle = RANDOM.nextDouble() * Math.PI * 2.0;
            double speed = 0.055 + RANDOM.nextDouble() * 0.095;
            p.vx = Math.cos(angle) * speed;
            p.vy = 0.025 + RANDOM.nextDouble() * 0.075;
            p.vz = Math.sin(angle) * speed;
            p.size = 0.055f + RANDOM.nextFloat() * 0.045f;
            p.rotY = RANDOM.nextFloat() * 6.283f;
            p.rotSpeed = (RANDOM.nextBoolean() ? 1f : -1f) * 0.14f;
            p.tiltX = (RANDOM.nextFloat() - 0.5f) * 0.8f;
            p.tiltZ = (RANDOM.nextFloat() - 0.5f) * 0.8f;
            p.phase = RANDOM.nextFloat() * 6.283f;
            p.maxAge = 18 + RANDOM.nextInt(12);
            p.burst = true;
            PARTICLES.add(p);
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.whiteCrystals || PARTICLES.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        Vec3d camLook = Vec3d.fromPolar(context.camera().getPitch(), context.camera().getYaw());
        boolean cullBehind = SnowlessClient.CONFIG.frustumCulling;
        boolean cullFog = SnowlessClient.CONFIG.fogCulling && SnowlessClient.CONFIG.customFog;
        double fogCutSq = SnowlessClient.CONFIG.getFogCutoffDistance();
        fogCutSq *= fogCutSq;

        int style = SnowlessClient.CONFIG.getParticleStyle();
        int col = SnowlessClient.CONFIG.getParticleColor();
        int cr = (col >> 16) & 0xFF;
        int cg = (col >> 8) & 0xFF;
        int cb = col & 0xFF;
        // Прозрачность частиц из редактора цвета в меню
        float particleAlpha = ((SnowlessClient.CONFIG.particleColor >>> 24) & 0xFF) / 255f;

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        BufferBuilder triBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        boolean needLines = (style == 2 || style == 4);
        BufferBuilder lineBuf = needLines
                ? Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR)
                : null;

        for (Particle p : PARTICLES) {
            float life = (p.age + tickDelta) / (float) p.maxAge;
            if (life >= 1f) continue;

            double rx = p.x + p.vx * tickDelta - cam.x;
            double ry = p.y + p.vy * tickDelta - cam.y;
            double rz = p.z + p.vz * tickDelta - cam.z;

            // Отсечение невидимых частиц позади камеры и за границей тумана
            if (cullBehind && (rx * camLook.x + ry * camLook.y + rz * camLook.z) < -0.35) {
                continue;
            }
            double distSq = rx * rx + ry * ry + rz * rz;
            if (cullFog && distSq > fogCutSq) {
                continue;
            }

            float animTime = (p.age + tickDelta) * 0.14f + p.phase;
            float fade = life < 0.18f ? (life / 0.18f) : (life > 0.72f ? (1f - (life - 0.72f) / 0.28f) : 1f);
            // Мягкое затухание по дистанции + мерцание: частицы «дышат», сцена оживает
            if (!p.burst) {
                float dist = (float) Math.sqrt(distSq);
                if (dist > 8.0f) fade *= Math.max(0.2f, 1.0f - (dist - 8.0f) / 8.0f);
                fade *= 0.80f + 0.20f * (float) Math.sin(animTime * 1.5 + p.phase * 3.0);
            }
            float scale = p.size * (p.burst ? (1.15f - life * 0.55f) : (0.80f + 0.20f * fade));
            fade *= particleAlpha;

            matrices.push();
            matrices.translate(rx, ry, rz);

            if (p.burst || style == 0) {
                // 0: 3D-кристаллы
                matrices.multiply(RotationAxis.POSITIVE_Y.rotation(p.rotY + p.rotSpeed * tickDelta));
                matrices.multiply(RotationAxis.POSITIVE_X.rotation(p.tiltX));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotation(p.tiltZ));
                Matrix4f m = matrices.peek().getPositionMatrix();
                drawOctahedron(triBuf, m, scale * 1.4f, scale * 2.1f, cr, cg, cb, Math.round(48 * fade), true);
                drawOctahedron(triBuf, m, scale, scale * 1.65f, cr, cg, cb, Math.round(230 * fade), false);
            } else if (style == 1) {
                // 1: Парящие светящиеся сферы
                Matrix4f m = matrices.peek().getPositionMatrix();
                drawSphere(triBuf, m, scale * 1.65f, cr, cg, cb, Math.round(48 * fade), true);
                drawSphere(triBuf, m, scale * 1.05f, cr, cg, cb, Math.round(205 * fade), false);
                drawSphere(triBuf, m, scale * 0.55f, 255, 255, 255, Math.round(235 * fade), true);
            } else if (style == 2) {
                // 2: Полупрозрачные вращающиеся 3D-кубы
                matrices.multiply(RotationAxis.POSITIVE_Y.rotation(p.rotY + p.rotSpeed * tickDelta));
                matrices.multiply(RotationAxis.POSITIVE_X.rotation(p.tiltX + animTime * 0.35f));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotation(p.tiltZ + animTime * 0.25f));
                Matrix4f m = matrices.peek().getPositionMatrix();
                float half = scale * 1.15f;
                drawCubeFaces(triBuf, m, half, cr, cg, cb, Math.round(115 * fade));
                drawCubeEdges(lineBuf, m, half, cr, cg, cb, Math.round(225 * fade));
            } else if (style == 3) {
                // 3: Снежинки
                matrices.multiply(RotationAxis.POSITIVE_Y.rotation(p.rotY + p.rotSpeed * tickDelta));
                matrices.multiply(RotationAxis.POSITIVE_X.rotation(p.tiltX * 0.7f));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotation(p.tiltZ + animTime * 0.2f));
                Matrix4f m = matrices.peek().getPositionMatrix();
                drawSnowflake(triBuf, m, scale * 1.55f, cr, cg, cb, Math.round(225 * fade));
            } else if (style == 4) {
                // 4: Атом (сфера + 3 орбиты с кристаллами)
                Matrix4f centerMat = matrices.peek().getPositionMatrix();
                float sphereR = scale * 0.85f;
                drawSphere(triBuf, centerMat, sphereR * 1.35f, cr, cg, cb, Math.round(42 * fade), true);
                drawSphere(triBuf, centerMat, sphereR, cr, cg, cb, Math.round(220 * fade), false);

                float orbitR = scale * 2.35f;
                float[][] tilts = {{0.55f, 0.20f, 1.0f}, {-0.65f, 1.05f, -1.2f}, {0.95f, -0.85f, 1.35f}};
                for (int o = 0; o < 3; o++) {
                    matrices.push();
                    matrices.multiply(RotationAxis.POSITIVE_Y.rotation(p.rotY * 0.4f + o * 2.094f));
                    matrices.multiply(RotationAxis.POSITIVE_X.rotation(tilts[o][0]));
                    matrices.multiply(RotationAxis.POSITIVE_Z.rotation(tilts[o][1]));

                    Matrix4f orbitMat = matrices.peek().getPositionMatrix();
                    drawOrbitRing(lineBuf, orbitMat, orbitR, cr, cg, cb, Math.round(95 * fade));

                    float orbAngle = animTime * 1.55f * tilts[o][2] + o * 2.1f;
                    float ex = (float) Math.cos(orbAngle) * orbitR;
                    float ez = (float) Math.sin(orbAngle) * orbitR;

                    matrices.translate(ex, 0f, ez);
                    matrices.multiply(RotationAxis.POSITIVE_Y.rotation(orbAngle * 2f));
                    float mini = scale * 0.34f;
                    drawOctahedron(triBuf, matrices.peek().getPositionMatrix(), mini, mini * 1.6f, cr, cg, cb, Math.round(240 * fade), false);
                    matrices.pop();
                }
            } else if (style == 5) {
                // 5: 3D-звёзды (6-лучевые объёмные иглы)
                matrices.multiply(RotationAxis.POSITIVE_Y.rotation(p.rotY + p.rotSpeed * tickDelta));
                matrices.multiply(RotationAxis.POSITIVE_X.rotation(p.tiltX + animTime * 0.22f));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotation(p.tiltZ));
                Matrix4f m = matrices.peek().getPositionMatrix();
                drawStar3D(triBuf, m, scale * 1.85f, scale * 0.36f, cr, cg, cb, Math.round(230 * fade));
            } else {
                // 6: Парящие светящиеся кольца
                matrices.multiply(RotationAxis.POSITIVE_Y.rotation(p.rotY + p.rotSpeed * tickDelta));
                matrices.multiply(RotationAxis.POSITIVE_X.rotation(p.tiltX + animTime * 0.3f));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotation(p.tiltZ));
                Matrix4f m = matrices.peek().getPositionMatrix();
                drawHaloRing(triBuf, m, scale * 1.15f, scale * 1.65f, cr, cg, cb, Math.round(200 * fade));
            }

            matrices.pop();
        }

        BuiltBuffer triBuilt = triBuf.endNullable();
        if (triBuilt != null) BufferRenderer.drawWithGlobalProgram(triBuilt);

        if (lineBuf != null) {
            BuiltBuffer lineBuilt = lineBuf.endNullable();
            if (lineBuilt != null) BufferRenderer.drawWithGlobalProgram(lineBuilt);
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void drawStar3D(BufferBuilder buf, Matrix4f m, float len, float thick, int cr, int cg, int cb, int alpha) {
        if (alpha <= 1) return;
        drawOctahedron(buf, m, thick, len, cr, cg, cb, alpha, false);
        float[][] eqX = {{0f, thick, 0f}, {0f, 0f, thick}, {0f, -thick, 0f}, {0f, 0f, -thick}};
        int br = shade(cr, 1.25f), bg = shade(cg, 1.25f), bb = shade(cb, 1.25f);
        for (int i = 0; i < 4; i++) {
            float[] a = eqX[i], b = eqX[(i + 1) & 3];
            buf.vertex(m, len, 0f, 0f).color(br, bg, bb, alpha);
            buf.vertex(m, a[0], a[1], a[2]).color(cr, cg, cb, alpha);
            buf.vertex(m, b[0], b[1], b[2]).color(cr, cg, cb, alpha);

            buf.vertex(m, -len, 0f, 0f).color(br, bg, bb, alpha);
            buf.vertex(m, b[0], b[1], b[2]).color(cr, cg, cb, alpha);
            buf.vertex(m, a[0], a[1], a[2]).color(cr, cg, cb, alpha);
        }
        float[][] eqZ = {{thick, 0f, 0f}, {0f, thick, 0f}, {-thick, 0f, 0f}, {0f, -thick, 0f}};
        for (int i = 0; i < 4; i++) {
            float[] a = eqZ[i], b = eqZ[(i + 1) & 3];
            buf.vertex(m, 0f, 0f, len).color(br, bg, bb, alpha);
            buf.vertex(m, a[0], a[1], a[2]).color(cr, cg, cb, alpha);
            buf.vertex(m, b[0], b[1], b[2]).color(cr, cg, cb, alpha);

            buf.vertex(m, 0f, 0f, -len).color(br, bg, bb, alpha);
            buf.vertex(m, b[0], b[1], b[2]).color(cr, cg, cb, alpha);
            buf.vertex(m, a[0], a[1], a[2]).color(cr, cg, cb, alpha);
        }
    }

    private static void drawHaloRing(BufferBuilder buf, Matrix4f m, float rIn, float rOut, int cr, int cg, int cb, int alpha) {
        if (alpha <= 1) return;
        int br = shade(cr, 1.3f), bg = shade(cg, 1.3f), bb = shade(cb, 1.3f);
        int segs = 18;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            buf.vertex(m, c0 * rIn, 0f, s0 * rIn).color(br, bg, bb, alpha);
            buf.vertex(m, c0 * rOut, 0f, s0 * rOut).color(cr, cg, cb, alpha / 2);
            buf.vertex(m, c1 * rOut, 0f, s1 * rOut).color(cr, cg, cb, alpha / 2);

            buf.vertex(m, c0 * rIn, 0f, s0 * rIn).color(br, bg, bb, alpha);
            buf.vertex(m, c1 * rOut, 0f, s1 * rOut).color(cr, cg, cb, alpha / 2);
            buf.vertex(m, c1 * rIn, 0f, s1 * rIn).color(br, bg, bb, alpha);
        }
    }

    private static void drawOctahedron(BufferBuilder buf, Matrix4f m, float r, float h,
                                       int cr, int cg, int cb, int alpha, boolean glow) {
        if (alpha <= 1) return;
        float[][] eq = {{r, 0f, 0f}, {0f, 0f, r}, {-r, 0f, 0f}, {0f, 0f, -r}};
        float[] topShade = glow ? new float[]{1f, 1f, 1f, 1f} : new float[]{1.25f, 1.02f, 0.80f, 1.12f};
        float[] botShade = glow ? new float[]{0.85f, 0.85f, 0.85f, 0.85f} : new float[]{0.92f, 0.72f, 0.56f, 0.82f};

        for (int i = 0; i < 4; i++) {
            float[] p1 = eq[i];
            float[] p2 = eq[(i + 1) & 3];

            int tr = shade(cr, topShade[i]), tg = shade(cg, topShade[i]), tb = shade(cb, topShade[i]);
            buf.vertex(m, 0f, h, 0f).color(tr, tg, tb, alpha);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(tr, tg, tb, alpha);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(tr, tg, tb, alpha);

            int br = shade(cr, botShade[i]), bg = shade(cg, botShade[i]), bb = shade(cb, botShade[i]);
            buf.vertex(m, 0f, -h, 0f).color(br, bg, bb, alpha);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(br, bg, bb, alpha);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(br, bg, bb, alpha);
        }
    }

    private static void drawSnowflake(BufferBuilder buf, Matrix4f m, float r, int cr, int cg, int cb, int alpha) {
        if (alpha <= 1) return;
        int br = shade(cr, 1.25f), bg = shade(cg, 1.25f), bb = shade(cb, 1.25f);
        float w = r * 0.16f;

        for (int i = 0; i < 3; i++) {
            float a = (float) (i * Math.PI / 3.0);
            float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
            float px = -dy * w, py = dx * w;

            buf.vertex(m, dx * r, dy * r, 0f).color(br, bg, bb, alpha);
            buf.vertex(m, px, py, w * 0.5f).color(cr, cg, cb, alpha);
            buf.vertex(m, -dx * r, -dy * r, 0f).color(br, bg, bb, alpha);

            buf.vertex(m, dx * r, dy * r, 0f).color(br, bg, bb, alpha);
            buf.vertex(m, -dx * r, -dy * r, 0f).color(br, bg, bb, alpha);
            buf.vertex(m, -px, -py, -w * 0.5f).color(cr, cg, cb, alpha);

            for (int sign : new int[]{-1, 1}) {
                float cx = dx * r * 0.58f * sign;
                float cy = dy * r * 0.58f * sign;
                float twig = r * 0.28f;
                float tipX = cx + dx * twig * 0.5f * sign;
                float tipY = cy + dy * twig * 0.5f * sign;

                buf.vertex(m, cx, cy, 0f).color(cr, cg, cb, alpha);
                buf.vertex(m, tipX + (-dy) * twig, tipY + dx * twig, 0f).color(br, bg, bb, alpha);
                buf.vertex(m, tipX - (-dy) * twig, tipY - dx * twig, 0f).color(br, bg, bb, alpha);
            }
        }
    }

    private static void drawCubeFaces(BufferBuilder buf, Matrix4f m, float s, int cr, int cg, int cb, int alpha) {
        if (alpha <= 1) return;
        quad(buf, m, -s, s, -s, -s, s, s, s, s, s, s, s, -s, shade(cr, 1.25f), shade(cg, 1.25f), shade(cb, 1.25f), alpha);
        quad(buf, m, -s, -s, -s, s, -s, -s, s, -s, s, -s, -s, s, shade(cr, 0.62f), shade(cg, 0.62f), shade(cb, 0.62f), alpha);
        quad(buf, m, -s, -s, s, s, -s, s, s, s, s, -s, s, s, shade(cr, 1.05f), shade(cg, 1.05f), shade(cb, 1.05f), alpha);
        quad(buf, m, -s, -s, -s, -s, s, -s, s, s, -s, s, -s, -s, shade(cr, 0.85f), shade(cg, 0.85f), shade(cb, 0.85f), alpha);
        quad(buf, m, s, -s, -s, s, s, -s, s, s, s, s, -s, s, shade(cr, 0.95f), shade(cg, 0.95f), shade(cb, 0.95f), alpha);
        quad(buf, m, -s, -s, -s, -s, -s, s, -s, s, s, -s, s, -s, shade(cr, 0.78f), shade(cg, 0.78f), shade(cb, 0.78f), alpha);
    }

    private static void drawCubeEdges(BufferBuilder buf, Matrix4f m, float s, int cr, int cg, int cb, int alpha) {
        if (alpha <= 1) return;
        int r = shade(cr, 1.35f), g = shade(cg, 1.35f), b = shade(cb, 1.35f);
        line(buf, m, -s, -s, -s, s, -s, -s, r, g, b, alpha);
        line(buf, m, s, -s, -s, s, -s, s, r, g, b, alpha);
        line(buf, m, s, -s, s, -s, -s, s, r, g, b, alpha);
        line(buf, m, -s, -s, s, -s, -s, -s, r, g, b, alpha);

        line(buf, m, -s, s, -s, s, s, -s, r, g, b, alpha);
        line(buf, m, s, s, -s, s, s, s, r, g, b, alpha);
        line(buf, m, s, s, s, -s, s, s, r, g, b, alpha);
        line(buf, m, -s, s, s, -s, s, -s, r, g, b, alpha);

        line(buf, m, -s, -s, -s, -s, s, -s, r, g, b, alpha);
        line(buf, m, s, -s, -s, s, s, -s, r, g, b, alpha);
        line(buf, m, s, -s, s, s, s, s, r, g, b, alpha);
        line(buf, m, -s, -s, s, -s, s, s, r, g, b, alpha);
    }

    private static void drawSphere(BufferBuilder buf, Matrix4f m, float radius,
                                   int cr, int cg, int cb, int alpha, boolean glow) {
        if (alpha <= 1) return;
        int stacks = 6;
        int slices = 10;
        for (int i = 0; i < stacks; i++) {
            float phi0 = (float) (-Math.PI * 0.5 + Math.PI * i / stacks);
            float phi1 = (float) (-Math.PI * 0.5 + Math.PI * (i + 1) / stacks);
            float y0 = (float) Math.sin(phi0) * radius;
            float y1 = (float) Math.sin(phi1) * radius;
            float r0 = (float) Math.cos(phi0) * radius;
            float r1 = (float) Math.cos(phi1) * radius;

            float shade0 = glow ? 1.1f : (0.72f + 0.55f * ((float) Math.sin(phi0) * 0.5f + 0.5f));
            float shade1 = glow ? 1.1f : (0.72f + 0.55f * ((float) Math.sin(phi1) * 0.5f + 0.5f));
            int c0r = shade(cr, shade0), c0g = shade(cg, shade0), c0b = shade(cb, shade0);
            int c1r = shade(cr, shade1), c1g = shade(cg, shade1), c1b = shade(cb, shade1);

            for (int j = 0; j < slices; j++) {
                float t0 = (float) (2.0 * Math.PI * j / slices);
                float t1 = (float) (2.0 * Math.PI * (j + 1) / slices);

                float x00 = (float) Math.cos(t0) * r0, z00 = (float) Math.sin(t0) * r0;
                float x01 = (float) Math.cos(t1) * r0, z01 = (float) Math.sin(t1) * r0;
                float x10 = (float) Math.cos(t0) * r1, z10 = (float) Math.sin(t0) * r1;
                float x11 = (float) Math.cos(t1) * r1, z11 = (float) Math.sin(t1) * r1;

                buf.vertex(m, x00, y0, z00).color(c0r, c0g, c0b, alpha);
                buf.vertex(m, x01, y0, z01).color(c0r, c0g, c0b, alpha);
                buf.vertex(m, x11, y1, z11).color(c1r, c1g, c1b, alpha);

                buf.vertex(m, x00, y0, z00).color(c0r, c0g, c0b, alpha);
                buf.vertex(m, x11, y1, z11).color(c1r, c1g, c1b, alpha);
                buf.vertex(m, x10, y1, z10).color(c1r, c1g, c1b, alpha);
            }
        }
    }

    private static void drawOrbitRing(BufferBuilder buf, Matrix4f m, float radius, int cr, int cg, int cb, int alpha) {
        if (alpha <= 1) return;
        int r = shade(cr, 1.25f), g = shade(cg, 1.25f), b = shade(cb, 1.25f);
        int segs = 20;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            buf.vertex(m, (float) Math.cos(a0) * radius, 0f, (float) Math.sin(a0) * radius).color(r, g, b, alpha);
            buf.vertex(m, (float) Math.cos(a1) * radius, 0f, (float) Math.sin(a1) * radius).color(r, g, b, alpha);
        }
    }

    private static void quad(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }

    private static void line(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
    }

    private static int shade(int c, float factor) {
        if (factor > 1.0f) {
            return Math.min(255, Math.round(c + (255 - c) * Math.min(1.0f, factor - 1.0f)));
        }
        return Math.max(0, Math.min(255, Math.round(c * factor)));
    }
}