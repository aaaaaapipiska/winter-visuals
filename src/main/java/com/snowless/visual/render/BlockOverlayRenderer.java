package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.joml.Matrix4f;

public final class BlockOverlayRenderer {
    private BlockOverlayRenderer() {}

    public static boolean render(WorldRenderContext context, HitResult hitResult) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.blockOverlay) return true;
        if (hitResult == null || hitResult.getType() != HitResult.Type.BLOCK) return true;

        ClientWorld world = context.world();
        MatrixStack matrices = context.matrixStack();
        if (world == null || matrices == null) return true;

        BlockPos pos = ((BlockHitResult) hitResult).getBlockPos();
        BlockState state = world.getBlockState(pos);
        if (state.isAir()) return true;

        Entity focused = context.camera().getFocusedEntity();
        ShapeContext shapeCtx = focused != null ? ShapeContext.of(focused) : ShapeContext.absent();
        VoxelShape shape = state.getOutlineShape(world, pos, shapeCtx);
        if (shape.isEmpty()) return true;

        Vec3d cam = context.camera().getPos();
        int c1 = SnowlessClient.CONFIG.getPaletteStart();
        int c2 = SnowlessClient.CONFIG.getPaletteEnd();
        float phase = (float) ((System.currentTimeMillis() % 3200L) / 3200.0 * Math.PI * 2.0);

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        matrices.translate(pos.getX() - cam.x, pos.getY() - cam.y, pos.getZ() - cam.z);

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();

            // Проход 1: переливающаяся полупрозрачная заливка граней
            BufferBuilder fillBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            shape.forEachBox((x1, y1, z1, x2, y2, z2) -> {
                float e = 0.0025f;
                drawGradientBoxFaces(fillBuf, m,
                        (float) x1 - e, (float) y1 - e, (float) z1 - e,
                        (float) x2 + e, (float) y2 + e, (float) z2 + e,
                        c1, c2, phase, 72);
            });
            BuiltBuffer fillBuilt = fillBuf.endNullable();
            if (fillBuilt != null) BufferRenderer.drawWithGlobalProgram(fillBuilt);

            // Проход 2: яркий переливающийся контур по рёбрам
            BufferBuilder lineBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
            shape.forEachBox((x1, y1, z1, x2, y2, z2) -> {
                float e = 0.0032f;
                drawGradientBoxLines(lineBuf, m,
                        (float) x1 - e, (float) y1 - e, (float) z1 - e,
                        (float) x2 + e, (float) y2 + e, (float) z2 + e,
                        c1, c2, phase, 240);
            });
            BuiltBuffer lineBuilt = lineBuf.endNullable();
            if (lineBuilt != null) BufferRenderer.drawWithGlobalProgram(lineBuilt);
        } finally {
            matrices.pop();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }

        // Отменяем стандартную чёрную рамку Minecraft
        return false;
    }

    private static void drawGradientBoxFaces(BufferBuilder buf, Matrix4f m,
                                             float x1, float y1, float z1,
                                             float x2, float y2, float z2,
                                             int c1, int c2, float phase, int alpha) {
        // Низ
        quad(buf, m, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, c1, c2, phase, alpha);
        // Верх
        quad(buf, m, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, c1, c2, phase, alpha);
        // Север (-Z)
        quad(buf, m, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1, c1, c2, phase, alpha);
        // Юг (+Z)
        quad(buf, m, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, c1, c2, phase, alpha);
        // Запад (-X)
        quad(buf, m, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, c1, c2, phase, alpha);
        // Восток (+X)
        quad(buf, m, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2, c1, c2, phase, alpha);
    }

    private static void drawGradientBoxLines(BufferBuilder buf, Matrix4f m,
                                             float x1, float y1, float z1,
                                             float x2, float y2, float z2,
                                             int c1, int c2, float phase, int alpha) {
        // Нижний квадрат
        line(buf, m, x1, y1, z1, x2, y1, z1, c1, c2, phase, alpha);
        line(buf, m, x2, y1, z1, x2, y1, z2, c1, c2, phase, alpha);
        line(buf, m, x2, y1, z2, x1, y1, z2, c1, c2, phase, alpha);
        line(buf, m, x1, y1, z2, x1, y1, z1, c1, c2, phase, alpha);
        // Верхний квадрат
        line(buf, m, x1, y2, z1, x2, y2, z1, c1, c2, phase, alpha);
        line(buf, m, x2, y2, z1, x2, y2, z2, c1, c2, phase, alpha);
        line(buf, m, x2, y2, z2, x1, y2, z2, c1, c2, phase, alpha);
        line(buf, m, x1, y2, z2, x1, y2, z1, c1, c2, phase, alpha);
        // Вертикальные рёбра
        line(buf, m, x1, y1, z1, x1, y2, z1, c1, c2, phase, alpha);
        line(buf, m, x2, y1, z1, x2, y2, z1, c1, c2, phase, alpha);
        line(buf, m, x2, y1, z2, x2, y2, z2, c1, c2, phase, alpha);
        line(buf, m, x1, y1, z2, x1, y2, z2, c1, c2, phase, alpha);
    }

    private static void quad(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             int c1, int c2, float phase, int alpha) {
        putWaveVertex(buf, m, ax, ay, az, c1, c2, phase, alpha);
        putWaveVertex(buf, m, bx, by, bz, c1, c2, phase, alpha);
        putWaveVertex(buf, m, cx, cy, cz, c1, c2, phase, alpha);

        putWaveVertex(buf, m, ax, ay, az, c1, c2, phase, alpha);
        putWaveVertex(buf, m, cx, cy, cz, c1, c2, phase, alpha);
        putWaveVertex(buf, m, dx, dy, dz, c1, c2, phase, alpha);
    }

    private static void line(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             int c1, int c2, float phase, int alpha) {
        putWaveVertex(buf, m, ax, ay, az, c1, c2, phase, alpha);
        putWaveVertex(buf, m, bx, by, bz, c1, c2, phase, alpha);
    }

    private static void putWaveVertex(BufferBuilder buf, Matrix4f m,
                                      float x, float y, float z,
                                      int c1, int c2, float phase, int alpha) {
        float wave = 0.5f + 0.5f * (float) Math.sin(phase + (x + y * 1.35f + z) * 2.5f);
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int r = Math.round(r1 + (r2 - r1) * wave);
        int g = Math.round(g1 + (g2 - g1) * wave);
        int b = Math.round(b1 + (b2 - b1) * wave);
        buf.vertex(m, x, y, z).color(r, g, b, alpha);
    }
}