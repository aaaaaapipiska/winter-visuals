package com.snowless.visual.render;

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
            alphaAnim = Math.min(1f, alphaAnim + dt * 9.0f);
        } else {
            alphaAnim = Math.max(0f, alphaAnim - dt * 6.5f);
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

        float cx = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevX, fadeTarget.getX()) - cam.x);
        float cy = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevY, fadeTarget.getY()) - cam.y + fadeTarget.getHeight() * 0.52);
        float cz = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevZ, fadeTarget.getZ()) - cam.z);

        float orbitRadius = Math.max(0.62f, fadeTarget.getWidth() * 0.96f);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;
        float theta = timeSec * 3.4f;
        float precess = timeSec * 0.65f;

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
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();

            // Две противоположные диагональные орбиты (крест-накрест вокруг игрока)
            float tiltA = (float) Math.toRadians(38.0);
            float tiltB = (float) Math.toRadians(-38.0);
            float rollA = (float) Math.toRadians(16.0);
            float rollB = (float) Math.toRadians(-16.0);

            renderOrbWithTrail(m, cx, cy, cz, orbitRadius, theta, tiltA, rollA, precess, cr, cg, cb, alphaAnim);
            renderOrbWithTrail(m, cx, cy, cz, orbitRadius, theta + (float) Math.PI, tiltB, rollB, precess + 0.5f, cr, cg, cb, alphaAnim);
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void renderOrbWithTrail(Matrix4f m, float cx, float cy, float cz, float radius,
                                           float headAngle, float tiltX, float tiltZ, float precess,
                                           int cr, int cg, int cb, float alphaMult) {
        int trailSamples = 26;
        float stepAngle = 0.115f;
        Vector3f[] pts = new Vector3f[trailSamples];

        for (int i = 0; i < trailSamples; i++) {
            float a = headAngle - i * stepAngle;
            pts[i] = orbitPoint(cx, cy, cz, radius, a, tiltX, tiltZ, precess);
        }

        // 1. Внешний мягкий цветной шлейф
        drawTrailRibbon(m, pts, 0.085f, cr, cg, cb, Math.round(150f * alphaMult));
        // 2. Яркая тонкая белая сердцевина шлейфа
        drawTrailRibbon(m, pts, 0.032f, 255, 255, 255, Math.round(230f * alphaMult));

        // 3. Светящаяся 3D-сфера на голове траектории (ореол + яркое ядро)
        Vector3f head = pts[0];
        BufferBuilder sphereBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        drawSphere(sphereBuf, m, head.x, head.y, head.z, 0.135f, cr, cg, cb, Math.round(95f * alphaMult));
        drawSphere(sphereBuf, m, head.x, head.y, head.z, 0.088f, cr, cg, cb, Math.round(215f * alphaMult));
        drawSphere(sphereBuf, m, head.x, head.y, head.z, 0.056f, 255, 255, 255, Math.round(250f * alphaMult));
        BuiltBuffer built = sphereBuf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static Vector3f orbitPoint(float cx, float cy, float cz, float r, float a,
                                       float tiltX, float tiltZ, float precess) {
        float lx = (float) Math.cos(a) * r;
        float ly = (float) Math.sin(a * 2.0f) * 0.07f;
        float lz = (float) Math.sin(a) * r;

        // Наклон по диагонали (X)
        float cosX = (float) Math.cos(tiltX), sinX = (float) Math.sin(tiltX);
        float y1 = ly * cosX - lz * sinX;
        float z1 = ly * sinX + lz * cosX;

        // Наклон (Z)
        float cosZ = (float) Math.cos(tiltZ), sinZ = (float) Math.sin(tiltZ);
        float x2 = lx * cosZ - y1 * sinZ;
        float y2 = lx * sinZ + y1 * cosZ;

        // Плавное вращение плоскости орбиты (Y)
        float cosY = (float) Math.cos(precess), sinY = (float) Math.sin(precess);
        float fx = x2 * cosY - z1 * sinY;
        float fz = x2 * sinY + z1 * cosY;

        return new Vector3f(cx + fx, cy + y2, cz + fz);
    }

    private static void drawTrailRibbon(Matrix4f m, Vector3f[] pts, float maxHalfW,
                                        int r, int g, int b, int maxAlpha) {
        if (maxAlpha <= 1 || pts.length < 2) return;
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        Vector3f tangent = new Vector3f();
        Vector3f view = new Vector3f();
        Vector3f side = new Vector3f();

        int n = pts.length;
        for (int i = 0; i < n; i++) {
            float progress = 1.0f - (float) i / (float) (n - 1); // 1 у сферы, 0 на кончике хвоста
            float fade = progress * progress;
            float hw = maxHalfW * (0.12f + 0.88f * progress);
            int alpha = Math.round(maxAlpha * fade);

            Vector3f cur = pts[i];
            if (i == 0) {
                tangent.set(pts[0]).sub(pts[1]);
            } else {
                tangent.set(pts[i - 1]).sub(cur);
            }
            if (tangent.lengthSquared() < 1e-6f) tangent.set(0f, 1f, 0f);
            else tangent.normalize();

            // Координаты уже относительно камеры, поэтому взгляд к камере = -cur
            view.set(-cur.x, -cur.y, -cur.z);
            if (view.lengthSquared() < 1e-6f) view.set(0f, 0f, 1f);
            else view.normalize();

            tangent.cross(view, side);
            if (side.lengthSquared() < 1e-6f) side.set(0f, 1f, 0f);
            else side.normalize();

            buf.vertex(m, cur.x + side.x * hw, cur.y + side.y * hw, cur.z + side.z * hw).color(r, g, b, alpha);
            buf.vertex(m, cur.x - side.x * hw, cur.y - side.y * hw, cur.z - side.z * hw).color(r, g, b, alpha);
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void drawSphere(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                   float radius, int r, int g, int b, int a) {
        if (a <= 1) return;
        int stacks = 6;
        int slices = 10;
        for (int i = 0; i < stacks; i++) {
            float phi0 = (float) (-Math.PI * 0.5 + Math.PI * i / stacks);
            float phi1 = (float) (-Math.PI * 0.5 + Math.PI * (i + 1) / stacks);
            float y0 = (float) Math.sin(phi0) * radius;
            float y1 = (float) Math.sin(phi1) * radius;
            float r0 = (float) Math.cos(phi0) * radius;
            float r1 = (float) Math.cos(phi1) * radius;

            for (int j = 0; j < slices; j++) {
                float t0 = (float) (2.0 * Math.PI * j / slices);
                float t1 = (float) (2.0 * Math.PI * (j + 1) / slices);

                float x00 = cx + (float) Math.cos(t0) * r0, z00 = cz + (float) Math.sin(t0) * r0;
                float x01 = cx + (float) Math.cos(t1) * r0, z01 = cz + (float) Math.sin(t1) * r0;
                float x10 = cx + (float) Math.cos(t0) * r1, z10 = cz + (float) Math.sin(t0) * r1;
                float x11 = cx + (float) Math.cos(t1) * r1, z11 = cz + (float) Math.sin(t1) * r1;

                buf.vertex(m, x00, cy + y0, z00).color(r, g, b, a);
                buf.vertex(m, x01, cy + y0, z01).color(r, g, b, a);
                buf.vertex(m, x11, cy + y1, z11).color(r, g, b, a);

                buf.vertex(m, x00, cy + y0, z00).color(r, g, b, a);
                buf.vertex(m, x11, cy + y1, z11).color(r, g, b, a);
                buf.vertex(m, x10, cy + y1, z10).color(r, g, b, a);
            }
        }
    }
}