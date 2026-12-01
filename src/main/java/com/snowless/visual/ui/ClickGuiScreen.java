package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.KillEffectRenderer;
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

    public static int activeCosmeticTab = 0;

    private enum Category {
        VISUALS("Визуалы"),
        COSMETICS("Косметика"),
        OPTIMIZATION("Оптимизация"),
        RENDER("Рендер"),
        WORLD("Мир"),
        HUD("Интерфейс"),
        MENU("Меню");

        final String title;
        Category(String title) { this.title = title; }
    }

    private enum ItemType { TOGGLE, COLOR, PALETTE, MODE, SLIDER, PRESET }

    private static class ModuleItem {
        final String name;
        final Category category;
        final ItemType type;

        BooleanSupplier boolGetter;
        Consumer<Boolean> boolSetter;
        Runnable onCycle;
        Runnable onHover;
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
        float lastX, lastW;

        static ModuleItem toggle(String name, Category cat, BooleanSupplier g, Consumer<Boolean> s) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.TOGGLE);
            m.boolGetter = g;
            m.boolSetter = s;
            m.toggleAnim = g.getAsBoolean() ? 1f : 0f;
            return m;
        }

        static ModuleItem color(String name, Category cat, int[] swatches,
                                IntSupplier idxGet, IntConsumer idxSet, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.COLOR);
            m.swatchColors = swatches;
            m.indexGetter = idxGet;
            m.indexSetter = idxSet;
            m.valueLabel = label;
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

        static ModuleItem preset(String name, Category cat, Runnable onCycle, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.PRESET);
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

        ModuleItem withHoverPreview(Runnable r) {
            this.onHover = r;
            return this;
        }

        private ModuleItem(String name, Category category, ItemType type) {
            this.name = name;
            this.category = category;
            this.type = type;
        }
    }

    private static final String[] COSMETIC_TAB_NAMES = {"Крылья", "Шляпы", "Плащи", "Мечи", "Яблоки"};
    private static final float CARD_H = 26.5f;

    private final List<ModuleItem> modules = new ArrayList<>();
    private final float[] catHover = new float[Category.values().length];

    private Category selectedCategory = Category.VISUALS;
    private Category outgoingCategory = null;
    private float outgoingScrollY = 0f;
    private float tabAnim = 1f;
    private float slideDir = 1f;
    private float sidebarPillIndex = 0f;
    private float cosmeticTabAnim = 0f;
    private float cosmeticColorRing = 0f;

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

        // 1. Визуалы и PvP
        modules.add(ModuleItem.toggle("Авто-тотем (R)", Category.VISUALS,
                () -> c.autoTotem, v -> { c.autoTotem = v; c.save(); }));
        modules.add(ModuleItem.slider("Порог авто-тотема", Category.VISUALS,
                () -> (c.getAutoTotemHealth() - 2.0f) / 14.0f,
                t -> c.autoTotemHealth = 2.0f + (float) t * 14.0f,
                () -> Math.round(c.getAutoTotemHealth()) + " HP"));
        modules.add(ModuleItem.toggle("Тотем при падении", Category.VISUALS,
                () -> c.autoTotemOnFall, v -> { c.autoTotemOnFall = v; c.save(); }));

        modules.add(ModuleItem.toggle("Target ESP", Category.VISUALS,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(ModuleItem.mode("Вид Target ESP", Category.VISUALS,
                () -> { c.targetEspStyle = (c.targetEspStyle + 1) % SnowlessConfig.TARGET_ESP_STYLE_NAMES.length; c.save(); },
                c::getTargetEspStyleName));
        modules.add(ModuleItem.color("Цвет Target ESP", Category.VISUALS, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.targetEspColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.targetEspColorIndex = idx; c.save(); },
                c::getTargetEspColorName));

        modules.add(ModuleItem.toggle("Эффект убийства", Category.VISUALS,
                () -> c.killEffect, v -> { c.killEffect = v; c.save(); if (v) KillEffectRenderer.triggerPreview(true); })
                .withHoverPreview(() -> { if (c.killEffect) KillEffectRenderer.triggerPreview(false); }));
        modules.add(ModuleItem.mode("Стиль убийства", Category.VISUALS,
                () -> { c.killEffectStyle = (c.killEffectStyle + 1) % SnowlessConfig.KILL_EFFECT_STYLE_NAMES.length; c.save(); KillEffectRenderer.triggerPreview(true); },
                c::getKillEffectStyleName)
                .withHoverPreview(() -> { if (c.killEffect) KillEffectRenderer.triggerPreview(false); }));

        modules.add(ModuleItem.toggle("Волна прыжка", Category.VISUALS,
                () -> c.landingWave, v -> { c.landingWave = v; c.save(); }));
        modules.add(ModuleItem.slider("Дальность волны", Category.VISUALS,
                () -> (c.getLandingWaveRadius() - 1.0f) / 5.0f,
                t -> c.landingWaveRadius = 1.0f + (float) t * 5.0f,
                () -> String.format(Locale.US, "%.1fм", c.getLandingWaveRadius())));
        modules.add(ModuleItem.slider("Яркость волны", Category.VISUALS,
                () -> (c.getLandingWaveOpacity() - 0.15f) / 0.85f,
                t -> c.landingWaveOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getLandingWaveOpacity() * 100f) + "%"));
        modules.add(ModuleItem.color("Цвет волны", Category.VISUALS, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.landingWaveColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.landingWaveColorIndex = idx; c.save(); },
                c::getLandingWaveColorName));

        modules.add(ModuleItem.toggle("Тропа из спины", Category.VISUALS,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет тропы", Category.VISUALS, SnowlessConfig.TRAIL_COLORS,
                () -> Math.floorMod(c.trailColorIndex, SnowlessConfig.TRAIL_COLORS.length),
                idx -> { c.trailColorIndex = idx; c.save(); },
                c::getTrailColorName));

        modules.add(ModuleItem.toggle("Траектория перла", Category.VISUALS,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("След чужих перлов", Category.VISUALS,
                () -> c.pearlTrails, v -> { c.pearlTrails = v; c.save(); }));
        modules.add(ModuleItem.slider("Гемы при ударе", Category.VISUALS,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? "Выкл" : c.getHitCrystalCount() + " шт"));
        modules.add(ModuleItem.toggle("Осмотр камеры (V)", Category.VISUALS,
                () -> c.inspectCamera, v -> { c.inspectCamera = v; c.save(); }));
        modules.add(ModuleItem.toggle("Автобег", Category.VISUALS,
                () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // 2. Оптимизация и FPS
        modules.add(ModuleItem.preset("Шаблон графики", Category.OPTIMIZATION,
                () -> c.applyOptimizationPreset((c.optPreset + 1) % SnowlessConfig.OPT_PRESET_NAMES.length),
                c::getOptPresetName));
        modules.add(ModuleItem.toggle("Обрезка за туманом", Category.OPTIMIZATION,
                () -> c.fogCulling, v -> { c.fogCulling = v; c.save(); }));
        modules.add(ModuleItem.slider("Старт тумана", Category.OPTIMIZATION,
                () -> (c.fogStartPct - 0.05f) / 0.80f,
                t -> { c.fogStartPct = 0.05f + (float) t * 0.80f; if (c.fogEndPct < c.fogStartPct + 0.12f) c.fogEndPct = Math.min(1.0f, c.fogStartPct + 0.12f); },
                () -> Math.round(c.fogStartPct * 100f) + "%"));
        modules.add(ModuleItem.slider("Конец тумана", Category.OPTIMIZATION,
                () -> (c.fogEndPct - 0.30f) / 0.70f,
                t -> c.fogEndPct = 0.30f + (float) t * 0.70f,
                () -> Math.round(c.fogEndPct * 100f) + "%"));
        modules.add(ModuleItem.toggle("Не рисовать за спиной", Category.OPTIMIZATION,
                () -> c.frustumCulling, v -> { c.frustumCulling = v; c.save(); }));
        modules.add(ModuleItem.toggle("Не рисовать за стеной", Category.OPTIMIZATION,
                () -> c.occlusionCulling, v -> { c.occlusionCulling = v; c.save(); }));
        modules.add(ModuleItem.slider("Дальность сущностей", Category.OPTIMIZATION,
                () -> (c.entityDistancePct - 0.25f) / 0.75f,
                t -> { c.entityDistancePct = 0.25f + (float) t * 0.75f; c.syncMinecraftVideoOptions(); },
                () -> Math.round(c.entityDistancePct * 100f) + "%"));
        modules.add(ModuleItem.mode("Качество 3D-форм", Category.OPTIMIZATION,
                () -> { c.visualQuality = (c.visualQuality + 1) % SnowlessConfig.VISUAL_QUALITY_NAMES.length; c.save(); },
                c::getVisualQualityName));
        modules.add(ModuleItem.mode("Частицы игры", Category.OPTIMIZATION,
                () -> { c.vanillaParticlesMode = (c.vanillaParticlesMode + 1) % SnowlessConfig.VANILLA_PARTICLES_NAMES.length; c.syncMinecraftVideoOptions(); c.save(); },
                c::getVanillaParticlesName));
        modules.add(ModuleItem.toggle("Тени под игроками", Category.OPTIMIZATION,
                () -> c.entityShadows, v -> { c.entityShadows = v; c.syncMinecraftVideoOptions(); c.save(); }));
        modules.add(ModuleItem.toggle("Облака Minecraft", Category.OPTIMIZATION,
                () -> c.vanillaClouds, v -> { c.vanillaClouds = v; c.syncMinecraftVideoOptions(); c.save(); }));
        modules.add(ModuleItem.slider("Сглаживание биомов", Category.OPTIMIZATION,
                () -> c.biomeBlend / 4.0,
                t -> { c.biomeBlend = (int) Math.round(t * 4.0); c.syncMinecraftVideoOptions(); },
                () -> c.biomeBlend == 0 ? "Выкл" : c.biomeBlend + "x"));

        // 3. Рендер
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
        modules.add(ModuleItem.toggle("Подсветка блока", Category.RENDER,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); }));
        modules.add(ModuleItem.palette("Палитра блока", Category.RENDER,
                () -> { c.blockPaletteIndex = (c.blockPaletteIndex + 1) % SnowlessConfig.PALETTE_NAMES.length; c.save(); },
                c::getPaletteName, c::getPaletteStart, c::getPaletteEnd));
        modules.add(ModuleItem.toggle("Цвет при ударе", Category.RENDER,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); }));
        modules.add(ModuleItem.color("Оттенок удара", Category.RENDER, SnowlessConfig.HIT_COLORS,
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
        modules.add(ModuleItem.color("Цвет частиц", Category.WORLD, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.particleColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.particleColorIndex = idx; c.save(); },
                c::getParticleColorName));
        modules.add(ModuleItem.toggle("Зимнее небо", Category.WORLD,
                () -> c.customSky, v -> { c.customSky = v; c.save(); }));
        modules.add(ModuleItem.toggle("Густой туман", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет тумана", Category.WORLD, SnowlessConfig.FOG_COLORS,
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
        modules.add(ModuleItem.color("Цвет прицела", Category.HUD, SnowlessConfig.CROSSHAIR_COLORS,
                () -> Math.floorMod(c.crosshairColorIndex, SnowlessConfig.CROSSHAIR_COLORS.length),
                idx -> { c.crosshairColorIndex = idx; c.save(); },
                c::getCrosshairColorName));
        modules.add(ModuleItem.toggle("Кастом инвентарь", Category.HUD,
                () -> c.customInventory, v -> { c.customInventory = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет инвентаря", Category.HUD, SnowlessConfig.INV_COLORS,
                () -> Math.floorMod(c.inventoryColorIndex, SnowlessConfig.INV_COLORS.length),
                idx -> { c.inventoryColorIndex = idx; c.save(); },
                c::getInventoryColorName));

        // 6. Меню
        modules.add(ModuleItem.color("Цвет интерфейса", Category.MENU, SnowlessConfig.UI_ACCENT_COLORS,
                () -> Math.floorMod(c.uiAccentIndex, SnowlessConfig.UI_ACCENT_COLORS.length),
                idx -> { c.uiAccentIndex = idx; c.save(); },
                c::getUiAccentName));
        modules.add(ModuleItem.toggle("Камера к игроку", Category.MENU,
                () -> c.menuCameraTurn, v -> { c.menuCameraTurn = v; c.save(); }));
        modules.add(ModuleItem.mode("Формат экрана", Category.MENU,
                () -> { c.aspect43 = !c.aspect43; c.save(); },
                () -> c.aspect43 ? "4:3" : "16:9"));
        modules.add(ModuleItem.color("Цвет инвентаря", Category.MENU, SnowlessConfig.INV_COLORS,
                () -> Math.floorMod(c.inventoryColorIndex, SnowlessConfig.INV_COLORS.length),
                idx -> { c.inventoryColorIndex = idx; c.save(); },
                c::getInventoryColorName));
        modules.add(ModuleItem.color("Цвет прицела", Category.MENU, SnowlessConfig.CROSSHAIR_COLORS,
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
            openAnim = Math.max(0f, openAnim - dt * 10.0f);
            if (openAnim <= 0.01f) {
                super.close();
                return;
            }
        } else {
            openAnim = Math.min(1f, openAnim + dt * 7.5f);
        }

        float ease = GlassUi.easeOutCubic(openAnim);
        float scale = 0.95f + 0.05f * ease;

        if (tabAnim < 1f) {
            tabAnim = Math.min(1f, tabAnim + dt * 6.0f);
            if (tabAnim >= 1f) outgoingCategory = null;
        }
        float tabEase = GlassUi.easeOutCubic(tabAnim);

        sidebarPillIndex = GlassUi.smooth(sidebarPillIndex, selectedCategory.ordinal(), 18f, dt);
        cosmeticTabAnim = GlassUi.smooth(cosmeticTabAnim, activeCosmeticTab, 18f, dt);
        searchFocusAnim = GlassUi.smooth(searchFocusAnim, searchFocused ? 1f : 0f, 15f, dt);

        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;
        int accentBright = GlassUi.brighten(accent, 0.32f);
        int accentDark = GlassUi.darken(accent, 0.62f);

        float panelW = Math.min(402f, this.width * 0.64f);
        float panelH = Math.min(248f, this.height - 22f);
        float px = SnowlessClient.CONFIG.menuCameraTurn
                ? Math.max(14f, this.width * 0.045f)
                : (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 94f;
        float headerH = 29f;
        float contentX = px + sideW + 10f;
        float contentW = panelW - sideW - 20f;
        float cardsStartY = py + headerH + 7f;
        float viewportH = panelH - headerH - 14f;

        float searchW = 92f;
        float searchH = 17f;
        float searchX = px + panelW - searchW - 10f;
        float searchY = py + 6f;

        boolean isCosmeticsView = (selectedCategory == Category.COSMETICS && searchQuery.isEmpty());
        List<ModuleItem> visible = isCosmeticsView ? List.of() : getModulesFor(selectedCategory, searchQuery);
        float gap = 6f;
        float colW = (contentW - gap) * 0.5f;

        int rows = (visible.size() + 1) / 2;
        float totalGridH = rows * CARD_H + Math.max(0, rows - 1) * gap + 6f;
        float maxScroll = isCosmeticsView ? 0f : Math.max(0f, totalGridH - viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        float prevScroll = scrollY;
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);

        boolean scrolling = Math.abs(scrollY - prevScroll) > 0.05f;
        float targetBarAlpha = (maxScroll > 1f) ? (scrolling ? 0.9f : 0.30f) : 0f;
        scrollBarAlpha = GlassUi.smooth(scrollBarAlpha, targetBarAlpha, 10f, dt);

        context.getMatrices().push();
        context.getMatrices().translate(px + panelW * 0.5f, py + panelH * 0.5f, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-(px + panelW * 0.5f), -(py + panelH * 0.5f), 0f);

        // Глубокий профессиональный корпус с мягкой тенью и тончайшей стеклянной гранью
        GlassUi.drawSoftShadow(context, px, py, panelW, panelH, 12f, 11f, GlassUi.applyAlpha(0x7C000000, ease));
        GlassUi.drawRoundedGradient(context, px, py, panelW, panelH, 12f,
                GlassUi.applyAlpha(0xDD0D1016, ease),
                GlassUi.applyAlpha(0xE6080A0E, ease));
        GlassUi.drawGlowCircle(context, px + 36f, py + 20f, 56f, GlassUi.applyAlpha(0x14000000 | accent, ease));
        GlassUi.drawRoundedOutline(context, px, py, panelW, panelH, 12f, 0.85f,
                GlassUi.applyAlpha(0x1EFFFFFF, ease));
        GlassUi.drawTopHighlight(context, px, py, panelW, 12f, GlassUi.applyAlpha(0x28FFFFFF, ease));

        // Внутренняя боковая панель навигации
        GlassUi.drawRoundedGradient(context, px + 5f, py + 5f, sideW - 5f, panelH - 10f, 8.5f,
                GlassUi.applyAlpha(0x7A121620, ease),
                GlassUi.applyAlpha(0x7A0C0F16, ease));
        GlassUi.drawRoundedOutline(context, px + 5f, py + 5f, sideW - 5f, panelH - 10f, 8.5f, 0.7f,
                GlassUi.applyAlpha(0x10FFFFFF, ease));
        GlassUi.drawRoundedHorizontalGradient(context, contentX, py + headerH, contentW, 0.75f, 0f,
                GlassUi.applyAlpha(0x1EFFFFFF, ease), GlassUi.applyAlpha(0x04FFFFFF, ease));

        // Логотип с мягким ореолом
        GlassUi.drawGlowCircle(context, px + 16f, py + 16.5f, 8f, GlassUi.applyAlpha(0x45000000 | accent, ease));
        GlassUi.drawCircle(context, px + 16f, py + 16.5f, 2.8f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        GlassUi.drawText(context, this.textRenderer, "Snowless", px + 24f, py + 12.8f,
                GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.84f);

        // Скользящая капсула выбранного раздела
        float catStartY = py + 34f;
        float catStep = 22.5f;
        float catH = 19.5f;

        if (searchQuery.isEmpty()) {
            float pillY = catStartY + sidebarPillIndex * catStep;
            GlassUi.drawRoundedHorizontalGradient(context, px + 8f, pillY, sideW - 11f, catH, 5.5f,
                    GlassUi.applyAlpha(0x34000000 | accent, ease),
                    GlassUi.applyAlpha(0x10000000 | accent, ease));
            GlassUi.drawRoundedOutline(context, px + 8f, pillY, sideW - 11f, catH, 5.5f, 0.7f,
                    GlassUi.applyAlpha(0x42000000 | accent, ease));
            GlassUi.drawRoundedRect(context, px + 8.5f, pillY + 4f, 2.0f, catH - 8f, 1.0f,
                    GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        }

        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            Category cat = cats[i];
            float cy = catStartY + i * catStep;
            boolean active = (cat == selectedCategory && searchQuery.isEmpty());
            boolean hovered = !closing && isInside(mouseX, mouseY, px + 8f, cy, sideW - 11f, catH);
            catHover[i] = GlassUi.smooth(catHover[i], hovered && !active ? 1f : 0f, 15f, dt);

            if (catHover[i] > 0.01f) {
                GlassUi.drawRoundedRect(context, px + 8f, cy, sideW - 11f, catH, 5.5f,
                        GlassUi.applyAlpha(0x14FFFFFF, ease * catHover[i]));
            }

            int textCol = GlassUi.lerpColor(0xFF8C96A8, 0xFFF7FAFF, active ? 1f : catHover[i] * 0.55f);
            GlassUi.drawText(context, this.textRenderer, cat.title, px + 15.5f, cy + 6.2f,
                    GlassUi.applyAlpha(textCol, ease), 0.73f);
        }

        // Карточка игрока снизу сайдбара
        float footY = py + panelH - 25f;
        GlassUi.drawRoundedRect(context, px + 8f, footY, sideW - 11f, 17.5f, 5f, GlassUi.applyAlpha(0x70161B25, ease));
        GlassUi.drawRoundedOutline(context, px + 8f, footY, sideW - 11f, 17.5f, 5f, 0.65f, GlassUi.applyAlpha(0x14FFFFFF, ease));
        GlassUi.drawCircle(context, px + 15f, footY + 8.7f, 2.4f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        MinecraftClient mc = MinecraftClient.getInstance();
        String nick = (mc != null && mc.getSession() != null) ? mc.getSession().getUsername() : "User";
        if (nick.length() > 9) nick = nick.substring(0, 9);
        GlassUi.drawText(context, this.textRenderer, nick, px + 21f, footY + 5.4f,
                GlassUi.applyAlpha(0xFFD6DEEC, ease), 0.66f);

        // Заголовок раздела
        String headerTitle = searchQuery.isEmpty() ? selectedCategory.title : "Поиск";
        GlassUi.drawText(context, this.textRenderer, headerTitle, contentX + 1f, py + 10.5f,
                GlassUi.applyAlpha(0xFFF3F6FC, ease), 0.84f);

        // Поле поиска
        int searchBg = GlassUi.lerpColor(0x88131720, 0xB81A202D, searchFocusAnim);
        int searchBorder = GlassUi.lerpColor(0x1CFFFFFF, 0x88000000 | accent, searchFocusAnim);
        GlassUi.drawRoundedRect(context, searchX, searchY, searchW, searchH, 5f, GlassUi.applyAlpha(searchBg, ease));
        GlassUi.drawRoundedOutline(context, searchX, searchY, searchW, searchH, 5f, 0.75f, GlassUi.applyAlpha(searchBorder, ease));
        boolean blink = searchFocused && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String searchText = searchQuery.isEmpty() && !searchFocused ? "Поиск..." : searchQuery + (blink ? "|" : "");
        GlassUi.drawText(context, this.textRenderer, searchText, searchX + 6.5f, searchY + 5.2f,
                GlassUi.applyAlpha(searchQuery.isEmpty() && !searchFocused ? 0xFF6B7488 : 0xFFF0F4FC, ease), 0.67f);

        context.getMatrices().pop();

        // ================= РАБОЧАЯ ОБЛАСТЬ =================
        boolean inViewport = !closing && isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f);
        context.enableScissor(
                (int) (contentX - 3f),
                (int) (cardsStartY - 2f),
                (int) (px + panelW - 5f),
                (int) (py + panelH - 5f)
        );

        if (isCosmeticsView) {
            renderCosmeticsStudio(context, contentX, cardsStartY, contentW, viewportH, mouseX, mouseY, inViewport, ease * tabEase, dt, accent, accentBright);
        } else {
            if (outgoingCategory != null && outgoingCategory != Category.COSMETICS && tabAnim < 0.99f) {
                float outAlpha = ease * (1f - tabEase);
                float outShiftY = -slideDir * 8f * tabEase;
                List<ModuleItem> outItems = getModulesFor(outgoingCategory, "");
                renderUniformGrid(context, outItems, contentX, cardsStartY + outShiftY - outgoingScrollY,
                        cardsStartY, py + panelH, colW, gap, mouseX, mouseY, false, outAlpha, dt, accent, accentBright, accentDark, false);
            }

            float inAlpha = ease * tabEase;
            float inShiftY = slideDir * 10f * (1f - tabEase);
            renderUniformGrid(context, visible, contentX, cardsStartY + inShiftY - scrollY,
                    cardsStartY, py + panelH, colW, gap, mouseX, mouseY, inViewport, inAlpha, dt, accent, accentBright, accentDark, true);
        }

        context.disableScissor();

        if (scrollBarAlpha > 0.01f && maxScroll > 1f) {
            float sbX = px + panelW - 7f;
            float sbW = 2.0f;
            float thumbRatio = Math.max(0.20f, viewportH / (viewportH + maxScroll));
            float thumbH = Math.max(18f, viewportH * thumbRatio);
            float thumbY = cardsStartY + (scrollY / maxScroll) * (viewportH - thumbH);
            GlassUi.drawRoundedRect(context, sbX, cardsStartY, sbW, viewportH, 1f, GlassUi.applyAlpha(0x16FFFFFF, ease * scrollBarAlpha));
            GlassUi.drawRoundedRect(context, sbX, thumbY, sbW, thumbH, 1f, GlassUi.applyAlpha(0xCC000000 | accentBright, ease * scrollBarAlpha));
        }
    }

    private void renderCosmeticsStudio(DrawContext context, float x, float y, float w, float h,
                                       int mouseX, int mouseY, boolean interactive, float alpha, float dt,
                                       int accent, int accentBright) {
        if (alpha <= 0.02f) return;
        SnowlessConfig c = SnowlessClient.CONFIG;

        float tabGap = 4f;
        float tabW = (w - tabGap * 4f) / 5f;
        float tabH = 19f;

        float pillX = x + cosmeticTabAnim * (tabW + tabGap);
        GlassUi.drawRoundedHorizontalGradient(context, pillX, y, tabW, tabH, 5.5f,
                GlassUi.applyAlpha(0x38000000 | accent, alpha),
                GlassUi.applyAlpha(0x18000000 | accent, alpha));
        GlassUi.drawRoundedOutline(context, pillX, y, tabW, tabH, 5.5f, 0.75f, GlassUi.applyAlpha(0x88000000 | accentBright, alpha));

        for (int t = 0; t < 5; t++) {
            float tx = x + t * (tabW + tabGap);
            boolean sel = (t == activeCosmeticTab);
            float tw = GlassUi.getTextWidth(this.textRenderer, COSMETIC_TAB_NAMES[t], 0.65f);
            int col = sel ? 0xFFFFFFFF : 0xFF8E98AB;
            GlassUi.drawText(context, this.textRenderer, COSMETIC_TAB_NAMES[t],
                    tx + (tabW - tw) * 0.5f, y + 6.3f, GlassUi.applyAlpha(col, alpha), 0.65f);
        }

        String[] styleNames = switch (activeCosmeticTab) {
            case 0 -> SnowlessConfig.WINGS_STYLE_NAMES;
            case 1 -> SnowlessConfig.HAT_STYLE_NAMES;
            case 2 -> SnowlessConfig.CAPE_STYLE_NAMES;
            case 3 -> SnowlessConfig.SWORD_STYLE_NAMES;
            default -> SnowlessConfig.APPLE_STYLE_NAMES;
        };
        int selectedStyle = switch (activeCosmeticTab) {
            case 0 -> c.getWingsStyle();
            case 1 -> c.getHatStyle();
            case 2 -> c.getCapeStyle();
            case 3 -> c.getSwordStyle();
            default -> c.getAppleStyle();
        };
        int activeCosmRgb = switch (activeCosmeticTab) {
            case 0 -> c.getWingsColor();
            case 1 -> c.getHatColor();
            case 2 -> c.getCapeColor();
            case 3 -> c.getSwordColor();
            default -> c.getAppleColor();
        } & 0x00FFFFFF;

        float gridY = y + tabH + 8f;
        float cardGap = 6.5f;
        float cardW = (w - cardGap * 2f) / 3f;
        float cardH = 57f;

        for (int i = 0; i < styleNames.length; i++) {
            int colIdx = i % 3;
            int rowIdx = i / 3;
            float cx = x + colIdx * (cardW + cardGap);
            float cy = gridY + rowIdx * (cardH + cardGap);

            boolean selected = (i == selectedStyle);
            boolean hovered = interactive && isInside(mouseX, mouseY, cx, cy, cardW, cardH);

            int bgTop = selected ? (0x3A000000 | GlassUi.darken(activeCosmRgb, 0.45f)) : (hovered ? 0xBA1A202D : 0x99131721);
            int bgBot = selected ? (0x5A000000 | GlassUi.darken(activeCosmRgb, 0.25f)) : 0xAA0E1118;
            int border = selected ? (0xCC000000 | activeCosmRgb) : (hovered ? 0x3AFFFFFF : 0x16FFFFFF);

            GlassUi.drawRoundedGradient(context, cx, cy, cardW, cardH, 7.5f,
                    GlassUi.applyAlpha(bgTop, alpha), GlassUi.applyAlpha(bgBot, alpha));
            GlassUi.drawRoundedOutline(context, cx, cy, cardW, cardH, 7.5f, selected ? 0.95f : 0.7f,
                    GlassUi.applyAlpha(border, alpha));
            GlassUi.drawTopHighlight(context, cx, cy, cardW, 7.5f, GlassUi.applyAlpha(0x1CFFFFFF, alpha));

            if (selected) {
                GlassUi.drawGlowCircle(context, cx + cardW * 0.5f, cy + 22f, 19f,
                        GlassUi.applyAlpha(0x42000000 | activeCosmRgb, alpha));
            }

            int artCol = (i == 0) ? 0xFF687286 : (0xFF000000 | activeCosmRgb);
            drawCosmeticPreviewArt(context, activeCosmeticTab, i, cx + cardW * 0.5f, cy + 22f, GlassUi.applyAlpha(artCol, alpha));

            String lbl = styleNames[i];
            float lw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.63f);
            GlassUi.drawText(context, this.textRenderer, lbl,
                    cx + (cardW - lw) * 0.5f, cy + cardH - 13f,
                    GlassUi.applyAlpha(selected ? 0xFFFFFFFF : 0xFFB0BACD, alpha), 0.63f);
        }

        float barY = y + h - 31f;
        float barH = 27f;
        GlassUi.drawRoundedGradient(context, x, barY, w, barH, 7f,
                GlassUi.applyAlpha(0xA4141822, alpha), GlassUi.applyAlpha(0xB40E1119, alpha));
        GlassUi.drawRoundedOutline(context, x, barY, w, barH, 7f, 0.75f, GlassUi.applyAlpha(0x1CFFFFFF, alpha));

        String colorTitle = "Цвет (" + COSMETIC_TAB_NAMES[activeCosmeticTab] + ")";
        GlassUi.drawText(context, this.textRenderer, colorTitle, x + 9f, barY + 9.5f,
                GlassUi.applyAlpha(0xFFD2DCEB, alpha), 0.66f);

        int selColorIdx = switch (activeCosmeticTab) {
            case 0 -> Math.floorMod(c.wingsColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            case 1 -> Math.floorMod(c.hatColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            case 2 -> Math.floorMod(c.capeColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            case 3 -> Math.floorMod(c.swordColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            default -> Math.floorMod(c.appleColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
        };
        cosmeticColorRing = GlassUi.smooth(cosmeticColorRing, selColorIdx, 18f, dt);

        int count = SnowlessConfig.COSMETIC_COLORS.length;
        float startX = x + 104f;
        float spacing = Math.min(16.5f, (w - 114f) / Math.max(1, count - 1));
        float dotY = barY + barH * 0.5f;

        for (int s = 0; s < count; s++) {
            float dx = startX + s * spacing;
            int rgb = SnowlessConfig.COSMETIC_COLORS[s] & 0x00FFFFFF;
            GlassUi.drawCircle(context, dx, dotY, (s == selColorIdx) ? 4.4f : 3.8f, GlassUi.applyAlpha(0xFF000000 | rgb, alpha));
        }
        GlassUi.drawRing(context, startX + cosmeticColorRing * spacing, dotY, 6.4f, 1.1f, GlassUi.applyAlpha(0xFFFFFFFF, alpha));
    }

    private static void drawCosmeticPreviewArt(DrawContext context, int tab, int style, float cx, float cy, int color) {
        if (style == 0) {
            GlassUi.drawRing(context, cx, cy, 7.5f, 1.1f, color);
            GlassUi.drawLine(context, cx - 5.0f, cy + 5.0f, cx + 5.0f, cy - 5.0f, 1.1f, color);
            return;
        }
        int bright = GlassUi.lerpColor(color, 0xFFFFFFFF, 0.55f);
        switch (tab) {
            case 0 -> {
                for (int s : new int[]{-1, 1}) {
                    GlassUi.drawLine(context, cx + s * 2f, cy + 1f, cx + s * 13f, cy - 8f, 1.3f, bright);
                    GlassUi.drawLine(context, cx + s * 13f, cy - 8f, cx + s * 11f, cy + 6f, 1.2f, color);
                    GlassUi.drawLine(context, cx + s * 11f, cy + 6f, cx + s * 3f, cy + 5f, 1.1f, color);
                    if (style == 2 || style == 4) {
                        GlassUi.drawLine(context, cx + s * 13f, cy - 8f, cx + s * 16f, cy - 11f, 1.1f, bright);
                    }
                }
            }
            case 1 -> {
                if (style == 1) {
                    GlassUi.drawLine(context, cx, cy - 7f, cx - 13f, cy + 4f, 1.3f, color);
                    GlassUi.drawLine(context, cx, cy - 7f, cx + 13f, cy + 4f, 1.3f, color);
                    GlassUi.drawLine(context, cx - 13f, cy + 4f, cx + 13f, cy + 4f, 1.4f, bright);
                } else if (style == 2) {
                    GlassUi.drawRing(context, cx, cy, 8.5f, 1.6f, color);
                    GlassUi.drawRing(context, cx, cy, 8.5f, 0.7f, bright);
                } else if (style == 3) {
                    GlassUi.drawLine(context, cx - 9f, cy + 5f, cx - 9f, cy - 4f, 1.3f, color);
                    GlassUi.drawLine(context, cx - 9f, cy - 4f, cx - 4f, cy + 1f, 1.2f, color);
                    GlassUi.drawLine(context, cx - 4f, cy + 1f, cx, cy - 6f, 1.3f, bright);
                    GlassUi.drawLine(context, cx, cy - 6f, cx + 4f, cy + 1f, 1.3f, bright);
                    GlassUi.drawLine(context, cx + 4f, cy + 1f, cx + 9f, cy - 4f, 1.2f, color);
                    GlassUi.drawLine(context, cx + 9f, cy - 4f, cx + 9f, cy + 5f, 1.3f, color);
                    GlassUi.drawLine(context, cx - 9f, cy + 5f, cx + 9f, cy + 5f, 1.4f, bright);
                } else {
                    for (int s : new int[]{-1, 1}) {
                        GlassUi.drawLine(context, cx + s * 4f, cy + 6f, cx + s * 9f, cy, 1.6f, color);
                        GlassUi.drawLine(context, cx + s * 9f, cy, cx + s * 7f, cy - 8f, 1.3f, bright);
                    }
                }
            }
            case 2 -> {
                GlassUi.drawRoundedRect(context, cx - 7f, cy - 8f, 14f, 17f, 2.5f, GlassUi.applyAlpha(color, 0.55f));
                GlassUi.drawRoundedOutline(context, cx - 7f, cy - 8f, 14f, 17f, 2.5f, 1.1f, bright);
                GlassUi.drawCircle(context, cx, cy, 2.5f, bright);
            }
            case 3 -> {
                if (style == 4) {
                    GlassUi.drawLine(context, cx - 5f, cy + 9f, cx + 5f, cy - 8f, 1.3f, bright);
                    GlassUi.drawLine(context, cx + 5f, cy - 8f, cx - 7f, cy - 6f, 1.6f, color);
                } else {
                    float w = (style == 2) ? 2.2f : 1.3f;
                    GlassUi.drawLine(context, cx - 7f, cy + 7f, cx + 8f, cy - 8f, w, color);
                    GlassUi.drawLine(context, cx - 6f, cy + 6f, cx + 7f, cy - 7f, 0.8f, bright);
                    GlassUi.drawLine(context, cx - 7f, cy + 2f, cx - 2f, cy + 7f, 1.4f, bright);
                }
            }
            default -> {
                GlassUi.drawCircle(context, cx, cy + 1f, 7.2f, GlassUi.applyAlpha(color, 0.7f));
                GlassUi.drawRing(context, cx, cy + 1f, 7.5f, 1.1f, bright);
                GlassUi.drawLine(context, cx, cy - 6f, cx + 2f, cy - 10f, 1.2f, bright);
            }
        }
    }

    private void renderUniformGrid(DrawContext context, List<ModuleItem> items,
                                   float contentX, float startY, float clipTop, float clipBottom,
                                   float colW, float gap, int mouseX, int mouseY,
                                   boolean interactive, float alpha, float dt,
                                   int accent, int accentBright, int accentDark, boolean updateLayout) {
        if (alpha <= 0.015f) return;

        for (int i = 0; i < items.size(); i++) {
            ModuleItem m = items.get(i);
            int col = i % 2;
            int row = i / 2;
            float cx = contentX + col * (colW + gap);
            float cy = startY + row * (CARD_H + gap);

            if (updateLayout) {
                m.lastX = cx;
                m.lastW = colW;
            }
            if (cy + CARD_H < clipTop - 4f || cy > clipBottom + 4f) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            boolean dragging = (draggingSlider == m);
            boolean hovered = interactive && (dragging || isInside(mouseX, mouseY, cx, cy, colW, CARD_H));

            if (hovered && m.onHover != null && m.hoverAnim < 0.25f) {
                m.onHover.run();
            }

            m.toggleAnim = GlassUi.smooth(m.toggleAnim, enabled ? 1f : 0f, 15f, dt);
            m.hoverAnim = GlassUi.smooth(m.hoverAnim, hovered ? 1f : 0f, 14f, dt);
            m.activeAnim = GlassUi.smooth(m.activeAnim, dragging ? 1f : (hovered ? 0.55f : 0f), 16f, dt);
            m.clickPulse = GlassUi.smooth(m.clickPulse, 0f, 10f, dt);

            int bgTop = GlassUi.lerpColor(0xA4141822, 0xCC1B212E, m.hoverAnim);
            int bgBot = GlassUi.lerpColor(0xAE0F121A, 0xD4141822, m.hoverAnim);
            int borderCol = (m.type == ItemType.TOGGLE)
                    ? GlassUi.lerpColor(GlassUi.lerpColor(0x16FFFFFF, 0x32FFFFFF, m.hoverAnim), 0x5A000000 | accent, m.toggleAnim)
                    : GlassUi.lerpColor(0x18FFFFFF, 0x4E000000 | accent, Math.max(m.activeAnim, m.clickPulse));

            GlassUi.drawRoundedGradient(context, cx, cy, colW, CARD_H, 6.5f,
                    GlassUi.applyAlpha(bgTop, alpha), GlassUi.applyAlpha(bgBot, alpha));
            GlassUi.drawRoundedOutline(context, cx, cy, colW, CARD_H, 6.5f, 0.7f, GlassUi.applyAlpha(borderCol, alpha));
            GlassUi.drawTopHighlight(context, cx, cy, colW, 6.5f, GlassUi.applyAlpha(0x16FFFFFF, alpha));

            int titleCol = (m.type == ItemType.TOGGLE)
                    ? GlassUi.lerpColor(0xFF9EA8BA, 0xFFF7FAFF, Math.max(m.toggleAnim, m.hoverAnim * 0.6f))
                    : GlassUi.lerpColor(0xFFD6DEEC, 0xFFFFFFFF, m.hoverAnim);
            GlassUi.drawText(context, this.textRenderer, m.name, cx + 8f, cy + 9.2f,
                    GlassUi.applyAlpha(titleCol, alpha), 0.71f);

            if (m.type == ItemType.TOGGLE) {
                float swW = 22f, swH = 11.5f;
                float swX = cx + colW - swW - 7f;
                float swY = cy + (CARD_H - swH) * 0.5f;

                int trLeft = GlassUi.lerpColor(0xFF1D222E, 0xFF000000 | accentDark, m.toggleAnim);
                int trRight = GlassUi.lerpColor(0xFF272D3C, 0xFF000000 | accentBright, m.toggleAnim);
                GlassUi.drawRoundedHorizontalGradient(context, swX, swY, swW, swH, swH * 0.5f,
                        GlassUi.applyAlpha(trLeft, alpha), GlassUi.applyAlpha(trRight, alpha));

                float knobD = 7.8f;
                float knobX = swX + 1.8f + (swW - knobD - 3.6f) * m.toggleAnim;
                float knobY = swY + (swH - knobD) * 0.5f;
                GlassUi.drawRoundedRect(context, knobX, knobY, knobD, knobD, knobD * 0.5f,
                        GlassUi.applyAlpha(0xFFF6F9FF, alpha));

            } else if (m.type == ItemType.SLIDER) {
                float targetVal = (float) Math.max(0.0, Math.min(1.0, m.sliderGetter.getAsDouble()));
                m.sliderDisplay = GlassUi.smooth(m.sliderDisplay, targetVal, 22f, dt);

                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.63f);
                float trackW = 40f;
                float trackH = 4.0f;
                float trackX = cx + colW - trackW - 7f;
                float trackY = cy + (CARD_H - trackH) * 0.5f;

                GlassUi.drawText(context, this.textRenderer, val, trackX - tw - 5f, cy + 9.4f,
                        GlassUi.applyAlpha(0xFF939EB2, alpha), 0.63f);

                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 2.0f, GlassUi.applyAlpha(0xFF181C27, alpha));
                float fillW = Math.max(trackH, trackW * m.sliderDisplay);
                if (m.sliderDisplay > 0.005f) {
                    GlassUi.drawRoundedHorizontalGradient(context, trackX, trackY, fillW, trackH, 2.0f,
                            GlassUi.applyAlpha(0xFF000000 | accentDark, alpha),
                            GlassUi.applyAlpha(0xFF000000 | accentBright, alpha));
                }
                float kx = trackX + trackW * m.sliderDisplay;
                float ky = trackY + trackH * 0.5f;
                GlassUi.drawGlowCircle(context, kx, ky, 6.5f + m.activeAnim * 2.5f,
                        GlassUi.applyAlpha(0x44000000 | accent, alpha));
                GlassUi.drawCircle(context, kx, ky, 3.4f + m.activeAnim * 0.6f, GlassUi.applyAlpha(0xFFFFFFFF, alpha));

            } else if (m.type == ItemType.COLOR) {
                int rgb = m.swatchColors[Math.floorMod(m.indexGetter.getAsInt(), m.swatchColors.length)] & 0x00FFFFFF;
                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.63f);
                float dotX = cx + colW - 12f;
                float dotY = cy + CARD_H * 0.5f;

                GlassUi.drawText(context, this.textRenderer, val, dotX - tw - 8.5f, cy + 9.4f,
                        GlassUi.applyAlpha(0xFF939EB2, alpha), 0.63f);
                GlassUi.drawCircle(context, dotX, dotY, 4.5f, GlassUi.applyAlpha(0xFF000000 | rgb, alpha));
                GlassUi.drawRing(context, dotX, dotY, 5.8f, 0.9f, GlassUi.applyAlpha(0xDDFFFFFF, alpha));

            } else if (m.type == ItemType.MODE || m.type == ItemType.PRESET) {
                String lbl = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.65f);
                float pillW = Math.max(40f, tw + 12f);
                float pillH = 14.5f;
                float pillX = cx + colW - pillW - 6.5f;
                float pillY = cy + (CARD_H - pillH) * 0.5f;

                GlassUi.drawRoundedHorizontalGradient(context, pillX, pillY, pillW, pillH, 4.5f,
                        GlassUi.applyAlpha(0x28000000 | accentDark, alpha),
                        GlassUi.applyAlpha(0x42000000 | accent, alpha));
                GlassUi.drawRoundedOutline(context, pillX, pillY, pillW, pillH, 4.5f, 0.7f,
                        GlassUi.applyAlpha(0x6E000000 | accentBright, alpha));
                GlassUi.drawText(context, this.textRenderer, lbl, pillX + (pillW - tw) * 0.5f, pillY + 4.0f,
                        GlassUi.applyAlpha(0xFFFFFFFF, alpha), 0.65f);

            } else if (m.type == ItemType.PALETTE) {
                int rgbA = m.colorA.getAsInt() & 0x00FFFFFF;
                int rgbB = m.colorB.getAsInt() & 0x00FFFFFF;
                float barW = 32f, barH = 10f;
                float barX = cx + colW - barW - 7f;
                float barY = cy + (CARD_H - barH) * 0.5f;
                GlassUi.drawRoundedHorizontalGradient(context, barX, barY, barW, barH, barH * 0.5f,
                        GlassUi.applyAlpha(0xFF000000 | rgbA, alpha),
                        GlassUi.applyAlpha(0xFF000000 | rgbB, alpha));
                GlassUi.drawRoundedOutline(context, barX, barY, barW, barH, barH * 0.5f, 0.75f,
                        GlassUi.applyAlpha(0x88FFFFFF, alpha));
            }
        }
    }

    private void updateSliderFromMouse(ModuleItem slider, double mouseX) {
        float trackW = 40f;
        float trackX = slider.lastX + slider.lastW - trackW - 7f;
        double t = Math.max(0.0, Math.min(1.0, (mouseX - trackX) / trackW));
        slider.sliderSetter.accept(t);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (closing) return true;
        targetScrollY -= (float) (verticalAmount * 25.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return true;
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float panelW = Math.min(402f, this.width * 0.64f);
        float panelH = Math.min(248f, this.height - 22f);
        float px = SnowlessClient.CONFIG.menuCameraTurn
                ? Math.max(14f, this.width * 0.045f)
                : (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 94f;
        float headerH = 29f;
        float contentX = px + sideW + 10f;
        float contentW = panelW - sideW - 20f;
        float cardsStartY = py + headerH + 7f;
        float viewportH = panelH - headerH - 14f;

        float searchW = 92f, searchH = 17f;
        float searchX = px + panelW - searchW - 10f;
        float searchY = py + 6f;

        if (isInside(mouseX, mouseY, searchX, searchY, searchW, searchH)) {
            searchFocused = true;
            return true;
        } else {
            searchFocused = false;
        }

        float catStartY = py + 34f;
        float catStep = 22.5f;
        float catH = 19.5f;
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            float cy = catStartY + i * catStep;
            if (isInside(mouseX, mouseY, px + 8f, cy, sideW - 11f, catH)) {
                switchCategory(cats[i]);
                return true;
            }
        }

        if (!isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        if (selectedCategory == Category.COSMETICS && searchQuery.isEmpty()) {
            SnowlessConfig c = SnowlessClient.CONFIG;
            float tabGap = 4f;
            float tabW = (contentW - tabGap * 4f) / 5f;
            float tabH = 19f;

            for (int t = 0; t < 5; t++) {
                float tx = contentX + t * (tabW + tabGap);
                if (isInside(mouseX, mouseY, tx, cardsStartY, tabW, tabH)) {
                    activeCosmeticTab = t;
                    return true;
                }
            }

            float gridY = cardsStartY + tabH + 8f;
            float cardGap = 6.5f;
            float cardW = (contentW - cardGap * 2f) / 3f;
            float cardH = 57f;
            for (int i = 0; i < 5; i++) {
                float cx = contentX + (i % 3) * (cardW + cardGap);
                float cy = gridY + (i / 3) * (cardH + cardGap);
                if (isInside(mouseX, mouseY, cx, cy, cardW, cardH)) {
                    switch (activeCosmeticTab) {
                        case 0 -> c.wingsStyle = i;
                        case 1 -> c.hatStyle = i;
                        case 2 -> c.capeStyle = i;
                        case 3 -> c.swordStyle = i;
                        default -> c.appleStyle = i;
                    }
                    c.save();
                    return true;
                }
            }

            float barY = cardsStartY + viewportH - 31f;
            float barH = 27f;
            if (isInside(mouseX, mouseY, contentX, barY, contentW, barH)) {
                int count = SnowlessConfig.COSMETIC_COLORS.length;
                float startX = contentX + 104f;
                float spacing = Math.min(16.5f, (contentW - 114f) / Math.max(1, count - 1));
                float dotY = barY + barH * 0.5f;
                for (int s = 0; s < count; s++) {
                    float dx = startX + s * spacing;
                    if (Math.hypot(mouseX - dx, mouseY - dotY) <= 7.5) {
                        switch (activeCosmeticTab) {
                            case 0 -> c.wingsColorIndex = s;
                            case 1 -> c.hatColorIndex = s;
                            case 2 -> c.capeColorIndex = s;
                            case 3 -> c.swordColorIndex = s;
                            default -> c.appleColorIndex = s;
                        }
                        c.save();
                        return true;
                    }
                }
            }
            return true;
        }

        List<ModuleItem> visible = getModulesFor(selectedCategory, searchQuery);
        float gap = 6f;
        float colW = (contentW - gap) * 0.5f;

        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            float cx = contentX + (i % 2) * (colW + gap);
            float cy = cardsStartY - scrollY + (i / 2) * (CARD_H + gap);

            if (isInside(mouseX, mouseY, cx, cy, colW, CARD_H)) {
                m.clickPulse = 1f;
                if (m.type == ItemType.TOGGLE) {
                    m.boolSetter.accept(!m.boolGetter.getAsBoolean());
                } else if (m.type == ItemType.SLIDER) {
                    m.lastX = cx;
                    m.lastW = colW;
                    draggingSlider = m;
                    updateSliderFromMouse(m, mouseX);
                } else if (m.type == ItemType.COLOR) {
                    m.indexSetter.accept((m.indexGetter.getAsInt() + 1) % m.swatchColors.length);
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