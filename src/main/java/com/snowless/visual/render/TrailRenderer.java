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
    private static final long MAX_AGE_MS = 820L;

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

        // Точка выхода тропы ровно со спины игрока
        float bodyYawDeg = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        double yawRad = Math.toRadians(bodyYawDeg);
        double backOffset = 0.24;
        double backX = px + Math.sin(yawRad) * backOffset;
        double backY = py + (player.isSneaking() ? 0.88 : 1.12);
        double backZ = pz - Math.cos(yawRad) * backOffset;

        long now = System.currentTimeMillis();

        if (!POINTS.isEmpty()) {
            Point last = POINTS.get(POINTS.size() - 1);
            double dx = backX - last.x, dy = backY - last.y, dz = backZ - last.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > 36.0) {
                POINTS.clear();
            } else if (distSq >= 0.005) {
                POINTS.add(new Point(backX, backY, backZ, now));
            }
        } else {
            POINTS.add(new Point(backX, backY, backZ, now));
        }

        while (!POINTS.isEmpty() && now - POINTS.get(0).timeMs > MAX_AGE_MS) {
            POINTS.remove(0);
        }

        float totalLen = 0f;
        int keepFrom = POINTS.size();
        double prevX = backX, prevY = backY, prevZ = backZ;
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

        int baseCol = SnowlessClient.CONFIG.getTrailColor();
        int r = (baseCol >> 16) & 0xFF;
        int g = (baseCol >> 8) & 0xFF;
        int b = baseCol & 0xFF;
        int coreR = Math.round(r + (255 - r) * 0.55f);
        int coreG = Math.round(g + (255 - g) * 0.55f);
        int coreB = Math.round(b + (255 - b) * 0.55f);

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

            // 1. Верхняя полупрозрачная вуаль шлейфа (от центра спины вверх)
            drawBand(m, count, backX, backY, backZ, cam, now, firstPerson,
                    0.0f, 0.24f, r, g, b, 130, 0);

            // 2. Нижняя полупрозрачная вуаль шлейфа (от центра спины вниз)
            drawBand(m, count, backX, backY, backZ, cam, now, firstPerson,
                    0.0f, -0.24f, r, g, b, 130, 0);

            // 3. Яркая тонкая центральная линия потока
            drawBand(m, count, backX, backY, backZ, cam, now, firstPerson,
                    -0.045f, 0.045f, coreR, coreG, coreB, 210, 210);
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void drawBand(Matrix4f m, int count, double headX, double headY, double headZ,
                                 Vec3d cam, long now, boolean firstPerson,
                                 float yOffA, float yOffB, int r, int g, int b, int alphaA, int alphaB) {
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        for (int i = 0; i <= count; i++) {
            double x = (i == count) ? headX : POINTS.get(i).x;
            double y = (i == count) ? headY : POINTS.get(i).y;
            double z = (i == count) ? headZ : POINTS.get(i).z;
            long ptTime = (i == count) ? now : POINTS.get(i).timeMs;

            float t = (float) i / (float) count; // 0 = конец хвоста, 1 = спина игрока
            float ageFade = Math.max(0f, 1f - (now - ptTime) / (float) MAX_AGE_MS);
            float headFade = (firstPerson && t > 0.78f) ? Math.max(0f, (1f - t) / 0.22f) : 1f;
            float fade = t * t * ageFade * headFade;

            float taper = 0.25f + 0.75f * t;
            float rx = (float) (x - cam.x);
            float ry = (float) (y - cam.y);
            float rz = (float) (z - cam.z);

            buf.vertex(m, rx, ry + yOffA * taper, rz).color(r, g, b, Math.round(alphaA * fade));
            buf.vertex(m, rx, ry + yOffB * taper, rz).color(r, g, b, Math.round(alphaB * fade));
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }
}