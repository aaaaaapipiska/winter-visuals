package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.util.ImpactModeController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

public class ImpactOverlayScreen extends Screen {

    private enum RowType { TOGGLE, SLIDER, PRESET }

    private static class Row {
        final String name;
        final RowType type;
        BooleanSupplier boolGet;
        Consumer<Boolean> boolSet;
        DoubleSupplier sliderGet;
        DoubleConsumer sliderSet;
        Runnable onClick;
        Supplier<String> label;

        float anim;
        float hover;
        float trackX, trackW;

        static Row toggle(String name, BooleanSupplier g, Consumer<Boolean> s) {
            Row r = new Row(name, RowType.TOGGLE);
            r.boolGet = g;
            r.boolSet = s;
            r.anim = g.getAsBoolean() ? 1f : 0f;
            return r;
        }

        static Row slider(String name, DoubleSupplier g, DoubleConsumer s, Supplier<String> lbl) {
            Row r = new Row(name, RowType.SLIDER);
            r.sliderGet = g;
            r.sliderSet = s;
            r.label = lbl;
            r.anim = (float) Math.max(0.0, Math.min(1.0, g.getAsDouble()));
            return r;
        }

        static Row preset(String name, Runnable onClick, Supplier<String> lbl) {
            Row r = new Row(name, RowType.PRESET);
            r.onClick = onClick;
            r.label = lbl;
            return r;
        }

        private Row(String name, RowType type) {
            this.name = name;
            this.type = type;
        }
    }

    private static final float PANEL_X = 8f;
    private static final float PANEL_Y = 8f;
    private static final float PANEL_W = 212f;
    private static final float HEADER_H = 21f;
    private static final float ROW_H = 19.5f;
    private static final float ROW_GAP = 3.0f;

    private final List<Row> rows = new ArrayList<>();
    private Row dragging = null;
    private float openAnim = 0f;
    private boolean closing = false;
    private float scrollY = 0f;
    private float targetScrollY = 0f;
    private long lastNanos = System.nanoTime();

    public ImpactOverlayScreen() {
        super(Text.literal("Impact Mode"));
        initRows();
    }

private void initRows() {
        SnowlessConfig c = SnowlessClient.CONFIG;
        rows.add(Row.toggle("Активен (" + SnowlessClient.getKeyDisplayName(c.keyImpact) + ")",
                ImpactModeController::isEnabled,
                v -> {
                    if (v != ImpactModeController.isEnabled()) {
                        ImpactModeController.toggle(MinecraftClient.getInstance());
                    }
                }));
        rows.add(Row.toggle("ОФЛАЙН", () -> c.impactOfflineMode, v -> { c.impactOfflineMode = v; c.save(); }));
        rows.add(Row.toggle("Цели: мобы", () -> c.impactTargetMobs, v -> { c.impactTargetMobs = v; c.save(); }));
        rows.add(Row.preset("Настройки",
                () -> c.applyImpactPreset((c.impactPreset + 1) % SnowlessConfig.IMPACT_PRESET_NAMES.length),
                c::getImpactPresetName));
        rows.add(Row.slider("Скорость",
                () -> (c.getImpactSmooth() - 0.20f) / 0.80f,
                t -> c.impactSmooth = 0.20f + (float) t * 0.80f,
                () -> Math.round(c.getImpactSmooth() * 100f) + "%"));
        rows.add(Row.slider("Сенса / резк.",
                () -> (c.getImpactSens() - 0.50f) / 2.00f,
                t -> c.impactSens = 0.50f + (float) t * 2.00f,
                () -> String.format(Locale.US, "%.2fx", c.getImpactSens())));
        rows.add(Row.slider("Реакция",
                () -> c.getImpactReactionMs() / 250.0,
                t -> c.impactReactionMs = (int) Math.round(t * 250.0),
                () -> c.getImpactReactionMs() == 0 ? "0 мс" : c.getImpactReactionMs() + " мс"));
        rows.add(Row.slider("Дистанция",
                () -> (c.getImpactRange() - 3.0f) / 3.0f,
                t -> c.impactRange = 3.0f + (float) t * 3.0f,
                () -> String.format(Locale.US, "%.1f бл", c.getImpactRange())));
        rows.add(Row.slider("Сектор FOV",
                () -> (c.getImpactFov() - 30.0f) / 150.0f,
                t -> c.impactFov = 30.0f + (float) t * 150.0f,
                () -> Math.round(c.getImpactFov()) + "°"));
        rows.add(Row.slider("Срыв мышью",
                () -> (c.getImpactOverrideThreshold() - 15.0f) / 105.0f,
                t -> c.impactOverrideThreshold = 15.0f + (float) t * 105.0f,
                () -> String.valueOf(Math.round(c.getImpactOverrideThreshold()))));
        rows.add(Row.toggle("Автоудар (комбо)", () -> c.impactAutoAttack, v -> { c.impactAutoAttack = v; c.save(); }));
        rows.add(Row.toggle("Автокрит (прыжок)", () -> c.impactAutoCrit, v -> { c.impactAutoCrit = v; c.save(); }));
        rows.add(Row.toggle("Перекрит (нокбэк)", () -> c.impactRecrit, v -> { c.impactRecrit = v; c.save(); }));
        rows.add(Row.toggle("Анти-бот (Tab)", () -> c.impactAntiBot, v -> { c.impactAntiBot = v; c.save(); }));
        rows.add(Row.toggle("Живой шум", () -> c.impactOrganicNoise, v -> { c.impactOrganicNoise = v; c.save(); }));
        rows.add(Row.toggle("Проверка стен", () -> c.impactWallCheck, v -> { c.impactWallCheck = v; c.save(); }));
        rows.add(Row.toggle("Пауза еда/щит", () -> c.impactPauseOnUse, v -> { c.impactPauseOnUse = v; c.save(); }));
        rows.add(Row.toggle("Окно нокбэка", () -> c.impactKnockbackPause, v -> { c.impactKnockbackPause = v; c.save(); }));
    }

    private float getContentHeight() {
        return rows.size() * ROW_H + Math.max(0, rows.size() - 1) * ROW_GAP + 6f;
    }

    private float getPanelHeight() {
        float full = HEADER_H + 6f + getContentHeight() + 6f;
        return Math.min(full, Math.max(120f, this.height - 16f));
    }

    private void requestClose() {
        closing = true;
        dragging = null;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;

        if (closing) {
            openAnim = Math.max(0f, openAnim - dt * 11f);
            if (openAnim <= 0.01f) {
                super.close();
                return;
            }
        } else {
            openAnim = Math.min(1f, openAnim + dt * 9f);
        }

        float ease = GlassUi.easeOutCubic(openAnim);
        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;
        int accentBright = GlassUi.brighten(accent, 0.32f);
        int accentDark = GlassUi.darken(accent, 0.60f);

        float panelH = getPanelHeight();
        float animH = HEADER_H + (panelH - HEADER_H) * ease;
        float viewportY = PANEL_Y + HEADER_H + 4f;
        float viewportH = Math.max(20f, panelH - HEADER_H - 9f);

        float maxScroll = Math.max(0f, getContentHeight() - viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);

        GlassUi.drawSoftShadow(context, PANEL_X, PANEL_Y, PANEL_W, animH, 9f, 8f, GlassUi.applyAlpha(0x70000000, ease));
        GlassUi.drawRoundedGradient(context, PANEL_X, PANEL_Y, PANEL_W, animH, 9f,
                GlassUi.applyAlpha(0xE20C0F16, ease),
                GlassUi.applyAlpha(0xEC080A10, ease));
        GlassUi.drawRoundedOutline(context, PANEL_X, PANEL_Y, PANEL_W, animH, 9f, 0.9f,
                GlassUi.applyAlpha(0x66000000 | accent, ease));
        GlassUi.drawTopHighlight(context, PANEL_X, PANEL_Y, PANEL_W, 9f, GlassUi.applyAlpha(0x28FFFFFF, ease));

        boolean active = ImpactModeController.isEnabled();
        int dotCol = active ? (0xFF000000 | accentBright) : 0xFF5D6678;
        if (active) {
            GlassUi.drawGlowCircle(context, PANEL_X + 12f, PANEL_Y + 11.0f, 6.5f, GlassUi.applyAlpha(0x4A000000 | accent, ease));
        }
        GlassUi.drawCircle(context, PANEL_X + 12f, PANEL_Y + 11.0f, 2.5f, GlassUi.applyAlpha(dotCol, ease));
        GlassUi.drawText(context, this.textRenderer, "Impact Mode", PANEL_X + 19f, PANEL_Y + 7.5f,
                GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.76f);

        String closeHint = "[" + SnowlessClient.getKeyDisplayName(SnowlessClient.CONFIG.keyCursor) + "] скрыть";
        float hw = GlassUi.getTextWidth(this.textRenderer, closeHint, 0.58f);
        GlassUi.drawText(context, this.textRenderer, closeHint, PANEL_X + PANEL_W - hw - 8f, PANEL_Y + 8.4f,
                GlassUi.applyAlpha(0xFF8C97AB, ease), 0.58f);

        GlassUi.drawRoundedHorizontalGradient(context, PANEL_X + 7f, PANEL_Y + HEADER_H, PANEL_W - 14f, 0.7f, 0f,
                GlassUi.applyAlpha(0x26FFFFFF, ease), GlassUi.applyAlpha(0x06FFFFFF, ease));

        if (ease < 0.25f) return;

        float rowAlpha = Math.min(1f, (ease - 0.25f) / 0.75f);
        float rx = PANEL_X + 7f;
        float rw = PANEL_W - (maxScroll > 1f ? 17f : 14f);
        float startY = viewportY + 1f - scrollY;
        boolean inViewport = !closing && isInside(mouseX, mouseY, PANEL_X, viewportY, PANEL_W, viewportH);

        context.enableScissor(
                (int) (PANEL_X + 3f),
                (int) viewportY,
                (int) (PANEL_X + PANEL_W - 3f),
                (int) (PANEL_Y + animH - 4f)
        );

        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float ry = startY + i * (ROW_H + ROW_GAP);
            if (ry + ROW_H < viewportY - 4f || ry > PANEL_Y + animH + 4f) continue;

            boolean hov = inViewport && (dragging == r || isInside(mouseX, mouseY, rx, ry, rw, ROW_H));
            r.hover = GlassUi.smooth(r.hover, hov ? 1f : 0f, 15f, dt);

            int bg = GlassUi.lerpColor(0x8A131722, 0xBE1C2232, r.hover);
            GlassUi.drawRoundedRect(context, rx, ry, rw, ROW_H, 5.0f, GlassUi.applyAlpha(bg, rowAlpha));
            GlassUi.drawRoundedOutline(context, rx, ry, rw, ROW_H, 5.0f, 0.65f,
                    GlassUi.applyAlpha(GlassUi.lerpColor(0x14FFFFFF, 0x48000000 | accent, r.hover), rowAlpha));

            GlassUi.drawText(context, this.textRenderer, r.name, rx + 7f, ry + 6.6f,
                    GlassUi.applyAlpha(0xFFE4EAF5, rowAlpha), 0.63f);

            if (r.type == RowType.TOGGLE) {
                boolean on = r.boolGet.getAsBoolean();
                r.anim = GlassUi.smooth(r.anim, on ? 1f : 0f, 16f, dt);

                float swW = 20.5f, swH = 10.0f;
                float swX = rx + rw - swW - 6.5f;
                float swY = ry + (ROW_H - swH) * 0.5f;
                int trL = GlassUi.lerpColor(0xFF1E2330, 0xFF000000 | accentDark, r.anim);
                int trR = GlassUi.lerpColor(0xFF282E3F, 0xFF000000 | accentBright, r.anim);
                GlassUi.drawRoundedHorizontalGradient(context, swX, swY, swW, swH, swH * 0.5f,
                        GlassUi.applyAlpha(trL, rowAlpha), GlassUi.applyAlpha(trR, rowAlpha));

                float kd = 6.6f;
                float kx = swX + 1.7f + (swW - kd - 3.4f) * r.anim;
                float ky = swY + (swH - kd) * 0.5f;
                GlassUi.drawRoundedRect(context, kx, ky, kd, kd, kd * 0.5f, GlassUi.applyAlpha(0xFFF7FAFF, rowAlpha));
            } else if (r.type == RowType.PRESET) {
                String lbl = r.label.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.60f);
                float pw = Math.max(48f, tw + 12f);
                float ph = 13.0f;
                float px = rx + rw - pw - 6.5f;
                float py = ry + (ROW_H - ph) * 0.5f;
                GlassUi.drawRoundedHorizontalGradient(context, px, py, pw, ph, 4.0f,
                        GlassUi.applyAlpha(0x30000000 | accentDark, rowAlpha),
                        GlassUi.applyAlpha(0x52000000 | accent, rowAlpha));
                GlassUi.drawRoundedOutline(context, px, py, pw, ph, 4.0f, 0.7f,
                        GlassUi.applyAlpha(0x88000000 | accentBright, rowAlpha));
                GlassUi.drawText(context, this.textRenderer, lbl, px + (pw - tw) * 0.5f, py + 3.6f,
                        GlassUi.applyAlpha(0xFFFFFFFF, rowAlpha), 0.60f);
            } else {
                float target = (float) Math.max(0.0, Math.min(1.0, r.sliderGet.getAsDouble()));
                r.anim = GlassUi.smooth(r.anim, target, 22f, dt);

                String val = r.label.get();
                float vw = GlassUi.getTextWidth(this.textRenderer, val, 0.58f);
                float trackW = 52f;
                float trackH = 3.5f;
                float trackX = rx + rw - trackW - 7f;
                float trackY = ry + (ROW_H - trackH) * 0.5f;
                r.trackX = trackX;
                r.trackW = trackW;

                GlassUi.drawText(context, this.textRenderer, val, trackX - vw - 5f, ry + 6.8f,
                        GlassUi.applyAlpha(0xFF9EA9BC, rowAlpha), 0.58f);
                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 1.75f, GlassUi.applyAlpha(0xFF181C28, rowAlpha));
                if (r.anim > 0.005f) {
                    GlassUi.drawRoundedHorizontalGradient(context, trackX, trackY, Math.max(trackH, trackW * r.anim), trackH, 1.75f,
                            GlassUi.applyAlpha(0xFF000000 | accentDark, rowAlpha),
                            GlassUi.applyAlpha(0xFF000000 | accentBright, rowAlpha));
                }
                GlassUi.drawCircle(context, trackX + trackW * r.anim, trackY + trackH * 0.5f, 3.0f,
                        GlassUi.applyAlpha(0xFFFFFFFF, rowAlpha));
            }
        }

        context.disableScissor();

        if (maxScroll > 1f) {
            float sbX = PANEL_X + PANEL_W - 6.5f;
            float thumbRatio = Math.max(0.22f, viewportH / (viewportH + maxScroll));
            float thumbH = Math.max(16f, viewportH * thumbRatio);
            float thumbY = viewportY + (scrollY / maxScroll) * (viewportH - thumbH);
            GlassUi.drawRoundedRect(context, sbX, viewportY, 2.0f, viewportH, 1f, GlassUi.applyAlpha(0x18FFFFFF, rowAlpha));
            GlassUi.drawRoundedRect(context, sbX, thumbY, 2.0f, thumbH, 1f, GlassUi.applyAlpha(0xCC000000 | accentBright, rowAlpha));
        }
    }

    private void updateSlider(Row r, double mouseX) {
        double t = Math.max(0.0, Math.min(1.0, (mouseX - r.trackX) / Math.max(1f, r.trackW)));
        r.sliderSet.accept(t);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (closing) return true;
        targetScrollY -= (float) (verticalAmount * 22.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return true;
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float panelH = getPanelHeight();
        if (!isInside(mouseX, mouseY, PANEL_X, PANEL_Y, PANEL_W, panelH)) {
            requestClose();
            return true;
        }

        float viewportY = PANEL_Y + HEADER_H + 4f;
        float viewportH = Math.max(20f, panelH - HEADER_H - 9f);
        if (!isInside(mouseX, mouseY, PANEL_X, viewportY, PANEL_W, viewportH)) return true;

        float maxScroll = Math.max(0f, getContentHeight() - viewportH);
        float rx = PANEL_X + 7f;
        float rw = PANEL_W - (maxScroll > 1f ? 17f : 14f);
        float startY = viewportY + 1f - scrollY;

        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float ry = startY + i * (ROW_H + ROW_GAP);
            if (isInside(mouseX, mouseY, rx, ry, rw, ROW_H)) {
                if (r.type == RowType.TOGGLE) {
                    r.boolSet.accept(!r.boolGet.getAsBoolean());
                } else if (r.type == RowType.PRESET && r.onClick != null) {
                    r.onClick.run();
                } else if (r.type == RowType.SLIDER) {
                    dragging = r;
                    updateSlider(r, mouseX);
                }
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (dragging != null && button == 0) {
            updateSlider(dragging, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && dragging != null) {
            dragging = null;
            SnowlessClient.CONFIG.save();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || SnowlessClient.matchesCursorKey(keyCode, scanCode)) {
            requestClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}