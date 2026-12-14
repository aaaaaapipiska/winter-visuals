package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.XRayController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class ClickGuiScreen extends Screen {
    public static int activeCosmeticTab = 0;
    private static Category lastCategory = Category.INTERFACE;
    // Состояние подкаталогов (открыт/свёрнут) переживает повторное открытие меню
    private static final Map<String, Boolean> OPEN_STATE = new HashMap<>();

    private enum Category {
        THEMES("Оформление", "Style"),
        INTERFACE("Интерфейс", "Interface"),
        ESP("ESP", "ESP"),
        COSMETICS("Косметика", "Cosmetics"),
        RENDER("Рендеринг", "Rendering"),
        WEATHER("Погода", "Weather"),
        VIDEO("Видео", "Video"),
        WORLD("Мир", "World"),
        SOUND("Звук", "Sound"),
        BINDS("Бинды", "Binds"),
        PROGRAMS("Программы", "Programs");

        final String ru, en;
        Category(String ru, String en) { this.ru = ru; this.en = en; }
        String title() { return Lang.tr(ru, en); }
    }

    private enum Kind { TOGGLE, SLIDER, BIND, ACTION, EXPAND, THEME }

    private static class Item {
        final String ru, en;
        final Category cat;
        final Kind kind;

        BooleanSupplier boolGet;
        Consumer<Boolean> boolSet;
        DoubleSupplier slideGet;
        DoubleConsumer slideSet;
        Supplier<String> valLbl;
        IntSupplier keyGet;
        IntConsumer keySet;
        Runnable action;
        IntSupplier themeIdx;

        IntConsumer modeStep;
        Supplier<String> modeLbl;
        IntSupplier colorGet;
        IntConsumer colorSet;
        IntSupplier color2Get;
        IntConsumer color2Set;
        boolean editSecondColor = false;

        float toggleAnim, hoverAnim, expandAnim, slideDisp;
        float carAnim = 1f;
        int carDir = 1;
        String carPrev = "";
        float trackX, trackW;
        float svX, svY, svW, svH, hueY, alpY;

        // Раскладка последнего кадра — по ней работают клики
        boolean laid;
        float layX, layY, layW, clipTop, clipBot;

        Item(String ru, String en, Category cat, Kind kind) {
            this.ru = ru; this.en = en; this.cat = cat; this.kind = kind;
        }
        String label() { return Lang.tr(ru, en); }

        static Item toggle(String ru, String en, Category c, BooleanSupplier g, Consumer<Boolean> s) {
            Item i = new Item(ru, en, c, Kind.TOGGLE);
            i.boolGet = g; i.boolSet = s; i.toggleAnim = g.getAsBoolean() ? 1f : 0f; return i;
        }
        static Item slider(String ru, String en, Category c, DoubleSupplier g, DoubleConsumer s, Supplier<String> lbl) {
            Item i = new Item(ru, en, c, Kind.SLIDER);
            i.slideGet = g; i.slideSet = s; i.valLbl = lbl; i.slideDisp = (float) g.getAsDouble(); return i;
        }
        static Item bind(String ru, String en, Category c, IntSupplier g, IntConsumer s) {
            Item i = new Item(ru, en, c, Kind.BIND); i.keyGet = g; i.keySet = s; return i;
        }
        static Item action(String ru, String en, Category c, Supplier<String> btnLbl, Runnable r) {
            Item i = new Item(ru, en, c, Kind.ACTION); i.valLbl = btnLbl; i.action = r; return i;
        }
        static Item theme(String ru, String en, Category c, int idx, Runnable apply) {
            Item i = new Item(ru, en, c, Kind.THEME); i.themeIdx = () -> idx; i.action = apply; return i;
        }
        static Item expand(String ru, String en, Category c, BooleanSupplier bg, Consumer<Boolean> bs,
                           IntConsumer step, Supplier<String> ml, IntSupplier cg, IntConsumer cs) {
            Item i = new Item(ru, en, c, Kind.EXPAND);
            i.boolGet = bg; i.boolSet = bs; i.modeStep = step; i.modeLbl = ml; i.colorGet = cg; i.colorSet = cs;
            i.toggleAnim = (bg != null && bg.getAsBoolean()) ? 1f : 0f;
            return i;
        }
        Item withSecondColor(IntSupplier cg2, IntConsumer cs2) {
            this.color2Get = cg2; this.color2Set = cs2; return this;
        }
        int activeColor() {
            return (editSecondColor && color2Get != null) ? color2Get.getAsInt() : (colorGet != null ? colorGet.getAsInt() : 0xFFFFFFFF);
        }
        void setActiveColor(int argb) {
            if (editSecondColor && color2Set != null) color2Set.accept(argb);
            else if (colorSet != null) colorSet.accept(argb);
        }
        float extraHeight() {
            float h = 0f;
            if (modeStep != null) h += 24f;
            if (colorGet != null) h += 108f;
            return h > 0f ? h + 8f : 0f;
        }
    }

    private static final class Group {
        final String ru, en;
        final Category cat;
        final String key;
        final List<Item> items = new ArrayList<>();
        boolean open;
        float anim, hover, headY;

        Group(String ru, String en, Category cat, boolean defaultOpen) {
            this.ru = ru; this.en = en; this.cat = cat;
            this.key = cat.name() + "/" + en;
            this.open = OPEN_STATE.getOrDefault(key, defaultOpen);
            this.anim = open ? 1f : 0f;
        }
        String title() { return Lang.tr(ru, en); }
    }

    private record View(Group group, List<Item> items) {}

    private static final float CARD_H = 23f;
    private static final float GAP = 4f;
    private static final float HEAD_H = 19f;
    private static final float GROUP_GAP = 6f;
    private static final float BODY_PAD_T = 4f;
    private static final float BODY_PAD_B = 2f;
    private static final float INDENT = 7f;

    private final List<Group> groups = new ArrayList<>();
    private Group curGroup = null;
    private final float[] catHover = new float[Category.values().length];

    private Category selected = lastCategory;
    private Category outgoing = null;
    private float outScroll = 0f, tabAnim = 1f, slideDir = 1f;
    private float pillIdx = lastCategory.ordinal();
    private float langAnim = 0f;

    private Item expanded = null;
    private Item dragSlider = null;
    private Item listenBind = null;
    private int dragPickerPart = 0;
    private float pHue = 0.6f, pSat = 0.8f, pVal = 1f, pAlpha = 1f;

    private String search = "";
    private boolean searchFocus = false;
    private float searchAnim = 0f;

    private float openAnim = 0f;
    private boolean closing = false;
    private float scrollY = 0f, targetScrollY = 0f, scrollBarA = 0f;
    private long lastNanos = System.nanoTime();

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        this.langAnim = Lang.isEn() ? 1f : 0f;
        buildItems();
    }

    public static boolean isCosmeticsTabOpen() { return lastCategory == Category.COSMETICS; }

    private void group(String ru, String en, Category cat) {
        boolean first = true;
        for (Group g : groups) {
            if (g.cat == cat) { first = false; break; }
        }
        curGroup = new Group(ru, en, cat, first);
        groups.add(curGroup);
    }

    private void add(Item item) {
        if (curGroup == null || curGroup.cat != item.cat) group("Основное", "General", item.cat);
        curGroup.items.add(item);
    }

    private void buildItems() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        // 0. ОФОРМЛЕНИЕ — готовые палитры «перекрас всего» одним кликом
        group("Готовые палитры", "Preset Palettes", Category.THEMES);
        for (int t = 0; t < SnowlessConfig.THEME_NAMES.length; t++) {
            final int ti = t;
            add(Item.theme(SnowlessConfig.THEME_NAMES[t], Lang.THEME_EN[t], Category.THEMES, ti,
                    () -> c.applyTheme(ti)));
        }

        // 1. ИНТЕРФЕЙС
        group("Основное", "General", Category.INTERFACE);
        add(Item.action("Редактор HUD (перетаскивание)", "HUD Layout Editor", Category.INTERFACE,
                () -> Lang.tr("Открыть", "Open"),
                () -> MinecraftClient.getInstance().setScreen(new HudEditorScreen(this))));
        add(Item.toggle("Игровой HUD и Target HUD", "In-Game HUD & Target HUD", Category.INTERFACE,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
        add(Item.slider("Размер интерфейса игры", "In-Game HUD Scale", Category.INTERFACE,
                () -> (c.getHudGlobalScale() - 0.55f) / 0.80f,
                t -> c.hudGlobalScale = 0.55f + (float) t * 0.80f,
                () -> Math.round(c.getHudGlobalScale() * 100f) + "%"));
        add(Item.expand("Акцент и стекло меню", "Menu Accent & Glass", Category.INTERFACE,
                null, null, null, null,
                () -> c.uiAccentColor, v -> { c.uiAccentColor = v; c.save(); })
                .withSecondColor(() -> c.menuGlassColor, v -> { c.menuGlassColor = v; c.save(); }));

        group("Боевой HUD", "Combat HUD", Category.INTERFACE);
        add(Item.toggle("Советник хила и свапа", "Heal & Swap Advisor", Category.INTERFACE,
                () -> c.hudAdvisor, v -> { c.hudAdvisor = v; c.save(); }));
        add(Item.toggle("КД предметов таргета", "Target Item Cooldowns", Category.INTERFACE,
                () -> c.hudTargetCooldowns, v -> { c.hudTargetCooldowns = v; c.save(); }));
        add(Item.toggle("Прочность брони на Target HUD", "Armor % on Target HUD", Category.INTERFACE,
                () -> c.targetHudArmorPct, v -> { c.targetHudArmorPct = v; c.save(); }));

        group("Элементы HUD", "HUD Elements", Category.INTERFACE);
        add(Item.expand("Кастомный прицел", "Custom Crosshair", Category.INTERFACE,
                () -> c.customCrosshair, v -> { c.customCrosshair = v; c.save(); },
                null, null, () -> c.crosshairColor, v -> { c.crosshairColor = v; c.save(); }));
        add(Item.expand("Кастомный инвентарь", "Custom Inventory", Category.INTERFACE,
                () -> c.customInventory, v -> { c.customInventory = v; c.save(); },
                null, null, () -> c.inventoryColor, v -> { c.inventoryColor = v; c.save(); }));
        add(Item.expand("Кастомные сердца", "Custom Hearts", Category.INTERFACE,
                () -> c.customHearts, v -> { c.customHearts = v; c.save(); },
                null, null, () -> c.heartColor, v -> { c.heartColor = v; c.save(); }));
        add(Item.expand("Кастомный голод", "Custom Hunger", Category.INTERFACE,
                () -> c.customHunger, v -> { c.customHunger = v; c.save(); },
                null, null, () -> c.hungerColor, v -> { c.hungerColor = v; c.save(); }));
        add(Item.toggle("Отображать насыщенность", "Show Saturation", Category.INTERFACE,
                () -> c.showSaturation, v -> { c.showSaturation = v; c.save(); }));

        group("Инвентарь и утилиты", "Inventory & Utilities", Category.INTERFACE);
        add(Item.toggle("Быстрое складывание (Ctrl)", "Ctrl Quick Move", Category.INTERFACE,
                () -> c.ctrlQuickMove, v -> { c.ctrlQuickMove = v; c.save(); }));
        add(Item.toggle("Просмотр шалкеров", "Shulker Preview", Category.INTERFACE,
                () -> c.shulkerPreview, v -> { c.shulkerPreview = v; c.save(); }));
        add(Item.slider("Сила зума (C)", "Zoom Power (C)", Category.INTERFACE,
                () -> (0.60f - c.getZoomFovFactor()) / 0.48f,
                t -> c.zoomFovFactor = 0.60f - (float) t * 0.48f,
                () -> String.format(Locale.US, "%.1fx", 1.0f / c.getZoomFovFactor())));

        // 2. ESP
        group("Цель", "Target", Category.ESP);
        add(Item.expand("Target ESP", "Target ESP", Category.ESP,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); },
                d -> { c.targetEspStyle = Math.floorMod(c.targetEspStyle + d, SnowlessConfig.TARGET_ESP_STYLE_NAMES.length); c.save(); },
                c::getTargetEspStyleName, () -> c.targetEspColor, v -> { c.targetEspColor = v; c.save(); }));
        add(Item.slider("Свечение ESP", "ESP Glow", Category.ESP,
                c::getTargetEspGlow,
                t -> c.targetEspGlow = (float) t,
                () -> Math.round(c.getTargetEspGlow() * 100f) + "%"));
        add(Item.expand("Цвет при ударе", "Hit Color", Category.ESP,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); },
                null, null, () -> c.hitColorArgb, v -> { c.hitColorArgb = v; c.save(); }));
        add(Item.slider("Гемы при ударе", "Hit Gems", Category.ESP,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? Lang.tr("Выкл", "Off") : String.valueOf(c.getHitCrystalCount())));

        group("Тропа", "Trail", Category.ESP);
        add(Item.expand("Тропа за игроком", "Player Trail", Category.ESP,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); },
                d -> { c.trailMode = Math.floorMod(c.trailMode + d, SnowlessConfig.TRAIL_MODE_NAMES.length); c.save(); },
                c::getTrailModeName, () -> c.trailColor, v -> { c.trailColor = v; c.save(); }));
        add(Item.expand("Частицы тропы", "Trail Particles", Category.ESP,
                null, null,
                d -> { c.trailParticleShape = Math.floorMod(c.trailParticleShape + d, SnowlessConfig.TRAIL_PARTICLE_NAMES.length); c.save(); },
                c::getTrailParticleShapeName, null, null));
        add(Item.slider("Частота голограмм", "Hologram Interval", Category.ESP,
                () -> (c.getTrailHologramInterval() - 0.15f) / 1.35f,
                t -> c.trailHologramInterval = 0.15f + (float) t * 1.35f,
                () -> String.format(Locale.US, "%.2fs", c.getTrailHologramInterval())));

        group("Эффекты", "Effects", Category.ESP);
        add(Item.expand("Эффект убийства", "Kill Effect", Category.ESP,
                () -> c.killEffect, v -> { c.killEffect = v; c.save(); if (v) KillEffectRenderer.triggerPreview(true); },
                d -> { c.killEffectStyle = Math.floorMod(c.killEffectStyle + d, SnowlessConfig.KILL_EFFECT_STYLE_NAMES.length); c.save(); KillEffectRenderer.triggerPreview(true); },
                c::getKillEffectStyleName, null, null));
        add(Item.expand("Волна приземления", "Landing Wave", Category.ESP,
                () -> c.landingWave, v -> { c.landingWave = v; c.save(); },
                null, null, () -> c.landingWaveColor, v -> { c.landingWaveColor = v; c.save(); }));
        add(Item.slider("Радиус волны", "Wave Radius", Category.ESP,
                () -> (c.getLandingWaveRadius() - 1f) / 5f,
                t -> c.landingWaveRadius = 1f + (float) t * 5f,
                () -> String.format(Locale.US, "%.1f", c.getLandingWaveRadius())));

        // 3. КОСМЕТИКА
        group("Крылья", "Wings", Category.COSMETICS);
        add(Item.expand("Крылья", "Wings", Category.COSMETICS, null, null,
                d -> { activeCosmeticTab = 0; c.wingsStyle = Math.floorMod(c.wingsStyle + d, SnowlessConfig.WINGS_STYLE_NAMES.length); c.save(); },
                c::getWingsStyleName, () -> c.wingsColor, v -> { c.wingsColor = v; c.save(); }));
        add(Item.slider("Размер крыльев", "Wings Scale", Category.COSMETICS,
                () -> (c.getWingsScale() - 0.60f) / 0.85f,
                t -> c.wingsScale = 0.60f + (float) t * 0.85f,
                () -> Math.round(c.getWingsScale() * 100f) + "%"));

        group("Головные уборы", "Headwear", Category.COSMETICS);
        add(Item.expand("Шляпы / Нимб", "Hats / Halo", Category.COSMETICS, null, null,
                d -> { activeCosmeticTab = 1; c.hatStyle = Math.floorMod(c.hatStyle + d, SnowlessConfig.HAT_STYLE_NAMES.length); c.save(); },
                c::getHatStyleName, () -> c.hatColor, v -> { c.hatColor = v; c.save(); }));
        add(Item.slider("Плотность шляпы", "Hat Opacity", Category.COSMETICS,
                () -> (c.getHatOpacity() - 0.15f) / 0.85f,
                t -> c.hatOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getHatOpacity() * 100f) + "%"));

        group("Плащи", "Capes", Category.COSMETICS);
        add(Item.expand("Плащи", "Capes", Category.COSMETICS, null, null,
                d -> { activeCosmeticTab = 2; c.capeStyle = Math.floorMod(c.capeStyle + d, SnowlessConfig.CAPE_STYLE_NAMES.length); c.save(); },
                c::getCapeStyleName, () -> c.capeColor, v -> { c.capeColor = v; c.save(); }));

        group("Предметы в руке", "Held Items", Category.COSMETICS);
        add(Item.expand("3D-Мечи", "3D Swords", Category.COSMETICS, null, null,
                d -> { activeCosmeticTab = 3; c.swordStyle = Math.floorMod(c.swordStyle + d, SnowlessConfig.SWORD_STYLE_NAMES.length); c.save(); },
                c::getSwordStyleName, () -> c.swordColor, v -> { c.swordColor = v; c.save(); }));
        add(Item.expand("3D-Яблоки", "3D Apples", Category.COSMETICS, null, null,
                d -> { activeCosmeticTab = 4; c.appleStyle = Math.floorMod(c.appleStyle + d, SnowlessConfig.APPLE_STYLE_NAMES.length); c.save(); },
                c::getAppleStyleName, () -> c.appleColor, v -> { c.appleColor = v; c.save(); }));

        // 4. РЕНДЕРИНГ
        group("Руки", "Hands", Category.RENDER);
        add(Item.expand("Неоновая обводка руки", "Hand Neon Outline", Category.RENDER,
                () -> c.handOutline, v -> { c.handOutline = v; c.save(); },
                null, null, () -> c.handOutlineColor, v -> { c.handOutlineColor = v; c.save(); }));
        add(Item.slider("Толщина обводки руки", "Hand Outline Width", Category.RENDER,
                () -> (c.getHandOutlineWidth() - 0.8f) / 3.2f,
                t -> c.handOutlineWidth = 0.8f + (float) t * 3.2f,
                () -> String.format(Locale.US, "%.1fpx", c.getHandOutlineWidth())));
        add(Item.expand("Анимация меча", "Sword Swing", Category.RENDER,
                () -> c.customSwing, v -> { c.customSwing = v; c.save(); },
                d -> { c.swingStyle = Math.floorMod(c.swingStyle + d, SnowlessConfig.SWING_STYLE_NAMES.length); c.save(); },
                c::getSwingStyleName, null, null));
        add(Item.toggle("ViewModel (Руки)", "ViewModel (Hands)", Category.RENDER,
                () -> c.viewModel, v -> { c.viewModel = v; c.save(); }));
        add(Item.slider("Отдаление рук", "Hand Distance", Category.RENDER,
                () -> c.getHandDistance() / 0.65f, t -> c.handDistance = (float) t * 0.65f,
                () -> String.format(Locale.US, "%.2f", c.getHandDistance())));
        add(Item.slider("Размер предметов", "Item Scale", Category.RENDER,
                () -> (c.getHandScale() - 0.50f) / 0.50f, t -> c.handScale = 0.50f + (float) t * 0.50f,
                () -> Math.round(c.getHandScale() * 100f) + "%"));

        group("Оверлеи", "Overlays", Category.RENDER);
        add(Item.expand("Подсветка блока (2 цвета)", "Block Overlay (2 Colors)", Category.RENDER,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); },
                null, null, () -> c.blockColorStart, v -> { c.blockColorStart = v; c.save(); })
                .withSecondColor(() -> c.blockColorEnd, v -> { c.blockColorEnd = v; c.save(); }));
        add(Item.toggle("Скрыть огонь", "No Fire Overlay", Category.RENDER, () -> c.noFireOverlay, v -> { c.noFireOverlay = v; c.save(); }));
        add(Item.toggle("Small Fire", "Small Fire", Category.RENDER, () -> c.smallFire, v -> { c.smallFire = v; c.save(); }));
        add(Item.toggle("Small Shield", "Small Shield", Category.RENDER, () -> c.smallShield, v -> { c.smallShield = v; c.save(); }));
        add(Item.toggle("Small Totem", "Small Totem", Category.RENDER, () -> c.smallTotem, v -> { c.smallTotem = v; c.save(); }));

        group("Производительность и камера", "Performance & Camera", Category.RENDER);
        add(Item.expand("Оптимизация FPS", "FPS Preset", Category.RENDER, null, null,
                d -> c.applyOptimizationPreset(c.optPreset + d), c::getOptPresetName, null, null));
        add(Item.toggle("Скрыть за стенами", "Occlusion Culling", Category.RENDER, () -> c.occlusionCulling, v -> { c.occlusionCulling = v; c.save(); }));
        add(Item.toggle("Камера осмотра (V)", "Inspect Camera (V)", Category.RENDER, () -> c.inspectCamera, v -> { c.inspectCamera = v; c.save(); }));

        // 5. ПОГОДА
        group("Осадки", "Precipitation", Category.WEATHER);
        add(Item.expand("Локальная погода", "Local Weather", Category.WEATHER,
                () -> c.weatherEnabled, v -> { c.weatherEnabled = v; c.save(); },
                d -> { c.weatherMode = Math.floorMod(c.weatherMode + d, SnowlessConfig.WEATHER_MODE_NAMES.length); c.save(); },
                c::getWeatherModeName, null, null));
        add(Item.slider("Интенсивность осадков", "Precipitation Density", Category.WEATHER,
                () -> (c.getWeatherIntensity() - 0.25f) / 1.25f,
                t -> c.weatherIntensity = 0.25f + (float) t * 1.25f,
                () -> Math.round(c.getWeatherIntensity() * 100f) + "%"));
        add(Item.toggle("Эффекты на экране (капли/блики)", "Screen Effects (Drops/Flare)", Category.WEATHER,
                () -> c.weatherScreenEffects, v -> { c.weatherScreenEffects = v; c.save(); }));
        add(Item.toggle("Следы на снегу", "Snow Footprints", Category.WEATHER,
                () -> c.snowFootprints, v -> { c.snowFootprints = v; c.save(); }));
        add(Item.toggle("Звук грома при грозе", "Thunder Sounds", Category.WEATHER,
                () -> c.weatherSounds, v -> { c.weatherSounds = v; c.save(); }));

        group("Небо", "Sky", Category.WEATHER);
        add(Item.expand("Своё небо", "Custom Sky", Category.WEATHER,
                () -> c.customSky, v -> { c.customSky = v; c.save(); },
                d -> { c.skyMode = Math.floorMod(c.skyMode + d, SnowlessConfig.SKY_MODE_NAMES.length); c.save(); },
                c::getSkyModeName, () -> c.skySolidColor,
                v -> { c.skySolidColor = v; c.customSky = true; if (c.getSkyMode() == 0) c.skyMode = 1; c.save(); }));
        // Выбор цвета сразу включает режим, который этот цвет использует (иначе в режиме «Погода» он не виден)
        add(Item.expand("Градиент неба: низ / середина", "Sky Gradient: Bot / Mid", Category.WEATHER,
                null, null, null, null,
                () -> c.skyGradColor1, v -> { c.skyGradColor1 = v; c.customSky = true; if (c.getSkyMode() < 2) c.skyMode = 2; c.save(); })
                .withSecondColor(() -> c.skyGradColor2, v -> { c.skyGradColor2 = v; c.customSky = true; if (c.getSkyMode() < 2) c.skyMode = 2; c.save(); }));
        add(Item.expand("Градиент неба: верх (3-й цвет)", "Sky Gradient: Top (Color 3)", Category.WEATHER,
                null, null, null, null,
                () -> c.skyGradColor3, v -> { c.skyGradColor3 = v; c.customSky = true; if (c.getSkyMode() < 2) c.skyMode = 2; c.save(); }));

        // 6. ВИДЕО
        group("Цветокоррекция", "Color Grading", Category.VIDEO);
        add(Item.slider("Насыщенность цветов", "Color Saturation", Category.VIDEO,
                () -> c.getVideoSaturation() / 2.20f,
                t -> c.videoSaturation = (float) t * 2.20f,
                () -> Math.round(c.getVideoSaturation() * 100f) + "%"));
        add(Item.slider("Контрастность", "Contrast", Category.VIDEO,
                () -> (c.getVideoContrast() - 0.60f) / 0.90f,
                t -> c.videoContrast = 0.60f + (float) t * 0.90f,
                () -> Math.round(c.getVideoContrast() * 100f) + "%"));
        add(Item.slider("Яркость кадра", "Brightness", Category.VIDEO,
                () -> (c.getVideoBrightness() - 0.65f) / 0.80f,
                t -> c.videoBrightness = 0.65f + (float) t * 0.80f,
                () -> Math.round(c.getVideoBrightness() * 100f) + "%"));
        add(Item.expand("Встроенные шейдеры", "Built-in Shaders", Category.VIDEO, null, null,
                d -> { c.videoShaderPreset = Math.floorMod(c.videoShaderPreset + d, SnowlessConfig.SHADER_PRESET_NAMES.length); c.save(); },
                c::getVideoShaderPresetName, null, null));
        add(Item.toggle("Виньетка", "Vignette", Category.VIDEO, () -> c.videoVignette, v -> { c.videoVignette = v; c.save(); }));

        group("Атмосфера", "Atmosphere", Category.VIDEO);
        add(Item.expand("Время суток", "Time of Day", Category.VIDEO, null, null,
                d -> { c.timeMode = Math.floorMod(c.timeMode + d, SnowlessConfig.TIME_MODE_NAMES.length); c.save(); },
                c::getTimeModeName, null, null));
        add(Item.toggle("Буревой свет", "Storm Lighting", Category.VIDEO, () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));

        group("Экран и качество", "Display & Quality", Category.VIDEO);
        add(Item.expand("Формат экрана", "Aspect Ratio", Category.VIDEO, null, null,
                d -> { c.aspect43 = !c.aspect43; c.save(); }, () -> c.aspect43 ? "4:3" : "16:9", null, null));
        add(Item.expand("Детализация 3D", "3D Detail", Category.VIDEO, null, null,
                d -> { c.visualQuality = Math.floorMod(c.visualQuality + d, SnowlessConfig.VISUAL_QUALITY_NAMES.length); c.save(); },
                c::getVisualQualityName, null, null));
        add(Item.toggle("Тени сущностей", "Entity Shadows", Category.VIDEO, () -> c.entityShadows, v -> { c.entityShadows = v; c.syncMinecraftVideoOptions(); c.save(); }));
        add(Item.toggle("Облака Minecraft", "Vanilla Clouds", Category.VIDEO, () -> c.vanillaClouds, v -> { c.vanillaClouds = v; c.syncMinecraftVideoOptions(); c.save(); }));

        // 7. МИР
        group("Видимость", "Visibility", Category.WORLD);
        add(Item.toggle("Яркость в пещерах (Fullbright)", "Cave Fullbright", Category.WORLD,
                () -> c.fullbright, v -> { c.fullbright = v; c.save(); }));
        add(Item.toggle("Убрать туман в воде/лаве", "Clear Water/Lava Fog", Category.WORLD,
                () -> c.clearLiquidFog, v -> { c.clearLiquidFog = v; c.save(); }));
        add(Item.toggle("Поиск данжей и спавнеров", "Dungeons & Spawners HUD", Category.WORLD,
                () -> c.structureTracker, v -> { c.structureTracker = v; c.save(); }));

        group("X-Ray", "X-Ray", Category.WORLD);
        add(Item.toggle("X-Ray (руды и данжи)", "X-Ray (Ores & Dungeons)", Category.WORLD,
                XRayController::isEnabled, v -> XRayController.setEnabled(v, MinecraftClient.getInstance(), false)));
        add(Item.toggle("X-Ray: данжи и дерево", "X-Ray: Dungeons & Wood", Category.WORLD,
                () -> c.xrayShowDungeons, v -> { c.xrayShowDungeons = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть уголь", "X-Ray: Hide Coal", Category.WORLD,
                () -> c.xrayHideCoal, v -> { c.xrayHideCoal = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть медь", "X-Ray: Hide Copper", Category.WORLD,
                () -> c.xrayHideCopper, v -> { c.xrayHideCopper = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть железо", "X-Ray: Hide Iron", Category.WORLD,
                () -> c.xrayHideIron, v -> { c.xrayHideIron = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть золото", "X-Ray: Hide Gold", Category.WORLD,
                () -> c.xrayHideGold, v -> { c.xrayHideGold = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть редстоун", "X-Ray: Hide Redstone", Category.WORLD,
                () -> c.xrayHideRedstone, v -> { c.xrayHideRedstone = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть лазурит", "X-Ray: Hide Lapis", Category.WORLD,
                () -> c.xrayHideLapis, v -> { c.xrayHideLapis = v; c.save(); XRayController.reloadChunksIfEnabled(); }));
        add(Item.toggle("X-Ray: скрыть кварц", "X-Ray: Hide Quartz", Category.WORLD,
                () -> c.xrayHideQuartz, v -> { c.xrayHideQuartz = v; c.save(); XRayController.reloadChunksIfEnabled(); }));

        group("Частицы", "Particles", Category.WORLD);
        add(Item.expand("Частицы в мире", "World Particles", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); },
                d -> { c.particleStyle = Math.floorMod(c.particleStyle + d, SnowlessConfig.PARTICLE_STYLE_NAMES.length); c.save(); },
                c::getParticleStyleName, () -> c.particleColor, v -> { c.particleColor = v; c.save(); }));
        add(Item.slider("Количество частиц", "Particle Count", Category.WORLD,
                () -> c.getAmbientParticleCount() / 100.0,
                t -> c.ambientParticleCount = (int) Math.round(t * 100.0),
                () -> c.getAmbientParticleCount() == 0 ? Lang.tr("Выкл", "Off") : String.valueOf(c.getAmbientParticleCount())));

        group("Туман", "Fog", Category.WORLD);
        add(Item.expand("Густой туман", "Custom Fog", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; c.save(); },
                null, null, () -> c.fogColor, v -> { c.fogColor = v; c.save(); }));
        add(Item.slider("Старт тумана", "Fog Start", Category.WORLD,
                () -> (c.fogStartPct - 0.05f) / 0.80f,
                t -> { c.fogStartPct = 0.05f + (float) t * 0.80f; if (c.fogEndPct < c.fogStartPct + 0.12f) c.fogEndPct = Math.min(1f, c.fogStartPct + 0.12f); },
                () -> Math.round(c.fogStartPct * 100f) + "%"));
        add(Item.slider("Конец тумана", "Fog End", Category.WORLD,
                () -> (c.fogEndPct - 0.30f) / 0.70f, t -> c.fogEndPct = 0.30f + (float) t * 0.70f,
                () -> Math.round(c.fogEndPct * 100f) + "%"));

        // 8. ЗВУК
        group("Шаги", "Footsteps", Category.SOUND);
        add(Item.toggle("Хруст снега при ходьбе", "Snow Footsteps", Category.SOUND, () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));
        add(Item.slider("Громкость шагов", "Footstep Volume", Category.SOUND,
                () -> (c.getSnowStepVolume() - 0.05f) / 0.95f, t -> c.snowStepVolume = 0.05f + (float) t * 0.95f,
                () -> Math.round(c.getSnowStepVolume() * 100f) + "%"));

        group("Удары", "Hits", Category.SOUND);
        add(Item.expand("Звук при ударе", "Hit Sound", Category.SOUND, null, null,
                d -> { c.hitSoundStyle = Math.floorMod(c.hitSoundStyle + d, SnowlessConfig.HIT_SOUND_NAMES.length); c.save(); },
                c::getHitSoundStyleName, null, null));
        add(Item.slider("Громкость удара", "Hit Sound Volume", Category.SOUND,
                () -> (c.getHitSoundVolume() - 0.05f) / 0.95f, t -> c.hitSoundVolume = 0.05f + (float) t * 0.95f,
                () -> Math.round(c.getHitSoundVolume() * 100f) + "%"));

        group("Интерфейс", "Interface", Category.SOUND);
        add(Item.toggle("Звук кликов меню", "Menu Click Sound", Category.SOUND, () -> c.uiClickSounds, v -> { c.uiClickSounds = v; c.save(); }));

        // 9. БИНДЫ
        group("Меню и утилиты", "Menu & Utilities", Category.BINDS);
        add(Item.bind("Открыть меню", "Open Menu", Category.BINDS, () -> c.keyGui, k -> { c.keyGui = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("X-Ray (руды/данжи)", "X-Ray (Ores/Dungeons)", Category.BINDS, () -> c.keyXray, k -> { c.keyXray = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Зум", "Zoom", Category.BINDS, () -> c.keyZoom, k -> { c.keyZoom = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Колесо свапа", "Swap Wheel", Category.BINDS, () -> c.keySwap, k -> { c.keySwap = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Камера осмотра", "Inspect Camera", Category.BINDS, () -> c.keyInspect, k -> { c.keyInspect = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));

        group("Таргет", "Target", Category.BINDS);
        add(Item.bind("КД таргета (HUD)", "Target CD (HUD)", Category.BINDS, () -> c.keyTargetCd, k -> { c.keyTargetCd = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Инвентарь таргета", "Target Inventory", Category.BINDS, () -> c.keyTargetInv, k -> { c.keyTargetInv = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Советник (HUD)", "Advisor (HUD)", Category.BINDS, () -> c.keyAdvisor, k -> { c.keyAdvisor = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));

        group("Программы", "Programs", Category.BINDS);
        add(Item.bind("FlexAura", "FlexAura", Category.BINDS, () -> c.keyFlexAura, k -> { c.keyFlexAura = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Impact Mode", "Impact Mode", Category.BINDS, () -> c.keyImpact, k -> { c.keyImpact = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Панель Impact", "Impact Panel", Category.BINDS, () -> c.keyCursor, k -> { c.keyCursor = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Crush Aura", "Crush Aura", Category.BINDS, () -> c.keyCrushAura, k -> { c.keyCrushAura = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));

        // 10. ПРОГРАММЫ
        group("FlexAura", "FlexAura", Category.PROGRAMS);
        add(Item.toggle("FlexAura", "FlexAura", Category.PROGRAMS, FlexAuraController::isEnabled,
                v -> { if (v != FlexAuraController.isEnabled()) FlexAuraController.toggle(MinecraftClient.getInstance()); }));
        add(Item.slider("FlexAura: дистанция", "FlexAura: Action Reach", Category.PROGRAMS,
                () -> (c.getFlexRange() - 2.50f) / 0.50f, t -> c.flexRange = 2.50f + (float) t * 0.50f,
                () -> String.format(Locale.US, "%.2f", c.getFlexRange())));
        add(Item.slider("FlexAura: радиус захвата", "FlexAura: Scan Radius", Category.PROGRAMS,
                () -> (c.getFlexScanRange() - 3.0f) / 3.0f, t -> c.flexScanRange = 3.0f + (float) t * 3.0f,
                () -> String.format(Locale.US, "%.1f", c.getFlexScanRange())));
        add(Item.slider("FlexAura: сектор", "FlexAura: Sector FOV", Category.PROGRAMS,
                () -> (c.getFlexFov() - 30f) / 330f, t -> c.flexFov = 30f + (float) t * 330f,
                () -> Math.round(c.getFlexFov()) + "°"));
        add(Item.slider("FlexAura: плавность", "FlexAura: Smoothness", Category.PROGRAMS,
                () -> (c.getFlexSmooth() - 0.20f) / 0.80f, t -> c.flexSmooth = 0.20f + (float) t * 0.80f,
                () -> Math.round(c.getFlexSmooth() * 100f) + "%"));
        add(Item.toggle("FlexAura: умные криты", "FlexAura: Smart Crits", Category.PROGRAMS,
                () -> c.flexSmartTiming, v -> { c.flexSmartTiming = v; c.save(); }));
        add(Item.toggle("FlexAura: перекрит (откид.)", "FlexAura: Recrit (Knockback)", Category.PROGRAMS,
                () -> c.flexRecrit, v -> { c.flexRecrit = v; c.save(); }));
        add(Item.toggle("FlexAura: сброс спринта (W-tap)", "FlexAura: Sprint Reset (W-tap)", Category.PROGRAMS,
                () -> c.flexSprintReset, v -> { c.flexSprintReset = v; c.save(); }));
        add(Item.toggle("FlexAura: авто-прыжок под КД", "FlexAura: Auto-Jump (CD)", Category.PROGRAMS,
                () -> c.flexAutoJump, v -> { c.flexAutoJump = v; c.save(); }));
        add(Item.toggle("FlexAura: синхр. движения", "FlexAura: Motion Sync", Category.PROGRAMS,
                () -> c.flexMotionSync, v -> { c.flexMotionSync = v; c.save(); }));
        add(Item.toggle("FlexAura: проверка линии", "FlexAura: Line Check", Category.PROGRAMS,
                () -> c.flexLineCheck, v -> { c.flexLineCheck = v; c.save(); }));
        add(Item.toggle("FlexAura: фильтр целей", "FlexAura: Entity Filter", Category.PROGRAMS,
                () -> c.flexEntityFilter, v -> { c.flexEntityFilter = v; c.save(); }));
        add(Item.toggle("FlexAura: пауза при действии", "FlexAura: Pause on Use", Category.PROGRAMS,
                () -> c.flexPauseOnUse, v -> { c.flexPauseOnUse = v; c.save(); }));
        add(Item.toggle("FlexAura: включать мобов", "FlexAura: Include Mobs", Category.PROGRAMS,
                () -> c.flexTargetMobs, v -> { c.flexTargetMobs = v; c.save(); }));

        group("Impact Mode", "Impact Mode", Category.PROGRAMS);
        add(Item.toggle("Impact Mode", "Impact Mode", Category.PROGRAMS, ImpactModeController::isEnabled,
                v -> { if (v != ImpactModeController.isEnabled()) ImpactModeController.toggle(MinecraftClient.getInstance()); }));
        add(Item.expand("Шаблон Impact Mode", "Impact Preset", Category.PROGRAMS, null, null,
                d -> c.applyImpactPreset(c.impactPreset + d), c::getImpactPresetName, null, null));
        add(Item.action("Быстрая панель Impact", "Quick Impact Panel", Category.PROGRAMS,
                () -> Lang.tr("Открыть", "Open"),
                () -> MinecraftClient.getInstance().setScreen(new ImpactOverlayScreen())));
        add(Item.toggle("Impact: автокомбо", "Impact: Auto-Combo", Category.PROGRAMS,
                () -> c.impactAutoAttack, v -> { c.impactAutoAttack = v; c.save(); }));
        add(Item.toggle("Impact: автокрит (посадка)", "Impact: Auto-Crit (Landing)", Category.PROGRAMS,
                () -> c.impactAutoCrit, v -> { c.impactAutoCrit = v; c.save(); }));
        add(Item.toggle("Impact: перекрит (откид.)", "Impact: Recrit (Knockback)", Category.PROGRAMS,
                () -> c.impactRecrit, v -> { c.impactRecrit = v; c.save(); }));
        add(Item.toggle("Impact: сброс спринта (крит)", "Impact: Crit Sprint Reset", Category.PROGRAMS,
                () -> c.impactSprintReset, v -> { c.impactSprintReset = v; c.save(); }));
        add(Item.slider("Impact: мин. КД крита", "Impact: Min Crit CD", Category.PROGRAMS,
                () -> (c.getImpactCritMinCd() - 0.90f) / 0.10f,
                t -> c.impactCritMinCd = 0.90f + (float) t * 0.10f,
                () -> Math.round(c.getImpactCritMinCd() * 100f) + "%"));
        add(Item.slider("Impact: скорость доводки", "Impact: Aim Smooth", Category.PROGRAMS,
                () -> (c.getImpactSmooth() - 0.20f) / 0.80f, t -> c.impactSmooth = 0.20f + (float) t * 0.80f,
                () -> Math.round(c.getImpactSmooth() * 100f) + "%"));
        add(Item.slider("Impact: сенса / резкость", "Impact: Aim Sharpness", Category.PROGRAMS,
                () -> (c.getImpactSens() - 0.50f) / 2.0f, t -> c.impactSens = 0.50f + (float) t * 2.0f,
                () -> String.format(Locale.US, "%.2fx", c.getImpactSens())));
        add(Item.slider("Impact: реакция (мс)", "Impact: Reaction (ms)", Category.PROGRAMS,
                () -> c.getImpactReactionMs() / 250.0, t -> c.impactReactionMs = (int) Math.round(t * 250.0),
                () -> c.getImpactReactionMs() + "ms"));
        add(Item.slider("Impact: дистанция захвата", "Impact: Scan Range", Category.PROGRAMS,
                () -> (c.getImpactRange() - 3.0f) / 3.0f, t -> c.impactRange = 3.0f + (float) t * 3.0f,
                () -> String.format(Locale.US, "%.1f", c.getImpactRange())));
        add(Item.slider("Impact: сектор FOV", "Impact: Sector FOV", Category.PROGRAMS,
                () -> (c.getImpactFov() - 30.0f) / 150.0f, t -> c.impactFov = 30.0f + (float) t * 150.0f,
                () -> Math.round(c.getImpactFov()) + "°"));
        add(Item.slider("Impact: срыв мышью", "Impact: Mouse Override", Category.PROGRAMS,
                () -> (c.getImpactOverrideThreshold() - 15.0f) / 105.0f,
                t -> c.impactOverrideThreshold = 15.0f + (float) t * 105.0f,
                () -> String.valueOf(Math.round(c.getImpactOverrideThreshold()))));
        add(Item.toggle("Impact: цели мобы", "Impact: Target Mobs", Category.PROGRAMS,
                () -> c.impactTargetMobs, v -> { c.impactTargetMobs = v; c.save(); }));
        add(Item.toggle("Impact: анти-бот (Tab)", "Impact: Anti-Bot (Tab)", Category.PROGRAMS,
                () -> c.impactAntiBot, v -> { c.impactAntiBot = v; c.save(); }));
        add(Item.toggle("Impact: живой шум", "Impact: Organic Noise", Category.PROGRAMS,
                () -> c.impactOrganicNoise, v -> { c.impactOrganicNoise = v; c.save(); }));
        add(Item.toggle("Impact: проверка стен", "Impact: Wall Check", Category.PROGRAMS,
                () -> c.impactWallCheck, v -> { c.impactWallCheck = v; c.save(); }));
        add(Item.toggle("Impact: пауза еда/щит", "Impact: Pause on Use", Category.PROGRAMS,
                () -> c.impactPauseOnUse, v -> { c.impactPauseOnUse = v; c.save(); }));
        add(Item.toggle("Impact: окно нокбэка", "Impact: Knockback Window", Category.PROGRAMS,
                () -> c.impactKnockbackPause, v -> { c.impactKnockbackPause = v; c.save(); }));

        group("Crush Aura", "Crush Aura", Category.PROGRAMS);
        add(Item.toggle("Crush Aura", "Crush Aura", Category.PROGRAMS, CrushAuraController::isEnabled,
                v -> { if (v != CrushAuraController.isEnabled()) CrushAuraController.toggle(MinecraftClient.getInstance()); }));
        add(Item.slider("Crush FOV", "Crush FOV", Category.PROGRAMS,
                () -> (c.getCrushAuraFov() - 15f) / 60f, t -> c.crushAuraFov = 15f + (float) t * 60f,
                () -> Math.round(c.getCrushAuraFov()) + "°"));
        add(Item.toggle("Авто-крит (зажми ЛКМ)", "Hold Auto-Crit", Category.PROGRAMS, () -> c.autoCritHold, v -> { c.autoCritHold = v; c.save(); }));

        group("Помощники", "Helpers", Category.PROGRAMS);
        add(Item.expand("Дым стрел и предикт", "Arrow Smoke & Bow", Category.PROGRAMS,
                () -> c.arrowSmokeTrail, v -> { c.arrowSmokeTrail = v; c.bowTrajectory = v; c.save(); },
                null, null, () -> c.arrowSmokeColor, v -> { c.arrowSmokeColor = v; c.save(); }));
        add(Item.toggle("Предикт зелий + FunTime", "Potions & FunTime", Category.PROGRAMS,
                () -> c.funtimeHelpers, v -> { c.funtimeHelpers = v; c.potionTrajectory = v; c.save(); }));
        add(Item.toggle("Траектория перлов", "Pearl Trajectory", Category.PROGRAMS,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.pearlTrails = v; c.save(); }));
        add(Item.toggle("Авто-тотем", "Auto-Totem", Category.PROGRAMS, () -> c.autoTotem, v -> { c.autoTotem = v; c.save(); }));
        add(Item.slider("Порог авто-тотема", "Auto-Totem HP", Category.PROGRAMS,
                () -> (c.getAutoTotemHealth() - 2f) / 14f, t -> c.autoTotemHealth = 2f + (float) t * 14f,
                () -> Math.round(c.getAutoTotemHealth()) + " HP"));
        add(Item.toggle("Автобег", "Auto-Sprint", Category.PROGRAMS, () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));
    }

    // {px, py, w, h, sideW, headH, contentX, contentW, listY0, viewH}
    private float[] layout() {
        float w = Math.min(480f, this.width - 24f);
        float h = Math.min(320f, this.height - 18f);
        float px = (this.width - w) * 0.5f;
        float py = (this.height - h) * 0.5f;
        float sideW = Math.min(106f, w * 0.24f);
        float headH = 30f;
        float contentX = px + sideW + 10f;
        float contentW = w - sideW - 19f;
        float listY0 = py + headH + 6f;
        float viewH = h - headH - 12f;
        return new float[]{px, py, w, h, sideW, headH, contentX, contentW, listY0, viewH};
    }

    // {catY0, catStep, catH, langY}
    private static float[] navLayout(float py, float ph, int count) {
        float catY0 = py + 31f;
        float langY = py + ph - 23f;
        float catStep = Math.min(20f, (langY - catY0 - 5f) / count);
        float catH = Math.min(17.5f, catStep - 1.5f);
        return new float[]{catY0, catStep, catH, langY};
    }

    // {x, y, w, h}
    private static float[] searchRect(float px, float py, float pw, float contentW) {
        float sW = Math.min(110f, contentW * 0.40f);
        return new float[]{px + pw - sW - 10f, py + 6.5f, sW, 16.5f};
    }

    private List<View> getViews(Category cat, String q) {
        String s = q.trim().toLowerCase(Locale.ROOT);
        List<View> out = new ArrayList<>();
        for (Group g : groups) {
            if (s.isEmpty()) {
                if (g.cat == cat) out.add(new View(g, g.items));
                continue;
            }
            if (g.ru.toLowerCase(Locale.ROOT).contains(s) || g.en.toLowerCase(Locale.ROOT).contains(s)) {
                out.add(new View(g, g.items));
                continue;
            }
            List<Item> match = new ArrayList<>();
            for (Item i : g.items) {
                if (i.ru.toLowerCase(Locale.ROOT).contains(s) || i.en.toLowerCase(Locale.ROOT).contains(s)) match.add(i);
            }
            if (!match.isEmpty()) out.add(new View(g, match));
        }
        return out;
    }

    private static float bodyHeight(List<Item> list) {
        if (list.isEmpty()) return 0f;
        float h = BODY_PAD_T + BODY_PAD_B - GAP;
        for (Item it : list) h += CARD_H + it.extraHeight() * it.expandAnim + GAP;
        return h;
    }

    private void toggleGroup(Group g) {
        g.open = !g.open;
        OPEN_STATE.put(g.key, g.open);
        if (!g.open) {
            if (expanded != null && g.items.contains(expanded)) { expanded = null; dragPickerPart = 0; }
            if (listenBind != null && g.items.contains(listenBind)) listenBind = null;
            if (dragSlider != null && g.items.contains(dragSlider)) dragSlider = null;
        }
    }

    private static float approach(float cur, float target, float speed, float dt) {
        float v = GlassUi.smooth(cur, target, speed, dt);
        return Math.abs(target - v) < 0.002f ? target : v;
    }

    private void syncPickerFrom(Item item) {
        if (item == null || item.colorGet == null) return;
        int col = item.activeColor();
        float[] hsv = GlassUi.rgbToHsv(col & 0x00FFFFFF);
        pHue = hsv[0]; pSat = hsv[1]; pVal = hsv[2];
        pAlpha = ((col >>> 24) & 0xFF) / 255f;
    }

    private void playClick() {
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.uiClickSounds) {
            MinecraftClient.getInstance().getSoundManager().play(
                    PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.25f, 0.22f));
        }
    }

    private void requestClose() {
        closing = true; dragSlider = null; listenBind = null; dragPickerPart = 0; searchFocus = false;
    }

    // Размытие мира за окном (штатный блюр игры, сила — из настройки «Размытие фона меню»)
    private void applyFrostedBackdrop() {
        try {
            this.applyBlur();
        } catch (RuntimeException ignored) {
        }
    }

    private static void scissor(DrawContext ctx, float x1, float y1, float x2, float y2) {
        int sx1 = (int) Math.floor(x1), sy1 = (int) Math.floor(y1);
        int sx2 = (int) Math.ceil(x2), sy2 = (int) Math.ceil(y2);
        ctx.enableScissor(sx1, sy1, Math.max(sx1, sx2), Math.max(sy1, sy2));
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float d) {}

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;

        if (closing) {
            openAnim = Math.max(0f, openAnim - dt * 9.5f);
            if (openAnim <= 0.01f) { super.close(); return; }
        } else {
            openAnim = Math.min(1f, openAnim + dt * 7.2f);
        }

        applyFrostedBackdrop();

        float ease = GlassUi.easeOutCubic(openAnim);
        float scale = 0.93f + 0.07f * ease;

        if (tabAnim < 1f) { tabAnim = Math.min(1f, tabAnim + dt * 6.8f); if (tabAnim >= 1f) outgoing = null; }
        float tabEase = GlassUi.easeOutCubic(tabAnim);
        pillIdx = GlassUi.smooth(pillIdx, selected.ordinal(), 18f, dt);
        langAnim = GlassUi.smooth(langAnim, Lang.isEn() ? 1f : 0f, 16f, dt);
        searchAnim = GlassUi.smooth(searchAnim, searchFocus ? 1f : 0f, 15f, dt);

        int accent = SnowlessClient.CONFIG.getUiAccent();
        int accentBright = GlassUi.brighten(accent, 0.34f);
        int accentDark = GlassUi.darken(accent, 0.56f);
        int glass = SnowlessClient.CONFIG.menuGlassColor;
        float glassOp = Math.max(0.45f, ((glass >>> 24) & 0xFF) / 255f);
        int glassRgb = glass & 0x00FFFFFF;

        ctx.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x4A05070C, ease));

        float[] L = layout();
        float px = L[0], py = L[1], pw = L[2], ph = L[3], sideW = L[4], headH = L[5];
        float contentX = L[6], contentW = L[7], listY0 = L[8], viewH = L[9];

        float cx = px + pw * 0.5f, cy = py + ph * 0.5f;
        float offY = (1f - ease) * 8f;

        ctx.getMatrices().push();
        ctx.getMatrices().translate(cx, cy + offY, 0f);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-cx, -cy, 0f);

        // Окно: полупрозрачное «матовое стекло» поверх размытого мира
        GlassUi.drawSoftShadow(ctx, px, py, pw, ph, 13f, 14f, GlassUi.applyAlpha(0x90000000, ease));
        GlassUi.drawRoundedGradient(ctx, px, py, pw, ph, 13f,
                GlassUi.applyAlpha((Math.round(glassOp * 205) << 24) | glassRgb, ease),
                GlassUi.applyAlpha((Math.round(glassOp * 226) << 24) | GlassUi.darken(glassRgb, 0.72f), ease));
        GlassUi.drawRoundedGradient(ctx, px, py, pw, ph * 0.42f, 13f, GlassUi.applyAlpha(0x14FFFFFF, ease), 0x00FFFFFF);
        GlassUi.drawGlowCircle(ctx, px + 44f, py + 22f, 70f, GlassUi.applyAlpha(0x1E000000 | accent, ease));
        GlassUi.drawRoundedOutline(ctx, px, py, pw, ph, 13f, 0.9f, GlassUi.applyAlpha(0x2EFFFFFF, ease));
        GlassUi.drawTopHighlight(ctx, px, py, pw, 13f, GlassUi.applyAlpha(0x3AFFFFFF, ease));

        renderSidebar(ctx, px, py, ph, sideW, mouseX, mouseY, ease, dt, accent, accentBright, accentDark);

        // Шапка правой панели
        boolean searching = !search.isEmpty();
        GlassUi.drawRoundedHorizontalGradient(ctx, contentX, py + headH, contentW, 0.7f, 0f,
                GlassUi.applyAlpha(0x22FFFFFF, ease), GlassUi.applyAlpha(0x04FFFFFF, ease));
        String hTitle = searching ? Lang.tr("Поиск", "Search") : selected.title();
        GlassUi.drawText(ctx, this.textRenderer, hTitle, contentX + 1f, py + 11f, GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.82f);

        float[] S = searchRect(px, py, pw, contentW);
        float sX = S[0], sY = S[1], sW = S[2], sH = S[3];
        GlassUi.drawRoundedRect(ctx, sX, sY, sW, sH, 4.8f, GlassUi.applyAlpha(GlassUi.lerpColor(0x88131720, 0xBC1B2230, searchAnim), ease));
        GlassUi.drawRoundedOutline(ctx, sX, sY, sW, sH, 4.8f, 0.75f, GlassUi.applyAlpha(GlassUi.lerpColor(0x1EFFFFFF, 0x88000000 | accent, searchAnim), ease));
        boolean blink = searchFocus && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String sTxt = search.isEmpty() && !searchFocus ? Lang.tr("Поиск...", "Search...") : search + (blink ? "|" : "");
        GlassUi.drawText(ctx, this.textRenderer, sTxt, sX + 6f, sY + 4.9f,
                GlassUi.applyAlpha(search.isEmpty() && !searchFocus ? 0xFF6B7488 : 0xFFF0F4FC, ease), 0.64f);

        // Предварительный проход: анимации подкаталогов и полная высота списка
        List<View> views = getViews(selected, search);
        float totalH = 2f;
        for (View v : views) {
            Group g = v.group();
            g.anim = approach(g.anim, (searching || g.open) ? 1f : 0f, 13f, dt);
            for (Item it : v.items()) {
                it.expandAnim = GlassUi.smooth(it.expandAnim, (it == expanded) ? 1f : 0f, 14f, dt);
                it.carAnim = Math.min(1f, it.carAnim + dt * 7.5f);
            }
            totalH += HEAD_H + bodyHeight(v.items()) * g.anim + GROUP_GAP;
        }
        float maxScroll = Math.max(0f, totalH - viewH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        float prevS = scrollY;
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);
        scrollBarA = GlassUi.smooth(scrollBarA, maxScroll > 1f ? (Math.abs(scrollY - prevS) > 0.05f ? 0.92f : 0.30f) : 0f, 10f, dt);

        float listB = listY0 + viewH;
        float cardW = contentW - 5f;
        boolean inView = !closing && isInside(mouseX, mouseY, contentX - 2f, listY0 - 2f, contentW + 4f, viewH + 4f);
        scissor(ctx, contentX - 3f, listY0 - 1f, px + pw - 5f, listB + 1f);

        if (outgoing != null && tabAnim < 0.99f) {
            renderGroups(ctx, getViews(outgoing, ""), contentX, listY0 - slideDir * 9f * tabEase - outScroll,
                    listY0, listB, cardW, mouseX, mouseY, false, ease * (1f - tabEase), dt,
                    accent, accentBright, accentDark, false, false);
        }
        renderGroups(ctx, views, contentX, listY0 + slideDir * 10f * (1f - tabEase) - scrollY,
                listY0, listB, cardW, mouseX, mouseY, inView, ease * tabEase, dt,
                accent, accentBright, accentDark, true, searching);

        if (searching && views.isEmpty()) {
            String none = Lang.tr("Ничего не найдено", "Nothing found");
            float nw = GlassUi.getTextWidth(this.textRenderer, none, 0.70f);
            GlassUi.drawText(ctx, this.textRenderer, none, contentX + (contentW - nw) * 0.5f, listY0 + 26f,
                    GlassUi.applyAlpha(0xFF7C879C, ease), 0.70f);
        }

        ctx.disableScissor();

        if (scrollBarA > 0.01f && maxScroll > 1f) {
            float sbX = px + pw - 6.8f;
            float thumbH = Math.max(18f, viewH * Math.max(0.18f, viewH / (viewH + maxScroll)));
            float thumbY = listY0 + (scrollY / maxScroll) * (viewH - thumbH);
            GlassUi.drawRoundedRect(ctx, sbX, listY0, 2f, viewH, 1f, GlassUi.applyAlpha(0x18FFFFFF, ease * scrollBarA));
            GlassUi.drawRoundedRect(ctx, sbX, thumbY, 2f, thumbH, 1f, GlassUi.applyAlpha(0xCC000000 | accentBright, ease * scrollBarA));
        }

        ctx.getMatrices().pop();
    }

    private void renderSidebar(DrawContext ctx, float px, float py, float ph, float sideW, int mouseX, int mouseY,
                               float ease, float dt, int accent, int accentBright, int accentDark) {
        GlassUi.drawRoundedGradient(ctx, px + 5f, py + 5f, sideW - 5f, ph - 10f, 9f,
                GlassUi.applyAlpha(0x6A141824, ease), GlassUi.applyAlpha(0x7A0B0E16, ease));
        GlassUi.drawRoundedOutline(ctx, px + 5f, py + 5f, sideW - 5f, ph - 10f, 9f, 0.65f, GlassUi.applyAlpha(0x16FFFFFF, ease));

        GlassUi.drawGlowCircle(ctx, px + 16f, py + 17f, 7.5f, GlassUi.applyAlpha(0x52000000 | accent, ease));
        GlassUi.drawCircle(ctx, px + 16f, py + 17f, 2.6f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        GlassUi.drawText(ctx, this.textRenderer, "Snowless", px + 23.5f, py + 13.2f, GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.80f);

        Category[] cats = Category.values();
        float[] N = navLayout(py, ph, cats.length);
        float catY0 = N[0], catStep = N[1], catH = N[2], langY = N[3];
        float navX = px + 8.5f, navW = sideW - 12f;

        if (search.isEmpty()) {
            float pillY = catY0 + pillIdx * catStep;
            GlassUi.drawRoundedHorizontalGradient(ctx, navX, pillY, navW, catH, 5.2f,
                    GlassUi.applyAlpha(0x3E000000 | accent, ease), GlassUi.applyAlpha(0x12000000 | accent, ease));
            GlassUi.drawRoundedOutline(ctx, navX, pillY, navW, catH, 5.2f, 0.7f, GlassUi.applyAlpha(0x55000000 | accent, ease));
            GlassUi.drawRoundedRect(ctx, navX + 0.5f, pillY + 3f, 2.1f, catH - 6f, 1f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        }

        for (int i = 0; i < cats.length; i++) {
            float ty = catY0 + i * catStep;
            boolean act = (cats[i] == selected && search.isEmpty());
            boolean hov = !closing && isInside(mouseX, mouseY, navX, ty, navW, catH);
            catHover[i] = GlassUi.smooth(catHover[i], hov && !act ? 1f : 0f, 15f, dt);
            if (catHover[i] > 0.01f) {
                GlassUi.drawRoundedRect(ctx, navX, ty, navW, catH, 5.2f, GlassUi.applyAlpha(0x16FFFFFF, ease * catHover[i]));
            }
            int tc = GlassUi.lerpColor(0xFF8E98AC, 0xFFFFFFFF, act ? 1f : catHover[i] * 0.55f);
            float shift = catHover[i] * 1.5f;
            GlassUi.drawText(ctx, this.textRenderer, cats[i].title(), px + 15f + shift, ty + (catH - 6.0f) * 0.5f, GlassUi.applyAlpha(tc, ease), 0.65f);
        }

        float langX = px + 9f, langW = sideW - 13f, langH = 15.0f;
        GlassUi.drawRoundedRect(ctx, langX, langY, langW, langH, 5f, GlassUi.applyAlpha(0x88151924, ease));
        GlassUi.drawRoundedOutline(ctx, langX, langY, langW, langH, 5f, 0.65f, GlassUi.applyAlpha(0x22FFFFFF, ease));
        float halfW = (langW - 3f) * 0.5f;
        float knX = langX + 1.5f + halfW * langAnim;
        GlassUi.drawRoundedHorizontalGradient(ctx, knX, langY + 1.5f, halfW, langH - 3f, 3.8f,
                GlassUi.applyAlpha(0xCC000000 | accentDark, ease), GlassUi.applyAlpha(0xEE000000 | accentBright, ease));
        float ruW = GlassUi.getTextWidth(this.textRenderer, "RU", 0.57f);
        float enW = GlassUi.getTextWidth(this.textRenderer, "ENG", 0.57f);
        GlassUi.drawText(ctx, this.textRenderer, "RU", langX + 1.5f + (halfW - ruW) * 0.5f, langY + 4.5f,
                GlassUi.applyAlpha(GlassUi.lerpColor(0xFFFFFFFF, 0xFF8C97AB, langAnim), ease), 0.57f);
        GlassUi.drawText(ctx, this.textRenderer, "ENG", langX + 1.5f + halfW + (halfW - enW) * 0.5f, langY + 4.5f,
                GlassUi.applyAlpha(GlassUi.lerpColor(0xFF8C97AB, 0xFFFFFFFF, langAnim), ease), 0.57f);
    }

    private void renderGroups(DrawContext ctx, List<View> views, float x, float startY, float clipT, float clipB,
                              float cardW, int mx, int my, boolean inter, float alpha, float dt,
                              int accent, int accentBright, int accentDark, boolean upd, boolean searching) {
        if (alpha <= 0.015f) return;
        float cy = startY;

        for (View v : views) {
            Group g = v.group();
            float bodyH = bodyHeight(v.items()) * g.anim;
            float blockH = HEAD_H + bodyH;
            boolean onScreen = cy + blockH >= clipT - 4f && cy <= clipB + 4f;
            if (upd) g.headY = cy;

            if (onScreen) {
                drawGroupHeader(ctx, v, x, cy, cardW, mx, my, inter && !searching, alpha, dt, accent, accentBright, searching);
            }

            float bodyTop = cy + HEAD_H;
            if (onScreen && g.anim > 0.01f && bodyH > 0.5f) {
                float visTop = Math.max(bodyTop, clipT);
                float visBot = Math.min(bodyTop + bodyH, clipB);
                boolean clip = g.anim < 0.995f;
                if (clip) scissor(ctx, x - 3f, bodyTop, x + cardW + 3f, bodyTop + bodyH);

                float bodyAlpha = alpha * Math.min(1f, g.anim * 1.4f);
                if (bodyH > 8f) {
                    GlassUi.drawRoundedRect(ctx, x + 2.6f, bodyTop + 3f, 1f, bodyH - 5f, 0.5f,
                            GlassUi.applyAlpha(0x34000000 | accent, bodyAlpha));
                }

                boolean itemInter = inter && my >= visTop && my <= visBot;
                float iy = bodyTop + BODY_PAD_T;
                float ix = x + INDENT, iw = cardW - INDENT;
                for (Item it : v.items()) {
                    float fullH = CARD_H + it.extraHeight() * it.expandAnim;
                    boolean drawn = iy + fullH >= visTop - 2f && iy <= visBot + 2f;
                    if (upd) {
                        it.laid = drawn;
                        it.layX = ix; it.layY = iy; it.layW = iw;
                        it.clipTop = visTop; it.clipBot = visBot;
                    }
                    if (drawn) {
                        renderItem(ctx, it, ix, iy, iw, mx, my, itemInter, bodyAlpha, dt, accent, accentBright, accentDark, upd);
                    }
                    iy += fullH + GAP;
                }

                if (clip) ctx.disableScissor();
            } else if (upd) {
                for (Item it : v.items()) it.laid = false;
            }

            cy += blockH + GROUP_GAP;
        }
    }

    private void drawGroupHeader(DrawContext ctx, View v, float x, float y, float w, int mx, int my, boolean inter,
                                 float alpha, float dt, int accent, int accentBright, boolean searching) {
        Group g = v.group();
        boolean hov = inter && isInside(mx, my, x, y, w, HEAD_H);
        g.hover = GlassUi.smooth(g.hover, hov ? 1f : 0f, 14f, dt);
        float open = g.anim;

        int top = GlassUi.lerpColor(0x5A1A2030, 0x7A222A3C, g.hover);
        int bot = GlassUi.lerpColor(0x64131824, 0x86192030, g.hover);
        int border = GlassUi.lerpColor(0x14FFFFFF, 0x50000000 | accent, Math.max(open * 0.6f, g.hover * 0.5f));
        GlassUi.drawRoundedGradient(ctx, x, y, w, HEAD_H, 6f, GlassUi.applyAlpha(top, alpha), GlassUi.applyAlpha(bot, alpha));
        GlassUi.drawRoundedOutline(ctx, x, y, w, HEAD_H, 6f, 0.7f, GlassUi.applyAlpha(border, alpha));

        int arrowCol = GlassUi.lerpColor(0xFF8E98AC, 0xFF000000 | accentBright, Math.max(open, g.hover));
        drawChevron(ctx, x + 10f, y + HEAD_H * 0.5f, open, GlassUi.applyAlpha(arrowCol, alpha));

        String title = searching ? g.cat.title() + " · " + g.title() : g.title();
        int titleCol = GlassUi.lerpColor(0xFFB4BED0, 0xFFF4F7FC, Math.max(open, g.hover * 0.6f));
        GlassUi.drawText(ctx, this.textRenderer, title, x + 19f, y + 6.4f, GlassUi.applyAlpha(titleCol, alpha), 0.68f);

        String cnt = String.valueOf(v.items().size());
        float cw = GlassUi.getTextWidth(this.textRenderer, cnt, 0.56f);
        float bw = Math.max(14f, cw + 8f), bh = HEAD_H - 9f;
        float bx = x + w - bw - 6f, by = y + 4.5f;
        GlassUi.drawRoundedRect(ctx, bx, by, bw, bh, 3.5f, GlassUi.applyAlpha(0x22FFFFFF, alpha));
        GlassUi.drawText(ctx, this.textRenderer, cnt, bx + (bw - cw) * 0.5f, by + 2.6f, GlassUi.applyAlpha(0xFF9AA6BA, alpha), 0.56f);
    }

    // Стрелка подкаталога: вправо (свёрнут) → вниз (раскрыт)
    private static void drawChevron(DrawContext ctx, float cx, float cy, float t, int color) {
        double ang = t * Math.PI * 0.5;
        float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
        float[][] p = {{-1.4f, -2.8f}, {1.6f, 0f}, {-1.4f, 2.8f}};
        float[] xs = new float[3], ys = new float[3];
        for (int i = 0; i < 3; i++) {
            xs[i] = cx + p[i][0] * cos - p[i][1] * sin;
            ys[i] = cy + p[i][0] * sin + p[i][1] * cos;
        }
        GlassUi.drawLine(ctx, xs[0], ys[0], xs[1], ys[1], 1.3f, color);
        GlassUi.drawLine(ctx, xs[1], ys[1], xs[2], ys[2], 1.3f, color);
        GlassUi.drawCircle(ctx, xs[1], ys[1], 0.65f, color);
    }

    private void renderItem(DrawContext ctx, Item it, float x, float cy, float cardW, int mx, int my, boolean inter,
                            float alpha, float dt, int accent, int accentBright, int accentDark, boolean upd) {
        float fullH = CARD_H + it.extraHeight() * it.expandAnim;
        boolean hasBool = it.boolGet != null;
        boolean on = !hasBool || it.boolGet.getAsBoolean();
        boolean hov = inter && (dragSlider == it || listenBind == it || isInside(mx, my, x, cy, cardW, fullH));

        it.toggleAnim = GlassUi.smooth(it.toggleAnim, on ? 1f : 0f, 15f, dt);
        it.hoverAnim = GlassUi.smooth(it.hoverAnim, hov ? 1f : 0f, 14f, dt);

        int bgT = GlassUi.lerpColor(0x9C141824, 0xC61C2232, it.hoverAnim);
        int bgB = GlassUi.lerpColor(0xAA0F121B, 0xD2151A26, it.hoverAnim);
        int border = (it == expanded || it == listenBind) ? (0x88000000 | accentBright)
                : GlassUi.lerpColor(0x18FFFFFF, 0x4E000000 | accent, Math.max(hasBool ? it.toggleAnim * 0.8f : 0f, it.hoverAnim * 0.5f));

        GlassUi.drawRoundedGradient(ctx, x, cy, cardW, fullH, 7f, GlassUi.applyAlpha(bgT, alpha), GlassUi.applyAlpha(bgB, alpha));
        GlassUi.drawRoundedOutline(ctx, x, cy, cardW, fullH, 7f, 0.72f, GlassUi.applyAlpha(border, alpha));
        GlassUi.drawTopHighlight(ctx, x, cy, cardW, 7f, GlassUi.applyAlpha(0x16FFFFFF, alpha));

        if (hasBool && it.toggleAnim > 0.02f) {
            GlassUi.drawRoundedRect(ctx, x + 1.3f, cy + 6f, 1.8f, CARD_H - 12f, 0.9f,
                    GlassUi.applyAlpha(0xEE000000 | accentBright, alpha * it.toggleAnim));
        }

        int titleCol = hasBool
                ? GlassUi.lerpColor(0xFF9EA8BC, 0xFFF7FAFF, Math.max(it.toggleAnim, it.hoverAnim * 0.55f))
                : GlassUi.lerpColor(0xFFD8E0EE, 0xFFFFFFFF, it.hoverAnim);
        GlassUi.drawText(ctx, this.textRenderer, it.label(), x + 9f, cy + 8.0f, GlassUi.applyAlpha(titleCol, alpha), 0.71f);

        if (it.kind == Kind.TOGGLE) {
            drawSwitch(ctx, x + cardW - 31f, cy + 5.7f, it.toggleAnim, alpha, accentDark, accentBright);
        } else if (it.kind == Kind.THEME) {
            // Превью темы: три цвета палитры + отметка активной
            if (SnowlessClient.CONFIG.lastTheme == it.themeIdx.getAsInt()) {
                GlassUi.drawRoundedOutline(ctx, x + 0.5f, cy + 0.5f, cardW - 1f, fullH - 1f, 7f, 1.1f,
                        GlassUi.applyAlpha(0xBB000000 | accentBright, alpha));
            }
            int[] prev = SnowlessClient.CONFIG.getThemePreview(it.themeIdx.getAsInt());
            float dx = x + cardW - 13f;
            for (int k = 2; k >= 0; k--) {
                GlassUi.drawCircle(ctx, dx, cy + CARD_H * 0.5f, 3.1f, GlassUi.applyAlpha(0xFF000000 | prev[k], alpha));
                GlassUi.drawRing(ctx, dx, cy + CARD_H * 0.5f, 3.9f, 0.6f, GlassUi.applyAlpha(0x55FFFFFF, alpha));
                dx -= 10f;
            }
        } else if (it.kind == Kind.SLIDER) {
            float tv = (float) Math.max(0.0, Math.min(1.0, it.slideGet.getAsDouble()));
            it.slideDisp = GlassUi.smooth(it.slideDisp, tv, 22f, dt);
            String vl = it.valLbl.get();
            float tw = GlassUi.getTextWidth(this.textRenderer, vl, 0.62f);
            float trW = Math.max(52f, Math.min(82f, cardW * 0.32f));
            float trX = x + cardW - trW - 8.5f, trY = cy + (CARD_H - 4f) * 0.5f;
            if (upd) { it.trackX = trX; it.trackW = trW; }
            GlassUi.drawText(ctx, this.textRenderer, vl, trX - tw - 6f, cy + 8.1f, GlassUi.applyAlpha(0xFF9CA8BC, alpha), 0.62f);
            GlassUi.drawRoundedRect(ctx, trX, trY, trW, 4f, 2f, GlassUi.applyAlpha(0xFF181C28, alpha));
            if (it.slideDisp > 0.005f) {
                GlassUi.drawRoundedHorizontalGradient(ctx, trX, trY, Math.max(4f, trW * it.slideDisp), 4f, 2f,
                        GlassUi.applyAlpha(0xFF000000 | accentDark, alpha), GlassUi.applyAlpha(0xFF000000 | accentBright, alpha));
            }
            GlassUi.drawCircle(ctx, trX + trW * it.slideDisp, trY + 2f, 3.3f, GlassUi.applyAlpha(0xFFFFFFFF, alpha));
        } else if (it.kind == Kind.BIND || it.kind == Kind.ACTION) {
            boolean lis = (it == listenBind);
            String lbl = it.kind == Kind.ACTION ? it.valLbl.get()
                    : (lis ? Lang.tr("Нажми...", "Press...") : SnowlessClient.getKeyDisplayName(it.keyGet.getAsInt()));
            float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.63f);
            float bw = Math.max(46f, tw + 14f);
            float bx = x + cardW - bw - 8f, by = cy + 4.0f;
            GlassUi.drawRoundedHorizontalGradient(ctx, bx, by, bw, 15f, 4.5f,
                    GlassUi.applyAlpha(lis ? (0x55000000 | accent) : (0x2A000000 | accentDark), alpha),
                    GlassUi.applyAlpha(lis ? (0x78000000 | accentBright) : (0x46000000 | accent), alpha));
            GlassUi.drawRoundedOutline(ctx, bx, by, bw, 15f, 4.5f, 0.7f, GlassUi.applyAlpha(lis ? 0xFFFFFFFF : (0x75000000 | accentBright), alpha));
            GlassUi.drawText(ctx, this.textRenderer, lbl, bx + (bw - tw) * 0.5f, by + 4.3f, GlassUi.applyAlpha(0xFFFFFFFF, alpha), 0.63f);
        } else if (it.kind == Kind.EXPAND) {
            float rx = x + cardW - 9f;
            if (hasBool) {
                rx -= 23f;
                drawSwitch(ctx, rx, cy + 5.7f, it.toggleAnim, alpha, accentDark, accentBright);
                rx -= 7f;
            }
            if (it.colorGet != null) {
                rx -= 6f;
                int c1 = it.colorGet.getAsInt() & 0x00FFFFFF;
                GlassUi.drawCircle(ctx, rx, cy + CARD_H * 0.5f, 4.6f, GlassUi.applyAlpha(0xFF000000 | c1, alpha));
                GlassUi.drawRing(ctx, rx, cy + CARD_H * 0.5f, 5.8f, 0.85f, GlassUi.applyAlpha(0xCCFFFFFF, alpha));
                rx -= 10f;
            }
            if (it.modeLbl != null) {
                String ml = it.modeLbl.get();
                float mw = GlassUi.getTextWidth(this.textRenderer, ml, 0.61f);
                GlassUi.drawText(ctx, this.textRenderer, ml, rx - mw, cy + 8.2f, GlassUi.applyAlpha(0xFFA6B2C8, alpha), 0.61f);
            }
        }

        if (it.kind == Kind.EXPAND && it.expandAnim > 0.04f) {
            renderExpandedDrawer(ctx, it, x + 8f, cy + CARD_H + 2f, cardW - 16f, alpha * it.expandAnim, accentBright, upd);
        }
    }

    private void renderExpandedDrawer(DrawContext ctx, Item it, float x, float y, float w, float a,
                                      int accentBright, boolean upd) {
        GlassUi.drawRoundedHorizontalGradient(ctx, x, y - 1f, w, 0.6f, 0f, GlassUi.applyAlpha(0x28FFFFFF, a), GlassUi.applyAlpha(0x05FFFFFF, a));
        float curY = y + 3f;

        if (it.modeStep != null && it.modeLbl != null) {
            GlassUi.drawRoundedRect(ctx, x, curY, w, 19f, 5f, GlassUi.applyAlpha(0x7810141E, a));
            GlassUi.drawRoundedOutline(ctx, x, curY, w, 19f, 5f, 0.65f, GlassUi.applyAlpha(0x20FFFFFF, a));
            GlassUi.drawText(ctx, this.textRenderer, "<", x + 8f, curY + 5.8f, GlassUi.applyAlpha(0xFF000000 | accentBright, a), 0.78f);
            GlassUi.drawText(ctx, this.textRenderer, ">", x + w - 13f, curY + 5.8f, GlassUi.applyAlpha(0xFF000000 | accentBright, a), 0.78f);

            GlassUi.drawCarouselText(ctx, this.textRenderer, it.carPrev, it.modeLbl.get(),
                    x + w * 0.5f, curY + 6.2f, it.carAnim, it.carDir, GlassUi.applyAlpha(0xFFF6F9FF, a), 0.70f);
            curY += 23.5f;
        }

        if (it.colorGet != null) {
            float svW = w, svH = 56f;
            if (upd) { it.svX = x; it.svY = curY; it.svW = svW; it.svH = svH; }
            float[] hsv = (it == expanded) ? new float[]{pHue, pSat, pVal} : GlassUi.rgbToHsv(it.activeColor() & 0x00FFFFFF);
            float al = (it == expanded) ? pAlpha : (((it.activeColor() >>> 24) & 0xFF) / 255f);

            GlassUi.drawSvSquare(ctx, x, curY, svW, svH, hsv[0], a);
            GlassUi.drawRing(ctx, x + hsv[1] * svW, curY + (1f - hsv[2]) * svH, 3.8f, 1.1f, GlassUi.applyAlpha(0xFFFFFFFF, a));

            float hueY = curY + svH + 5.5f;
            if (upd) it.hueY = hueY;
            GlassUi.drawHueBar(ctx, x, hueY, svW, 7.5f, a);
            GlassUi.drawCircle(ctx, x + hsv[0] * svW, hueY + 3.75f, 3.6f, GlassUi.applyAlpha(0xFFFFFFFF, a));

            float alpY = hueY + 13f;
            if (upd) it.alpY = alpY;
            int rgb = GlassUi.hsvToRgb(hsv[0], hsv[1], hsv[2]);
            GlassUi.drawAlphaBar(ctx, x, alpY, svW, 7.5f, rgb, a);
            GlassUi.drawCircle(ctx, x + al * svW, alpY + 3.75f, 3.6f, GlassUi.applyAlpha(0xFFFFFFFF, a));

            float footY = alpY + 12f;
            String hex = String.format(Locale.US, "#%06X  %d%%", rgb, Math.round(al * 100f));
            GlassUi.drawCircle(ctx, x + 5f, footY + 6f, 4.2f, GlassUi.applyAlpha(0xFF000000 | rgb, a));
            GlassUi.drawText(ctx, this.textRenderer, hex, x + 13f, footY + 3f, GlassUi.applyAlpha(0xFFD8E0F0, a), 0.60f);

            if (it.color2Get != null) {
                drawMiniPill(ctx, x + w - 114f, footY, 42f, 12.5f,
                        it.editSecondColor ? Lang.tr("Цвет 2", "Color 2") : Lang.tr("Цвет 1", "Color 1"),
                        0xFF000000 | accentBright, a);
            }
            drawMiniPill(ctx, x + w - 68f, footY, 32f, 12.5f, "Copy", 0xFFD2DAEA, a);
            drawMiniPill(ctx, x + w - 33f, footY, 33f, 12.5f, "Paste", 0xFFD2DAEA, a);
        }
    }

    private void drawMiniPill(DrawContext ctx, float x, float y, float w, float h, String lbl, int col, float a) {
        GlassUi.drawRoundedRect(ctx, x, y, w, h, 3.8f, GlassUi.applyAlpha(0x8A171C28, a));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 3.8f, 0.65f, GlassUi.applyAlpha(0x28FFFFFF, a));
        float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.56f);
        GlassUi.drawText(ctx, this.textRenderer, lbl, x + (w - tw) * 0.5f, y + 3.6f, GlassUi.applyAlpha(col, a), 0.56f);
    }

    private void drawSwitch(DrawContext ctx, float x, float y, float anim, float a, int dark, int bright) {
        int trL = GlassUi.lerpColor(0xFF1D222E, 0xFF000000 | dark, anim);
        int trR = GlassUi.lerpColor(0xFF272D3C, 0xFF000000 | bright, anim);
        GlassUi.drawRoundedHorizontalGradient(ctx, x, y, 23f, 11.5f, 5.75f, GlassUi.applyAlpha(trL, a), GlassUi.applyAlpha(trR, a));
        GlassUi.drawRoundedRect(ctx, x + 1.8f + 11.6f * anim, y + 1.85f, 7.8f, 7.8f, 3.9f, GlassUi.applyAlpha(0xFFF6F9FF, a));
    }

    private void updatePicker(double mx, double my) {
        if (expanded == null) return;
        if (dragPickerPart == 1) {
            pSat = (float) Math.max(0.0, Math.min(1.0, (mx - expanded.svX) / Math.max(1f, expanded.svW)));
            pVal = (float) Math.max(0.0, Math.min(1.0, 1.0 - (my - expanded.svY) / Math.max(1f, expanded.svH)));
        } else if (dragPickerPart == 2) {
            pHue = (float) Math.max(0.0, Math.min(1.0, (mx - expanded.svX) / Math.max(1f, expanded.svW)));
        } else if (dragPickerPart == 3) {
            pAlpha = (float) Math.max(0.10, Math.min(1.0, (mx - expanded.svX) / Math.max(1f, expanded.svW)));
        }
        int rgb = GlassUi.hsvToRgb(pHue, pSat, pVal);
        int al = Math.max(25, Math.min(255, Math.round(pAlpha * 255f)));
        expanded.setActiveColor((al << 24) | rgb);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (!closing) targetScrollY -= (float) (v * 26.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (closing || (button != 0 && button != 1)) return true;

        float[] L = layout();
        float px = L[0], py = L[1], pw = L[2], ph = L[3], sideW = L[4];
        float contentX = L[6], contentW = L[7], listY0 = L[8], viewH = L[9];
        if (!isInside(mx, my, px, py, pw, ph)) {
            requestClose();
            return true;
        }

        float[] S = searchRect(px, py, pw, contentW);
        if (button == 0 && isInside(mx, my, S[0], S[1], S[2], S[3])) {
            searchFocus = true; listenBind = null; return true;
        }
        searchFocus = false;

        Category[] cats = Category.values();
        float[] N = navLayout(py, ph, cats.length);
        float catY0 = N[0], catStep = N[1], catH = N[2], langY = N[3];

        float langX = px + 9f, langW = sideW - 13f;
        if (button == 0 && isInside(mx, my, langX, langY, langW, 15.0f)) {
            SnowlessClient.CONFIG.english = !SnowlessClient.CONFIG.english;
            SnowlessClient.CONFIG.save();
            playClick();
            return true;
        }

        if (button == 0) {
            for (int i = 0; i < cats.length; i++) {
                float ty = catY0 + i * catStep;
                if (isInside(mx, my, px + 8.5f, ty, sideW - 12f, catH)) {
                    if (cats[i] != selected || !search.isEmpty()) {
                        outgoing = search.isEmpty() ? selected : null;
                        outScroll = scrollY;
                        slideDir = cats[i].ordinal() >= selected.ordinal() ? 1f : -1f;
                        selected = cats[i];
                        lastCategory = cats[i];
                        search = ""; scrollY = 0f; targetScrollY = 0f; tabAnim = 0f;
                        expanded = null; listenBind = null;
                        playClick();
                    }
                    return true;
                }
            }
        }

        if (!isInside(mx, my, contentX - 2f, listY0 - 2f, contentW + 4f, viewH + 4f)) return true;

        boolean searching = !search.isEmpty();
        float cardW = contentW - 5f;
        for (View v : getViews(selected, search)) {
            Group g = v.group();
            if (!searching && button == 0 && my >= listY0 && isInside(mx, my, contentX, g.headY, cardW, HEAD_H)) {
                toggleGroup(g);
                playClick();
                return true;
            }
            for (Item it : v.items()) {
                if (it.laid && my >= it.clipTop && my <= it.clipBot && handleItemClick(it, mx, my, button)) return true;
            }
        }
        return true;
    }

    private boolean handleItemClick(Item it, double mx, double my, int button) {
        float x = it.layX, w = it.layW, cy = it.layY;

        if (isInside(mx, my, x, cy, w, CARD_H)) {
            if (it.kind == Kind.BIND) {
                if (button == 1) { it.keySet.accept(0); listenBind = null; }
                else listenBind = (listenBind == it) ? null : it;
                playClick();
                return true;
            }
            listenBind = null;
            if (it.kind == Kind.TOGGLE && button == 0) {
                it.boolSet.accept(!it.boolGet.getAsBoolean());
                playClick();
            } else if (it.kind == Kind.SLIDER && button == 0) {
                dragSlider = it;
                it.slideSet.accept(Math.max(0.0, Math.min(1.0, (mx - it.trackX) / Math.max(1f, it.trackW))));
            } else if ((it.kind == Kind.ACTION || it.kind == Kind.THEME) && button == 0 && it.action != null) {
                playClick();
                it.action.run();
            } else if (it.kind == Kind.EXPAND) {
                if (button == 0 && it.boolGet != null && mx >= x + w - 35f) {
                    it.boolSet.accept(!it.boolGet.getAsBoolean());
                } else {
                    expanded = (expanded == it) ? null : it;
                    syncPickerFrom(expanded);
                }
                playClick();
            }
            return true;
        }

        float extraH = it.extraHeight() * it.expandAnim;
        if (it == expanded && it.expandAnim > 0.5f && isInside(mx, my, x, cy + CARD_H, w, extraH)) {
            float dx = x + 8f, dw = w - 16f, curY = cy + CARD_H + 5f;
            if (it.modeStep != null && it.modeLbl != null) {
                if (isInside(mx, my, dx, curY, dw, 19f)) {
                    int dir = (mx < dx + dw * 0.5f) ? -1 : 1;
                    it.carPrev = it.modeLbl.get();
                    it.carDir = dir;
                    it.carAnim = 0f;
                    it.modeStep.accept(dir);
                    playClick();
                    return true;
                }
            }
            if (it.colorGet != null) {
                if (isInside(mx, my, it.svX, it.svY, it.svW, it.svH)) { dragPickerPart = 1; updatePicker(mx, my); return true; }
                if (isInside(mx, my, it.svX, it.hueY - 2f, it.svW, 11.5f)) { dragPickerPart = 2; updatePicker(mx, my); return true; }
                if (isInside(mx, my, it.svX, it.alpY - 2f, it.svW, 11.5f)) { dragPickerPart = 3; updatePicker(mx, my); return true; }
                float footY = it.alpY + 12f;
                if (it.color2Get != null && isInside(mx, my, dx + dw - 114f, footY, 42f, 12.5f)) {
                    it.editSecondColor = !it.editSecondColor;
                    syncPickerFrom(it);
                    playClick();
                    return true;
                }
                if (isInside(mx, my, dx + dw - 68f, footY, 32f, 12.5f)) {
                    MinecraftClient.getInstance().keyboard.setClipboard(String.format(Locale.US, "#%08X", it.activeColor()));
                    playClick();
                    return true;
                }
                if (isInside(mx, my, dx + dw - 33f, footY, 33f, 12.5f)) {
                    Integer parsed = HudEditorScreen.parseHexColor(MinecraftClient.getInstance().keyboard.getClipboard());
                    if (parsed != null) { it.setActiveColor(parsed); syncPickerFrom(it); }
                    playClick();
                    return true;
                }
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && dragPickerPart != 0) { updatePicker(mx, my); return true; }
        if (button == 0 && dragSlider != null) {
            dragSlider.slideSet.accept(Math.max(0.0, Math.min(1.0, (mx - dragSlider.trackX) / Math.max(1f, dragSlider.trackW))));
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && (dragSlider != null || dragPickerPart != 0)) {
            dragSlider = null; dragPickerPart = 0; SnowlessClient.CONFIG.save(); return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (listenBind != null) return true;
        if (searchFocus && !Character.isISOControl(chr) && search.length() < 16) {
            search += chr; scrollY = 0f; targetScrollY = 0f; tabAnim = 0.4f; return true;
        }
        return super.charTyped(chr, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (listenBind != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) listenBind = null;
            else if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) { listenBind.keySet.accept(0); listenBind = null; }
            else { listenBind.keySet.accept(keyCode); listenBind = null; }
            return true;
        }
        if (searchFocus) {
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !search.isEmpty()) { search = search.substring(0, search.length() - 1); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { searchFocus = false; if (!search.isEmpty()) { search = ""; return true; } }
            if (keyCode == GLFW.GLFW_KEY_ENTER) { searchFocus = false; return true; }
            if (!SnowlessClient.matchesGuiKey(keyCode, scanCode)) return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || SnowlessClient.matchesGuiKey(keyCode, scanCode)) {
            requestClose(); return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
