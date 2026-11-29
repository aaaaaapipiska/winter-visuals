package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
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
import org.joml.Matrix4f;

import java.util.Random;

public final class CustomSkyRenderer {
    private static final int STAR_COUNT = 220;
    private static final float[] STAR_X = new float[STAR_COUNT];
    private static final float[] STAR_Y = new float[STAR_COUNT];
    private static final float[] STAR_Z = new float[STAR_COUNT];
    private static final float[] STAR_SIZE = new float[STAR_COUNT];
    private static final float[] STAR_PHASE = new float[STAR_COUNT];

    static {
        Random rnd = new Random(20261129L);
        for (int i = 0; i < STAR_COUNT; i++) {
            float theta = rnd.nextFloat() * (float) (Math.PI * 2.0);
            float elev = 0.14f + rnd.nextFloat() * 0.84f;
            float horiz = (float) Math.sqrt(1.0f - elev * elev);
            STAR_X[i] = (float) Math.cos(theta) * horiz;
            STAR_Y[i] = elev;
            STAR_Z[i] = (float) Math.sin(theta) * horiz;
            STAR_SIZE[i] = 0.35f + rnd.nextFloat() * 0.55f;
            STAR_PHASE[i] = rnd.nextFloat() * 6.283f;
        }
    }

    private CustomSkyRenderer() {}

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSky) return;
        MinecraftClient client = MinecraftClient.getInstance();
        MatrixStack matrices = context.matrixStack();
        if (client.world == null || matrices == null) return;

        float viewDist = client.options.getClampedViewDistance() * 16.0f;
        // Сфера всегда позади чанков, но строго внутри дальней плоскости отсечения
        float radius = Math.max(95.0f, viewDist * 2.2f);

        int fogRgb = SnowlessClient.CONFIG.getFogColor();
        float fr = ((fogRgb >> 16) & 0xFF) / 255.0f;
        float fg = ((fogRgb >> 8) & 0xFF) / 255.0f;
        float fb = (fogRgb & 0xFF) / 255.0f;

        boolean nightOrStorm = SnowlessClient.CONFIG.stormMood || SnowlessClient.CONFIG.timeMode == 2;
        float midMult = nightOrStorm ? 0.62f : 0.92f;
        float zenMult = nightOrStorm ? 0.28f : 0.55f;

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            // Отключаем туман на время рисования купола, чтобы ванильный туман не перекрыл небо
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            int rings = 12;
            int sectors = 24;
            for (int r = 0; r < rings; r++) {
                float phi0 = (float) (-Math.PI * 0.5 + Math.PI * r / rings);
                float phi1 = (float) (-Math.PI * 0.5 + Math.PI * (r + 1) / rings);

                float y0 = (float) Math.sin(phi0);
                float y1 = (float) Math.sin(phi1);
                float rad0 = (float) Math.cos(phi0) * radius;
                float rad1 = (float) Math.cos(phi1) * radius;

                int c0 = skyColorAt(y0, fr, fg, fb, midMult, zenMult);
                int c1 = skyColorAt(y1, fr, fg, fb, midMult, zenMult);

                for (int s = 0; s < sectors; s++) {
                    float t0 = (float) (2.0 * Math.PI * s / sectors);
                    float t1 = (float) (2.0 * Math.PI * (s + 1) / sectors);

                    float x00 = (float) Math.cos(t0) * rad0, z00 = (float) Math.sin(t0) * rad0;
                    float x01 = (float) Math.cos(t1) * rad0, z01 = (float) Math.sin(t1) * rad0;
                    float x10 = (float) Math.cos(t0) * rad1, z10 = (float) Math.sin(t0) * rad1;
                    float x11 = (float) Math.cos(t1) * rad1, z11 = (float) Math.sin(t1) * rad1;

                    putVertex(buf, m, x00, y0 * radius, z00, c0);
                    putVertex(buf, m, x01, y0 * radius, z01, c0);
                    putVertex(buf, m, x11, y1 * radius, z11, c1);

                    putVertex(buf, m, x00, y0 * radius, z00, c0);
                    putVertex(buf, m, x11, y1 * radius, z11, c1);
                    putVertex(buf, m, x10, y1 * radius, z10, c1);
                }
            }

            // Звёзды на верхнем куполе
            float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;
            float starDist = radius * 0.94f;
            float starOpacity = nightOrStorm ? 1.0f : 0.45f;

            for (int i = 0; i < STAR_COUNT; i++) {
                float nx = STAR_X[i], ny = STAR_Y[i], nz = STAR_Z[i];
                float cx = nx * starDist, cy = ny * starDist, cz = nz * starDist;

                // Два перпендикулярных вектора для плоской звезды, повёрнутой к игроку
                float ux = -nz, uy = 0f, uz = nx;
                float uLen = (float) Math.sqrt(ux * ux + uz * uz);
                if (uLen < 0.001f) continue;
                ux /= uLen; uz /= uLen;

                float vx = ny * uz - nz * uy;
                float vy = nz * ux - nx * uz;
                float vz = nx * uy - ny * ux;

                float twinkle = 0.55f + 0.45f * (float) Math.sin(timeSec * 2.2f + STAR_PHASE[i]);
                float sz = STAR_SIZE[i] * (radius / 120.0f);
                int alpha = Math.round(235f * twinkle * starOpacity);
                int starCol = (alpha << 24) | 0xE6F4FF;

                float ax = cx - (ux + vx) * sz, ay = cy - (uy + vy) * sz, az = cz - (uz + vz) * sz;
                float bx = cx + (ux - vx) * sz, by = cy + (uy - vy) * sz, bz = cz + (uz - vz) * sz;
                float dx = cx + (ux + vx) * sz, dy = cy + (uy + vy) * sz, dz = cz + (uz + vz) * sz;
                float ex = cx - (ux - vx) * sz, ey = cy - (uy - vy) * sz, ez = cz - (uz - vz) * sz;

                putVertex(buf, m, ax, ay, az, starCol);
                putVertex(buf, m, bx, by, bz, starCol);
                putVertex(buf, m, dx, dy, dz, starCol);

                putVertex(buf, m, ax, ay, az, starCol);
                putVertex(buf, m, dx, dy, dz, starCol);
                putVertex(buf, m, ex, ey, ez, starCol);
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) {
                BufferRenderer.drawWithGlobalProgram(built);
            }
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static int skyColorAt(float y, float fr, float fg, float fb, float midMult, float zenMult) {
        if (y <= 0.02f) {
            return packRgb(fr, fg, fb);
        }
        float r, g, b;
        if (y < 0.35f) {
            float t = (y - 0.02f) / 0.33f;
            float m = 1.0f + (midMult - 1.0f) * t;
            r = fr * m;
            g = fg * m;
            b = fb * m;
        } else {
            float t = Math.min(1.0f, (y - 0.35f) / 0.65f);
            float m = midMult + (zenMult - midMult) * t;
            r = fr * m;
            g = fg * m;
            b = Math.min(1.0f, fb * m + 0.04f * t);
        }
        return packRgb(r, g, b);
    }

    private static int packRgb(float r, float g, float b) {
        int ri = Math.max(0, Math.min(255, Math.round(r * 255f)));
        int gi = Math.max(0, Math.min(255, Math.round(g * 255f)));
        int bi = Math.max(0, Math.min(255, Math.round(b * 255f)));
        return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
    }

    private static void putVertex(BufferBuilder buf, Matrix4f m, float x, float y, float z, int argb) {
        buf.vertex(m, x, y, z).color(
                (argb >>> 16) & 0xFF,
                (argb >>> 8) & 0xFF,
                argb & 0xFF,
                (argb >>> 24) & 0xFF
        );
    }
}