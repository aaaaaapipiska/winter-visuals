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

    private enum RowType { TOGGLE, SLIDER }

    private static class Row {
        final String name;
        final RowType type;
        BooleanSupplier boolGet;
        Consumer<Boolean> boolSet;
        DoubleSupplier sliderGet;
        DoubleConsumer sliderSet;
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

        private Row(String name, RowType type) {
            this.name = name;
            this.type = type;
        }
    }

    private static final float PANEL_X = 8f;
    private static final float PANEL_Y = 8f;
    private static final float PANEL_W = 204f;
    private static final float HEADER_H = 22f;
    private static final float ROW_H = 21f;
    private static final float ROW_GAP = 3.5f;

    private final List<Row> rows = new ArrayList<>();
    private Row dragging = null;
    private float openAnim = 0f;
    private boolean closing = false;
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
        rows.add(Row.slider("Скорость",
                () -> (c.getImpactSmooth() - 0.20f) / 0.80f,
                t -> c.impactSmooth = 0.20f + (float) t * 0.80f,
                () -> Math.round(c.getImpactSmooth() * 100f) + "%"));
        rows.add(Row.slider("Реакция",
                () -> c.getImpactReactionMs() / 250.0,
                t -> c.impactReactionMs = (int) Math.round(t * 250.0),
                () -> c.getImpactReactionMs() == 0 ? "0 мс" : c.getImpactReactionMs() + " мс"));
        rows.add(Row.slider("Дистанция",
                () -> (c.getImpactRange() - 3.0f) / 3.0f,
                t -> c.impactRange = 3.0f + (float) t * 3.0f,
                () -> String.format(Locale.US, "%.1f бл", c.getImpactRange())));
        rows.add(Row.slider("Сектор FOV",
                () -> (c.getImpactFov() - 25.0f) / 65.0f,
                t -> c.impactFov = 25.0f + (float) t * 65.0f,
                () -> Math.round(c.getImpactFov()) + "°"));
        rows.add(Row.slider("Срыв мышью",
                () -> (c.getImpactOverrideThreshold() - 15.0f) / 105.0f,
                t -> c.impactOverrideThreshold = 15.0f + (float) t * 105.0f,
                () -> String.valueOf(Math.round(c.getImpactOverrideThreshold()))));
        rows.add(Row.toggle("Живой шум", () -> c.impactOrganicNoise, v -> { c.impactOrganicNoise = v; c.save(); }));
        rows.add(Row.toggle("Проверка стен", () -> c.impactWallCheck, v -> { c.impactWallCheck = v; c.save(); }));
        rows.add(Row.toggle("Пауза еда/щит", () -> c.impactPauseOnUse, v -> { c.impactPauseOnUse = v; c.save(); }));
        rows.add(Row.toggle("Окно нокбэка", () -> c.impactKnockbackPause, v -> { c.impactKnockbackPause = v; c.save(); }));
    }

    private float getPanelHeight() {
        return HEADER_H + 6f + rows.size() * ROW_H + Math.max(0, rows.size() - 1) * ROW_GAP + 8f;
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
        // Без затемнения экрана — игра остаётся полностью видимой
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

        float fullH = getPanelHeight();
        float animH = HEADER_H + (fullH - HEADER_H) * ease;

        // Корпус панели слева сверху
        GlassUi.drawSoftShadow(context, PANEL_X, PANEL_Y, PANEL_W, animH, 9f, 8f, GlassUi.applyAlpha(0x70000000, ease));
        GlassUi.drawRoundedGradient(context, PANEL_X, PANEL_Y, PANEL_W, animH, 9f,
                GlassUi.applyAlpha(0xE20C0F16, ease),
                GlassUi.applyAlpha(0xEC080A10, ease));
        GlassUi.drawRoundedOutline(context, PANEL_X, PANEL_Y, PANEL_W, animH, 9f, 0.9f,
                GlassUi.applyAlpha(0x66000000 | accent, ease));
        GlassUi.drawTopHighlight(context, PANEL_X, PANEL_Y, PANEL_W, 9f, GlassUi.applyAlpha(0x28FFFFFF, ease));

        // Заголовок
        boolean active = ImpactModeController.isEnabled();
        int dotCol = active ? (0xFF000000 | accentBright) : 0xFF5D6678;
        if (active) {
            GlassUi.drawGlowCircle(context, PANEL_X + 12f, PANEL_Y + 11.5f, 6.5f, GlassUi.applyAlpha(0x4A000000 | accent, ease));
        }
        GlassUi.drawCircle(context, PANEL_X + 12f, PANEL_Y + 11.5f, 2.5f, GlassUi.applyAlpha(dotCol, ease));
        GlassUi.drawText(context, this.textRenderer, "Impact Mode", PANEL_X + 19f, PANEL_Y + 8.0f,
                GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.76f);

        String closeHint = "[" + SnowlessClient.getKeyDisplayName(SnowlessClient.CONFIG.keyCursor) + "] скрыть";
        float hw = GlassUi.getTextWidth(this.textRenderer, closeHint, 0.58f);
        GlassUi.drawText(context, this.textRenderer, closeHint, PANEL_X + PANEL_W - hw - 8f, PANEL_Y + 8.8f,
                GlassUi.applyAlpha(0xFF8C97AB, ease), 0.58f);

        GlassUi.drawRoundedHorizontalGradient(context, PANEL_X + 7f, PANEL_Y + HEADER_H, PANEL_W - 14f, 0.7f, 0f,
                GlassUi.applyAlpha(0x26FFFFFF, ease), GlassUi.applyAlpha(0x06FFFFFF, ease));

        if (ease < 0.25f) return;

        float rowAlpha = Math.min(1f, (ease - 0.25f) / 0.75f);
        float rx = PANEL_X + 7f;
        float rw = PANEL_W - 14f;
        float startY = PANEL_Y + HEADER_H + 5f;

        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float ry = startY + i * (ROW_H + ROW_GAP);
            boolean hov = !closing && (dragging == r || isInside(mouseX, mouseY, rx, ry, rw, ROW_H));
            r.hover = GlassUi.smooth(r.hover, hov ? 1f : 0f, 15f, dt);

            int bg = GlassUi.lerpColor(0x8A131722, 0xBE1C2232, r.hover);
            GlassUi.drawRoundedRect(context, rx, ry, rw, ROW_H, 5.2f, GlassUi.applyAlpha(bg, rowAlpha));
            GlassUi.drawRoundedOutline(context, rx, ry, rw, ROW_H, 5.2f, 0.65f,
                    GlassUi.applyAlpha(GlassUi.lerpColor(0x14FFFFFF, 0x48000000 | accent, r.hover), rowAlpha));

            GlassUi.drawText(context, this.textRenderer, r.name, rx + 7f, ry + 7.2f,
                    GlassUi.applyAlpha(0xFFE4EAF5, rowAlpha), 0.65f);

            if (r.type == RowType.TOGGLE) {
                boolean on = r.boolGet.getAsBoolean();
                r.anim = GlassUi.smooth(r.anim, on ? 1f : 0f, 16f, dt);

                float swW = 21f, swH = 10.5f;
                float swX = rx + rw - swW - 6.5f;
                float swY = ry + (ROW_H - swH) * 0.5f;
                int trL = GlassUi.lerpColor(0xFF1E2330, 0xFF000000 | accentDark, r.anim);
                int trR = GlassUi.lerpColor(0xFF282E3F, 0xFF000000 | accentBright, r.anim);
                GlassUi.drawRoundedHorizontalGradient(context, swX, swY, swW, swH, swH * 0.5f,
                        GlassUi.applyAlpha(trL, rowAlpha), GlassUi.applyAlpha(trR, rowAlpha));

                float kd = 7.0f;
                float kx = swX + 1.7f + (swW - kd - 3.4f) * r.anim;
                float ky = swY + (swH - kd) * 0.5f;
                GlassUi.drawRoundedRect(context, kx, ky, kd, kd, kd * 0.5f, GlassUi.applyAlpha(0xFFF7FAFF, rowAlpha));
            } else {
                float target = (float) Math.max(0.0, Math.min(1.0, r.sliderGet.getAsDouble()));
                r.anim = GlassUi.smooth(r.anim, target, 22f, dt);

                String val = r.label.get();
                float vw = GlassUi.getTextWidth(this.textRenderer, val, 0.60f);
                float trackW = 54f;
                float trackH = 3.6f;
                float trackX = rx + rw - trackW - 7f;
                float trackY = ry + (ROW_H - trackH) * 0.5f;
                r.trackX = trackX;
                r.trackW = trackW;

                GlassUi.drawText(context, this.textRenderer, val, trackX - vw - 5f, ry + 7.4f,
                        GlassUi.applyAlpha(0xFF9EA9BC, rowAlpha), 0.60f);
                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 1.8f, GlassUi.applyAlpha(0xFF181C28, rowAlpha));
                if (r.anim > 0.005f) {
                    GlassUi.drawRoundedHorizontalGradient(context, trackX, trackY, Math.max(trackH, trackW * r.anim), trackH, 1.8f,
                            GlassUi.applyAlpha(0xFF000000 | accentDark, rowAlpha),
                            GlassUi.applyAlpha(0xFF000000 | accentBright, rowAlpha));
                }
                GlassUi.drawCircle(context, trackX + trackW * r.anim, trackY + trackH * 0.5f, 3.2f,
                        GlassUi.applyAlpha(0xFFFFFFFF, rowAlpha));
            }
        }
    }

    private void updateSlider(Row r, double mouseX) {
        double t = Math.max(0.0, Math.min(1.0, (mouseX - r.trackX) / Math.max(1f, r.trackW)));
        r.sliderSet.accept(t);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return true;
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float fullH = getPanelHeight();
        if (!isInside(mouseX, mouseY, PANEL_X, PANEL_Y, PANEL_W, fullH)) {
            requestClose();
            return true;
        }

        float rx = PANEL_X + 7f;
        float rw = PANEL_W - 14f;
        float startY = PANEL_Y + HEADER_H + 5f;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float ry = startY + i * (ROW_H + ROW_GAP);
            if (isInside(mouseX, mouseY, rx, ry, rw, ROW_H)) {
                if (r.type == RowType.TOGGLE) {
                    r.boolSet.accept(!r.boolGet.getAsBoolean());
                } else {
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