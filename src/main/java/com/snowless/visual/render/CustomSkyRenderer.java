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
import org.joml.Matrix4f;

import java.util.Random;

public class CustomSkyRenderer {
    private static final int STAR_COUNT = 160;
    private static final float[] STAR_X = new float[STAR_COUNT];
    private static final float[] STAR_Y = new float[STAR_COUNT];
    private static final float[] STAR_Z = new float[STAR_COUNT];
    private static final float[] STAR_SIZE = new float[STAR_COUNT];

    static {
        Random rnd = new Random(202612L);
        for (int i = 0; i < STAR_COUNT; i++) {
            double theta = rnd.nextDouble() * Math.PI * 2.0;
            // Звёзды в верхней полусфере, выше яркой полосы горизонта
            double phi = 0.18 + rnd.nextDouble() * (Math.PI * 0.44);
            STAR_X[i] = (float) (Math.cos(phi) * Math.cos(theta));
            STAR_Y[i] = (float) Math.sin(phi);
            STAR_Z[i] = (float) (Math.cos(phi) * Math.sin(theta));
            STAR_SIZE[i] = 0.45f + rnd.nextFloat() * 0.65f;
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customSky) return;
        MinecraftClient client = MinecraftClient.getInstance();
        MatrixStack matrices = context.matrixStack();
        if (client.world == null || matrices == null) return;

        // Радиус строго за всеми прогруженными чанками, но ближе дальней плоскости отсечения
        int rd = client.options.getClampedViewDistance();
        float radius = Math.max(64.0f, rd * 36.0f);

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f mat = matrices.peek().getPositionMatrix();
        Tessellator tessellator = Tessellator.getInstance();

        // 1. Статичный гладкий зимний купол (тёмный космос сверху -> ледяное белое свечение на горизонте)
        BufferBuilder buf = tessellator.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        int slices = 24;
        float[] pitches = {-1.57f, -0.35f, -0.05f, 0.08f, 0.28f, 0.65f, 1.57f};
        float[][] colors = {
                {0.05f, 0.07f, 0.11f}, // глубокий низ
                {0.62f, 0.72f, 0.84f}, // нижнее свечение
                {0.93f, 0.96f, 1.00f}, // яркий белый горизонт
                {0.88f, 0.94f, 1.00f}, // ледяная кромка
                {0.38f, 0.46f, 0.60f}, // плавный переход
                {0.08f, 0.10f, 0.16f}, // ночное небо
                {0.03f, 0.04f, 0.07f}  // зенит
        };

        for (int p = 0; p < pitches.length - 1; p++) {
            float y1 = (float) Math.sin(pitches[p]) * radius;
            float r1 = (float) Math.cos(pitches[p]) * radius;
            float y2 = (float) Math.sin(pitches[p + 1]) * radius;
            float r2 = (float) Math.cos(pitches[p + 1]) * radius;

            float[] c1 = colors[p];
            float[] c2 = colors[p + 1];

            for (int s = 0; s < slices; s++) {
                float a1 = (float) (s * Math.PI * 2.0 / slices);
                float a2 = (float) ((s + 1) * Math.PI * 2.0 / slices);
                float cos1 = (float) Math.cos(a1), sin1 = (float) Math.sin(a1);
                float cos2 = (float) Math.cos(a2), sin2 = (float) Math.sin(a2);

                buf.vertex(mat, cos1 * r1, y1, sin1 * r1).color(c1[0], c1[1], c1[2], 1.0f);
                buf.vertex(mat, cos2 * r1, y1, sin2 * r1).color(c1[0], c1[1], c1[2], 1.0f);
                buf.vertex(mat, cos2 * r2, y2, sin2 * r2).color(c2[0], c2[1], c2[2], 1.0f);
                buf.vertex(mat, cos1 * r2, y2, sin1 * r2).color(c2[0], c2[1], c2[2], 1.0f);
            }
        }
        BuiltBuffer domeBuilt = buf.endNullable();
        if (domeBuilt != null) {
            BufferRenderer.drawWithGlobalProgram(domeBuilt);
        }

        // 2. Лёгкие статичные звёзды с плавным мерцанием
        float starDist = radius * 0.95f;
        float timeSec = (System.currentTimeMillis() % 60000L) / 1000.0f;
        BufferBuilder starBuf = tessellator.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);

        for (int i = 0; i < STAR_COUNT; i++) {
            float sx = STAR_X[i] * starDist;
            float sy = STAR_Y[i] * starDist;
            float sz = STAR_Z[i] * starDist;
            float size = STAR_SIZE[i] * (starDist / 160.0f);

            // Строим ортогональную плоскость, смотрящую на игрока
            float lenXZ = (float) Math.sqrt(STAR_X[i] * STAR_X[i] + STAR_Z[i] * STAR_Z[i]);
            float rx = lenXZ > 0.001f ? -STAR_Z[i] / lenXZ : 1f;
            float rz = lenXZ > 0.001f ? STAR_X[i] / lenXZ : 0f;

            float ux = -STAR_Y[i] * rz;
            float uy = lenXZ;
            float uz = STAR_Y[i] * rx;

            float twinkle = 0.55f + 0.45f * (float) Math.sin(timeSec * 2.0f + i * 1.7f);

            starBuf.vertex(mat, sx + (-rx - ux) * size, sy + (-uy) * size, sz + (-rz - uz) * size).color(0.95f, 0.98f, 1.0f, twinkle);
            starBuf.vertex(mat, sx + (rx - ux) * size, sy + (-uy) * size, sz + (rz - uz) * size).color(0.95f, 0.98f, 1.0f, twinkle);
            starBuf.vertex(mat, sx + (rx + ux) * size, sy + (uy) * size, sz + (rz + uz) * size).color(0.95f, 0.98f, 1.0f, twinkle);
            starBuf.vertex(mat, sx + (-rx + ux) * size, sy + (uy) * size, sz + (-rz + uz) * size).color(0.95f, 0.98f, 1.0f, twinkle);
        }

        BuiltBuffer starBuilt = starBuf.endNullable();
        if (starBuilt != null) {
            BufferRenderer.drawWithGlobalProgram(starBuilt);
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }
}