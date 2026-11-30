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
    public static final Identifier UI_FONT = Identifier.of("snowless", "clean");

    private GlassUi() {}

    public static Text styled(String text) {
        return Text.literal(text).setStyle(Style.EMPTY.withFont(UI_FONT));
    }

    public static void drawText(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale) {
        drawText(context, tr, text, x, y, color, scale, false);
    }

    public static void drawTextShadow(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale) {
        drawText(context, tr, text, x, y, color, scale, true);
    }

    public static void drawText(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale, boolean shadow) {
        if (((color >>> 24) & 0xFF) <= 2) return;
        context.getMatrices().push();
        context.getMatrices().translate(x, y, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.drawText(tr, styled(text), 0, 0, color, shadow);
        context.getMatrices().pop();
    }

    public static float getTextWidth(TextRenderer tr, String text, float scale) {
        return tr.getWidth(styled(text)) * scale;
    }

    public static float smooth(float current, float target, float speed, float dt) {
        float factor = 1.0f - (float) Math.exp(-speed * dt);
        return current + (target - current) * factor;
    }

    public static float easeOutCubic(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return 1f - (float) Math.pow(1f - c, 3);
    }

    // Многослойная мягкая тень или неоновое свечение вокруг прямоугольника
    public static void drawSoftShadow(DrawContext context, float x, float y, float w, float h,
                                      float radius, float spread, int color) {
        int baseA = (color >>> 24) & 0xFF;
        if (baseA <= 1 || spread <= 0.2f) return;
        int rgb = color & 0x00FFFFFF;
        int layers = 5;
        for (int i = layers; i >= 1; i--) {
            float t = (float) i / (float) layers;
            float expand = spread * t;
            float falloff = (1f - t * 0.82f);
            int a = Math.max(1, Math.round((baseA / (float) layers) * falloff * 1.45f));
            drawRoundedRect(context, x - expand, y - expand * 0.65f,
                    w + expand * 2f, h + expand * 2f, radius + expand * 0.7f, (a << 24) | rgb);
        }
    }

    // Тонкий стеклянный блик вдоль верхнего края панели/карточки (затухает к углам)
    public static void drawTopHighlight(DrawContext context, float x, float y, float w, float radius, int color) {
        int a = (color >>> 24) & 0xFF;
        if (a <= 1) return;
        float pad = Math.min(radius + 2f, w * 0.35f);
        float x0 = x + pad;
        float x3 = x + w - pad;
        if (x3 - x0 <= 2f) return;
        float x1 = x0 + (x3 - x0) * 0.28f;
        float x2 = x3 - (x3 - x0) * 0.28f;
        float y0 = y + 0.5f;
        float y1 = y + 1.35f;

        int r = (color >>> 16) & 0xFF;
        int g = (color >>> 8) & 0xFF;
        int b = color & 0xFF;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);

        buf.vertex(m, x0, y0, 0f).color(r, g, b, 0);
        buf.vertex(m, x0, y1, 0f).color(r, g, b, 0);
        buf.vertex(m, x1, y0, 0f).color(r, g, b, a);
        buf.vertex(m, x1, y1, 0f).color(r, g, b, a / 3);
        buf.vertex(m, x2, y0, 0f).color(r, g, b, a);
        buf.vertex(m, x2, y1, 0f).color(r, g, b, a / 3);
        buf.vertex(m, x3, y0, 0f).color(r, g, b, 0);
        buf.vertex(m, x3, y1, 0f).color(r, g, b, 0);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawRoundedRect(DrawContext context, float x, float y, float w, float h, float radius, int color) {
        drawRoundedGradient(context, x, y, w, h, radius, color, color);
    }

    public static void drawRoundedGradient(DrawContext context, float x, float y, float w, float h, float radius,
                                           int topColor, int bottomColor) {
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        int segments = 16;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);

        putVerticalGradientVertex(buf, m, x + w * 0.5f, y + h * 0.5f, y, h, topColor, bottomColor);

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
                putVerticalGradientVertex(buf, m, vx, vy, y, h, topColor, bottomColor);
            }
        }
        putVerticalGradientVertex(buf, m, x + w - r, y, y, h, topColor, bottomColor);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawRoundedHorizontalGradient(DrawContext context, float x, float y, float w, float h, float radius,
                                                     int leftColor, int rightColor) {
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        int segments = 16;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);

        putHorizontalGradientVertex(buf, m, x + w * 0.5f, y + h * 0.5f, x, w, leftColor, rightColor);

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
                putHorizontalGradientVertex(buf, m, vx, vy, x, w, leftColor, rightColor);
            }
        }
        putHorizontalGradientVertex(buf, m, x + w - r, y, x, w, leftColor, rightColor);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawRoundedOutline(DrawContext context, float x, float y, float w, float h, float radius,
                                          float thickness, int color) {
        int a = (color >>> 24) & 0xFF;
        if (w <= 0f || h <= 0f || a <= 1) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        float ir = Math.max(0f, r - thickness);
        int segments = 14;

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
        int a = (color >>> 24) & 0xFF;
        if (radius <= 0.1f || a <= 1) return;
        int segments = 24;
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

    // Мягкий радиальный ореол (в центре яркий, к краю уходит в 0)
    public static void drawGlowCircle(DrawContext context, float cx, float cy, float radius, int color) {
        int a = (color >>> 24) & 0xFF;
        if (radius <= 0.1f || a <= 1) return;
        int segments = 24;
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
            buf.vertex(m, cx + (float) Math.cos(angle) * radius, cy + (float) Math.sin(angle) * radius, 0f).color(r, g, b, 0);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    // Гладкое кольцо (для векторных иконок и кольца выбора цвета)
    public static void drawRing(DrawContext context, float cx, float cy, float radius, float thickness, int color) {
        int a = (color >>> 24) & 0xFF;
        if (radius <= 0.2f || a <= 1) return;
        float inner = Math.max(0f, radius - thickness);
        int segments = 24;
        int r = (color >>> 16) & 0xFF;
        int g = (color >>> 8) & 0xFF;
        int b = color & 0xFF;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        for (int i = 0; i <= segments; i++) {
            float angle = (float) (i * 2.0 * Math.PI / segments);
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            buf.vertex(m, cx + cos * radius, cy + sin * radius, 0f).color(r, g, b, a);
            buf.vertex(m, cx + cos * inner,  cy + sin * inner,  0f).color(r, g, b, a);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    // Тонкий отрезок с точной толщиной для векторных иконок
    public static void drawLine(DrawContext context, float x1, float y1, float x2, float y2, float thickness, int color) {
        int a = (color >>> 24) & 0xFF;
        if (a <= 1) return;
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.01f) return;

        float nx = -dy / len * (thickness * 0.5f);
        float ny = dx / len * (thickness * 0.5f);

        int r = (color >>> 16) & 0xFF;
        int g = (color >>> 8) & 0xFF;
        int b = color & 0xFF;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        buf.vertex(m, x1 + nx, y1 + ny, 0f).color(r, g, b, a);
        buf.vertex(m, x1 - nx, y1 - ny, 0f).color(r, g, b, a);
        buf.vertex(m, x2 + nx, y2 + ny, 0f).color(r, g, b, a);
        buf.vertex(m, x2 - nx, y2 - ny, 0f).color(r, g, b, a);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static int darken(int rgb, float factor) {
        int r = Math.max(0, Math.min(255, Math.round(((rgb >> 16) & 0xFF) * factor)));
        int g = Math.max(0, Math.min(255, Math.round(((rgb >> 8) & 0xFF) * factor)));
        int b = Math.max(0, Math.min(255, Math.round((rgb & 0xFF) * factor)));
        return (r << 16) | (g << 8) | b;
    }

    public static int brighten(int rgb, float amount) {
        int r = Math.min(255, Math.round(((rgb >> 16) & 0xFF) + (255 - ((rgb >> 16) & 0xFF)) * amount));
        int g = Math.min(255, Math.round(((rgb >> 8) & 0xFF) + (255 - ((rgb >> 8) & 0xFF)) * amount));
        int b = Math.min(255, Math.round((rgb & 0xFF) + (255 - (rgb & 0xFF)) * amount));
        return (r << 16) | (g << 8) | b;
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

    private static void putVerticalGradientVertex(BufferBuilder buf, Matrix4f m, float vx, float vy, float topY, float h,
                                                  int topColor, int bottomColor) {
        float t = Math.max(0f, Math.min(1f, (vy - topY) / Math.max(1f, h)));
        int col = lerpColor(topColor, bottomColor, t);
        buf.vertex(m, vx, vy, 0f).color((col >>> 16) & 0xFF, (col >>> 8) & 0xFF, col & 0xFF, (col >>> 24) & 0xFF);
    }

    private static void putHorizontalGradientVertex(BufferBuilder buf, Matrix4f m, float vx, float vy, float leftX, float w,
                                                    int leftColor, int rightColor) {
        float t = Math.max(0f, Math.min(1f, (vx - leftX) / Math.max(1f, w)));
        int col = lerpColor(leftColor, rightColor, t);
        buf.vertex(m, vx, vy, 0f).color((col >>> 16) & 0xFF, (col >>> 8) & 0xFF, col & 0xFF, (col >>> 24) & 0xFF);
    }
}