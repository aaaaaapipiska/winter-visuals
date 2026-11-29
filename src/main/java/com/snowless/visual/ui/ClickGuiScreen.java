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
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class ClickGuiScreen extends Screen {

    private enum Category {
        ALL("Все"),
        WORLD("Мир"),
        COMBAT("Игрок"),
        RENDER("Рендер"),
        HUD("Интерфейс");

        final String title;
        Category(String title) { this.title = title; }
    }

    private enum ItemType { TOGGLE, COLOR, PALETTE, MODE, SLIDER }

    private static class ModuleItem {
        final String name;
        final String subtitle;
        final Category category;
        final ItemType type;

        BooleanSupplier boolGetter;
        Consumer<Boolean> boolSetter;
        Runnable onCycle;
        Supplier<String> valueLabel;
        IntSupplier colorA;
        IntSupplier colorB;
        DoubleSupplier sliderGetter; // 0.0 .. 1.0
        DoubleConsumer sliderSetter;

        float toggleAnim;
        float hoverAnim;
        float lastCardX, lastCardW;

        static ModuleItem toggle(String name, String subtitle, Category cat, BooleanSupplier g, Consumer<Boolean> s) {
            ModuleItem m = new ModuleItem(name, subtitle, cat, ItemType.TOGGLE);
            m.boolGetter = g;
            m.boolSetter = s;
            m.toggleAnim = g.getAsBoolean() ? 1f : 0f;
            return m;
        }

        static ModuleItem color(String name, String subtitle, Category cat, Runnable onCycle, Supplier<String> label, IntSupplier col) {
            ModuleItem m = new ModuleItem(name, subtitle, cat, ItemType.COLOR);
            m.onCycle = onCycle;
            m.valueLabel = label;
            m.colorA = col;
            return m;
        }

        static ModuleItem palette(String name, String subtitle, Category cat, Runnable onCycle, Supplier<String> label, IntSupplier colA, IntSupplier colB) {
            ModuleItem m = new ModuleItem(name, subtitle, cat, ItemType.PALETTE);
            m.onCycle = onCycle;
            m.valueLabel = label;
            m.colorA = colA;
            m.colorB = colB;
            return m;
        }

        static ModuleItem mode(String name, String subtitle, Category cat, Runnable onCycle, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, subtitle, cat, ItemType.MODE);
            m.onCycle = onCycle;
            m.valueLabel = label;
            return m;
        }

        static ModuleItem slider(String name, Category cat, DoubleSupplier getter, DoubleConsumer setter, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, "", cat, ItemType.SLIDER);
            m.sliderGetter = getter;
            m.sliderSetter = setter;
            m.valueLabel = label;
            return m;
        }

        private ModuleItem(String name, String subtitle, Category category, ItemType type) {
            this.name = name;
            this.subtitle = subtitle;
            this.category = category;
            this.type = type;
        }
    }

    private final List<ModuleItem> modules = new ArrayList<>();
    private Category selectedCategory = Category.ALL;
    private ModuleItem draggingSlider = null;
    private float openAnim = 0f;
    private float scrollY = 0f;
    private float targetScrollY = 0f;
    private long lastFrameNanos = System.nanoTime();

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        initModules();
    }

    private void initModules() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        // Рендер (огонь, подсветка блоков, цвет удара)
        modules.add(ModuleItem.toggle("Скрыть огонь", "Убрать пламя на экране", Category.RENDER,
                () -> c.noFireOverlay, v -> { c.noFireOverlay = v; c.save(); }));
        modules.add(ModuleItem.toggle("Подсветка блока", "Градиент как в Pulse", Category.RENDER,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); }));
        modules.add(ModuleItem.palette("Палитра блока", "Для блока и тропы", Category.RENDER,
                () -> { c.blockPaletteIndex = (c.blockPaletteIndex + 1) % SnowlessConfig.PALETTE_NAMES.length; c.save(); },
                c::getPaletteName, c::getPaletteStart, c::getPaletteEnd));
        modules.add(ModuleItem.toggle("Цвет при ударе", "Заливка врага на 1с", Category.RENDER,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); }));
        modules.add(ModuleItem.color("Оттенок удара", "Нажми для смены", Category.RENDER,
                () -> { c.hitColorIndex = (c.hitColorIndex + 1) % SnowlessConfig.HIT_COLORS.length; c.save(); },
                c::getHitColorName, c::getHitColor));

        // Игрок (шляпа, прозрачность, тропа, кристаллы удара, автобег)
        modules.add(ModuleItem.toggle("Ледяная шляпа", "Конус от 3-го лица", Category.COMBAT,
                () -> c.chinaHat, v -> { c.chinaHat = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет шляпы", "Нажми для смены", Category.COMBAT,
                () -> { c.hatColorIndex = (c.hatColorIndex + 1) % SnowlessConfig.HAT_COLORS.length; c.save(); },
                c::getHatColorName, c::getHatColor));
        modules.add(ModuleItem.slider("Плотность шляпы", Category.COMBAT,
                () -> (c.getHatOpacity() - 0.15f) / 0.85f,
                t -> c.hatOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getHatOpacity() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Тропа игрока", "След 3-4 блока", Category.COMBAT,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); }));
        modules.add(ModuleItem.slider("Гемы при ударе", Category.COMBAT,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? "Выкл" : c.getHitCrystalCount() + " шт"));
        modules.add(ModuleItem.toggle("Кольца цели", "Свечение врага", Category.COMBAT,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(ModuleItem.toggle("Автобег", "Спринт без сброса", Category.COMBAT,
                () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // Мир (небо, туман, буря, время, кристаллы, снег)
        modules.add(ModuleItem.toggle("Зимнее небо", "Купол и звёзды", Category.WORLD,
                () -> c.customSky, v -> { c.customSky = v; c.save(); }));
        modules.add(ModuleItem.toggle("Густой туман", "Плавная дымка вокруг", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет тумана", "Нажми для смены", Category.WORLD,
                () -> { c.fogColorIndex = (c.fogColorIndex + 1) % SnowlessConfig.FOG_COLORS.length; c.save(); },
                c::getFogColorName, c::getFogColor));
        modules.add(ModuleItem.toggle("Буревой свет", "Смуглое освещение", Category.WORLD,
                () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));
        modules.add(ModuleItem.mode("Время суток", "Только у тебя", Category.WORLD,
                () -> { c.timeMode = (c.timeMode + 1) % SnowlessConfig.TIME_MODE_NAMES.length; c.save(); },
                c::getTimeModeName));
        modules.add(ModuleItem.toggle("3D-кристаллы", "Объёмные частицы", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); }));
        modules.add(ModuleItem.toggle("Хруст снега", "Шаги по блокам", Category.WORLD,
                () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));

        // Интерфейс
        modules.add(ModuleItem.toggle("Зимний HUD", "Островок и цель", Category.HUD,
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

    private float getMaxScroll(int itemCount, float cardH, float cardGap, float viewportH) {
        int rows = (itemCount + 1) / 2;
        float totalH = rows * cardH + Math.max(0, rows - 1) * cardGap + 8f;
        return Math.max(0f, totalH - viewportH);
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

        context.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x78050A14, ease));

        float panelW = Math.min(484f, this.width - 20f);
        float panelH = Math.min(296f, this.height - 20f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 114f;
        float sideX = px + 10f;
        float sideY = py + 10f;
        float sideH = panelH - 20f;

        float contentX = px + sideW + 14f;
        float contentW = panelW - sideW - 24f;
        float cardsStartY = py + 46f;
        float viewportH = panelH - 56f;

        List<ModuleItem> visible = getVisibleModules();
        float cardGap = 9f;
        float cardW = (contentW - cardGap) * 0.5f;
        float cardH = 54f;

        float maxScroll = getMaxScroll(visible.size(), cardH, cardGap, viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        scrollY += (targetScrollY - scrollY) * Math.min(1f, dt * 16f);

        context.getMatrices().push();
        context.getMatrices().translate(px + panelW * 0.5f, py + panelH * 0.5f, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-(px + panelW * 0.5f), -(py + panelH * 0.5f), 0f);

        // Главное стеклянное окно и левый каталог
        GlassUi.drawGlassPanel(context, px, py, panelW, panelH, 18f,
                GlassUi.applyAlpha(0xCC0D1829, ease),
                GlassUi.applyAlpha(0xDC080F1C, ease),
                GlassUi.applyAlpha(0x55A8D8FF, ease));

        GlassUi.drawGlassPanel(context, sideX, sideY, sideW - 4f, sideH, 14f,
                GlassUi.applyAlpha(0x70162742, ease),
                GlassUi.applyAlpha(0x550C1628, ease),
                GlassUi.applyAlpha(0x33A8D8FF, ease));

        float catY = sideY + 48f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory);
            boolean hovered = isInside(mouseX, mouseY, sideX + 8f, catY, sideW - 20f, 25f);
            if (active) {
                GlassUi.drawGlassPanel(context, sideX + 8f, catY, sideW - 20f, 25f, 10f,
                        GlassUi.applyAlpha(0x883CA4FF, ease),
                        GlassUi.applyAlpha(0x551F62B5, ease),
                        GlassUi.applyAlpha(0x99BEE6FF, ease));
                GlassUi.drawCircle(context, sideX + 18f, catY + 12.5f, 2.4f, GlassUi.applyAlpha(0xFFE6F7FF, ease));
            } else if (hovered) {
                GlassUi.drawRoundedRect(context, sideX + 8f, catY, sideW - 20f, 25f, 10f,
                        GlassUi.applyAlpha(0x28A8D8FF, ease));
            }
            catY += 30f;
        }

        // Логотип, категории, шапка
        GlassUi.drawText(context, this.textRenderer, "Snowless", sideX + 14f, sideY + 9f,
                GlassUi.applyAlpha(0xFFF2F8FF, ease), 1.15f);
        GlassUi.drawText(context, this.textRenderer, "winter visual", sideX + 15f, sideY + 25f,
                GlassUi.applyAlpha(0xFF7EC8FF, ease), 0.72f);

        catY = sideY + 48f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory);
            int textCol = active ? 0xFFFFFFFF : 0xFFA6BCD6;
            float textOffsetX = active ? 25f : 16f;
            GlassUi.drawText(context, this.textRenderer, cat.title, sideX + textOffsetX, catY + 7f,
                    GlassUi.applyAlpha(textCol, ease), 0.88f);
            catY += 30f;
        }

        GlassUi.drawText(context, this.textRenderer, selectedCategory.title, contentX + 2f, py + 13f,
                GlassUi.applyAlpha(0xFFEAF5FF, ease), 1.08f);
        String hint = maxScroll > 1f ? "Колёсико мыши — прокрутка списка" : "Кликай и двигай ползунки";
        GlassUi.drawText(context, this.textRenderer, hint, contentX + 2f, py + 30f,
                GlassUi.applyAlpha(0xFF7D97B8, ease), 0.68f);

        context.getMatrices().pop();

        // ================= КАРТОЧКИ (С ПРОКРУТКОЙ) =================
        boolean inViewport = isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f);
        context.enableScissor(
                (int) (contentX - 4f),
                (int) (cardsStartY - 2f),
                (int) (px + panelW - 8f),
                (int) (py + panelH - 8f)
        );

        // Проход 1: стеклянные карточки, тумблеры, цвета, палитры, ползунки
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap) - scrollY;
            m.lastCardX = cx;
            m.lastCardW = cardW;
            if (cy + cardH < cardsStartY - 6f || cy > py + panelH) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            boolean hovered = (draggingSlider == m) || (inViewport && isInside(mouseX, mouseY, cx, cy, cardW, cardH));

            float targetToggle = enabled ? 1f : 0f;
            m.toggleAnim += (targetToggle - m.toggleAnim) * Math.min(1f, dt * 14f);
            float targetHover = hovered ? 1f : 0f;
            m.hoverAnim += (targetHover - m.hoverAnim) * Math.min(1f, dt * 12f);

            float activeWeight = m.type == ItemType.TOGGLE ? m.toggleAnim : 0.65f;
            int topCard = GlassUi.lerpColor(0x6616243A, 0x881F375C, m.hoverAnim * 0.5f + activeWeight * 0.5f);
            int botCard = GlassUi.lerpColor(0x550E1829, 0x7713243E, activeWeight);
            int borderCard = GlassUi.lerpColor(0x389BC4F0, 0xAA80D4FF, Math.max(m.hoverAnim * 0.7f, activeWeight));

            GlassUi.drawGlassPanel(context, cx, cy, cardW, cardH, 14f,
                    GlassUi.applyAlpha(topCard, ease),
                    GlassUi.applyAlpha(botCard, ease),
                    GlassUi.applyAlpha(borderCard, ease));

            if (m.type == ItemType.TOGGLE) {
                float swW = 30f, swH = 16f;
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
            } else if (m.type == ItemType.COLOR) {
                int rgb = m.colorA.getAsInt() & 0x00FFFFFF;
                float dotX = cx + cardW - 18f;
                float dotY = cy + cardH * 0.5f;
                GlassUi.drawCircle(context, dotX, dotY, 10.5f, GlassUi.applyAlpha(0x44000000 | rgb, ease));
                GlassUi.drawCircle(context, dotX, dotY, 7.5f, GlassUi.applyAlpha(0xFF000000 | rgb, ease));
                GlassUi.drawRoundedOutline(context, dotX - 8f, dotY - 8f, 16f, 16f, 8f, 1.0f,
                        GlassUi.applyAlpha(0xCCE6F5FF, ease));
            } else if (m.type == ItemType.PALETTE) {
                int rgbA = m.colorA.getAsInt() & 0x00FFFFFF;
                int rgbB = m.colorB.getAsInt() & 0x00FFFFFF;
                float yDot = cy + cardH * 0.5f;
                float x1 = cx + cardW - 25f;
                float x2 = cx + cardW - 15f;
                GlassUi.drawCircle(context, x1, yDot, 7.0f, GlassUi.applyAlpha(0xFF000000 | rgbA, ease));
                GlassUi.drawCircle(context, x2, yDot, 7.0f, GlassUi.applyAlpha(0xFF000000 | rgbB, ease));
                GlassUi.drawRoundedOutline(context, x1 - 7.5f, yDot - 7.5f, 15f, 15f, 7.5f, 0.9f, GlassUi.applyAlpha(0xCCE6F5FF, ease));
                GlassUi.drawRoundedOutline(context, x2 - 7.5f, yDot - 7.5f, 15f, 15f, 7.5f, 0.9f, GlassUi.applyAlpha(0xCCE6F5FF, ease));
            } else if (m.type == ItemType.MODE) {
                float pillW = 46f, pillH = 18f;
                float pillX = cx + cardW - pillW - 9f;
                float pillY = cy + (cardH - pillH) * 0.5f;
                GlassUi.drawGlassPanel(context, pillX, pillY, pillW, pillH, 9f,
                        GlassUi.applyAlpha(0x883CA4FF, ease),
                        GlassUi.applyAlpha(0x551F62B5, ease),
                        GlassUi.applyAlpha(0x99BEE6FF, ease));
            } else if (m.type == ItemType.SLIDER) {
                float trackX = cx + 11f;
                float trackW = cardW - 22f;
                float trackY = cy + 36f;
                float trackH = 6f;
                float t = (float) Math.max(0.0, Math.min(1.0, m.sliderGetter.getAsDouble()));

                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 3f, GlassUi.applyAlpha(0x88162236, ease));
                float fillW = Math.max(trackH, trackW * t);
                if (t > 0.005f) {
                    GlassUi.drawRoundedGradient(context, trackX, trackY, fillW, trackH, 3f,
                            GlassUi.applyAlpha(0xEE64D2FF, ease), GlassUi.applyAlpha(0xDD2E8BFF, ease));
                }
                GlassUi.drawRoundedOutline(context, trackX, trackY, trackW, trackH, 3f, 0.8f, GlassUi.applyAlpha(0x55A8D8FF, ease));

                float knobX = trackX + trackW * t;
                float knobY = trackY + trackH * 0.5f;
                GlassUi.drawCircle(context, knobX, knobY, 6.8f, GlassUi.applyAlpha(0x448CE6FF, ease));
                GlassUi.drawCircle(context, knobX, knobY, 4.8f, GlassUi.applyAlpha(0xFFF4FAFF, ease));
            }
        }

        // Проход 2: рукописный текст карточек
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap) - scrollY;
            if (cy + cardH < cardsStartY - 6f || cy > py + panelH) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            int titleColor = enabled ? 0xFFFFFFFF : 0xFFC5D6EA;
            GlassUi.drawText(context, this.textRenderer, m.name, cx + 10f, cy + 11f,
                    GlassUi.applyAlpha(titleColor, ease), 0.86f);

            if (m.type == ItemType.SLIDER) {
                String val = m.valueLabel.get();
                float tw = this.textRenderer.getWidth(GlassUi.styled(val)) * 0.74f;
                GlassUi.drawText(context, this.textRenderer, val, cx + cardW - tw - 11f, cy + 12f,
                        GlassUi.applyAlpha(0xFF9EDBFF, ease), 0.74f);
            } else {
                String sub = (m.type == ItemType.COLOR || m.type == ItemType.PALETTE) ? m.valueLabel.get() : m.subtitle;
                int subColor = (m.type == ItemType.COLOR || m.type == ItemType.PALETTE) ? 0xFFBBE2FF : 0xFF8AA4C4;
                GlassUi.drawText(context, this.textRenderer, sub, cx + 10f, cy + 30f,
                        GlassUi.applyAlpha(subColor, ease), 0.65f);
            }

            if (m.type == ItemType.MODE) {
                String lbl = m.valueLabel.get();
                float pillW = 46f, pillH = 18f;
                float pillX = cx + cardW - pillW - 9f;
                float pillY = cy + (cardH - pillH) * 0.5f;
                float tw = this.textRenderer.getWidth(GlassUi.styled(lbl)) * 0.68f;
                GlassUi.drawText(context, this.textRenderer, lbl,
                        pillX + (pillW - tw) * 0.5f, pillY + 5f,
                        GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.68f);
            }
        }

        context.disableScissor();
    }

    private void updateSliderFromMouse(ModuleItem slider, double mouseX) {
        float trackX = slider.lastCardX + 11f;
        float trackW = Math.max(1f, slider.lastCardW - 22f);
        double t = Math.max(0.0, Math.min(1.0, (mouseX - trackX) / trackW));
        slider.sliderSetter.accept(t);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        targetScrollY -= (float) (verticalAmount * 26.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float panelW = Math.min(484f, this.width - 20f);
        float panelH = Math.min(296f, this.height - 20f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 114f;
        float sideX = px + 10f;
        float sideY = py + 10f;

        float catY = sideY + 48f;
        for (Category cat : Category.values()) {
            if (isInside(mouseX, mouseY, sideX + 8f, catY, sideW - 20f, 25f)) {
                selectedCategory = cat;
                targetScrollY = 0f;
                scrollY = 0f;
                return true;
            }
            catY += 30f;
        }

        float contentX = px + sideW + 14f;
        float contentW = panelW - sideW - 24f;
        float cardsStartY = py + 46f;
        float viewportH = panelH - 56f;

        if (!isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        float cardGap = 9f;
        float cardW = (contentW - cardGap) * 0.5f;
        float cardH = 54f;

        List<ModuleItem> visible = getVisibleModules();
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap) - scrollY;

            if (isInside(mouseX, mouseY, cx, cy, cardW, cardH)) {
                if (m.type == ItemType.TOGGLE) {
                    m.boolSetter.accept(!m.boolGetter.getAsBoolean());
                } else if (m.type == ItemType.SLIDER) {
                    m.lastCardX = cx;
                    m.lastCardW = cardW;
                    draggingSlider = m;
                    updateSliderFromMouse(m, mouseX);
                } else if (m.onCycle != null) {
                    m.onCycle.run();
                }
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (draggingSlider != null && button == 0) {
            updateSliderFromMouse(draggingSlider, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingSlider != null && button == 0) {
            draggingSlider = null;
            SnowlessClient.CONFIG.save();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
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