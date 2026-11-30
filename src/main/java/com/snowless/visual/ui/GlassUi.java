package com.snowless.visual.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;

public final class GlassUi {
    public static final Identifier HANDWRITTEN_FONT = Identifier.of("snowless", "handwritten");

    private GlassUi() {}

    public static Text styled(String text) {
        return Text.literal(text).setStyle(Style.EMPTY.withFont(HANDWRITTEN_FONT));
    }

    public static void drawText(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale) {
        drawText(context, tr, text, x, y, color, scale, false);
    }

    public static void drawTextShadow(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale) {
        drawText(context, tr, text, x, y, color, scale, true);
    }

    public static void drawText(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale, boolean shadow) {
        context.getMatrices().push();
        context.getMatrices().translate(x, y, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.drawText(tr, styled(text), 0, 0, color, shadow);
        context.getMatrices().pop();
    }

    public static float getTextWidth(TextRenderer tr, String text, float scale) {
        return tr.getWidth(styled(text)) * scale;
    }

    // Белое матовое стекло в стиле EvoVisuals
    public static void drawFrostedPanel(DrawContext context, float x, float y, float w, float h, float r,
                                        int topBg, int bottomBg, int borderColor, float alphaMult) {
        // Мягкая внешняя тень для отделения от светлого фона
        drawRoundedRect(context, x - 1.5f, y + 1.5f, w + 3f, h + 2.5f, r + 2f, applyAlpha(0x28080D16, alphaMult));
        drawRoundedGradient(context, x, y, w, h, r, applyAlpha(topBg, alphaMult), applyAlpha(bottomBg, alphaMult));
        // Верхний глянцевый блик
        float sheenH = Math.max(5f, h * 0.34f);
        drawRoundedGradient(context, x + 1f, y + 1f, w - 2f, sheenH, Math.max(1f, r - 1f),
                applyAlpha(0x34FFFFFF, alphaMult), applyAlpha(0x00FFFFFF, alphaMult));
        // Чёткая белая окантовка
        drawRoundedOutline(context, x, y, w, h, r, 1.05f, applyAlpha(borderColor, alphaMult));
    }

    public static void drawGlassPanel(DrawContext context, float x, float y, float w, float h, float r,
                                      int topBg, int bottomBg, int borderColor) {
        drawRoundedGradient(context, x, y, w, h, r, topBg, bottomBg);
        float sheenH = Math.max(4f, h * 0.36f);
        drawRoundedGradient(context, x + 1f, y + 1f, w - 2f, sheenH, Math.max(1f, r - 1f), 0x28FFFFFF, 0x00FFFFFF);
        drawRoundedOutline(context, x, y, w, h, r, 1.0f, borderColor);
    }

    public static void drawRoundedRect(DrawContext context, float x, float y, float w, float h, float radius, int color) {
        drawRoundedGradient(context, x, y, w, h, radius, color, color);
    }

    public static void drawRoundedGradient(DrawContext context, float x, float y, float w, float h, float radius,
                                           int topColor, int bottomColor) {
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        int segments = 12;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);

        putGradientVertex(buf, m, x + w * 0.5f, y + h * 0.5f, y, h, topColor, bottomColor);

        float[][] corners = {
            {x + w - r, y + r,     (float) (-Math.PI / 2.0), 0f},
            {x + w - r, y + h - r, 0f,                       (float) (Math.PI / 2.0)},
            {x + r,     y + h - r, (float) (Math.PI / 2.0),  (float) Math.PI},
            {x + r,     y + r,     (float) Math.PI,          (float) (Math.PI * 1.5)}
        };

        for (float[] c : corners) {
            for (int i = 0; i <= segments; i++) {
                float angle = c[2] + (c[3] - c[2]) * ((float) i / segments);
                float vx = c[0] + (float) Math.cos(angle) * r;
                float vy = c[1] + (float) Math.sin(angle) * r;
                putGradientVertex(buf, m, vx, vy, y, h, topColor, bottomColor);
            }
        }
        putGradientVertex(buf, m, x + w - r, y, y, h, topColor, bottomColor);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawRoundedOutline(DrawContext context, float x, float y, float w, float h, float radius,
                                          float thickness, int color) {
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        float ir = Math.max(0f, r - thickness);
        int segments = 10;

        int a = (color >>> 24) & 0xFF;
        int cr = (color >>> 16) & 0xFF;
        int cg = (color >>> 8) & 0xFF;
        int cb = color & 0xFF;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);

        float[][] corners = {
            {x + w - r, y + r,     (float) (-Math.PI / 2.0), 0f},
            {x + w - r, y + h - r, 0f,                       (float) (Math.PI / 2.0)},
            {x + r,     y + h - r, (float) (Math.PI / 2.0),  (float) Math.PI},
            {x + r,     y + r,     (float) Math.PI,          (float) (Math.PI * 1.5)}
        };

        for (float[] c : corners) {
            for (int i = 0; i <= segments; i++) {
                float angle = c[2] + (c[3] - c[2]) * ((float) i / segments);
                float cos = (float) Math.cos(angle);
                float sin = (float) Math.sin(angle);
                buf.vertex(m, c[0] + cos * r,  c[1] + sin * r,  0f).color(cr, cg, cb, a);
                buf.vertex(m, c[0] + cos * ir, c[1] + sin * ir, 0f).color(cr, cg, cb, a);
            }
        }
        buf.vertex(m, x + w - r, y, 0f).color(cr, cg, cb, a);
        buf.vertex(m, x + w - r, y + thickness, 0f).color(cr, cg, cb, a);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawCircle(DrawContext context, float cx, float cy, float radius, int color) {
        int segments = 20;
        int a = (color >>> 24) & 0xFF;
        int r = (color >>> 16) & 0xFF;
        int g = (color >>> 8) & 0xFF;
        int b = color & 0xFF;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        buf.vertex(m, cx, cy, 0f).color(r, g, b, a);
        for (int i = 0; i <= segments; i++) {
            float angle = (float) (i * 2.0 * Math.PI / segments);
            buf.vertex(m, cx + (float) Math.cos(angle) * radius, cy + (float) Math.sin(angle) * radius, 0f).color(r, g, b, a);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static int lerpColor(int c1, int c2, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >>> 16) & 0xFF, g2 = (c2 >>> 8) & 0xFF, b2 = c2 & 0xFF;
        int a = Math.round(a1 + (a2 - a1) * t);
        int r = Math.round(r1 + (r2 - r1) * t);
        int g = Math.round(g1 + (g2 - g1) * t);
        int b = Math.round(b1 + (b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static int applyAlpha(int color, float alphaMult) {
        int a = Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alphaMult)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static void putGradientVertex(BufferBuilder buf, Matrix4f m, float vx, float vy, float topY, float h,
                                          int topColor, int bottomColor) {
        float t = Math.max(0f, Math.min(1f, (vy - topY) / Math.max(1f, h)));
        int col = lerpColor(topColor, bottomColor, t);
        buf.vertex(m, vx, vy, 0f).color((col >>> 16) & 0xFF, (col >>> 8) & 0xFF, col & 0xFF, (col >>> 24) & 0xFF);
    }
}