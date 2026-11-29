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

public final class ChinaHatRenderer {
    private ChinaHatRenderer() {}

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.chinaHat) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || matrices == null) return;
        if (client.options.getPerspective().isFirstPerson()) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();

        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y
                + player.getHeight() + (player.isSneaking() ? 0.03 : 0.07);
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;

        int base = SnowlessClient.CONFIG.getHatColor();
        int br = (base >> 16) & 0xFF;
        int bg = (base >> 8) & 0xFF;
        int bb = base & 0xFF;

        // Плотный верх, насыщенный основной цвет и тёмная подкладка для объёма
        int topR = lerpInt(br, 255, 0.48f), topG = lerpInt(bg, 255, 0.48f), topB = lerpInt(bb, 255, 0.48f);
        int rimR = lerpInt(br, 255, 0.72f), rimG = lerpInt(bg, 255, 0.72f), rimB = lerpInt(bb, 255, 0.72f);
        int underR = Math.round(br * 0.45f), underG = Math.round(bg * 0.45f), underB = Math.round(bb * 0.45f);

       float radius = 0.62f;
        float height = 0.33f;
        int segments = 48;
        float op = SnowlessClient.CONFIG.getHatOpacity();

        int underTopA = Math.round(220 * op);
        int underBotA = Math.round(200 * op);
        int coneTopA = Math.round(240 * op);
        int coneBotA = Math.round(222 * op);
        int rimInA = Math.round(245 * op);
        int rimOutA = Math.round(235 * op);

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        matrices.translate(px, py, pz);
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();

            // 1. Внутренняя подкладка конуса
            BufferBuilder underBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
            underBuf.vertex(m, 0f, height - 0.015f, 0f).color(underR, underG, underB, underTopA);
            for (int i = 0; i <= segments; i++) {
                float a = (float) (i * 2.0 * Math.PI / segments);
                underBuf.vertex(m, (float) Math.cos(a) * (radius - 0.01f), -0.004f, (float) Math.sin(a) * (radius - 0.01f))
                        .color(underR, underG, underB, underBotA);
            }
            BuiltBuffer underBuilt = underBuf.endNullable();
            if (underBuilt != null) BufferRenderer.drawWithGlobalProgram(underBuilt);

            // 2. Внешний конус шляпы
            BufferBuilder coneBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
            coneBuf.vertex(m, 0f, height, 0f).color(topR, topG, topB, coneTopA);
            for (int i = 0; i <= segments; i++) {
                float a = (float) (i * 2.0 * Math.PI / segments);
                coneBuf.vertex(m, (float) Math.cos(a) * radius, 0f, (float) Math.sin(a) * radius)
                        .color(br, bg, bb, coneBotA);
            }
            BuiltBuffer coneBuilt = coneBuf.endNullable();
            if (coneBuilt != null) BufferRenderer.drawWithGlobalProgram(coneBuilt);

            // 3. Светящийся ободок по краю
            BufferBuilder rimBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
            for (int i = 0; i <= segments; i++) {
                float a = (float) (i * 2.0 * Math.PI / segments);
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                rimBuf.vertex(m, cos * (radius - 0.032f), 0.004f, sin * (radius - 0.032f)).color(rimR, rimG, rimB, rimInA);
                rimBuf.vertex(m, cos * (radius + 0.014f), -0.002f, sin * (radius + 0.014f)).color(rimR, rimG, rimB, rimOutA);
            }
            BuiltBuffer rimBuilt = rimBuf.endNullable();
            if (rimBuilt != null) BufferRenderer.drawWithGlobalProgram(rimBuilt);
        } finally {
            
            matrices.pop();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static int lerpInt(int a, int b, float t) {
        return Math.round(a + (b - a) * t);
    }
}