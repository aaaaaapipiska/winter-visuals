package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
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
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class ClickGuiScreen extends Screen {

    private enum Category {
        ALL("Все"),
        COMBAT("Игрок"),
        RENDER("Рендер"),
        WORLD("Мир"),
        HUD("Интерфейс");

        final String title;
        Category(String title) { this.title = title; }
    }

    private enum ItemType { TOGGLE, COLOR_ROW, PALETTE, MODE, SLIDER }

    private static class ModuleItem {
        final String name;
        final String subtitle;
        final Category category;
        final ItemType type;

        BooleanSupplier boolGetter;
        Consumer<Boolean> boolSetter;
        Runnable onCycle;
        Supplier<String> valueLabel;

        // Для ряда быстрых цветов (Quick Colors)
        int[] swatchColors;
        IntSupplier indexGetter;
        IntConsumer indexSetter;

        // Для двойных палитр
        IntSupplier colorA;
        IntSupplier colorB;

        // Для ползунков
        DoubleSupplier sliderGetter;
        DoubleConsumer sliderSetter;

        float toggleAnim;
        float hoverAnim;
        float lastCardX, lastCardY, lastCardW, lastCardH;

        static ModuleItem toggle(String name, String subtitle, Category cat, BooleanSupplier g, Consumer<Boolean> s) {
            ModuleItem m = new ModuleItem(name, subtitle, cat, ItemType.TOGGLE);
            m.boolGetter = g;
            m.boolSetter = s;
            m.toggleAnim = g.getAsBoolean() ? 1f : 0f;
            return m;
        }

        static ModuleItem colorRow(String name, Category cat, int[] swatches,
                                   IntSupplier idxGet, IntConsumer idxSet, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, "", cat, ItemType.COLOR_ROW);
            m.swatchColors = swatches;
            m.indexGetter = idxGet;
            m.indexSetter = idxSet;
            m.valueLabel = label;
            return m;
        }

        static ModuleItem palette(String name, String subtitle, Category cat, Runnable onCycle,
                                  Supplier<String> label, IntSupplier colA, IntSupplier colB) {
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
    private String searchQuery = "";
    private boolean searchFocused = false;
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

        // Игрок и PvP
        modules.add(ModuleItem.toggle("Сферы Target ESP", "2 сферы со шлейфами", Category.COMBAT,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет Target ESP", Category.COMBAT, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.targetEspColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.targetEspColorIndex = idx; c.save(); },
                c::getTargetEspColorName));
        modules.add(ModuleItem.toggle("Ледяная шляпа", "Конус от 3-го лица", Category.COMBAT,
                () -> c.chinaHat, v -> { c.chinaHat = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет шляпы", Category.COMBAT, SnowlessConfig.HAT_COLORS,
                () -> Math.floorMod(c.hatColorIndex, SnowlessConfig.HAT_COLORS.length),
                idx -> { c.hatColorIndex = idx; c.save(); },
                c::getHatColorName));
        modules.add(ModuleItem.slider("Плотность шляпы", Category.COMBAT,
                () -> (c.getHatOpacity() - 0.15f) / 0.85f,
                t -> c.hatOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getHatOpacity() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Тропа из спины", "След 3-4 блока", Category.COMBAT,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет тропы", Category.COMBAT, SnowlessConfig.TRAIL_COLORS,
                () -> Math.floorMod(c.trailColorIndex, SnowlessConfig.TRAIL_COLORS.length),
                idx -> { c.trailColorIndex = idx; c.save(); },
                c::getTrailColorName));
        modules.add(ModuleItem.toggle("Траектория перла", "Прогноз тонкой линией", Category.COMBAT,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("След чужих перлов", "Траектория врагов", Category.COMBAT,
                () -> c.pearlTrails, v -> { c.pearlTrails = v; c.save(); }));
        modules.add(ModuleItem.slider("Гемы при ударе", Category.COMBAT,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? "Выкл" : c.getHitCrystalCount() + " шт"));
        modules.add(ModuleItem.toggle("Автобег", "Спринт без сброса", Category.COMBAT,
                () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // Рендер
        modules.add(ModuleItem.toggle("Скрыть огонь", "Убрать пламя на экране", Category.RENDER,
                () -> c.noFireOverlay, v -> { c.noFireOverlay = v; c.save(); }));
        modules.add(ModuleItem.toggle("Подсветка блока", "Градиент как в Pulse", Category.RENDER,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); }));
        modules.add(ModuleItem.palette("Палитра блока", "Перелив при наведении", Category.RENDER,
                () -> { c.blockPaletteIndex = (c.blockPaletteIndex + 1) % SnowlessConfig.PALETTE_NAMES.length; c.save(); },
                c::getPaletteName, c::getPaletteStart, c::getPaletteEnd));
        modules.add(ModuleItem.toggle("Цвет при ударе", "Заливка врага на 1с", Category.RENDER,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Оттенок удара", Category.RENDER, SnowlessConfig.HIT_COLORS,
                () -> Math.floorMod(c.hitColorIndex, SnowlessConfig.HIT_COLORS.length),
                idx -> { c.hitColorIndex = idx; c.save(); },
                c::getHitColorName));

        // Мир и частицы
        modules.add(ModuleItem.toggle("Частицы на карте", "3D-фигуры в воздухе", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); }));
        modules.add(ModuleItem.mode("Форма частиц", "7 стилей в воздухе", Category.WORLD,
                () -> { c.particleStyle = (c.particleStyle + 1) % SnowlessConfig.PARTICLE_STYLE_NAMES.length; c.save(); },
                c::getParticleStyleName));
        modules.add(ModuleItem.colorRow("Цвет частиц", Category.WORLD, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.particleColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.particleColorIndex = idx; c.save(); },
                c::getParticleColorName));
        modules.add(ModuleItem.toggle("Зимнее небо", "Купол и звёзды", Category.WORLD,
                () -> c.customSky, v -> { c.customSky = v; c.save(); }));
        modules.add(ModuleItem.toggle("Густой туман", "Плавная дымка вокруг", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет тумана", Category.WORLD, SnowlessConfig.FOG_COLORS,
                () -> Math.floorMod(c.fogColorIndex, SnowlessConfig.FOG_COLORS.length),
                idx -> { c.fogColorIndex = idx; c.save(); },
                c::getFogColorName));
        modules.add(ModuleItem.toggle("Буревой свет", "Смуглое освещение", Category.WORLD,
                () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));
        modules.add(ModuleItem.mode("Время суток", "Только у тебя", Category.WORLD,
                () -> { c.timeMode = (c.timeMode + 1) % SnowlessConfig.TIME_MODE_NAMES.length; c.save(); },
                c::getTimeModeName));
        modules.add(ModuleItem.toggle("Хруст снега", "Шаги по блокам", Category.WORLD,
                () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));

        // Интерфейс
        modules.add(ModuleItem.toggle("Стеклянный HUD", "Островок и HP цели", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
    }

    private List<ModuleItem> getVisibleModules() {
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        List<ModuleItem> list = new ArrayList<>();
        for (ModuleItem m : modules) {
            if (selectedCategory != Category.ALL && m.category != selectedCategory) continue;
            if (!q.isEmpty()
                    && !m.name.toLowerCase(Locale.ROOT).contains(q)
                    && !m.subtitle.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            list.add(m);
        }
        return list;
    }

    private int countCategory(Category cat) {
        if (cat == Category.ALL) return modules.size();
        int n = 0;
        for (ModuleItem m : modules) {
            if (m.category == cat) n++;
        }
        return n;
    }

    private int countActiveToggles() {
        int n = 0;
        for (ModuleItem m : modules) {
            if (m.type == ItemType.TOGGLE && m.boolGetter.getAsBoolean()) n++;
        }
        return n;
    }

    private float getMaxScroll(int itemCount, float cardH, float cardGap, float viewportH) {
        int rows = (itemCount + 1) / 2;
        float totalH = rows * cardH + Math.max(0, rows - 1) * cardGap + 10f;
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

        openAnim = Math.min(1f, openAnim + dt * 7.0f);
        float ease = 1f - (float) Math.pow(1f - openAnim, 3);
        float scale = 0.94f + 0.06f * ease;

        // Лёгкое затемнение мира позади белого стекла (как в EvoVisuals)
        context.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x3C0B1018, ease));

        float panelW = Math.min(510f, this.width - 18f);
        float panelH = Math.min(312f, this.height - 18f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 122f;
        float sideX = px + 8f;
        float sideY = py + 8f;
        float sideH = panelH - 16f;

        float contentX = px + sideW + 14f;
        float contentW = panelW - sideW - 22f;
        float topBarY = py + 12f;
        float cardsStartY = py + 48f;
        float viewportH = panelH - 58f;

        float searchW = Math.min(136f, contentW * 0.40f);
        float searchH = 22f;
        float searchX = px + panelW - searchW - 12f;
        float searchY = topBarY + 2f;

        List<ModuleItem> visible = getVisibleModules();
        float cardGap = 8f;
        float cardW = (contentW - cardGap) * 0.5f;
        float cardH = 54f;

        float maxScroll = getMaxScroll(visible.size(), cardH, cardGap, viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        scrollY += (targetScrollY - scrollY) * Math.min(1f, dt * 16f);

        context.getMatrices().push();
        context.getMatrices().translate(px + panelW * 0.5f, py + panelH * 0.5f, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-(px + panelW * 0.5f), -(py + panelH * 0.5f), 0f);

        // ================= ГЛАВНОЕ БЕЛОЕ ПОЛУПРОЗРАЧНОЕ СТЕКЛЯННОЕ ОКНО =================
        GlassUi.drawFrostedPanel(context, px, py, panelW, panelH, 18f,
                0x88DCE3EC, 0x7ABAC4D2, 0xBAFFFFFF, ease);

        // Левая молочная стеклянная панель каталога
        GlassUi.drawFrostedPanel(context, sideX, sideY, sideW - 2f, sideH, 14f,
                0x62EEF4FA, 0x4ED0DAE6, 0x85FFFFFF, ease);

        // Круглый стеклянный логотип в левом верхнем углу
        GlassUi.drawCircle(context, sideX + 20f, sideY + 20f, 10.5f, GlassUi.applyAlpha(0x55FFFFFF, ease));
        GlassUi.drawCircle(context, sideX + 20f, sideY + 20f, 5.5f, GlassUi.applyAlpha(0xDDFFFFFF, ease));
        GlassUi.drawRoundedOutline(context, sideX + 9.5f, sideY + 9.5f, 21f, 21f, 10.5f, 1.0f,
                GlassUi.applyAlpha(0xAAFFFFFF, ease));

        // Пункты каталога слева + счётчики справа
        float catY = sideY + 46f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory);
            boolean hovered = isInside(mouseX, mouseY, sideX + 7f, catY, sideW - 16f, 25f);
            if (active) {
                GlassUi.drawGlassPanel(context, sideX + 7f, catY, sideW - 16f, 25f, 10f,
                        GlassUi.applyAlpha(0x66FFFFFF, ease),
                        GlassUi.applyAlpha(0x40FFFFFF, ease),
                        GlassUi.applyAlpha(0xCCFFFFFF, ease));
                GlassUi.drawCircle(context, sideX + 16f, catY + 12.5f, 2.3f, GlassUi.applyAlpha(0xFFFFFFFF, ease));
            } else if (hovered) {
                GlassUi.drawRoundedRect(context, sideX + 7f, catY, sideW - 16f, 25f, 10f,
                        GlassUi.applyAlpha(0x30FFFFFF, ease));
            }
            catY += 29f;
        }

        // Карточка профиля игрока внизу сайдбара (как на 0:27 видео)
        float profY = sideY + sideH - 46f;
        GlassUi.drawGlassPanel(context, sideX + 7f, profY, sideW - 16f, 28f, 10f,
                GlassUi.applyAlpha(0x48FFFFFF, ease),
                GlassUi.applyAlpha(0x2EFFFFFF, ease),
                GlassUi.applyAlpha(0x78FFFFFF, ease));
        GlassUi.drawCircle(context, sideX + 20f, profY + 14f, 7.5f, GlassUi.applyAlpha(0xAAFFFFFF, ease));

        // Поле поиска в правом верхнем углу (как в EvoVisuals)
        int searchBorder = searchFocused ? 0xEEFFFFFF : 0x88FFFFFF;
        int searchBg = searchFocused ? 0x58FFFFFF : 0x38FFFFFF;
        GlassUi.drawGlassPanel(context, searchX, searchY, searchW, searchH, 11f,
                GlassUi.applyAlpha(searchBg, ease),
                GlassUi.applyAlpha(0x28FFFFFF, ease),
                GlassUi.applyAlpha(searchBorder, ease));

        // Бейдж активных модулей рядом с названием раздела
        String catTitle = selectedCategory.title;
        float titleW = GlassUi.getTextWidth(this.textRenderer, catTitle, 1.12f);
        GlassUi.drawGlassPanel(context, contentX + titleW + 8f, topBarY + 3f, 26f, 17f, 8.5f,
                GlassUi.applyAlpha(0x50FFFFFF, ease),
                GlassUi.applyAlpha(0x32FFFFFF, ease),
                GlassUi.applyAlpha(0x90FFFFFF, ease));

        // ================= ТЕКСТ ШАПКИ И САЙДБАРА =================
        GlassUi.drawTextShadow(context, this.textRenderer, "Snowless", sideX + 35f, sideY + 10f,
                GlassUi.applyAlpha(0xFFFFFFFF, ease), 1.05f);
        GlassUi.drawTextShadow(context, this.textRenderer, "1.21.4 visual", sideX + 36f, sideY + 24f,
                GlassUi.applyAlpha(0xE0F2F8FF, ease), 0.66f);

        catY = sideY + 46f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory);
            int textCol = active ? 0xFFFFFFFF : 0xE2EEF7FF;
            float offsetX = active ? 23f : 15f;
            GlassUi.drawTextShadow(context, this.textRenderer, cat.title, sideX + offsetX, catY + 7f,
                    GlassUi.applyAlpha(textCol, ease), 0.86f);

            String cnt = String.valueOf(countCategory(cat));
            float cw = GlassUi.getTextWidth(this.textRenderer, cnt, 0.72f);
            GlassUi.drawTextShadow(context, this.textRenderer, cnt, sideX + sideW - 15f - cw, catY + 8f,
                    GlassUi.applyAlpha(0xD8FFFFFF, ease), 0.72f);
            catY += 29f;
        }

        // Ник игрока снизу сайдбара
        MinecraftClient mc = MinecraftClient.getInstance();
        String nick = (mc != null && mc.getSession() != null) ? mc.getSession().getUsername() : "Player";
        if (nick.length() > 11) nick = nick.substring(0, 11);
        String initial = nick.isEmpty() ? "S" : nick.substring(0, 1).toUpperCase(Locale.ROOT);
        float initW = GlassUi.getTextWidth(this.textRenderer, initial, 0.76f);
        GlassUi.drawText(context, this.textRenderer, initial, sideX + 20f - initW * 0.5f, profY + 10f,
                GlassUi.applyAlpha(0xFF283446, ease), 0.76f);
        GlassUi.drawTextShadow(context, this.textRenderer, nick, sideX + 32f, profY + 6f,
                GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.76f);
        GlassUi.drawTextShadow(context, this.textRenderer, "User", sideX + 32f, profY + 16f,
                GlassUi.applyAlpha(0xD5EEF6FF, ease), 0.62f);

        String footer = "Snowless • " + countActiveToggles() + " вкл";
        GlassUi.drawTextShadow(context, this.textRenderer, footer, sideX + 10f, sideY + sideH - 13f,
                GlassUi.applyAlpha(0xCCFFFFFF, ease), 0.64f);

        // Заголовок активного раздела + счётчик + текст поиска
        GlassUi.drawTextShadow(context, this.textRenderer, catTitle, contentX + 2f, topBarY + 4f,
                GlassUi.applyAlpha(0xFFFFFFFF, ease), 1.12f);
        String visCnt = String.valueOf(visible.size());
        float vcw = GlassUi.getTextWidth(this.textRenderer, visCnt, 0.74f);
        GlassUi.drawTextShadow(context, this.textRenderer, visCnt,
                contentX + titleW + 8f + (26f - vcw) * 0.5f, topBarY + 7.5f,
                GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.74f);

        boolean blink = searchFocused && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String searchDisplay = searchQuery.isEmpty() && !searchFocused
                ? "Поиск..."
                : searchQuery + (blink ? "|" : "");
        int searchTextCol = searchQuery.isEmpty() && !searchFocused ? 0xD0F0F5FA : 0xFFFFFFFF;
        GlassUi.drawTextShadow(context, this.textRenderer, searchDisplay, searchX + 9f, searchY + 6.5f,
                GlassUi.applyAlpha(searchTextCol, ease), 0.76f);

        context.getMatrices().pop();

        // ================= ПРОКРУЧИВАЕМАЯ СЕТКА КАРТОЧЕК =================
        boolean inViewport = isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f);
        context.enableScissor(
                (int) (contentX - 4f),
                (int) (cardsStartY - 2f),
                (int) (px + panelW - 8f),
                (int) (py + panelH - 8f)
        );

        // Проход 1: стеклянные карточки, тумблеры, быстрые цвета (Quick Colors), ползунки
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (cardW + cardGap);
            float cy = cardsStartY + row * (cardH + cardGap) - scrollY;
            m.lastCardX = cx;
            m.lastCardY = cy;
            m.lastCardW = cardW;
            m.lastCardH = cardH;
            if (cy + cardH < cardsStartY - 6f || cy > py + panelH) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            boolean hovered = (draggingSlider == m) || (inViewport && isInside(mouseX, mouseY, cx, cy, cardW, cardH));

            float targetToggle = enabled ? 1f : 0f;
            m.toggleAnim += (targetToggle - m.toggleAnim) * Math.min(1f, dt * 14f);
            float targetHover = hovered ? 1f : 0f;
            m.hoverAnim += (targetHover - m.hoverAnim) * Math.min(1f, dt * 12f);

            float activeWeight = m.type == ItemType.TOGGLE ? m.toggleAnim : 0.55f;
            int topCard = GlassUi.lerpColor(0x46FFFFFF, 0x68FFFFFF, Math.max(m.hoverAnim * 0.7f, activeWeight * 0.65f));
            int botCard = GlassUi.lerpColor(0x2EDCE6F2, 0x4AEBF3FC, activeWeight);
            int borderCard = GlassUi.lerpColor(0x6CFFFFFF, 0xD8FFFFFF, Math.max(m.hoverAnim, activeWeight));

            GlassUi.drawGlassPanel(context, cx, cy, cardW, cardH, 13f,
                    GlassUi.applyAlpha(topCard, ease),
                    GlassUi.applyAlpha(botCard, ease),
                    GlassUi.applyAlpha(borderCard, ease));

            if (m.type == ItemType.TOGGLE) {
                float swW = 30f, swH = 16f;
                float swX = cx + cardW - swW - 10f;
                float swY = cy + (cardH - swH) * 0.5f;

                int trackColor = GlassUi.lerpColor(0x555E6B7E, 0xCCFFFFFF, m.toggleAnim);
                int trackOutline = GlassUi.lerpColor(0x70FFFFFF, 0xFFFFFFFF, m.toggleAnim);
                GlassUi.drawRoundedRect(context, swX, swY, swW, swH, swH * 0.5f, GlassUi.applyAlpha(trackColor, ease));
                GlassUi.drawRoundedOutline(context, swX, swY, swW, swH, swH * 0.5f, 0.95f, GlassUi.applyAlpha(trackOutline, ease));

                float knobR = 5.4f;
                float knobX = swX + 8f + (swW - 16f) * m.toggleAnim;
                float knobY = swY + swH * 0.5f;
                if (m.toggleAnim > 0.05f) {
                    GlassUi.drawCircle(context, knobX, knobY, knobR + 2.2f,
                            GlassUi.applyAlpha(0x55FFFFFF, ease * m.toggleAnim));
                }
                int knobCol = GlassUi.lerpColor(0xFFE6EDF7, 0xFFFFFFFF, m.toggleAnim);
                GlassUi.drawCircle(context, knobX, knobY, knobR, GlassUi.applyAlpha(knobCol, ease));
            } else if (m.type == ItemType.COLOR_ROW) {
                // Ряд кликабельных цветных кружков Quick Colors как на 0:24 и 0:29 видео
                int count = m.swatchColors.length;
                int selectedIdx = m.indexGetter.getAsInt();
                float startX = cx + 15f;
                float spacing = Math.min(17.5f, (cardW - 30f) / Math.max(1, count - 1));
                float dotY = cy + 37f;

                for (int s = 0; s < count; s++) {
                    float dx = startX + s * spacing;
                    int rgb = m.swatchColors[s] & 0x00FFFFFF;
                    boolean sel = (s == selectedIdx);
                    if (sel) {
                        GlassUi.drawCircle(context, dx, dotY, 7.2f, GlassUi.applyAlpha(0x66FFFFFF, ease));
                        GlassUi.drawRoundedOutline(context, dx - 6.8f, dotY - 6.8f, 13.6f, 13.6f, 6.8f, 1.1f,
                                GlassUi.applyAlpha(0xFFFFFFFF, ease));
                    }
                    GlassUi.drawCircle(context, dx, dotY, sel ? 4.8f : 4.2f, GlassUi.applyAlpha(0xFF000000 | rgb, ease));
                }
            } else if (m.type == ItemType.PALETTE) {
                int rgbA = m.colorA.getAsInt() & 0x00FFFFFF;
                int rgbB = m.colorB.getAsInt() & 0x00FFFFFF;
                float yDot = cy + cardH * 0.5f;
                float x1 = cx + cardW - 25f;
                float x2 = cx + cardW - 15f;
                GlassUi.drawCircle(context, x1, yDot, 6.8f, GlassUi.applyAlpha(0xFF000000 | rgbA, ease));
                GlassUi.drawCircle(context, x2, yDot, 6.8f, GlassUi.applyAlpha(0xFF000000 | rgbB, ease));
                GlassUi.drawRoundedOutline(context, x1 - 7.2f, yDot - 7.2f, 14.4f, 14.4f, 7.2f, 1.0f, GlassUi.applyAlpha(0xEEFFFFFF, ease));
                GlassUi.drawRoundedOutline(context, x2 - 7.2f, yDot - 7.2f, 14.4f, 14.4f, 7.2f, 1.0f, GlassUi.applyAlpha(0xEEFFFFFF, ease));
            } else if (m.type == ItemType.MODE) {
                float pillW = 58f, pillH = 19f;
                float pillX = cx + cardW - pillW - 9f;
                float pillY = cy + (cardH - pillH) * 0.5f;
                GlassUi.drawGlassPanel(context, pillX, pillY, pillW, pillH, 9.5f,
                        GlassUi.applyAlpha(0x66FFFFFF, ease),
                        GlassUi.applyAlpha(0x40FFFFFF, ease),
                        GlassUi.applyAlpha(0xCCFFFFFF, ease));
            } else if (m.type == ItemType.SLIDER) {
                float trackX = cx + 11f;
                float trackW = cardW - 22f;
                float trackY = cy + 36f;
                float trackH = 6f;
                float t = (float) Math.max(0.0, Math.min(1.0, m.sliderGetter.getAsDouble()));

                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 3f, GlassUi.applyAlpha(0x505E6B7E, ease));
                if (t > 0.005f) {
                    float fillW = Math.max(trackH, trackW * t);
                    GlassUi.drawRoundedGradient(context, trackX, trackY, fillW, trackH, 3f,
                            GlassUi.applyAlpha(0xF0FFFFFF, ease), GlassUi.applyAlpha(0xD8D8ECFF, ease));
                }
                GlassUi.drawRoundedOutline(context, trackX, trackY, trackW, trackH, 3f, 0.8f, GlassUi.applyAlpha(0x88FFFFFF, ease));

                float knobX = trackX + trackW * t;
                float knobY = trackY + trackH * 0.5f;
                GlassUi.drawCircle(context, knobX, knobY, 6.8f, GlassUi.applyAlpha(0x55FFFFFF, ease));
                GlassUi.drawCircle(context, knobX, knobY, 4.8f, GlassUi.applyAlpha(0xFFFFFFFF, ease));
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

            GlassUi.drawTextShadow(context, this.textRenderer, m.name, cx + 10f, cy + 10f,
                    GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.85f);

            if (m.type == ItemType.SLIDER || m.type == ItemType.COLOR_ROW) {
                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.72f);
                GlassUi.drawTextShadow(context, this.textRenderer, val, cx + cardW - tw - 10f, cy + 11f,
                        GlassUi.applyAlpha(0xF0F6FFFF, ease), 0.72f);
            } else if (m.type == ItemType.PALETTE) {
                GlassUi.drawTextShadow(context, this.textRenderer, m.valueLabel.get(), cx + 10f, cy + 29f,
                        GlassUi.applyAlpha(0xE8F4FFFF, ease), 0.66f);
            } else {
                GlassUi.drawTextShadow(context, this.textRenderer, m.subtitle, cx + 10f, cy + 29f,
                        GlassUi.applyAlpha(0xDCEAF6FF, ease), 0.65f);
            }

            if (m.type == ItemType.MODE) {
                String lbl = m.valueLabel.get();
                float pillW = 58f, pillH = 19f;
                float pillX = cx + cardW - pillW - 9f;
                float pillY = cy + (cardH - pillH) * 0.5f;
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.68f);
                GlassUi.drawTextShadow(context, this.textRenderer, lbl,
                        pillX + (pillW - tw) * 0.5f, pillY + 5.5f,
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

        float panelW = Math.min(510f, this.width - 18f);
        float panelH = Math.min(312f, this.height - 18f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 122f;
        float sideX = px + 8f;
        float sideY = py + 8f;
        float contentX = px + sideW + 14f;
        float contentW = panelW - sideW - 22f;
        float topBarY = py + 12f;

        float searchW = Math.min(136f, contentW * 0.40f);
        float searchH = 22f;
        float searchX = px + panelW - searchW - 12f;
        float searchY = topBarY + 2f;

        if (isInside(mouseX, mouseY, searchX, searchY, searchW, searchH)) {
            searchFocused = true;
            return true;
        } else {
            searchFocused = false;
        }

        // Клик по категориям слева
        float catY = sideY + 46f;
        for (Category cat : Category.values()) {
            if (isInside(mouseX, mouseY, sideX + 7f, catY, sideW - 16f, 25f)) {
                selectedCategory = cat;
                targetScrollY = 0f;
                scrollY = 0f;
                return true;
            }
            catY += 29f;
        }

        float cardsStartY = py + 48f;
        float viewportH = panelH - 58f;
        if (!isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        float cardGap = 8f;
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
                } else if (m.type == ItemType.COLOR_ROW) {
                    // Прямой клик по цветному кружку
                    int count = m.swatchColors.length;
                    float startX = cx + 15f;
                    float spacing = Math.min(17.5f, (cardW - 30f) / Math.max(1, count - 1));
                    float dotY = cy + 37f;
                    boolean hitDot = false;
                    for (int s = 0; s < count; s++) {
                        float dx = startX + s * spacing;
                        if (Math.hypot(mouseX - dx, mouseY - dotY) <= 8.5) {
                            m.indexSetter.accept(s);
                            hitDot = true;
                            break;
                        }
                    }
                    if (!hitDot) {
                        m.indexSetter.accept((m.indexGetter.getAsInt() + 1) % count);
                    }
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
    public boolean charTyped(char chr, int modifiers) {
        if (searchFocused && !Character.isISOControl(chr) && searchQuery.length() < 18) {
            searchQuery += chr;
            targetScrollY = 0f;
            scrollY = 0f;
            return true;
        }
        return super.charTyped(chr, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchFocused) {
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !searchQuery.isEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                targetScrollY = 0f;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                searchFocused = false;
                if (!searchQuery.isEmpty()) {
                    searchQuery = "";
                    return true;
                }
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER) {
                searchFocused = false;
                return true;
            }
            if (keyCode != GLFW.GLFW_KEY_RIGHT_SHIFT) {
                return true;
            }
        }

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