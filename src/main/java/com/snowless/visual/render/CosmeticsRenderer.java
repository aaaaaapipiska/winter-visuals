package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.ClickGuiScreen;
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
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

public final class CosmeticsRenderer {
    private CosmeticsRenderer() {}

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || matrices == null) return;

        if (client.options.getPerspective().isFirstPerson() && !InspectCamera.isRendering()) return;

        int wingsStyle = SnowlessClient.CONFIG.getWingsStyle();
        int hatStyle = SnowlessClient.CONFIG.getHatStyle();
        int capeStyle = SnowlessClient.CONFIG.getCapeStyle();
        int swordStyle = SnowlessClient.CONFIG.getSwordStyle();
        int appleStyle = SnowlessClient.CONFIG.getAppleStyle();

        boolean inCosmMenu = client.currentScreen instanceof ClickGuiScreen
                && ClickGuiScreen.isCosmeticsTabOpen();
        ItemStack mainHand = player.getMainHandStack();
        boolean showSwordPreview = swordStyle > 0 && (inCosmMenu && ClickGuiScreen.activeCosmeticTab == 3
                || (!inCosmMenu && mainHand.isIn(ItemTags.SWORDS)));
        boolean showApplePreview = appleStyle > 0 && (inCosmMenu && ClickGuiScreen.activeCosmeticTab == 4
                || (!inCosmMenu && (mainHand.isOf(Items.GOLDEN_APPLE) || mainHand.isOf(Items.ENCHANTED_GOLDEN_APPLE))));

        if (wingsStyle == 0 && hatStyle == 0 && capeStyle == 0 && !showSwordPreview && !showApplePreview) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y;
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevHeadYaw, player.headYaw);
        float headPitch = MathHelper.lerp(tickDelta, player.prevPitch, player.getPitch());
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (hatStyle > 0) renderHat(matrices, player, px, py, pz, headYaw, headPitch, hatStyle, timeSec);
            if (capeStyle > 0) renderCape(matrices, player, px, py, pz, bodyYaw, capeStyle, timeSec);
            if (wingsStyle > 0) renderWings(matrices, player, px, py, pz, bodyYaw, wingsStyle, capeStyle > 0, timeSec);

            if (showSwordPreview || showApplePreview) {
                matrices.push();
                // Правая рука игрока (+X = право, -Z = вперёд при повороте 180 - bodyYaw)
                matrices.translate(px, py + (player.isSneaking() ? 0.64f : 0.80f), pz);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
                matrices.translate(0.36f, 0.0f, -0.22f);
                if (showSwordPreview) {
                    renderCustomSword3D(matrices, true, 1);
                } else {
                    renderCustomApple3D(matrices, true);
                }
                matrices.pop();
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== 1. ШЛЯПЫ (1=China Hat, 2=Нимб, 3=Корона, 4=Рога) ====================
    private static void renderHat(MatrixStack matrices, ClientPlayerEntity player,
                                  double px, double py, double pz,
                                  float headYaw, float headPitch, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getHatColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        float op = SnowlessClient.CONFIG.getHatOpacity();
        int segs = SnowlessClient.CONFIG.getQualitySegments(36);

        // Привязка к шее: поворот головы (yaw + pitch) корректно двигает шляпу/корону/рога
        float neckY = player.isSneaking() ? 1.15f : 1.44f;

        matrices.push();
        matrices.translate(px, py + neckY, pz);

        if (style == 2) {
            // 2: Объёмный 3D-нимб (круглое сечение + ореол + 4 орбитальных огонька)
            float hover = (float) Math.sin(timeSec * 2.6f) * 0.028f;
            matrices.translate(0.0f, 0.68f + hover, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 1.1f));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(4.5f * (float) Math.sin(timeSec * 1.4f)));

            Matrix4f m = matrices.peek().getPositionMatrix();
            // Плотное яркое ядро
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            BufferBuilder core = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            drawSmoothTorus(core, m, 0.31f, 0.022f, r, g, b, Math.round(235 * op), segs, 6);
            BuiltBuffer coreBuilt = core.endNullable();
            if (coreBuilt != null) BufferRenderer.drawWithGlobalProgram(coreBuilt);

            // Внешнее мягкое аддитивное свечение + 4 парящих кристаллика вокруг нимба
            RenderSystem.depthMask(false);
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            BufferBuilder glow = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            drawSmoothTorus(glow, m, 0.31f, 0.052f, r, g, b, Math.round(72 * op), segs, 5);
            drawSmoothTorus(glow, m, 0.31f, 0.011f, 255, 255, 255, Math.round(210 * op), segs, 4);
            for (int i = 0; i < 4; i++) {
                float a = timeSec * 2.0f + (float) (i * Math.PI * 0.5);
                float mx = (float) Math.cos(a) * 0.40f;
                float my = (float) Math.sin(timeSec * 3.5f + i * 1.5f) * 0.04f;
                float mz = (float) Math.sin(a) * 0.40f;
                drawOctahedron(glow, m, mx, my, mz, 0.022f, 0.038f, 255, 255, 255, Math.round(215 * op));
            }
            BuiltBuffer glowBuilt = glow.endNullable();
            if (glowBuilt != null) BufferRenderer.drawWithGlobalProgram(glowBuilt);

        } else {
            // Для China Hat, Короны и Рогов — чёткое следование за поворотом и наклоном головы
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - headYaw));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-headPitch));
            matrices.translate(0.0f, 0.50f, 0.0f);

            Matrix4f m = matrices.peek().getPositionMatrix();
            RenderSystem.depthMask(op > 0.72f);
            RenderSystem.defaultBlendFunc();

            if (style == 1) {
                // 1: Гранёная 3D China Hat с тёмной подкладкой, светлым верхом и ободком
                float rad = 0.58f;
                float h = 0.30f;
                int aMain = Math.round(235 * op);
                int topR = brighten(r, 0.52f), topG = brighten(g, 0.52f), topB = brighten(b, 0.52f);
                int darkR = darken(r, 0.42f), darkG = darken(g, 0.42f), darkB = darken(b, 0.42f);

                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (int i = 0; i < segs; i++) {
                    float a0 = (float) (2.0 * Math.PI * i / segs);
                    float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
                    float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                    float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

                    // Мягкое гранёное затенение по кругу для объёма
                    float facet = 0.80f + 0.20f * (float) Math.sin(a0 + 0.6f);
                    int fr = Math.round(r * facet), fg = Math.round(g * facet), fb = Math.round(b * facet);

                    // Верхняя грань конуса
                    buf.vertex(m, 0f, h, 0f).color(topR, topG, topB, aMain);
                    buf.vertex(m, c0 * rad, 0f, s0 * rad).color(fr, fg, fb, aMain);
                    buf.vertex(m, c1 * rad, 0f, s1 * rad).color(fr, fg, fb, aMain);

                    // Тёмная внутренняя подкладка снизу
                    buf.vertex(m, 0f, h - 0.03f, 0f).color(darkR, darkG, darkB, aMain);
                    buf.vertex(m, c1 * (rad - 0.02f), -0.008f, s1 * (rad - 0.02f)).color(darkR, darkG, darkB, aMain);
                    buf.vertex(m, c0 * (rad - 0.02f), -0.008f, s0 * (rad - 0.02f)).color(darkR, darkG, darkB, aMain);

                    // Светлый чёткий кант по краю
                    quad(buf, m,
                            c0 * (rad - 0.022f), 0.004f, s0 * (rad - 0.022f),
                            c0 * (rad + 0.012f), -0.005f, s0 * (rad + 0.012f),
                            c1 * (rad + 0.012f), -0.005f, s1 * (rad + 0.012f),
                            c1 * (rad - 0.022f), 0.004f, s1 * (rad - 0.022f),
                            255, 255, 255, Math.round(240 * op));
                }
                // Верхушка-навершие
                drawOctahedron(buf, m, 0f, h + 0.035f, 0f, 0.035f, 0.045f, 255, 255, 255, aMain);

                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            } else if (style == 3) {
                // 3: Объёмная корона с толстым ободом, чередующимися зубцами и камнями
                int aMain = Math.round(245 * op);
                int hiR = brighten(r, 0.45f), hiG = brighten(g, 0.45f), hiB = brighten(b, 0.45f);
                int shR = darken(r, 0.55f), shG = darken(g, 0.55f), shB = darken(b, 0.55f);

                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                int pts = 12;
                float rOut = 0.285f, rIn = 0.255f;
                float bandH = 0.075f;

                for (int i = 0; i < pts; i++) {
                    float a0 = (float) (2.0 * Math.PI * i / pts);
                    float a1 = (float) (2.0 * Math.PI * (i + 1) / pts);
                    float am = (a0 + a1) * 0.5f;
                    float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                    float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                    float cm = (float) Math.cos(am), sm = (float) Math.sin(am);

                    // Внешняя и внутренняя стенка обода
                    quad(buf, m, c0 * rOut, 0f, s0 * rOut, c1 * rOut, 0f, s1 * rOut, c1 * rOut, bandH, s1 * rOut, c0 * rOut, bandH, s0 * rOut, r, g, b, aMain);
                    quad(buf, m, c0 * rIn, 0f, s0 * rIn, c0 * rIn, bandH, s0 * rIn, c1 * rIn, bandH, s1 * rIn, c1 * rIn, 0f, s1 * rIn, shR, shG, shB, aMain);
                    quad(buf, m, c0 * rIn, bandH, s0 * rIn, c0 * rOut, bandH, s0 * rOut, c1 * rOut, bandH, s1 * rOut, c1 * rIn, bandH, s1 * rIn, hiR, hiG, hiB, aMain);

                    // Чередующиеся высокие и малые острые зубцы
                    float spireH = (i % 2 == 0) ? 0.21f : 0.145f;
                    float rTip = rOut + 0.024f;
                    buf.vertex(m, c0 * rOut, bandH, s0 * rOut).color(r, g, b, aMain);
                    buf.vertex(m, c1 * rOut, bandH, s1 * rOut).color(r, g, b, aMain);
                    buf.vertex(m, cm * rTip, spireH, sm * rTip).color(hiR, hiG, hiB, aMain);

                    buf.vertex(m, c1 * rIn, bandH, s1 * rIn).color(shR, shG, shB, aMain);
                    buf.vertex(m, c0 * rIn, bandH, s0 * rIn).color(shR, shG, shB, aMain);
                    buf.vertex(m, cm * (rTip - 0.015f), spireH, sm * (rTip - 0.015f)).color(r, g, b, aMain);

                    // Светящиеся кристаллы-камни на каждом втором зубце
                    if (i % 2 == 0) {
                        drawOctahedron(buf, m, cm * (rOut + 0.014f), bandH * 0.52f, sm * (rOut + 0.014f), 0.022f, 0.026f, 255, 255, 255, aMain);
                        drawOctahedron(buf, m, cm * rTip, spireH + 0.018f, sm * rTip, 0.016f, 0.022f, 255, 255, 255, aMain);
                    }
                }
                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            } else {
                // 4: Объёмные 6-гранные изогнутые рога (правильно загнуты назад +Z и вверх +Y)
                int aMain = Math.round(245 * op);
                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (int side : new int[]{-1, 1}) {
                    float[][] pts = {
                            {side * 0.19f, -0.02f, -0.15f, 0.056f},
                            {side * 0.29f,  0.07f, -0.08f, 0.046f},
                            {side * 0.36f,  0.19f,  0.04f, 0.034f},
                            {side * 0.33f,  0.33f,  0.14f, 0.020f},
                            {side * 0.25f,  0.42f,  0.19f, 0.004f}
                    };
                    for (int s = 0; s < pts.length - 1; s++) {
                        float t0 = (float) s / (pts.length - 1);
                        float t1 = (float) (s + 1) / (pts.length - 1);
                        int r0 = Math.round(darken(r, 0.55f) + (brighten(r, 0.45f) - darken(r, 0.55f)) * t0);
                        int g0 = Math.round(darken(g, 0.55f) + (brighten(g, 0.45f) - darken(g, 0.55f)) * t0);
                        int b0 = Math.round(darken(b, 0.55f) + (brighten(b, 0.45f) - darken(b, 0.55f)) * t0);
                        int r1 = Math.round(darken(r, 0.55f) + (brighten(r, 0.45f) - darken(r, 0.55f)) * t1);
                        int g1 = Math.round(darken(g, 0.55f) + (brighten(g, 0.45f) - darken(g, 0.55f)) * t1);
                        int b1 = Math.round(darken(b, 0.55f) + (brighten(b, 0.45f) - darken(b, 0.55f)) * t1);
                        drawTaperedTubeSegment(buf, m, pts[s], pts[s + 1], 6, r0, g0, b0, r1, g1, b1, aMain);
                    }
                }
                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            }
        }
        matrices.pop();
    }

    // ==================== 2. ПЛАЩИ (1=Зимний, 2=Звёздный, 3=Неон, 4=Градиент) ====================
    private static void renderCape(MatrixStack matrices, ClientPlayerEntity player,
                                   double px, double py, double pz, float bodyYaw, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getCapeColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        double speed = Math.sqrt(player.getVelocity().horizontalLengthSquared());
        float swingBack = (float) Math.min(48.0, 7.0 + speed * 135.0 + (player.isSprinting() ? 14.0 : 0.0));
        float waveDeg = (float) Math.sin(timeSec * 3.8f) * (2.5f + (float) speed * 12.0f);

        matrices.push();
        matrices.translate(px, py + (player.isSneaking() ? 1.12f : 1.39f), pz);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
        // При наклоне назад от спины (+Z) нужен ОТРИЦАТЕЛЬНЫЙ угол вокруг X!
        float sneakTilt = player.isSneaking() ? -18.0f : 0.0f;
        matrices.translate(0.0f, 0.0f, 0.135f);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-(swingBack + waveDeg) + sneakTilt));

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        float halfW = 0.27f;
        float thick = 0.022f;
        float totalLen = 0.94f;
        int rows = 10;

        for (int i = 0; i < rows; i++) {
            float t0 = (float) i / rows;
            float t1 = (float) (i + 1) / rows;
            float y0 = -t0 * totalLen;
            float y1 = -t1 * totalLen;
            float z0 = (float) Math.sin(timeSec * 4.4f - t0 * 3.2f) * 0.028f * t0;
            float z1 = (float) Math.sin(timeSec * 4.4f - t1 * 3.2f) * 0.028f * t1;

            int[] c0 = capeRowColor(style, r, g, b, t0);
            int[] c1 = capeRowColor(style, r, g, b, t1);

            // Внешняя (задняя) поверхность плаща
            buf.vertex(m, -halfW, y0, z0 + thick).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, halfW, y0, z0 + thick).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, halfW, y1, z1 + thick).color(c1[0], c1[1], c1[2], c1[3]);
            buf.vertex(m, -halfW, y0, z0 + thick).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, halfW, y1, z1 + thick).color(c1[0], c1[1], c1[2], c1[3]);
            buf.vertex(m, -halfW, y1, z1 + thick).color(c1[0], c1[1], c1[2], c1[3]);

            // Внутренняя тёмная подкладка (объём со стороны спины)
            int ir0 = darken(c0[0], 0.45f), ig0 = darken(c0[1], 0.45f), ib0 = darken(c0[2], 0.45f);
            int ir1 = darken(c1[0], 0.45f), ig1 = darken(c1[1], 0.45f), ib1 = darken(c1[2], 0.45f);
            buf.vertex(m, -halfW, y0, z0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, halfW, y1, z1).color(ir1, ig1, ib1, c1[3]);
            buf.vertex(m, halfW, y0, z0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, -halfW, y0, z0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, -halfW, y1, z1).color(ir1, ig1, ib1, c1[3]);
            buf.vertex(m, halfW, y1, z1).color(ir1, ig1, ib1, c1[3]);

            // Боковые канты
            int br = (style == 3) ? brighten(r, 0.55f) : brighten(c0[0], 0.25f);
            int bg = (style == 3) ? brighten(g, 0.55f) : brighten(c0[1], 0.25f);
            int bb = (style == 3) ? brighten(b, 0.55f) : brighten(c0[2], 0.25f);
            quad(buf, m, -halfW, y0, z0, -halfW, y0, z0 + thick, -halfW, y1, z1 + thick, -halfW, y1, z1, br, bg, bb, 245);
            quad(buf, m, halfW, y0, z0 + thick, halfW, y0, z0, halfW, y1, z1, halfW, y1, z1 + thick, br, bg, bb, 245);
        }

        // Светлая рамка для Неона + центральная эмблема ромба
        float zMid = thick + 0.006f;
        float midY = -totalLen * 0.42f;
        if (style == 3) {
            float fw = 0.024f;
            quad(buf, m, -halfW, -0.02f, zMid, -halfW + fw, -0.02f, zMid, -halfW + fw, -totalLen + 0.02f, zMid, -halfW, -totalLen + 0.02f, zMid, r, g, b, 245);
            quad(buf, m, halfW - fw, -0.02f, zMid, halfW, -0.02f, zMid, halfW, -totalLen + 0.02f, zMid, halfW - fw, -totalLen + 0.02f, zMid, r, g, b, 245);
            quad(buf, m, -halfW, -totalLen + fw, zMid, halfW, -totalLen + fw, zMid, halfW, -totalLen, zMid, -halfW, -totalLen, zMid, r, g, b, 245);
        }
        // Чёткая эмблема в центре плаща
        quad(buf, m, 0f, midY + 0.13f, zMid, 0.10f, midY, zMid, 0f, midY - 0.13f, zMid, -0.10f, midY, zMid,
                255, 255, 255, 230);
        quad(buf, m, 0f, midY + 0.07f, zMid + 0.003f, 0.055f, midY, zMid + 0.003f, 0f, midY - 0.07f, zMid + 0.003f, -0.055f, midY, zMid + 0.003f,
                r, g, b, 245);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        matrices.pop();
    }

    private static int[] capeRowColor(int style, int r, int g, int b, float t) {
        if (style == 1) { // Зимний: глубокий верх -> морозно-белый низ
            return new int[]{
                    Math.round(r * 0.55f + (235 - r * 0.55f) * t * 0.8f),
                    Math.round(g * 0.65f + (246 - g * 0.65f) * t * 0.8f),
                    Math.round(b * 0.80f + (255 - b * 0.80f) * t * 0.8f),
                    245
            };
        } else if (style == 2) { // Звёздный: тёмный космос с лёгким сиянием книзу
            return new int[]{
                    Math.round(14 + r * 0.45f * t),
                    Math.round(16 + g * 0.45f * t),
                    Math.round(28 + b * 0.55f * t),
                    245
            };
        } else if (style == 3) { // Неон: матовый обсидиан с цветным низом
            return new int[]{
                    Math.round(16 + r * 0.18f * t),
                    Math.round(18 + g * 0.18f * t),
                    Math.round(24 + b * 0.18f * t),
                    245
            };
        }
        // Градиент
        return new int[]{
                Math.round(brighten(r, 0.35f) * (1f - t) + darken(r, 0.35f) * t),
                Math.round(brighten(g, 0.35f) * (1f - t) + darken(g, 0.35f) * t),
                Math.round(brighten(b, 0.35f) * (1f - t) + darken(b, 0.35f) * t),
                Math.round(245 - t * 65)
        };
    }

    // ==================== 3. КРЫЛЬЯ (1=Ангел, 2=Демон, 3=Кристалл, 4=Феникс) ====================
    private static void renderWings(MatrixStack matrices, ClientPlayerEntity player,
                                    double px, double py, double pz, float bodyYaw,
                                    int style, boolean hasCape, float timeSec) {
        int col = SnowlessClient.CONFIG.getWingsColor();
        float scale = SnowlessClient.CONFIG.getWingsScale();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        double speedSq = player.getVelocity().horizontalLengthSquared();
        float flapSpeed = (speedSq > 0.015 || !player.isOnGround()) ? 4.8f : 2.1f;
        float flapAmp = (speedSq > 0.015 || !player.isOnGround()) ? 16.0f : 7.0f;
        float flapDeg = (float) Math.sin(timeSec * flapSpeed) * flapAmp;

        matrices.push();
        matrices.translate(px, py + (player.isSneaking() ? 0.96f : 1.22f), pz);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
        if (player.isSneaking()) {
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-20.0f));
        }
        // Если надет плащ — выносим крылья чуть дальше, чтобы вообще не клипали
        matrices.translate(0.0f, 0.0f, hasCape ? 0.21f : 0.16f);
        matrices.scale(scale, scale, scale);

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();

        for (int side : new int[]{-1, 1}) {
            matrices.push();
            matrices.translate(side * 0.08f, 0.0f, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (-26.0f - flapDeg)));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (flapDeg * 0.16f)));

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 1) drawAngelWing(buf, m, side, r, g, b);
            else if (style == 2) drawDemonWing(buf, m, side, r, g, b);
            else if (style == 3) drawCrystalWing(buf, m, side, r, g, b, timeSec);
            else drawPhoenixWing(buf, m, side, r, g, b, timeSec);

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            matrices.pop();
        }
        matrices.pop();
    }

    // Стиль 1: Объёмные двухслойные ангельские крылья
    private static void drawAngelWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b) {
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        int shR = darken(r, 0.65f), shG = darken(g, 0.65f), shB = darken(b, 0.65f);

        float[][] spine = {
                {0.00f,  0.02f, 0.00f},
                {0.24f,  0.34f, 0.04f},
                {0.58f,  0.48f, 0.09f},
                {0.92f,  0.38f, 0.15f},
                {1.15f,  0.14f, 0.21f}
        };

        // 1. Нижний веер из 8 длинных маховых перьев (с лёгким объёмом по Z)
        int primaries = SnowlessClient.CONFIG.visualQuality == 0 ? 6 : 8;
        for (int i = 0; i < primaries; i++) {
            float t = (float) i / (primaries - 1);
            float[] root = samplePolyline(spine, t);
            float len = 0.50f + (float) Math.sin(t * Math.PI * 0.92f) * 0.48f;
            float tipX = root[0] + 0.14f + t * 0.26f;
            float tipY = root[1] - len;
            float tipZ = root[2] + 0.07f + t * 0.04f;
            draw3DFeather(buf, m, side, root[0], root[1], root[2], tipX, tipY, tipZ,
                    0.088f - t * 0.015f, 0.022f, r, g, b, shR, shG, shB, 238);
        }

        // 2. Верхний слой коротких светлых покровных перьев (перекрывают стыки)
        int coverts = primaries - 2;
        for (int i = 0; i < coverts; i++) {
            float t = (float) i / Math.max(1, coverts - 1) * 0.82f;
            float[] root = samplePolyline(spine, t);
            float len = 0.30f + (float) Math.sin(t * Math.PI) * 0.20f;
            float tipX = root[0] + 0.10f + t * 0.15f;
            float tipY = root[1] - len;
            float tipZ = root[2] + 0.055f;
            draw3DFeather(buf, m, side, root[0], root[1] + 0.02f, root[2] + 0.015f, tipX, tipY, tipZ,
                    0.075f, 0.020f, hiR, hiG, hiB, r, g, b, 245);
        }

        // 3. Объемная верхняя дуга-плечо крыла
        for (int i = 0; i < spine.length - 1; i++) {
            float[] a = spine[i], c = spine[i + 1];
            draw3DRib(buf, m, side, a, c, 0.032f, 0.028f, hiR, hiG, hiB, r, g, b, 250);
        }
    }

    // Стиль 2: Скульптурные крылья демона (3D-кости + тёмная перепонка)
    private static void drawDemonWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b) {
        int boneR = darken(r, 0.38f), boneG = darken(g, 0.38f), boneB = darken(b, 0.38f);
        int boneHiR = brighten(r, 0.25f), boneHiG = brighten(g, 0.25f), boneHiB = brighten(b, 0.25f);
        int memR = r, memG = g, memB = b;

        float[] shoulder = {0.00f,  0.00f, 0.00f};
        float[] elbow    = {0.38f,  0.48f, 0.07f};
        float[] clawTip  = {0.42f,  0.66f, 0.09f};
        float[] finger1  = {1.16f,  0.58f, 0.22f};
        float[] finger2  = {1.02f,  0.02f, 0.19f};
        float[] finger3  = {0.66f, -0.34f, 0.13f};
        float[] finger4  = {0.26f, -0.44f, 0.06f};

        // 3D-каркас из костей + верхний шип-коготь
        draw3DRib(buf, m, side, shoulder, elbow, 0.036f, 0.030f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, elbow, clawTip, 0.028f, 0.024f, 240, 240, 245, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, elbow, finger1, 0.030f, 0.024f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, elbow, finger2, 0.022f, 0.018f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, shoulder, finger3, 0.020f, 0.016f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, shoulder, finger4, 0.018f, 0.014f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);

        // Натянутые полупрозрачные перепонки между пальцами с вырезанными арками снизу
        drawMembraneArc(buf, m, side, elbow, finger1, finger2, memR, memG, memB, 175);
        drawMembraneArc(buf, m, side, elbow, finger2, finger3, memR, memG, memB, 175);
        drawMembraneArc(buf, m, side, shoulder, elbow, finger3, darken(memR, 0.8f), darken(memG, 0.8f), darken(memB, 0.8f), 185);
        drawMembraneArc(buf, m, side, shoulder, finger3, finger4, memR, memG, memB, 175);
    }

    // Стиль 3: Парящие 3D-кристальные крылья (веер из 6 гранёных лезвий)
    private static void drawCrystalWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, float timeSec) {
        int hiR = brighten(r, 0.60f), hiG = brighten(g, 0.60f), hiB = brighten(b, 0.60f);
        int shR = darken(r, 0.55f), shG = darken(g, 0.55f), shB = darken(b, 0.55f);

        float[][] blades = {
                {0.18f,  0.30f,  38f, 0.82f, 0.085f},
                {0.23f,  0.16f,  20f, 0.96f, 0.092f},
                {0.24f,  0.02f,   2f, 0.86f, 0.084f},
                {0.20f, -0.10f, -18f, 0.72f, 0.076f},
                {0.16f, -0.22f, -38f, 0.58f, 0.068f},
                {0.12f, -0.32f, -56f, 0.44f, 0.058f}
        };

        for (int i = 0; i < blades.length; i++) {
            float bob = (float) Math.sin(timeSec * 3.2f + i * 0.7f) * 0.025f;
            float bx = blades[i][0];
            float by = blades[i][1] + bob;
            float ang = (float) Math.toRadians(blades[i][2]);
            float len = blades[i][3];
            float w = blades[i][4];

            float dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            float tx = bx + dx * len;
            float ty = by + dy * len;
            draw3DFeather(buf, m, side, bx, by, 0.02f, tx, ty, 0.06f + i * 0.008f,
                    w, 0.036f, hiR, hiG, hiB, shR, shG, shB, 232);
        }
    }

    // Стиль 4: Огненные крылья Феникса (цвет основы -> яркое золото/огонь на концах)
    private static void drawPhoenixWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, float timeSec) {
        int flameR = 255, flameG = 195, flameB = 72;
        int hotR = 255, hotG = 248, hotB = 200;

        float[][] spine = {
                {0.00f,  0.04f, 0.00f},
                {0.28f,  0.38f, 0.05f},
                {0.66f,  0.54f, 0.11f},
                {1.02f,  0.42f, 0.17f},
                {1.26f,  0.16f, 0.24f}
        };

        int count = 8;
        for (int i = 0; i < count; i++) {
            float t = (float) i / (count - 1);
            float[] root = samplePolyline(spine, t);
            float wag = (float) Math.sin(timeSec * 5.5f - t * 3.0f) * 0.045f;
            float len = 0.56f + (float) Math.sin(t * Math.PI * 0.9f) * 0.50f;
            float tipX = root[0] + 0.18f + t * 0.28f;
            float tipY = root[1] - len + wag;
            float tipZ = root[2] + 0.09f;

            // Внешнее огненное перо
            draw3DFeather(buf, m, side, root[0], root[1], root[2], tipX, tipY, tipZ,
                    0.095f - t * 0.015f, 0.024f, r, g, b, flameR, flameG, flameB, 235);
            // Светящееся золотое ядро пера
            draw3DFeather(buf, m, side, root[0], root[1], root[2] + 0.01f,
                    (root[0] + tipX) * 0.5f + (tipX - root[0]) * 0.2f,
                    (root[1] + tipY) * 0.5f + (tipY - root[1]) * 0.2f,
                    tipZ + 0.01f, 0.048f, 0.016f, hotR, hotG, hotB, flameR, flameG, flameB, 245);
        }
        for (int i = 0; i < spine.length - 1; i++) {
            draw3DRib(buf, m, side, spine[i], spine[i + 1], 0.030f, 0.025f, hotR, hotG, hotB, r, g, b, 250);
        }
    }

    // ==================== 4. КАСТОМНЫЕ 3D-МЕЧИ (ПОЛНАЯ ЗАМЕНА В РУКЕ) ====================
    public static void renderCustomSword3D(MatrixStack matrices, boolean worldMode, int side) {
        if (SnowlessClient.CONFIG == null) return;
        int style = SnowlessClient.CONFIG.getSwordStyle();
        if (style == 0) return;

        int col = SnowlessClient.CONFIG.getSwordColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int hiR = brighten(r, 0.65f), hiG = brighten(g, 0.65f), hiB = brighten(b, 0.65f);
        int steelR = 46, steelG = 52, steelB = 66;
        int gripR = 26, gripG = 28, gripB = 36;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        if (worldMode) {
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-54.0f));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 6.0f));
            matrices.scale(0.88f, 0.88f, 0.88f);
        } else {
            // Естественный PvP-хват в 1-м лице
            matrices.translate(0.0f, -0.05f, -0.04f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * -14.0f));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-24.0f));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 8.0f));
            matrices.scale(0.84f, 0.84f, 0.84f);
        }

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 1) {
                // 1: КАТАНА — длинная рукоять, круглая цуба, изогнутый 3D-клинок с цветной режущей кромкой
                drawBox(buf, m, 0f, -0.22f, 0f, 0.022f, 0.14f, 0.026f, gripR, gripG, gripB, 255);
                drawBox(buf, m, 0f, -0.35f, 0f, 0.028f, 0.022f, 0.032f, r, g, b, 255); // навершие
                drawBox(buf, m, 0f, -0.07f, 0f, 0.068f, 0.015f, 0.068f, steelR, steelG, steelB, 255); // цуба

                int segs = 7;
                for (int i = 0; i < segs; i++) {
                    float t0 = (float) i / segs, t1 = (float) (i + 1) / segs;
                    float y0 = -0.055f + t0 * 0.94f, y1 = -0.055f + t1 * 0.94f;
                    float z0 = t0 * t0 * 0.11f, z1 = t1 * t1 * 0.11f;
                    float w0 = 0.044f * (1f - t0 * 0.42f), w1 = 0.044f * (1f - t1 * 0.42f);
                    float th0 = 0.013f * (1f - t0 * 0.5f), th1 = 0.013f * (1f - t1 * 0.5f);

                    // Тёмный обух сзади (+Z), острая цветная кромка спереди (-Z)
                    drawBladeSectionZ(buf, m, y0, y1, z0, z1, w0, w1, th0, th1, steelR, steelG, steelB, hiR, hiG, hiB, r, g, b);
                }

            } else if (style == 2) {
                // 2: КЛЕЙМОР — широкий двуручный меч с крестовиной и кристаллом в центре
                drawBox(buf, m, 0f, -0.20f, 0f, 0.025f, 0.14f, 0.025f, gripR, gripG, gripB, 255);
                drawOctahedron(buf, m, 0f, -0.36f, 0f, 0.042f, 0.048f, r, g, b, 255);
                // Широкая крестовина с загнутыми краями
                drawBox(buf, m, 0f, -0.05f, 0f, 0.032f, 0.026f, 0.175f, steelR, steelG, steelB, 255);
                drawOctahedron(buf, m, 0f, -0.05f, 0f, 0.044f, 0.044f, hiR, hiG, hiB, 255);

                // Широкий 3D-клинок ромбического сечения + остриё
                drawDiamondBlade(buf, m, -0.02f, 0.80f, 0.068f, 0.048f, 0.022f, r, g, b, hiR, hiG, hiB, steelR, steelG, steelB);
                drawDiamondTip(buf, m, 0.80f, 0.98f, 0.048f, 0.016f, hiR, hiG, hiB, r, g, b);

            } else if (style == 3) {
                // 3: КИНЖАЛ — компактный стремительный клинок с двойным лезвием
                drawBox(buf, m, 0f, -0.15f, 0f, 0.022f, 0.10f, 0.022f, gripR, gripG, gripB, 255);
                drawBox(buf, m, 0f, -0.04f, 0f, 0.028f, 0.020f, 0.115f, r, g, b, 255);
                drawDiamondBlade(buf, m, -0.02f, 0.36f, 0.058f, 0.044f, 0.018f, r, g, b, hiR, hiG, hiB, steelR, steelG, steelB);
                drawDiamondTip(buf, m, 0.36f, 0.62f, 0.044f, 0.014f, hiR, hiG, hiB, r, g, b);

            } else {
                // 4: КОСА — длинное древко + изогнутое 3D-лезвие серпа
                drawBox(buf, m, 0f, 0.24f, 0f, 0.020f, 0.58f, 0.020f, gripR, gripG, gripB, 255);
                drawBox(buf, m, 0f, 0.80f, 0f, 0.032f, 0.040f, 0.032f, r, g, b, 255);
                drawBox(buf, m, 0f, -0.32f, 0f, 0.026f, 0.030f, 0.026f, r, g, b, 255);

                // Серповидное 3D-лезвие, направленное вперёд (-Z) и слегка вниз
                float[][] arc = {
                        {0.00f, 0.84f,  0.00f, 0.080f},
                        {0.00f, 0.86f, -0.22f, 0.075f},
                        {0.00f, 0.78f, -0.44f, 0.058f},
                        {0.00f, 0.62f, -0.60f, 0.032f},
                        {0.00f, 0.44f, -0.68f, 0.004f}
                };
                for (int i = 0; i < arc.length - 1; i++) {
                    float[] a = arc[i], c = arc[i + 1];
                    float th = 0.018f * (1f - i * 0.18f);
                    // Верхний обух (сталь) -> нижняя режущая кромка (яркий цвет)
                    quad(buf, m, -th, a[1], a[2], th, a[1], a[2], th, c[1], c[2], -th, c[1], c[2], steelR, steelG, steelB, 255);
                    quad(buf, m, -th, a[1], a[2], 0f, a[1] - a[3], a[2], 0f, c[1] - c[3], c[2], -th, c[1], c[2], r, g, b, 255);
                    quad(buf, m, th, a[1], a[2], th, c[1], c[2], 0f, c[1] - c[3], c[2], 0f, a[1] - a[3], a[2], hiR, hiG, hiB, 255);
                }
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            matrices.pop();
        }
    }

    // ==================== 5. КАСТОМНЫЕ 3D ЗОЛОТЫЕ ЯБЛОКИ (ПОЛНАЯ ЗАМЕНА) ====================
    public static void renderCustomApple3D(MatrixStack matrices, boolean worldMode) {
        if (SnowlessClient.CONFIG == null) return;
        int style = SnowlessClient.CONFIG.getAppleStyle();
        if (style == 0) return;

        int col = switch (style) {
            case 2 -> 0xFF2848; // Рубин
            case 3 -> 0x26E88A; // Изумруд
            case 4 -> 0x7A3BFF; // Космос
            default -> SnowlessClient.CONFIG.getAppleColor();
        };
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        int shR = darken(r, 0.52f), shG = darken(g, 0.52f), shB = darken(b, 0.52f);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        if (worldMode) {
            matrices.translate(0.0f, 0.04f, -0.02f);
            matrices.scale(0.85f, 0.85f, 0.85f);
        } else {
            matrices.translate(0.0f, 0.02f, -0.04f);
            matrices.scale(1.08f, 1.08f, 1.08f);
        }
        matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 1.4f));

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            // Профиль настоящего 3D-яблока (впадинки сверху и снизу + пухлые бока)
            float[][] profile = {
                    {0.00f, -0.10f},
                    {0.09f, -0.12f},
                    {0.15f, -0.03f},
                    {0.155f, 0.06f},
                    {0.10f,  0.13f},
                    {0.00f,  0.09f}
            };
            int slices = 10;
            for (int ring = 0; ring < profile.length - 1; ring++) {
                float r0 = profile[ring][0], y0 = profile[ring][1];
                float r1 = profile[ring + 1][0], y1 = profile[ring + 1][1];
                for (int s = 0; s < slices; s++) {
                    float a0 = (float) (2.0 * Math.PI * s / slices);
                    float a1 = (float) (2.0 * Math.PI * (s + 1) / slices);
                    float c0 = (float) Math.cos(a0), sn0 = (float) Math.sin(a0);
                    float c1 = (float) Math.cos(a1), sn1 = (float) Math.sin(a1);

                    float shade = 0.72f + 0.28f * (float) Math.sin(a0 + 0.8f);
                    int cr0 = (ring >= 2) ? Math.round(hiR * shade) : Math.round(shR * shade);
                    int cg0 = (ring >= 2) ? Math.round(hiG * shade) : Math.round(shG * shade);
                    int cb0 = (ring >= 2) ? Math.round(hiB * shade) : Math.round(shB * shade);
                    int cr1 = (ring >= 2) ? Math.round(r * shade) : Math.round(r * shade);
                    int cg1 = (ring >= 2) ? Math.round(g * shade) : Math.round(g * shade);
                    int cb1 = (ring >= 2) ? Math.round(b * shade) : Math.round(b * shade);

                    buf.vertex(m, c0 * r0, y0, sn0 * r0).color(cr0, cg0, cb0, 250);
                    buf.vertex(m, c1 * r0, y0, sn1 * r0).color(cr0, cg0, cb0, 250);
                    buf.vertex(m, c1 * r1, y1, sn1 * r1).color(cr1, cg1, cb1, 250);

                    buf.vertex(m, c0 * r0, y0, sn0 * r0).color(cr0, cg0, cb0, 250);
                    buf.vertex(m, c1 * r1, y1, sn1 * r1).color(cr1, cg1, cb1, 250);
                    buf.vertex(m, c0 * r1, y1, sn0 * r1).color(cr1, cg1, cb1, 250);
                }
            }

            // Веточка и листик сверху
            drawBox(buf, m, 0f, 0.145f, 0f, 0.015f, 0.055f, 0.015f, 92, 62, 38, 255);
            int leafR = (style == 2) ? 255 : 70;
            int leafG = (style == 2) ? 215 : 225;
            int leafB = (style == 2) ? 90 : 120;
            quad(buf, m, 0.01f, 0.16f, 0f, 0.09f, 0.21f, 0.02f, 0.13f, 0.18f, -0.01f, 0.05f, 0.14f, -0.02f, leafR, leafG, leafB, 255);

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            // Магический блеск / кольцо вокруг яблока
            RenderSystem.depthMask(false);
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            BufferBuilder fx = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            if (style == 4) {
                drawSmoothTorus(fx, m, 0.22f, 0.012f, hiR, hiG, hiB, 210, 20, 4);
            }
            for (int i = 0; i < 4; i++) {
                float a = timeSec * 2.6f + (float) (i * Math.PI * 0.5);
                float sx = (float) Math.cos(a) * 0.21f;
                float sy = (float) Math.sin(timeSec * 3.4f + i * 1.6f) * 0.09f;
                float sz = (float) Math.sin(a) * 0.21f;
                drawOctahedron(fx, m, sx, sy, sz, 0.018f, 0.028f, 255, 255, 255, 220);
            }
            BuiltBuffer fxBuilt = fx.endNullable();
            if (fxBuilt != null) BufferRenderer.drawWithGlobalProgram(fxBuilt);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            matrices.pop();
        }
    }

    // ==================== 3D-ПРИМИТИВЫ ====================
    private static void drawBladeSectionZ(BufferBuilder buf, Matrix4f m, float y0, float y1, float z0, float z1,
                                          float w0, float w1, float th0, float th1,
                                          int backR, int backG, int backB,
                                          int edgeR, int edgeG, int edgeB,
                                          int midR, int midG, int midB) {
        // Левый и правый скос клинка от толстого обуха к острой кромке
        quad(buf, m, -th0, y0, z0 + w0 * 0.5f, 0f, y0, z0 - w0, 0f, y1, z1 - w1, -th1, y1, z1 + w1 * 0.5f, midR, midG, midB, 255);
        quad(buf, m, th0, y0, z0 + w0 * 0.5f, th1, y1, z1 + w1 * 0.5f, 0f, y1, z1 - w1, 0f, y0, z0 - w0, edgeR, edgeG, edgeB, 255);
        quad(buf, m, -th0, y0, z0 + w0 * 0.5f, th0, y0, z0 + w0 * 0.5f, th1, y1, z1 + w1 * 0.5f, -th1, y1, z1 + w1 * 0.5f, backR, backG, backB, 255);
    }

    private static void drawDiamondBlade(BufferBuilder buf, Matrix4f m, float y0, float y1, float w0, float w1, float th,
                                         int r, int g, int b, int hiR, int hiG, int hiB, int shR, int shG, int shB) {
        quad(buf, m, 0f, y0, -w0, th, y0, 0f, th * 0.8f, y1, 0f, 0f, y1, -w1, hiR, hiG, hiB, 255);
        quad(buf, m, th, y0, 0f, 0f, y0, w0, 0f, y1, w1, th * 0.8f, y1, 0f, r, g, b, 255);
        quad(buf, m, 0f, y0, w0, -th, y0, 0f, -th * 0.8f, y1, 0f, 0f, y1, w1, shR, shG, shB, 255);
        quad(buf, m, -th, y0, 0f, 0f, y0, -w0, 0f, y1, -w1, -th * 0.8f, y1, 0f, r, g, b, 255);
    }

    private static void drawDiamondTip(BufferBuilder buf, Matrix4f m, float y0, float y1, float w, float th,
                                       int hiR, int hiG, int hiB, int r, int g, int b) {
        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, 0f, y0, -w).color(hiR, hiG, hiB, 255);
        buf.vertex(m, th, y0, 0f).color(r, g, b, 255);

        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, th, y0, 0f).color(r, g, b, 255);
        buf.vertex(m, 0f, y0, w).color(hiR, hiG, hiB, 255);

        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, 0f, y0, w).color(hiR, hiG, hiB, 255);
        buf.vertex(m, -th, y0, 0f).color(r, g, b, 255);

        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, -th, y0, 0f).color(r, g, b, 255);
        buf.vertex(m, 0f, y0, -w).color(hiR, hiG, hiB, 255);
    }

    private static void draw3DFeather(BufferBuilder buf, Matrix4f m, int side,
                                      float rx, float ry, float rz,
                                      float tx, float ty, float tz,
                                      float halfW, float depth,
                                      int r1, int g1, int b1, int r2, int g2, int b2, int a) {
        float mx = rx + (tx - rx) * 0.36f;
        float my = ry + (ty - ry) * 0.36f;
        float mz = rz + (tz - rz) * 0.36f;
        float dx = tx - rx, dy = ty - ry;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float px = (-dy / len) * halfW;
        float py = (dx / len) * halfW;

        float sx = side * rx, smx = side * mx, stx = side * tx;
        float ux = side * (mx + px), uy = my + py;
        float lx = side * (mx - px), ly = my - py;

        for (float zSign : new float[]{-1f, 1f}) {
            float zRidge = mz + depth * zSign;
            buf.vertex(m, sx, ry, rz).color(r1, g1, b1, a);
            buf.vertex(m, ux, uy, mz).color(r1, g1, b1, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);

            buf.vertex(m, sx, ry, rz).color(r1, g1, b1, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);
            buf.vertex(m, lx, ly, mz).color(r2, g2, b2, a);

            buf.vertex(m, stx, ty, tz).color(r2, g2, b2, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);
            buf.vertex(m, ux, uy, mz).color(r1, g1, b1, a);

            buf.vertex(m, stx, ty, tz).color(r2, g2, b2, a);
            buf.vertex(m, lx, ly, mz).color(r2, g2, b2, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);
        }
    }

    private static void draw3DRib(BufferBuilder buf, Matrix4f m, int side, float[] a, float[] b,
                                  float hw, float depth, int r1, int g1, int b1, int r2, int g2, int b2, int alpha) {
        float dx = b[0] - a[0], dy = b[1] - a[1];
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float nx = (-dy / len) * hw, ny = (dx / len) * hw;

        quad(buf, m, side * (a[0] + nx), a[1] + ny, a[2] + depth, side * (a[0] - nx), a[1] - ny, a[2] + depth,
                side * (b[0] - nx * 0.55f), b[1] - ny * 0.55f, b[2] + depth * 0.6f, side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] + depth * 0.6f, r1, g1, b1, alpha);
        quad(buf, m, side * (a[0] - nx), a[1] - ny, a[2] - depth, side * (a[0] + nx), a[1] + ny, a[2] - depth,
                side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] - depth * 0.6f, side * (b[0] - nx * 0.55f), b[1] - ny * 0.55f, b[2] - depth * 0.6f, r2, g2, b2, alpha);
        quad(buf, m, side * (a[0] + nx), a[1] + ny, a[2] - depth, side * (a[0] + nx), a[1] + ny, a[2] + depth,
                side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] + depth * 0.6f, side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] - depth * 0.6f, r1, g1, b1, alpha);
    }

    private static void drawMembraneArc(BufferBuilder buf, Matrix4f m, int side,
                                        float[] apex, float[] p1, float[] p2, int r, int g, int b, int a) {
        // Изогнутый вырез снизу перепонки (средняя точка подтянута к вершине)
        float midX = (p1[0] + p2[0]) * 0.44f + apex[0] * 0.12f;
        float midY = (p1[1] + p2[1]) * 0.44f + apex[1] * 0.12f;
        float midZ = (p1[2] + p2[2]) * 0.44f + apex[2] * 0.12f;
        int dr = darken(r, 0.55f), dg = darken(g, 0.55f), db = darken(b, 0.55f);

        buf.vertex(m, side * apex[0], apex[1], apex[2]).color(dr, dg, db, a);
        buf.vertex(m, side * p1[0], p1[1], p1[2]).color(r, g, b, a);
        buf.vertex(m, side * midX, midY, midZ).color(r, g, b, a);

        buf.vertex(m, side * apex[0], apex[1], apex[2]).color(dr, dg, db, a);
        buf.vertex(m, side * midX, midY, midZ).color(r, g, b, a);
        buf.vertex(m, side * p2[0], p2[1], p2[2]).color(r, g, b, a);
    }

    private static float[] samplePolyline(float[][] pts, float t) {
        float scaled = t * (pts.length - 1);
        int idx = Math.min(pts.length - 2, (int) scaled);
        float lt = scaled - idx;
        return new float[]{
                MathHelper.lerp(lt, pts[idx][0], pts[idx + 1][0]),
                MathHelper.lerp(lt, pts[idx][1], pts[idx + 1][1]),
                MathHelper.lerp(lt, pts[idx][2], pts[idx + 1][2])
        };
    }

    private static void drawSmoothTorus(BufferBuilder buf, Matrix4f m, float majorR, float minorR,
                                        int r, int g, int b, int a, int segs, int sides) {
        if (a <= 1) return;
        for (int i = 0; i < segs; i++) {
            float u0 = (float) (2.0 * Math.PI * i / segs);
            float u1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float cu0 = (float) Math.cos(u0), su0 = (float) Math.sin(u0);
            float cu1 = (float) Math.cos(u1), su1 = (float) Math.sin(u1);

            for (int j = 0; j < sides; j++) {
                float v0 = (float) (2.0 * Math.PI * j / sides);
                float v1 = (float) (2.0 * Math.PI * (j + 1) / sides);
                float cv0 = (float) Math.cos(v0), sv0 = (float) Math.sin(v0);
                float cv1 = (float) Math.cos(v1), sv1 = (float) Math.sin(v1);

                float R0 = majorR + minorR * cv0, y0 = minorR * sv0;
                float R1 = majorR + minorR * cv1, y1 = minorR * sv1;

                quad(buf, m,
                        cu0 * R0, y0, su0 * R0,
                        cu1 * R0, y0, su1 * R0,
                        cu1 * R1, y1, su1 * R1,
                        cu0 * R1, y1, su0 * R1,
                        r, g, b, a);
            }
        }
    }

    private static void drawTaperedTubeSegment(BufferBuilder buf, Matrix4f m, float[] a, float[] b, int sides,
                                               int r0, int g0, int b0, int r1, int g1, int b1, int alpha) {
        float dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2];
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) return;
        float tx = dx / len, ty = dy / len, tz = dz / len;
        float refX = Math.abs(ty) > 0.9f ? 1f : 0f, refY = Math.abs(ty) > 0.9f ? 0f : 1f, refZ = 0f;
        float ux = ty * refZ - tz * refY, uy = tz * refX - tx * refZ, uz = tx * refY - ty * refX;
        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen; uy /= uLen; uz /= uLen;
        float vx = ty * uz - tz * uy, vy = tz * ux - tx * uz, vz = tx * uy - ty * ux;

        for (int i = 0; i < sides; i++) {
            float a0 = (float) (2.0 * Math.PI * i / sides);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / sides);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            float p0x = a[0] + (ux * c0 + vx * s0) * a[3], p0y = a[1] + (uy * c0 + vy * s0) * a[3], p0z = a[2] + (uz * c0 + vz * s0) * a[3];
            float p1x = a[0] + (ux * c1 + vx * s1) * a[3], p1y = a[1] + (uy * c1 + vy * s1) * a[3], p1z = a[2] + (uz * c1 + vz * s1) * a[3];
            float q1x = b[0] + (ux * c1 + vx * s1) * b[3], q1y = b[1] + (uy * c1 + vy * s1) * b[3], q1z = b[2] + (uz * c1 + vz * s1) * b[3];
            float q0x = b[0] + (ux * c0 + vx * s0) * b[3], q0y = b[1] + (uy * c0 + vy * s0) * b[3], q0z = b[2] + (uz * c0 + vz * s0) * b[3];

            buf.vertex(m, p0x, p0y, p0z).color(r0, g0, b0, alpha);
            buf.vertex(m, p1x, p1y, p1z).color(r0, g0, b0, alpha);
            buf.vertex(m, q1x, q1y, q1z).color(r1, g1, b1, alpha);

            buf.vertex(m, p0x, p0y, p0z).color(r0, g0, b0, alpha);
            buf.vertex(m, q1x, q1y, q1z).color(r1, g1, b1, alpha);
            buf.vertex(m, q0x, q0y, q0z).color(r1, g1, b1, alpha);
        }
    }

    private static void drawOctahedron(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                       float rad, float h, int r, int g, int b, int a) {
        float[][] eq = {{cx + rad, cy, cz}, {cx, cy, cz + rad}, {cx - rad, cy, cz}, {cx, cy, cz - rad}};
        int dr = darken(r, 0.72f), dg = darken(g, 0.72f), db = darken(b, 0.72f);
        for (int i = 0; i < 4; i++) {
            float[] p1 = eq[i], p2 = eq[(i + 1) & 3];
            buf.vertex(m, cx, cy + h, cz).color(r, g, b, a);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(r, g, b, a);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(r, g, b, a);

            buf.vertex(m, cx, cy - h, cz).color(dr, dg, db, a);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(dr, dg, db, a);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(dr, dg, db, a);
        }
    }

    private static void drawBox(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                float hx, float hy, float hz, int r, int g, int b, int a) {
        float x0 = cx - hx, x1 = cx + hx, y0 = cy - hy, y1 = cy + hy, z0 = cz - hz, z1 = cz + hz;
        int dr = darken(r, 0.72f), dg = darken(g, 0.72f), db = darken(b, 0.72f);
        int hiR = brighten(r, 0.25f), hiG = brighten(g, 0.25f), hiB = brighten(b, 0.25f);
        quad(buf, m, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, hiR, hiG, hiB, a);
        quad(buf, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, dr, dg, db, a);
        quad(buf, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        quad(buf, m, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, a);
        quad(buf, m, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, dr, dg, db, a);
        quad(buf, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, dr, dg, db, a);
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

    private static int brighten(int c, float t) {
        return Math.min(255, Math.round(c + (255 - c) * t));
    }

    private static int darken(int c, float f) {
        return Math.max(0, Math.min(255, Math.round(c * f)));
    }
}