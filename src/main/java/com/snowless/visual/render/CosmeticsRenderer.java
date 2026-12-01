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
        boolean inMenu = client.currentScreen instanceof ClickGuiScreen;

        ItemStack mainHand = player.getMainHandStack();
        boolean showSword3d = swordStyle > 0 && (mainHand.isIn(ItemTags.SWORDS) || (inMenu && ClickGuiScreen.activeCosmeticTab == 3));
        boolean showApple3d = appleStyle > 0 && (mainHand.isOf(Items.GOLDEN_APPLE) || mainHand.isOf(Items.ENCHANTED_GOLDEN_APPLE) || (inMenu && ClickGuiScreen.activeCosmeticTab == 4));

        if (wingsStyle == 0 && hatStyle == 0 && capeStyle == 0 && !showSword3d && !showApple3d) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y;
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;
        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevHeadYaw, player.headYaw);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (hatStyle > 0) renderHat(matrices, player, px, py, pz, headYaw, hatStyle, timeSec);
            if (capeStyle > 0) renderCape(matrices, player, px, py, pz, bodyYaw, capeStyle, timeSec);
            if (wingsStyle > 0) renderWings(matrices, player, px, py, pz, bodyYaw, wingsStyle, timeSec);

            if (showSword3d || showApple3d) {
                matrices.push();
                matrices.translate(px, py + (player.isSneaking() ? 0.72f : 0.92f), pz);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
                matrices.translate(-0.36f, 0.0f, -0.26f);
                if (showSword3d) renderCustomSword3D(matrices, true);
                if (showApple3d) renderCustomApple3D(matrices, true);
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
                                  double px, double py, double pz, float headYaw, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getHatColor();
        int r = (col >> 16) & 0xFF;
        int g = (col >> 8) & 0xFF;
        int b = col & 0xFF;
        float op = SnowlessClient.CONFIG.getHatOpacity();
        int segs = SnowlessClient.CONFIG.getQualitySegments(42);

        float headTopY = player.getHeight() + (player.isSneaking() ? 0.03f : 0.06f);
        matrices.push();
        matrices.translate(px, py + headTopY, pz);

        if (style == 1) {
            // China Hat
            RenderSystem.defaultBlendFunc();
            Matrix4f m = matrices.peek().getPositionMatrix();
            float rad = 0.62f, h = 0.33f;
            int tr = Math.min(255, r + (255 - r) / 2), tg = Math.min(255, g + (255 - g) / 2), tb = Math.min(255, b + (255 - b) / 2);

            BufferBuilder cone = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
            cone.vertex(m, 0f, h, 0f).color(tr, tg, tb, Math.round(240 * op));
            for (int i = 0; i <= segs; i++) {
                float a = (float) (i * 2.0 * Math.PI / segs);
                cone.vertex(m, (float) Math.cos(a) * rad, 0f, (float) Math.sin(a) * rad).color(r, g, b, Math.round(215 * op));
            }
            BuiltBuffer cb = cone.endNullable();
            if (cb != null) BufferRenderer.drawWithGlobalProgram(cb);

            BufferBuilder rim = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
            for (int i = 0; i <= segs; i++) {
                float a = (float) (i * 2.0 * Math.PI / segs);
                float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
                rim.vertex(m, cos * (rad - 0.03f), 0.004f, sin * (rad - 0.03f)).color(255, 255, 255, Math.round(235 * op));
                rim.vertex(m, cos * (rad + 0.015f), -0.002f, sin * (rad + 0.015f)).color(tr, tg, tb, Math.round(220 * op));
            }
            BuiltBuffer rb = rim.endNullable();
            if (rb != null) BufferRenderer.drawWithGlobalProgram(rb);

        } else if (style == 2) {
            // Нимб
            float hover = (float) Math.sin(timeSec * 2.8f) * 0.03f;
            matrices.translate(0f, 0.19f + hover, 0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 1.2f));
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            drawTorus(buf, m, 0.34f, 0.07f, r, g, b, Math.round(90 * op), segs);
            drawTorus(buf, m, 0.34f, 0.032f, r, g, b, Math.round(220 * op), segs);
            drawTorus(buf, m, 0.34f, 0.014f, 255, 255, 255, Math.round(245 * op), segs);
            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);

        } else if (style == 3) {
            // Корона
            matrices.translate(0f, 0.02f, 0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - headYaw));
            RenderSystem.defaultBlendFunc();
            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            int points = 8;
            float cr = 0.27f;
            int alpha = Math.round(235 * op);
            for (int i = 0; i < points; i++) {
                float a0 = (float) (2.0 * Math.PI * i / points);
                float a1 = (float) (2.0 * Math.PI * (i + 1) / points);
                float am = (a0 + a1) * 0.5f;
                float x0 = (float) Math.cos(a0) * cr, z0 = (float) Math.sin(a0) * cr;
                float x1 = (float) Math.cos(a1) * cr, z1 = (float) Math.sin(a1) * cr;
                float xm = (float) Math.cos(am) * (cr + 0.02f), zm = (float) Math.sin(am) * (cr + 0.02f);

                // Основание обода + острый зубец короны
                quad(buf, m, x0, 0f, z0, x1, 0f, z1, x1, 0.07f, z1, x0, 0.07f, z0, r, g, b, alpha);
                buf.vertex(m, x0, 0.07f, z0).color(r, g, b, alpha);
                buf.vertex(m, x1, 0.07f, z1).color(r, g, b, alpha);
                buf.vertex(m, xm, 0.19f, zm).color(255, 255, 255, alpha);
            }
            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);

        } else {
            // Демонические изогнутые рога
            matrices.translate(0f, -0.06f, 0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - headYaw));
            RenderSystem.defaultBlendFunc();
            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            int alpha = Math.round(235 * op);
            for (int side : new int[]{-1, 1}) {
                float[][] pts = {
                        {side * 0.21f, 0.00f,  0.04f, 0.055f},
                        {side * 0.31f, 0.11f,  0.01f, 0.042f},
                        {side * 0.36f, 0.25f, -0.05f, 0.028f},
                        {side * 0.30f, 0.38f, -0.10f, 0.006f}
                };
                for (int s = 0; s < pts.length - 1; s++) {
                    float[] a = pts[s], c = pts[s + 1];
                    quad(buf, m, a[0] - a[3], a[1], a[2], a[0] + a[3], a[1], a[2], c[0] + c[3], c[1], c[2], c[0] - c[3], c[1], c[2], r, g, b, alpha);
                    quad(buf, m, a[0], a[1], a[2] - a[3], a[0], a[1], a[2] + a[3], c[0], c[1], c[2] + c[3], c[0], c[1], c[2] - c[3],
                            Math.min(255, r + 45), Math.min(255, g + 45), Math.min(255, b + 45), alpha);
                }
            }
            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        }

        matrices.pop();
    }

    // ==================== 2. ПЛАЩИ (1=Зимний, 2=Звёздный, 3=Неон, 4=Градиент) ====================
    private static void renderCape(MatrixStack matrices, ClientPlayerEntity player,
                                   double px, double py, double pz, float bodyYaw, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getCapeColor();
        int r = (col >> 16) & 0xFF;
        int g = (col >> 8) & 0xFF;
        int b = col & 0xFF;

        double speed = Math.sqrt(player.getVelocity().horizontalLengthSquared());
        float swingBack = (float) Math.min(52.0, 12.0 + speed * 145.0 + (player.isSprinting() ? 14.0 : 0.0));
        float wave = (float) Math.sin(timeSec * 4.5f) * 4.5f;

        matrices.push();
        matrices.translate(px, py + (player.isSneaking() ? 1.12f : 1.38f), pz);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
        matrices.translate(0.0f, 0.0f, 0.14f);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(swingBack + wave));

        RenderSystem.defaultBlendFunc();
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        float halfW = 0.28f;
        int rows = 8;
        float totalLen = 0.96f;

        for (int i = 0; i < rows; i++) {
            float t0 = (float) i / rows;
            float t1 = (float) (i + 1) / rows;
            float y0 = -t0 * totalLen;
            float y1 = -t1 * totalLen;
            float z0 = (float) Math.sin(timeSec * 5.0f - t0 * 3.0f) * 0.04f * t0;
            float z1 = (float) Math.sin(timeSec * 5.0f - t1 * 3.0f) * 0.04f * t1;

            int r0 = r, g0 = g, b0 = b, a0 = 228;
            int r1 = r, g1 = g, b1 = b, a1 = 228;

            if (style == 1) { // Зимний — плавный переход в морозно-белый низ
                r0 = Math.round(r + (240 - r) * t0 * 0.7f);
                g0 = Math.round(g + (248 - g) * t0 * 0.7f);
                b0 = Math.round(b + (255 - b) * t0 * 0.7f);
                r1 = Math.round(r + (240 - r) * t1 * 0.7f);
                g1 = Math.round(g + (248 - g) * t1 * 0.7f);
                b1 = Math.round(b + (255 - b) * t1 * 0.7f);
            } else if (style == 2) { // Звёздный — глубокий космос + светлая кайма
                r0 = Math.round(r * (0.25f + 0.55f * t0));
                g0 = Math.round(g * (0.25f + 0.55f * t0));
                b0 = Math.round(b * (0.35f + 0.65f * t0));
                r1 = Math.round(r * (0.25f + 0.55f * t1));
                g1 = Math.round(g * (0.25f + 0.55f * t1));
                b1 = Math.round(b * (0.35f + 0.65f * t1));
            } else if (style == 3) { // Неон — яркая светящаяся окантовка по бокам
                float borderW = 0.035f;
                quad(buf, m, -halfW - borderW, y0, z0, -halfW, y0, z0, -halfW, y1, z1, -halfW - borderW, y1, z1, 255, 255, 255, 240);
                quad(buf, m, halfW, y0, z0, halfW + borderW, y0, z0, halfW + borderW, y1, z1, halfW, y1, z1, 255, 255, 255, 240);
            } else { // Градиент — затухание в полупрозрачный шлейф
                a0 = Math.round(235 * (1.0f - t0 * 0.55f));
                a1 = Math.round(235 * (1.0f - t1 * 0.55f));
            }

            buf.vertex(m, -halfW, y0, z0).color(r0, g0, b0, a0);
            buf.vertex(m, halfW, y0, z0).color(r0, g0, b0, a0);
            buf.vertex(m, halfW, y1, z1).color(r1, g1, b1, a1);

            buf.vertex(m, -halfW, y0, z0).color(r0, g0, b0, a0);
            buf.vertex(m, halfW, y1, z1).color(r1, g1, b1, a1);
            buf.vertex(m, -halfW, y1, z1).color(r1, g1, b1, a1);
        }

        // Эмблема ромба в центре плаща
        float midY = -totalLen * 0.44f;
        quad(buf, m, 0f, midY + 0.11f, 0.01f, 0.09f, midY, 0.01f, 0f, midY - 0.11f, 0.01f, -0.09f, midY, 0.01f, 255, 255, 255, 220);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        matrices.pop();
    }

    // ==================== 3. КРЫЛЬЯ (1=Ангел, 2=Демон, 3=Кристалл, 4=Феникс) ====================
    private static void renderWings(MatrixStack matrices, ClientPlayerEntity player,
                                    double px, double py, double pz, float bodyYaw, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getWingsColor();
        float scale = SnowlessClient.CONFIG.getWingsScale();
        int r = (col >> 16) & 0xFF;
        int g = (col >> 8) & 0xFF;
        int b = col & 0xFF;
        boolean darkColor = (r + g + b) < 110;

        double speedSq = player.getVelocity().horizontalLengthSquared();
        float flapSpeed = (speedSq > 0.015 || !player.isOnGround()) ? 5.2f : 2.3f;
        float flapAmp = (speedSq > 0.015 || !player.isOnGround()) ? 17.5f : 8.0f;
        float flapDeg = (float) Math.sin(timeSec * flapSpeed) * flapAmp;

        matrices.push();
        matrices.translate(px, py + (player.isSneaking() ? 0.92f : 1.18f), pz);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - bodyYaw));
        if (player.isSneaking()) matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(22.0f));
        matrices.translate(0.0f, 0.0f, 0.17f);
        matrices.scale(scale, scale, scale);

        if (darkColor) RenderSystem.defaultBlendFunc();
        else RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);

        for (int side : new int[]{-1, 1}) {
            matrices.push();
            matrices.translate(side * 0.07f, 0.0f, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (-26.0f - flapDeg)));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (flapDeg * 0.18f)));

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 1) drawAngelWing(buf, m, side, r, g, b, darkColor);
            else if (style == 2) drawDemonWing(buf, m, side, r, g, b, darkColor);
            else if (style == 3) drawCrystalWing(buf, m, side, r, g, b, timeSec, darkColor);
            else drawPhoenixWing(buf, m, side, r, g, b, timeSec);

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            matrices.pop();
        }
        matrices.pop();
    }

    // ==================== 4. КАСТОМНЫЕ 3D-МЕЧИ (1=Катана, 2=Клеймор, 3=Кинжал, 4=Коса) ====================
    public static void renderCustomSword3D(MatrixStack matrices, boolean worldMode) {
        if (SnowlessClient.CONFIG == null) return;
        int style = SnowlessClient.CONFIG.getSwordStyle();
        if (style == 0) return;
        int col = SnowlessClient.CONFIG.getSwordColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        if (worldMode) {
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-42f));
        } else {
            matrices.translate(0.0f, 0.10f, -0.02f);
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-45f));
        }

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 1) {
                // Катана — длинный изогнутый энергетический клинок
                for (int i = 0; i < 6; i++) {
                    float t0 = i / 6f, t1 = (i + 1) / 6f;
                    float y0 = 0.08f + t0 * 0.92f, y1 = 0.08f + t1 * 0.92f;
                    float x0 = t0 * t0 * 0.11f, x1 = t1 * t1 * 0.11f;
                    float w0 = 0.042f * (1f - t0 * 0.55f), w1 = 0.042f * (1f - t1 * 0.55f);
                    quad(buf, m, x0 - w0, y0, 0f, x0 + w0, y0, 0f, x1 + w1, y1, 0f, x1 - w1, y1, 0f, r, g, b, 195);
                    quad(buf, m, x0 - w0 * 0.4f, y0, 0.005f, x0 + w0 * 0.4f, y0, 0.005f, x1 + w1 * 0.4f, y1, 0.005f, x1 - w1 * 0.4f, y1, 0.005f, 255, 255, 255, 240);
                }
            } else if (style == 2) {
                // Клеймор — широкий двуручный меч с крестовиной
                quad(buf, m, -0.14f, 0.07f, 0f, 0.14f, 0.07f, 0f, 0.14f, 0.11f, 0f, -0.14f, 0.11f, 0f, 255, 255, 255, 225);
                quad(buf, m, -0.065f, 0.11f, 0f, 0.065f, 0.11f, 0f, 0.048f, 0.88f, 0f, -0.048f, 0.88f, 0f, r, g, b, 190);
                buf.vertex(m, -0.048f, 0.88f, 0f).color(r, g, b, 190);
                buf.vertex(m, 0.048f, 0.88f, 0f).color(r, g, b, 190);
                buf.vertex(m, 0f, 1.04f, 0f).color(255, 255, 255, 245);
            } else if (style == 3) {
                // Кинжал — компактное острое ромбовидное лезвие
                quad(buf, m, 0f, 0.06f, 0f, 0.068f, 0.24f, 0f, 0f, 0.62f, 0f, -0.068f, 0.24f, 0f, r, g, b, 210);
                quad(buf, m, 0f, 0.10f, 0.005f, 0.032f, 0.24f, 0.005f, 0f, 0.56f, 0.005f, -0.032f, 0.24f, 0.005f, 255, 255, 255, 245);
            } else {
                // Коса — древко + широкое серповидное лезвие
                quad(buf, m, -0.018f, -0.12f, 0f, 0.018f, -0.12f, 0f, 0.018f, 0.94f, 0f, -0.018f, 0.94f, 0f, 255, 255, 255, 210);
                quad(buf, m, 0f, 0.94f, 0f, 0f, 0.80f, 0f, -0.34f, 0.78f, 0f, -0.30f, 0.96f, 0f, r, g, b, 205);
                buf.vertex(m, -0.30f, 0.96f, 0f).color(r, g, b, 205);
                buf.vertex(m, -0.34f, 0.78f, 0f).color(r, g, b, 205);
                buf.vertex(m, -0.58f, 0.58f, 0f).color(255, 255, 255, 245);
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

    // ==================== 5. КАСТОМНЫЕ ЗОЛОТЫЕ ЯБЛОКИ ====================
    public static void renderCustomApple3D(MatrixStack matrices, boolean worldMode) {
        if (SnowlessClient.CONFIG == null) return;
        int style = SnowlessClient.CONFIG.getAppleStyle();
        if (style == 0) return;

        int col = switch (style) {
            case 2 -> 0xFF3352;
            case 3 -> 0x35F59A;
            case 4 -> 0xA855FF;
            default -> SnowlessClient.CONFIG.getAppleColor();
        };
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        if (!worldMode) matrices.translate(0.0f, 0.04f, 0.0f);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 2.2f));

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            // Кристаллическая светящаяся оболочка яблока + вращающиеся искры
            drawTorus(buf, m, 0.16f, 0.022f, r, g, b, 190, 20);
            for (int i = 0; i < 4; i++) {
                float a = timeSec * 3.0f + (float) (i * Math.PI * 0.5);
                float sx = (float) Math.cos(a) * 0.18f;
                float sy = (float) Math.sin(timeSec * 4.0f + i) * 0.07f;
                float sz = (float) Math.sin(a) * 0.18f;
                quad(buf, m, sx, sy + 0.03f, sz, sx + 0.025f, sy, sz, sx, sy - 0.03f, sz, sx - 0.025f, sy, sz, 255, 255, 255, 235);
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

    private static void drawTorus(BufferBuilder buf, Matrix4f m, float majorR, float tubeR, int r, int g, int b, int a, int segs) {
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float rIn = majorR - tubeR, rOut = majorR + tubeR, h = tubeR * 0.55f;
            quad(buf, m, c0 * rIn, h, s0 * rIn, c0 * rOut, h, s0 * rOut, c1 * rOut, h, s1 * rOut, c1 * rIn, h, s1 * rIn, r, g, b, a);
            quad(buf, m, c0 * rIn, -h, s0 * rIn, c1 * rIn, -h, s1 * rIn, c1 * rOut, -h, s1 * rOut, c0 * rOut, -h, s0 * rOut, r, g, b, a);
            quad(buf, m, c0 * rOut, -h, s0 * rOut, c0 * rOut, h, s0 * rOut, c1 * rOut, h, s1 * rOut, c1 * rOut, -h, s1 * rOut, r, g, b, a);
            quad(buf, m, c0 * rIn, -h, s0 * rIn, c1 * rIn, -h, s1 * rIn, c1 * rIn, h, s1 * rIn, c0 * rIn, h, s0 * rIn, r, g, b, a);
        }
    }

    private static void drawAngelWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, boolean dark) {
        int wr = dark ? 90 : Math.min(255, r + (255 - r) * 2 / 3);
        int wg = dark ? 95 : Math.min(255, g + (255 - g) * 2 / 3);
        int wb = dark ? 115 : Math.min(255, b + (255 - b) * 2 / 3);
        int mainA = dark ? 215 : 175, glowA = dark ? 120 : 85;
        float[][] spine = {{0f, 0.04f, 0f}, {0.26f, 0.34f, 0.05f}, {0.62f, 0.48f, 0.11f}, {0.96f, 0.38f, 0.17f}, {1.16f, 0.16f, 0.22f}};
        int feathers = SnowlessClient.CONFIG.visualQuality == 0 ? 5 : 7;
        for (int i = 0; i < feathers; i++) {
            float t = (float) i / (feathers - 1);
            int idx = Math.min(spine.length - 2, (int) (t * (spine.length - 1)));
            float lt = (t * (spine.length - 1)) - idx;
            float rx = MathHelper.lerp(lt, spine[idx][0], spine[idx + 1][0]);
            float ry = MathHelper.lerp(lt, spine[idx][1], spine[idx + 1][1]);
            float rz = MathHelper.lerp(lt, spine[idx][2], spine[idx + 1][2]);
            float len = 0.56f + (float) Math.sin(t * Math.PI) * 0.42f;
            float tx = rx + 0.16f + t * 0.22f, ty = ry - len, tz = rz + 0.08f;
            float hw = 0.115f - t * 0.025f;
            float mx = (rx + tx) * 0.5f, my = (ry + ty) * 0.5f, mz = (rz + tz) * 0.5f;
            drawFeather(buf, m, side, rx, ry, rz, mx, my, mz, tx, ty, tz, hw * 1.4f, r, g, b, glowA);
            drawFeather(buf, m, side, rx, ry, rz, mx, my, mz, tx, ty, tz, hw, wr, wg, wb, mainA);
        }
    }

    private static void drawPhoenixWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, float timeSec) {
        // Огненные перья с ярко-золотым/белым центром
        drawAngelWing(buf, m, side, r, g, b, false);
        float[][] tips = {{0.45f, -0.35f, 0.08f}, {0.82f, -0.45f, 0.14f}, {1.22f, -0.25f, 0.20f}};
        for (int i = 0; i < tips.length; i++) {
            float wag = (float) Math.sin(timeSec * 6.0f + i * 1.3f) * 0.06f;
            float x = tips[i][0], y = tips[i][1] + wag, z = tips[i][2];
            drawFeather(buf, m, side, x, y + 0.18f, z, x + 0.06f, y, z, x + 0.14f, y - 0.26f, z + 0.04f, 0.06f, 255, 240, 180, 210);
        }
    }

    private static void drawFeather(BufferBuilder buf, Matrix4f m, int side,
                                    float rx, float ry, float rz, float mx, float my, float mz,
                                    float tx, float ty, float tz, float hw, int r, int g, int b, int a) {
        buf.vertex(m, side * rx, ry, rz).color(r, g, b, a);
        buf.vertex(m, side * (mx - hw), my, mz).color(r, g, b, a);
        buf.vertex(m, side * tx, ty, tz).color(r, g, b, a / 4);
        buf.vertex(m, side * rx, ry, rz).color(r, g, b, a);
        buf.vertex(m, side * tx, ty, tz).color(r, g, b, a / 4);
        buf.vertex(m, side * (mx + hw), my, mz).color(r, g, b, a);
    }

    private static void drawDemonWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, boolean dark) {
        int memA = dark ? 190 : 120, ribA = dark ? 245 : 225;
        int ribR = dark ? 42 : Math.min(255, r + 65), ribG = dark ? 45 : Math.min(255, g + 65), ribB = dark ? 58 : Math.min(255, b + 65);
        float[] root = {0f, 0.02f, 0f}, horn = {0.42f, 0.54f, 0.08f}, tip1 = {1.18f, 0.64f, 0.22f}, tip2 = {1.06f, 0.04f, 0.20f}, tip3 = {0.68f, -0.36f, 0.14f}, tip4 = {0.26f, -0.44f, 0.07f};
        tri(buf, m, side, root, horn, tip1, r, g, b, memA);
        tri(buf, m, side, root, tip1, tip2, r, g, b, memA);
        tri(buf, m, side, root, tip2, tip3, r, g, b, memA);
        tri(buf, m, side, root, tip3, tip4, r, g, b, memA);
        drawRib(buf, m, side, root, horn, 0.036f, ribR, ribG, ribB, ribA);
        drawRib(buf, m, side, horn, tip1, 0.032f, ribR, ribG, ribB, ribA);
        drawRib(buf, m, side, root, tip2, 0.024f, ribR, ribG, ribB, ribA);
        drawRib(buf, m, side, root, tip3, 0.022f, ribR, ribG, ribB, ribA);
        drawRib(buf, m, side, root, tip4, 0.020f, ribR, ribG, ribB, ribA);
    }

    private static void drawCrystalWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, float timeSec, boolean dark) {
        float[][] blades = {{0.18f, 0.22f, 34f, 0.86f, 0.095f}, {0.22f, 0.08f, 14f, 0.94f, 0.095f}, {0.20f, -0.06f, -8f, 0.78f, 0.085f}, {0.16f, -0.18f, -30f, 0.62f, 0.075f}, {0.12f, -0.28f, -52f, 0.46f, 0.065f}};
        for (int i = 0; i < blades.length; i++) {
            float bx = blades[i][0], by = blades[i][1] + (float) Math.sin(timeSec * 3.0f + i * 0.75f) * 0.03f;
            float ang = (float) Math.toRadians(blades[i][2]), len = blades[i][3], w = blades[i][4];
            float dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            float mx = bx + dx * len * 0.34f, my = by + dy * len * 0.34f, tx = bx + dx * len, ty = by + dy * len;
            drawBlade(buf, m, side, bx, by, mx, my, tx, ty, -dy, dx, w, 0.042f, r, g, b, dark ? 225 : 210);
            if (!dark) drawBlade(buf, m, side, bx, by, mx, my, tx, ty, -dy, dx, w * 0.45f, 0.02f, 255, 255, 255, 230);
        }
    }

    private static void drawBlade(BufferBuilder buf, Matrix4f m, int side, float bx, float by, float mx, float my, float tx, float ty, float px, float py, float w, float depth, int r, int g, int b, int a) {
        float sx = side * bx, smx = side * mx, stx = side * tx;
        float ux = side * (mx + px * w), uy = my + py * w, lx = side * (mx - px * w), ly = my - py * w;
        for (float z : new float[]{-depth, depth}) {
            buf.vertex(m, sx, by, 0f).color(r, g, b, a); buf.vertex(m, ux, uy, 0f).color(r, g, b, a); buf.vertex(m, smx, my, z).color(r, g, b, a);
            buf.vertex(m, sx, by, 0f).color(r, g, b, a); buf.vertex(m, smx, my, z).color(r, g, b, a); buf.vertex(m, lx, ly, 0f).color(r, g, b, a);
            buf.vertex(m, stx, ty, 0f).color(r, g, b, a); buf.vertex(m, smx, my, z).color(r, g, b, a); buf.vertex(m, ux, uy, 0f).color(r, g, b, a);
            buf.vertex(m, stx, ty, 0f).color(r, g, b, a); buf.vertex(m, lx, ly, 0f).color(r, g, b, a); buf.vertex(m, smx, my, z).color(r, g, b, a);
        }
    }

    private static void drawRib(BufferBuilder buf, Matrix4f m, int side, float[] a, float[] b, float hw, int r, int g, int bl, int alpha) {
        float dx = b[0] - a[0], dy = b[1] - a[1], len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float nx = -dy / len * hw, ny = dx / len * hw;
        quad(buf, m, side * (a[0] + nx), a[1] + ny, a[2], side * (a[0] - nx), a[1] - ny, a[2], side * (b[0] - nx * 0.4f), b[1] - ny * 0.4f, b[2], side * (b[0] + nx * 0.4f), b[1] + ny * 0.4f, b[2], r, g, bl, alpha);
    }

    private static void tri(BufferBuilder buf, Matrix4f m, int side, float[] a, float[] b, float[] c, int r, int g, int bl, int alpha) {
        buf.vertex(m, side * a[0], a[1], a[2]).color(r, g, bl, alpha);
        buf.vertex(m, side * b[0], b[1], b[2]).color(r, g, bl, alpha);
        buf.vertex(m, side * c[0], c[1], c[2]).color(r, g, bl, alpha / 2);
    }

    private static void quad(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, bx, by, bz).color(r, g, b, a); buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, cx, cy, cz).color(r, g, b, a); buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }
}