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
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

public class TargetEspRenderer {
    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.targetEsp) return;
        LivingEntity target = TargetTracker.getTarget();
        MatrixStack matrices = context.matrixStack();
        if (target == null || matrices == null) return;

        float fade = TargetTracker.getFadeAlpha();
        if (fade <= 0.01f) return;

        Vec3d cam = context.camera().getPos();
        float tickDelta = context.tickCounter().getTickDelta(false);
        double tx = MathHelper.lerp(tickDelta, target.prevX, target.getX()) - cam.x;
        double ty = MathHelper.lerp(tickDelta, target.prevY, target.getY()) - cam.y + target.getHeight() * 0.52;
        double tz = MathHelper.lerp(tickDelta, target.prevZ, target.getZ()) - cam.z;

        float radius = target.getWidth() * 0.95f + 0.30f;
        float time = (System.currentTimeMillis() % 100000L) / 1000.0f;

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        // Первое наклонное белое кольцо
        drawOrbitRing(matrices, tx, ty, tz, radius, 34f, time * 110f, fade);
        // Второе перекрестное кольцо
        drawOrbitRing(matrices, tx, ty, tz, radius * 0.96f, -34f, -time * 130f + 90f, fade);

        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void drawOrbitRing(MatrixStack matrices, double x, double y, double z,
                                      float radius, float tiltDeg, float spinDeg, float fade) {
        matrices.push();
        matrices.translate(x, y, z);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spinDeg));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(tiltDeg));

        Matrix4f mat = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);

        int segments = 40;
        float ribbonHalf = 0.085f;
        for (int i = 0; i < segments; i++) {
            float p1 = (float) i / segments;
            float p2 = (float) (i + 1) / segments;
            float a1 = (float) (p1 * Math.PI * 2.0);
            float a2 = (float) (p2 * Math.PI * 2.0);

            // Плавный «хвост» свечения по кругу, как на видео
            float glow1 = (0.15f + 0.85f * (float) Math.pow(Math.sin(p1 * Math.PI), 1.4)) * fade;
            float glow2 = (0.15f + 0.85f * (float) Math.pow(Math.sin(p2 * Math.PI), 1.4)) * fade;

            float x1 = (float) Math.cos(a1) * radius, z1 = (float) Math.sin(a1) * radius;
            float x2 = (float) Math.cos(a2) * radius, z2 = (float) Math.sin(a2) * radius;

            // Внешняя ледяная аура + яркое белое ядро
            buf.vertex(mat, x1, -ribbonHalf, z1).color(0.72f, 0.92f, 1.0f, 0.0f);
            buf.vertex(mat, x2, -ribbonHalf, z2).color(0.72f, 0.92f, 1.0f, 0.0f);
            buf.vertex(mat, x2, 0f, z2).color(1.0f, 1.0f, 1.0f, glow2 * 0.85f);
            buf.vertex(mat, x1, 0f, z1).color(1.0f, 1.0f, 1.0f, glow1 * 0.85f);

            buf.vertex(mat, x1, 0f, z1).color(1.0f, 1.0f, 1.0f, glow1 * 0.85f);
            buf.vertex(mat, x2, 0f, z2).color(1.0f, 1.0f, 1.0f, glow2 * 0.85f);
            buf.vertex(mat, x2, ribbonHalf, z2).color(0.72f, 0.92f, 1.0f, 0.0f);
            buf.vertex(mat, x1, ribbonHalf, z1).color(0.72f, 0.92f, 1.0f, 0.0f);
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) {
            BufferRenderer.drawWithGlobalProgram(built);
        }
        matrices.pop();
    }
}