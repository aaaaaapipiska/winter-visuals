package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig.HudWidgetConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

public class HudEditorScreen extends Screen {
    private final Screen parent;
    private final float[][] bounds = new float[HudRenderer.WIDGET_COUNT][4];

    private int selected = HudRenderer.WIDGET_TARGET;
    private int draggingWidget = -1;
    private float dragOffX, dragOffY;

    // 0=нет, 1=SV, 2=Hue, 3=Alpha, 4=Scale
    private int dragControl = 0;
    private float pHue = 0.6f, pSat = 0.8f, pVal = 1.0f, pAlpha = 0.8f;

    private float openAnim = 0f;
    private long lastNanos = System.nanoTime();
    private float inspX, inspY, inspW = 204f, inspH = 148f;
    private float svX, svY, svW, svH, hueX, hueY, hueW, hueH, alpX, alpY, alpW, alpH, scX, scY, scW;

    public HudEditorScreen(Screen parent) {
        super(Text.literal("HUD Editor"));
        this.parent = parent;
        syncPickerFromSelected();
    }

    private void syncPickerFromSelected() {
        HudWidgetConfig wc = HudRenderer.getWidgetConfig(selected);
        float[] hsv = GlassUi.rgbToHsv(wc.getRgb());
        pHue = hsv[0];
        pSat = hsv[1];
        pVal = hsv[2];
        pAlpha = ((wc.color >>> 24) & 0xFF) / 255f;
    }

    private void pushPickerToSelected() {
        HudWidgetConfig wc = HudRenderer.getWidgetConfig(selected);
        int rgb = GlassUi.hsvToRgb(pHue, pSat, pVal);
        int a = Math.max(25, Math.min(255, Math.round(pAlpha * 255f)));
        wc.color = (a << 24) | rgb;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {}

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;
        openAnim = Math.min(1f, openAnim + dt * 8.5f);
        float ease = GlassUi.easeOutCubic(openAnim);

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) { super.close(); return; }

        int accent = SnowlessClient.CONFIG.getUiAccent();
        int accentBright = GlassUi.brighten(accent, 0.34f);

        // Лёгкая сетка-подсказка на фоне
        context.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x3005070C, ease));
        GlassUi.drawLine(context, this.width * 0.5f, 0f, this.width * 0.5f, this.height, 0.6f, GlassUi.applyAlpha(0x18FFFFFF, ease));
        GlassUi.drawLine(context, 0f, this.height * 0.5f, this.width, this.height * 0.5f, 0.6f, GlassUi.applyAlpha(0x18FFFFFF, ease));

        // Рисуем все 5 виджетов
        for (int i = 0; i < HudRenderer.WIDGET_COUNT; i++) {
            HudWidgetConfig wc = HudRenderer.getWidgetConfig(i);
            float[] b = HudRenderer.drawWidget(context, this.textRenderer, mc, i, this.width, this.height, dt, true);
            if (b != null) {
                bounds[i] = b;
                boolean sel = (i == selected);
                boolean hov = isInside(mouseX, mouseY, b[0], b[1], b[2], b[3]);
                int outline = sel ? (0xEE000000 | accentBright) : (hov ? 0x99FFFFFF : (wc.enabled ? 0x40FFFFFF : 0x55FF4567));
                GlassUi.drawRoundedOutline(context, b[0] - 2f, b[1] - 2f, b[2] + 4f, b[3] + 4f, 6f, sel ? 1.2f : 0.75f, outline);
                if (!wc.enabled) {
                    GlassUi.drawRoundedRect(context, b[0], b[1], b[2], b[3], 5f, 0x660A0C12);
                }
            }
        }

        // Плавающая стеклянная панель настройки выбранного виджета (внизу по центру)
        inspX = (this.width - inspW) * 0.5f;
        inspY = this.height - inspH - 12f + (1f - ease) * 14f;
        HudWidgetConfig wc = HudRenderer.getWidgetConfig(selected);

        GlassUi.drawSoftShadow(context, inspX, inspY, inspW, inspH, 10f, 8f, GlassUi.applyAlpha(0x78000000, ease));
        GlassUi.drawRoundedGradient(context, inspX, inspY, inspW, inspH, 10f,
                GlassUi.applyAlpha(0xE00C0F16, ease), GlassUi.applyAlpha(0xEC080A10, ease));
        GlassUi.drawRoundedOutline(context, inspX, inspY, inspW, inspH, 10f, 0.85f, GlassUi.applyAlpha(0x28FFFFFF, ease));
        GlassUi.drawTopHighlight(context, inspX, inspY, inspW, 10f, GlassUi.applyAlpha(0x28FFFFFF, ease));

        // Заголовок + переключение видимости + Сброс + Назад
        GlassUi.drawText(context, this.textRenderer, HudRenderer.getWidgetName(selected),
                inspX + 9f, inspY + 8f, GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.74f);

        drawMiniBtn(context, inspX + inspW - 92f, inspY + 6f, 28f, 13f, wc.enabled ? "ON" : "OFF",
                wc.enabled ? (0xFF000000 | accentBright) : 0xFF8B95AA, ease);
        drawMiniBtn(context, inspX + inspW - 60f, inspY + 6f, 26f, 13f, Lang.tr("Сброс", "Reset"), 0xFFD0D8E8, ease);
        drawMiniBtn(context, inspX + inspW - 30f, inspY + 6f, 22f, 13f, "×", 0xFFFF6677, ease);

        // Ползунок размера виджета
        scX = inspX + 48f;
        scY = inspY + 26.5f;
        scW = inspW - 84f;
        float scNorm = (wc.getScale() - 0.55f) / 1.0f;
        GlassUi.drawText(context, this.textRenderer, Lang.tr("Размер", "Scale"), inspX + 9f, scY - 3f, GlassUi.applyAlpha(0xFF9EA9BC, ease), 0.60f);
        GlassUi.drawRoundedRect(context, scX, scY - 1.8f, scW, 3.6f, 1.8f, GlassUi.applyAlpha(0xFF191D2A, ease));
        GlassUi.drawRoundedHorizontalGradient(context, scX, scY - 1.8f, Math.max(4f, scW * scNorm), 3.6f, 1.8f,
                GlassUi.applyAlpha(0xFF000000 | GlassUi.darken(accent, 0.58f), ease),
                GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        GlassUi.drawCircle(context, scX + scW * scNorm, scY, 3.2f, GlassUi.applyAlpha(0xFFFFFFFF, ease));
        String scLbl = Math.round(wc.getScale() * 100f) + "%";
        GlassUi.drawText(context, this.textRenderer, scLbl, scX + scW + 6f, scY - 3f, GlassUi.applyAlpha(0xFFDCE4F2, ease), 0.60f);

        // 2D-палитра SV + Hue + Alpha + HEX
        svX = inspX + 9f;
        svY = inspY + 38f;
        svW = inspW - 18f;
        svH = 60f;
        GlassUi.drawSvSquare(context, svX, svY, svW, svH, pHue, ease);
        GlassUi.drawRing(context, svX + pSat * svW, svY + (1f - pVal) * svH, 3.8f, 1.1f, GlassUi.applyAlpha(0xFFFFFFFF, ease));

        hueX = svX; hueY = svY + svH + 6f; hueW = svW; hueH = 7.5f;
        GlassUi.drawHueBar(context, hueX, hueY, hueW, hueH, ease);
        GlassUi.drawCircle(context, hueX + pHue * hueW, hueY + hueH * 0.5f, 3.6f, GlassUi.applyAlpha(0xFFFFFFFF, ease));

        alpX = svX; alpY = hueY + hueH + 5.5f; alpW = svW; alpH = 7.5f;
        int curRgb = GlassUi.hsvToRgb(pHue, pSat, pVal);
        GlassUi.drawAlphaBar(context, alpX, alpY, alpW, alpH, curRgb, ease);
        GlassUi.drawCircle(context, alpX + pAlpha * alpW, alpY + alpH * 0.5f, 3.6f, GlassUi.applyAlpha(0xFFFFFFFF, ease));

        // Нижняя строка HEX + Copy/Paste
        float fy = alpY + alpH + 6f;
        String hex = String.format(Locale.US, "#%06X  %d%%", curRgb, Math.round(pAlpha * 100f));
        GlassUi.drawCircle(context, svX + 5f, fy + 5.5f, 4.2f, GlassUi.applyAlpha(0xFF000000 | curRgb, ease));
        GlassUi.drawText(context, this.textRenderer, hex, svX + 13f, fy + 2.6f, GlassUi.applyAlpha(0xFFD8E0F0, ease), 0.60f);
        drawMiniBtn(context, inspX + inspW - 72f, fy, 30f, 12f, "Copy", 0xFFD2DAEA, ease);
        drawMiniBtn(context, inspX + inspW - 39f, fy, 30f, 12f, "Paste", 0xFFD2DAEA, ease);
    }

    private void drawMiniBtn(DrawContext ctx, float x, float y, float w, float h, String lbl, int col, float ease) {
        GlassUi.drawRoundedRect(ctx, x, y, w, h, 3.8f, GlassUi.applyAlpha(0x90181D29, ease));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 3.8f, 0.65f, GlassUi.applyAlpha(0x28FFFFFF, ease));
        float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.56f);
        GlassUi.drawText(ctx, this.textRenderer, lbl, x + (w - tw) * 0.5f, y + 3.4f, GlassUi.applyAlpha(col, ease), 0.56f);
    }

    private void updateControl(double mx, double my) {
        if (dragControl == 1) {
            pSat = (float) Math.max(0.0, Math.min(1.0, (mx - svX) / svW));
            pVal = (float) Math.max(0.0, Math.min(1.0, 1.0 - (my - svY) / svH));
            pushPickerToSelected();
        } else if (dragControl == 2) {
            pHue = (float) Math.max(0.0, Math.min(1.0, (mx - hueX) / hueW));
            pushPickerToSelected();
        } else if (dragControl == 3) {
            pAlpha = (float) Math.max(0.10, Math.min(1.0, (mx - alpX) / alpW));
            pushPickerToSelected();
        } else if (dragControl == 4) {
            double t = Math.max(0.0, Math.min(1.0, (mx - scX) / Math.max(1f, scW)));
            HudRenderer.getWidgetConfig(selected).scale = 0.55f + (float) t * 1.0f;
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return super.mouseClicked(mx, my, button);

        // Клик внутри панели инспектора
        if (isInside(mx, my, inspX, inspY, inspW, inspH)) {
            if (isInside(mx, my, inspX + inspW - 92f, inspY + 6f, 28f, 13f)) {
                HudWidgetConfig wc = HudRenderer.getWidgetConfig(selected);
                wc.enabled = !wc.enabled;
                SnowlessClient.CONFIG.save();
                return true;
            }
            if (isInside(mx, my, inspX + inspW - 60f, inspY + 6f, 26f, 13f)) {
                SnowlessClient.CONFIG.resetHudLayout();
                syncPickerFromSelected();
                return true;
            }
            if (isInside(mx, my, inspX + inspW - 30f, inspY + 6f, 22f, 13f)) {
                closeToParent();
                return true;
            }
            if (isInside(mx, my, svX, svY, svW, svH)) { dragControl = 1; updateControl(mx, my); return true; }
            if (isInside(mx, my, hueX, hueY - 2f, hueW, hueH + 4f)) { dragControl = 2; updateControl(mx, my); return true; }
            if (isInside(mx, my, alpX, alpY - 2f, alpW, alpH + 4f)) { dragControl = 3; updateControl(mx, my); return true; }
            if (isInside(mx, my, scX - 4f, scY - 7f, scW + 8f, 14f)) { dragControl = 4; updateControl(mx, my); return true; }

            float fy = alpY + alpH + 6f;
            if (isInside(mx, my, inspX + inspW - 72f, fy, 30f, 12f)) {
                String hex = String.format(Locale.US, "#%08X", HudRenderer.getWidgetConfig(selected).color);
                MinecraftClient.getInstance().keyboard.setClipboard(hex);
                return true;
            }
            if (isInside(mx, my, inspX + inspW - 39f, fy, 30f, 12f)) {
                Integer parsed = parseHexColor(MinecraftClient.getInstance().keyboard.getClipboard());
                if (parsed != null) {
                    HudRenderer.getWidgetConfig(selected).color = parsed;
                    syncPickerFromSelected();
                    SnowlessClient.CONFIG.save();
                }
                return true;
            }
            return true;
        }

        // Клик по виджету -> выбрать и начать перетаскивание
        for (int i = HudRenderer.WIDGET_COUNT - 1; i >= 0; i--) {
            float[] b = bounds[i];
            if (b != null && b[2] > 1f && isInside(mx, my, b[0] - 3f, b[1] - 3f, b[2] + 6f, b[3] + 6f)) {
                selected = i;
                draggingWidget = i;
                dragOffX = (float) mx - b[0];
                dragOffY = (float) my - b[1];
                syncPickerFromSelected();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && dragControl != 0) {
            updateControl(mx, my);
            return true;
        }
        if (button == 0 && draggingWidget >= 0) {
            float[] b = bounds[draggingWidget];
            HudWidgetConfig wc = HudRenderer.getWidgetConfig(draggingWidget);
            float maxX = Math.max(1f, this.width - b[2]);
            float maxY = Math.max(1f, this.height - b[3]);
            wc.xPct = Math.max(0f, Math.min(1f, ((float) mx - dragOffX) / maxX));
            wc.yPct = Math.max(0f, Math.min(1f, ((float) my - dragOffY) / maxY));
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && (dragControl != 0 || draggingWidget >= 0)) {
            dragControl = 0;
            draggingWidget = -1;
            SnowlessClient.CONFIG.save();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            closeToParent();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void closeToParent() {
        SnowlessClient.CONFIG.save();
        MinecraftClient.getInstance().setScreen(parent);
    }

    public static Integer parseHexColor(String raw) {
        if (raw == null) return null;
        String s = raw.trim().replace("#", "");
        try {
            if (s.length() == 6) return 0xFF000000 | Integer.parseInt(s, 16);
            if (s.length() == 8) return (int) Long.parseLong(s, 16);
        } catch (NumberFormatException ignored) {}
        return null;
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}