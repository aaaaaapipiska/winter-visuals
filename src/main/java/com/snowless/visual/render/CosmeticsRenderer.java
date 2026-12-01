package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.InspectCamera;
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
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

public final class CosmeticsRenderer {
    private CosmeticsRenderer() {}

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        boolean drawHalo = SnowlessClient.CONFIG.halo;
        boolean drawWings = SnowlessClient.CONFIG.wings;
        if (!drawHalo && !drawWings) return;

        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || matrices == null) return;

        // Не рисуем в 1-м лице, но показываем в F5 и во время осмотра камеры на V
        if (client.options.getPerspective().isFirstPerson() && !InspectCamera.isRendering()) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y;
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;
        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (drawHalo) {
                renderHalo(matrices, player, px, py, pz, timeSec);
            }
            if (drawWings) {
                renderWings(matrices, player, px, py, pz, bodyYaw, timeSec);
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== НИМБ НАД ГОЛОВОЙ ====================
    private static void renderHalo(MatrixStack matrices, ClientPlayerEntity player,
                                   double px, double py, double pz, float timeSec) {
        int col = SnowlessClient.CONFIG.getHaloColor();
        int r = (col >> 16) & 0xFF;
        int g = (col >> 8) & 0xFF;
        int b = col & 0xFF;

        float hover = (float) Math.sin(timeSec * 2.8f) * 0.032f;
        float haloY = player.getHeight() + (player.isSneaking() ? 0.16f : 0.24f) + hover;
        float ringR = 0.34f;

        matrices.push();
        matrices.translate(px, py + haloY, pz);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 1.1f));
        // Едва заметный благородный наклон нимба
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(5.0f * (float) Math.sin(timeSec * 1.4f)));

        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        // Внешний мягкий ореол + основное кольцо + яркий белый сердечник
        drawHaloTorus(buf, m, ringR, 0.075f, r, g, b, 85);
        drawHaloTorus(buf, m, ringR, 0.036f, r, g, b, 215);
        drawHaloTorus(buf, m, ringR, 0.016f, 255, 255, 255, 245);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        matrices.pop();
    }

    private static void drawHaloTorus(BufferBuilder buf, Matrix4f m, float majorR, float tubeR,
                                      int r, int g, int b, int a) {
        int segs = 36;
        // Рисуем 3D-ленту из 4 граней (верх, низ, внешняя, внутренняя)
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            float rIn = majorR - tubeR;
            float rOut = majorR + tubeR;
            float h = tubeR * 0.55f;

            // Верхняя и нижняя плоскости кольца
            quad(buf, m, c0 * rIn, h, s0 * rIn, c0 * rOut, h, s0 * rOut, c1 * rOut, h, s1 * rOut, c1 * rIn, h, s1 * rIn, r, g, b, a);
            quad(buf, m, c0 * rIn, -h, s0 * rIn, c1 * rIn, -h, s1 * rIn, c1 * rOut, -h, s1 * rOut, c0 * rOut, -h, s0 * rOut, r, g, b, a);
            // Внешняя и внутренняя стенки
            quad(buf, m, c0 * rOut, -h, s0 * rOut, c0 * rOut, h, s0 * rOut, c1 * rOut, h, s1 * rOut, c1 * rOut, -h, s1 * rOut, r, g, b, a);
            quad(buf, m, c0 * rIn, -h, s0 * rIn, c1 * rIn, -h, s1 * rIn, c1 * rIn, h, s1 * rIn, c0 * rIn, h, s0 * rIn, r, g, b, a);
        }
    }

    // ==================== КРЫЛЬЯ (АНГЕЛ / ДЕМОН / КРИСТАЛЛ) ====================
    private static void renderWings(MatrixStack matrices, ClientPlayerEntity player,
                                    double px, double py, double pz, float bodyYaw, float timeSec) {
        int style = SnowlessClient.CONFIG.getWingsStyle();
        int col = SnowlessClient.CONFIG.getWingsColor();
        float scale = SnowlessClient.CONFIG.getWingsScale();

        int r = (col >> 16) & 0xFF;
        int g = (col >> 8) & 0xFF;
        int b = col & 0xFF;
        boolean darkColor = (r + g + b) < 110;

        // Плавный взмах ускоряется при беге или прыжке
        double speedSq = player.getVelocity().horizontalLengthSquared();
        float flapSpeed = (speedSq > 0.015 || !player.isOnGround()) ? 5.2f : 2.3f;
        float flapAmp = (speedSq > 0.015 || !player.isOnGround()) ? 17.5f : 8.0f;
        float flapDeg = (float) Math.sin(timeSec * flapSpeed) * flapAmp;

        float backY = player.isSneaking() ? 0.92f : 1.18f;

        matrices.push();
        matrices.translate(px, py + backY, pz);
        // Разворачиваем локальные оси точно по спине игрока (+Z = назад за спину, +-X = влево/вправо)
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
        if (player.isSneaking()) {
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(22.0f));
        }
        matrices.translate(0.0f, 0.0f, 0.17f);
        matrices.scale(scale, scale, scale);

        if (darkColor) {
            RenderSystem.defaultBlendFunc();
        } else {
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        }

        // Рисуем симметрично правое (+1) и левое (-1) крыло
        for (int side : new int[]{-1, 1}) {
            matrices.push();
            matrices.translate(side * 0.07f, 0.0f, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (-26.0f - flapDeg)));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (flapDeg * 0.18f)));

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 0) {
                drawAngelWing(buf, m, side, r, g, b, darkColor);
            } else if (style == 1) {
                drawDemonWing(buf, m, side, r, g, b, darkColor);
            } else {
                drawCrystalWing(buf, m, side, r, g, b, timeSec, darkColor);
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            matrices.pop();
        }

        matrices.pop();
    }

    // Стиль 0: Ангельские многослойные перьевые крылья
    private static void drawAngelWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, boolean dark) {
        int wr = dark ? 90 : Math.min(255, r + (255 - r) * 2 / 3);
        int wg = dark ? 95 : Math.min(255, g + (255 - g) * 2 / 3);
        int wb = dark ? 115 : Math.min(255, b + (255 - b) * 2 / 3);
        int mainA = dark ? 215 : 175;
        int glowA = dark ? 120 : 85;

        // Верхняя изящная дуга крыла (плечо -> вершина)
        float[][] spine = {
                {0.00f,  0.04f, 0.00f},
                {0.26f,  0.34f, 0.05f},
                {0.62f,  0.48f, 0.11f},
                {0.96f,  0.38f, 0.17f},
                {1.16f,  0.16f, 0.22f}
        };

        // Перья веером вниз и в сторону от дуги
        int featherCount = 7;
        for (int i = 0; i < featherCount; i++) {
            float t = (float) i / (float) (featherCount - 1);
            int idx = Math.min(spine.length - 2, (int) (t * (spine.length - 1)));
            float localT = (t * (spine.length - 1)) - idx;

            float rx = MathHelper.lerp(localT, spine[idx][0], spine[idx + 1][0]);
            float ry = MathHelper.lerp(localT, spine[idx][1], spine[idx + 1][1]);
            float rz = MathHelper.lerp(localT, spine[idx][2], spine[idx + 1][2]);

            float featherLen = 0.56f + (float) Math.sin(t * Math.PI) * 0.42f;
            float tipX = rx + 0.16f + t * 0.22f;
            float tipY = ry - featherLen;
            float tipZ = rz + 0.08f;

            float halfW = 0.115f - t * 0.025f;
            float midX = (rx + tipX) * 0.5f;
            float midY = (ry + tipY) * 0.5f;
            float midZ = (rz + tipZ) * 0.5f;

            // Внешний мягкий ореол пера
            drawFeatherDiamond(buf, m, side, rx, ry, rz, midX, midY, midZ, tipX, tipY, tipZ, halfW * 1.42f, r, g, b, glowA);
            // Основное перо с переходом к светлому основанию
            drawFeatherDiamond(buf, m, side, rx, ry, rz, midX, midY, midZ, tipX, tipY, tipZ, halfW, wr, wg, wb, mainA);
        }

        // Светлая верхняя кость-дуга
        for (int i = 0; i < spine.length - 1; i++) {
            float[] a = spine[i], c = spine[i + 1];
            quad(buf, m,
                    side * a[0], a[1] + 0.045f, a[2],
                    side * a[0], a[1] - 0.045f, a[2],
                    side * c[0], c[1] - 0.035f, c[2],
                    side * c[0], c[1] + 0.035f, c[2],
                    wr, wg, wb, Math.min(240, mainA + 45));
        }
    }

    private static void drawFeatherDiamond(BufferBuilder buf, Matrix4f m, int side,
                                           float rx, float ry, float rz,
                                           float mx, float my, float mz,
                                           float tx, float ty, float tz,
                                           float halfW, int r, int g, int b, int a) {
        buf.vertex(m, side * rx, ry, rz).color(r, g, b, a);
        buf.vertex(m, side * (mx - halfW), my, mz).color(r, g, b, a);
        buf.vertex(m, side * tx, ty, tz).color(r, g, b, a / 4);

        buf.vertex(m, side * rx, ry, rz).color(r, g, b, a);
        buf.vertex(m, side * tx, ty, tz).color(r, g, b, a / 4);
        buf.vertex(m, side * (mx + halfW), my, mz).color(r, g, b, a);
    }

    // Стиль 1: Острые крылья демона (перепонки + заострённый каркас)
    private static void drawDemonWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, boolean dark) {
        int memA = dark ? 190 : 120;
        int ribA = dark ? 245 : 225;
        int ribR = dark ? 42 : Math.min(255, r + 65);
        int ribG = dark ? 45 : Math.min(255, g + 65);
        int ribB = dark ? 58 : Math.min(255, b + 65);

        float[] root = {0.00f,  0.02f, 0.00f};
        float[] horn = {0.42f,  0.54f, 0.08f};
        float[] tip1 = {1.18f,  0.64f, 0.22f};
        float[] tip2 = {1.06f,  0.04f, 0.20f};
        float[] tip3 = {0.68f, -0.36f, 0.14f};
        float[] tip4 = {0.26f, -0.44f, 0.07f};

        // Полупрозрачная перепонка из 3 острых секций
        tri(buf, m, side, root, horn, tip1, r, g, b, memA);
        tri(buf, m, side, root, tip1, tip2, r, g, b, memA);
        tri(buf, m, side, root, tip2, tip3, r, g, b, memA);
        tri(buf, m, side, root, tip3, tip4, r, g, b, memA);

        // Выступающие острые шипы-рёбра каркаса
        drawWingRib(buf, m, side, root, horn, 0.036f, ribR, ribG, ribB, ribA);
        drawWingRib(buf, m, side, horn, tip1, 0.032f, ribR, ribG, ribB, ribA);
        drawWingRib(buf, m, side, root, tip2, 0.024f, ribR, ribG, ribB, ribA);
        drawWingRib(buf, m, side, root, tip3, 0.022f, ribR, ribG, ribB, ribA);
        drawWingRib(buf, m, side, root, tip4, 0.020f, ribR, ribG, ribB, ribA);
    }

    // Стиль 2: Парящие кристальные крылья (веер из 5 3D-лезвий кристаллов)
    private static void drawCrystalWing(BufferBuilder buf, Matrix4f m, int side,
                                        int r, int g, int b, float timeSec, boolean dark) {
        float[][] blades = {
                // {baseX, baseY, angleDeg, length, width}
                {0.18f,  0.22f,  34f, 0.86f, 0.095f},
                {0.22f,  0.08f,  14f, 0.94f, 0.095f},
                {0.20f, -0.06f,  -8f, 0.78f, 0.085f},
                {0.16f, -0.18f, -30f, 0.62f, 0.075f},
                {0.12f, -0.28f, -52f, 0.46f, 0.065f}
        };

        int coreA = dark ? 225 : 210;
        int glowA = dark ? 110 : 85;

        for (int i = 0; i < blades.length; i++) {
            float bx = blades[i][0];
            float by = blades[i][1] + (float) Math.sin(timeSec * 3.0f + i * 0.75f) * 0.03f;
            float ang = (float) Math.toRadians(blades[i][2]);
            float len = blades[i][3];
            float w = blades[i][4];

            float dx = (float) Math.cos(ang);
            float dy = (float) Math.sin(ang);
            float px = -dy;
            float py = dx;

            float mx = bx + dx * (len * 0.34f);
            float my = by + dy * (len * 0.34f);
            float tx = bx + dx * len;
            float ty = by + dy * len;

            // Внешнее свечение лезвия
            drawCrystalBlade(buf, m, side, bx, by, mx, my, tx, ty, px, py, w * 1.45f, 0.06f, r, g, b, glowA);
            // Основной 3D-кристалл
            drawCrystalBlade(buf, m, side, bx, by, mx, my, tx, ty, px, py, w, 0.042f, r, g, b, coreA);
            if (!dark) {
                drawCrystalBlade(buf, m, side, bx, by, mx, my, tx, ty, px, py, w * 0.45f, 0.02f, 255, 255, 255, 230);
            }
        }
    }

    private static void drawCrystalBlade(BufferBuilder buf, Matrix4f m, int side,
                                         float bx, float by, float mx, float my, float tx, float ty,
                                         float px, float py, float w, float depth,
                                         int r, int g, int b, int a) {
        float sx = side * bx, smx = side * mx, stx = side * tx;
        float ux = side * (mx + px * w), uy = my + py * w;
        float lx = side * (mx - px * w), ly = my - py * w;

        // Передняя и задняя объёмные грани
        for (float zSign : new float[]{-1f, 1f}) {
            float z = depth * zSign;
            buf.vertex(m, sx, by, 0f).color(r, g, b, a);
            buf.vertex(m, ux, uy, 0f).color(r, g, b, a);
            buf.vertex(m, smx, my, z).color(r, g, b, a);

            buf.vertex(m, sx, by, 0f).color(r, g, b, a);
            buf.vertex(m, smx, my, z).color(r, g, b, a);
            buf.vertex(m, lx, ly, 0f).color(r, g, b, a);

            buf.vertex(m, stx, ty, 0f).color(r, g, b, a);
            buf.vertex(m, smx, my, z).color(r, g, b, a);
            buf.vertex(m, ux, uy, 0f).color(r, g, b, a);

            buf.vertex(m, stx, ty, 0f).color(r, g, b, a);
            buf.vertex(m, lx, ly, 0f).color(r, g, b, a);
            buf.vertex(m, smx, my, z).color(r, g, b, a);
        }
    }

    private static void drawWingRib(BufferBuilder buf, Matrix4f m, int side,
                                    float[] a, float[] b, float halfW, int r, int g, int bl, int alpha) {
        float dx = b[0] - a[0];
        float dy = b[1] - a[1];
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float nx = -dy / len * halfW;
        float ny = dx / len * halfW;

        quad(buf, m,
                side * (a[0] + nx), a[1] + ny, a[2],
                side * (a[0] - nx), a[1] - ny, a[2],
                side * (b[0] - nx * 0.4f), b[1] - ny * 0.4f, b[2],
                side * (b[0] + nx * 0.4f), b[1] + ny * 0.4f, b[2],
                r, g, bl, alpha);
    }

    private static void tri(BufferBuilder buf, Matrix4f m, int side, float[] a, float[] b, float[] c,
                            int r, int g, int bl, int alpha) {
        buf.vertex(m, side * a[0], a[1], a[2]).color(r, g, bl, alpha);
        buf.vertex(m, side * b[0], b[1], b[2]).color(r, g, bl, alpha);
        buf.vertex(m, side * c[0], c[1], c[2]).color(r, g, bl, alpha / 2);
    }

    private static void quad(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }
}