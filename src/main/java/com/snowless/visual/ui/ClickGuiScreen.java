package com.snowless.visual.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.render.HitEffectRenderer;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Меню клиента в «модульной» раскладке: широкое матовое стекло, слева утопленная панель с маркой,
 * разделами «Visuals» / «Client» и плашкой профиля, справа — «хлебные крошки» и карточки модулей
 * в две колонки. Карточка раскрывается на месте и показывает настройки: флажки, ползунки с подписью
 * сверху и значением справа, селекторы «‹ режим ›» и образцы цвета с выдвижной палитрой.
 * Все цвета идут из темы (акцент и стекло меню), поэтому окно целиком следует выбранной палитре.
 */
public class ClickGuiScreen extends Screen {
    private static Category lastCategory = Category.HUD;
    // Раскрытые карточки и посещённые разделы переживают повторное открытие меню
    private static final Set<String> OPEN_CARDS = new HashSet<>();
    private static final Set<Category> VISITED = new HashSet<>();

    /** Группы, у которых главный переключатель вынесен в шапку карточки. */
    private static final Set<String> MASTER_GROUPS = Set.of(
            "Target ESP", "On Kill", "Trail", "Landing", "Footsteps", "Animation", "View Model", "Outline",
            "Fog", "Particles", "X-Ray", "Weather", "Local Mist", "Sky", "FlexAura", "Impact Mode", "Crush Aura");

    /** Порядок пунктов = порядок в боковой панели; с {@link #STYLE} начинается раздел «Client». */
    private enum Category {
        HUD("Интерфейс", "HUD", "hud", false),
        COMBAT("Бой", "Combat", "swords", false),
        PLAYER("Игрок", "Player", "user", false),
        HANDS("Руки", "Hands", "hand", false),
        COSMETICS("Косметика", "Cosmetics", "crown", false),
        WORLD("Мир", "World", "globe", false),
        SKY("Небо и погода", "Sky & Weather", "cloud", false),
        GRAPHICS("Графика", "Graphics", "monitor", false),
        STYLE("Тема", "Theme", "palette", true),
        UTILITIES("Утилиты", "Utilities", "gear", true),
        PROGRAMS("Программы", "Programs", "code", true),
        BINDS("Бинды", "Keybinds", "key", true);

        final String ru, en;
        final String icon;
        final boolean client;
        Category(String ru, String en, String icon, boolean client) {
            this.ru = ru; this.en = en; this.icon = icon; this.client = client;
        }
        String title() { return Lang.tr(ru, en); }
        String section() { return client ? Lang.tr("Клиент", "Client") : Lang.tr("Визуал", "Visuals"); }
    }

    private static final int FIRST_CLIENT = Category.STYLE.ordinal();

    private enum Kind { TOGGLE, SLIDER, BIND, ACTION, EXPAND, THEME }

    // Типы строк внутри карточки
    private static final int R_TOGGLE = 0, R_SLIDER = 1, R_HEAD = 2, R_MODE = 3, R_MODE_SUB = 4, R_COLOR = 5,
            R_BIND = 6, R_ACTION = 7, R_THEME = 8;
    private static final int[] NO_ROWS = {};

    private static class Item {
        final String ru, en;
        final Category cat;
        final Kind kind;

        BooleanSupplier boolGet;
        private BooleanSupplier visible;
        Item when(BooleanSupplier condition) { visible = condition; return this; }
        boolean shown() { return visible == null || visible.getAsBoolean(); }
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

        int[] rows = NO_ROWS;
        float toggleAnim, hoverAnim, drawerAnim, slideDisp;
        /** Короткий «нажим» после клика: 1 → 0, кнопка проседает и вспыхивает. */
        float pressAnim;
        /** Перелив после клика: 0 → 1, 1 — нет перелива. */
        float shineT = 1f;
        float carAnim = 1f;
        int carDir = 1;
        String carPrev = "";
        float trackX, trackW;
        float svX, svY, svW, svH, hueY, alpY, footY;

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
            if (!shown()) return;
            if (editSecondColor && color2Set != null) color2Set.accept(argb);
            else if (colorSet != null) colorSet.accept(argb);
        }
    }

    private static final class Group {
        final String ru, en;
        final Category cat;
        final String key;
        final List<Item> items = new ArrayList<>();
        /** Главный переключатель модуля — рисуется в шапке карточки, в теле не повторяется. */
        Item master;
        float anim, hover, switchAnim;

        Group(String ru, String en, Category cat) {
            this.ru = ru; this.en = en; this.cat = cat;
            this.key = cat.name() + "/" + en;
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

    private enum HitKind { HEADER, MASTER, TOGGLE, SLIDER, MODE, SWATCH, BIND, ACTION, THEME, DRAWER }

    /** Кликабельная зона последнего кадра: клики проверяются по тому, что реально было нарисовано. */
    private record Hit(HitKind kind, float x, float y, float w, float h, Group group, Item item, int arg,
                       float aux0, float aux1, boolean popup) {
        boolean contains(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
    }

    // Окно: широкий прямоугольник ≈ 1.56:1, как в эталонной раскладке
    private static final float WIN_MAX_H = 272f;
    private static final float WIN_RATIO = 1.56f;
    private static final float WIN_R = 12f;
    private static final float PAD = 6f;
    private static final float SIDE_W = 84f;
    private static final float HEAD_H = 30f;
    private static final float COL_GAP = 6f;
    private static final float CARD_GAP = 6f;
    private static final float CARD_HEAD = 22f;
    private static final float CARD_R = 7f;
    private static final float BODY_TOP = 4f;
    private static final float BODY_PAD = 6f;
    private static final float ROW_H = 15f;
    private static final float SLIDER_H = 23f;
    private static final float DRAWER_H = 88f;
    private static final float TILE_GAP = 6f;

    // Цвета текста (нейтральные, поверх стекла темы)
    private static final int TXT_MAIN = 0xFFF6F7FC;
    private static final int TXT_SUB = 0xFFCCD2DF;
    private static final int TXT_DIM = 0xFFAEB6C8;

    private final List<Group> groups = new ArrayList<>();
    private final List<Cosm> cosmetics = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private boolean recordHits = false, popupLayer = false;
    private Group curGroup = null;
    private final float[] catHover = new float[Category.values().length];

    private Category selected = lastCategory;
    private Category outgoing = null;
    private float outScroll = 0f, tabAnim = 1f, slideDir = 1f;
    private float pillY = -1f;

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
    /** Проход блика по лаку окна сразу после открытия (0..1). */
    private boolean closing = false;
    private float scrollY = 0f, targetScrollY = 0f, scrollBarA = 0f, contentH = 0f;
    private long lastNanos = System.nanoTime();

    // Раскладка окна (пересчитывается каждый кадр и перед кликом)
    private float px, py, pw, ph, sideX, sideY, sideH, cx, cw, listY0, viewH;
    private boolean sideLayout;
    // Своя шкала меню: окно — компактная панель ~58% высоты экрана при любом масштабе GUI.
    // vw/vh — размеры экрана в единицах меню
    private float uiS = 1f, vw = 1f, vh = 1f;

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        buildItems();
        buildCosmetics();
        for (Group g : groups) {
            if (MASTER_GROUPS.contains(g.en)) {
                for (Item it : g.items) {
                    if (it.boolGet != null) { g.master = it; break; }
                }
            }
            for (Item it : g.items) it.rows = rowsOf(it, it == g.master);
            if (g.master != null) g.switchAnim = g.master.boolGet.getAsBoolean() ? 1f : 0f;
        }
        for (Cosm cm : cosmetics) for (Item it : cm.extras) it.rows = rowsOf(it, false);
        if (VISITED.add(selected)) openFirstCard(selected);
        for (Group g : groups) g.anim = isOpen(g) ? 1f : 0f;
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
        return Item.expand("Цвет", en, Category.COSMETICS, null, null, null, null, get, set);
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
        add(Item.toggle("PvP-советник", "PvP Advisor", Category.HUD,
                () -> c.hudAdvisor, v -> { c.hudAdvisor = v; c.save(); }));
        add(Item.toggle("КД предметов таргета", "Target Item Cooldowns", Category.HUD,
                () -> c.hudTargetCooldowns, v -> { c.hudTargetCooldowns = v; c.save(); }));
        add(Item.toggle("Прочность брони на Target HUD", "Armor % on Target HUD", Category.HUD,
                () -> c.targetHudArmorPct, v -> { c.targetHudArmorPct = v; c.save(); }));
        group("Здоровье и голод", "Health & Hunger", Category.HUD);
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
        group("Убийство", "On Kill", Category.COMBAT);
        add(Item.expand("Эффект убийства", "Kill Effect", Category.COMBAT,
                () -> c.killEffect, v -> { c.killEffect = v; c.save(); if (v) KillEffectRenderer.triggerPreview(true); },
                d -> { c.killEffectStyle = Math.floorMod(c.killEffectStyle + d, SnowlessConfig.KILL_EFFECT_STYLE_NAMES.length); c.save(); KillEffectRenderer.triggerPreview(true); },
                c::getKillEffectStyleName, () -> c.killEffectColor, v -> { c.killEffectColor = v; c.save(); }));

        group("Эффект удара", "On Hit", Category.COMBAT);
        add(Item.expand("Цвет при ударе", "Hit Color", Category.COMBAT,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); },
                null, null, () -> c.hitColorArgb, v -> { c.hitColorArgb = v; c.save(); }));
        add(Item.expand("Эффект удара", "Hit Effect", Category.COMBAT,
                () -> c.hitEffect, v -> { c.hitEffect = v; c.save(); if (v) HitEffectRenderer.preview(); },
                d -> { c.hitEffectStyle = Math.floorMod(c.hitEffectStyle + d, SnowlessConfig.HIT_EFFECT_NAMES.length); c.save(); HitEffectRenderer.preview(); },
                c::getHitEffectStyleName,
                () -> c.getHitEffectStyle() == SnowlessConfig.HIT_BLOOD ? c.bloodColor : c.hitEffectColor,
                v -> {
                    if (c.getHitEffectStyle() == SnowlessConfig.HIT_BLOOD) c.bloodColor = v;
                    else c.hitEffectColor = v;
                    c.save();
                }));
        add(Item.slider("Сила эффекта удара", "Hit Effect Power", Category.COMBAT,
                () -> (c.getHitCrystalCount() - 1) / 19.0,
                t -> { c.hitCrystalCount = 1 + (int) Math.round(t * 19.0); },
                () -> String.valueOf(c.getHitCrystalCount())));
        group("Звук удара", "Hit Audio", Category.COMBAT);
        add(Item.expand("Звук при ударе", "Hit Sound", Category.COMBAT, null, null,
                d -> { c.hitSoundStyle = Math.floorMod(c.hitSoundStyle + d, SnowlessConfig.HIT_SOUND_NAMES.length); c.save(); },
                c::getHitSoundStyleName, null, null));
        add(Item.slider("Громкость удара", "Hit Sound Volume", Category.COMBAT,
                () -> (c.getHitSoundVolume() - 0.05f) / 0.95f, t -> c.hitSoundVolume = 0.05f + (float) t * 0.95f,
                () -> Math.round(c.getHitSoundVolume() * 100f) + "%"));
        // ===== PLAYER =====
        group("След за игроком", "Trail", Category.PLAYER);
        add(Item.expand("Тропа за игроком", "Player Trail", Category.PLAYER,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); },
                d -> { c.trailMode = Math.floorMod(c.trailMode + d, SnowlessConfig.TRAIL_MODE_NAMES.length); c.save(); },
                c::getTrailModeName, () -> c.trailColor, v -> { c.trailColor = v; c.save(); }));
        add(Item.expand("Частицы тропы", "Trail Particles", Category.PLAYER,
                null, null,
                d -> { c.trailParticleShape = Math.floorMod(c.trailParticleShape + d, SnowlessConfig.TRAIL_PARTICLE_NAMES.length); c.save(); },
                c::getTrailParticleShapeName, null, null).when(() -> c.getTrailMode() == 2));
        add(Item.slider("Частота голограмм", "Hologram Interval", Category.PLAYER,
                () -> (c.getTrailHologramInterval() - 0.15f) / 1.35f,
                t -> c.trailHologramInterval = 0.15f + (float) t * 1.35f,
                () -> String.format(Locale.US, "%.2fs", c.getTrailHologramInterval())).when(() -> c.getTrailMode() == 1));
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
        add(Item.expand("Анимация удара", "Item Swing", Category.HANDS,
                () -> c.customSwing, v -> { c.customSwing = v; c.save(); },
                d -> { c.swingStyle = Math.floorMod(c.swingStyle + d, SnowlessConfig.SWING_STYLE_NAMES.length); c.save(); },
                c::getSwingStyleName, null, null));
        group("Положение рук", "View Model", Category.HANDS);
        add(Item.toggle("ViewModel (Руки)", "ViewModel (Hands)", Category.HANDS,
                () -> c.viewModel, v -> { c.viewModel = v; c.save(); }));
        add(Item.action("Позиции рук и предметов", "Hand & Item Positions", Category.HANDS,
                () -> Lang.tr("Изменить", "Edit"),
                () -> MinecraftClient.getInstance().setScreen(new HandLayoutScreen(this))));
        add(Item.slider("Отдаление рук", "Hand Distance", Category.HANDS,
                () -> c.getHandDistance() / 0.65f, t -> c.handDistance = (float) t * 0.65f,
                () -> String.format(Locale.US, "%.2f", c.getHandDistance())));
        add(Item.slider("Размер предметов", "Item Scale", Category.HANDS,
                () -> (c.getHandScale() - 0.50f) / 0.50f, t -> c.handScale = 0.50f + (float) t * 0.50f,
                () -> Math.round(c.getHandScale() * 100f) + "%"));
        group("Материал руки", "Hand Material", Category.HANDS);
        add(Item.expand("Материал руки", "Hand Material", Category.HANDS, null, null,
                d -> { c.handMaterial = Math.floorMod(c.getHandMaterial() + d, SnowlessConfig.HAND_MATERIALS.length); c.save(); },
                c::getHandMaterialName, null, null));
        group("Обводка", "Outline", Category.HANDS);
        add(Item.toggle("Обводка руки", "Hand Outline", Category.HANDS,
                () -> c.handOutline, v -> { c.handOutline = v; c.save(); }));
        add(Item.toggle("Градиент", "Gradient", Category.HANDS,
                () -> c.handGradient, v -> { c.handGradient = v; c.save(); }).when(() -> c.handOutline));
        add(Item.expand("Цвет контура", "Outline Color", Category.HANDS, null, null, null, null,
                () -> c.handOutlineColor, v -> { c.handOutlineColor = v; c.save(); })
                .when(() -> c.handOutline && !c.handGradient));
        add(Item.expand("Цвета градиента", "Gradient Colors", Category.HANDS, null, null, null, null,
                () -> c.handGradientStart, v -> { c.handGradientStart = v; c.save(); })
                .withSecondColor(() -> c.handGradientEnd, v -> { c.handGradientEnd = v; c.save(); })
                .when(() -> c.handOutline && c.handGradient));
        add(Item.slider("Переливание", "Gradient Speed", Category.HANDS,
                () -> c.getHandGradientSpeed() / 100.0,
                t -> c.handGradientSpeed = (int) Math.round(t * 100),
                () -> c.getHandGradientSpeed() + "%").when(() -> c.handOutline && c.handGradient));
        add(Item.slider("Толщина обводки руки", "Hand Outline Width", Category.HANDS,
                () -> (c.getHandOutlineWidth() - 0.8f) / 3.2f,
                t -> c.handOutlineWidth = 0.8f + (float) t * 3.2f,
                () -> String.format(Locale.US, "%.1fpx", c.getHandOutlineWidth())).when(() -> c.handOutline));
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
        group("Дальний туман", "Fog", Category.WORLD);
        add(Item.expand("Дальний туман", "Distance Fog", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; if (v) c.localMist = false; c.save(); },
                null, null, () -> c.fogColor, v -> { c.fogColor = v; c.save(); }));
        add(Item.slider("Старт тумана", "Fog Start", Category.WORLD,
                () -> (c.fogStartPct - 0.05f) / 0.80f,
                t -> { c.fogStartPct = 0.05f + (float) t * 0.80f; if (c.fogEndPct < c.fogStartPct + 0.12f) c.fogEndPct = Math.min(1f, c.fogStartPct + 0.12f); },
                () -> Math.round(c.fogStartPct * 100f) + "%").when(() -> c.customFog));
        add(Item.slider("Конец тумана", "Fog End", Category.WORLD,
                () -> (c.fogEndPct - 0.30f) / 0.70f, t -> c.fogEndPct = 0.30f + (float) t * 0.70f,
                () -> Math.round(c.fogEndPct * 100f) + "%").when(() -> c.customFog));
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
        add(Item.slider("Плотность осадков", "Precipitation Density", Category.SKY,
                () -> (c.getWeatherIntensity() - 0.25f) / 1.25f,
                t -> c.weatherIntensity = 0.25f + (float) t * 1.25f,
                () -> Math.round(c.getWeatherIntensity() * 100f) + "%"));
        add(Item.slider("Ветер", "Wind", Category.SKY, c::getWeatherWind,
                t -> c.weatherWind = (float) t, () -> Math.round(c.getWeatherWind() * 100) + "%"));
        add(Item.slider("Плотность дымки", "Weather Haze", Category.SKY, c::getWeatherHaze,
                t -> c.weatherHaze = (float) t, () -> Math.round(c.getWeatherHaze() * 100) + "%").when(() -> !c.localMist));
        add(Item.slider("Капли на экране", "Rain on Screen", Category.SKY, c::getWeatherScreenRate,
                t -> c.weatherScreenRate = (float) t, () -> Math.round(c.getWeatherScreenRate() * 100) + "%"));
        add(Item.toggle("Блики солнца на экране", "Sun Glare", Category.SKY,
                () -> c.weatherScreenEffects, v -> { c.weatherScreenEffects = v; c.save(); }));
        add(Item.toggle("Звук грома при грозе", "Thunder Sounds", Category.SKY,
                () -> c.weatherSounds, v -> { c.weatherSounds = v; c.save(); }));
        group("Локальный туман", "Local Mist", Category.SKY);
        add(Item.expand("Туман в мире", "World Mist", Category.SKY,
                () -> c.localMist, v -> { c.localMist = v; if (v) c.customFog = false; c.save(); },
                null, null, () -> c.mistColor, v -> { c.mistColor = v; c.save(); }));
        add(Item.slider("Густота тумана", "Mist Density", Category.SKY, c::getMistDensity,
                t -> c.mistDensity = (float) t, () -> Math.round(c.getMistDensity() * 100) + "%"));
        group("Небо", "Sky", Category.SKY);
        add(Item.expand("Своё небо", "Custom Sky", Category.SKY,
                () -> c.customSky, v -> { c.customSky = v; c.save(); },
                d -> { c.skyMode = Math.floorMod(c.skyMode + d, SnowlessConfig.SKY_MODE_NAMES.length); c.save(); },
                c::getSkyModeName, null, null));
        add(Item.toggle("Градиент неба", "Sky Gradient", Category.SKY,
                () -> c.skyGradient, v -> { c.skyGradient = v; c.save(); }).when(c::canEditSky));
        add(Item.expand("Цвет неба", "Sky Color", Category.SKY, null, null, null, null,
                () -> c.skySolidColor, v -> { c.skySolidColor = v; c.save(); })
                .when(() -> c.canEditSky() && !c.skyGradient));
        BooleanSupplier gradient = () -> c.canEditSky() && c.skyGradient;
        add(Item.expand("Горизонт", "Horizon", Category.SKY, null, null, null, null,
                () -> c.skyGradColor1, v -> { c.skyGradColor1 = v; c.save(); }).when(gradient));
        add(Item.expand("Середина", "Middle", Category.SKY, null, null, null, null,
                () -> c.skyGradColor2, v -> { c.skyGradColor2 = v; c.save(); }).when(gradient));
        add(Item.expand("Зенит", "Zenith", Category.SKY, null, null, null, null,
                () -> c.skyGradColor3, v -> { c.skyGradColor3 = v; c.save(); }).when(gradient));
        add(Item.slider("Яркость неба", "Sky Brightness", Category.SKY,
                () -> (c.getSkyBrightness() - 0.20f) / 1.60f,
                t -> c.skyBrightness = 0.20f + (float) t * 1.60f,
                () -> Math.round(c.getSkyBrightness() * 100f) + "%").when(c::canEditSky));
        add(Item.slider("Движение неба", "Sky Motion", Category.SKY,
                () -> c.getSkyMotion() / 100.0,
                t -> c.skyMotion = (int) Math.round(t * 100),
                () -> c.getSkyMotion() + "%").when(() -> c.customSky && !c.canEditSky()));
        add(Item.slider("Дневной свет", "Skylight", Category.SKY,
                () -> (c.getSkyLightScale() - 0.20f) / 1.60f,
                t -> c.skyLightScale = 0.20f + (float) t * 1.60f,
                () -> Math.round(c.getSkyLightScale() * 100f) + "%").when(c::canEditSky));
        group("Время и свет", "Time & Light", Category.SKY);
        add(Item.expand("Время суток", "Time of Day", Category.SKY, null, null,
                d -> { c.timeMode = Math.floorMod(c.timeMode + d, SnowlessConfig.TIME_MODE_NAMES.length); c.save(); },
                c::getTimeModeName, null, null));
        add(Item.toggle("Буревой свет", "Storm Lighting", Category.SKY, () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));

        group("Лужи и следы", "Puddles & Footprints", Category.SKY);
        add(Item.toggle("Мокрый пол и лужи", "Wet Ground & Puddles", Category.SKY,
                () -> c.weatherPuddles, v -> { c.weatherPuddles = v; c.save(); }));
        add(Item.toggle("Отражения в лужах", "Puddle Reflections", Category.SKY,
                () -> c.puddleReflections, v -> { c.puddleReflections = v; c.save(); }));
        add(Item.toggle("Следы (снег и мокрая земля)", "Footprints (Snow & Wet)", Category.SKY,
                () -> c.snowFootprints, v -> { c.snowFootprints = v; c.save(); }));
        group("Глянец поверхностей", "Floor", Category.SKY);
        add(Item.toggle("Глянец поверхностей", "Glossy Surfaces", Category.SKY,
                () -> c.glassFloor, v -> { c.glassFloor = v; c.save(); }));
        add(Item.slider("Сила отражений", "Reflection Strength", Category.SKY,
                c::getGlassFloorStrength,
                t -> c.glassFloorStrength = (float) t,
                () -> Math.round(c.getGlassFloorStrength() * 100f) + "%"));
        add(Item.toggle("Ограничить радиус", "Limit Gloss Radius", Category.SKY,
                () -> c.glassRadiusEnabled, v -> { c.glassRadiusEnabled = v; c.save(); }));
        add(Item.slider("Радиус глянца", "Gloss Radius", Category.SKY,
                () -> (c.getGlassRadius() - 8) / 120.0,
                t -> c.glassRadius = 8 + (int) Math.round(t * 120),
                () -> c.getGlassRadius() + Lang.tr(" бл.", " blocks")).when(() -> c.glassRadiusEnabled));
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
        group("Игроки в толпе", "Crowd (Spawn)", Category.GRAPHICS);
        add(Item.toggle("Только ближайшие игроки", "Nearest Players Only", Category.GRAPHICS, () -> c.crowdMode, v -> { c.crowdMode = v; c.save(); }));
        add(Item.slider("Сколько игроков", "Max Players", Category.GRAPHICS,
                () -> (c.crowdMaxPlayers - 4) / 36.0,
                t -> c.crowdMaxPlayers = 4 + (int) Math.round(t * 36.0),
                () -> String.valueOf(c.crowdMaxPlayers)));
        add(Item.slider("Радиус", "Radius", Category.GRAPHICS,
                () -> (c.crowdRadius - 8f) / 56.0,
                t -> c.crowdRadius = 8f + (float) Math.round(t * 56.0),
                () -> Math.round(c.crowdRadius) + "m"));
        add(Item.toggle("Скрывать игроков друг в друге", "Hide Stacked Players", Category.GRAPHICS, () -> c.hideStacked, v -> { c.hideStacked = v; c.save(); }));
        add(Item.toggle("Упрощать дальних (без брони и ников)", "Lite Far Players", Category.GRAPHICS, () -> c.crowdLite, v -> { c.crowdLite = v; c.save(); }));
        add(Item.slider("Упрощать дальше", "Lite Beyond", Category.GRAPHICS,
                () -> (c.crowdLiteDist - 6f) / 42.0,
                t -> c.crowdLiteDist = 6f + (float) Math.round(t * 42.0),
                () -> Math.round(c.crowdLiteDist) + "m"));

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
        add(Item.toggle("Траектория стрел", "Arrow Trajectory", Category.UTILITIES,
                () -> c.bowTrajectory, v -> { c.bowTrajectory = v; c.save(); }));
        add(Item.expand("Дым стрел", "Arrow Smoke", Category.UTILITIES,
                () -> c.arrowSmokeTrail, v -> { c.arrowSmokeTrail = v; c.save(); },
                null, null, () -> c.arrowSmokeColor, v -> { c.arrowSmokeColor = v; c.save(); }));
        add(Item.toggle("Траектория зелий", "Potion Trajectory", Category.UTILITIES,
                () -> c.potionTrajectory, v -> { c.potionTrajectory = v; c.save(); }));
        add(Item.toggle("Траектория перлов", "Pearl Trajectory", Category.UTILITIES,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.save(); }));
        add(Item.toggle("Чужие перлы", "Other Pearls", Category.UTILITIES,
                () -> c.pearlTrails, v -> { c.pearlTrails = v; c.save(); }));
        group("FunTime", "FunTime", Category.UTILITIES);
        add(Item.toggle("Проекции предметов", "Item previews", Category.UTILITIES,
                () -> c.funtimeHelpers, v -> { c.funtimeHelpers = v; c.save(); }));
        add(Item.toggle("Подсказка у прицела", "Placement hint", Category.UTILITIES,
                () -> c.funtimeHints, v -> { c.funtimeHints = v; c.save(); }));
        add(Item.toggle("Сетка блоков", "Block grid", Category.UTILITIES,
                () -> c.funtimeGrid, v -> { c.funtimeGrid = v; c.save(); }));
        add(Item.slider("Наклон вверх / вниз", "Vertical threshold", Category.UTILITIES,
                () -> (c.getFuntimePitch() - 25) / 45.0,
                t -> c.funtimePitch = 25 + (int)Math.round(t * 45),
                () -> c.getFuntimePitch() + "°"));
        group("Автоматизация", "Automation", Category.UTILITIES);
        add(Item.toggle("Авто-тотем", "Auto-Totem", Category.UTILITIES, () -> c.autoTotem, v -> { c.autoTotem = v; c.save(); }));
        add(Item.slider("Порог авто-тотема", "Auto-Totem HP", Category.UTILITIES,
                () -> (c.getAutoTotemHealth() - 2f) / 14f, t -> c.autoTotemHealth = 2f + (float) t * 14f,
                () -> Math.round(c.getAutoTotemHealth()) + " HP"));
        add(Item.toggle("Автобег", "Auto-Sprint", Category.UTILITIES, () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        group("Автоварден", "Auto Warden", Category.UTILITIES);
        add(Item.action("Маршрут и добыча", "Route and loot", Category.UTILITIES,
                () -> com.snowless.visual.util.AutoWarden.running() ? "Работает" : "Настроить",
                () -> MinecraftClient.getInstance().setScreen(new WardenScreen(this))));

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
        add(Item.toggle("Impact: приоритет мыши", "Impact: Mouse priority", Category.PROGRAMS,
                () -> c.impactManualPriority, v -> { c.impactManualPriority = v; c.save(); }));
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

        group("Цель", "Target", Category.BINDS);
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

        Cosm wings = new Cosm(Lang.tr("Крылья", "Wings"), "wings", CosmeticsRenderer.PREVIEW_WINGS, Lang.isEn() ? Lang.WINGS_EN : SnowlessConfig.WINGS_STYLE_NAMES,
                c::getWingsStyle, v -> { c.wingsStyle = v; c.save(); }, c::getWingsColor);
        wings.extras.add(colorItem("Wings Color", () -> c.wingsColor, v -> { c.wingsColor = v; c.save(); }));
        wings.extras.add(wingsScaleSlider(c));
        cosmetics.add(wings);

        Cosm hats = new Cosm(Lang.tr("Шляпы", "Hats"), "hat", CosmeticsRenderer.PREVIEW_HAT, Lang.isEn() ? Lang.HAT_EN : SnowlessConfig.HAT_STYLE_NAMES,
                c::getHatStyle, v -> { c.hatStyle = v; c.save(); }, c::getHatColor);
        hats.extras.add(colorItem("Hat Color", () -> c.hatColor, v -> { c.hatColor = v; c.save(); }));
        hats.extras.add(hatOpacitySlider(c));
        cosmetics.add(hats);

        Cosm capes = new Cosm(Lang.tr("Плащи", "Capes"), "cape", CosmeticsRenderer.PREVIEW_CAPE, Lang.isEn() ? Lang.CAPE_EN : SnowlessConfig.CAPE_STYLE_NAMES,
                c::getCapeStyle, v -> { c.capeStyle = v; c.save(); }, c::getCapeColor);
        capes.extras.add(colorItem("Cape Color", () -> c.capeColor, v -> { c.capeColor = v; c.save(); }));
        cosmetics.add(capes);

        Cosm kagune = new Cosm(Lang.tr("Кагуне", "Kagune"), "kagune", CosmeticsRenderer.PREVIEW_KAGUNE, Lang.isEn() ? Lang.KAGUNE_EN : SnowlessConfig.KAGUNE_STYLE_NAMES,
                c::getKaguneStyle, v -> { c.kaguneStyle = v; c.save(); }, c::getKaguneColor);
        kagune.extras.add(colorItem("Kagune Color", () -> c.kaguneColor, v -> { c.kaguneColor = v; c.save(); }));
        cosmetics.add(kagune);

        String[] trailNames = new String[Lang.TRAIL_MODE_EN.length + 1];
        trailNames[0] = Lang.tr("Нет", "None");
        System.arraycopy(Lang.isEn() ? Lang.TRAIL_MODE_EN : SnowlessConfig.TRAIL_MODE_NAMES, 0, trailNames, 1, trailNames.length - 1);
        Cosm trails = new Cosm(Lang.tr("Тропы", "Trails"), "trail", -1, trailNames,
                () -> c.playerTrail ? c.getTrailMode() + 1 : 0,
                v -> { if (v == 0) c.playerTrail = false; else { c.playerTrail = true; c.trailMode = v - 1; } c.save(); },
                c::getTrailColor);
        trails.extras.add(colorItem("Trail Color", () -> c.trailColor, v -> { c.trailColor = v; c.save(); }));
        trails.extras.add(Item.expand("Форма частиц", "Particle Shape", Category.COSMETICS, null, null,
                d -> { c.trailParticleShape = Math.floorMod(c.trailParticleShape + d, SnowlessConfig.TRAIL_PARTICLE_NAMES.length); c.save(); },
                c::getTrailParticleShapeName, null, null).when(() -> c.getTrailMode() == 2));
        trails.extras.add(Item.slider("Интервал голограмм", "Hologram Interval", Category.COSMETICS,
                () -> (c.getTrailHologramInterval() - 0.15f) / 1.35f,
                t -> c.trailHologramInterval = 0.15f + (float) t * 1.35f,
                () -> String.format(Locale.US, "%.2fs", c.getTrailHologramInterval())).when(() -> c.getTrailMode() == 1));
        cosmetics.add(trails);

        // Мечи и яблоки: старые модели удалены, карточки оставлены как места под новые
        cosmetics.add(new Cosm(Lang.tr("Мечи", "Swords"), "sword", CosmeticsRenderer.PREVIEW_SWORD, Lang.isEn() ? Lang.SWORD_EN : SnowlessConfig.SWORD_STYLE_NAMES,
                c::getSwordStyle, v -> { c.swordStyle = v; c.save(); }, c::getSwordColor));
        cosmetics.add(new Cosm(Lang.tr("Яблоки", "Apples"), "apple", CosmeticsRenderer.PREVIEW_APPLE, Lang.isEn() ? Lang.APPLE_EN : SnowlessConfig.APPLE_STYLE_NAMES,
                c::getAppleStyle, v -> { c.appleStyle = v; c.save(); }, c::getAppleColor));
        cosmetics.add(new Cosm(Lang.tr("Броня", "Armor"), "armor", CosmeticsRenderer.PREVIEW_ARMOR, Lang.isEn() ? Lang.ARMOR_EN : SnowlessConfig.ARMOR_STYLE_NAMES,
                c::getArmorStyle, v -> { c.armorStyle = v; c.save(); }, c::getSwordColor));

        String[] partNames = new String[Lang.PARTICLE_STYLE_EN.length + 1];
        partNames[0] = Lang.tr("Нет", "None");
        System.arraycopy(Lang.isEn() ? Lang.PARTICLE_STYLE_EN : SnowlessConfig.PARTICLE_STYLE_NAMES, 0, partNames, 1, partNames.length - 1);
        Cosm particles = new Cosm(Lang.tr("Частицы", "Particles"), "particles", -2, partNames,
                () -> c.whiteCrystals ? c.getParticleStyle() + 1 : 0,
                v -> { if (v == 0) c.whiteCrystals = false; else { c.whiteCrystals = true; c.particleStyle = v - 1; } c.save(); },
                c::getParticleColor);
        particles.extras.add(colorItem("Particle Color", () -> c.particleColor, v -> { c.particleColor = v; c.save(); }));
        particles.extras.add(Item.slider("Количество частиц", "Particle Count", Category.COSMETICS,
                () -> c.getAmbientParticleCount() / 100.0,
                t -> c.ambientParticleCount = (int) Math.round(t * 100.0),
                () -> c.getAmbientParticleCount() == 0 ? Lang.tr("Выкл", "Off") : String.valueOf(c.getAmbientParticleCount())));
        cosmetics.add(particles);

    }

    // ===================== Раскладка =====================

    private void updateScale() {
        uiS = Math.max(0.6f, Math.min(1.30f, this.height * 0.79f / WIN_MAX_H));
        vw = this.width / uiS;
        vh = this.height / uiS;
    }

    private void computeLayout() {
        updateScale();
        ph = Math.max(180f, Math.min(vh - 30f, WIN_MAX_H));
        pw = Math.min(vw - 16f, Math.round(ph * WIN_RATIO));
        if (pw < ph * 1.2f) ph = Math.max(170f, pw / 1.2f);
        float margin = Math.max(10f, vw * 0.03f);
        // Камера меню разворачивается к игроку — оставляем ему место слева даже на крупном масштабе GUI
        MinecraftClient mcl = MinecraftClient.getInstance();
        if (SnowlessClient.CONFIG.menuCamera && mcl.world != null && mcl.player != null) {
            float room = Math.max(110f, vw * 0.27f);
            float maxW = vw - margin - room;
            if (pw > maxW && maxW >= 300f) pw = maxW;
        }
        sideLayout = vw - pw - margin >= Math.max(110f, Math.min(vw * 0.27f, pw * 0.28f));
        px = sideLayout ? vw - pw - margin : (vw - pw) * 0.5f;
        py = (vh - ph) * 0.5f;
        sideX = px + PAD;
        sideY = py + PAD;
        sideH = ph - PAD * 2f;
        cx = sideX + SIDE_W + 9f;
        cw = px + pw - 9f - cx;
        listY0 = py + HEAD_H + 4f;
        viewH = py + ph - 7f - listY0;
    }

    /** {y первого пункта, шаг, высота пункта, есть ли место под плашку профиля (1/0)} */
    private float[] navMetrics() {
        int n = Category.values().length;
        float top = 44f, sectionGap = 15f;
        float avail = sideH - top - sectionGap - 30f;
        boolean badge = avail / n >= 11.5f;
        if (!badge) avail = sideH - top - sectionGap - 6f;
        float step = Math.min(17f, avail / n);
        return new float[]{sideY + top, step, step - Math.min(2f, step * 0.12f), badge ? 1f : 0f};
    }

    private static float navY(int i, float[] m) {
        return m[0] + i * m[1] + (i >= FIRST_CLIENT ? 15f : 0f);
    }

    private float[] searchRect() {
        float sw = Math.min(96f, cw * 0.34f);
        return new float[]{px + pw - 9f - sw, py + 8f, sw, 15f};
    }

    private float[] popupRect() {
        return new float[]{px + 12f, py + 12f, pw - 24f, ph - 24f};
    }

    private List<View> viewsOf(Category cat) {
        List<View> out = new ArrayList<>();
        for (Group g : groups) if (g.cat == cat) out.add(new View(g, g.items));
        return out;
    }

    private static boolean isOpen(Group g) {
        return OPEN_CARDS.contains(g.key);
    }

    private void openFirstCard(Category cat) {
        for (Group g : groups) {
            if (g.cat != cat) continue;
            for (Item it : g.items) {
                if (it.rows.length > 0) { OPEN_CARDS.add(g.key); return; }
            }
        }
    }

    private List<View> getViews(String q) {
        String query = q.strip().toLowerCase(Locale.ROOT);
        List<View> out = new ArrayList<>();
        if (query.isEmpty()) return out;
        String[] terms = query.split("\\s+");
        for (Group g : groups) {
            String path = (g.cat.ru + " " + g.cat.en + " " + g.ru + " " + g.en).toLowerCase(Locale.ROOT);
            if (matchesAll(path, terms)) {
                out.add(new View(g, g.items));
                continue;
            }
            List<Item> match = new ArrayList<>();
            for (Item i : g.items) {
                if (!i.shown()) continue;
                String mode = i.modeLbl == null ? "" : i.modeLbl.get();
                String labels = (i.ru + " " + i.en + " " + mode).toLowerCase(Locale.ROOT);
                if (matchesAll(path + " " + labels, terms)) match.add(i);
            }
            if (!match.isEmpty()) out.add(new View(g, match));
        }
        return out;
    }

    private static boolean matchesAll(String text, String[] terms) {
        for (String term : terms) if (!text.contains(term)) return false;
        return true;
    }

    private void toggleCard(Group g) {
        if (!OPEN_CARDS.remove(g.key)) {
            // В паре заголовков одна панель настроек. Сохраняем пару и при узкой раскладке.
            List<View> views = viewsOf(g.cat);
            for (int i = 0; i < views.size(); i++) {
                if (views.get(i).group() != g) continue;
                int sibling = i ^ 1;
                if (sibling < views.size()) {
                    Group other = views.get(sibling).group();
                    OPEN_CARDS.remove(other.key);
                    other.anim = 0f;
                }
                break;
            }
            OPEN_CARDS.add(g.key);
        }
        expanded = null;
        dragPickerPart = 0;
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
        if (VISITED.add(cat)) {
            openFirstCard(cat);
            for (Group g : groups) if (g.cat == cat) g.anim = isOpen(g) ? 1f : 0f;
        }
        playClick();
    }

    private static int[] rowsOf(Item it, boolean master) {
        return switch (it.kind) {
            case TOGGLE -> master ? NO_ROWS : new int[]{R_TOGGLE};
            case SLIDER -> new int[]{R_SLIDER};
            case BIND -> new int[]{R_BIND};
            case ACTION -> new int[]{R_ACTION};
            case THEME -> new int[]{R_THEME};
            case EXPAND -> {
                boolean mode = it.modeStep != null && it.modeLbl != null;
                boolean color = it.colorGet != null;
                boolean bool = it.boolGet != null && !master;
                if (master) {
                    if (mode && color) yield new int[]{R_MODE_SUB, R_COLOR};
                    if (mode) yield new int[]{R_MODE_SUB};
                    if (color) yield new int[]{R_COLOR};
                    yield NO_ROWS;
                }
                if (mode && !bool && !color) yield new int[]{R_MODE};
                if (!mode) yield new int[]{(bool && !color) ? R_TOGGLE : R_HEAD};
                yield new int[]{R_HEAD, R_MODE_SUB};
            }
        };
    }

    private static float rowH(int type) {
        return type == R_SLIDER ? SLIDER_H : ROW_H;
    }

    private static float rowsHeight(List<Item> items) {
        float h = 0f;
        for (Item it : items) {
            if (!it.shown()) continue;
            for (int r : it.rows) h += rowH(r);
            if (it.colorGet != null && it.drawerAnim > 0.01f) h += (DRAWER_H + 4f) * it.drawerAnim;
        }
        return h;
    }

    private static float bodyHeight(View v) {
        float rows = rowsHeight(v.items());
        return rows <= 0f ? 0f : rows + BODY_TOP + BODY_PAD;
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
        return com.snowless.visual.util.AnimTime.sec();
    }

    private static int a(int color, float alpha) {
        return GlassUi.applyAlpha(color, alpha);
    }

    private boolean onScreen(float y, float h) {
        return y + h >= listY0 - 4f && y <= listY0 + viewH + 4f;
    }

    private void addHit(HitKind kind, float x, float y, float w, float h, Group g, Item it, int arg,
                        float aux0, float aux1, float clipT, float clipB) {
        if (!recordHits) return;
        float y1 = Math.max(y, clipT), y2 = Math.min(y + h, clipB);
        if (y2 <= y1 || w <= 0f) return;
        hits.add(new Hit(kind, x, y1, w, y2 - y1, g, it, arg, aux0, aux1, popupLayer));
    }

    private Hit findHit(double mx, double my, boolean popupHits) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.popup() == popupHits && h.contains(mx, my)) return h;
        }
        return null;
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

    /** Полужирный: та же строка второй раз со сдвигом на долю пикселя. */
    private void textB(DrawContext ctx, String s, float x, float y, int color, float scale) {
        GlassUi.drawText(ctx, this.textRenderer, s, x, y, color, scale);
        // Вторая копия ровно на физический пиксель правее — жирно и без мыла
        GlassUi.drawText(ctx, this.textRenderer, s, x + GlassUi.pixelX(ctx), y, color, scale);
    }

    private void textC(DrawContext ctx, String s, float centerX, float y, int color, float scale) {
        GlassUi.drawText(ctx, this.textRenderer, s, centerX - tw(s, scale) * 0.5f, y, color, scale);
    }

    private void textBC(DrawContext ctx, String s, float centerX, float y, int color, float scale) {
        textB(ctx, s, centerX - tw(s, scale) * 0.5f, y, color, scale);
    }

    private float tw(String s, float scale) {
        return GlassUi.getTextWidth(this.textRenderer, s, scale);
    }

    private record FitKey(String s, float scale, int maxW) {}
    private static final java.util.HashMap<FitKey, String> FIT_CACHE = new java.util.HashMap<>();

    /** Обрезка подписи по ширине; результат кэшируется — раньше подбор шёл посимвольно каждый кадр. */
    private String fit(String s, float scale, float maxW) {
        if (maxW <= 4f) return "";
        if (tw(s, scale) <= maxW) return s;
        FitKey key = new FitKey(s, scale, Math.round(maxW * 4f));
        String cached = FIT_CACHE.get(key);
        if (cached != null) return cached;
        int n = s.length();
        while (n > 1 && tw(s.substring(0, n) + "..", scale) > maxW) n--;
        String res = s.substring(0, n).trim() + "..";
        if (FIT_CACHE.size() > 2048) FIT_CACHE.clear();
        FIT_CACHE.put(key, res);
        return res;
    }

    private static String username() {
        MinecraftClient mc = MinecraftClient.getInstance();
        String n = mc.getSession() != null ? mc.getSession().getUsername() : null;
        return n == null || n.isBlank() ? "Player" : n;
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
        updateScale();
        ctx.getMatrices().push();
        ctx.getMatrices().scale(uiS, uiS, 1f);
        GlassUi.beginMenu(uiS * (float) MinecraftClient.getInstance().getWindow().getScaleFactor());
        try {
            renderScaled(ctx, Math.round(mouseX / uiS), Math.round(mouseY / uiS), delta);
        } finally {
            GlassUi.endMenu();
            ctx.getMatrices().pop();
        }
    }

    private void renderScaled(DrawContext ctx, int mouseX, int mouseY, float delta) {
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
        InspectCamera.setMenuWanted(!closing && camAllowed, (px * 0.5f) / Math.max(1f, vw));
        boolean camOn = camAllowed && camActive();

        float ease = GlassUi.easeOutCubic(openAnim);
        if (tabAnim < 1f) { tabAnim = Math.min(1f, tabAnim + dt * 6.4f); if (tabAnim >= 1f) outgoing = null; }
        searchAnim = GlassUi.smooth(searchAnim, searchFocus ? 1f : 0f, 15f, dt);

        int accent = GlassUi.glassAccent(SnowlessClient.CONFIG.getUiAccent());
        Pal pal = new Pal(accent, GlassUi.brighten(accent, 0.40f), GlassUi.darken(accent, 0.68f));

        if (camOn) {
            // Затемняем только правую часть, где окно: модель слева остаётся чистой и чёткой
            float gx = px - 110f;
            GlassUi.drawRoundedHorizontalGradient(ctx, gx, 0f, vw - gx, vh, 0f,
                    0x00000000, a(0x6605070C, ease));
            camHintAnim = GlassUi.smooth(camHintAnim, popup == null && !dragCam ? 1f : 0.35f, 4f, dt);
            String hint = "Drag to rotate  |  Scroll to zoom  |  Right-click to reset";
            text(ctx, hint, 14f, vh - 16f, a(0xFFC8D2E4, ease * 0.55f * camHintAnim), 0.58f);
        } else {
            applyFrostedBackdrop();
            ctx.fill(0, 0, (int) Math.ceil(vw), (int) Math.ceil(vh), a(0x57070910, ease));
        }

        // Анимации всех строк — даже свёрнутых, чтобы при раскрытии они были в актуальном состоянии
        for (Group g : groups) {
            if (g.master != null) g.switchAnim = approach(g.switchAnim, g.master.boolGet.getAsBoolean() ? 1f : 0f, 16f, dt);
            for (Item it : g.items) tickItem(it, dt);
        }
        for (Cosm c : cosmetics) for (Item it : c.extras) tickItem(it, dt);
        hits.clear();

        // Окно поднимается снизу и проявляется
        float offY = (1f - ease) * 12f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0f, offY, 0f);

        drawWindow(ctx, ease, pal);
        boolean inter = !closing && popup == null;
        renderSidebar(ctx, mouseX, mouseY, ease, dt, pal, inter);
        renderHeader(ctx, ease, pal);

        boolean searching = !search.isEmpty();
        float maxScroll = Math.max(0f, contentH - viewH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        float prevS = scrollY;
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);
        scrollBarA = GlassUi.smooth(scrollBarA, maxScroll > 1f ? (Math.abs(scrollY - prevS) > 0.05f ? 0.92f : 0.30f) : 0f, 10f, dt);

        float listB = listY0 + viewH;
        boolean inView = inter && isInside(mouseX, mouseY, cx - 2f, listY0 - 2f, cw + 4f, viewH + 4f);
        float tabEase = GlassUi.easeOutCubic(tabAnim);
        scissor(ctx, cx - 3f, listY0 - 1f, px + pw - 4f, listB + 1f);
        if (outgoing != null && tabAnim < 0.99f) {
            renderContent(ctx, outgoing, false, cx, listY0 - slideDir * 9f * tabEase - outScroll, cw,
                    mouseX, mouseY, false, ease * (1f - tabEase), dt, false, pal);
        }
        float h = renderContent(ctx, selected, searching, cx, listY0 + slideDir * 10f * (1f - tabEase) - scrollY, cw,
                mouseX, mouseY, inView, ease * tabEase, dt, true, pal);
        if (tabAnim >= 0.99f || outgoing == null) contentH = h + 6f;
        ctx.disableScissor();

        if (scrollBarA > 0.01f && maxScroll > 1f) {
            float sbX = px + pw - 5.5f;
            float thumbH = Math.max(18f, viewH * Math.max(0.18f, viewH / (viewH + maxScroll)));
            float thumbY = listY0 + (scrollY / maxScroll) * (viewH - thumbH);
            GlassUi.drawRoundedRect(ctx, sbX, listY0, 2f, viewH, 1f, a(0x14FFFFFF, ease * scrollBarA));
            GlassUi.drawRoundedRect(ctx, sbX, thumbY, 2f, thumbH, 1f, a(0x99FFFFFF, ease * scrollBarA));
        }

        renderPopup(ctx, mouseX, mouseY, dt, ease, pal);
        ctx.getMatrices().pop();
    }

    private void tickItem(Item it, float dt) {
        if (!it.shown()) {
            if (expanded == it) { expanded = null; dragPickerPart = 0; }
            if (dragSlider == it) dragSlider = null;
            it.drawerAnim = 0f;
            return;
        }
        it.drawerAnim = approach(it.drawerAnim, (it == expanded && it.colorGet != null) ? 1f : 0f, 14f, dt);
        it.carAnim = Math.min(1f, it.carAnim + dt * 7.5f);
        it.pressAnim = Math.max(0f, it.pressAnim - dt * 4.5f);
        it.shineT = Math.min(1f, it.shineT + dt * 2.1f);
        if (it.boolGet != null) it.toggleAnim = approach(it.toggleAnim, it.boolGet.getAsBoolean() ? 1f : 0f, 16f, dt);
        if (it.kind == Kind.SLIDER) {
            float tv = (float) Math.max(0.0, Math.min(1.0, it.slideGet.getAsDouble()));
            it.slideDisp = GlassUi.smooth(it.slideDisp, tv, 22f, dt);
        }
    }

    // ---------- Окно ----------

    private void drawWindow(DrawContext ctx, float ease, Pal pal) {
        GlassUi.drawSoftShadow(ctx, px, py + 3f, pw, ph, WIN_R, 18f, a(0x8002060C, ease));
        GlassUi.drawGlassSurface(ctx, px, py, pw, ph, WIN_R, 16f, 0,
                SnowlessClient.CONFIG.menuGlassColor, pal.accent(), ease);
    }

    // ---------- Боковая панель: марка, разделы, профиль ----------

    private void renderSidebar(DrawContext ctx, int mx, int my, float ease, float dt, Pal pal, boolean inter) {
        float sx = sideX, sy = sideY, sw = SIDE_W, sh = sideH;
        GlassUi.drawShape(ctx, sx, sy, sw, sh, 9f, 0f, -1, a(0x66000000, ease), a(0x80000000, ease));
        GlassUi.drawShapeOutline(ctx, sx, sy, sw, sh, 9f, 0f, -1, 0.6f, a(0x16FFFFFF, ease), a(0x05FFFFFF, ease));

        // Марка: «Snowless» полужирным и «Visual» цветом акцента
        float bs = 0.74f;
        if (tw("Snowless", bs) + 3.2f + tw("Visual", bs) > sw - 18f) bs = 0.62f;
        textB(ctx, "Snowless", sx + 9f, sy + 11f, a(0xFFFFFFFF, ease), bs);
        text(ctx, "Visual", sx + 9f + tw("Snowless", bs) + 3.6f, sy + 11f, a(0xFF000000 | pal.bright(), ease), bs);

        float[] m = navMetrics();
        text(ctx, Category.HUD.section().toUpperCase(Locale.ROOT), sx + 9f, m[0] - 10.5f, a(0xFFADB4C5, ease), 0.48f);
        text(ctx, Category.STYLE.section().toUpperCase(Locale.ROOT), sx + 9f, navY(FIRST_CLIENT, m) - 10.5f, a(0xFFADB4C5, ease), 0.48f);

        Category[] cats = Category.values();
        float navX = sx + 5f, navW = sw - 10f, ih = m[2];
        if (search.isEmpty()) {
            float target = navY(selected.ordinal(), m);
            pillY = pillY < 0f ? target : GlassUi.smooth(pillY, target, 18f, dt);
            GlassUi.drawRoundedGradient(ctx, navX, pillY, navW, ih, 4f,
                    a(0x42000000 | pal.accent(), ease), a(0x21000000 | pal.accent(), ease));
            GlassUi.drawRoundedOutline(ctx, navX, pillY, navW, ih, 4f, 0.6f, a(0x50000000 | pal.bright(), ease));
        }

        for (int i = 0; i < cats.length; i++) {
            float ty = navY(i, m);
            boolean act = cats[i] == selected && search.isEmpty();
            boolean hov = inter && isInside(mx, my, navX, ty, navW, ih);
            catHover[i] = GlassUi.smooth(catHover[i], hov && !act ? 1f : 0f, 15f, dt);
            if (catHover[i] > 0.01f) {
                GlassUi.drawRoundedRect(ctx, navX, ty, navW, ih, 4f, a(0x0FFFFFFF, ease * catHover[i]));
            }
            float midY = ty + ih * 0.5f;
            int ic = act ? 0xFFF3EBFF : GlassUi.lerpColor(0xFFC1C9DA, 0xFFF2F2F0, catHover[i]);
            Icons.glyph(ctx, cats[i].icon, navX + 8f, midY, 3.3f, a(ic, ease), time());
            int tc = act ? 0xFFF3EBFF : GlassUi.lerpColor(0xFFD6DCE8, 0xFFF2F2F0, catHover[i]);
            text(ctx, fit(cats[i].title(), 0.60f, navW - 22f), navX + 16f, midY - 2.9f, a(tc, ease), 0.60f);
        }

        if (m[3] > 0.5f) {
            float by = sy + sh - 25f;
            GlassUi.drawRoundedHorizontalGradient(ctx, sx + 8f, by - 3f, sw - 16f, 0.6f, 0f,
                    a(0x22FFFFFF, ease), a(0x02FFFFFF, ease));
            String nick = username();
            float ax = sx + 8f, ay = by + 2f, as = 17f;
            GlassUi.drawShape(ctx, ax, ay, as, as, 4f, 4f, 1, a(0xFFF0F0EE, ease), a(0xFFD6D6D4, ease));
            String ini = nick.substring(0, 1).toUpperCase(Locale.ROOT);
            textBC(ctx, ini, ax + as * 0.5f - 0.2f, ay + as * 0.5f - 3.3f, a(0xFF0B0B0D, ease), 0.72f);
            text(ctx, fit(nick, 0.60f, sw - 36f), ax + as + 6f, ay + 2.4f, a(0xFFF2F4F8, ease), 0.60f);
            int ti = SnowlessClient.CONFIG.lastTheme;
            String theme = ti >= 0 && ti < Lang.THEME_EN.length ? Lang.pick(SnowlessConfig.THEME_NAMES, Lang.THEME_EN, ti) : Lang.tr("Своя", "Custom");
            text(ctx, fit(theme, 0.46f, sw - 36f), ax + as + 6f, ay + 10.2f, a(TXT_DIM, ease), 0.46f);
        }
    }

    // ---------- Шапка: «хлебные крошки» и поиск ----------

    private void renderHeader(DrawContext ctx, float ease, Pal pal) {
        float[] s = searchRect();
        float hy = py + 12f, sc = 0.68f;
        boolean searching = !search.isEmpty();
        String first = (searching ? Lang.tr("Поиск", "Search") : selected.section()).toUpperCase(Locale.ROOT);
        String last = (searching ? "\"" + search + "\"" : selected.title()).toUpperCase(Locale.ROOT);
        float x = cx + 1f, big = 0.84f;
        text(ctx, first, x, hy + 1.6f, a(0xFFADB4C5, ease), 0.48f);
        x += tw(first, 0.48f) + 5f;
        float maxT = s[0] - x - 8f;
        String title = fit(last, big, maxT);
        textB(ctx, title, x, hy - 1.4f, a(0xFFF2F2F0, ease), big);
        x += tw(title, big) + 6f;
        if (!searching) {
            int total = 0, on = 0;
            for (Group g : groups) {
                if (g.cat != selected || g.master == null) continue;
                total++;
                if (g.master.boolGet.getAsBoolean()) on++;
            }
            if (total > 0) {
                String cnt = on + " / " + total + Lang.tr("  АКТИВНО", "  ACTIVE");
                if (x + tw(cnt, 0.46f) < s[0] - 6f) text(ctx, cnt, x, hy + 1.8f, a(0xFFB2B9CA, ease), 0.46f);
            }
        }

        float sx = s[0], sy = s[1], sw = s[2], sh = s[3];
        GlassUi.drawShape(ctx, sx, sy, sw, sh, 6f, 0f, -1, a(GlassUi.lerpColor(0x55000000, 0x80000000, searchAnim), ease),
                a(GlassUi.lerpColor(0x66000000, 0x90000000, searchAnim), ease));
        GlassUi.drawShapeOutline(ctx, sx, sy, sw, sh, 6f, 0f, -1, 0.6f,
                a(GlassUi.lerpColor(0x22FFFFFF, 0xDF000000 | pal.bright(), searchAnim), ease), a(GlassUi.lerpColor(0x08FFFFFF, 0x40FFFFFF, searchAnim), ease));
        Icons.glyph(ctx, "search", sx + 8.5f, sy + sh * 0.5f, 3.2f,
                a(GlassUi.lerpColor(0xFFB2B9CA, 0xFFF2F2F0, searchAnim), ease), 0f);
        boolean blink = searchFocus && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String sTxt = search.isEmpty() && !searchFocus ? Lang.tr("Поиск...", "Search...") : search + (blink ? "|" : "");
        text(ctx, fit(sTxt, 0.58f, sw - 21f), sx + 15.5f, sy + 4.7f,
                a(search.isEmpty() && !searchFocus ? 0xFFB8C0D1 : 0xFFF2F4F8, ease), 0.58f);

        GlassUi.drawRoundedHorizontalGradient(ctx, cx, py + HEAD_H - 0.5f, px + pw - 9f - cx, 0.6f, 0f,
                a(0x26FFFFFF, ease), a(0x02FFFFFF, ease));
    }

    private float renderContent(DrawContext ctx, Category cat, boolean searching, float x, float y, float w,
                                int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        if (alpha <= 0.015f) return 0f;
        recordHits = upd;
        float h;
        if (searching) h = renderSearch(ctx, getViews(search), x, y, w, mx, my, inter, alpha, dt, upd, pal);
        else if (cat == Category.COSMETICS) h = renderCosmetics(ctx, x, y, w, mx, my, inter, alpha, dt, upd, pal);
        else h = renderCards(ctx, viewsOf(cat), false, x, y, w, mx, my, inter, alpha, dt, upd, pal);
        recordHits = false;
        return h;
    }

    // ---------- Карточки модулей в две колонки ----------

    private float renderCards(DrawContext ctx, List<View> views, boolean forceOpen, float x, float y0, float w,
                              int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        int cols = !forceOpen && w >= 224f ? 2 : 1;
        float y = y0;
        for (int i = 0; i < views.size(); i += cols) {
            int count = Math.min(cols, views.size() - i);
            float width = count == 1 ? w : (w - COL_GAP) * 0.5f;
            float st = smoothstep(Math.max(0f, Math.min(1f, tabAnim * 1.4f - Math.min(4, i / cols) * 0.08f)));
            float top = y + (1f - st) * 4f;
            View active = null;
            float height = 0f, progress = 0f;
            for (int j = 0; j < count; j++) {
                View v = views.get(i + j);
                Group g = v.group();
                if (upd && !forceOpen) g.anim = approach(g.anim, isOpen(g) ? 1f : 0f, 14f, dt);
                float e = forceOpen ? 1f : smoothstep(g.anim);
                float full = bodyHeight(v);
                drawCard(ctx, v, x + j * (width + COL_GAP), top, width, full > 0f, e, !forceOpen,
                        mx, my, inter, alpha * st, dt, upd, pal);
                if (full > 0f && e > 0.005f) {
                    active = v;
                    height = full * e;
                    progress = e;
                }
            }
            y += CARD_HEAD;
            if (active != null) {
                float bodyY = top + CARD_HEAD + 3f * progress;
                float clipT = Math.max(listY0, bodyY), clipB = Math.min(listY0 + viewH, bodyY + height);
                if (clipB > clipT) {
                    Group g = active.group();
                    float al = alpha * st * progress;
                    GlassUi.drawRoundedGradient(ctx, x, bodyY, w, height, Math.min(CARD_R, height * 0.5f),
                            a(0x581F2632, al), a(0x680F131E, al));
                    scissor(ctx, x, bodyY, x + w, bodyY + height);
                    float dim = g.master == null ? 1f : 0.68f + 0.32f * g.switchAnim;
                    renderRows(ctx, active.items(), x + 8f, bodyY + BODY_TOP, w - 16f, mx, my,
                            inter && my >= clipT && my <= clipB, al, dim, dt, upd, pal, clipT, clipB);
                    ctx.disableScissor();
                }
                y += height + 3f * progress;
            }
            y += CARD_GAP;
        }
        return views.isEmpty() ? 0f : y - y0 - CARD_GAP;
    }

    private void drawCard(DrawContext ctx, View v, float x, float y, float w, boolean hasBody, float e,
                          boolean foldable, int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        float h = CARD_HEAD;
        Group g = v.group();
        float viewT = listY0, viewB = listY0 + viewH;
        if (y > viewB + 4f || y + h < viewT - 4f) return;
        boolean inView = my >= viewT && my <= viewB;
        boolean hovHead = inter && inView && isInside(mx, my, x, y, w, CARD_HEAD);
        if (upd) g.hover = GlassUi.smooth(g.hover, hovHead ? 1f : 0f, 14f, dt);
        float hv = g.hover;
        float on = g.master != null ? g.switchAnim : 0f;
        GlassUi.drawShape(ctx, x, y, w, h, CARD_R, 0f, -1,
                a(GlassUi.lerpColor(0x582D3443, 0x80505A6C, hv), alpha),
                a(GlassUi.lerpColor(0x680F131E, 0x70212632, hv), alpha));
        if (on > 0.01f) {
            GlassUi.drawShapeHorizontal(ctx, x, y, w, h, CARD_R, 0f, -1, a(0x1B000000 | pal.accent(), alpha * on), 0x00FFFFFF);
            GlassUi.drawShape(ctx, x, y, w, Math.min(h, CARD_HEAD), CARD_R, 0f, -1, a(0x14FFFFFF, alpha * on), 0x00FFFFFF);
            // Светящаяся метка у шапки
            float my0 = y + CARD_HEAD * 0.5f;
            GlassUi.drawRoundedRect(ctx, x + 0.6f, my0 - 4.5f, 1.6f, 9f, 0.8f, a(0xFF000000 | pal.bright(), alpha * on));
        }
        GlassUi.drawShape(ctx, x, y, w, Math.min(h, CARD_HEAD), CARD_R, 0f, -1, a(0x0CFFFFFF, alpha), 0x00FFFFFF);
        int edgeTop = GlassUi.lerpColor(GlassUi.lerpColor(0x38FFFFFF, 0x64FFFFFF, hv), 0x70000000 | pal.bright(), Math.max(on * 0.6f, foldable && hasBody ? e : 0f));
        GlassUi.drawShapeOutline(ctx, x, y, w, h, CARD_R, 0f, -1, 0.6f, a(edgeTop, alpha), a(0x06FFFFFF, alpha));
        GlassUi.drawTopHighlight(ctx, x, y, w, CARD_R, a(0x1AFFFFFF, alpha));

        int tc = g.master == null ? GlassUi.lerpColor(0xFFD6D6D8, 0xFFFFFFFF, hv)
                : GlassUi.lerpColor(0xFFD6DCE8, 0xFFF2F2F0, Math.max(on, hv * 0.7f));
        float rightW = g.master != null ? (hasBody && foldable ? 32f : 25f) : (hasBody ? 12f : 0f);
        float tx = x + 8f;
        String title = foldable ? g.title() : g.cat.title() + "  /  " + g.title();
        textB(ctx, fit(title, 0.62f, x + w - 8f - rightW - tx), tx, y + (CARD_HEAD - 5.9f) * 0.5f, a(tc, alpha), 0.62f);

        float chy = y + CARD_HEAD * 0.5f;
        if (g.master != null) {
            drawSwitch(ctx, x + w - 8f - 17f, y + (CARD_HEAD - 9f) * 0.5f, on, alpha, pal, g.master.shineT);
            if (hasBody && foldable) drawChevron(ctx, x + w - 31f, chy, 1.9f, e, a(GlassUi.lerpColor(0xFF7A8190, 0xFFE6E9EE, hv), alpha));
        } else if (hasBody && foldable) {
            drawChevron(ctx, x + w - 10f, chy, 2.4f, e, a(GlassUi.lerpColor(0xFF8F96A3, 0xFFFFFFFF, hv), alpha));
        }

        float clipTop = Math.max(viewT, y), clipBot = Math.min(viewB, y + h);
        if ((hasBody && foldable) || g.master != null) {
            addHit(HitKind.HEADER, x, y, w, CARD_HEAD, g, g.master, hasBody && foldable ? 1 : 0, 0f, 0f, clipTop, clipBot);
        }
        if (g.master != null) addHit(HitKind.MASTER, x + w - 30f, y, 30f, CARD_HEAD, g, g.master, 0, 0f, 0f, clipTop, clipBot);

    }

    /** Стрелка-индикатор: «›» у свёрнутой карточки плавно сменяется на «⌄» у раскрытой. */
    private static void drawChevron(DrawContext ctx, float x, float y, float s, float open, int color) {
        if (open < 0.99f) Icons.glyph(ctx, "chev-r", x, y, s, GlassUi.applyAlpha(color, 1f - open), 0f);
        if (open > 0.01f) Icons.glyph(ctx, "chev-d", x, y, s, GlassUi.applyAlpha(color, open), 0f);
    }

    // ---------- Строки настроек внутри карточки ----------

    private float renderRows(DrawContext ctx, List<Item> items, float x, float y, float w, int mx, int my,
                             boolean inter, float alpha, float dim, float dt, boolean upd, Pal pal, float clipT, float clipB) {
        float cy = y;
        for (Item it : items) {
            if (!it.shown()) continue;
            int[] rows = it.rows;
            if (rows.length == 0) continue;
            float blockH = 0f;
            for (int r : rows) blockH += rowH(r);
            boolean hov = inter && my >= clipT && my <= clipB && isInside(mx, my, x - 4f, cy, w + 8f, blockH);
            if (upd) {
                boolean hot = hov || dragSlider == it || listenBind == it;
                it.hoverAnim = GlassUi.smooth(it.hoverAnim, hot ? 1f : 0f, 16f, dt);
            }
            if (cy + blockH >= clipT - 2f && cy <= clipB + 2f) {
                if (it.hoverAnim > 0.01f) {
                    GlassUi.drawRoundedHorizontalGradient(ctx, x - 4f, cy, w + 8f, blockH, 4f,
                            a(0x16FFFFFF, alpha * it.hoverAnim), a(0x06FFFFFF, alpha * it.hoverAnim));
                }
                float ry = cy;
                for (int r : rows) {
                    float rh = rowH(r);
                    if (ry + rh >= clipT - 2f && ry <= clipB + 2f) {
                        drawRow(ctx, r, it, x, ry, w, mx, my, alpha * dim, upd, pal, clipT, clipB);
                    }
                    ry += rh;
                }
            }
            cy += blockH;
            if (it.colorGet != null && it.drawerAnim > 0.01f) {
                float dh = (DRAWER_H + 4f) * it.drawerAnim;
                if (cy + dh >= clipT && cy <= clipB) {
                    scissor(ctx, x - 2f, cy, x + w + 2f, cy + dh);
                    renderDrawer(ctx, it, x, cy + 1f, w, alpha * Math.min(1f, it.drawerAnim * 1.4f), upd, pal);
                    ctx.disableScissor();
                    if (it == expanded && it.drawerAnim > 0.5f) {
                        addHit(HitKind.DRAWER, x, cy + 1f, w, DRAWER_H, null, it, 0, 0f, 0f, clipT, Math.min(clipB, cy + dh));
                    }
                }
                cy += dh;
            }
        }
        return cy - y;
    }

    private void drawRow(DrawContext ctx, int type, Item it, float x, float y, float w, int mx, int my,
                         float al, boolean upd, Pal pal, float clipT, float clipB) {
        float ty = y + (ROW_H - 5.6f) * 0.5f;
        switch (type) {
            case R_TOGGLE -> {
                addHit(HitKind.TOGGLE, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                int tc = GlassUi.lerpColor(0xFFD3D9E5, 0xFFF5F7FA, it.toggleAnim);
                text(ctx, fit(it.label(), 0.58f, w - 16f), x, ty, a(tc, al), 0.58f);
                drawCheck(ctx, x + w - 9f, y + 3f, it.toggleAnim, al, pal, it.shineT);
            }
            case R_SLIDER -> {
                addHit(HitKind.SLIDER, x - 4f, y, w + 8f, SLIDER_H, null, it, 0, 0f, 0f, clipT, clipB);
                String vl = it.valLbl.get();
                float vw = Math.max(16f, tw(vl, 0.54f));
                text(ctx, fit(it.label(), 0.58f, w), x, y + 3f, a(TXT_MAIN, al), 0.58f);
                float trX = x, trW = Math.max(20f, w - vw - 7f), trY = y + 14.5f;
                if (upd) { it.trackX = trX; it.trackW = trW; }
                GlassUi.drawRoundedRect(ctx, trX, trY, trW, 2.6f, 1.3f, a(0x50000000, al));
                float d = it.slideDisp;
                if (d > 0.004f) {
                    GlassUi.drawRoundedHorizontalGradient(ctx, trX, trY, Math.max(2.6f, trW * d), 2.6f, 1.3f,
                            a(0xFF000000 | pal.dark(), al), a(0xFF000000 | pal.accent(), al));
                }
                float kx = trX + trW * d, ky = trY + 1.3f;
                float hs = Math.max(it.hoverAnim * 0.6f, it == dragSlider ? 1f : 0f);
                GlassUi.drawGlowCircle(ctx, kx, ky, 6f + 3f * hs, a(0x26FFFFFF + ((int) (0x40 * hs) << 24), al));
                GlassUi.drawCircle(ctx, kx, ky + 0.5f, 3.9f, a(0x48000000, al));
                GlassUi.drawCircle(ctx, kx, ky, 3.2f + 0.5f * hs, a(0xFFF8F8F6, al));
                GlassUi.drawCircle(ctx, kx, ky, 1.1f, a(0xFF0B0B0D, al * (0.35f + 0.65f * hs)));
                text(ctx, vl, x + w - tw(vl, 0.54f), trY - 1.5f, a(0xFFEEF1F5, al), 0.54f);
            }
            case R_HEAD, R_COLOR -> {
                boolean head = type == R_HEAD;
                boolean bool = head && it.boolGet != null;
                if (bool) addHit(HitKind.TOGGLE, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                else if (it.colorGet != null) addHit(HitKind.SWATCH, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                float right = x + w;
                if (bool) {
                    drawCheck(ctx, right - 9f, y + 3f, it.toggleAnim, al, pal, it.shineT);
                    right -= 15f;
                }
                float left = it.colorGet != null ? drawSwatches(ctx, it, right, y, al, pal, clipT, clipB) : right;
                String lbl = head ? it.label() : (it.color2Get != null ? Lang.tr("Цвета", "Colors") : Lang.tr("Цвет", "Color"));
                int tc = bool ? GlassUi.lerpColor(0xFFD3D9E5, 0xFFF5F7FA, it.toggleAnim) : (head ? TXT_MAIN : TXT_SUB);
                text(ctx, fit(lbl, 0.58f, left - x - 6f), x, ty, a(tc, al), 0.58f);
            }
            case R_MODE, R_MODE_SUB -> {
                boolean sub = type == R_MODE_SUB;
                boolean indent = sub && it.rows.length > 1 && it.rows[0] == R_HEAD;
                float zoneW = Math.min(w * 0.54f, 136f);
                float zoneR = x + w, zoneL = zoneR - zoneW;
                addHit(HitKind.MODE, x - 4f, y, w + 8f, ROW_H, null, it, 0, zoneL - 4f, zoneL + zoneW * 0.42f, clipT, clipB);
                float lx = x + (indent ? 7f : 0f);
                if (indent) GlassUi.drawCircle(ctx, x + 2.2f, y + ROW_H * 0.5f, 0.9f, a(0x60FFFFFF, al));
                text(ctx, fit(sub ? Lang.tr("Режим", "Mode") : it.label(), 0.58f, zoneL - lx - 4f), lx, ty, a(sub ? TXT_SUB : TXT_MAIN, al), 0.58f);
                boolean hovZ = my >= clipT && my <= clipB && isInside(mx, my, zoneL - 4f, y, zoneW + 8f, ROW_H);
                boolean hovL = hovZ && mx < zoneL + zoneW * 0.42f;
                float zy = y + 2f, zh = ROW_H - 4f, hz = it.hoverAnim;
                // Утопленная капсула; при наведении проявляется кромка и белое свечение
                if (hz > 0.01f) GlassUi.drawSoftShadow(ctx, zoneL - 2f, zy, zoneW + 4f, zh, 3.5f, 4f, a(0x1CFFFFFF, al * hz));
                GlassUi.drawShape(ctx, zoneL - 2f, zy, zoneW + 4f, zh, 3.5f, 0f, -1, a(0x70000000, al), a(0x52000000, al));
                GlassUi.drawShapeOutline(ctx, zoneL - 2f, zy, zoneW + 4f, zh, 3.5f, 0f, -1, 0.6f,
                        a(GlassUi.lerpColor(0x0AFFFFFF, 0x30FFFFFF, hz), al), a(GlassUi.lerpColor(0x1CFFFFFF, 0x50FFFFFF, hz), al));
                GlassUi.drawShape(ctx, zoneL - 2f, zy, zoneW + 4f, zh * 0.5f, 3.5f, 0f, -1, a(0x16FFFFFF, al), 0x00FFFFFF);
                GlassUi.drawShine(ctx, zoneL - 2f, zy, zoneW + 4f, zh, it.shineT, 0xFFFFFF, al * 0.5f);
                float push = it.pressAnim * it.carDir * 1.2f;
                int chL = a(hovZ && hovL ? 0xFFFFFFFF : GlassUi.lerpColor(0xFFB2B9CA, 0xFFB0B0B6, hz), al);
                int chR = a(hovZ && !hovL ? 0xFFFFFFFF : GlassUi.lerpColor(0xFFB2B9CA, 0xFFB0B0B6, hz), al);
                Icons.glyph(ctx, "chev-l", zoneL + 3f + Math.min(0f, push), y + ROW_H * 0.5f, 2.1f, chL, 0f);
                Icons.glyph(ctx, "chev-r", zoneR - 3f + Math.max(0f, push), y + ROW_H * 0.5f, 2.1f, chR, 0f);
                String ml = fit(it.modeLbl.get(), 0.56f, zoneW - 14f);
                GlassUi.drawCarouselText(ctx, this.textRenderer, it.carPrev, ml, (zoneL + zoneR) * 0.5f, ty,
                        it.carAnim, it.carDir, a(0xFFFFFFFF, al), 0.56f);
            }
            case R_BIND -> {
                addHit(HitKind.BIND, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                boolean lis = it == listenBind;
                String kl = lis ? "..." : SnowlessClient.getKeyDisplayName(it.keyGet.getAsInt());
                float kw = Math.max(24f, tw(kl, 0.54f) + 10f), kx = x + w - kw, ky = y + 2f, kh = 11f;
                text(ctx, fit(it.label(), 0.58f, w - kw - 6f), x, ty, a(TXT_MAIN, al), 0.58f);
                float hk = it.hoverAnim, pk = it.pressAnim;
                ky += pk * 0.6f;
                if (lis) {
                    // Ждём клавишу: белый кейкап мягко пульсирует свечением
                    float pulse = 0.5f + 0.5f * (float) Math.sin(System.nanoTime() / 1e9 * 6.0);
                    GlassUi.drawSoftShadow(ctx, kx, ky, kw, kh, 3f, 5f, a(0x50FFFFFF, al * (0.5f + 0.5f * pulse)));
                    GlassUi.drawShape(ctx, kx, ky, kw, kh, 3f, 0f, -1, a(0xFFF4F4F2, al), a(0xFFD8D8D6, al));
                } else {
                    // Кейкап: светлая кромка сверху, тёмная «толщина» снизу
                    GlassUi.drawRoundedRect(ctx, kx, ky + 1f, kw, kh, 3f, a(0x80000000, al));
                    GlassUi.drawShape(ctx, kx, ky, kw, kh, 3f, 0f, -1,
                            a(GlassUi.lerpColor(0xFF1E1E22, 0xFF2A2A2F, hk), al), a(GlassUi.lerpColor(0xFF121214, 0xFF18181B, hk), al));
                    GlassUi.drawShapeOutline(ctx, kx, ky, kw, kh, 3f, 0f, -1, 0.6f,
                            a(GlassUi.lerpColor(0x30FFFFFF, 0x60FFFFFF, hk), al), a(0x0AFFFFFF, al));
                }
                GlassUi.drawShape(ctx, kx, ky, kw, kh * 0.5f, 3f, 0f, -1, a(lis ? 0x70FFFFFF : 0x1CFFFFFF, al), 0x00FFFFFF);
                GlassUi.drawShine(ctx, kx, ky, kw, kh, it.shineT, 0xFFFFFF, al * (lis ? 1f : 0.55f));
                textC(ctx, kl, kx + kw * 0.5f, ky + 3.1f, a(lis ? 0xFF0B0B0D : GlassUi.lerpColor(0xFFC8C8CC, 0xFFFFFFFF, hk), al), 0.54f);
            }
            case R_ACTION -> {
                addHit(HitKind.ACTION, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                String bl = it.valLbl.get();
                float bw = Math.max(28f, tw(bl, 0.54f) + 12f), bx = x + w - bw, by = y + 2f, bh = 11f;
                text(ctx, fit(it.label(), 0.58f, w - bw - 6f), x, ty, a(TXT_MAIN, al), 0.58f);
                // Главная кнопка — матовый белый, чёрный текст. Наведение — белый ореол и подъём, клик — проседает
                float hb = it.hoverAnim, pb = it.pressAnim;
                by += pb * 0.7f - hb * 0.5f;
                GlassUi.drawSoftShadow(ctx, bx, by, bw, bh, 3f, 3f + 3f * hb, a(0x20FFFFFF + ((int) (0x30 * hb) << 24), al));
                int bt = GlassUi.lerpColor(0xFFE6E6E4, 0xFFFFFFFF, hb), bb = GlassUi.lerpColor(0xFFCFCFCD, 0xFFE4E4E2, hb);
                bt = GlassUi.lerpColor(bt, 0xFFBDBDBB, pb * 0.6f);
                GlassUi.drawShape(ctx, bx, by, bw, bh, 3f, 3f, 1, a(bt, al), a(bb, al));
                GlassUi.drawShape(ctx, bx, by, bw, bh * 0.5f, 3f, 0f, -1, a(0x32FFFFFF, al), a(0x14FFFFFF, al));
                GlassUi.drawShape(ctx, bx, by + bh - 1f, bw, 1f, 0f, 0f, -1, a(0x22000000, al), a(0x22000000, al));
                GlassUi.drawShine(ctx, bx, by, bw, bh, it.shineT, 0xFFFFFF, al * 0.25f);
                textC(ctx, bl, bx + bw * 0.5f, by + 3.1f, a(0xFF0B0B0D, al), 0.54f);
            }
            case R_THEME -> {
                addHit(HitKind.THEME, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                int idx = it.themeIdx.getAsInt();
                boolean act = SnowlessClient.CONFIG.lastTheme == idx;
                if (act) {
                    GlassUi.drawRoundedRect(ctx, x - 4f, y + 0.5f, w + 8f, ROW_H - 1f, 4f, a(0x34000000 | pal.accent(), al));
                    GlassUi.drawRoundedOutline(ctx, x - 4f, y + 0.5f, w + 8f, ROW_H - 1f, 4f, 0.6f, a(0x90000000 | pal.bright(), al));
                }
                text(ctx, fit(it.label(), 0.58f, w - 34f), x, ty, a(act ? 0xFFFFFFFF : 0xFFC3C9D3, al), 0.58f);
                int[] prev = SnowlessClient.CONFIG.getThemePreview(idx);
                for (int k = 0; k < 3; k++) {
                    float dx = x + w - 3.5f - (2 - k) * 8.5f, dy = y + ROW_H * 0.5f;
                    GlassUi.drawCircle(ctx, dx, dy, 2.9f, a(0xFF000000 | prev[k], al));
                    GlassUi.drawRing(ctx, dx, dy, 3.6f, 0.55f, a(0x46FFFFFF, al));
                }
            }
            default -> { }
        }
    }

    /** Образцы цвета справа в строке; возвращает левый край блока. Клик по образцу открывает палитру. */
    private float drawSwatches(DrawContext ctx, Item it, float right, float y, float al, Pal pal, float clipT, float clipB) {
        int n = it.color2Get != null ? 2 : 1;
        float sw = 13f, sh = 7f, gap = 3f;
        float x0 = right - n * sw - (n - 1) * gap;
        for (int k = 0; k < n; k++) {
            float sx = x0 + k * (sw + gap), sy = y + (ROW_H - sh) * 0.5f;
            int col = (k == 0 ? it.colorGet : it.color2Get).getAsInt();
            boolean editing = it == expanded && (k == 1) == it.editSecondColor;
            GlassUi.drawRoundedRect(ctx, sx - 0.5f, sy + 0.7f, sw + 1f, sh + 0.4f, 2.6f, a(0x44000000, al));
            GlassUi.drawRoundedRect(ctx, sx, sy, sw, sh, 2.2f, a(0xFF000000 | (col & 0x00FFFFFF), al));
            GlassUi.drawRoundedGradient(ctx, sx, sy, sw, sh * 0.5f, 2.2f, a(0x30FFFFFF, al), 0x00FFFFFF);
            GlassUi.drawRoundedOutline(ctx, sx, sy, sw, sh, 2.2f, editing ? 1.0f : 0.6f,
                    a(editing ? (0xFF000000 | pal.bright()) : 0x55FFFFFF, al));
            addHit(HitKind.SWATCH, sx - 2f, y, sw + 4f, ROW_H, null, it, k, 0f, 0f, clipT, clipB);
        }
        return x0;
    }

    private void drawCheck(DrawContext ctx, float x, float y, float anim, float al, Pal pal, float shine) {
        float s = 9f, r = 2.4f;
        GlassUi.drawRoundedRect(ctx, x, y, s, s, r, a(0x46000000, al));
        GlassUi.drawRoundedOutline(ctx, x, y, s, s, r, 0.6f, a(0x40FFFFFF, al * (1f - anim * 0.7f)));
        if (anim > 0.01f) {
            GlassUi.drawSoftShadow(ctx, x, y, s, s, r, 4f, a(0x3CFFFFFF, al * anim));
            float k = 0.55f + 0.45f * anim, cs = s * k, o = (s - cs) * 0.5f;
            GlassUi.drawRoundedGradient(ctx, x + o, y + o, cs, cs, r * k,
                    a(0xFFF2F2F0, al * anim), a(0xFFDCDCDA, al * anim));
            GlassUi.drawRoundedGradient(ctx, x + o, y + o, cs, cs * 0.5f, r * k, a(0x32FFFFFF, al * anim), a(0x10FFFFFF, al * anim));
            Icons.glyph(ctx, "check", x + s * 0.5f, y + s * 0.5f, 2.6f, a(0xFF0B0B0D, al * anim), 0f);
        }
        GlassUi.drawShine(ctx, x, y, s, s, shine, 0xFFFFFF, al * 0.22f);
    }

    private void drawSwitch(DrawContext ctx, float x, float y, float anim, float al, Pal pal, float shine) {
        float w = 17f, h = 9f, r = 4.5f;
        if (anim > 0.02f) GlassUi.drawSoftShadow(ctx, x, y, w, h, r, 5f, a(0x24000000 | pal.accent(), al * anim));
        int trT = GlassUi.lerpColor(0x99101521, 0xFF000000 | pal.accent(), anim);
        int trB = GlassUi.lerpColor(0xC0080B14, 0xFF000000 | pal.dark(), anim);
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, r, a(trT, al), a(trB, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, r, 0.6f, a(GlassUi.lerpColor(0x30FFFFFF, 0x00FFFFFF, anim), al));
        GlassUi.drawRoundedGradient(ctx, x, y, w, h * 0.5f, r, a(GlassUi.lerpColor(0x14FFFFFF, 0x49FFFFFF, anim), al), 0x00FFFFFF);
        GlassUi.drawShine(ctx, x, y, w, h, shine, 0xFFFFFF, al * 0.22f);
        // Ручка с лёгким пружинящим перелётом
        float t1 = anim - 1f, bk = 1f + 2.2f * t1 * t1 * t1 + 1.2f * t1 * t1;
        float kx = x + r + (w - 2f * r) * Math.max(-0.05f, Math.min(1.08f, bk)), ky = y + h * 0.5f;
        GlassUi.drawCircle(ctx, kx, ky + 0.5f, 3.7f, a(0x50000000, al));
        GlassUi.drawCircle(ctx, kx, ky, 3.3f, a(GlassUi.lerpColor(0xFFCDD4DF, 0xFFFFFFFF, anim), al));
    }

    // ---------- Выдвижная палитра цвета ----------

    private void renderDrawer(DrawContext ctx, Item it, float x, float y, float w, float al, boolean upd, Pal pal) {
        GlassUi.drawRoundedRect(ctx, x, y, w, DRAWER_H, 6f, a(0x3A000000, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, DRAWER_H, 6f, 0.6f, a(0x1EFFFFFF, al));

        float ix = x + 6f, iw = w - 12f, top = y + 6f, svH = 40f;
        if (upd) { it.svX = ix; it.svY = top; it.svW = iw; it.svH = svH; }
        float[] hsv = (it == expanded) ? new float[]{pHue, pSat, pVal} : GlassUi.rgbToHsv(it.activeColor() & 0x00FFFFFF);
        float alv = (it == expanded) ? pAlpha : (((it.activeColor() >>> 24) & 0xFF) / 255f);

        GlassUi.drawSvSquare(ctx, ix, top, iw, svH, hsv[0], al);
        GlassUi.drawRing(ctx, ix + hsv[1] * iw, top + (1f - hsv[2]) * svH, 3.2f, 1.0f, a(0xFFFFFFFF, al));

        float hueY = top + svH + 5f;
        if (upd) it.hueY = hueY;
        GlassUi.drawHueBar(ctx, ix, hueY, iw, 5f, al);
        GlassUi.drawCircle(ctx, ix + hsv[0] * iw, hueY + 2.5f, 3.0f, a(0xFFFFFFFF, al));

        float alpY = hueY + 10f;
        if (upd) it.alpY = alpY;
        int rgb = GlassUi.hsvToRgb(hsv[0], hsv[1], hsv[2]);
        GlassUi.drawAlphaBar(ctx, ix, alpY, iw, 5f, rgb, al);
        GlassUi.drawCircle(ctx, ix + alv * iw, alpY + 2.5f, 3.0f, a(0xFFFFFFFF, al));

        float footY = alpY + 10f;
        if (upd) it.footY = footY;
        GlassUi.drawCircle(ctx, ix + 3.8f, footY + 5.5f, 3.6f, a(0xFF000000 | rgb, al));
        GlassUi.drawRing(ctx, ix + 3.8f, footY + 5.5f, 4.3f, 0.5f, a(0x55FFFFFF, al));
        String hex = String.format(Locale.US, "#%06X %d%%", rgb, Math.round(alv * 100f));
        text(ctx, fit(hex, 0.50f, iw - 62f), ix + 10.5f, footY + 3.4f, a(0xFFDCE0E7, al), 0.50f);
        float right = ix + iw;
        drawMiniPill(ctx, right - 51f, footY, 24f, 11f, "Copy", al);
        drawMiniPill(ctx, right - 25f, footY, 25f, 11f, "Paste", al);
    }

    private void drawMiniPill(DrawContext ctx, float x, float y, float w, float h, String lbl, float al) {
        GlassUi.drawRoundedRect(ctx, x, y, w, h, 4f, a(0x40000000, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 4f, 0.6f, a(0x26FFFFFF, al));
        textC(ctx, lbl, x + w * 0.5f, y + 3.2f, a(0xFFE2E6EC, al), 0.50f);
    }

    // ---------- Поиск ----------

    private float renderSearch(DrawContext ctx, List<View> views, float x, float y0, float w, int mx, int my,
                               boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        if (views.isEmpty()) {
            textC(ctx, Lang.tr("Ничего не найдено", "Nothing found"), x + w * 0.5f, y0 + 26f, a(TXT_DIM, alpha), 0.70f);
            return 40f;
        }
        return renderCards(ctx, views, true, x, y0, w, mx, my, inter, alpha, dt, upd, pal);
    }

    // ---------- Косметика: карточки с рисунками ----------

    private float renderCosmetics(DrawContext ctx, float x, float y0, float w, int mx, int my, boolean inter,
                                  float alpha, float dt, boolean upd, Pal pal) {
        int cols = 3;
        float tileW = (w - TILE_GAP * (cols - 1)) / cols;
        float tileH = Math.min(tileW * 1.12f, 72f);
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
        y += tileH + 11f;
        textC(ctx, Lang.tr("Выберите карточку, чтобы посмотреть варианты", "Pick a card to browse every style"), x + w * 0.5f, y, a(TXT_SUB, alpha), 0.56f);
        y += 11f;
        if (camActive()) {
            textC(ctx, Lang.tr("Перетащите модель слева, чтобы повернуть её", "Your model is on the left - drag it to rotate"), x + w * 0.5f, y, a(TXT_DIM, alpha), 0.52f);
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
        float hv = c.hover, ty = y - hv * 1.4f;

        if (hv > 0.02f) GlassUi.drawSoftShadow(ctx, x, ty + 2f, w, h, 9f, 6f * hv, a(0x50000000, alpha * hv));
        GlassUi.drawRoundedGradient(ctx, x, ty, w, h, 9f,
                a(GlassUi.lerpColor(0x24000000, 0x30000000, hv), alpha),
                a(GlassUi.lerpColor(0x36000000, 0x3E000000, hv), alpha));
        if (on) {
            GlassUi.drawRoundedGradient(ctx, x, ty, w, h, 9f, a(0x26000000 | pal.accent(), alpha), a(0x06000000 | pal.accent(), alpha));
        }
        float artY = ty + h * 0.40f;
        scissor(ctx, x, ty, x + w, ty + h);
        GlassUi.drawGlowCircle(ctx, x + w * 0.5f, artY, w * 0.50f, a(0x2A000000 | (item & 0x00FFFFFF), alpha * (0.45f + 0.55f * hv)));
        ctx.disableScissor();
        GlassUi.drawRoundedGradient(ctx, x, ty, w, h * 0.5f, 9f, a(0x10FFFFFF, alpha), 0x00FFFFFF);
        int border = on ? GlassUi.lerpColor(0x70000000 | pal.accent(), 0xB0000000 | pal.bright(), hv)
                : GlassUi.lerpColor(0x1AFFFFFF, 0x36FFFFFF, hv);
        GlassUi.drawRoundedOutline(ctx, x, ty, w, h, 9f, 0.7f, a(border, alpha));
        GlassUi.drawTopHighlight(ctx, x, ty, w, 9f, a(0x30FFFFFF, alpha));

        Icons.cosmeticArt(ctx, c.art, x + w * 0.5f, artY, Math.min(w, h) * 0.28f, item, light, t, hv, alpha);

        textBC(ctx, c.title, x + w * 0.5f, ty + h - 21f, a(0xFFF4F6F9, alpha), 0.62f);
        String sn = fit(c.names[Math.max(0, Math.min(c.names.length - 1, style))], 0.52f, w - 8f);
        textC(ctx, sn, x + w * 0.5f, ty + h - 11f, a(on ? (0xFF000000 | pal.bright()) : TXT_DIM, alpha), 0.52f);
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

        GlassUi.drawRoundedRect(ctx, px, py, pw, ph, WIN_R, a(0x8C05070B, al));

        float[] r = popupRect();
        float bx = r[0], by = r[1], bw = r[2], bh = r[3];
        MatrixStack ms = ctx.getMatrices();
        ms.push();
        float sc = 0.94f + 0.06f * e;
        ms.translate(bx + bw * 0.5f, by + bh * 0.5f + (1f - e) * 6f, 0f);
        ms.scale(sc, sc, 1f);
        ms.translate(-(bx + bw * 0.5f), -(by + bh * 0.5f), 0f);

        int glass = SnowlessClient.CONFIG.menuGlassColor & 0x00FFFFFF;
        GlassUi.drawSoftShadow(ctx, bx, by, bw, bh, 11f, 16f, a(0x90000000, al));
        GlassUi.drawRoundedGradient(ctx, bx, by, bw, bh, 11f,
                a(0xF6000000 | GlassUi.brighten(glass, 0.05f), al), a(0xF8000000 | GlassUi.darken(glass, 0.70f), al));
        GlassUi.drawRoundedGradient(ctx, bx, by, bw, bh * 0.32f, 11f, a(0x14FFFFFF, al), 0x00FFFFFF);
        GlassUi.drawRoundedOutline(ctx, bx, by, bw, bh, 11f, 0.8f, a(0x34FFFFFF, al));
        GlassUi.drawTopHighlight(ctx, bx, by, bw, 11f, a(0x50FFFFFF, al));

        int item = 0xFF000000 | (c.color.getAsInt() & 0x00FFFFFF);
        int light = 0xFF000000 | GlassUi.brighten(item & 0x00FFFFFF, 0.45f);
        float t = time();
        boolean inter = !popupClosing && popupAnim > 0.85f;

        Icons.cosmeticArt(ctx, c.art, bx + 18f, by + 17f, 8.5f, item, light, t, 0.3f, al);
        String section = Category.COSMETICS.title() + "  /  ";
        text(ctx, section, bx + 32f, by + 9.5f, a(TXT_DIM, al), 0.52f);
        textB(ctx, c.title, bx + 32f + tw(section, 0.52f), by + 9.5f, a(0xFFFFFFFF, al), 0.52f);
        String hint = c.names.length > 1 ? Lang.tr("Нажмите на вариант, чтобы применить", "Click a style to equip")
                : Lang.tr("Пока нет моделей", "No models yet");
        text(ctx, hint, bx + 32f, by + 20f, a(TXT_SUB, al), 0.52f);
        float cbx = bx + bw - 18f, cby = by + 16f;
        boolean closeHov = inter && Math.hypot(mx - cbx, my - cby) <= 9.0;
        GlassUi.drawCircle(ctx, cbx, cby, 8f, a(closeHov ? (0x60000000 | pal.accent()) : 0x26000000, al));
        GlassUi.drawRing(ctx, cbx, cby, 8f, 0.6f, a(0x26FFFFFF, al));
        Icons.glyph(ctx, "close", cbx, cby, 3.4f, a(0xFFEEF1F5, al), 0f);
        GlassUi.drawRoundedHorizontalGradient(ctx, bx + 10f, by + 32f, bw - 20f, 0.6f, 0f, a(0x2CFFFFFF, al), a(0x02FFFFFF, al));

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
            text(ctx, Lang.tr("Настройки", "Settings"), bodyX + 2f, y, a(TXT_DIM, al), 0.52f);
            y += 10f;
            float rh = rowsHeight(c.extras);
            GlassUi.drawRoundedGradient(ctx, bodyX, y, bodyW, rh + 10f, CARD_R, a(0x24000000, al), a(0x34000000, al));
            GlassUi.drawRoundedOutline(ctx, bodyX, y, bodyW, rh + 10f, CARD_R, 0.6f, a(0x18FFFFFF, al));
            recordHits = true;
            popupLayer = true;
            renderRows(ctx, c.extras, bodyX + 8f, y + 5f, bodyW - 16f, mx, my, bodyInter, al, 1f, dt, true, pal,
                    bodyY, bodyY + bodyH);
            popupLayer = false;
            recordHits = false;
            y += rh + 10f;
        }
        y += 6f;
        popContentH = y + popScroll - bodyY;
        ctx.disableScissor();

        if (maxScroll > 1f) {
            float sbX = bx + bw - 6f;
            float thumbH = Math.max(16f, bodyH * Math.max(0.18f, bodyH / (bodyH + maxScroll)));
            float thumbY = bodyY + (popScroll / maxScroll) * (bodyH - thumbH);
            GlassUi.drawRoundedRect(ctx, sbX, thumbY, 2f, thumbH, 1f, a(0x99000000 | pal.accent(), al));
        }
        ms.pop();
    }

    private void drawCell(DrawContext ctx, Cosm c, int i, float x, float y, float w, float h, boolean sel, boolean hov,
                          float al, float dt, Pal pal, int item, int light, float t) {
        c.cellHover[i] = GlassUi.smooth(c.cellHover[i], hov ? 1f : 0f, 14f, dt);
        float hv = c.cellHover[i];
        c.cellSpin[i] = (c.cellSpin[i] + dt * (18f + 120f * hv)) % 360f;

        GlassUi.drawRoundedGradient(ctx, x, y, w, h, 8f,
                a(GlassUi.lerpColor(0x26000000, 0x32000000, hv), al),
                a(GlassUi.lerpColor(0x38000000, 0x42000000, hv), al));
        if (sel) {
            GlassUi.drawRoundedGradient(ctx, x, y, w, h, 8f, a(0x36000000 | pal.accent(), al), a(0x0C000000 | pal.accent(), al));
        }
        float pcx = x + w * 0.5f, pcy = y + (h - 14f) * 0.5f + 2f;
        scissor(ctx, x, y, x + w, y + h);
        GlassUi.drawGlowCircle(ctx, pcx, pcy, w * 0.46f, a(0x24000000 | (item & 0x00FFFFFF), al * (0.4f + 0.6f * Math.max(hv, sel ? 1f : 0f))));
        ctx.disableScissor();
        GlassUi.drawRoundedGradient(ctx, x, y, w, h * 0.45f, 8f, a(0x0EFFFFFF, al), 0x00FFFFFF);
        int border = sel ? (0xD0000000 | pal.bright()) : GlassUi.lerpColor(0x18FFFFFF, 0x40FFFFFF, hv);
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 8f, sel ? 1.1f : 0.6f, a(border, al));

        float size = Math.min(w, h - 14f) * 0.92f;
        scissor(ctx, x + 1f, y + 1f, x + w - 1f, y + h - 13f);
        drawVariantPreview(ctx, c, i, pcx, pcy, size, item, light, t, al, hv);
        ctx.disableScissor();

        String nm = fit(c.names[i], 0.56f, w - 8f);
        textC(ctx, nm, x + w * 0.5f, y + h - 11f, a(sel ? 0xFFFFFFFF : GlassUi.lerpColor(0xFFCCD2DF, 0xFFFFFFFF, hv), al), 0.56f);
        if (sel) {
            GlassUi.drawCircle(ctx, x + w - 9f, y + 9f, 5.2f, a(0xFF000000 | pal.accent(), al));
            Icons.glyph(ctx, "check", x + w - 9f, y + 9f, 3.0f, a(0xFF0B0B0D, al), 0f);
        }
    }

    private void drawVariantPreview(DrawContext ctx, Cosm c, int i, float x, float y, float size,
                                    int item, int light, float t, float al, float hv) {
        if (c.preview == -1 || c.preview == -2) {
            if (i == 0) {
                Icons.glyph(ctx, "none", x, y, size * 0.22f, a(0xFF6A717E, al), 0f);
            } else if (c.preview == -1) {
                int shape = Math.floorMod(SnowlessClient.CONFIG.trailParticleShape, 3);
                Icons.trailPreview(ctx, i - 1, shape, x, y, size * 0.46f, item, light, t, al);
            } else {
                Icons.particlePreview(ctx, i - 1, x, y, size * 0.46f, item, light, t, al);
            }
            return;
        }
        if (c.preview == CosmeticsRenderer.PREVIEW_SWORD) {
            // Каждый вариант рисуется настоящей моделью скина (0 — ванильный меч)
            com.snowless.visual.util.SwordSkins.forcedStyle = i;
            try {
                drawVanillaItem(ctx, new ItemStack(Items.NETHERITE_SWORD), x, y, size * 0.62f);
            } finally {
                com.snowless.visual.util.SwordSkins.forcedStyle = -1;
            }
            return;
        }
        if (c.preview == CosmeticsRenderer.PREVIEW_APPLE) {
            com.snowless.visual.util.AppleSkins.forcedStyle = i;
            try {
                drawVanillaItem(ctx, new ItemStack(Items.GOLDEN_APPLE), x, y, size * 0.62f);
            } finally {
                com.snowless.visual.util.AppleSkins.forcedStyle = -1;
            }
            return;
        }
        if (c.preview == CosmeticsRenderer.PREVIEW_ARMOR) {
            // Плоская «кукла» спереди: шлем, нагрудник, руки, поножи и ботинки из текстуры скина
            float k = size * 0.62f / 32f;
            int col = a(0xFFFFFFFF, al);
            net.minecraft.util.Identifier top = com.snowless.visual.util.ArmorSkins.texture(i, "netherite", false);
            net.minecraft.util.Identifier legs = com.snowless.visual.util.ArmorSkins.texture(i, "netherite", true);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(x - 8f * k, y - 16f * k, 0f);
            ctx.getMatrices().scale(k, k, 1f);
            java.util.function.Function<net.minecraft.util.Identifier, net.minecraft.client.render.RenderLayer> gl =
                    net.minecraft.client.render.RenderLayer::getGuiTextured;
            ctx.drawTexture(gl, legs, 4, 20, 4f, 20f, 4, 12, 64, 32, col);
            ctx.drawTexture(gl, legs, 8, 20, 4f, 20f, 4, 12, 64, 32, col);
            ctx.drawTexture(gl, legs, 4, 20, 20f, 20f, 8, 4, 64, 32, col);
            ctx.drawTexture(gl, top, 4, 20, 4f, 20f, 4, 12, 64, 32, col);
            ctx.drawTexture(gl, top, 8, 20, 4f, 20f, 4, 12, 64, 32, col);
            ctx.drawTexture(gl, top, 4, 8, 20f, 20f, 8, 12, 64, 32, col);
            ctx.drawTexture(gl, top, 0, 8, 44f, 20f, 4, 12, 64, 32, col);
            ctx.drawTexture(gl, top, 12, 8, 44f, 20f, 4, 12, 64, 32, col);
            ctx.drawTexture(gl, top, 4, 0, 8f, 8f, 8, 8, 64, 32, col);
            ctx.drawTexture(gl, top, 4, 0, 40f, 8f, 8, 8, 64, 32, col);
            ctx.getMatrices().pop();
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
        mx /= uiS; my /= uiS;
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
        mx /= uiS; my /= uiS;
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
        float[] m = navMetrics();
        float navX = sideX + 5f, navW = SIDE_W - 10f;
        if (button == 0) {
            for (int i = 0; i < cats.length; i++) {
                if (isInside(mx, my, navX, navY(i, m), navW, m[2])) {
                    selectCategory(cats[i]);
                    return true;
                }
            }
        }

        if (!isInside(mx, my, cx - 2f, listY0 - 2f, cw + 4f, viewH + 4f)) { listenBind = null; return true; }

        if (search.isEmpty() && selected == Category.COSMETICS) {
            if (button == 0) {
                for (Cosm c : cosmetics) {
                    if (isInside(mx, my, c.tx, c.ty, c.tw, c.th)) { openPopup(c); return true; }
                }
            }
            return true;
        }

        Hit h = findHit(mx, my, false);
        if (h != null) handleHit(h, mx, my, button);
        else listenBind = null;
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
        Hit h = findHit(mx, my, true);
        if (h != null) handleHit(h, mx, my, button);
    }

    private void handleHit(Hit h, double mx, double my, int button) {
        Item it = h.item();
        if (it != null && !it.shown()) return;
        if (h.kind() != HitKind.BIND) listenBind = null;
        switch (h.kind()) {
            case HEADER -> {
                if (h.arg() == 1) toggleCard(h.group());
                else if (button == 0 && it != null) it.boolSet.accept(!it.boolGet.getAsBoolean());
                else return;
            }
            case MASTER, TOGGLE -> {
                if (button != 0) return;
                it.boolSet.accept(!it.boolGet.getAsBoolean());
            }
            case SLIDER -> {
                if (button != 0) return;
                dragSlider = it;
                it.slideSet.accept(Math.max(0.0, Math.min(1.0, (mx - it.trackX) / Math.max(1f, it.trackW))));
                return;
            }
            case MODE -> stepMode(it, button == 1 || (mx >= h.aux0() && mx < h.aux1()) ? -1 : 1);
            case SWATCH -> {
                if (button != 0) return;
                openPicker(it, h.arg());
            }
            case BIND -> {
                if (button == 1) { it.keySet.accept(0); listenBind = null; }
                else listenBind = (listenBind == it) ? null : it;
            }
            case ACTION, THEME -> {
                if (button != 0 || it.action == null) return;
                it.action.run();
            }
            case DRAWER -> {
                if (button == 0) handleDrawerClick(it, mx, my);
                return;
            }
        }
        // Заголовок карточки (свернуть/развернуть) — без переключателя, анимировать нечего
        if (it != null) {
            it.pressAnim = 1f;
            it.shineT = 0f;
        }
        playClick();
    }

    private void handleDrawerClick(Item it, double mx, double my) {
        if (isInside(mx, my, it.svX, it.svY, it.svW, it.svH)) { dragPickerPart = 1; updatePicker(mx, my); return; }
        if (isInside(mx, my, it.svX, it.hueY - 2f, it.svW, 9f)) { dragPickerPart = 2; updatePicker(mx, my); return; }
        if (isInside(mx, my, it.svX, it.alpY - 2f, it.svW, 9f)) { dragPickerPart = 3; updatePicker(mx, my); return; }
        float right = it.svX + it.svW;
        if (isInside(mx, my, right - 51f, it.footY, 24f, 11f)) {
            MinecraftClient.getInstance().keyboard.setClipboard(String.format(Locale.US, "#%08X", it.activeColor()));
            playClick();
            return;
        }
        if (isInside(mx, my, right - 25f, it.footY, 25f, 11f)) {
            Integer parsed = HudEditorScreen.parseHexColor(MinecraftClient.getInstance().keyboard.getClipboard());
            if (parsed != null) { it.setActiveColor(parsed); syncPickerFrom(it); }
            playClick();
        }
    }

    private void openPicker(Item it, int which) {
        boolean second = which == 1 && it.color2Get != null;
        if (expanded == it && it.editSecondColor == second) {
            expanded = null;
        } else {
            expanded = it;
            it.editSecondColor = second;
            syncPickerFrom(it);
        }
        dragPickerPart = 0;
    }

    private void stepMode(Item it, int dir) {
        it.carPrev = it.modeLbl != null ? it.modeLbl.get() : "";
        it.carDir = dir;
        it.carAnim = 0f;
        it.modeStep.accept(dir);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        mx /= uiS; my /= uiS;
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
        mx /= uiS; my /= uiS;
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
