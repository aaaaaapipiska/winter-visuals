package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public class ClickGuiScreen extends Screen {

    private enum Category {
        ALL("Все"),
        WORLD("Мир"),
        COMBAT("Игрок"),
        HUD("Интерфейс");

        final String title;
        Category(String title) { this.title = title; }
    }

    private static class ModuleItem {
        final String name;
        final String subtitle;
        final Category category;
        final BooleanSupplier getter;
        final Consumer<Boolean> setter;
        float toggleAnim;
        float hoverAnim;

        ModuleItem(String name, String subtitle, Category category, BooleanSupplier getter, Consumer<Boolean> setter) {
            this.name = name;
            this.subtitle = subtitle;
            this.category = category;
            this.getter = getter;
            this.setter = setter;
            this.toggleAnim = getter.getAsBoolean() ? 1f : 0f;
        }
    }

    private final List<ModuleItem> modules = new ArrayList<>();
    private Category selectedCategory = Category.ALL;
    private float openAnim = 0f;
    private long lastFrameNanos = System.nanoTime();

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        initModules();
    }

    private void initModules() {
        SnowlessConfig c = SnowlessClient.CONFIG;
        modules.add(new ModuleItem("Зимнее небо", "Звёзды и горизонт", Category.WORLD,
                () -> c.customSky, v -> { c.customSky = v; c.save(); }));
        modules.add(new ModuleItem("Кристаллы", "Частицы и удары", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); }));
        modules.add(new ModuleItem("Хруст снега", "Звук шагов везде", Category.WORLD,
                () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));
        modules.add(new ModuleItem("Кольца цели", "Свечение врага", Category.COMBAT,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(new ModuleItem("Ледяная шляпа", "Конус от F5", Category.COMBAT,
                () -> c.chinaHat, v -> { c.chinaHat = v; c.save(); }));
        modules.add(new ModuleItem("Зимний HUD", "Островок и цель", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
    }

    private List<ModuleItem> getVisibleModules() {
        if (selectedCategory == Category.ALL) return modules;
        List<ModuleItem> list = new ArrayList<>();
        for (ModuleItem m : modules) {
            if (m.category == selectedCategory) list.add(m);
        }
        return list;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = now;

        openAnim = Math.min(1f, openAnim + dt * 6.5f);
        float ease = 1f - (float) Math.pow(1f - openAnim, 3);
        float scale = 0.92f + 0.08f * ease;

        // Полупрозрачный холодный фон
        context.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x78050A14, ease));

        float panelW = Math.min(460f, this.width - 24f);
        float panelH = Math.min(266f, this.height - 24f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 114f;
        float sideX = px + 10f;
        float sideY = py + 10f;
        float sideH = panelH - 20f;

        float contentX = px + sideW + 14f;
        float contentW = panelW - sideW - 24f;

        List<ModuleItem> visible = getVisibleModules();
        float cardGap = 10f;
        float cardW = (contentW - cardGap) * 0.5f;
        float cardH = 56f;
        float cardsStartY = py + 48f;

        context.getMatrices().push();
        context.getMatrices().translate(px + panelW * 0.5f, py + panelH * 0.5f, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-(px + panelW * 0.5f), -(py + panelH * 0.5f), 0f);

        // ================= ПРОХОД 1: СКРУГЛЁННОЕ СТЕКЛО =================
        GlassUi.drawGlassPanel(context, px, py, panelW, panelH, 18f,
                GlassUi.applyAlpha(0xCC0D1829, ease),
                GlassUi.applyAlpha(0xD8080F1C, ease),
                GlassUi.applyAlpha(0x55A8D8FF, ease));

        // Левый каталог
        GlassUi.drawGlassPanel(context, sideX, sideY, sideW - 4f, sideH, 14f,
                GlassUi.applyAlpha(0x70162742, ease),
                GlassUi.applyAlpha(0x550C1628, ease),
                GlassUi.applyAlpha(0x33A8D8FF, ease));

        // Пункты каталога
        float catY = sideY + 52f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory);
            boolean hovered = isInside(mouseX, mouseY, sideX + 8f, catY, sideW - 20f, 27f);
            if (active) {
                GlassUi.drawGlassPanel(context, sideX + 8f, catY, sideW - 20f, 27f, 11f,
                        GlassUi.applyAlpha(0x883CA4FF, ease),
                        GlassUi.applyAlpha(0x551F62B5, ease),
                        GlassUi.applyAlpha(0x99BEE6FF, ease));
                GlassUi.drawCircle(context, sideX + 18f, catY + 13.5f, 2.5f, GlassUi.applyAlpha(0xFFE6F7FF, ease));
            } else if (hovered) {
                GlassUi.drawRoundedRect(context, sideX + 8f, catY, sideW - 20f, 27f, 11f,
                        GlassUi.applyAlpha(0x28A8D8FF, ease));
            }
            catY += 33f;
        }

        // Карточки модулей сеткой 2×N + плавные тумблеры
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap);

            boolean enabled = m.getter.getAsBoolean();
            boolean hovered = isInside(mouseX, mouseY, cx, cy, cardW, cardH);

            float targetToggle = enabled ? 1f : 0f;
            m.toggleAnim += (targetToggle - m.toggleAnim) * Math.min(1f, dt * 14f);
            float targetHover = hovered ? 1f : 0f;
            m.hoverAnim += (targetHover - m.hoverAnim) * Math.min(1f, dt * 12f);

            int topCard = GlassUi.lerpColor(0x6616243A, 0x881F375C, m.hoverAnim * 0.5f + m.toggleAnim * 0.5f);
            int botCard = GlassUi.lerpColor(0x550E1829, 0x7713243E, m.toggleAnim);
            int borderCard = GlassUi.lerpColor(0x389BC4F0, 0xAA80D4FF, Math.max(m.hoverAnim * 0.6f, m.toggleAnim));

            GlassUi.drawGlassPanel(context, cx, cy, cardW, cardH, 14f,
                    GlassUi.applyAlpha(topCard, ease),
                    GlassUi.applyAlpha(botCard, ease),
                    GlassUi.applyAlpha(borderCard, ease));

            // Круглый iOS-тумблер
            float swW = 30f;
            float swH = 16f;
            float swX = cx + cardW - swW - 10f;
            float swY = cy + (cardH - swH) * 0.5f;

            int trackColor = GlassUi.lerpColor(0x881B2940, 0xDD4AC2FF, m.toggleAnim);
            int trackOutline = GlassUi.lerpColor(0x44A0C4E8, 0xCCE0F7FF, m.toggleAnim);
            GlassUi.drawRoundedRect(context, swX, swY, swW, swH, swH * 0.5f, GlassUi.applyAlpha(trackColor, ease));
            GlassUi.drawRoundedOutline(context, swX, swY, swW, swH, swH * 0.5f, 0.9f, GlassUi.applyAlpha(trackOutline, ease));

            float knobR = 5.5f;
            float knobX = swX + 8f + (swW - 16f) * m.toggleAnim;
            float knobY = swY + swH * 0.5f;
            if (m.toggleAnim > 0.05f) {
                GlassUi.drawCircle(context, knobX, knobY, knobR + 2.2f,
                        GlassUi.applyAlpha(0x448CE6FF, ease * m.toggleAnim));
            }
            GlassUi.drawCircle(context, knobX, knobY, knobR, GlassUi.applyAlpha(0xFFF4FAFF, ease));
        }

        // ================= ПРОХОД 2: РУКОПИСНЫЙ ТЕКСТ =================
        GlassUi.drawText(context, this.textRenderer, "Snowless", sideX + 14f, sideY + 10f,
                GlassUi.applyAlpha(0xFFF2F8FF, ease), 1.15f);
        GlassUi.drawText(context, this.textRenderer, "winter visual", sideX + 15f, sideY + 27f,
                GlassUi.applyAlpha(0xFF7EC8FF, ease), 0.72f);

        catY = sideY + 52f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory);
            int textCol = active ? 0xFFFFFFFF : 0xFFA6BCD6;
            float textOffsetX = active ? 25f : 16f;
            GlassUi.drawText(context, this.textRenderer, cat.title, sideX + textOffsetX, catY + 8f,
                    GlassUi.applyAlpha(textCol, ease), 0.90f);
            catY += 33f;
        }

        GlassUi.drawText(context, this.textRenderer, selectedCategory.title, contentX + 2f, py + 15f,
                GlassUi.applyAlpha(0xFFEAF5FF, ease), 1.10f);
        GlassUi.drawText(context, this.textRenderer, "Кликни по карточке для переключения", contentX + 2f, py + 31f,
                GlassUi.applyAlpha(0xFF7D97B8, ease), 0.70f);

        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap);

            boolean enabled = m.getter.getAsBoolean();
            int titleColor = enabled ? 0xFFFFFFFF : 0xFFC5D6EA;
            GlassUi.drawText(context, this.textRenderer, m.name, cx + 11f, cy + 12f,
                    GlassUi.applyAlpha(titleColor, ease), 0.90f);
            GlassUi.drawText(context, this.textRenderer, m.subtitle, cx + 11f, cy + 31f,
                    GlassUi.applyAlpha(0xFF8AA4C4, ease), 0.66f);
        }

        context.getMatrices().pop();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float panelW = Math.min(460f, this.width - 24f);
        float panelH = Math.min(266f, this.height - 24f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 114f;
        float sideX = px + 10f;
        float sideY = py + 10f;

        // Клик по каталогу слева
        float catY = sideY + 52f;
        for (Category cat : Category.values()) {
            if (isInside(mouseX, mouseY, sideX + 8f, catY, sideW - 20f, 27f)) {
                selectedCategory = cat;
                return true;
            }
            catY += 33f;
        }

        // Клик по карточкам модулей
        float contentX = px + sideW + 14f;
        float contentW = panelW - sideW - 24f;
        float cardGap = 10f;
        float cardW = (contentW - cardGap) * 0.5f;
        float cardH = 56f;
        float cardsStartY = py + 48f;

        List<ModuleItem> visible = getVisibleModules();
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap);

            if (isInside(mouseX, mouseY, cx, cy, cardW, cardH)) {
                m.setter.accept(!m.getter.getAsBoolean());
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT || keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.close();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}