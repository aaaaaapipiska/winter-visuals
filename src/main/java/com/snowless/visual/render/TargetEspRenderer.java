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

        float cx = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevX, fadeTarget.getX()) - cam.x);
        float cy = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevY, fadeTarget.getY()) - cam.y + fadeTarget.getHeight() * 0.52);
        float cz = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevZ, fadeTarget.getZ()) - cam.z);

        float radius = Math.max(0.62f, fadeTarget.getWidth() * 0.92f);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;
        float theta = timeSec * 4.2f;
        float precess = timeSec * 0.85f;

        int col = SnowlessClient.CONFIG.getTargetEspColor();
        int cr = (col >> 16) & 0xFF;
        int cg = (col >> 8) & 0xFF;
        int cb = col & 0xFF;

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            // Аддитивное наложение создаёт яркое неоновое свечение сфер как на 2-м видео
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            // 2 яркие сферы на противоположных диагональных орбитах (крест-накрест)
            float tiltA = (float) Math.toRadians(44.0);
            float tiltB = (float) Math.toRadians(-44.0);
            float rollA = (float) Math.toRadians(18.0);
            float rollB = (float) Math.toRadians(-18.0);

            drawGhostComet(buf, m, camRight, camUp, cx, cy, cz, radius, theta, tiltA, rollA, precess, cr, cg, cb, alphaAnim);
            drawGhostComet(buf, m, camRight, camUp, cx, cy, cz, radius, theta + (float) Math.PI, tiltB, rollB, precess + 0.6f, cr, cg, cb, alphaAnim);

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

    private static void drawGhostComet(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                       float cx, float cy, float cz, float orbitR,
                                       float headAngle, float tiltX, float tiltZ, float precess,
                                       int cr, int cg, int cb, float alphaMult) {
        int samples = 24;
        float step = 0.095f;

        for (int i = samples - 1; i >= 0; i--) {
            float progress = 1.0f - (float) i / (float) (samples - 1); // 0 = хвост, 1 = голова сферы
            float a = headAngle - i * step;
            Vector3f p = orbitPoint(cx, cy, cz, orbitR, a, tiltX, tiltZ, precess);

            // Внешний цветной ореол шлейфа
            float glowR = (0.07f + 0.25f * progress) * (0.85f + 0.15f * alphaMult);
            int glowA = Math.round(92f * progress * progress * alphaMult);
            drawGlowDisc(buf, m, right, up, p.x, p.y, p.z, glowR, cr, cg, cb, glowA);

            // Яркая бело-голубая сердцевина кометы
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

        // Интенсивная вспышка в самой голове сферы
        Vector3f head = orbitPoint(cx, cy, cz, orbitR, headAngle, tiltX, tiltZ, precess);
        drawGlowDisc(buf, m, right, up, head.x, head.y, head.z, 0.34f, cr, cg, cb, Math.round(135f * alphaMult));
        drawGlowDisc(buf, m, right, up, head.x, head.y, head.z, 0.16f, 255, 255, 255, Math.round(235f * alphaMult));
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