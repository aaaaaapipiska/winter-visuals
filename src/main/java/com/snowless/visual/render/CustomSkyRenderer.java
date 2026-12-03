package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.ui.GlassUi;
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
    private static final int STAR_COUNT = 240;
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
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.customSky) return;
        int skyMode = cfg.getSkyMode(); // 0=Погода, 1=Свой цвет, 2=Градиент, 3=Custom
        if (skyMode == 3) return;       // Custom пока оставляем пустым на доработку

        MinecraftClient client = MinecraftClient.getInstance();
        MatrixStack matrices = context.matrixStack();
        if (client.world == null || matrices == null) return;

        float viewDist = client.options.getClampedViewDistance() * 16.0f;
        float radius = Math.max(95.0f, viewDist * 2.2f);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        // 3 цвета купола: горизонт (bot), середина (mid), зенит (top)
        int cBot, cMid, cTop;
        float starOpacity;

        if (skyMode == 1) {
            // Свой цвет (из палитры)
            int base = cfg.skySolidColor & 0x00FFFFFF;
            cBot = 0xFF000000 | GlassUi.brighten(base, 0.18f);
            cMid = 0xFF000000 | base;
            cTop = 0xFF000000 | GlassUi.darken(base, 0.45f);
            starOpacity = 0.65f;
        } else if (skyMode == 2) {
            // Градиент (до 3 цветов с плавным линейным переливом)
            float shift = 0.5f + 0.5f * (float) Math.sin(timeSec * 0.35f);
            int g1 = 0xFF000000 | (cfg.skyGradColor1 & 0x00FFFFFF);
            int g2 = 0xFF000000 | (cfg.skyGradColor2 & 0x00FFFFFF);
            int g3 = 0xFF000000 | (cfg.skyGradColor3 & 0x00FFFFFF);
            cBot = GlassUi.lerpColor(g1, g2, shift * 0.35f);
            cMid = GlassUi.lerpColor(g2, g3, shift * 0.35f);
            cTop = GlassUi.lerpColor(g3, g1, shift * 0.25f);
            starOpacity = 0.72f;
        } else {
            // 0: Зависит от локальной погоды и времени суток
            int wMode = cfg.weatherEnabled ? cfg.getWeatherMode() : 0;
            boolean isNight = cfg.timeMode == 2 || cfg.stormMood;
            boolean isSunset = cfg.timeMode == 3 || cfg.timeMode == 4;

            if (wMode == 1) { // Дождь
                cBot = 0xFF47556B; cMid = 0xFF2D394E; cTop = 0xFF1A2232; starOpacity = 0.18f;
            } else if (wMode == 2) { // Снег
                cBot = 0xFF8AA1BA; cMid = 0xFF5A718B; cTop = 0xFF2E3F57; starOpacity = 0.35f;
            } else if (wMode == 3) { // Гроза + вспышка от молнии
                float fl = WeatherRenderer.getLightningFlash();
                cBot = GlassUi.lerpColor(0xFF242B3B, 0xFF9EC5FF, fl * 0.55f);
                cMid = GlassUi.lerpColor(0xFF151B28, 0xFF6B96D8, fl * 0.50f);
                cTop = GlassUi.lerpColor(0xFF0B0E18, 0xFF3E5E96, fl * 0.45f);
                starOpacity = 0.12f;
            } else if (isNight) { // Ясная ночь
                cBot = 0xFF162238; cMid = 0xFF0C1426; cTop = 0xFF050814; starOpacity = 1.0f;
            } else if (isSunset) { // Закат / Рассвет
                cBot = 0xFFE8865A; cMid = 0xFF7B4A7E; cTop = 0xFF1E2248; starOpacity = 0.55f;
            } else { // Ясный день
                cBot = 0xFFA4D8FF; cMid = 0xFF5EA8F0; cTop = 0xFF2B6BD6; starOpacity = 0.0f;
            }
        }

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

                int col0 = sampleDome(y0, cBot, cMid, cTop);
                int col1 = sampleDome(y1, cBot, cMid, cTop);

                for (int s = 0; s < sectors; s++) {
                    float t0 = (float) (2.0 * Math.PI * s / sectors);
                    float t1 = (float) (2.0 * Math.PI * (s + 1) / sectors);

                    float x00 = (float) Math.cos(t0) * rad0, z00 = (float) Math.sin(t0) * rad0;
                    float x01 = (float) Math.cos(t1) * rad0, z01 = (float) Math.sin(t1) * rad0;
                    float x10 = (float) Math.cos(t0) * rad1, z10 = (float) Math.sin(t0) * rad1;
                    float x11 = (float) Math.cos(t1) * rad1, z11 = (float) Math.sin(t1) * rad1;

                    putVertex(buf, m, x00, y0 * radius, z00, col0);
                    putVertex(buf, m, x01, y0 * radius, z01, col0);
                    putVertex(buf, m, x11, y1 * radius, z11, col1);

                    putVertex(buf, m, x00, y0 * radius, z00, col0);
                    putVertex(buf, m, x11, y1 * radius, z11, col1);
                    putVertex(buf, m, x10, y1 * radius, z10, col1);
                }
            }

            if (starOpacity > 0.02f) {
                float starDist = radius * 0.94f;
                for (int i = 0; i < STAR_COUNT; i++) {
                    float nx = STAR_X[i], ny = STAR_Y[i], nz = STAR_Z[i];
                    float cx = nx * starDist, cy = ny * starDist, cz = nz * starDist;

                    float ux = -nz, uz = nx;
                    float uLen = (float) Math.sqrt(ux * ux + uz * uz);
                    if (uLen < 0.001f) continue;
                    ux /= uLen; uz /= uLen;

                    float vx = ny * uz, vy = nz * ux - nx * uz, vz = -ny * ux;
                    float twinkle = 0.55f + 0.45f * (float) Math.sin(timeSec * 2.2f + STAR_PHASE[i]);
                    float sz = STAR_SIZE[i] * (radius / 120.0f);
                    int starCol = (Math.round(235f * twinkle * starOpacity) << 24) | 0xE6F4FF;

                    putVertex(buf, m, cx - (ux + vx) * sz, cy - vy * sz, cz - (uz + vz) * sz, starCol);
                    putVertex(buf, m, cx + (ux - vx) * sz, cy - vy * sz, cz + (uz - vz) * sz, starCol);
                    putVertex(buf, m, cx + (ux + vx) * sz, cy + vy * sz, cz + (uz + vz) * sz, starCol);

                    putVertex(buf, m, cx - (ux + vx) * sz, cy - vy * sz, cz - (uz + vz) * sz, starCol);
                    putVertex(buf, m, cx + (ux + vx) * sz, cy + vy * sz, cz + (uz + vz) * sz, starCol);
                    putVertex(buf, m, cx - (ux - vx) * sz, cy + vy * sz, cz - (uz - vz) * sz, starCol);
                }
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static int sampleDome(float y, int cBot, int cMid, int cTop) {
        if (y <= 0.02f) return cBot;
        if (y < 0.42f) return GlassUi.lerpColor(cBot, cMid, (y - 0.02f) / 0.40f);
        return GlassUi.lerpColor(cMid, cTop, Math.min(1.0f, (y - 0.42f) / 0.58f));
    }

    private static void putVertex(BufferBuilder buf, Matrix4f m, float x, float y, float z, int argb) {
        buf.vertex(m, x, y, z).color((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF);
    }
}