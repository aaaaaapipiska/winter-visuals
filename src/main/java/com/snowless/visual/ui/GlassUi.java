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
    // Тот же шрифт для меню, но растр под реальный размер букв на экране: 1.3×, 2× и 3×.
    // Сильно уменьшенный крупный растр даёт тонкие мыльные буквы, увеличенный мелкий — размытые.
    public static final Identifier MENU_FONT_S = Identifier.of("snowless", "menu_s");
    public static final Identifier MENU_FONT_L = Identifier.of("snowless", "menu_l");
    public static final Identifier MENU_FONT_XL = Identifier.of("snowless", "menu_xl");

    private static Identifier font = UI_FONT;
    private static boolean inMenu;

    private GlassUi() {}

    public static boolean isUiFont(Identifier id) {
        return HUD_FONTS[1].equals(id) || HUD_FONTS[2].equals(id) || UI_FONT.equals(id) || MENU_FONT_S.equals(id) || MENU_FONT_L.equals(id) || MENU_FONT_XL.equals(id);
    }

    /** Меню: подбирает растр под размер буквы на экране. */
    public static void beginMenu(float pixelsPerUnit) {
        float em = 9.5f * 0.56f * pixelsPerUnit; // высота буквы типичной подписи меню в пикселях экрана
        font = em < 12.5f ? MENU_FONT_S : em < 21f ? MENU_FONT_L : MENU_FONT_XL;
        String face=com.snowless.visual.SnowlessClient.CONFIG.menuTypeface;
        if ("Manrope".equals(face)) font=HUD_FONTS[1];
        if ("Comfortaa".equals(face)) font=HUD_FONTS[2];
        MenuTypeface.setDensity(pixelsPerUnit);
        inMenu = true;
    }

    public static void endMenu() {
        font = UI_FONT;
        inMenu = false;
    }

    static com.snowless.visual.config.SnowlessConfig.HudWidgetConfig widget;
    private static final Identifier[] HUD_FONTS={UI_FONT,Identifier.of("snowless","manrope"),
            Identifier.of("snowless","comfortaa"),Identifier.of("minecraft","default")};

    private static Identifier textFont() {
        if (widget!=null && widget.font>0 && widget.font<HUD_FONTS.length) return HUD_FONTS[widget.font];
        if (inMenu) return font;
        var cfg = com.snowless.visual.SnowlessClient.CONFIG;
        if (cfg == null || cfg.getHudGlobalScale() >= .75f) return UI_FONT;
        double pixels = cfg.getHudGlobalScale() * net.minecraft.client.MinecraftClient.getInstance().getWindow().getScaleFactor();
        return pixels < 1.85 ? MENU_FONT_S : pixels < 2.8 ? MENU_FONT_L : UI_FONT;
    }

    public static Text styled(String text) {
        return Text.literal(text).setStyle(Style.EMPTY.withFont(textFont()));
    }

    public static void drawText(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale) {
        drawText(context, tr, text, x, y, color, scale, false);
    }

    public static void drawTextShadow(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale) {
        drawText(context, tr, text, x, y, color, scale, true);
    }

    public static void drawText(DrawContext context, TextRenderer tr, String text, float x, float y, int color, float scale, boolean shadow) {
        if (widget!=null) {
            scale*=widget.textScale;
            if (widget.textColor!=0) color=applyAlpha(widget.textColor,(color>>>24)/255f);
        }
        if (((color >>> 24) & 0xFF) <= 2) return;
        // Ставим начало строки ровно на физический пиксель: на дробных координатах буквы «плывут»
        Matrix4f pm = context.getMatrices().peek().getPositionMatrix();
        double gs = net.minecraft.client.MinecraftClient.getInstance().getWindow().getScaleFactor();
        if (gs > 0 && Math.abs(pm.m01()) < 1e-4f && Math.abs(pm.m10()) < 1e-4f && pm.m00() > 1e-4f && pm.m11() > 1e-4f) {
            float sx = pm.m00() * x + pm.m30(), sy = pm.m11() * y + pm.m31();
            x += (float) (Math.round(sx * gs) / gs - sx) / pm.m00();
            y += (float) (Math.round(sy * gs) / gs - sy) / pm.m11();
        }
        if (inMenu && MenuTypeface.supports(text,scale)) {
            MenuTypeface.draw(context,text,x,y,color,scale);
            return;
        }
        Text styledText = styled(text);
        context.getMatrices().push();
        context.getMatrices().translate(x, y, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.drawText(tr, styledText, 0, 0, color, shadow);
        context.getMatrices().pop();
    }

    /** Один физический пиксель экрана в текущих локальных единицах по X (для жирного начертания). */
    public static float pixelX(DrawContext context) {
        double gs = net.minecraft.client.MinecraftClient.getInstance().getWindow().getScaleFactor();
        float sx = Math.abs(context.getMatrices().peek().getPositionMatrix().m00());
        return (float) (1.0 / (Math.max(1.0, gs) * Math.max(1e-3f, sx)));
    }

    // Ширина строки в шрифте интерфейса: меню и HUD меряют одни и те же подписи каждый кадр
    private static final java.util.HashMap<Identifier, java.util.HashMap<String, Integer>> WIDTHS = new java.util.HashMap<>();
    private static TextRenderer widthsOwner;

    public static float getTextWidth(TextRenderer tr, String text, float scale) {
        if (widget!=null) scale*=widget.textScale;
        if (inMenu && MenuTypeface.supports(text,scale)) return MenuTypeface.width(text,scale);
        if (tr != widthsOwner) { WIDTHS.clear(); widthsOwner = tr; }
        java.util.HashMap<String, Integer> map = WIDTHS.computeIfAbsent(textFont(), k -> new java.util.HashMap<>());
        if (map.size() > 4096) map.clear();
        Integer w = map.get(text);
        if (w == null) { w = tr.getWidth(styled(text)); map.put(text, w); }
        return w * scale;
    }

    // Плавный переход карусели режимов со смещением и мягким размытием в движении
    public static void drawCarouselText(DrawContext ctx, TextRenderer tr, String prevText, String curText,
                                        float cx, float y, float prog, int dir, int color, float scale) {
        float t = easeOutCubic(Math.max(0f, Math.min(1f, prog)));
        float travel = 16f;
        float blur = (1f - t) * 2.2f;

        if (prevText != null && !prevText.isEmpty() && t < 0.98f) {
            float outA = (1f - t) * (1f - t);
            float ox = cx - dir * travel * t - getTextWidth(tr, prevText, scale) * 0.5f;
            if (blur > 0.25f) {
                drawText(ctx, tr, prevText, ox - dir * blur, y, applyAlpha(color, outA * 0.35f), scale);
                drawText(ctx, tr, prevText, ox + dir * blur, y, applyAlpha(color, outA * 0.35f), scale);
            }
            drawText(ctx, tr, prevText, ox, y, applyAlpha(color, outA), scale);
        }

        float ix = cx + dir * travel * (1f - t) - getTextWidth(tr, curText, scale) * 0.5f;
        if (blur > 0.25f) {
            drawText(ctx, tr, curText, ix - dir * blur, y, applyAlpha(color, t * 0.32f), scale);
            drawText(ctx, tr, curText, ix + dir * blur, y, applyAlpha(color, t * 0.32f), scale);
        }
        drawText(ctx, tr, curText, ix, y, applyAlpha(color, t), scale);
    }

    public static float smooth(float current, float target, float speed, float dt) {
        float factor = 1.0f - (float) Math.exp(-speed * dt);
        return current + (target - current) * factor;
    }

    public static float easeOutCubic(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return 1f - (float) Math.pow(1f - c, 3);
    }

    public static float[] rgbToHsv(int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float h = 0f;
        if (d > 1e-5f) {
            if (max == r) h = ((g - b) / d + (g < b ? 6f : 0f)) / 6f;
            else if (max == g) h = ((b - r) / d + 2f) / 6f;
            else h = ((r - g) / d + 4f) / 6f;
        }
        float s = max <= 1e-5f ? 0f : d / max;
        return new float[]{h, s, max};
    }

    public static int hsvToRgb(float h, float s, float v) {
        h = ((h % 1f) + 1f) % 1f;
        s = Math.max(0f, Math.min(1f, s));
        v = Math.max(0f, Math.min(1f, v));
        int i = (int) Math.floor(h * 6f);
        float f = h * 6f - i;
        float p = v * (1f - s);
        float q = v * (1f - f * s);
        float t = v * (1f - (1f - f) * s);
        float r, g, b;
        switch (i % 6) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        return (Math.round(r * 255f) << 16) | (Math.round(g * 255f) << 8) | Math.round(b * 255f);
    }

    // 2D-квадрат палитры (Насыщенность X × Яркость Y)
    public static void drawSvSquare(DrawContext ctx, float x, float y, float w, float h, float hue, float alpha) {
        int pure = hsvToRgb(hue, 1f, 1f);
        int pr = (pure >> 16) & 0xFF, pg = (pure >> 8) & 0xFF, pb = pure & 0xFF;
        int a = Math.round(255f * Math.max(0f, Math.min(1f, alpha)));
        if (a <= 2) return;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();

        // Слой 1: горизонтальный градиент Белый -> Чистый оттенок
        BufferBuilder b1 = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        b1.vertex(m, x, y, 0f).color(255, 255, 255, a);
        b1.vertex(m, x, y + h, 0f).color(255, 255, 255, a);
        b1.vertex(m, x + w, y + h, 0f).color(pr, pg, pb, a);
        b1.vertex(m, x, y, 0f).color(255, 255, 255, a);
        b1.vertex(m, x + w, y + h, 0f).color(pr, pg, pb, a);
        b1.vertex(m, x + w, y, 0f).color(pr, pg, pb, a);
        BuiltBuffer built1 = b1.endNullable();
        if (built1 != null) BufferRenderer.drawWithGlobalProgram(built1);

        // Слой 2: вертикальный градиент Прозрачный -> Чёрный
        BufferBuilder b2 = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        b2.vertex(m, x, y, 0f).color(0, 0, 0, 0);
        b2.vertex(m, x, y + h, 0f).color(0, 0, 0, a);
        b2.vertex(m, x + w, y + h, 0f).color(0, 0, 0, a);
        b2.vertex(m, x, y, 0f).color(0, 0, 0, 0);
        b2.vertex(m, x + w, y + h, 0f).color(0, 0, 0, a);
        b2.vertex(m, x + w, y, 0f).color(0, 0, 0, 0);
        BuiltBuffer built2 = b2.endNullable();
        if (built2 != null) BufferRenderer.drawWithGlobalProgram(built2);

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        drawRoundedOutline(ctx, x, y, w, h, 2f, 0.7f, applyAlpha(0x38FFFFFF, alpha));
    }

    // Радужная полоса выбора оттенка (Hue)
    public static void drawHueBar(DrawContext ctx, float x, float y, float w, float h, float alpha) {
        int[] stops = {0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF, 0xFF0000};
        int a = Math.round(255f * Math.max(0f, Math.min(1f, alpha)));
        if (a <= 2) return;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        float segW = w / 6f;
        for (int i = 0; i < 6; i++) {
            float x0 = x + i * segW;
            float x1 = x0 + segW;
            int c0 = stops[i], c1 = stops[i + 1];
            int r0 = (c0 >> 16) & 0xFF, g0 = (c0 >> 8) & 0xFF, b0 = c0 & 0xFF;
            int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;

            buf.vertex(m, x0, y, 0f).color(r0, g0, b0, a);
            buf.vertex(m, x0, y + h, 0f).color(r0, g0, b0, a);
            buf.vertex(m, x1, y + h, 0f).color(r1, g1, b1, a);
            buf.vertex(m, x0, y, 0f).color(r0, g0, b0, a);
            buf.vertex(m, x1, y + h, 0f).color(r1, g1, b1, a);
            buf.vertex(m, x1, y, 0f).color(r1, g1, b1, a);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        drawRoundedOutline(ctx, x, y, w, h, 2f, 0.65f, applyAlpha(0x32FFFFFF, alpha));
    }

    // Полоса прозрачности (Alpha) с шахматной подложкой
    public static void drawAlphaBar(DrawContext ctx, float x, float y, float w, float h, int rgb, float alpha) {
        drawRoundedRect(ctx, x, y, w, h, 2f, applyAlpha(0xFF202532, alpha));
        float cell = Math.max(3f, h * 0.5f);
        int cols = (int) Math.ceil(w / cell);
        for (int c = 0; c < cols; c++) {
            for (int r = 0; r < 2; r++) {
                if (((c + r) & 1) == 0) continue;
                float cx = x + c * cell;
                float cy = y + r * (h * 0.5f);
                float cw = Math.min(cell, x + w - cx);
                ctx.fill(Math.round(cx), Math.round(cy), Math.round(cx + cw), Math.round(cy + h * 0.5f),
                        applyAlpha(0xFF3A4154, alpha));
            }
        }
        drawRoundedHorizontalGradient(ctx, x, y, w, h, 2f,
                applyAlpha(rgb & 0x00FFFFFF, 0f),
                applyAlpha(0xFF000000 | (rgb & 0x00FFFFFF), alpha));
        drawRoundedOutline(ctx, x, y, w, h, 2f, 0.65f, applyAlpha(0x32FFFFFF, alpha));
    }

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

    public static void drawTopHighlight(DrawContext context, float x, float y, float w, float radius, int color) {
        int a = (color >>> 24) & 0xFF;
        if (a <= 1) return;
        float pad = Math.min(radius + 2f, w * 0.35f);
        float x0 = x + pad, x3 = x + w - pad;
        if (x3 - x0 <= 2f) return;
        float x1 = x0 + (x3 - x0) * 0.28f, x2 = x3 - (x3 - x0) * 0.28f;
        float y0 = y + 0.5f, y1 = y + 1.35f;
        int r = (color >>> 16) & 0xFF, g = (color >>> 8) & 0xFF, b = color & 0xFF;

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

    // Те же углы, что у исходных дуг. На кадре меняются только центр и радиус.
    private static final float[] FILL_ARCS = arcs(14);
    private static final float[] OUTLINE_ARCS = arcs(12);
    private static final float[] PANEL_ARCS = arcs(8);
    private static final float[] CIRCLE = circlePoints(22);

    private static float[] arcs(int segments) {
        float[] points = new float[8 * (segments + 1)];
        int n = 0;
        for (int k = 0; k < 4; k++) {
            float start = (float) ((k - 1) * Math.PI / 2.0);
            float end = (float) (k * Math.PI / 2.0);
            for (int i = 0; i <= segments; i++) {
                float angle = start + (end - start) * ((float) i / segments);
                points[n++] = (float) Math.cos(angle);
                points[n++] = (float) Math.sin(angle);
            }
        }
        return points;
    }

    private static float[] circlePoints(int segments) {
        float[] points = new float[2 * (segments + 1)];
        for (int i = 0; i <= segments; i++) {
            float angle = (float) (i * 2.0 * Math.PI / segments);
            points[i * 2] = (float) Math.cos(angle);
            points[i * 2 + 1] = (float) Math.sin(angle);
        }
        return points;
    }

    public static void drawRoundedGradient(DrawContext context, float x, float y, float w, float h, float radius,
                                           int topColor, int bottomColor) {
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        putVertGrad(buf, m, x + w * 0.5f, y + h * 0.5f, y, h, topColor, bottomColor);
        for (int k = 0; k < 4; k++) {
            float cx = k < 2 ? x + w - r : x + r;
            float cy = k == 0 || k == 3 ? y + r : y + h - r;
            int count = FILL_ARCS.length / 4;
            for (int i = k * count; i < (k + 1) * count; i += 2) {
                float cos = FILL_ARCS[i], sin = FILL_ARCS[i + 1];
                putVertGrad(buf, m, cx + cos * r, cy + sin * r, y, h, topColor, bottomColor);
            }
        }
        putVertGrad(buf, m, x + w - r, y, y, h, topColor, bottomColor);
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawRoundedHorizontalGradient(DrawContext context, float x, float y, float w, float h, float radius,
                                                     int leftColor, int rightColor) {
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        putHorizGrad(buf, m, x + w * 0.5f, y + h * 0.5f, x, w, leftColor, rightColor);
        for (int k = 0; k < 4; k++) {
            float cx = k < 2 ? x + w - r : x + r;
            float cy = k == 0 || k == 3 ? y + r : y + h - r;
            int count = FILL_ARCS.length / 4;
            for (int i = k * count; i < (k + 1) * count; i += 2) {
                float cos = FILL_ARCS[i], sin = FILL_ARCS[i + 1];
                putHorizGrad(buf, m, cx + cos * r, cy + sin * r, x, w, leftColor, rightColor);
            }
        }
        putHorizGrad(buf, m, x + w - r, y, x, w, leftColor, rightColor);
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
        int cr = (color >>> 16) & 0xFF, cg = (color >>> 8) & 0xFF, cb = color & 0xFF;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        for (int k = 0; k < 4; k++) {
            float cx = k < 2 ? x + w - r : x + r;
            float cy = k == 0 || k == 3 ? y + r : y + h - r;
            int count = OUTLINE_ARCS.length / 4;
            for (int i = k * count; i < (k + 1) * count; i += 2) {
                float cos = OUTLINE_ARCS[i], sin = OUTLINE_ARCS[i + 1];
                buf.vertex(m, cx + cos * r, cy + sin * r, 0f).color(cr, cg, cb, a);
                buf.vertex(m, cx + cos * ir, cy + sin * ir, 0f).color(cr, cg, cb, a);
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
        int r = (color >>> 16) & 0xFF, g = (color >>> 8) & 0xFF, b = color & 0xFF;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        buf.vertex(m, cx, cy, 0f).color(r, g, b, a);
        for (int i = 0; i < CIRCLE.length; i += 2) {
            buf.vertex(m, cx + CIRCLE[i] * radius, cy + CIRCLE[i + 1] * radius, 0f).color(r, g, b, a);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawGlowCircle(DrawContext context, float cx, float cy, float radius, int color) {
        int a = (color >>> 24) & 0xFF;
        if (radius <= 0.1f || a <= 1) return;
        int r = (color >>> 16) & 0xFF, g = (color >>> 8) & 0xFF, b = color & 0xFF;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        buf.vertex(m, cx, cy, 0f).color(r, g, b, a);
        for (int i = 0; i < CIRCLE.length; i += 2) {
            buf.vertex(m, cx + CIRCLE[i] * radius, cy + CIRCLE[i + 1] * radius, 0f).color(r, g, b, 0);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawRing(DrawContext context, float cx, float cy, float radius, float thickness, int color) {
        int a = (color >>> 24) & 0xFF;
        if (radius <= 0.2f || a <= 1) return;
        float inner = Math.max(0f, radius - thickness);
        int r = (color >>> 16) & 0xFF, g = (color >>> 8) & 0xFF, b = color & 0xFF;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        for (int i = 0; i < CIRCLE.length; i += 2) {
            float cos = CIRCLE[i], sin = CIRCLE[i + 1];
            buf.vertex(m, cx + cos * radius, cy + sin * radius, 0f).color(r, g, b, a);
            buf.vertex(m, cx + cos * inner, cy + sin * inner, 0f).color(r, g, b, a);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    public static void drawLine(DrawContext context, float x1, float y1, float x2, float y2, float thickness, int color) {
        int a = (color >>> 24) & 0xFF;
        if (a <= 1) return;
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.01f) return;
        float nx = -dy / len * (thickness * 0.5f), ny = dx / len * (thickness * 0.5f);
        int r = (color >>> 16) & 0xFF, g = (color >>> 8) & 0xFF, b = color & 0xFF;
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

    // Общий холодный оттенок стекла с примесью цвета выбранной темы.
    public static int glassAccent(int rgb) {
        return lerpColor(0xBD93FF, rgb & 0xFFFFFF, 0.25f);
    }

    /** Срезанный угол: 0 — верхний правый, 1 — нижний правый, 2 — нижний левый, 3 — верхний левый, -1 — без среза. */
    public static float[] shapePoints(float x, float y, float w, float h, float radius, float cut, int cutCorner) {
        float r = Math.max(0f, Math.min(radius, Math.min(w, h) * 0.5f));
        float c = Math.max(0f, Math.min(cut, Math.min(w, h) * 0.5f));
        int count = PANEL_ARCS.length / 4;
        boolean clipped = cutCorner >= 0 && cutCorner < 4 && c > 0.5f;
        float[] out = new float[clipped ? count * 3 + 4 : PANEL_ARCS.length];
        int n = 0;
        for (int k = 0; k < 4; k++) {
            if (k == cutCorner && c > 0.5f) {
                // Срез: две точки на сторонах вместо дуги
                float tx = k < 2 ? x + w : x, ty = k == 0 || k == 3 ? y : y + h;
                float sx = k == 0 || k == 1 ? -1f : 1f, sy = k == 0 || k == 3 ? 1f : -1f;
                boolean cw = k == 0 || k == 2;
                float ax = cw ? tx + sx * c : tx, ay = cw ? ty : ty + sy * c;
                float bx = cw ? tx : tx + sx * c, by = cw ? ty + sy * c : ty;
                out[n++] = ax; out[n++] = ay; out[n++] = bx; out[n++] = by;
                continue;
            }
            float cx = k < 2 ? x + w - r : x + r;
            float cy = k == 0 || k == 3 ? y + r : y + h - r;
            for (int i = k * count; i < (k + 1) * count; i += 2) {
                out[n++] = cx + PANEL_ARCS[i] * r;
                out[n++] = cy + PANEL_ARCS[i + 1] * r;
            }
        }
        return out;
    }

    /** Фигура (скругление + срез) с вертикальным градиентом. */
    public static void drawShape(DrawContext context, float x, float y, float w, float h, float radius, float cut,
                                 int cutCorner, int topColor, int bottomColor) {
        if (w <= 0f || h <= 0f) return;
        if ((((topColor >>> 24) & 0xFF) | ((bottomColor >>> 24) & 0xFF)) <= 1) return;
        float[] p = shapePoints(x, y, w, h, radius, cut, cutCorner);
        beginTris();
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        putVertGrad(buf, m, x + w * 0.5f, y + h * 0.5f, y, h, topColor, bottomColor);
        for (int i = 0; i < p.length; i += 2) putVertGrad(buf, m, p[i], p[i + 1], y, h, topColor, bottomColor);
        putVertGrad(buf, m, p[0], p[1], y, h, topColor, bottomColor);
        endTris(buf);
    }

    /** Фигура с горизонтальным градиентом — для подсветки «свечением слева». */
    public static void drawShapeHorizontal(DrawContext context, float x, float y, float w, float h, float radius, float cut,
                                           int cutCorner, int leftColor, int rightColor) {
        if (w <= 0f || h <= 0f) return;
        if ((((leftColor >>> 24) & 0xFF) | ((rightColor >>> 24) & 0xFF)) <= 1) return;
        float[] p = shapePoints(x, y, w, h, radius, cut, cutCorner);
        beginTris();
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_FAN, VertexFormats.POSITION_COLOR);
        putHorizGrad(buf, m, x + w * 0.5f, y + h * 0.5f, x, w, leftColor, rightColor);
        for (int i = 0; i < p.length; i += 2) putHorizGrad(buf, m, p[i], p[i + 1], x, w, leftColor, rightColor);
        putHorizGrad(buf, m, p[0], p[1], x, w, leftColor, rightColor);
        endTris(buf);
    }

    /** Контур фигуры: верх ярче низа, как ребро стекла под светом сверху. */
    public static void drawShapeOutline(DrawContext context, float x, float y, float w, float h, float radius, float cut,
                                        int cutCorner, float thickness, int topColor, int bottomColor) {
        if ((((topColor >>> 24) & 0xFF) | ((bottomColor >>> 24) & 0xFF)) <= 1) return;
        float[] p = shapePoints(x, y, w, h, radius, cut, cutCorner);
        float cxm = x + w * 0.5f, cym = y + h * 0.5f;
        beginTris();
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        int n = p.length / 2;
        for (int i = 0; i <= n; i++) {
            float px = p[(i % n) * 2], py = p[(i % n) * 2 + 1];
            // Внутренняя точка: сдвиг к центру на толщину (для выпуклой фигуры этого достаточно)
            float dx = cxm - px, dy = cym - py;
            float l = (float) Math.sqrt(dx * dx + dy * dy);
            float k = l > 1e-4f ? thickness / l : 0f;
            putVertGrad(buf, m, px, py, y, h, topColor, bottomColor);
            putVertGrad(buf, m, px + dx * k, py + dy * k, y, h, topColor, bottomColor);
        }
        endTris(buf);
    }

    /** Общий материал окна и виджетов. Тень и анимацию задаёт владелец панели. */
    public static void drawGlassSurface(DrawContext ctx, float x, float y, float w, float h,
                                        float radius, float cut, int corner, int tint, int accent, float alpha) {
        if (alpha <= 0.01f || w <= 0f || h <= 0f) return;
        int base = lerpColor(0x202530, tint & 0xFFFFFF, 0.40f);
        int top = lerpColor(base, accent & 0xFFFFFF, 0.075f);
        drawShape(ctx, x, y, w, h, radius, cut, corner,
                applyAlpha(0xB8000000 | top, alpha), applyAlpha(0xDC000000 | darken(base, 0.54f), alpha));
        float cap = Math.min(h, Math.max(radius * 2f, h * 0.34f));
        drawShape(ctx, x, y, w, cap, radius, cut, corner == 0 ? 0 : -1,
                applyAlpha(0x24F3F7FF, alpha), 0x00FFFFFF);
        drawShapeOutline(ctx, x, y, w, h, radius, cut, corner, 0.85f,
                applyAlpha(0x65F4F7FF, alpha), applyAlpha(0x24000000 | brighten(accent, 0.5f), alpha));
        drawTopHighlight(ctx, x, y, w, Math.max(radius, cut), applyAlpha(0x68FFFFFF, alpha));
    }

    public static void drawGlassSlot(DrawContext ctx, float x, float y, float size,
                                     boolean hover, boolean selected, float alpha, int accent) {
        int top = selected ? 0x83000000 | accent : hover ? 0x60FFFFFF : 0x83303949;
        drawRoundedGradient(ctx, x, y, size, size, 3.2f,
                applyAlpha(top, alpha), applyAlpha(0xBE090D17, alpha));
        if (selected || hover) {
            drawRoundedOutline(ctx, x, y, size, size, 3.2f, selected ? 1f : 0.7f,
                    applyAlpha((selected ? 0xFF000000 : 0xAA000000) | accent, alpha));
        }
    }

    /** Косой блик, пробегающий по панели (рисуется полосой; панель задаёт ножницы снаружи при нужде). */
    public static void drawSheen(DrawContext ctx, float x, float y, float w, float h, float t, float alpha) {
        float bandW = Math.max(18f, w * 0.12f), slant = h * 0.45f;
        float cx = x - bandW - slant + (w + bandW * 2f + slant) * t;
        float fade = (float) Math.sin(Math.PI * t);
        int a = Math.round(26f * fade * Math.max(0f, Math.min(1f, alpha)));
        if (a <= 1) return;
        float top = y + 1f, bot = y + h * 0.6f;
        float x0 = Math.max(x, cx), x1 = Math.min(x + w, cx + bandW);
        if (x1 <= x0) return;
        beginTris();
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        float mid = cx + bandW * 0.5f;
        buf.vertex(m, cx, top, 0f).color(255, 255, 255, 0);
        buf.vertex(m, cx - slant * 0.6f, bot, 0f).color(255, 255, 255, 0);
        buf.vertex(m, mid, top, 0f).color(255, 255, 255, a);
        buf.vertex(m, mid - slant * 0.6f, bot, 0f).color(255, 255, 255, 0);
        buf.vertex(m, cx + bandW, top, 0f).color(255, 255, 255, 0);
        buf.vertex(m, cx + bandW - slant * 0.6f, bot, 0f).color(255, 255, 255, 0);
        endTris(buf);
    }

    /**
     * Перелив по кнопке после клика: косая световая полоса пробегает слева направо (t: 0 → 1).
     * Вершины прижаты к границам кнопки, поэтому полоса не вылезает за неё.
     */
    public static void drawShine(DrawContext ctx, float x, float y, float w, float h, float t, int rgb, float alpha) {
        if (inMenu) alpha=Math.min(1f,alpha*com.snowless.visual.SnowlessClient.CONFIG.glassLight);
        if (t <= 0f || t >= 1f || alpha <= 0.01f) return;
        float e = t * t * (3f - 2f * t);
        float band = Math.max(10f, h * 1.8f), slant = h * 0.9f;
        float cx = x - band - slant + (w + band * 2f + slant * 2f) * e;
        int a = Math.round(255f * Math.min(1f, alpha) * (float) Math.sin(Math.PI * t));
        if (a <= 1) return;
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        float x0 = x + 0.5f, x1 = x + w - 0.5f, top = y + 0.5f, bot = y + h - 0.5f;
        beginTris();
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        float[] off = {0f, band * 0.5f, band};
        int[] al = {0, a, 0};
        for (int i = 0; i < 3; i++) {
            float tx = Math.max(x0, Math.min(x1, cx + off[i] + slant));
            float bx = Math.max(x0, Math.min(x1, cx + off[i]));
            buf.vertex(m, tx, top, 0f).color(r, g, b, al[i]);
            buf.vertex(m, bx, bot, 0f).color(r, g, b, al[i]);
        }
        endTris(buf);
    }

    /** Тонкая косая штриховка в прямоугольнике (фон шапки), clip — ножницами снаружи. */
    public static void drawHatch(DrawContext ctx, float x, float y, float w, float h, float step, int color) {
        if (((color >>> 24) & 0xFF) <= 1) return;
        for (float sx = x - h; sx < x + w; sx += step) {
            float x0 = sx, y0 = y + h, x1 = sx + h, y1 = y;
            // Обрезаем по краям прямоугольника, чтобы линии не вылезали без ножниц
            if (x0 < x) { y0 -= (x - x0); x0 = x; }
            if (x1 > x + w) { y1 += (x1 - (x + w)); x1 = x + w; }
            if (x1 - x0 > 0.5f) drawLine(ctx, x0, y0, x1, y1, 0.6f, color);
        }
    }

    private static void beginTris() {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
    }

    private static void endTris(BufferBuilder buf) {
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
        return (Math.round(a1 + (a2 - a1) * t) << 24)
                | (Math.round(r1 + (r2 - r1) * t) << 16)
                | (Math.round(g1 + (g2 - g1) * t) << 8)
                | Math.round(b1 + (b2 - b1) * t);
    }

    public static int applyAlpha(int color, float alphaMult) {
        int a = Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alphaMult)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static void putVertGrad(BufferBuilder buf, Matrix4f m, float vx, float vy, float topY, float h, int tc, int bc) {
        int col = lerpColor(tc, bc, Math.max(0f, Math.min(1f, (vy - topY) / Math.max(1f, h))));
        buf.vertex(m, vx, vy, 0f).color((col >>> 16) & 0xFF, (col >>> 8) & 0xFF, col & 0xFF, (col >>> 24) & 0xFF);
    }

    private static void putHorizGrad(BufferBuilder buf, Matrix4f m, float vx, float vy, float leftX, float w, int lc, int rc) {
        int col = lerpColor(lc, rc, Math.max(0f, Math.min(1f, (vx - leftX) / Math.max(1f, w))));
        buf.vertex(m, vx, vy, 0f).color((col >>> 16) & 0xFF, (col >>> 8) & 0xFF, col & 0xFF, (col >>> 24) & 0xFF);
    }
}