package com.snowless.visual.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.XRayController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.RotationAxis;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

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

/**
 * Меню клиента: компактное глянцевое окно-прямоугольник (≈ 13:10) справа, слева в нём — текстовая
 * навигация по категориям, подкаталоги — плитки по 4 в ряд с выдвижными панелями настроек.
 * Иконки только у «Боя», «Погоды» и всей «Косметики». Пока меню открыто, камера встаёт
 * напротив лица игрока, а модель стоит в свободной левой части экрана.
 */
public class ClickGuiScreen extends Screen {
    private static Category lastCategory = Category.HUD;
    // Открытый подкаталог в каждой категории переживает повторное открытие меню
    private static final Map<Category, String> OPEN_GROUP = new HashMap<>();
    private static final Map<Category, Boolean> VISITED = new HashMap<>();

    private enum Category {
        STYLE("Оформление", "Style", "Style", null),
        HUD("Интерфейс", "HUD", "HUD", null),
        COMBAT("Бой", "Combat FX", "Combat", "swords"),
        PLAYER("Игрок", "Player FX", "Player", null),
        HANDS("Руки", "Hands & Items", "Hands", null),
        COSMETICS("Косметика", "Cosmetics", "Cosmetics", "crown"),
        WORLD("Мир", "World", "World", null),
        SKY("Погода и небо", "Weather & Sky", "Weather", "cloud"),
        GRAPHICS("Графика", "Graphics", "Graphics", null),
        UTILITIES("Утилиты", "Utilities", "Utilities", null),
        PROGRAMS("Программы", "Programs", "Programs", null),
        BINDS("Бинды", "Keybinds", "Binds", null);

        final String ru, en, shortName;
        /** Иконка только у «Боя», «Погоды» и «Косметики»; у остальных кнопок — чистый текст. */
        final String icon;
        Category(String ru, String en, String shortName, String icon) {
            this.ru = ru; this.en = en; this.shortName = shortName; this.icon = icon;
        }
        boolean iconed() { return icon != null; }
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

        float toggleAnim, hoverAnim, drawerAnim, slideDisp;
        float carAnim = 1f;
        int carDir = 1;
        String carPrev = "";
        float trackX, trackW;
        float svX, svY, svW, svH, hueY, alpY, footY;

        // Раскладка последнего кадра — по ней работают клики
        boolean laid;
        float layX, layY, layW, clipTop, clipBot;
        float drawerX, drawerY, drawerW;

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
    }

    private static final class Group {
        final String ru, en;
        final Category cat;
        final String key;
        final String icon;
        final List<Item> items = new ArrayList<>();
        float anim, hover;
        float tileX, tileY, tileW, tileH;
        boolean tileLaid;

        Group(String ru, String en, Category cat) {
            this.ru = ru; this.en = en; this.cat = cat;
            this.key = cat.name() + "/" + en;
            this.icon = cat.iconed() ? groupIcon(en, cat) : null;
        }
        String title() { return Lang.tr(ru, en); }
    }

    /** Карточка косметики: рисунок, список вариантов с превью и доп. настройки во всплывающем окне. */
    private static final class Cosm {
        final String title, art;
        final int preview;           // слот 3D-превью CosmeticsRenderer, -1 — тропа, -2 — частицы
        final String[] names;
        final IntSupplier get;
        final IntConsumer set;
        final IntSupplier color;
        final List<Item> extras = new ArrayList<>();
        float hover;
        float tx, ty, tw, th;
        float[] cellHover, cellSpin, cellX, cellY;
        float cellW, cellH;

        Cosm(String title, String art, int preview, String[] names, IntSupplier get, IntConsumer set, IntSupplier color) {
            this.title = title; this.art = art; this.preview = preview; this.names = names;
            this.get = get; this.set = set; this.color = color;
            this.cellHover = new float[names.length];
            this.cellSpin = new float[names.length];
            this.cellX = new float[names.length];
            this.cellY = new float[names.length];
            for (int i = 0; i < names.length; i++) cellSpin[i] = i * 47f;
        }
    }

    private record View(Group group, List<Item> items) {}
    private record Pal(int accent, int bright, int dark) {}

    // Окно: вытянутый квадрат ≈ 13:10, плотная «рамка» — кнопки внутри прежнего размера
    private static final float WIN_MAX_H = 288f;
    private static final float WIN_RATIO = 1.30f;
    private static final float WIN_PAD = 6f;
    private static final float HEADER_H = 36f;
    private static final float RAIL_W = 62f;
    private static final float BRAND_H = 26f;
    private static final float TILE_GAP = 6f;
    private static final float TILE_H = 56f;
    private static final float CARD_H = 30f;
    private static final float CARD_GAP = 5f;
    private static final float PANEL_PAD = 7f;
    private static final float DRAWER_H = 110f;
    private static final float WIN_R = 13f;

    private final List<Group> groups = new ArrayList<>();
    private final List<Cosm> cosmetics = new ArrayList<>();
    private Group curGroup = null;
    private final float[] catHover = new float[Category.values().length];

    private Category selected = lastCategory;
    private Category outgoing = null;
    private float outScroll = 0f, tabAnim = 1f, slideDir = 1f;
    private float pillIdx = lastCategory.ordinal();

    private Item expanded = null;
    private Item dragSlider = null;
    private Item listenBind = null;
    private int dragPickerPart = 0;
    private float pHue = 0.6f, pSat = 0.8f, pVal = 1f, pAlpha = 1f;

    private String search = "";
    private boolean searchFocus = false;
    private float searchAnim = 0f;

    private Cosm popup = null;
    private boolean popupClosing = false;
    private float popupAnim = 0f;
    private float popScroll = 0f, popScrollTarget = 0f, popContentH = 0f;

    private boolean dragCam = false;
    private float camHintAnim = 0f;

    private float openAnim = 0f;
    private boolean closing = false;
    private float scrollY = 0f, targetScrollY = 0f, scrollBarA = 0f, contentH = 0f;
    private long lastNanos = System.nanoTime();

    // Раскладка окна (пересчитывается каждый кадр и перед кликом)
    private float px, py, pw, ph, cx, cw, listY0, viewH;
    private boolean sideLayout;

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        buildItems();
        buildCosmetics();
        if (!VISITED.getOrDefault(selected, false)) openFirstGroup(selected);
    }

    private void group(String ru, String en, Category cat) {
        curGroup = new Group(ru, en, cat);
        groups.add(curGroup);
    }

    private void add(Item item) {
        if (curGroup == null || curGroup.cat != item.cat) group("Основное", "General", item.cat);
        curGroup.items.add(item);
    }

    private static Item wingsScaleSlider(SnowlessConfig c) {
        return Item.slider("Размер крыльев", "Wings Scale", Category.COSMETICS,
                () -> (c.getWingsScale() - 0.60f) / 0.85f,
                t -> c.wingsScale = 0.60f + (float) t * 0.85f,
                () -> Math.round(c.getWingsScale() * 100f) + "%");
    }

    private static Item hatOpacitySlider(SnowlessConfig c) {
        return Item.slider("Плотность шляпы", "Hat Opacity", Category.COSMETICS,
                () -> (c.getHatOpacity() - 0.15f) / 0.85f,
                t -> c.hatOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getHatOpacity() * 100f) + "%");
    }

    private static Item colorItem(String en, IntSupplier get, IntConsumer set) {
        return Item.expand(en, en, Category.COSMETICS, null, null, null, null, get, set);
    }

    /** Иконки плиток — только в категориях со значками («Бой», «Погода»). */
    private static String groupIcon(String en, Category cat) {
        return switch (en) {
            case "Target ESP" -> "target";
            case "On Hit" -> "burst";
            case "On Kill" -> "kill";
            case "Weather" -> "rain";
            case "Sky" -> "sun";
            case "Time & Light" -> "moon";
            default -> cat.icon;
        };
    }

    private void buildItems() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        // ===== STYLE =====
        group("Палитры", "Preset Palettes", Category.STYLE);
        for (int t = 0; t < SnowlessConfig.THEME_NAMES.length; t++) {
            final int ti = t;
            add(Item.theme(SnowlessConfig.THEME_NAMES[t], Lang.THEME_EN[t], Category.STYLE, ti,
                    () -> c.applyTheme(ti)));
        }
        group("Меню", "Menu", Category.STYLE);
        add(Item.expand("Акцент и стекло меню", "Menu Accent & Glass", Category.STYLE,
                null, null, null, null,
                () -> c.uiAccentColor, v -> { c.uiAccentColor = v; c.save(); })
                .withSecondColor(() -> c.menuGlassColor, v -> { c.menuGlassColor = v; c.save(); }));
        add(Item.toggle("Звук кликов меню", "Menu Click Sound", Category.STYLE, () -> c.uiClickSounds, v -> { c.uiClickSounds = v; c.save(); }));
        add(Item.toggle("Камера к игроку в меню", "Menu Camera (Face Me)", Category.STYLE, () -> c.menuCamera, v -> { c.menuCamera = v; c.save(); }));

        // ===== HUD =====
        group("Основное", "General", Category.HUD);
        add(Item.action("Редактор HUD (перетаскивание)", "HUD Layout Editor", Category.HUD,
                () -> Lang.tr("Открыть", "Open"),
                () -> MinecraftClient.getInstance().setScreen(new HudEditorScreen(this))));
        add(Item.toggle("Игровой HUD и Target HUD", "In-Game HUD & Target HUD", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
        add(Item.slider("Размер интерфейса игры", "In-Game HUD Scale", Category.HUD,
                () -> (c.getHudGlobalScale() - 0.55f) / 0.80f,
                t -> c.hudGlobalScale = 0.55f + (float) t * 0.80f,
                () -> Math.round(c.getHudGlobalScale() * 100f) + "%"));
        group("Боевой HUD", "Combat HUD", Category.HUD);
        add(Item.toggle("Советник хила и свапа", "Heal & Swap Advisor", Category.HUD,
                () -> c.hudAdvisor, v -> { c.hudAdvisor = v; c.save(); }));
        add(Item.toggle("КД предметов таргета", "Target Item Cooldowns", Category.HUD,
                () -> c.hudTargetCooldowns, v -> { c.hudTargetCooldowns = v; c.save(); }));
        add(Item.toggle("Прочность брони на Target HUD", "Armor % on Target HUD", Category.HUD,
                () -> c.targetHudArmorPct, v -> { c.targetHudArmorPct = v; c.save(); }));
        group("Полоски", "Health & Hunger", Category.HUD);
        add(Item.expand("Кастомные сердца", "Custom Hearts", Category.HUD,
                () -> c.customHearts, v -> { c.customHearts = v; c.save(); },
                null, null, () -> c.heartColor, v -> { c.heartColor = v; c.save(); }));
        add(Item.expand("Кастомный голод", "Custom Hunger", Category.HUD,
                () -> c.customHunger, v -> { c.customHunger = v; c.save(); },
                null, null, () -> c.hungerColor, v -> { c.hungerColor = v; c.save(); }));
        add(Item.toggle("Отображать насыщенность", "Show Saturation", Category.HUD,
                () -> c.showSaturation, v -> { c.showSaturation = v; c.save(); }));
        group("Прицел и инвентарь", "Crosshair & Inventory", Category.HUD);
        add(Item.expand("Кастомный прицел", "Custom Crosshair", Category.HUD,
                () -> c.customCrosshair, v -> { c.customCrosshair = v; c.save(); },
                null, null, () -> c.crosshairColor, v -> { c.crosshairColor = v; c.save(); }));
        add(Item.expand("Кастомный инвентарь", "Custom Inventory", Category.HUD,
                () -> c.customInventory, v -> { c.customInventory = v; c.save(); },
                null, null, () -> c.inventoryColor, v -> { c.inventoryColor = v; c.save(); }));

        // ===== COMBAT =====
        group("Цель", "Target ESP", Category.COMBAT);
        add(Item.expand("Target ESP", "Target ESP", Category.COMBAT,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); },
                d -> { c.targetEspStyle = Math.floorMod(c.targetEspStyle + d, SnowlessConfig.TARGET_ESP_STYLE_NAMES.length); c.save(); },
                c::getTargetEspStyleName, () -> c.targetEspColor, v -> { c.targetEspColor = v; c.save(); }));
        add(Item.slider("Свечение ESP", "ESP Glow", Category.COMBAT,
                c::getTargetEspGlow,
                t -> c.targetEspGlow = (float) t,
                () -> Math.round(c.getTargetEspGlow() * 100f) + "%"));
        group("Удар", "On Hit", Category.COMBAT);
        add(Item.expand("Цвет при ударе", "Hit Color", Category.COMBAT,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); },
                null, null, () -> c.hitColorArgb, v -> { c.hitColorArgb = v; c.save(); }));
        add(Item.slider("Гемы при ударе", "Hit Gems", Category.COMBAT,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? Lang.tr("Выкл", "Off") : String.valueOf(c.getHitCrystalCount())));
        add(Item.expand("Звук при ударе", "Hit Sound", Category.COMBAT, null, null,
                d -> { c.hitSoundStyle = Math.floorMod(c.hitSoundStyle + d, SnowlessConfig.HIT_SOUND_NAMES.length); c.save(); },
                c::getHitSoundStyleName, null, null));
        add(Item.slider("Громкость удара", "Hit Sound Volume", Category.COMBAT,
                () -> (c.getHitSoundVolume() - 0.05f) / 0.95f, t -> c.hitSoundVolume = 0.05f + (float) t * 0.95f,
                () -> Math.round(c.getHitSoundVolume() * 100f) + "%"));
        group("Убийство", "On Kill", Category.COMBAT);
        add(Item.expand("Эффект убийства", "Kill Effect", Category.COMBAT,
                () -> c.killEffect, v -> { c.killEffect = v; c.save(); if (v) KillEffectRenderer.triggerPreview(true); },
                d -> { c.killEffectStyle = Math.floorMod(c.killEffectStyle + d, SnowlessConfig.KILL_EFFECT_STYLE_NAMES.length); c.save(); KillEffectRenderer.triggerPreview(true); },
                c::getKillEffectStyleName, () -> c.killEffectColor, v -> { c.killEffectColor = v; c.save(); }));

        // ===== PLAYER =====
        group("Тропа", "Trail", Category.PLAYER);
        add(Item.expand("Тропа за игроком", "Player Trail", Category.PLAYER,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); },
                d -> { c.trailMode = Math.floorMod(c.trailMode + d, SnowlessConfig.TRAIL_MODE_NAMES.length); c.save(); },
                c::getTrailModeName, () -> c.trailColor, v -> { c.trailColor = v; c.save(); }));
        add(Item.expand("Частицы тропы", "Trail Particles", Category.PLAYER,
                null, null,
                d -> { c.trailParticleShape = Math.floorMod(c.trailParticleShape + d, SnowlessConfig.TRAIL_PARTICLE_NAMES.length); c.save(); },
                c::getTrailParticleShapeName, null, null));
        add(Item.slider("Частота голограмм", "Hologram Interval", Category.PLAYER,
                () -> (c.getTrailHologramInterval() - 0.15f) / 1.35f,
                t -> c.trailHologramInterval = 0.15f + (float) t * 1.35f,
                () -> String.format(Locale.US, "%.2fs", c.getTrailHologramInterval())));
        group("Приземление", "Landing", Category.PLAYER);
        add(Item.expand("Волна приземления", "Landing Wave", Category.PLAYER,
                () -> c.landingWave, v -> { c.landingWave = v; c.save(); },
                null, null, () -> c.landingWaveColor, v -> { c.landingWaveColor = v; c.save(); }));
        add(Item.slider("Радиус волны", "Wave Radius", Category.PLAYER,
                () -> (c.getLandingWaveRadius() - 1f) / 5f,
                t -> c.landingWaveRadius = 1f + (float) t * 5f,
                () -> String.format(Locale.US, "%.1f", c.getLandingWaveRadius())));
        group("Шаги", "Footsteps", Category.PLAYER);
        add(Item.toggle("Хруст снега при ходьбе", "Snow Footsteps", Category.PLAYER, () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));
        add(Item.slider("Громкость шагов", "Footstep Volume", Category.PLAYER,
                () -> (c.getSnowStepVolume() - 0.05f) / 0.95f, t -> c.snowStepVolume = 0.05f + (float) t * 0.95f,
                () -> Math.round(c.getSnowStepVolume() * 100f) + "%"));

        // ===== HANDS =====
        group("Анимация", "Animation", Category.HANDS);
        add(Item.expand("Анимация меча", "Sword Swing", Category.HANDS,
                () -> c.customSwing, v -> { c.customSwing = v; c.save(); },
                d -> { c.swingStyle = Math.floorMod(c.swingStyle + d, SnowlessConfig.SWING_STYLE_NAMES.length); c.save(); },
                c::getSwingStyleName, null, null));
        group("Положение", "View Model", Category.HANDS);
        add(Item.toggle("ViewModel (Руки)", "ViewModel (Hands)", Category.HANDS,
                () -> c.viewModel, v -> { c.viewModel = v; c.save(); }));
        add(Item.slider("Отдаление рук", "Hand Distance", Category.HANDS,
                () -> c.getHandDistance() / 0.65f, t -> c.handDistance = (float) t * 0.65f,
                () -> String.format(Locale.US, "%.2f", c.getHandDistance())));
        add(Item.slider("Размер предметов", "Item Scale", Category.HANDS,
                () -> (c.getHandScale() - 0.50f) / 0.50f, t -> c.handScale = 0.50f + (float) t * 0.50f,
                () -> Math.round(c.getHandScale() * 100f) + "%"));
        group("Обводка", "Outline", Category.HANDS);
        add(Item.expand("Неоновая обводка руки", "Hand Neon Outline", Category.HANDS,
                () -> c.handOutline, v -> { c.handOutline = v; c.save(); },
                null, null, () -> c.handOutlineColor, v -> { c.handOutlineColor = v; c.save(); }));
        add(Item.slider("Толщина обводки руки", "Hand Outline Width", Category.HANDS,
                () -> (c.getHandOutlineWidth() - 0.8f) / 3.2f,
                t -> c.handOutlineWidth = 0.8f + (float) t * 3.2f,
                () -> String.format(Locale.US, "%.1fpx", c.getHandOutlineWidth())));
        group("Мелкие предметы", "Compact Items", Category.HANDS);
        add(Item.toggle("Small Shield", "Small Shield", Category.HANDS, () -> c.smallShield, v -> { c.smallShield = v; c.save(); }));
        add(Item.toggle("Small Totem", "Small Totem", Category.HANDS, () -> c.smallTotem, v -> { c.smallTotem = v; c.save(); }));

        // ===== COSMETICS (для поиска; основной выбор — карточки с превью) =====
        group("Крылья", "Wings", Category.COSMETICS);
        add(Item.expand("Крылья", "Wings", Category.COSMETICS, null, null,
                d -> { c.wingsStyle = Math.floorMod(c.wingsStyle + d, SnowlessConfig.WINGS_STYLE_NAMES.length); c.save(); },
                c::getWingsStyleName, () -> c.wingsColor, v -> { c.wingsColor = v; c.save(); }));
        add(wingsScaleSlider(c));
        group("Головные уборы", "Headwear", Category.COSMETICS);
        add(Item.expand("Шляпы / Нимб", "Hats / Halo", Category.COSMETICS, null, null,
                d -> { c.hatStyle = Math.floorMod(c.hatStyle + d, SnowlessConfig.HAT_STYLE_NAMES.length); c.save(); },
                c::getHatStyleName, () -> c.hatColor, v -> { c.hatColor = v; c.save(); }));
        add(hatOpacitySlider(c));
        group("Плащи", "Capes", Category.COSMETICS);
        add(Item.expand("Плащи", "Capes", Category.COSMETICS, null, null,
                d -> { c.capeStyle = Math.floorMod(c.capeStyle + d, SnowlessConfig.CAPE_STYLE_NAMES.length); c.save(); },
                c::getCapeStyleName, () -> c.capeColor, v -> { c.capeColor = v; c.save(); }));
        group("Кагуне", "Kagune", Category.COSMETICS);
        add(Item.expand("Кагуне", "Kagune", Category.COSMETICS, null, null,
                d -> { c.kaguneStyle = Math.floorMod(c.kaguneStyle + d, SnowlessConfig.KAGUNE_STYLE_NAMES.length); c.save(); },
                c::getKaguneStyleName, () -> c.kaguneColor, v -> { c.kaguneColor = v; c.save(); }));
        // ===== WORLD =====
        group("Видимость", "Visibility", Category.WORLD);
        add(Item.toggle("Яркость в пещерах (Fullbright)", "Cave Fullbright", Category.WORLD,
                () -> c.fullbright, v -> { c.fullbright = v; c.save(); }));
        add(Item.toggle("Убрать туман в воде/лаве", "Clear Water/Lava Fog", Category.WORLD,
                () -> c.clearLiquidFog, v -> { c.clearLiquidFog = v; c.save(); }));
        add(Item.toggle("Скрыть огонь", "No Fire Overlay", Category.WORLD, () -> c.noFireOverlay, v -> { c.noFireOverlay = v; c.save(); }));
        add(Item.toggle("Small Fire", "Small Fire", Category.WORLD, () -> c.smallFire, v -> { c.smallFire = v; c.save(); }));
        group("Блоки", "Blocks", Category.WORLD);
        add(Item.expand("Подсветка блока (2 цвета)", "Block Overlay (2 Colors)", Category.WORLD,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); },
                null, null, () -> c.blockColorStart, v -> { c.blockColorStart = v; c.save(); })
                .withSecondColor(() -> c.blockColorEnd, v -> { c.blockColorEnd = v; c.save(); }));
        add(Item.toggle("Поиск данжей и спавнеров", "Dungeons & Spawners HUD", Category.WORLD,
                () -> c.structureTracker, v -> { c.structureTracker = v; c.save(); }));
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
        group("Частицы", "Particles", Category.WORLD);
        add(Item.expand("Частицы в мире", "World Particles", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); },
                d -> { c.particleStyle = Math.floorMod(c.particleStyle + d, SnowlessConfig.PARTICLE_STYLE_NAMES.length); c.save(); },
                c::getParticleStyleName, () -> c.particleColor, v -> { c.particleColor = v; c.save(); }));
        add(Item.slider("Количество частиц", "Particle Count", Category.WORLD,
                () -> c.getAmbientParticleCount() / 100.0,
                t -> c.ambientParticleCount = (int) Math.round(t * 100.0),
                () -> c.getAmbientParticleCount() == 0 ? Lang.tr("Выкл", "Off") : String.valueOf(c.getAmbientParticleCount())));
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

        // ===== SKY =====
        group("Погода", "Weather", Category.SKY);
        add(Item.expand("Локальная погода", "Local Weather", Category.SKY,
                () -> c.weatherEnabled, v -> { c.weatherEnabled = v; c.save(); },
                d -> { c.weatherMode = Math.floorMod(c.weatherMode + d, SnowlessConfig.WEATHER_MODE_NAMES.length); c.save(); },
                c::getWeatherModeName, null, null));
        add(Item.slider("Интенсивность осадков", "Precipitation Density", Category.SKY,
                () -> (c.getWeatherIntensity() - 0.25f) / 1.25f,
                t -> c.weatherIntensity = 0.25f + (float) t * 1.25f,
                () -> Math.round(c.getWeatherIntensity() * 100f) + "%"));
        add(Item.toggle("Эффекты на экране (капли/блики)", "Screen Effects (Drops/Flare)", Category.SKY,
                () -> c.weatherScreenEffects, v -> { c.weatherScreenEffects = v; c.save(); }));
        add(Item.toggle("Следы на снегу", "Snow Footprints", Category.SKY,
                () -> c.snowFootprints, v -> { c.snowFootprints = v; c.save(); }));
        add(Item.toggle("Звук грома при грозе", "Thunder Sounds", Category.SKY,
                () -> c.weatherSounds, v -> { c.weatherSounds = v; c.save(); }));
        group("Небо", "Sky", Category.SKY);
        add(Item.expand("Своё небо", "Custom Sky", Category.SKY,
                () -> c.customSky, v -> { c.customSky = v; c.save(); },
                d -> { c.skyMode = Math.floorMod(c.skyMode + d, SnowlessConfig.SKY_MODE_NAMES.length); c.save(); },
                c::getSkyModeName, () -> c.skySolidColor,
                v -> { c.skySolidColor = v; c.customSky = true; if (c.getSkyMode() == 0) c.skyMode = 1; c.save(); }));
        add(Item.expand("Градиент неба: низ / середина", "Sky Gradient: Bot / Mid", Category.SKY,
                null, null, null, null,
                () -> c.skyGradColor1, v -> { c.skyGradColor1 = v; c.customSky = true; if (c.getSkyMode() < 2) c.skyMode = 2; c.save(); })
                .withSecondColor(() -> c.skyGradColor2, v -> { c.skyGradColor2 = v; c.customSky = true; if (c.getSkyMode() < 2) c.skyMode = 2; c.save(); }));
        add(Item.expand("Градиент неба: верх (3-й цвет)", "Sky Gradient: Top (Color 3)", Category.SKY,
                null, null, null, null,
                () -> c.skyGradColor3, v -> { c.skyGradColor3 = v; c.customSky = true; if (c.getSkyMode() < 2) c.skyMode = 2; c.save(); }));
        group("Время и свет", "Time & Light", Category.SKY);
        add(Item.expand("Время суток", "Time of Day", Category.SKY, null, null,
                d -> { c.timeMode = Math.floorMod(c.timeMode + d, SnowlessConfig.TIME_MODE_NAMES.length); c.save(); },
                c::getTimeModeName, null, null));
        add(Item.toggle("Буревой свет", "Storm Lighting", Category.SKY, () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));

        // ===== GRAPHICS =====
        group("Цветокоррекция", "Color Grading", Category.GRAPHICS);
        add(Item.slider("Насыщенность цветов", "Color Saturation", Category.GRAPHICS,
                () -> c.getVideoSaturation() / 2.20f,
                t -> c.videoSaturation = (float) t * 2.20f,
                () -> Math.round(c.getVideoSaturation() * 100f) + "%"));
        add(Item.slider("Контрастность", "Contrast", Category.GRAPHICS,
                () -> (c.getVideoContrast() - 0.60f) / 0.90f,
                t -> c.videoContrast = 0.60f + (float) t * 0.90f,
                () -> Math.round(c.getVideoContrast() * 100f) + "%"));
        add(Item.slider("Яркость кадра", "Brightness", Category.GRAPHICS,
                () -> (c.getVideoBrightness() - 0.65f) / 0.80f,
                t -> c.videoBrightness = 0.65f + (float) t * 0.80f,
                () -> Math.round(c.getVideoBrightness() * 100f) + "%"));
        add(Item.expand("Встроенные шейдеры", "Built-in Shaders", Category.GRAPHICS, null, null,
                d -> { c.videoShaderPreset = Math.floorMod(c.videoShaderPreset + d, SnowlessConfig.SHADER_PRESET_NAMES.length); c.save(); },
                c::getVideoShaderPresetName, null, null));
        add(Item.toggle("Виньетка", "Vignette", Category.GRAPHICS, () -> c.videoVignette, v -> { c.videoVignette = v; c.save(); }));
        group("Экран и качество", "Display & Quality", Category.GRAPHICS);
        add(Item.expand("Формат экрана", "Aspect Ratio", Category.GRAPHICS, null, null,
                d -> { c.aspect43 = !c.aspect43; c.save(); }, () -> c.aspect43 ? "4:3" : "16:9", null, null));
        add(Item.expand("Детализация 3D", "3D Detail", Category.GRAPHICS, null, null,
                d -> { c.visualQuality = Math.floorMod(c.visualQuality + d, SnowlessConfig.VISUAL_QUALITY_NAMES.length); c.save(); },
                c::getVisualQualityName, null, null));
        add(Item.toggle("Тени сущностей", "Entity Shadows", Category.GRAPHICS, () -> c.entityShadows, v -> { c.entityShadows = v; c.syncMinecraftVideoOptions(); c.save(); }));
        add(Item.toggle("Облака Minecraft", "Vanilla Clouds", Category.GRAPHICS, () -> c.vanillaClouds, v -> { c.vanillaClouds = v; c.syncMinecraftVideoOptions(); c.save(); }));
        group("Производительность", "Performance", Category.GRAPHICS);
        add(Item.expand("Оптимизация FPS", "FPS Preset", Category.GRAPHICS, null, null,
                d -> c.applyOptimizationPreset(c.optPreset + d), c::getOptPresetName, null, null));
        add(Item.toggle("Скрыть за стенами", "Occlusion Culling", Category.GRAPHICS, () -> c.occlusionCulling, v -> { c.occlusionCulling = v; c.save(); }));

        // ===== UTILITIES =====
        group("Камера", "Camera", Category.UTILITIES);
        add(Item.slider("Сила зума (C)", "Zoom Power (C)", Category.UTILITIES,
                () -> (0.60f - c.getZoomFovFactor()) / 0.48f,
                t -> c.zoomFovFactor = 0.60f - (float) t * 0.48f,
                () -> String.format(Locale.US, "%.1fx", 1.0f / c.getZoomFovFactor())));
        add(Item.toggle("Камера осмотра (V)", "Inspect Camera (V)", Category.UTILITIES, () -> c.inspectCamera, v -> { c.inspectCamera = v; c.save(); }));
        group("Инвентарь", "Inventory", Category.UTILITIES);
        add(Item.toggle("Быстрое складывание (Ctrl)", "Ctrl Quick Move", Category.UTILITIES,
                () -> c.ctrlQuickMove, v -> { c.ctrlQuickMove = v; c.save(); }));
        add(Item.toggle("Просмотр шалкеров", "Shulker Preview", Category.UTILITIES,
                () -> c.shulkerPreview, v -> { c.shulkerPreview = v; c.save(); }));
        group("Снаряды", "Projectiles", Category.UTILITIES);
        add(Item.expand("Дым стрел и предикт", "Arrow Smoke & Bow", Category.UTILITIES,
                () -> c.arrowSmokeTrail, v -> { c.arrowSmokeTrail = v; c.bowTrajectory = v; c.save(); },
                null, null, () -> c.arrowSmokeColor, v -> { c.arrowSmokeColor = v; c.save(); }));
        add(Item.toggle("Предикт зелий + FunTime", "Potions & FunTime", Category.UTILITIES,
                () -> c.funtimeHelpers, v -> { c.funtimeHelpers = v; c.potionTrajectory = v; c.save(); }));
        add(Item.toggle("Траектория перлов", "Pearl Trajectory", Category.UTILITIES,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.pearlTrails = v; c.save(); }));
        group("Авто", "Automation", Category.UTILITIES);
        add(Item.toggle("Авто-тотем", "Auto-Totem", Category.UTILITIES, () -> c.autoTotem, v -> { c.autoTotem = v; c.save(); }));
        add(Item.slider("Порог авто-тотема", "Auto-Totem HP", Category.UTILITIES,
                () -> (c.getAutoTotemHealth() - 2f) / 14f, t -> c.autoTotemHealth = 2f + (float) t * 14f,
                () -> Math.round(c.getAutoTotemHealth()) + " HP"));
        add(Item.toggle("Автобег", "Auto-Sprint", Category.UTILITIES, () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // ===== PROGRAMS =====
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

        // ===== BINDS =====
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
    }

    private void buildCosmetics() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        Cosm wings = new Cosm("Wings", "wings", CosmeticsRenderer.PREVIEW_WINGS, Lang.WINGS_EN,
                c::getWingsStyle, v -> { c.wingsStyle = v; c.save(); }, c::getWingsColor);
        wings.extras.add(colorItem("Wings Color", () -> c.wingsColor, v -> { c.wingsColor = v; c.save(); }));
        wings.extras.add(wingsScaleSlider(c));
        cosmetics.add(wings);

        Cosm hats = new Cosm("Hats", "hat", CosmeticsRenderer.PREVIEW_HAT, Lang.HAT_EN,
                c::getHatStyle, v -> { c.hatStyle = v; c.save(); }, c::getHatColor);
        hats.extras.add(colorItem("Hat Color", () -> c.hatColor, v -> { c.hatColor = v; c.save(); }));
        hats.extras.add(hatOpacitySlider(c));
        cosmetics.add(hats);

        Cosm capes = new Cosm("Capes", "cape", CosmeticsRenderer.PREVIEW_CAPE, Lang.CAPE_EN,
                c::getCapeStyle, v -> { c.capeStyle = v; c.save(); }, c::getCapeColor);
        capes.extras.add(colorItem("Cape Color", () -> c.capeColor, v -> { c.capeColor = v; c.save(); }));
        cosmetics.add(capes);

        Cosm kagune = new Cosm("Kagune", "kagune", CosmeticsRenderer.PREVIEW_KAGUNE, Lang.KAGUNE_EN,
                c::getKaguneStyle, v -> { c.kaguneStyle = v; c.save(); }, c::getKaguneColor);
        kagune.extras.add(colorItem("Kagune Color", () -> c.kaguneColor, v -> { c.kaguneColor = v; c.save(); }));
        cosmetics.add(kagune);

        String[] trailNames = new String[Lang.TRAIL_MODE_EN.length + 1];
        trailNames[0] = "None";
        System.arraycopy(Lang.TRAIL_MODE_EN, 0, trailNames, 1, Lang.TRAIL_MODE_EN.length);
        Cosm trails = new Cosm("Trails", "trail", -1, trailNames,
                () -> c.playerTrail ? c.getTrailMode() + 1 : 0,
                v -> { if (v == 0) c.playerTrail = false; else { c.playerTrail = true; c.trailMode = v - 1; } c.save(); },
                c::getTrailColor);
        trails.extras.add(colorItem("Trail Color", () -> c.trailColor, v -> { c.trailColor = v; c.save(); }));
        trails.extras.add(Item.expand("Particle Shape", "Particle Shape", Category.COSMETICS, null, null,
                d -> { c.trailParticleShape = Math.floorMod(c.trailParticleShape + d, SnowlessConfig.TRAIL_PARTICLE_NAMES.length); c.save(); },
                c::getTrailParticleShapeName, null, null));
        trails.extras.add(Item.slider("Hologram Interval", "Hologram Interval", Category.COSMETICS,
                () -> (c.getTrailHologramInterval() - 0.15f) / 1.35f,
                t -> c.trailHologramInterval = 0.15f + (float) t * 1.35f,
                () -> String.format(Locale.US, "%.2fs", c.getTrailHologramInterval())));
        cosmetics.add(trails);

        // Мечи и яблоки: старые модели удалены, карточки оставлены как места под новые
        cosmetics.add(new Cosm("Swords", "sword", CosmeticsRenderer.PREVIEW_SWORD, Lang.SWORD_EN,
                c::getSwordStyle, v -> { c.swordStyle = v; c.save(); }, c::getSwordColor));
        cosmetics.add(new Cosm("Apples", "apple", CosmeticsRenderer.PREVIEW_APPLE, Lang.APPLE_EN,
                c::getAppleStyle, v -> { c.appleStyle = v; c.save(); }, c::getAppleColor));

        String[] partNames = new String[Lang.PARTICLE_STYLE_EN.length + 1];
        partNames[0] = "None";
        System.arraycopy(Lang.PARTICLE_STYLE_EN, 0, partNames, 1, Lang.PARTICLE_STYLE_EN.length);
        Cosm particles = new Cosm("Particles", "particles", -2, partNames,
                () -> c.whiteCrystals ? c.getParticleStyle() + 1 : 0,
                v -> { if (v == 0) c.whiteCrystals = false; else { c.whiteCrystals = true; c.particleStyle = v - 1; } c.save(); },
                c::getParticleColor);
        particles.extras.add(colorItem("Particle Color", () -> c.particleColor, v -> { c.particleColor = v; c.save(); }));
        particles.extras.add(Item.slider("Particle Count", "Particle Count", Category.COSMETICS,
                () -> c.getAmbientParticleCount() / 100.0,
                t -> c.ambientParticleCount = (int) Math.round(t * 100.0),
                () -> c.getAmbientParticleCount() == 0 ? "Off" : String.valueOf(c.getAmbientParticleCount())));
        cosmetics.add(particles);

        for (Group g : groups) g.anim = isOpen(g) ? 1f : 0f;
    }

    // ===================== Раскладка =====================

    private void computeLayout() {
        ph = Math.max(190f, Math.min(this.height - 24f, WIN_MAX_H));
        pw = Math.min(this.width - 20f, Math.round(ph * WIN_RATIO));
        if (pw < ph) ph = Math.max(170f, pw);
        float margin = Math.max(12f, this.width * 0.035f);
        sideLayout = this.width - pw - margin >= Math.max(140f, pw * 0.40f);
        px = sideLayout ? this.width - pw - margin : (this.width - pw) * 0.5f;
        py = (this.height - ph) * 0.5f;
        cx = px + WIN_PAD + RAIL_W + 8f;
        cw = px + pw - 11f - cx;
        listY0 = py + HEADER_H;
        viewH = ph - HEADER_H - WIN_PAD - 2f;
    }

    private float railX() { return px + WIN_PAD; }
    private float railY() { return py + WIN_PAD; }
    private float railH() { return ph - WIN_PAD * 2f; }

    // {y0, step, itemH}
    private float[] navMetrics() {
        int count = Category.values().length;
        float y0 = railY() + BRAND_H + 4f;
        float step = Math.min(23f, (railY() + railH() - 4f - y0) / count);
        return new float[]{y0, step, step - 2.5f};
    }

    private float[] searchRect() {
        float sw = Math.min(100f, cw * 0.36f);
        return new float[]{px + pw - sw - 10f, py + 9f, sw, 16f};
    }

    private float[] popupRect() {
        return new float[]{px + 12f, py + 12f, pw - 24f, ph - 24f};
    }

    private List<Group> groupsOf(Category cat) {
        List<Group> out = new ArrayList<>();
        for (Group g : groups) if (g.cat == cat) out.add(g);
        return out;
    }

    private static boolean isOpen(Group g) {
        return g.key.equals(OPEN_GROUP.get(g.cat));
    }

    private void openFirstGroup(Category cat) {
        VISITED.put(cat, true);
        if (OPEN_GROUP.containsKey(cat)) return;
        for (Group g : groups) {
            if (g.cat == cat) { OPEN_GROUP.put(cat, g.key); return; }
        }
    }

    private List<View> getViews(String q) {
        String s = q.trim().toLowerCase(Locale.ROOT);
        List<View> out = new ArrayList<>();
        if (s.isEmpty()) return out;
        for (Group g : groups) {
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

    private void toggleGroup(Group g) {
        if (isOpen(g)) OPEN_GROUP.remove(g.cat);
        else OPEN_GROUP.put(g.cat, g.key);
        if (expanded != null && !g.items.contains(expanded)) { expanded = null; dragPickerPart = 0; }
        listenBind = null;
        dragSlider = null;
    }

    private void selectCategory(Category cat) {
        if (cat == selected && search.isEmpty()) return;
        outgoing = search.isEmpty() ? selected : null;
        outScroll = scrollY;
        slideDir = cat.ordinal() >= selected.ordinal() ? 1f : -1f;
        selected = cat;
        lastCategory = cat;
        search = "";
        scrollY = 0f;
        targetScrollY = 0f;
        tabAnim = 0f;
        expanded = null;
        listenBind = null;
        if (!VISITED.getOrDefault(cat, false)) openFirstGroup(cat);
        playClick();
    }

    private static float approach(float cur, float target, float speed, float dt) {
        float v = GlassUi.smooth(cur, target, speed, dt);
        return Math.abs(target - v) < 0.002f ? target : v;
    }

    private static float smoothstep(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return c * c * (3f - 2f * c);
    }

    private static float time() {
        return (System.currentTimeMillis() % 100000L) / 1000f;
    }

    private static int a(int color, float alpha) {
        return GlassUi.applyAlpha(color, alpha);
    }

    private boolean onScreen(float y, float h) {
        return y + h >= listY0 - 4f && y <= listY0 + viewH + 4f;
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
        closing = true;
        dragSlider = null; listenBind = null; dragPickerPart = 0; searchFocus = false; dragCam = false;
        InspectCamera.setMenuWanted(false, 0.5f);
    }

    private boolean camActive() {
        return InspectCamera.isMenuPreviewActive(MinecraftClient.getInstance());
    }

    // Размытие мира за окном — только когда камера меню выключена (иначе модель должна быть чёткой)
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

    private void text(DrawContext ctx, String s, float x, float y, int color, float scale) {
        GlassUi.drawText(ctx, this.textRenderer, s, x, y, color, scale);
    }

    private void textC(DrawContext ctx, String s, float centerX, float y, int color, float scale) {
        GlassUi.drawText(ctx, this.textRenderer, s, centerX - GlassUi.getTextWidth(this.textRenderer, s, scale) * 0.5f, y, color, scale);
    }

    private float tw(String s, float scale) {
        return GlassUi.getTextWidth(this.textRenderer, s, scale);
    }

    private String fit(String s, float scale, float maxW) {
        if (maxW <= 4f) return "";
        if (tw(s, scale) <= maxW) return s;
        int n = s.length();
        while (n > 1 && tw(s.substring(0, n) + "..", scale) > maxW) n--;
        return s.substring(0, n).trim() + "..";
    }

    private String[] wrap2(String s, float scale, float maxW) {
        if (tw(s, scale) <= maxW) return new String[]{s};
        String[] words = s.split(" ");
        String line = "";
        int i = 0;
        for (; i < words.length; i++) {
            String cand = line.isEmpty() ? words[i] : line + " " + words[i];
            if (tw(cand, scale) > maxW && !line.isEmpty()) break;
            line = cand;
        }
        if (i >= words.length) return new String[]{fit(line, scale, maxW)};
        String rest = String.join(" ", java.util.Arrays.copyOfRange(words, i, words.length));
        return new String[]{fit(line, scale, maxW), fit(rest, scale, maxW)};
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float d) {}

    @Override
    public void removed() {
        InspectCamera.setMenuWanted(false, 0.5f);
        super.removed();
    }

    // ===================== Отрисовка =====================

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;

        if (closing) {
            openAnim = Math.max(0f, openAnim - dt * 8.5f);
            if (openAnim <= 0.01f) { super.close(); return; }
        } else {
            openAnim = Math.min(1f, openAnim + dt * 6.2f);
        }

        computeLayout();
        MinecraftClient mc = MinecraftClient.getInstance();
        boolean camAllowed = SnowlessClient.CONFIG.menuCamera && sideLayout && mc.world != null && mc.player != null;
        InspectCamera.setMenuWanted(!closing && camAllowed, (px * 0.5f) / Math.max(1f, this.width));
        boolean camOn = camAllowed && camActive();

        float ease = GlassUi.easeOutCubic(openAnim);
        if (tabAnim < 1f) { tabAnim = Math.min(1f, tabAnim + dt * 6.4f); if (tabAnim >= 1f) outgoing = null; }
        pillIdx = GlassUi.smooth(pillIdx, selected.ordinal(), 18f, dt);
        searchAnim = GlassUi.smooth(searchAnim, searchFocus ? 1f : 0f, 15f, dt);

        int accent = SnowlessClient.CONFIG.getUiAccent();
        Pal pal = new Pal(accent, GlassUi.brighten(accent, 0.34f), GlassUi.darken(accent, 0.56f));

        if (camOn) {
            // Затемняем только правую часть, где окно: модель слева остаётся чистой и чёткой
            float gx = px - 110f;
            GlassUi.drawRoundedHorizontalGradient(ctx, gx, 0f, this.width - gx, this.height, 0f,
                    0x00000000, a(0x7805070C, ease));
            camHintAnim = GlassUi.smooth(camHintAnim, popup == null && !dragCam ? 1f : 0.35f, 4f, dt);
            String hint = "Drag to rotate  |  Scroll to zoom  |  Right-click to reset";
            text(ctx, hint, 14f, this.height - 16f, a(0xFFC8D2E4, ease * 0.55f * camHintAnim), 0.58f);
        } else {
            applyFrostedBackdrop();
            ctx.fill(0, 0, this.width, this.height, a(0x4A05070C, ease));
        }

        // Анимации карточек: выдвижная палитра и смена режима
        for (Group g : groups) for (Item it : g.items) tickItem(it, dt);
        for (Cosm c : cosmetics) for (Item it : c.extras) tickItem(it, dt);

        float offX = (1f - ease) * 26f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(offX, 0f, 0f);

        drawWindow(ctx, ease, pal);
        boolean inter = !closing && popup == null;
        renderRail(ctx, mouseX, mouseY, ease, dt, pal, inter);
        renderHeader(ctx, ease, pal);

        for (Group g : groups) { g.tileLaid = false; for (Item it : g.items) it.laid = false; }

        boolean searching = !search.isEmpty();
        float maxScroll = Math.max(0f, contentH - viewH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        float prevS = scrollY;
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);
        scrollBarA = GlassUi.smooth(scrollBarA, maxScroll > 1f ? (Math.abs(scrollY - prevS) > 0.05f ? 0.92f : 0.30f) : 0f, 10f, dt);

        float listB = listY0 + viewH;
        boolean inView = inter && isInside(mouseX, mouseY, cx - 2f, listY0 - 2f, cw + 4f, viewH + 4f);
        float tabEase = GlassUi.easeOutCubic(tabAnim);
        scissor(ctx, cx - 3f, listY0 - 1f, px + pw - 5f, listB + 1f);
        if (outgoing != null && tabAnim < 0.99f) {
            renderContent(ctx, outgoing, false, cx, listY0 - slideDir * 9f * tabEase - outScroll, cw,
                    mouseX, mouseY, false, ease * (1f - tabEase), dt, false, pal);
        }
        float h = renderContent(ctx, selected, searching, cx, listY0 + slideDir * 10f * (1f - tabEase) - scrollY, cw,
                mouseX, mouseY, inView, ease * tabEase, dt, true, pal);
        if (tabAnim >= 0.99f || outgoing == null) contentH = h + 6f;
        ctx.disableScissor();

        if (scrollBarA > 0.01f && maxScroll > 1f) {
            float sbX = px + pw - 6.5f;
            float thumbH = Math.max(18f, viewH * Math.max(0.18f, viewH / (viewH + maxScroll)));
            float thumbY = listY0 + (scrollY / maxScroll) * (viewH - thumbH);
            GlassUi.drawRoundedRect(ctx, sbX, listY0, 2f, viewH, 1f, a(0x16FFFFFF, ease * scrollBarA));
            GlassUi.drawRoundedRect(ctx, sbX, thumbY, 2f, thumbH, 1f, a(0xCC000000 | pal.bright(), ease * scrollBarA));
        }

        renderPopup(ctx, mouseX, mouseY, dt, ease, pal);
        ctx.getMatrices().pop();
    }

    private void tickItem(Item it, float dt) {
        it.drawerAnim = approach(it.drawerAnim, (it == expanded && it.colorGet != null) ? 1f : 0f, 14f, dt);
        it.carAnim = Math.min(1f, it.carAnim + dt * 7.5f);
    }

    private void drawWindow(DrawContext ctx, float ease, Pal pal) {
        int glass = SnowlessClient.CONFIG.menuGlassColor;
        float glassOp = Math.max(0.60f, ((glass >>> 24) & 0xFF) / 255f);
        int rgb = glass & 0x00FFFFFF;

        GlassUi.drawSoftShadow(ctx, px, py + 3f, pw, ph, WIN_R, 22f, a(0x96000000, ease));
        // Стекло: сверху светлее, к низу глубже
        GlassUi.drawRoundedGradient(ctx, px, py, pw, ph, WIN_R,
                a((Math.round(glassOp * 228) << 24) | GlassUi.brighten(rgb, 0.08f), ease),
                a((Math.round(glassOp * 244) << 24) | GlassUi.darken(rgb, 0.62f), ease));
        // Мягкие цветные рефлексы в толще стекла
        scissor(ctx, px, py, px + pw, py + ph);
        GlassUi.drawGlowCircle(ctx, px + pw * 0.86f, py + 4f, pw * 0.30f, a(0x1A000000 | pal.accent(), ease));
        GlassUi.drawGlowCircle(ctx, px + pw * 0.16f, py + ph + 6f, pw * 0.28f, a(0x10000000 | pal.accent(), ease));
        ctx.disableScissor();
        // Лаковый глянец: широкая светлая полоса сверху, тонкая внутренняя кромка и яркий блик по верху
        GlassUi.drawRoundedGradient(ctx, px, py, pw, ph * 0.36f, WIN_R, a(0x20FFFFFF, ease), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, px + 1f, py + 1f, pw - 2f, ph - 2f, WIN_R - 1f, 0.6f, a(0x12FFFFFF, ease));
        GlassUi.drawRoundedOutline(ctx, px, py, pw, ph, WIN_R, 0.8f, a(0x38FFFFFF, ease));
        GlassUi.drawTopHighlight(ctx, px, py, pw, WIN_R, a(0x88FFFFFF, ease));
    }

    private void renderRail(DrawContext ctx, int mx, int my, float ease, float dt, Pal pal, boolean inter) {
        float rx = railX(), ry = railY(), rw = RAIL_W, rh = railH();
        // Утопленная стеклянная колонка навигации
        GlassUi.drawRoundedGradient(ctx, rx, ry, rw, rh, 10f, a(0x46000000, ease), a(0x62000000, ease));
        GlassUi.drawRoundedGradient(ctx, rx, ry, rw, 22f, 10f, a(0x12FFFFFF, ease), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, rx, ry, rw, rh, 10f, 0.6f, a(0x18FFFFFF, ease));

        // Марка: снежинка + имя
        float by = ry + BRAND_H * 0.5f + 0.5f;
        GlassUi.drawGlowCircle(ctx, rx + 12f, by, 9f, a(0x46000000 | pal.accent(), ease));
        Icons.glyph(ctx, "snow", rx + 12f, by, 4.4f, a(0xFF000000 | pal.bright(), ease), time());
        text(ctx, "Snowless", rx + 20.5f, by - 2.7f, a(0xFFF2F6FC, ease), 0.58f);
        GlassUi.drawRoundedHorizontalGradient(ctx, rx + 6f, ry + BRAND_H, rw - 12f, 0.6f, 0f,
                a(0x26FFFFFF, ease), a(0x04FFFFFF, ease));

        Category[] cats = Category.values();
        float[] n = navMetrics();
        float y0 = n[0], step = n[1], ih = n[2];
        float navX = rx + 3f, navW = rw - 6f;

        if (search.isEmpty()) {
            float pillY = y0 + pillIdx * step;
            GlassUi.drawRoundedHorizontalGradient(ctx, navX, pillY, navW, ih, 6f,
                    a(0x6A000000 | pal.accent(), ease), a(0x20000000 | pal.accent(), ease));
            GlassUi.drawRoundedGradient(ctx, navX, pillY, navW, ih * 0.5f, 6f, a(0x26FFFFFF, ease), 0x00FFFFFF);
            GlassUi.drawRoundedOutline(ctx, navX, pillY, navW, ih, 6f, 0.7f, a(0x78000000 | pal.bright(), ease));
            GlassUi.drawRoundedRect(ctx, navX + 1.6f, pillY + ih * 0.26f, 1.8f, ih * 0.48f, 0.9f, a(0xFF000000 | pal.bright(), ease));
        }

        for (int i = 0; i < cats.length; i++) {
            float ty = y0 + i * step;
            boolean act = cats[i] == selected && search.isEmpty();
            boolean hov = inter && isInside(mx, my, navX, ty, navW, ih);
            catHover[i] = GlassUi.smooth(catHover[i], hov && !act ? 1f : 0f, 15f, dt);
            if (catHover[i] > 0.01f) {
                GlassUi.drawRoundedRect(ctx, navX, ty, navW, ih, 6f, a(0x12FFFFFF, ease * catHover[i]));
            }
            boolean iconed = cats[i].iconed();
            int tc = act ? 0xFFFFFFFF : GlassUi.lerpColor(0xFF8F99AD, 0xFFE8EEF8, catHover[i]);
            float labelMax = navW - 12f - (iconed ? 10f : 0f);
            text(ctx, fit(cats[i].shortName, 0.56f, labelMax), navX + 7f + catHover[i] * 0.8f,
                    ty + (ih - 5.3f) * 0.5f, a(tc, ease), 0.56f);
            if (iconed) {
                int ic = act ? 0xFFFFFFFF : GlassUi.lerpColor(0xFF7F8BA2, 0xFF000000 | pal.bright(), catHover[i]);
                Icons.glyph(ctx, cats[i].icon, navX + navW - 7.5f, ty + ih * 0.5f, 3.6f, a(ic, ease), time());
            }
        }
    }

    private void renderHeader(DrawContext ctx, float ease, Pal pal) {
        boolean searching = !search.isEmpty();
        String title = searching ? "Search" : selected.title();
        float[] s = searchRect();
        text(ctx, fit(title, 0.88f, s[0] - cx - 8f), cx + 1f, py + 10f, a(0xFFF4F7FC, ease), 0.88f);

        String sub;
        if (searching) {
            int n = 0;
            for (View v : getViews(search)) n += v.items().size();
            sub = n + (n == 1 ? " match" : " matches");
        } else if (selected == Category.COSMETICS) {
            sub = cosmetics.size() + " collections - live preview";
        } else {
            List<Group> gs = groupsOf(selected);
            int n = 0;
            for (Group g : gs) n += g.items.size();
            sub = gs.size() + (gs.size() == 1 ? " section" : " sections") + " - " + n + " settings";
        }
        text(ctx, fit(sub, 0.50f, s[0] - cx - 8f), cx + 1f, py + 21.5f, a(0xFF7F8BA2, ease), 0.50f);

        float sx = s[0], sy = s[1], sw = s[2], sh = s[3];
        GlassUi.drawRoundedRect(ctx, sx, sy, sw, sh, 8f, a(GlassUi.lerpColor(0x7A121620, 0xB01A2130, searchAnim), ease));
        GlassUi.drawRoundedGradient(ctx, sx, sy, sw, sh * 0.5f, 8f, a(0x10FFFFFF, ease), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, sx, sy, sw, sh, 8f, 0.7f, a(GlassUi.lerpColor(0x20FFFFFF, 0x90000000 | pal.accent(), searchAnim), ease));
        Icons.glyph(ctx, "search", sx + 9f, sy + sh * 0.5f, 3.4f, a(GlassUi.lerpColor(0xFF6B7488, 0xFF000000 | pal.bright(), searchAnim), ease), 0f);
        boolean blink = searchFocus && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String sTxt = search.isEmpty() && !searchFocus ? "Search..." : search + (blink ? "|" : "");
        text(ctx, fit(sTxt, 0.62f, sw - 22f), sx + 16f, sy + 4.9f,
                a(search.isEmpty() && !searchFocus ? 0xFF6B7488 : 0xFFF0F4FC, ease), 0.62f);

        GlassUi.drawRoundedHorizontalGradient(ctx, cx, py + HEADER_H - 3.5f, px + pw - 10f - cx, 0.7f, 0f,
                a(0x30FFFFFF, ease), a(0x02FFFFFF, ease));
    }

    private float renderContent(DrawContext ctx, Category cat, boolean searching, float x, float y, float w,
                                int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        if (alpha <= 0.015f) return 0f;
        if (searching) return renderSearch(ctx, getViews(search), x, y, w, mx, my, inter, alpha, dt, upd, pal);
        if (cat == Category.COSMETICS) return renderCosmetics(ctx, x, y, w, mx, my, inter, alpha, dt, upd, pal);
        return renderGroupGrid(ctx, groupsOf(cat), x, y, w, mx, my, inter, alpha, dt, upd, pal);
    }

    // ---------- Подкаталоги: плитки по 4 в ряд, под рядом выдвигается панель выбранной плитки ----------

    private float renderGroupGrid(DrawContext ctx, List<Group> gs, float x, float y0, float w, int mx, int my,
                                  boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        int cols = w >= 250f ? 4 : 3;
        float tileW = (w - TILE_GAP * (cols - 1)) / cols;
        float y = y0;
        for (int start = 0; start < gs.size(); start += cols) {
            int end = Math.min(gs.size(), start + cols);
            if (start > 0) y += TILE_GAP;
            for (int i = start; i < end; i++) {
                Group g = gs.get(i);
                float tx = x + (i - start) * (tileW + TILE_GAP);
                if (upd) {
                    g.anim = approach(g.anim, isOpen(g) ? 1f : 0f, 10f, dt);
                    g.tileX = tx; g.tileY = y; g.tileW = tileW; g.tileH = TILE_H; g.tileLaid = true;
                }
                if (onScreen(y, TILE_H)) drawTile(ctx, g, tx, y, tileW, TILE_H, mx, my, inter, alpha, dt, pal);
            }
            y += TILE_H;
            for (int i = start; i < end; i++) {
                Group g = gs.get(i);
                if (g.anim <= 0.004f) continue;
                float e = smoothstep(g.anim);
                float full = panelHeight(g.items, w);
                float h = full * e;
                y += TILE_GAP * e;
                if (onScreen(y, h)) {
                    drawPanel(ctx, g, x, y, w, h, full, mx, my, inter, alpha * Math.min(1f, g.anim * 1.5f), dt, upd, pal);
                }
                y += h;
            }
        }
        return y - y0;
    }

    private void drawTile(DrawContext ctx, Group g, float x, float y, float w, float h, int mx, int my, boolean inter,
                          float alpha, float dt, Pal pal) {
        boolean hov = inter && my >= listY0 && my <= listY0 + viewH && isInside(mx, my, x, y, w, h);
        g.hover = GlassUi.smooth(g.hover, hov ? 1f : 0f, 14f, dt);
        float open = g.anim, hv = g.hover;
        float ty = y - hv * 1.2f;

        if (hv > 0.02f) GlassUi.drawSoftShadow(ctx, x, ty + 2f, w, h, 10f, 5f * hv, a(0x50000000, alpha * hv));
        GlassUi.drawRoundedGradient(ctx, x, ty, w, h, 10f,
                a(GlassUi.lerpColor(0xB8202838, 0xCE29334A, hv), alpha),
                a(GlassUi.lerpColor(0xC6131823, 0xD8192030, hv), alpha));
        if (open > 0.01f) {
            GlassUi.drawRoundedGradient(ctx, x, ty, w, h, 10f,
                    a(0x4C000000 | pal.accent(), alpha * open), a(0x12000000 | pal.accent(), alpha * open));
        }
        // Глянец: светлая верхняя половина и тонкий блик по кромке
        GlassUi.drawRoundedGradient(ctx, x, ty, w, h * 0.48f, 10f, a(0x18FFFFFF, alpha), 0x00FFFFFF);
        int border = GlassUi.lerpColor(GlassUi.lerpColor(0x1CFFFFFF, 0x40FFFFFF, hv), 0x90000000 | pal.bright(), open);
        GlassUi.drawRoundedOutline(ctx, x, ty, w, h, 10f, 0.75f, a(border, alpha));
        GlassUi.drawTopHighlight(ctx, x, ty, w, 10f, a(0x3CFFFFFF, alpha));

        int tc = GlassUi.lerpColor(0xFFC4CDDD, 0xFFFFFFFF, Math.max(open, hv));
        if (g.icon != null) {
            float iconY = ty + 16f;
            GlassUi.drawGlowCircle(ctx, x + w * 0.5f, iconY, 13f, a(0x30000000 | pal.accent(), alpha * (0.35f + 0.65f * Math.max(open, hv))));
            int ic = GlassUi.lerpColor(GlassUi.lerpColor(0xFF8D99AF, 0xFF000000 | pal.bright(), hv * 0.8f), 0xFFFFFFFF, open);
            Icons.glyph(ctx, g.icon, x + w * 0.5f, iconY, 7.0f, a(ic, alpha), time());

            String[] lines = wrap2(g.title(), 0.56f, w - 8f);
            float tyy = lines.length == 1 ? ty + 29.5f : ty + 27f;
            for (int i = 0; i < lines.length; i++) textC(ctx, lines[i], x + w * 0.5f, tyy + i * 7.4f, a(tc, alpha), 0.56f);
        } else {
            // Без иконки: название по центру плитки, чуть крупнее
            String[] lines = wrap2(g.title(), 0.60f, w - 10f);
            float block = 5.6f + (lines.length - 1) * 8.0f;
            float tyy = ty + (h - 12f) * 0.5f - block * 0.5f + 1.5f;
            for (int i = 0; i < lines.length; i++) textC(ctx, lines[i], x + w * 0.5f, tyy + i * 8.0f, a(tc, alpha), 0.60f);
        }

        int total = 0, onCnt = 0;
        for (Item it : g.items) {
            if (it.boolGet == null) continue;
            total++;
            if (it.boolGet.getAsBoolean()) onCnt++;
        }
        if (total > 0) {
            int n = Math.min(total, 6);
            int lit = total > 6 ? Math.round(onCnt * 6f / total) : onCnt;
            float dw = 5.4f;
            float sx = x + w * 0.5f - (n - 1) * dw * 0.5f;
            for (int k = 0; k < n; k++) {
                GlassUi.drawCircle(ctx, sx + k * dw, ty + h - 6.5f, 1.55f,
                        a(k < lit ? (0xFF000000 | pal.bright()) : 0x3CFFFFFF, alpha));
            }
        } else {
            String cnt = g.items.size() + (g.items.size() == 1 ? " option" : " options");
            textC(ctx, cnt, x + w * 0.5f, ty + h - 9.5f, a(0xFF77839A, alpha), 0.47f);
        }
    }

    private float panelHeight(List<Item> items, float w) {
        return PANEL_PAD * 2f + itemsHeight(items, w - PANEL_PAD * 2f);
    }

    private static float itemsHeight(List<Item> items, float w) {
        int cols = w >= 230f ? 2 : 1;
        float h = 0f;
        for (int start = 0; start < items.size(); start += cols) {
            if (start > 0) h += CARD_GAP;
            h += CARD_H;
            int end = Math.min(items.size(), start + cols);
            for (int i = start; i < end; i++) {
                Item it = items.get(i);
                if (it.colorGet == null || it.drawerAnim <= 0.01f) continue;
                h += (CARD_GAP + DRAWER_H) * it.drawerAnim;
            }
        }
        return h;
    }

    private void drawPanel(DrawContext ctx, Group g, float x, float y, float w, float h, float full, int mx, int my,
                           boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        float clipT = Math.max(y, listY0), clipB = Math.min(y + h, listY0 + viewH);
        if (clipB <= clipT) return;
        boolean clip = h < full - 0.5f;
        if (clip) scissor(ctx, x - 2f, y, x + w + 2f, y + h);
        GlassUi.drawRoundedGradient(ctx, x, y, w, full, 10f, a(0x7E1B2232, alpha), a(0x8C121722, alpha));
        GlassUi.drawRoundedGradient(ctx, x, y, w, Math.min(full, 28f), 10f, a(0x10FFFFFF, alpha), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, x, y, w, full, 10f, 0.7f, a(0x30000000 | pal.accent(), alpha));
        // Метка-«язычок» под плиткой, которой принадлежит панель
        float nx = g.tileX + g.tileW * 0.5f;
        GlassUi.drawRoundedRect(ctx, nx - 9f, y - 1.2f, 18f, 2.4f, 1.2f, a(0xE0000000 | pal.bright(), alpha));
        renderItems(ctx, g.items, x + PANEL_PAD, y + PANEL_PAD, w - PANEL_PAD * 2f, mx, my,
                inter && my >= clipT && my <= clipB, alpha, dt, upd, pal, clipT, clipB);
        if (clip) ctx.disableScissor();
    }

    private float renderItems(DrawContext ctx, List<Item> items, float x, float y, float w, int mx, int my,
                              boolean inter, float alpha, float dt, boolean upd, Pal pal, float clipT, float clipB) {
        int cols = w >= 230f ? 2 : 1;
        float colW = (w - CARD_GAP * (cols - 1)) / cols;
        float cy = y;
        for (int start = 0; start < items.size(); start += cols) {
            if (start > 0) cy += CARD_GAP;
            int end = Math.min(items.size(), start + cols);
            for (int i = start; i < end; i++) {
                Item it = items.get(i);
                float ix = x + (i - start) * (colW + CARD_GAP);
                if (upd) {
                    it.laid = true;
                    it.layX = ix; it.layY = cy; it.layW = colW;
                    it.clipTop = clipT; it.clipBot = clipB;
                }
                if (cy + CARD_H >= clipT - 2f && cy <= clipB + 2f) {
                    renderCard(ctx, it, ix, cy, colW, mx, my, inter, alpha, dt, upd, pal);
                }
            }
            cy += CARD_H;
            for (int i = start; i < end; i++) {
                Item it = items.get(i);
                if (it.colorGet == null || it.drawerAnim <= 0.01f) continue;
                float e = it.drawerAnim;
                cy += CARD_GAP * e;
                float dh = DRAWER_H * e;
                if (upd) { it.drawerX = x; it.drawerY = cy; it.drawerW = w; }
                if (cy + dh >= clipT && cy <= clipB) {
                    scissor(ctx, x - 1f, cy, x + w + 1f, cy + dh);
                    renderDrawer(ctx, it, x, cy, w, alpha * Math.min(1f, e * 1.4f), upd, pal);
                    ctx.disableScissor();
                }
                cy += dh;
            }
        }
        return cy - y;
    }

    private void renderCard(DrawContext ctx, Item it, float x, float y, float w, int mx, int my, boolean inter,
                            float alpha, float dt, boolean upd, Pal pal) {
        boolean hasBool = it.boolGet != null;
        boolean on = !hasBool || it.boolGet.getAsBoolean();
        boolean hov = inter && (dragSlider == it || listenBind == it || isInside(mx, my, x, y, w, CARD_H));
        it.toggleAnim = GlassUi.smooth(it.toggleAnim, on ? 1f : 0f, 15f, dt);
        it.hoverAnim = GlassUi.smooth(it.hoverAnim, hov ? 1f : 0f, 14f, dt);
        float hv = it.hoverAnim;

        boolean focus = it == expanded || it == listenBind;
        int border = focus ? (0xA0000000 | pal.bright())
                : GlassUi.lerpColor(0x18FFFFFF, 0x55000000 | pal.accent(), Math.max(hasBool ? it.toggleAnim * 0.75f : 0f, hv * 0.55f));
        GlassUi.drawRoundedGradient(ctx, x, y, w, CARD_H, 8f,
                a(GlassUi.lerpColor(0xC0212838, 0xD82A3346, hv), alpha),
                a(GlassUi.lerpColor(0xC8161B27, 0xDC1C2331, hv), alpha));
        GlassUi.drawRoundedGradient(ctx, x, y, w, CARD_H * 0.52f, 8f, a(0x12FFFFFF, alpha), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, x, y, w, CARD_H, 8f, 0.7f, a(border, alpha));
        if (hasBool && it.toggleAnim > 0.02f) {
            GlassUi.drawRoundedRect(ctx, x + 1.6f, y + 8f, 2f, CARD_H - 16f, 1f, a(0xF0000000 | pal.bright(), alpha * it.toggleAnim));
        }

        int titleCol = hasBool
                ? GlassUi.lerpColor(0xFFA4AEC2, 0xFFF7FAFF, Math.max(it.toggleAnim, hv * 0.55f))
                : GlassUi.lerpColor(0xFFDCE3F0, 0xFFFFFFFF, hv);
        float lx = x + 9f;

        switch (it.kind) {
            case TOGGLE -> {
                text(ctx, fit(it.label(), 0.62f, w - 44f), lx, y + 11.2f, a(titleCol, alpha), 0.62f);
                drawSwitch(ctx, x + w - 29f, y + 9.75f, it.toggleAnim, alpha, pal);
            }
            case SLIDER -> {
                float tv = (float) Math.max(0.0, Math.min(1.0, it.slideGet.getAsDouble()));
                it.slideDisp = GlassUi.smooth(it.slideDisp, tv, 22f, dt);
                String vl = it.valLbl.get();
                float vw = tw(vl, 0.56f);
                text(ctx, fit(it.label(), 0.60f, w - vw - 24f), lx, y + 6.4f, a(titleCol, alpha), 0.60f);
                text(ctx, vl, x + w - 9f - vw, y + 6.7f, a(0xFFA6B2C8, alpha), 0.56f);
                float trX = lx, trW = w - 18f, trY = y + 19.5f;
                if (upd) { it.trackX = trX; it.trackW = trW; }
                GlassUi.drawRoundedRect(ctx, trX, trY, trW, 3.6f, 1.8f, a(0xFF0F131C, alpha));
                if (it.slideDisp > 0.005f) {
                    GlassUi.drawRoundedHorizontalGradient(ctx, trX, trY, Math.max(3.6f, trW * it.slideDisp), 3.6f, 1.8f,
                            a(0xFF000000 | pal.dark(), alpha), a(0xFF000000 | pal.bright(), alpha));
                }
                float kx = trX + trW * it.slideDisp;
                GlassUi.drawCircle(ctx, kx, trY + 2.3f, 4.2f, a(0x40000000, alpha));
                GlassUi.drawCircle(ctx, kx, trY + 1.8f, 3.6f, a(0xFFF7FAFF, alpha));
            }
            case BIND, ACTION -> {
                boolean lis = it == listenBind;
                String lbl = it.kind == Kind.ACTION ? it.valLbl.get()
                        : (lis ? "Press..." : SnowlessClient.getKeyDisplayName(it.keyGet.getAsInt()));
                float lw = tw(lbl, 0.58f);
                float bw = Math.max(38f, lw + 12f);
                float bx = x + w - bw - 7f, by = y + 7.5f;
                text(ctx, fit(it.label(), 0.62f, w - bw - 24f), lx, y + 11.2f, a(titleCol, alpha), 0.62f);
                GlassUi.drawRoundedHorizontalGradient(ctx, bx, by, bw, 15f, 7.5f,
                        a(lis ? (0x66000000 | pal.accent()) : (0x34000000 | pal.dark()), alpha),
                        a(lis ? (0x88000000 | pal.bright()) : (0x50000000 | pal.accent()), alpha));
                GlassUi.drawRoundedGradient(ctx, bx, by, bw, 7f, 7f, a(0x16FFFFFF, alpha), 0x00FFFFFF);
                GlassUi.drawRoundedOutline(ctx, bx, by, bw, 15f, 7.5f, 0.7f, a(lis ? 0xFFFFFFFF : (0x70000000 | pal.bright()), alpha));
                text(ctx, lbl, bx + (bw - lw) * 0.5f, by + 4.4f, a(0xFFFFFFFF, alpha), 0.58f);
            }
            case THEME -> {
                if (SnowlessClient.CONFIG.lastTheme == it.themeIdx.getAsInt()) {
                    GlassUi.drawRoundedOutline(ctx, x + 0.5f, y + 0.5f, w - 1f, CARD_H - 1f, 8f, 1.1f, a(0xBB000000 | pal.bright(), alpha));
                }
                text(ctx, fit(it.label(), 0.62f, w - 52f), lx, y + 11.2f, a(titleCol, alpha), 0.62f);
                int[] prev = SnowlessClient.CONFIG.getThemePreview(it.themeIdx.getAsInt());
                float dx = x + w - 12f;
                for (int k = 2; k >= 0; k--) {
                    GlassUi.drawCircle(ctx, dx, y + CARD_H * 0.5f, 3.4f, a(0xFF000000 | prev[k], alpha));
                    GlassUi.drawRing(ctx, dx, y + CARD_H * 0.5f, 4.2f, 0.6f, a(0x55FFFFFF, alpha));
                    dx -= 10f;
                }
            }
            case EXPAND -> {
                if (hasBool) drawSwitch(ctx, x + w - 29f, y + 4.5f, it.toggleAnim, alpha, pal);
                float labelMax = w - 18f - (hasBool ? 26f : 0f);
                boolean twoLine = it.modeStep != null || it.colorGet != null;
                if (!twoLine) {
                    text(ctx, fit(it.label(), 0.62f, labelMax), lx, y + 11.2f, a(titleCol, alpha), 0.62f);
                    break;
                }
                text(ctx, fit(it.label(), 0.60f, labelMax), lx, y + 5.6f, a(titleCol, alpha), 0.60f);
                float lineY = y + 18.4f;
                if (it.colorGet != null) {
                    float dx = x + w - 13f, dy = y + 21f;
                    if (it.color2Get != null) {
                        int c2 = it.color2Get.getAsInt() & 0x00FFFFFF;
                        GlassUi.drawCircle(ctx, dx - 7f, dy, 3.6f, a(0xFF000000 | c2, alpha));
                        GlassUi.drawRing(ctx, dx - 7f, dy, 4.6f, 0.7f, a(0x88FFFFFF, alpha));
                    }
                    int c1 = it.colorGet.getAsInt() & 0x00FFFFFF;
                    GlassUi.drawCircle(ctx, dx, dy, 4.3f, a(0xFF000000 | c1, alpha));
                    GlassUi.drawRing(ctx, dx, dy, 5.5f, 0.8f, a(0xBBFFFFFF, alpha));
                }
                if (it.modeStep != null && it.modeLbl != null) {
                    float modeR = modeAreaRight(it, x, w);
                    int chev = a(0xFF000000 | pal.bright(), alpha);
                    Icons.glyph(ctx, "chev-l", lx + 2.5f, lineY + 2.6f, 2.6f, chev, 0f);
                    Icons.glyph(ctx, "chev-r", modeR - 2.5f, lineY + 2.6f, 2.6f, chev, 0f);
                    float zoneL = lx + 9f, zoneR = modeR - 9f;
                    String ml = fit(it.modeLbl.get(), 0.58f, zoneR - zoneL);
                    GlassUi.drawCarouselText(ctx, this.textRenderer, it.carPrev, ml, (zoneL + zoneR) * 0.5f, lineY,
                            it.carAnim, it.carDir, a(0xFFEAF0FA, alpha), 0.58f);
                } else if (it.colorGet != null) {
                    String hex = String.format(Locale.US, "#%06X", it.activeColor() & 0x00FFFFFF);
                    text(ctx, hex, lx, lineY, a(0xFF8E9AB0, alpha), 0.55f);
                }
            }
        }
    }

    private static float modeAreaRight(Item it, float x, float w) {
        return x + w - (it.colorGet != null ? (it.color2Get != null ? 31f : 24f) : 8f);
    }

    private void drawSwitch(DrawContext ctx, float x, float y, float anim, float alpha, Pal pal) {
        int trL = GlassUi.lerpColor(0xFF1B202B, 0xFF000000 | pal.dark(), anim);
        int trR = GlassUi.lerpColor(0xFF262C3A, 0xFF000000 | pal.bright(), anim);
        GlassUi.drawRoundedHorizontalGradient(ctx, x, y, 21f, 10.5f, 5.25f, a(trL, alpha), a(trR, alpha));
        GlassUi.drawRoundedGradient(ctx, x, y, 21f, 5.2f, 5f, a(0x18FFFFFF, alpha), 0x00FFFFFF);
        float kx = x + 5.25f + 10.5f * anim;
        GlassUi.drawCircle(ctx, kx, y + 5.8f, 4.5f, a(0x45000000, alpha));
        GlassUi.drawCircle(ctx, kx, y + 5.25f, 4.0f, a(0xFFF7FAFF, alpha));
    }

    private void renderDrawer(DrawContext ctx, Item it, float x, float y, float w, float al, boolean upd, Pal pal) {
        GlassUi.drawRoundedGradient(ctx, x, y, w, DRAWER_H, 9f, a(0xA0141924, al), a(0xAC101420, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, DRAWER_H, 9f, 0.7f, a(0x40000000 | pal.accent(), al));

        float ix = x + 8f, iw = w - 16f, top = y + 7f, svH = 50f;
        if (upd) { it.svX = ix; it.svY = top; it.svW = iw; it.svH = svH; }
        float[] hsv = (it == expanded) ? new float[]{pHue, pSat, pVal} : GlassUi.rgbToHsv(it.activeColor() & 0x00FFFFFF);
        float alv = (it == expanded) ? pAlpha : (((it.activeColor() >>> 24) & 0xFF) / 255f);

        GlassUi.drawSvSquare(ctx, ix, top, iw, svH, hsv[0], al);
        GlassUi.drawRing(ctx, ix + hsv[1] * iw, top + (1f - hsv[2]) * svH, 3.8f, 1.1f, a(0xFFFFFFFF, al));

        float hueY = top + svH + 6f;
        if (upd) it.hueY = hueY;
        GlassUi.drawHueBar(ctx, ix, hueY, iw, 7f, al);
        GlassUi.drawCircle(ctx, ix + hsv[0] * iw, hueY + 3.5f, 3.6f, a(0xFFFFFFFF, al));

        float alpY = hueY + 12.5f;
        if (upd) it.alpY = alpY;
        int rgb = GlassUi.hsvToRgb(hsv[0], hsv[1], hsv[2]);
        GlassUi.drawAlphaBar(ctx, ix, alpY, iw, 7f, rgb, al);
        GlassUi.drawCircle(ctx, ix + alv * iw, alpY + 3.5f, 3.6f, a(0xFFFFFFFF, al));

        float footY = alpY + 12f;
        if (upd) it.footY = footY;
        String hex = String.format(Locale.US, "#%06X  %d%%", rgb, Math.round(alv * 100f));
        GlassUi.drawCircle(ctx, ix + 5f, footY + 6f, 4.2f, a(0xFF000000 | rgb, al));
        text(ctx, hex, ix + 13f, footY + 3.2f, a(0xFFD8E0F0, al), 0.58f);
        if (it.color2Get != null) {
            drawMiniPill(ctx, ix + iw - 114f, footY, 42f, 12.5f, it.editSecondColor ? "Color 2" : "Color 1", 0xFF000000 | pal.bright(), al);
        }
        drawMiniPill(ctx, ix + iw - 68f, footY, 32f, 12.5f, "Copy", 0xFFD2DAEA, al);
        drawMiniPill(ctx, ix + iw - 33f, footY, 33f, 12.5f, "Paste", 0xFFD2DAEA, al);
    }

    private void drawMiniPill(DrawContext ctx, float x, float y, float w, float h, String lbl, int col, float al) {
        GlassUi.drawRoundedRect(ctx, x, y, w, h, h * 0.5f, a(0x8A171C28, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, h * 0.5f, 0.65f, a(0x28FFFFFF, al));
        float lw = tw(lbl, 0.55f);
        text(ctx, lbl, x + (w - lw) * 0.5f, y + 3.7f, a(col, al), 0.55f);
    }

    // ---------- Поиск ----------

    private float renderSearch(DrawContext ctx, List<View> views, float x, float y0, float w, int mx, int my,
                               boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        if (views.isEmpty()) {
            textC(ctx, "Nothing found", x + w * 0.5f, y0 + 26f, a(0xFF7C879C, alpha), 0.70f);
            return 40f;
        }
        float y = y0;
        float clipT = listY0, clipB = listY0 + viewH;
        for (View v : views) {
            float hx = x + 2f;
            if (v.group().icon != null) {
                Icons.glyph(ctx, v.group().icon, x + 5f, y + 4f, 3.6f, a(0xFF000000 | pal.bright(), alpha), 0f);
                hx = x + 13f;
            }
            text(ctx, v.group().cat.title() + "  /  " + v.group().title(), hx, y + 1.5f, a(0xFF9AA6BA, alpha), 0.56f);
            y += 12f;
            y += renderItems(ctx, v.items(), x, y, w, mx, my, inter && my >= clipT && my <= clipB, alpha, dt, upd, pal, clipT, clipB);
            y += 10f;
        }
        return y - y0;
    }

    // ---------- Косметика: большие карточки с рисунками ----------

    private float renderCosmetics(DrawContext ctx, float x, float y0, float w, int mx, int my, boolean inter,
                                  float alpha, float dt, boolean upd, Pal pal) {
        int cols = w >= 250f ? 4 : 3;
        float tileW = (w - TILE_GAP * (cols - 1)) / cols;
        float tileH = Math.min(tileW * 1.16f, 96f);
        float t = time();
        float y = y0;
        for (int i = 0; i < cosmetics.size(); i++) {
            Cosm c = cosmetics.get(i);
            int col = i % cols;
            if (i > 0 && col == 0) y += tileH + TILE_GAP;
            float tx = x + col * (tileW + TILE_GAP);
            if (upd) { c.tx = tx; c.ty = y; c.tw = tileW; c.th = tileH; }
            if (onScreen(y, tileH)) drawCosmTile(ctx, c, tx, y, tileW, tileH, mx, my, inter, alpha, dt, pal, t);
        }
        y += tileH + 12f;
        textC(ctx, "Pick a card to browse every style", x + w * 0.5f, y, a(0xFF8A96AC, alpha), 0.56f);
        y += 11f;
        if (camActive()) {
            textC(ctx, "Your model is on the left - drag it to rotate", x + w * 0.5f, y, a(0xFF6E7A90, alpha), 0.52f);
            y += 10f;
        }
        return y - y0;
    }

    private void drawCosmTile(DrawContext ctx, Cosm c, float x, float y, float w, float h, int mx, int my,
                              boolean inter, float alpha, float dt, Pal pal, float t) {
        boolean hov = inter && my >= listY0 && my <= listY0 + viewH && isInside(mx, my, x, y, w, h);
        c.hover = GlassUi.smooth(c.hover, hov ? 1f : 0f, 12f, dt);
        int style = c.get.getAsInt();
        boolean on = style > 0;
        int item = 0xFF000000 | (c.color.getAsInt() & 0x00FFFFFF);
        int light = 0xFF000000 | GlassUi.brighten(item & 0x00FFFFFF, 0.45f);
        float hv = c.hover, ty = y - hv * 1.6f;

        if (hv > 0.02f) GlassUi.drawSoftShadow(ctx, x, ty + 2f, w, h, 12f, 6f * hv, a(0x55000000, alpha * hv));
        GlassUi.drawRoundedGradient(ctx, x, ty, w, h, 12f,
                a(GlassUi.lerpColor(0xB8202838, 0xD22A3448, hv), alpha),
                a(GlassUi.lerpColor(0xC8141923, 0xDC1A2130, hv), alpha));
        if (on) {
            GlassUi.drawRoundedGradient(ctx, x, ty, w, h, 12f, a(0x2C000000 | pal.accent(), alpha), a(0x08000000 | pal.accent(), alpha));
        }
        float artY = ty + h * 0.40f;
        scissor(ctx, x, ty, x + w, ty + h);
        GlassUi.drawGlowCircle(ctx, x + w * 0.5f, artY, w * 0.50f, a(0x2E000000 | (item & 0x00FFFFFF), alpha * (0.45f + 0.55f * hv)));
        ctx.disableScissor();
        GlassUi.drawRoundedGradient(ctx, x, ty, w, h * 0.5f, 12f, a(0x14FFFFFF, alpha), 0x00FFFFFF);
        int border = on ? GlassUi.lerpColor(0x70000000 | pal.accent(), 0xB0000000 | pal.bright(), hv)
                : GlassUi.lerpColor(0x1AFFFFFF, 0x44FFFFFF, hv);
        GlassUi.drawRoundedOutline(ctx, x, ty, w, h, 12f, 0.8f, a(border, alpha));
        GlassUi.drawTopHighlight(ctx, x, ty, w, 12f, a(0x38FFFFFF, alpha));

        Icons.cosmeticArt(ctx, c.art, x + w * 0.5f, artY, Math.min(w, h) * 0.28f, item, light, t, hv, alpha);

        textC(ctx, c.title, x + w * 0.5f, ty + h - 21f, a(0xFFF2F6FD, alpha), 0.64f);
        String sn = fit(c.names[Math.max(0, Math.min(c.names.length - 1, style))], 0.52f, w - 8f);
        textC(ctx, sn, x + w * 0.5f, ty + h - 11f, a(on ? (0xFF000000 | pal.bright()) : 0xFF6E7A90, alpha), 0.52f);
        if (on) {
            GlassUi.drawGlowCircle(ctx, x + w - 9f, ty + 9f, 5.5f, a(0x90000000 | pal.accent(), alpha));
            GlassUi.drawCircle(ctx, x + w - 9f, ty + 9f, 1.9f, a(0xFF000000 | pal.bright(), alpha));
        }
    }

    private void openPopup(Cosm c) {
        popup = c;
        popupClosing = false;
        popupAnim = 0f;
        popScroll = 0f;
        popScrollTarget = 0f;
        expanded = null;
        dragPickerPart = 0;
        listenBind = null;
        playClick();
    }

    private void closePopup() {
        if (popup == null) return;
        popupClosing = true;
        if (expanded != null && popup.extras.contains(expanded)) expanded = null;
        dragPickerPart = 0;
        dragSlider = null;
    }

    // ---------- Всплывающее окно выбора варианта с живыми превью ----------

    private void renderPopup(DrawContext ctx, int mx, int my, float dt, float ease, Pal pal) {
        if (popup == null) return;
        popupAnim = popupClosing ? Math.max(0f, popupAnim - dt * 8.5f) : Math.min(1f, popupAnim + dt * 6.0f);
        if (popupClosing && popupAnim <= 0.001f) {
            popup = null;
            popupClosing = false;
            return;
        }
        Cosm c = popup;
        float e = GlassUi.easeOutCubic(popupAnim);
        float al = e * ease;
        // Текст меню под окном рисуется пакетно — сбрасываем его, чтобы он не проступил поверх
        ctx.draw();

        GlassUi.drawRoundedRect(ctx, px, py, pw, ph, WIN_R, a(0x96060810, al));

        float[] r = popupRect();
        float bx = r[0], by = r[1], bw = r[2], bh = r[3];
        MatrixStack ms = ctx.getMatrices();
        ms.push();
        float sc = 0.94f + 0.06f * e;
        ms.translate(bx + bw * 0.5f, by + bh * 0.5f + (1f - e) * 6f, 0f);
        ms.scale(sc, sc, 1f);
        ms.translate(-(bx + bw * 0.5f), -(by + bh * 0.5f), 0f);

        GlassUi.drawSoftShadow(ctx, bx, by, bw, bh, 12f, 16f, a(0x90000000, al));
        GlassUi.drawRoundedGradient(ctx, bx, by, bw, bh, 12f, a(0xF21C2333, al), a(0xF6121722, al));
        GlassUi.drawRoundedGradient(ctx, bx, by, bw, bh * 0.35f, 12f, a(0x16FFFFFF, al), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, bx, by, bw, bh, 12f, 0.8f, a(0x34FFFFFF, al));
        GlassUi.drawTopHighlight(ctx, bx, by, bw, 12f, a(0x50FFFFFF, al));

        int item = 0xFF000000 | (c.color.getAsInt() & 0x00FFFFFF);
        int light = 0xFF000000 | GlassUi.brighten(item & 0x00FFFFFF, 0.45f);
        float t = time();
        boolean inter = !popupClosing && popupAnim > 0.85f;

        Icons.cosmeticArt(ctx, c.art, bx + 18f, by + 17f, 8.5f, item, light, t, 0.3f, al);
        text(ctx, c.title, bx + 32f, by + 10f, a(0xFFF4F7FC, al), 0.86f);
        String hint = c.names.length > 1 ? c.names.length + " styles - click one to equip" : "Slot reserved for new models";
        text(ctx, hint, bx + 32f, by + 21f, a(0xFF8390A6, al), 0.52f);
        float cbx = bx + bw - 18f, cby = by + 16f;
        boolean closeHov = inter && Math.hypot(mx - cbx, my - cby) <= 9.0;
        GlassUi.drawCircle(ctx, cbx, cby, 8f, a(closeHov ? 0x40FFFFFF : 0x1EFFFFFF, al));
        Icons.glyph(ctx, "close", cbx, cby, 3.4f, a(0xFFE6ECF6, al), 0f);
        GlassUi.drawRoundedHorizontalGradient(ctx, bx + 10f, by + 32f, bw - 20f, 0.7f, 0f, a(0x30FFFFFF, al), a(0x02FFFFFF, al));

        float bodyX = bx + 10f, bodyY = by + 37f, bodyW = bw - 20f, bodyH = bh - 45f;
        float maxScroll = Math.max(0f, popContentH - bodyH);
        popScrollTarget = Math.max(0f, Math.min(maxScroll, popScrollTarget));
        popScroll = GlassUi.smooth(popScroll, popScrollTarget, 18f, dt);

        scissor(ctx, bx + 4f, bodyY, bx + bw - 4f, bodyY + bodyH);
        float y = bodyY - popScroll;
        int n = c.names.length;
        int cols = n <= 6 ? 3 : 4;
        float gap = 7f;
        float cellW = (bodyW - gap * (cols - 1)) / cols;
        float cellH = cellW * (cols == 3 ? 0.88f : 1.0f);
        c.cellW = cellW;
        c.cellH = cellH;
        int cur = c.get.getAsInt();
        boolean bodyInter = inter && isInside(mx, my, bodyX - 4f, bodyY, bodyW + 8f, bodyH);
        for (int i = 0; i < n; i++) {
            float cxl = bodyX + (i % cols) * (cellW + gap);
            float cyl = y + (i / cols) * (cellH + gap);
            c.cellX[i] = cxl;
            c.cellY[i] = cyl;
            boolean hov = bodyInter && isInside(mx, my, cxl, cyl, cellW, cellH);
            if (cyl + cellH < bodyY - 2f || cyl > bodyY + bodyH + 2f) continue;
            drawCell(ctx, c, i, cxl, cyl, cellW, cellH, i == cur, hov, al, dt, pal, item, light, t);
        }
        int rows = (n + cols - 1) / cols;
        y += rows * (cellH + gap) - gap + 10f;
        if (!c.extras.isEmpty()) {
            text(ctx, "SETTINGS", bodyX + 2f, y, a(0xFF7D8AA2, al), 0.50f);
            y += 10f;
            y += renderItems(ctx, c.extras, bodyX, y, bodyW, mx, my, bodyInter, al, dt, true, pal, bodyY, bodyY + bodyH);
        }
        y += 6f;
        popContentH = y + popScroll - bodyY;
        ctx.disableScissor();

        if (maxScroll > 1f) {
            float sbX = bx + bw - 6f;
            float thumbH = Math.max(16f, bodyH * Math.max(0.18f, bodyH / (bodyH + maxScroll)));
            float thumbY = bodyY + (popScroll / maxScroll) * (bodyH - thumbH);
            GlassUi.drawRoundedRect(ctx, sbX, thumbY, 2f, thumbH, 1f, a(0x99000000 | pal.bright(), al));
        }
        ms.pop();
    }

    private void drawCell(DrawContext ctx, Cosm c, int i, float x, float y, float w, float h, boolean sel, boolean hov,
                          float al, float dt, Pal pal, int item, int light, float t) {
        c.cellHover[i] = GlassUi.smooth(c.cellHover[i], hov ? 1f : 0f, 14f, dt);
        float hv = c.cellHover[i];
        c.cellSpin[i] = (c.cellSpin[i] + dt * (18f + 120f * hv)) % 360f;

        GlassUi.drawRoundedGradient(ctx, x, y, w, h, 10f,
                a(GlassUi.lerpColor(0xC61A202D, 0xDC232B3C, hv), al),
                a(GlassUi.lerpColor(0xD012161F, 0xE218202B, hv), al));
        if (sel) {
            GlassUi.drawRoundedGradient(ctx, x, y, w, h, 10f, a(0x40000000 | pal.accent(), al), a(0x10000000 | pal.accent(), al));
        }
        float pcx = x + w * 0.5f, pcy = y + (h - 14f) * 0.5f + 2f;
        scissor(ctx, x, y, x + w, y + h);
        GlassUi.drawGlowCircle(ctx, pcx, pcy, w * 0.46f, a(0x24000000 | (item & 0x00FFFFFF), al * (0.4f + 0.6f * Math.max(hv, sel ? 1f : 0f))));
        ctx.disableScissor();
        GlassUi.drawRoundedGradient(ctx, x, y, w, h * 0.45f, 10f, a(0x10FFFFFF, al), 0x00FFFFFF);
        int border = sel ? (0xD0000000 | pal.bright()) : GlassUi.lerpColor(0x16FFFFFF, 0x46FFFFFF, hv);
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 10f, sel ? 1.2f : 0.75f, a(border, al));

        float size = Math.min(w, h - 14f) * 0.92f;
        scissor(ctx, x + 1f, y + 1f, x + w - 1f, y + h - 13f);
        drawVariantPreview(ctx, c, i, pcx, pcy, size, item, light, t, al, hv);
        ctx.disableScissor();

        String nm = fit(c.names[i], 0.56f, w - 8f);
        textC(ctx, nm, x + w * 0.5f, y + h - 11f, a(sel ? 0xFFFFFFFF : GlassUi.lerpColor(0xFFA4AFC3, 0xFFFFFFFF, hv), al), 0.56f);
        if (sel) {
            GlassUi.drawCircle(ctx, x + w - 9f, y + 9f, 5.2f, a(0xFF000000 | pal.bright(), al));
            Icons.glyph(ctx, "check", x + w - 9f, y + 9f, 3.0f, a(0xFF0B0F18, al), 0f);
        }
    }

    private void drawVariantPreview(DrawContext ctx, Cosm c, int i, float x, float y, float size,
                                    int item, int light, float t, float al, float hv) {
        if (c.preview == -1 || c.preview == -2) {
            if (i == 0) {
                Icons.glyph(ctx, "none", x, y, size * 0.22f, a(0xFF5E6A80, al), 0f);
            } else if (c.preview == -1) {
                int shape = Math.floorMod(SnowlessClient.CONFIG.trailParticleShape, 3);
                Icons.trailPreview(ctx, i - 1, shape, x, y, size * 0.46f, item, light, t, al);
            } else {
                Icons.particlePreview(ctx, i - 1, x, y, size * 0.46f, item, light, t, al);
            }
            return;
        }
        if (i == 0 && c.preview == CosmeticsRenderer.PREVIEW_SWORD) {
            drawVanillaItem(ctx, new ItemStack(Items.DIAMOND_SWORD), x, y, size * 0.62f);
            return;
        }
        if (i == 0 && c.preview == CosmeticsRenderer.PREVIEW_APPLE) {
            drawVanillaItem(ctx, new ItemStack(Items.GOLDEN_APPLE), x, y, size * 0.62f);
            return;
        }
        // 3D-геометрия не умеет полупрозрачность — показываем её, когда окно почти раскрылось
        if (al < 0.55f) return;
        draw3D(ctx, c.preview, i, x, y, size, c.cellSpin[i]);
    }

    private void draw3D(DrawContext ctx, int slot, int style, float x, float y, float size, float yaw) {
        ctx.draw();
        MatrixStack ms = ctx.getMatrices();
        ms.push();
        ms.translate(x, y, 120f);
        float s = size * 0.5f;
        ms.scale(s, -s, s);
        ms.multiply(RotationAxis.POSITIVE_X.rotationDegrees(10f));
        CosmeticsRenderer.renderGuiPreview(ms, slot, style, yaw);
        ms.pop();
        // Глубина превью не должна мешать остальному интерфейсу
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private void drawVanillaItem(DrawContext ctx, ItemStack stack, float x, float y, float size) {
        float k = size / 16f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x - 8f * k, y - 8f * k, 0f);
        ctx.getMatrices().scale(k, k, 1f);
        ctx.drawItem(stack, 0, 0);
        ctx.getMatrices().pop();
        ctx.draw();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    // ===================== Ввод =====================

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
        if (closing) return true;
        computeLayout();
        if (popup != null) {
            float[] r = popupRect();
            if (!popupClosing && isInside(mx, my, r[0], r[1], r[2], r[3])) popScrollTarget -= (float) (v * 26.0);
            return true;
        }
        if (!isInside(mx, my, px, py, pw, ph)) {
            if (camActive()) InspectCamera.addMenuZoom((float) (-v * 0.3));
            return true;
        }
        targetScrollY -= (float) (v * 26.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (closing || (button != 0 && button != 1)) return true;
        computeLayout();

        if (popup != null) {
            if (!popupClosing) handlePopupClick(mx, my, button);
            return true;
        }

        if (!isInside(mx, my, px, py, pw, ph)) {
            searchFocus = false;
            if (camActive()) {
                if (button == 1) InspectCamera.resetMenuView();
                else dragCam = true;
                return true;
            }
            requestClose();
            return true;
        }

        float[] s = searchRect();
        if (button == 0 && isInside(mx, my, s[0], s[1], s[2], s[3])) {
            searchFocus = true;
            listenBind = null;
            return true;
        }
        searchFocus = false;

        Category[] cats = Category.values();
        float[] n = navMetrics();
        float navX = railX() + 3f, navW = RAIL_W - 6f;
        if (button == 0) {
            for (int i = 0; i < cats.length; i++) {
                if (isInside(mx, my, navX, n[0] + i * n[1], navW, n[2])) {
                    selectCategory(cats[i]);
                    return true;
                }
            }
        }

        if (!isInside(mx, my, cx - 2f, listY0 - 2f, cw + 4f, viewH + 4f)) return true;

        if (!search.isEmpty()) {
            for (View v : getViews(search)) {
                for (Item it : v.items()) if (handleItemClick(it, mx, my, button)) return true;
            }
            return true;
        }

        if (selected == Category.COSMETICS) {
            if (button == 0) {
                for (Cosm c : cosmetics) {
                    if (isInside(mx, my, c.tx, c.ty, c.tw, c.th)) { openPopup(c); return true; }
                }
            }
            return true;
        }

        for (Group g : groupsOf(selected)) {
            if (button == 0 && g.tileLaid && isInside(mx, my, g.tileX, g.tileY, g.tileW, g.tileH)) {
                toggleGroup(g);
                playClick();
                return true;
            }
            if (g.anim > 0.5f) {
                for (Item it : g.items) if (handleItemClick(it, mx, my, button)) return true;
            }
        }
        return true;
    }

    private void handlePopupClick(double mx, double my, int button) {
        if (popupAnim < 0.85f) return;
        float[] r = popupRect();
        if (!isInside(mx, my, r[0], r[1], r[2], r[3])) { closePopup(); return; }
        float cbx = r[0] + r[2] - 18f, cby = r[1] + 16f;
        if (Math.hypot(mx - cbx, my - cby) <= 9.0) { closePopup(); playClick(); return; }
        float bodyY = r[1] + 37f, bodyH = r[3] - 45f;
        if (my < bodyY || my > bodyY + bodyH) return;
        Cosm c = popup;
        if (button == 0) {
            for (int i = 0; i < c.names.length; i++) {
                if (isInside(mx, my, c.cellX[i], c.cellY[i], c.cellW, c.cellH)) {
                    c.set.accept(i);
                    playClick();
                    return;
                }
            }
        }
        for (Item it : c.extras) if (handleItemClick(it, mx, my, button)) return;
    }

    private boolean handleItemClick(Item it, double mx, double my, int button) {
        if (!it.laid || my < it.clipTop || my > it.clipBot) return false;
        float x = it.layX, w = it.layW, y = it.layY;

        if (isInside(mx, my, x, y, w, CARD_H)) {
            if (it.kind == Kind.BIND) {
                if (button == 1) { it.keySet.accept(0); listenBind = null; }
                else listenBind = (listenBind == it) ? null : it;
                playClick();
                return true;
            }
            listenBind = null;
            if (button != 0) return true;
            switch (it.kind) {
                case TOGGLE -> it.boolSet.accept(!it.boolGet.getAsBoolean());
                case SLIDER -> {
                    dragSlider = it;
                    it.slideSet.accept(Math.max(0.0, Math.min(1.0, (mx - it.trackX) / Math.max(1f, it.trackW))));
                    return true;
                }
                case ACTION, THEME -> { if (it.action != null) it.action.run(); }
                case EXPAND -> handleExpandClick(it, mx, my, x, y, w);
                default -> { }
            }
            playClick();
            return true;
        }

        if (it == expanded && it.colorGet != null && it.drawerAnim > 0.5f
                && isInside(mx, my, it.drawerX, it.drawerY, it.drawerW, DRAWER_H)) {
            if (isInside(mx, my, it.svX, it.svY, it.svW, it.svH)) { dragPickerPart = 1; updatePicker(mx, my); return true; }
            if (isInside(mx, my, it.svX, it.hueY - 2f, it.svW, 11f)) { dragPickerPart = 2; updatePicker(mx, my); return true; }
            if (isInside(mx, my, it.svX, it.alpY - 2f, it.svW, 11f)) { dragPickerPart = 3; updatePicker(mx, my); return true; }
            float right = it.svX + it.svW;
            if (it.color2Get != null && isInside(mx, my, right - 114f, it.footY, 42f, 12.5f)) {
                it.editSecondColor = !it.editSecondColor;
                syncPickerFrom(it);
                playClick();
                return true;
            }
            if (isInside(mx, my, right - 68f, it.footY, 32f, 12.5f)) {
                MinecraftClient.getInstance().keyboard.setClipboard(String.format(Locale.US, "#%08X", it.activeColor()));
                playClick();
                return true;
            }
            if (isInside(mx, my, right - 33f, it.footY, 33f, 12.5f)) {
                Integer parsed = HudEditorScreen.parseHexColor(MinecraftClient.getInstance().keyboard.getClipboard());
                if (parsed != null) { it.setActiveColor(parsed); syncPickerFrom(it); }
                playClick();
                return true;
            }
            return true;
        }
        return false;
    }

    private void handleExpandClick(Item it, double mx, double my, float x, float y, float w) {
        boolean hasBool = it.boolGet != null;
        boolean lower = my >= y + 14f;
        if (hasBool && mx >= x + w - 32f && my <= y + 16f) {
            it.boolSet.accept(!it.boolGet.getAsBoolean());
            return;
        }
        if (it.colorGet != null && (mx >= x + w - (it.color2Get != null ? 30f : 22f) && lower || it.modeStep == null)) {
            toggleDrawer(it);
            return;
        }
        if (it.modeStep != null && lower) {
            int dir = mx < x + 20f ? -1 : 1;
            stepMode(it, dir);
            return;
        }
        if (it.colorGet != null) { toggleDrawer(it); return; }
        if (it.modeStep != null) { stepMode(it, 1); return; }
        if (hasBool) it.boolSet.accept(!it.boolGet.getAsBoolean());
    }

    private void toggleDrawer(Item it) {
        expanded = (expanded == it) ? null : it;
        dragPickerPart = 0;
        syncPickerFrom(expanded);
    }

    private void stepMode(Item it, int dir) {
        it.carPrev = it.modeLbl != null ? it.modeLbl.get() : "";
        it.carDir = dir;
        it.carAnim = 0f;
        it.modeStep.accept(dir);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && dragCam) {
            InspectCamera.addMenuDrag((float) dx, (float) dy);
            return true;
        }
        if (button == 0 && dragPickerPart != 0) { updatePicker(mx, my); return true; }
        if (button == 0 && dragSlider != null) {
            dragSlider.slideSet.accept(Math.max(0.0, Math.min(1.0, (mx - dragSlider.trackX) / Math.max(1f, dragSlider.trackW))));
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && dragCam) {
            dragCam = false;
            return true;
        }
        if (button == 0 && (dragSlider != null || dragPickerPart != 0)) {
            dragSlider = null;
            dragPickerPart = 0;
            SnowlessClient.CONFIG.save();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (listenBind != null) return true;
        if (searchFocus && !Character.isISOControl(chr) && search.length() < 16) {
            search += chr;
            scrollY = 0f;
            targetScrollY = 0f;
            tabAnim = 0.4f;
            outgoing = null;
            return true;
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
        if (popup != null && !popupClosing && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            closePopup();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || SnowlessClient.matchesGuiKey(keyCode, scanCode)) {
            requestClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
