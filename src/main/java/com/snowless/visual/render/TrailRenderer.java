package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

public final class TrailRenderer {
    private static final float MAX_LENGTH_BLOCKS = 3.6f;
    private static final long MAX_AGE_MS = 850L;

    private static class Point {
        final double x, y, z;
        final long timeMs;

        Point(double x, double y, double z, long timeMs) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.timeMs = timeMs;
        }
    }

    private static final List<Point> POINTS = new ArrayList<>();
    private static Object lastWorldRef = null;

    private TrailRenderer() {}

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.playerTrail) {
            POINTS.clear();
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || client.world == null || matrices == null) {
            POINTS.clear();
            return;
        }

        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            POINTS.clear();
        }

        float tickDelta = context.tickCounter().getTickDelta(false);
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX());
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY());
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ());
        long now = System.currentTimeMillis();

        // Сброс при телепорте
        if (!POINTS.isEmpty()) {
            Point last = POINTS.get(POINTS.size() - 1);
            double dx = px - last.x, dy = py - last.y, dz = pz - last.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > 36.0) {
                POINTS.clear();
            } else if (distSq >= 0.0064) { // новая точка каждые ~0.08 блока
                POINTS.add(new Point(px, py, pz, now));
            }
        } else {
            POINTS.add(new Point(px, py, pz, now));
        }

        // Убираем старые точки, чтобы шлейф плавно таял при остановке
        while (!POINTS.isEmpty() && now - POINTS.get(0).timeMs > MAX_AGE_MS) {
            POINTS.remove(0);
        }

        // Ограничиваем длину тропы до 3–4 блоков
        float totalLen = 0f;
        int keepFrom = POINTS.size();
        double prevX = px, prevY = py, prevZ = pz;
        for (int i = POINTS.size() - 1; i >= 0; i--) {
            Point p = POINTS.get(i);
            float seg = (float) Math.sqrt((prevX - p.x) * (prevX - p.x) + (prevY - p.y) * (prevY - p.y) + (prevZ - p.z) * (prevZ - p.z));
            totalLen += seg;
            prevX = p.x; prevY = p.y; prevZ = p.z;
            keepFrom = i;
            if (totalLen >= MAX_LENGTH_BLOCKS) break;
        }
        if (keepFrom > 0) {
            POINTS.subList(0, keepFrom).clear();
        }

        if (POINTS.size() < 2) return;

        Vec3d cam = context.camera().getPos();
        boolean firstPerson = client.options.getPerspective().isFirstPerson();
        float ribbonH = player.isSneaking() ? 1.05f : 1.35f;

        int c1 = SnowlessClient.CONFIG.getPaletteStart();
        int c2 = SnowlessClient.CONFIG.getPaletteEnd();
        float phase = (float) ((now % 2800L) / 2800.0 * Math.PI * 2.0);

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
            int count = POINTS.size();

            // 1. Полупрозрачная вертикальная шлейф-лента с мягким растворением кверху
            BufferBuilder veil = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
            for (int i = 0; i <= count; i++) {
                double x = (i == count) ? px : POINTS.get(i).x;
                double y = (i == count) ? py : POINTS.get(i).y;
                double z = (i == count) ? pz : POINTS.get(i).z;
                long ptTime = (i == count) ? now : POINTS.get(i).timeMs;

                float t = (float) i / (float) count; // 0 = хвост, 1 = у игрока
                float ageFade = Math.max(0f, 1f - (now - ptTime) / (float) MAX_AGE_MS);
                float headFade = (firstPerson && t > 0.84f) ? Math.max(0f, (1f - t) / 0.16f) : 1f;
                float alphaFactor = t * t * ageFade * headFade;

                int col = waveColor(c1, c2, phase - t * 3.2f);
                int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

                float rx = (float) (x - cam.x);
                float ry = (float) (y - cam.y);
                float rz = (float) (z - cam.z);

                veil.vertex(m, rx, ry + 0.04f, rz).color(r, g, b, Math.round(135f * alphaFactor));
                veil.vertex(m, rx, ry + ribbonH, rz).color(r, g, b, 0);
            }
            BuiltBuffer veilBuilt = veil.endNullable();
            if (veilBuilt != null) BufferRenderer.drawWithGlobalProgram(veilBuilt);

            // 2. Яркая тонкая светящаяся кромка внизу тропы
            BufferBuilder baseEdge = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
            for (int i = 0; i <= count; i++) {
                double x = (i == count) ? px : POINTS.get(i).x;
                double y = (i == count) ? py : POINTS.get(i).y;
                double z = (i == count) ? pz : POINTS.get(i).z;
                long ptTime = (i == count) ? now : POINTS.get(i).timeMs;

                float t = (float) i / (float) count;
                float ageFade = Math.max(0f, 1f - (now - ptTime) / (float) MAX_AGE_MS);
                float headFade = (firstPerson && t > 0.84f) ? Math.max(0f, (1f - t) / 0.16f) : 1f;
                float alphaFactor = t * ageFade * headFade;

                int col = waveColor(c1, c2, phase - t * 3.2f);
                int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

                float rx = (float) (x - cam.x);
                float ry = (float) (y - cam.y);
                float rz = (float) (z - cam.z);

                baseEdge.vertex(m, rx, ry + 0.03f, rz).color(r, g, b, Math.round(220f * alphaFactor));
                baseEdge.vertex(m, rx, ry + 0.14f, rz).color(r, g, b, Math.round(60f * alphaFactor));
            }
            BuiltBuffer edgeBuilt = baseEdge.endNullable();
            if (edgeBuilt != null) BufferRenderer.drawWithGlobalProgram(edgeBuilt);
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static int waveColor(int c1, int c2, float angle) {
        float w = 0.5f + 0.5f * (float) Math.sin(angle);
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int r = Math.round(r1 + (r2 - r1) * w);
        int g = Math.round(g1 + (g2 - g1) * w);
        int b = Math.round(b1 + (b2 - b1) * w);
        return (r << 16) | (g << 8) | b;
    }
}