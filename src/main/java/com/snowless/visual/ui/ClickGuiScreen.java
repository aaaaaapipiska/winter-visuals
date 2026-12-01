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
        VISUALS("Визуалы"),
        COSMETICS("Косметика"),
        RENDER("Рендер"),
        WORLD("Мир"),
        HUD("Интерфейс"),
        MENU("Меню");

        final String title;
        Category(String title) { this.title = title; }
    }

    private enum ItemType { TOGGLE, COLOR_ROW, PALETTE, MODE, SLIDER }

    private static class ModuleItem {
        final String name;
        final Category category;
        final ItemType type;

        BooleanSupplier boolGetter;
        Consumer<Boolean> boolSetter;
        Runnable onCycle;
        Supplier<String> valueLabel;

        int[] swatchColors;
        IntSupplier indexGetter;
        IntConsumer indexSetter;

        IntSupplier colorA;
        IntSupplier colorB;

        DoubleSupplier sliderGetter;
        DoubleConsumer sliderSetter;

        float toggleAnim;
        float hoverAnim;
        float activeAnim;
        float clickPulse;
        float sliderDisplay;
        float swatchRingPos;
        float lastX, lastW;

        static ModuleItem toggle(String name, Category cat, BooleanSupplier g, Consumer<Boolean> s) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.TOGGLE);
            m.boolGetter = g;
            m.boolSetter = s;
            m.toggleAnim = g.getAsBoolean() ? 1f : 0f;
            return m;
        }

        static ModuleItem colorRow(String name, Category cat, int[] swatches,
                                   IntSupplier idxGet, IntConsumer idxSet, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.COLOR_ROW);
            m.swatchColors = swatches;
            m.indexGetter = idxGet;
            m.indexSetter = idxSet;
            m.valueLabel = label;
            m.swatchRingPos = idxGet.getAsInt();
            return m;
        }

        static ModuleItem palette(String name, Category cat, Runnable onCycle,
                                  Supplier<String> label, IntSupplier colA, IntSupplier colB) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.PALETTE);
            m.onCycle = onCycle;
            m.valueLabel = label;
            m.colorA = colA;
            m.colorB = colB;
            return m;
        }

        static ModuleItem mode(String name, Category cat, Runnable onCycle, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.MODE);
            m.onCycle = onCycle;
            m.valueLabel = label;
            return m;
        }

        static ModuleItem slider(String name, Category cat, DoubleSupplier getter, DoubleConsumer setter, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.SLIDER);
            m.sliderGetter = getter;
            m.sliderSetter = setter;
            m.valueLabel = label;
            m.sliderDisplay = (float) Math.max(0.0, Math.min(1.0, getter.getAsDouble()));
            return m;
        }

        private ModuleItem(String name, Category category, ItemType type) {
            this.name = name;
            this.category = category;
            this.type = type;
        }

        float getHeight() {
            return (type == ItemType.SLIDER || type == ItemType.COLOR_ROW) ? 38f : 27f;
        }
    }

    private final List<ModuleItem> modules = new ArrayList<>();
    private final float[] catHover = new float[Category.values().length];

    private Category selectedCategory = Category.VISUALS;
    private Category outgoingCategory = null;
    private float outgoingScrollY = 0f;
    private float tabAnim = 1f;
    private float slideDir = 1f;
    private float sidebarPillIndex = 0f;

    private ModuleItem draggingSlider = null;
    private String searchQuery = "";
    private boolean searchFocused = false;
    private float searchFocusAnim = 0f;

    private float openAnim = 0f;
    private boolean closing = false;
    private float scrollY = 0f;
    private float targetScrollY = 0f;
    private float scrollBarAlpha = 0f;
    private long lastFrameNanos = System.nanoTime();

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        initModules();
    }

    private void initModules() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        // 1. Визуалы (Волна приземления, Target ESP, Эффекты убийств, Осмотр, Пёрлы, PvP)
        modules.add(ModuleItem.toggle("Волна приземления", Category.VISUALS,
                () -> c.landingWave, v -> { c.landingWave = v; c.save(); }));
        modules.add(ModuleItem.slider("Дальность волны", Category.VISUALS,
                () -> (c.getLandingWaveRadius() - 1.0f) / 5.0f,
                t -> c.landingWaveRadius = 1.0f + (float) t * 5.0f,
                () -> String.format(Locale.US, "%.1f бл", c.getLandingWaveRadius())));
        modules.add(ModuleItem.slider("Прозрачность волны", Category.VISUALS,
                () -> (c.getLandingWaveOpacity() - 0.15f) / 0.85f,
                t -> c.landingWaveOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getLandingWaveOpacity() * 100f) + "%"));
        modules.add(ModuleItem.colorRow("Цвет волны", Category.VISUALS, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.landingWaveColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.landingWaveColorIndex = idx; c.save(); },
                c::getLandingWaveColorName));
        modules.add(ModuleItem.toggle("Target ESP", Category.VISUALS,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(ModuleItem.mode("Стиль Target ESP", Category.VISUALS,
                () -> { c.targetEspStyle = (c.targetEspStyle + 1) % SnowlessConfig.TARGET_ESP_STYLE_NAMES.length; c.save(); },
                c::getTargetEspStyleName));
        modules.add(ModuleItem.colorRow("Цвет Target ESP", Category.VISUALS, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.targetEspColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.targetEspColorIndex = idx; c.save(); },
                c::getTargetEspColorName));
        modules.add(ModuleItem.toggle("Эффект убийства", Category.VISUALS,
                () -> c.killEffect, v -> { c.killEffect = v; c.save(); }));
        modules.add(ModuleItem.mode("Стиль убийства", Category.VISUALS,
                () -> { c.killEffectStyle = (c.killEffectStyle + 1) % SnowlessConfig.KILL_EFFECT_STYLE_NAMES.length; c.save(); },
                c::getKillEffectStyleName));
        modules.add(ModuleItem.toggle("Осмотр камеры (V)", Category.VISUALS,
                () -> c.inspectCamera, v -> { c.inspectCamera = v; c.save(); }));
        modules.add(ModuleItem.slider("Дистанция осмотра", Category.VISUALS,
                () -> (c.getInspectDistance() - 2.0f) / 4.0f,
                t -> c.inspectDistance = 2.0f + (float) t * 4.0f,
                () -> String.format(Locale.US, "%.1fм", c.getInspectDistance())));
        modules.add(ModuleItem.toggle("Траектория перла", Category.VISUALS,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("След чужих перлов", Category.VISUALS,
                () -> c.pearlTrails, v -> { c.pearlTrails = v; c.save(); }));
        modules.add(ModuleItem.slider("Гемы при ударе", Category.VISUALS,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? "Выкл" : c.getHitCrystalCount() + " шт"));
        modules.add(ModuleItem.toggle("Автобег", Category.VISUALS,
                () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // 2. Косметика
        modules.add(ModuleItem.toggle("Крылья", Category.COSMETICS,
                () -> c.wings, v -> { c.wings = v; c.save(); }));
        modules.add(ModuleItem.mode("Вид крыльев", Category.COSMETICS,
                () -> { c.wingsStyle = (c.wingsStyle + 1) % SnowlessConfig.WINGS_STYLE_NAMES.length; c.save(); },
                c::getWingsStyleName));
        modules.add(ModuleItem.colorRow("Цвет крыльев", Category.COSMETICS, SnowlessConfig.COSMETIC_COLORS,
                () -> Math.floorMod(c.wingsColorIndex, SnowlessConfig.COSMETIC_COLORS.length),
                idx -> { c.wingsColorIndex = idx; c.save(); },
                c::getWingsColorName));
        modules.add(ModuleItem.slider("Размер крыльев", Category.COSMETICS,
                () -> (c.getWingsScale() - 0.60f) / 0.85f,
                t -> c.wingsScale = 0.60f + (float) t * 0.85f,
                () -> Math.round(c.getWingsScale() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Нимб", Category.COSMETICS,
                () -> c.halo, v -> { c.halo = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет нимба", Category.COSMETICS, SnowlessConfig.COSMETIC_COLORS,
                () -> Math.floorMod(c.haloColorIndex, SnowlessConfig.COSMETIC_COLORS.length),
                idx -> { c.haloColorIndex = idx; c.save(); },
                c::getHaloColorName));
        modules.add(ModuleItem.toggle("China Hat", Category.COSMETICS,
                () -> c.chinaHat, v -> { c.chinaHat = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет шляпы", Category.COSMETICS, SnowlessConfig.HAT_COLORS,
                () -> Math.floorMod(c.hatColorIndex, SnowlessConfig.HAT_COLORS.length),
                idx -> { c.hatColorIndex = idx; c.save(); },
                c::getHatColorName));
        modules.add(ModuleItem.slider("Плотность шляпы", Category.COSMETICS,
                () -> (c.getHatOpacity() - 0.15f) / 0.85f,
                t -> c.hatOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getHatOpacity() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Тропа из спины", Category.COSMETICS,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет тропы", Category.COSMETICS, SnowlessConfig.TRAIL_COLORS,
                () -> Math.floorMod(c.trailColorIndex, SnowlessConfig.TRAIL_COLORS.length),
                idx -> { c.trailColorIndex = idx; c.save(); },
                c::getTrailColorName));

        // 3. Рендер (Стили меча, руки, огонь, щит, тотем, 4:3, блоки, цвет удара)
        modules.add(ModuleItem.toggle("Анимация меча", Category.RENDER,
                () -> c.customSwing, v -> { c.customSwing = v; c.save(); }));
        modules.add(ModuleItem.mode("Стиль меча", Category.RENDER,
                () -> { c.swingStyle = (c.swingStyle + 1) % SnowlessConfig.SWING_STYLE_NAMES.length; c.save(); },
                c::getSwingStyleName));
        modules.add(ModuleItem.toggle("ViewModel (Руки)", Category.RENDER,
                () -> c.viewModel, v -> { c.viewModel = v; c.save(); }));
        modules.add(ModuleItem.slider("Отдаление рук", Category.RENDER,
                () -> c.getHandDistance() / 0.65f,
                t -> c.handDistance = (float) t * 0.65f,
                () -> String.format(Locale.US, "%.2f", c.getHandDistance())));
        modules.add(ModuleItem.slider("Размер предметов", Category.RENDER,
                () -> (c.getHandScale() - 0.50f) / 0.50f,
                t -> c.handScale = 0.50f + (float) t * 0.50f,
                () -> Math.round(c.getHandScale() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Скрыть огонь", Category.RENDER,
                () -> c.noFireOverlay, v -> { c.noFireOverlay = v; c.save(); }));
        modules.add(ModuleItem.toggle("Small Fire", Category.RENDER,
                () -> c.smallFire, v -> { c.smallFire = v; c.save(); }));
        modules.add(ModuleItem.toggle("Рендер щита", Category.RENDER,
                () -> c.renderShield, v -> { c.renderShield = v; c.save(); }));
        modules.add(ModuleItem.toggle("Small Shield", Category.RENDER,
                () -> c.smallShield, v -> { c.smallShield = v; c.save(); }));
        modules.add(ModuleItem.toggle("Рендер тотема", Category.RENDER,
                () -> c.renderTotem, v -> { c.renderTotem = v; c.save(); }));
        modules.add(ModuleItem.toggle("Small Totem", Category.RENDER,
                () -> c.smallTotem, v -> { c.smallTotem = v; c.save(); }));
        modules.add(ModuleItem.toggle("Режим 4:3", Category.RENDER,
                () -> c.aspect43, v -> { c.aspect43 = v; c.save(); }));
        modules.add(ModuleItem.toggle("Подсветка блока", Category.RENDER,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); }));
        modules.add(ModuleItem.palette("Палитра блока", Category.RENDER,
                () -> { c.blockPaletteIndex = (c.blockPaletteIndex + 1) % SnowlessConfig.PALETTE_NAMES.length; c.save(); },
                c::getPaletteName, c::getPaletteStart, c::getPaletteEnd));
        modules.add(ModuleItem.toggle("Цвет при ударе", Category.RENDER,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Оттенок удара", Category.RENDER, SnowlessConfig.HIT_COLORS,
                () -> Math.floorMod(c.hitColorIndex, SnowlessConfig.HIT_COLORS.length),
                idx -> { c.hitColorIndex = idx; c.save(); },
                c::getHitColorName));

        // 4. Мир
        modules.add(ModuleItem.toggle("Частицы на карте", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); }));
        modules.add(ModuleItem.slider("Кол-во частиц", Category.WORLD,
                () -> c.getAmbientParticleCount() / 100.0,
                t -> c.ambientParticleCount = (int) Math.round(t * 100.0),
                () -> c.getAmbientParticleCount() == 0 ? "Выкл" : c.getAmbientParticleCount() + " шт"));
        modules.add(ModuleItem.mode("Форма частиц", Category.WORLD,
                () -> { c.particleStyle = (c.particleStyle + 1) % SnowlessConfig.PARTICLE_STYLE_NAMES.length; c.save(); },
                c::getParticleStyleName));
        modules.add(ModuleItem.colorRow("Цвет частиц", Category.WORLD, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.particleColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.particleColorIndex = idx; c.save(); },
                c::getParticleColorName));
        modules.add(ModuleItem.toggle("Зимнее небо", Category.WORLD,
                () -> c.customSky, v -> { c.customSky = v; c.save(); }));
        modules.add(ModuleItem.toggle("Густой туман", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет тумана", Category.WORLD, SnowlessConfig.FOG_COLORS,
                () -> Math.floorMod(c.fogColorIndex, SnowlessConfig.FOG_COLORS.length),
                idx -> { c.fogColorIndex = idx; c.save(); },
                c::getFogColorName));
        modules.add(ModuleItem.toggle("Буревой свет", Category.WORLD,
                () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));
        modules.add(ModuleItem.mode("Время суток", Category.WORLD,
                () -> { c.timeMode = (c.timeMode + 1) % SnowlessConfig.TIME_MODE_NAMES.length; c.save(); },
                c::getTimeModeName));
        modules.add(ModuleItem.toggle("Хруст снега", Category.WORLD,
                () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));

        // 5. Интерфейс
        modules.add(ModuleItem.toggle("HUD и Target HUD", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
        modules.add(ModuleItem.toggle("Кастом прицел", Category.HUD,
                () -> c.customCrosshair, v -> { c.customCrosshair = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет прицела", Category.HUD, SnowlessConfig.CROSSHAIR_COLORS,
                () -> Math.floorMod(c.crosshairColorIndex, SnowlessConfig.CROSSHAIR_COLORS.length),
                idx -> { c.crosshairColorIndex = idx; c.save(); },
                c::getCrosshairColorName));
        modules.add(ModuleItem.toggle("Кастом инвентарь", Category.HUD,
                () -> c.customInventory, v -> { c.customInventory = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет инвентаря", Category.HUD, SnowlessConfig.INV_COLORS,
                () -> Math.floorMod(c.inventoryColorIndex, SnowlessConfig.INV_COLORS.length),
                idx -> { c.inventoryColorIndex = idx; c.save(); },
                c::getInventoryColorName));

        // 6. Меню
        modules.add(ModuleItem.colorRow("Цвет интерфейса", Category.MENU, SnowlessConfig.UI_ACCENT_COLORS,
                () -> Math.floorMod(c.uiAccentIndex, SnowlessConfig.UI_ACCENT_COLORS.length),
                idx -> { c.uiAccentIndex = idx; c.save(); },
                c::getUiAccentName));
        modules.add(ModuleItem.mode("Формат экрана", Category.MENU,
                () -> { c.aspect43 = !c.aspect43; c.save(); },
                () -> c.aspect43 ? "4:3" : "16:9"));
        modules.add(ModuleItem.colorRow("Цвет инвентаря", Category.MENU, SnowlessConfig.INV_COLORS,
                () -> Math.floorMod(c.inventoryColorIndex, SnowlessConfig.INV_COLORS.length),
                idx -> { c.inventoryColorIndex = idx; c.save(); },
                c::getInventoryColorName));
        modules.add(ModuleItem.colorRow("Цвет прицела", Category.MENU, SnowlessConfig.CROSSHAIR_COLORS,
                () -> Math.floorMod(c.crosshairColorIndex, SnowlessConfig.CROSSHAIR_COLORS.length),
                idx -> { c.crosshairColorIndex = idx; c.save(); },
                c::getCrosshairColorName));
    }

    private void switchCategory(Category next) {
        if (next == selectedCategory && searchQuery.isEmpty()) return;
        outgoingCategory = searchQuery.isEmpty() ? selectedCategory : null;
        outgoingScrollY = scrollY;
        slideDir = (next.ordinal() >= selectedCategory.ordinal()) ? 1f : -1f;
        selectedCategory = next;
        searchQuery = "";
        targetScrollY = 0f;
        scrollY = 0f;
        tabAnim = 0f;
    }

    private List<ModuleItem> getModulesFor(Category cat, String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<ModuleItem> list = new ArrayList<>();
        for (ModuleItem m : modules) {
            if (!q.isEmpty()) {
                if (m.name.toLowerCase(Locale.ROOT).contains(q)) list.add(m);
            } else if (m.category == cat) {
                list.add(m);
            }
        }
        return list;
    }

    private int countActiveIn(Category cat) {
        int n = 0;
        for (ModuleItem m : modules) {
            if (m.category == cat && m.type == ItemType.TOGGLE && m.boolGetter.getAsBoolean()) n++;
        }
        return n;
    }

    private float computeColumnHeight(List<ModuleItem> items, int colIndex, float gap) {
        float h = 0f;
        for (int i = colIndex; i < items.size(); i += 2) {
            if (h > 0f) h += gap;
            h += items.get(i).getHeight();
        }
        return h;
    }

    private void requestClose() {
        closing = true;
        draggingSlider = null;
        searchFocused = false;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastFrameNanos) / 1_000_000_000f));
        lastFrameNanos = now;

        if (closing) {
            openAnim = Math.max(0f, openAnim - dt * 9.5f);
            if (openAnim <= 0.01f) {
                super.close();
                return;
            }
        } else {
            openAnim = Math.min(1f, openAnim + dt * 7.5f);
        }

        float ease = GlassUi.easeOutCubic(openAnim);
        float scale = 0.94f + 0.06f * ease;

        if (tabAnim < 1f) {
            tabAnim = Math.min(1f, tabAnim + dt * 5.2f);
            if (tabAnim >= 1f) outgoingCategory = null;
        }
        float tabEase = GlassUi.easeOutCubic(tabAnim);

        sidebarPillIndex = GlassUi.smooth(sidebarPillIndex, selectedCategory.ordinal(), 18f, dt);
        searchFocusAnim = GlassUi.smooth(searchFocusAnim, searchFocused ? 1f : 0f, 15f, dt);

        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;
        int accentBright = GlassUi.brighten(accent, 0.30f);
        int accentDark = GlassUi.darken(accent, 0.65f);

        context.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x4605070B, ease));

        // Увеличенный размер окна под просторный каталог косметики и визуалов
        float panelW = Math.min(468f, this.width - 16f);
        float panelH = Math.min(286f, this.height - 16f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 108f;
        float headerH = 30f;
        float contentX = px + sideW + 10f;
        float contentW = panelW - sideW - 22f;
        float cardsStartY = py + headerH + 8f;
        float viewportH = panelH - headerH - 16f;

        float searchW = 108f;
        float searchH = 18f;
        float searchX = px + panelW - searchW - 10f;
        float searchY = py + 6f;

        List<ModuleItem> visible = getModulesFor(selectedCategory, searchQuery);
        float gap = 6f;
        float colW = (contentW - gap) * 0.5f;

        float maxColH = Math.max(computeColumnHeight(visible, 0, gap), computeColumnHeight(visible, 1, gap));
        float maxScroll = Math.max(0f, maxColH + 8f - viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        float prevScroll = scrollY;
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);

        boolean scrolling = Math.abs(scrollY - prevScroll) > 0.05f;
        boolean hoverContent = isInside(mouseX, mouseY, contentX - 4f, cardsStartY - 2f, contentW + 14f, viewportH + 4f);
        float targetBarAlpha = (maxScroll > 1f) ? (scrolling ? 0.95f : (hoverContent ? 0.55f : 0.22f)) : 0f;
        scrollBarAlpha = GlassUi.smooth(scrollBarAlpha, targetBarAlpha, 10f, dt);

        context.getMatrices().push();
        context.getMatrices().translate(px + panelW * 0.5f, py + panelH * 0.5f, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-(px + panelW * 0.5f), -(py + panelH * 0.5f), 0f);

        GlassUi.drawSoftShadow(context, px, py, panelW, panelH, 12f, 10f, GlassUi.applyAlpha(0x78000000, ease));
        GlassUi.drawRoundedGradient(context, px, py, panelW, panelH, 11f,
                GlassUi.applyAlpha(0xDB0E1117, ease),
                GlassUi.applyAlpha(0xE8080A0F, ease));

        GlassUi.drawGlowCircle(context, px + 34f, py + 18f, 52f, GlassUi.applyAlpha(0x18000000 | accent, ease));

        GlassUi.drawRoundedGradient(context, px + 5f, py + 5f, sideW - 5f, panelH - 10f, 8f,
                GlassUi.applyAlpha(0x78131722, ease),
                GlassUi.applyAlpha(0x780C0F16, ease));
        GlassUi.drawRoundedOutline(context, px + 5f, py + 5f, sideW - 5f, panelH - 10f, 8f, 0.7f,
                GlassUi.applyAlpha(0x14FFFFFF, ease));

        GlassUi.drawRoundedOutline(context, px, py, panelW, panelH, 11f, 0.95f,
                GlassUi.applyAlpha(0x2AFFFFFF, ease));
        GlassUi.drawTopHighlight(context, px, py, panelW, 11f, GlassUi.applyAlpha(0x36FFFFFF, ease));

        GlassUi.drawRoundedHorizontalGradient(context, contentX, py + headerH, contentW + 6f, 0.8f, 0f,
                GlassUi.applyAlpha(0x28FFFFFF, ease), GlassUi.applyAlpha(0x06FFFFFF, ease));

        GlassUi.drawGlowCircle(context, px + 18f, py + 17.5f, 9f, GlassUi.applyAlpha(0x46000000 | accent, ease));
        GlassUi.drawCircle(context, px + 18f, py + 17.5f, 3.2f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        GlassUi.drawText(context, this.textRenderer, "Snowless", px + 26f, py + 13.5f,
                GlassUi.applyAlpha(0xFFF5F8FF, ease), 0.92f);

        float catStartY = py + 37f;
        float catStep = 25f;
        float catH = 21.5f;

        if (searchQuery.isEmpty()) {
            float pillY = catStartY + sidebarPillIndex * catStep;
            GlassUi.drawRoundedHorizontalGradient(context, px + 9f, pillY, sideW - 13f, catH, 6f,
                    GlassUi.applyAlpha(0x36000000 | accent, ease),
                    GlassUi.applyAlpha(0x12000000 | accent, ease));
            GlassUi.drawRoundedOutline(context, px + 9f, pillY, sideW - 13f, catH, 6f, 0.75f,
                    GlassUi.applyAlpha(0x48000000 | accent, ease));
            GlassUi.drawGlowCircle(context, px + 11f, pillY + catH * 0.5f, 9f,
                    GlassUi.applyAlpha(0x42000000 | accent, ease));
            GlassUi.drawRoundedRect(context, px + 9.5f, pillY + 4.5f, 2.2f, catH - 9f, 1.1f,
                    GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        }

        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            Category cat = cats[i];
            float cy = catStartY + i * catStep;
            boolean active = (cat == selectedCategory && searchQuery.isEmpty());
            boolean hovered = !closing && isInside(mouseX, mouseY, px + 9f, cy, sideW - 13f, catH);
            catHover[i] = GlassUi.smooth(catHover[i], hovered && !active ? 1f : 0f, 15f, dt);

            if (catHover[i] > 0.01f) {
                GlassUi.drawRoundedRect(context, px + 9f, cy, sideW - 13f, catH, 6f,
                        GlassUi.applyAlpha(0x16FFFFFF, ease * catHover[i]));
            }

            float activeFactor = active ? 1f : catHover[i] * 0.45f;
            int iconCol = GlassUi.lerpColor(0xFF778196, 0xFF000000 | accentBright, active ? 1f : catHover[i] * 0.35f);
            int textCol = GlassUi.lerpColor(0xFF9BA5B8, 0xFFF7FAFF, activeFactor);

            drawCategoryIcon(context, cat, px + 20f, cy + catH * 0.5f, GlassUi.applyAlpha(iconCol, ease));
            GlassUi.drawText(context, this.textRenderer, cat.title, px + 29f, cy + 7.0f,
                    GlassUi.applyAlpha(textCol, ease), 0.77f);

            int activeCnt = countActiveIn(cat);
            if (activeCnt > 0) {
                String badge = String.valueOf(activeCnt);
                float bw = GlassUi.getTextWidth(this.textRenderer, badge, 0.64f);
                GlassUi.drawText(context, this.textRenderer, badge, px + sideW - bw - 8f, cy + 7.6f,
                        GlassUi.applyAlpha(active ? (0xEE000000 | accentBright) : 0xFF636D82, ease), 0.64f);
            }
        }

        float footY = py + panelH - 31f;
        GlassUi.drawRoundedGradient(context, px + 9f, footY, sideW - 13f, 22f, 6.5f,
                GlassUi.applyAlpha(0x88171B26, ease),
                GlassUi.applyAlpha(0x8810131C, ease));
        GlassUi.drawRoundedOutline(context, px + 9f, footY, sideW - 13f, 22f, 6.5f, 0.7f,
                GlassUi.applyAlpha(0x1CFFFFFF, ease));
        GlassUi.drawGlowCircle(context, px + 18.5f, footY + 11f, 7f, GlassUi.applyAlpha(0x40000000 | accent, ease));
        GlassUi.drawCircle(context, px + 18.5f, footY + 11f, 2.8f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));

        MinecraftClient mc = MinecraftClient.getInstance();
        String nick = (mc != null && mc.getSession() != null) ? mc.getSession().getUsername() : "Player";
        if (nick.length() > 10) nick = nick.substring(0, 10);
        GlassUi.drawText(context, this.textRenderer, nick, px + 26f, footY + 4.2f,
                GlassUi.applyAlpha(0xFFE6ECF7, ease), 0.72f);
        GlassUi.drawText(context, this.textRenderer, "1.21.4 visual", px + 26f, footY + 13.0f,
                GlassUi.applyAlpha(0xFF6F798E, ease), 0.58f);

        String headerTitle = searchQuery.isEmpty() ? selectedCategory.title : "Поиск";
        GlassUi.drawText(context, this.textRenderer, headerTitle, contentX + 1f, py + 11f,
                GlassUi.applyAlpha(0xFFF3F6FC, ease), 0.90f);
        String subCount = visible.size() + " шт";
        float htW = GlassUi.getTextWidth(this.textRenderer, headerTitle, 0.90f);
        GlassUi.drawText(context, this.textRenderer, subCount, contentX + htW + 7f, py + 13f,
                GlassUi.applyAlpha(0xFF6F7A90, ease), 0.68f);

        int searchBg = GlassUi.lerpColor(0x8A141720, 0xB81B202D, searchFocusAnim);
        int searchBorder = GlassUi.lerpColor(0x20FFFFFF, 0x99000000 | accent, searchFocusAnim);
        GlassUi.drawRoundedRect(context, searchX, searchY, searchW, searchH, 5.5f, GlassUi.applyAlpha(searchBg, ease));
        GlassUi.drawRoundedOutline(context, searchX, searchY, searchW, searchH, 5.5f, 0.8f, GlassUi.applyAlpha(searchBorder, ease));

        int magCol = GlassUi.lerpColor(0xFF7B859A, 0xFF000000 | accentBright, searchFocusAnim);
        GlassUi.drawRing(context, searchX + 8.5f, searchY + 8.3f, 2.7f, 0.85f, GlassUi.applyAlpha(magCol, ease));
        GlassUi.drawLine(context, searchX + 10.4f, searchY + 10.2f, searchX + 12.4f, searchY + 12.2f, 0.95f, GlassUi.applyAlpha(magCol, ease));

        boolean blink = searchFocused && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String searchText = searchQuery.isEmpty() && !searchFocused ? "Поиск..." : searchQuery + (blink ? "|" : "");
        GlassUi.drawText(context, this.textRenderer, searchText, searchX + 16f, searchY + 5.5f,
                GlassUi.applyAlpha(searchQuery.isEmpty() && !searchFocused ? 0xFF707A8E : 0xFFF0F4FC, ease), 0.72f);

        context.getMatrices().pop();

        boolean inViewport = !closing && isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f);
        context.enableScissor(
                (int) (contentX - 4f),
                (int) (cardsStartY - 3f),
                (int) (px + panelW - 5f),
                (int) (py + panelH - 6f)
        );

        if (outgoingCategory != null && tabAnim < 0.99f) {
            float outAlpha = ease * (1f - tabEase);
            float outShiftY = -slideDir * 10f * tabEase;
            List<ModuleItem> outItems = getModulesFor(outgoingCategory, "");
            renderModuleGrid(context, outItems, contentX, cardsStartY + outShiftY - outgoingScrollY,
                    cardsStartY, py + panelH, colW, gap, mouseX, mouseY, false, outAlpha, dt, accent, accentBright, accentDark, false);
        }

        float inAlpha = ease * tabEase;
        float inShiftY = slideDir * 12f * (1f - tabEase);
        renderModuleGrid(context, visible, contentX, cardsStartY + inShiftY - scrollY,
                cardsStartY, py + panelH, colW, gap, mouseX, mouseY, inViewport, inAlpha, dt, accent, accentBright, accentDark, true);

        if (visible.isEmpty() && !searchQuery.isEmpty()) {
            String empty = "Ничего не найдено";
            float ew = GlassUi.getTextWidth(this.textRenderer, empty, 0.80f);
            GlassUi.drawText(context, this.textRenderer, empty,
                    contentX + (contentW - ew) * 0.5f, cardsStartY + viewportH * 0.42f,
                    GlassUi.applyAlpha(0xFF757F94, inAlpha), 0.80f);
        }

        context.disableScissor();

        if (scrollBarAlpha > 0.01f && maxScroll > 1f) {
            float sbX = px + panelW - 8.5f;
            float sbW = 2.4f;
            float thumbRatio = Math.max(0.18f, viewportH / (viewportH + maxScroll));
            float thumbH = Math.max(20f, viewportH * thumbRatio);
            float thumbY = cardsStartY + (scrollY / maxScroll) * (viewportH - thumbH);

            GlassUi.drawRoundedRect(context, sbX, cardsStartY, sbW, viewportH, 1.2f,
                    GlassUi.applyAlpha(0x18FFFFFF, ease * scrollBarAlpha));
            GlassUi.drawRoundedGradient(context, sbX, thumbY, sbW, thumbH, 1.2f,
                    GlassUi.applyAlpha(0xCC000000 | accentBright, ease * scrollBarAlpha),
                    GlassUi.applyAlpha(0xAA000000 | accent, ease * scrollBarAlpha));
        }
    }

    private void renderModuleGrid(DrawContext context, List<ModuleItem> items,
                                  float contentX, float startY, float clipTop, float clipBottom,
                                  float colW, float gap, int mouseX, int mouseY,
                                  boolean interactive, float alpha, float dt,
                                  int accent, int accentBright, int accentDark, boolean updateLayout) {
        if (alpha <= 0.015f) return;
        float[] colY = { startY, startY };

        for (int i = 0; i < items.size(); i++) {
            ModuleItem m = items.get(i);
            int col = i % 2;
            float cx = contentX + col * (colW + gap);
            float cy = colY[col];
            float ch = m.getHeight();
            colY[col] += ch + gap;

            if (updateLayout) {
                m.lastX = cx;
                m.lastW = colW;
            }
            if (cy + ch < clipTop - 6f || cy > clipBottom + 4f) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            boolean dragging = (draggingSlider == m);
            boolean hovered = interactive && (dragging || isInside(mouseX, mouseY, cx, cy, colW, ch));

            m.toggleAnim = GlassUi.smooth(m.toggleAnim, enabled ? 1f : 0f, 15f, dt);
            m.hoverAnim = GlassUi.smooth(m.hoverAnim, hovered ? 1f : 0f, 14f, dt);
            m.activeAnim = GlassUi.smooth(m.activeAnim, dragging ? 1f : (hovered ? 0.55f : 0f), 16f, dt);
            m.clickPulse = GlassUi.smooth(m.clickPulse, 0f, 10f, dt);

            int bgTop = GlassUi.lerpColor(0xA6151923, 0xCC1C2230, m.hoverAnim);
            int bgBot = GlassUi.lerpColor(0xAE10131B, 0xD2151924, m.hoverAnim);
            if (m.type == ItemType.TOGGLE && m.toggleAnim > 0.01f) {
                bgTop = GlassUi.lerpColor(bgTop, 0xB8000000 | GlassUi.lerpColor(0x171B26, accentDark, 0.22f), m.toggleAnim);
            }

            int borderCol;
            if (m.type == ItemType.TOGGLE) {
                int baseBorder = GlassUi.lerpColor(0x1BFFFFFF, 0x38FFFFFF, m.hoverAnim);
                borderCol = GlassUi.lerpColor(baseBorder, 0x66000000 | accent, m.toggleAnim);
            } else {
                borderCol = GlassUi.lerpColor(0x1CFFFFFF, 0x5C000000 | accent, Math.max(m.activeAnim, m.clickPulse));
            }

            GlassUi.drawRoundedGradient(context, cx, cy, colW, ch, 7f,
                    GlassUi.applyAlpha(bgTop, alpha),
                    GlassUi.applyAlpha(bgBot, alpha));
            GlassUi.drawRoundedOutline(context, cx, cy, colW, ch, 7f, 0.8f, GlassUi.applyAlpha(borderCol, alpha));
            GlassUi.drawTopHighlight(context, cx, cy, colW, 7f,
                    GlassUi.applyAlpha(GlassUi.lerpColor(0x16FFFFFF, 0x32FFFFFF, m.hoverAnim), alpha));

            if (m.type == ItemType.TOGGLE && m.toggleAnim > 0.02f) {
                GlassUi.drawRoundedRect(context, cx + 1.2f, cy + 6f, 1.8f, ch - 12f, 0.9f,
                        GlassUi.applyAlpha(0xEE000000 | accentBright, alpha * m.toggleAnim));
            }

            int titleCol = (m.type == ItemType.TOGGLE)
                    ? GlassUi.lerpColor(0xFFA2ACC0, 0xFFF7FAFF, Math.max(m.toggleAnim, m.hoverAnim * 0.6f))
                    : GlassUi.lerpColor(0xFFDCE3F0, 0xFFFFFFFF, m.hoverAnim);
            float titleY = (ch > 30f) ? (cy + 6.5f) : (cy + 9.2f);
            GlassUi.drawText(context, this.textRenderer, m.name, cx + 9f, titleY,
                    GlassUi.applyAlpha(titleCol, alpha), 0.76f);

            if (m.type == ItemType.TOGGLE) {
                float swW = 24f;
                float swH = 12.5f;
                float swX = cx + colW - swW - 8f;
                float swY = cy + (ch - swH) * 0.5f;

                if (m.toggleAnim > 0.05f) {
                    GlassUi.drawGlowCircle(context, swX + swW * 0.55f, swY + swH * 0.5f, 13f,
                            GlassUi.applyAlpha(0x36000000 | accent, alpha * m.toggleAnim));
                }

                int trLeft = GlassUi.lerpColor(0xFF1F2330, 0xFF000000 | accentDark, m.toggleAnim);
                int trRight = GlassUi.lerpColor(0xFF282E3D, 0xFF000000 | accentBright, m.toggleAnim);
                int trBorder = GlassUi.lerpColor(0x2AFFFFFF, 0x7A000000 | accentBright, m.toggleAnim);
                GlassUi.drawRoundedHorizontalGradient(context, swX, swY, swW, swH, swH * 0.5f,
                        GlassUi.applyAlpha(trLeft, alpha), GlassUi.applyAlpha(trRight, alpha));
                GlassUi.drawRoundedOutline(context, swX, swY, swW, swH, swH * 0.5f, 0.75f,
                        GlassUi.applyAlpha(trBorder, alpha));

                float stretch = (float) Math.sin(m.toggleAnim * Math.PI) * 2.2f;
                float knobD = 8.4f + m.hoverAnim * 0.5f;
                float knobW = knobD + stretch;
                float travel = swW - knobW - 4.2f;
                float knobX = swX + 2.1f + travel * m.toggleAnim;
                float knobY = swY + (swH - knobD) * 0.5f;

                GlassUi.drawRoundedRect(context, knobX, knobY + 0.8f, knobW, knobD, knobD * 0.5f,
                        GlassUi.applyAlpha(0x50000000, alpha));
                int knobTop = GlassUi.lerpColor(0xFFD5DDEA, 0xFFFFFFFF, m.toggleAnim);
                int knobBot = GlassUi.lerpColor(0xFFB4BED0, 0xFFE6EEF9, m.toggleAnim);
                GlassUi.drawRoundedGradient(context, knobX, knobY, knobW, knobD, knobD * 0.5f,
                        GlassUi.applyAlpha(knobTop, alpha), GlassUi.applyAlpha(knobBot, alpha));

            } else if (m.type == ItemType.SLIDER) {
                float targetVal = (float) Math.max(0.0, Math.min(1.0, m.sliderGetter.getAsDouble()));
                m.sliderDisplay = GlassUi.smooth(m.sliderDisplay, targetVal, 22f, dt);

                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.66f);
                float badgeW = tw + 9f;
                float badgeH = 12f;
                float badgeX = cx + colW - badgeW - 7f;
                float badgeY = cy + 5.0f;
                int badgeBg = GlassUi.lerpColor(0x881B202C, 0x44000000 | accent, m.activeAnim);
                int badgeBorder = GlassUi.lerpColor(0x20FFFFFF, 0x88000000 | accent, m.activeAnim);
                GlassUi.drawRoundedRect(context, badgeX, badgeY, badgeW, badgeH, 4f, GlassUi.applyAlpha(badgeBg, alpha));
                GlassUi.drawRoundedOutline(context, badgeX, badgeY, badgeW, badgeH, 4f, 0.65f, GlassUi.applyAlpha(badgeBorder, alpha));
                GlassUi.drawText(context, this.textRenderer, val, badgeX + 4.5f, badgeY + 2.8f,
                        GlassUi.applyAlpha(GlassUi.lerpColor(0xFFBFC8DA, 0xFFFFFFFF, m.activeAnim), alpha), 0.66f);

                float trackX = cx + 9f;
                float trackW = colW - 18f;
                float trackY = cy + 25.5f;
                float trackH = 4.6f;
                float t = m.sliderDisplay;

                GlassUi.drawRoundedGradient(context, trackX, trackY, trackW, trackH, trackH * 0.5f,
                        GlassUi.applyAlpha(0xFF12151E, alpha),
                        GlassUi.applyAlpha(0xFF1D2230, alpha));
                GlassUi.drawRoundedOutline(context, trackX, trackY, trackW, trackH, trackH * 0.5f, 0.65f,
                        GlassUi.applyAlpha(0x1EFFFFFF, alpha));

                float fillW = Math.max(trackH, trackW * t);
                if (t > 0.004f) {
                    GlassUi.drawSoftShadow(context, trackX, trackY, fillW, trackH, trackH * 0.5f, 3.2f,
                            GlassUi.applyAlpha(0x46000000 | accent, alpha * (0.65f + 0.35f * m.activeAnim)));
                    GlassUi.drawRoundedHorizontalGradient(context, trackX, trackY, fillW, trackH, trackH * 0.5f,
                            GlassUi.applyAlpha(0xFF000000 | accentDark, alpha),
                            GlassUi.applyAlpha(0xFF000000 | accentBright, alpha));
                    GlassUi.drawRoundedRect(context, trackX + 1.5f, trackY + 0.6f, Math.max(0f, fillW - 3f), 1.3f, 0.65f,
                            GlassUi.applyAlpha(0x48FFFFFF, alpha));
                }

                float knobX = trackX + trackW * t;
                float knobY = trackY + trackH * 0.5f;
                float haloR = 7.5f + m.activeAnim * 3.8f;
                float outerR = 4.7f + m.activeAnim * 0.9f;
                float coreR = 3.1f + m.activeAnim * 0.45f;

                GlassUi.drawGlowCircle(context, knobX, knobY, haloR,
                        GlassUi.applyAlpha(0x52000000 | accent, alpha * (0.45f + 0.55f * m.activeAnim)));
                GlassUi.drawCircle(context, knobX, knobY + 0.9f, outerR, GlassUi.applyAlpha(0x58000000, alpha));
                GlassUi.drawCircle(context, knobX, knobY, outerR, GlassUi.applyAlpha(0xFF000000 | accentBright, alpha));
                GlassUi.drawCircle(context, knobX, knobY, coreR, GlassUi.applyAlpha(0xFFFFFFFF, alpha));

            } else if (m.type == ItemType.COLOR_ROW) {
                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.66f);
                GlassUi.drawText(context, this.textRenderer, val, cx + colW - tw - 8f, cy + 7.0f,
                        GlassUi.applyAlpha(0xFF8F99AF, alpha), 0.66f);

                int count = m.swatchColors.length;
                int selIdx = m.indexGetter.getAsInt();
                m.swatchRingPos = GlassUi.smooth(m.swatchRingPos, selIdx, 18f, dt);

                float startX = cx + 12.5f;
                float spacing = Math.min(15.5f, (colW - 25f) / Math.max(1, count - 1));
                float dotY = cy + 25.5f;

                float ringX = startX + m.swatchRingPos * spacing;
                int selRgb = m.swatchColors[Math.floorMod(selIdx, count)] & 0x00FFFFFF;
                GlassUi.drawGlowCircle(context, ringX, dotY, 8.5f, GlassUi.applyAlpha(0x55000000 | selRgb, alpha));

                for (int s = 0; s < count; s++) {
                    float dx = startX + s * spacing;
                    int rgb = m.swatchColors[s] & 0x00FFFFFF;
                    boolean sel = (s == selIdx);
                    boolean dotHover = interactive && Math.hypot(mouseX - dx, mouseY - dotY) <= 6.5;
                    float rad = sel ? 4.0f : (dotHover ? 4.1f : 3.5f);

                    GlassUi.drawCircle(context, dx, dotY + 0.7f, rad, GlassUi.applyAlpha(0x55000000, alpha));
                    GlassUi.drawCircle(context, dx, dotY, rad, GlassUi.applyAlpha(0xFF000000 | rgb, alpha));
                    GlassUi.drawCircle(context, dx - rad * 0.28f, dotY - rad * 0.28f, rad * 0.26f,
                            GlassUi.applyAlpha(0x55FFFFFF, alpha));
                }

                GlassUi.drawRing(context, ringX, dotY, 6.0f, 1.15f, GlassUi.applyAlpha(0xF5FFFFFF, alpha));

            } else if (m.type == ItemType.MODE) {
                String lbl = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.70f);
                float pillW = Math.max(46f, tw + 18f);
                float pillH = 15.5f;
                float pillX = cx + colW - pillW - 7f;
                float pillY = cy + (ch - pillH) * 0.5f;

                float pulse = Math.max(m.hoverAnim * 0.5f, m.clickPulse);
                int pLeft = GlassUi.lerpColor(0x28000000 | accentDark, 0x55000000 | accent, pulse);
                int pRight = GlassUi.lerpColor(0x36000000 | accent, 0x70000000 | accentBright, pulse);
                int pBorder = GlassUi.lerpColor(0x5E000000 | accent, 0xCC000000 | accentBright, pulse);

                GlassUi.drawRoundedHorizontalGradient(context, pillX, pillY, pillW, pillH, 5f,
                        GlassUi.applyAlpha(pLeft, alpha), GlassUi.applyAlpha(pRight, alpha));
                GlassUi.drawRoundedOutline(context, pillX, pillY, pillW, pillH, 5f, 0.75f, GlassUi.applyAlpha(pBorder, alpha));

                GlassUi.drawText(context, this.textRenderer, lbl, pillX + (pillW - tw) * 0.5f, pillY + 4.4f,
                        GlassUi.applyAlpha(0xFFFFFFFF, alpha), 0.70f);

                if (m.hoverAnim > 0.05f) {
                    int arrCol = GlassUi.applyAlpha(0xCCFFFFFF, alpha * m.hoverAnim);
                    GlassUi.drawText(context, this.textRenderer, "‹", pillX + 3.2f, pillY + 3.8f, arrCol, 0.70f);
                    GlassUi.drawText(context, this.textRenderer, "›", pillX + pillW - 6.2f, pillY + 3.8f, arrCol, 0.70f);
                }

            } else if (m.type == ItemType.PALETTE) {
                int rgbA = m.colorA.getAsInt() & 0x00FFFFFF;
                int rgbB = m.colorB.getAsInt() & 0x00FFFFFF;
                float barW = 36f;
                float barH = 11f;
                float barX = cx + colW - barW - 8f;
                float barY = cy + (ch - barH) * 0.5f;

                GlassUi.drawSoftShadow(context, barX, barY, barW, barH, barH * 0.5f, 2.5f,
                        GlassUi.applyAlpha(0x36000000 | rgbA, alpha * (0.4f + 0.6f * m.hoverAnim)));
                GlassUi.drawRoundedHorizontalGradient(context, barX, barY, barW, barH, barH * 0.5f,
                        GlassUi.applyAlpha(0xFF000000 | rgbA, alpha),
                        GlassUi.applyAlpha(0xFF000000 | rgbB, alpha));
                GlassUi.drawRoundedOutline(context, barX, barY, barW, barH, barH * 0.5f, 0.8f,
                        GlassUi.applyAlpha(GlassUi.lerpColor(0x55FFFFFF, 0xCCFFFFFF, Math.max(m.hoverAnim, m.clickPulse)), alpha));
            }
        }
    }

    private static void drawCategoryIcon(DrawContext context, Category cat, float cx, float cy, int color) {
        switch (cat) {
            case VISUALS -> {
                GlassUi.drawLine(context, cx, cy - 3.6f, cx + 3.6f, cy, 0.9f, color);
                GlassUi.drawLine(context, cx + 3.6f, cy, cx, cy + 3.6f, 0.9f, color);
                GlassUi.drawLine(context, cx, cy + 3.6f, cx - 3.6f, cy, 0.9f, color);
                GlassUi.drawLine(context, cx - 3.6f, cy, cx, cy - 3.6f, 0.9f, color);
                GlassUi.drawCircle(context, cx, cy, 1.3f, color);
            }
            case COSMETICS -> {
                // Корона / крылья косметики
                GlassUi.drawLine(context, cx - 3.6f, cy + 2.4f, cx - 3.0f, cy - 2.2f, 0.9f, color);
                GlassUi.drawLine(context, cx - 3.0f, cy - 2.2f, cx - 0.9f, cy + 0.2f, 0.9f, color);
                GlassUi.drawLine(context, cx - 0.9f, cy + 0.2f, cx, cy - 3.0f, 0.9f, color);
                GlassUi.drawLine(context, cx, cy - 3.0f, cx + 0.9f, cy + 0.2f, 0.9f, color);
                GlassUi.drawLine(context, cx + 0.9f, cy + 0.2f, cx + 3.0f, cy - 2.2f, 0.9f, color);
                GlassUi.drawLine(context, cx + 3.0f, cy - 2.2f, cx + 3.6f, cy + 2.4f, 0.9f, color);
                GlassUi.drawLine(context, cx - 3.6f, cy + 2.4f, cx + 3.6f, cy + 2.4f, 0.9f, color);
            }
            case RENDER -> {
                GlassUi.drawLine(context, cx - 3.4f, cy - 1.6f, cx, cy - 3.4f, 0.9f, color);
                GlassUi.drawLine(context, cx, cy - 3.4f, cx + 3.4f, cy - 1.6f, 0.9f, color);
                GlassUi.drawLine(context, cx - 3.4f, cy - 1.6f, cx, cy + 0.2f, 0.9f, color);
                GlassUi.drawLine(context, cx + 3.4f, cy - 1.6f, cx, cy + 0.2f, 0.9f, color);
                GlassUi.drawLine(context, cx - 3.2f, cy + 1.2f, cx, cy + 3.0f, 0.9f, color);
                GlassUi.drawLine(context, cx + 3.2f, cy + 1.2f, cx, cy + 3.0f, 0.9f, color);
            }
            case WORLD -> {
                GlassUi.drawRing(context, cx, cy, 3.4f, 0.9f, color);
                GlassUi.drawLine(context, cx - 3.2f, cy, cx + 3.2f, cy, 0.75f, color);
                GlassUi.drawLine(context, cx, cy - 3.2f, cx, cy + 3.2f, 0.75f, color);
            }
            case HUD -> {
                GlassUi.drawRoundedOutline(context, cx - 3.6f, cy - 3.0f, 7.2f, 6.0f, 1.6f, 0.85f, color);
                GlassUi.drawLine(context, cx - 2.2f, cy - 1.0f, cx + 2.2f, cy - 1.0f, 0.8f, color);
                GlassUi.drawLine(context, cx - 2.2f, cy + 1.1f, cx + 0.6f, cy + 1.1f, 0.8f, color);
            }
            case MENU -> {
                GlassUi.drawLine(context, cx - 3.5f, cy - 1.8f, cx + 3.5f, cy - 1.8f, 0.85f, color);
                GlassUi.drawCircle(context, cx - 1.2f, cy - 1.8f, 1.35f, color);
                GlassUi.drawLine(context, cx - 3.5f, cy + 1.8f, cx + 3.5f, cy + 1.8f, 0.85f, color);
                GlassUi.drawCircle(context, cx + 1.3f, cy + 1.8f, 1.35f, color);
            }
        }
    }

    private void updateSliderFromMouse(ModuleItem slider, double mouseX) {
        float trackX = slider.lastX + 9f;
        float trackW = Math.max(1f, slider.lastW - 18f);
        double t = Math.max(0.0, Math.min(1.0, (mouseX - trackX) / trackW));
        slider.sliderSetter.accept(t);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (closing) return true;
        targetScrollY -= (float) (verticalAmount * 26.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return true;
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float panelW = Math.min(468f, this.width - 16f);
        float panelH = Math.min(286f, this.height - 16f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 108f;
        float headerH = 30f;
        float contentX = px + sideW + 10f;
        float contentW = panelW - sideW - 22f;
        float cardsStartY = py + headerH + 8f;
        float viewportH = panelH - headerH - 16f;

        float searchW = 108f, searchH = 18f;
        float searchX = px + panelW - searchW - 10f;
        float searchY = py + 6f;

        if (isInside(mouseX, mouseY, searchX, searchY, searchW, searchH)) {
            searchFocused = true;
            return true;
        } else {
            searchFocused = false;
        }

        float catStartY = py + 37f;
        float catStep = 25f;
        float catH = 21.5f;
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            float cy = catStartY + i * catStep;
            if (isInside(mouseX, mouseY, px + 9f, cy, sideW - 13f, catH)) {
                switchCategory(cats[i]);
                return true;
            }
        }

        if (!isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        List<ModuleItem> visible = getModulesFor(selectedCategory, searchQuery);
        float gap = 6f;
        float colW = (contentW - gap) * 0.5f;
        float[] colY = { cardsStartY - scrollY, cardsStartY - scrollY };

        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            float cx = contentX + col * (colW + gap);
            float cy = colY[col];
            float ch = m.getHeight();
            colY[col] += ch + gap;

            if (isInside(mouseX, mouseY, cx, cy, colW, ch)) {
                m.clickPulse = 1f;
                if (m.type == ItemType.TOGGLE) {
                    m.boolSetter.accept(!m.boolGetter.getAsBoolean());
                } else if (m.type == ItemType.SLIDER) {
                    m.lastX = cx;
                    m.lastW = colW;
                    draggingSlider = m;
                    updateSliderFromMouse(m, mouseX);
                } else if (m.type == ItemType.COLOR_ROW) {
                    int count = m.swatchColors.length;
                    float startX = cx + 12.5f;
                    float spacing = Math.min(15.5f, (colW - 25f) / Math.max(1, count - 1));
                    float dotY = cy + 25.5f;
                    boolean hitDot = false;
                    for (int s = 0; s < count; s++) {
                        float dx = startX + s * spacing;
                        if (Math.hypot(mouseX - dx, mouseY - dotY) <= 7.5) {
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
        if (searchFocused && !Character.isISOControl(chr) && searchQuery.length() < 16) {
            searchQuery += chr;
            targetScrollY = 0f;
            scrollY = 0f;
            tabAnim = 0.35f;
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
                tabAnim = 0.45f;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                searchFocused = false;
                if (!searchQuery.isEmpty()) {
                    searchQuery = "";
                    tabAnim = 0.25f;
                    return true;
                }
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER) {
                searchFocused = false;
                return true;
            }
            if (keyCode != GLFW.GLFW_KEY_RIGHT_SHIFT) return true;
        }

        if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT || keyCode == GLFW.GLFW_KEY_ESCAPE) {
            requestClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}