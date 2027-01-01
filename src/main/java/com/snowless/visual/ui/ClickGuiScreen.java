package com.snowless.visual.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.AccessoryStudio;
import com.snowless.visual.config.ParticleProfile;
import com.snowless.visual.render.ParticleStudio;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.render.HitEffectRenderer;
import com.snowless.visual.util.CrushAuraController;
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

/** Monochrome ClickGUI. Modules stay in a stable two-column order. */
public class ClickGuiScreen extends Screen {
    private static Category lastCategory = Category.ALL;
    // Раскрытые карточки и посещённые разделы переживают повторное открытие меню
    private static final Set<String> OPEN_CARDS = new HashSet<>();
    private final MenuGlass glass = new MenuGlass();
    private long breakStart;
    private float frameTime, panelOffset;

    /** Группы, у которых главный переключатель вынесен в шапку карточки. */
    private static final Set<String> MASTER_GROUPS = Set.of(
            "Target ESP", "On Kill", "Trail", "Landing", "Footsteps", "Animation", "View Model", "Outline",
            "Fog", "Particles", "X-Ray", "Weather", "Local Mist", "Sky", "Water", "Impact Mode", "Crush Aura");

    /** Порядок пунктов = порядок в боковой панели; с {@link #STYLE} начинается раздел «Client». */
    private enum Category {
        ALL("Все", "All", "grid", false),
        HUD("Интерфейс", "HUD", "hud", false),
        COMBAT("Бой", "Combat", "swords", false),
        PLAYER("Игрок", "Player", "user", false),
        HANDS("Руки", "Hands", "hand", false),
        COSMETICS("Косметика", "Cosmetics", "crown", false),
        WORLD("Мир", "World", "globe", false),
        FX("Эффекты", "Effects", "prism", false),
        SKY("Небо и погода", "Sky & Weather", "cloud", false),
        GRAPHICS("Графика", "Graphics", "monitor", false),
        TEMPLATES("Конфиги", "Presets", "cube", true),
        STYLE("Тема", "Theme", "palette", true),
        UTILITIES("Утилиты", "Utilities", "gear", true),
        PROGRAMS("Программы", "Programs", "code", true),
        FUNTIME("FunTime", "FunTime", "swords", true),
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

    private static final int FIRST_CLIENT = MenuLayout.CLIENT_START;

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
        Item shortcut;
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

    private static final int TRAILS = -1, PARTICLES = -2, TOTEM = -3, MACE = -4;

    private static final class Cosm {
        final String title;
        final int preview;
        final String[] names;
        final IntSupplier get;
        final IntConsumer set;
        final IntSupplier color;
        int page;
        final List<Item> extras = new ArrayList<>();
        final float[] cellHover;
        final ItemStack stack;
        float hover;

        Cosm(String title, int preview, String[] names, IntSupplier get, IntConsumer set, IntSupplier color) {
            this.title = title;
            this.preview = preview;
            this.names = names;
            this.get = get;
            this.set = set;
            this.color = color;
            cellHover = new float[names.length];
            stack = switch (preview) {
                case CosmeticsRenderer.PREVIEW_SWORD -> new ItemStack(Items.NETHERITE_SWORD);
                case CosmeticsRenderer.PREVIEW_APPLE -> new ItemStack(Items.GOLDEN_APPLE);
                case TOTEM -> new ItemStack(Items.TOTEM_OF_UNDYING);
                case MACE -> new ItemStack(Items.MACE);
                default -> ItemStack.EMPTY;
            };
        }

        static Cosm empty(String name, int preview) {
            return new Cosm(name, preview, new String[0], () -> 0, ignored -> {}, () -> 0xFFFFFF);
        }
    }

    private record View(Group group, List<Item> items) {}
    private record Pal(int accent, int bright, int dark) {}

    private enum HitKind { FAVORITE, HEADER, MASTER, TOGGLE, SLIDER, MODE, SWATCH, BIND, ACTION, THEME, DRAWER, TEMPLATE, OUTFIT, SHELF, ACCESSORY, MODEL, BACK }

    /** Кликабельная зона последнего кадра: клики проверяются по тому, что реально было нарисовано. */
    private record Hit(HitKind kind, float x, float y, float w, float h, Group group, Item item, int arg,
                       float aux0, float aux1) {
        boolean contains(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
    }

    private float WIN_R = 12f;
    private final MenuAssets assets=new MenuAssets();
    private static final float SIDE_W = MenuLayout.SIDEBAR;
    private static final float HEAD_H = MenuLayout.HEADER;
    private static final float COL_GAP = MenuLayout.GAP;
    private static final float CARD_GAP = MenuLayout.GAP;
    private static final float CARD_HEAD = 24f;
    private static final float CARD_R = 5f;
    private static final float BODY_TOP = 4f;
    private static final float BODY_PAD = 6f;
    private static final float ROW_H = 20f;
    private static final float SLIDER_H = 24f;
    private static final float DRAWER_H = 88f;
    private static final float TILE_GAP = MenuLayout.GAP;

    // Цвета текста (нейтральные, поверх стекла темы)
    private static final int TXT_MAIN = 0xFFF7F7F7;
    private static final int TXT_SUB = 0xFFD2D2D2;
    private static final int TXT_DIM = 0xFFB6B6B6;

    private final List<Group> groups = new ArrayList<>();
    private final List<Cosm> cosmetics = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private boolean recordHits = false;
    private Group curGroup = null;
    private final float[] catHover = new float[Category.values().length];

    private Category selected = lastCategory;
    private Category outgoing = null;
    private float outScroll = 0f, tabAnim = 1f, slideDir = 1f;
    private float pillY = -1f;
    private final int[] totals = new int[Category.values().length];
    private final java.util.EnumMap<Category, List<View>> catalog = new java.util.EnumMap<>(Category.class);

    private Item expanded = null;
    private Item dragSlider = null;
    private Item listenBind = null;
    private int dragPickerPart = 0;
    private float pHue = 0.6f, pSat = 0.8f, pVal = 1f, pAlpha = 1f;

    private String search = "";
    private boolean searchFocus = false;
    private float searchAnim = 0f;

    private Cosm accessory;
    private final ArmorPreview armorPreview = new ArmorPreview();
    private float galleryAnim = 1f;

    private boolean dragCam = false;
    private float camHintAnim = 0f;

    private float openAnim = 0f;
    private boolean closing = false;
    private float scrollY = 0f, targetScrollY = 0f, scrollBarA = 0f, contentH = 0f;
    private long lastNanos = System.nanoTime();

    // Раскладка окна (пересчитывается каждый кадр и перед кликом)
    private float px, py, pw, ph, sideX, sideY, sideH, cx, cw, listY0, viewH;
    private boolean sideLayout;
    // vw/vh — размеры экрана в единицах меню
    private float uiS = 1f, vw = 1f, vh = 1f;

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        buildItems();
        buildCosmetics();
        for (Group g : groups) {
            if (MASTER_GROUPS.contains(g.en) || g.items.size()==1) {
                for (Item it : g.items) {
                    if (it.boolGet != null) { g.master = it; break; }
                }
            }
            for (Item it : g.items) it.rows = rowsOf(it, it == g.master);
            if (g.master != null) g.switchAnim = g.master.boolGet.getAsBoolean() ? 1f : 0f;
        }
        for (Cosm cm : cosmetics) for (Item it : cm.extras) it.rows = rowsOf(it, false);
        for (Category cat : Category.values()) catalog.put(cat, new ArrayList<>());
        for (Group g : groups) {
            catalog.get(g.cat).add(new View(g, g.items));
            totals[g.cat.ordinal()]++;
        }
        for (Category category : Category.values()) {
            if (category != Category.ALL) catalog.get(Category.ALL).addAll(catalog.get(category));
        }
        totals[Category.ALL.ordinal()] = catalog.get(Category.ALL).size();
        totals[Category.COSMETICS.ordinal()] = cosmetics.size();
        for (Group g : groups) {
            g.anim = isOpen(g) ? 1f : 0f;
            if (g.cat == Category.BINDS) continue;
            for (View keys : catalog.get(Category.BINDS)) {
                for (Item bind : keys.items()) {
                    if (bind.kind == Kind.BIND && (bind.en.equals(g.en)
                            || g.en.equals("X-Ray") && bind.en.startsWith("X-Ray (")
                            || g.en.equals("Menu") && bind.en.equals("Open Menu"))) {
                        g.shortcut = bind;
                    }
                }
            }
        }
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

    private int keyIndex;
    private int fxSource;
    private ParticleProfile fx() { return SnowlessClient.CONFIG.particles(fxSource); }

    private void buildParticleEditor(SnowlessConfig c) {
        group("Профиль", "Profile", Category.FX);
        add(Item.expand("Эффект","Source",Category.FX,null,null,
                d->fxSource=Math.floorMod(fxSource+d,ParticleProfile.COUNT),
                ()->ParticleProfile.SOURCES[fxSource],null,null));
        add(Item.expand("Вариант","Variant",Category.FX,null,null,d->{
            switch(fxSource) {
                case 0 -> c.particleStyle=Math.floorMod(c.particleStyle+d,SnowlessConfig.PARTICLE_STYLE_NAMES.length);
                case 1 -> c.trailMode=Math.floorMod(c.trailMode+d,SnowlessConfig.TRAIL_MODE_NAMES.length);
                case 2 -> c.hitEffectStyle=Math.floorMod(c.hitEffectStyle+d,SnowlessConfig.HIT_EFFECT_NAMES.length);
                case 3 -> c.killEffectStyle=Math.floorMod(c.killEffectStyle+d,SnowlessConfig.KILL_EFFECT_STYLE_NAMES.length);
            }
            c.save();
        },()->switch(fxSource) {
            case 0 -> c.getParticleStyleName();
            case 1 -> c.getTrailModeName();
            case 2 -> c.getHitEffectStyleName();
            default -> c.getKillEffectStyleName();
        },null,null).when(()->fxSource<4));
        add(Item.toggle("Свои частицы","Custom particles",Category.FX,()->fx().enabled,v->{
            fx().enabled=v;
            if(v) ParticleProfile.activate(c,fxSource);
            c.save();
        }));
        add(Item.action("Предпросмотр","Preview",Category.FX,()->"Запуск",()->ParticleStudio.preview(fxSource)));
        add(Item.action("Сброс профиля","Reset profile",Category.FX,()->"Сброс",()->{
            c.particleProfiles.remove(ParticleProfile.key(c,fxSource)); c.save();
        }));
        group("Форма и размер","Sprite",Category.FX);
        add(Item.expand("Форма","Shape",Category.FX,null,null,
                d->{fx().shape=Math.floorMod(fx().shape+d,5);c.save();},()->ParticleProfile.SHAPES[fx().shape],null,null));
        add(Item.expand("Текстура","Texture",Category.FX,null,null,d->{
            fx().png=assets.nextSprite(fx().png,d); c.save();
        },()->fx().png.isEmpty()?"Выбрать PNG":fx().png,null,null).when(()->fx().shape==4));
        add(Item.action("Свои PNG","PNG folder",Category.FX,()->"Папка",assets::openParticles));
        add(Item.action("Текстуры","Textures",Category.FX,()->"Обновить",()->{assets.refresh(); ParticleStudio.reload();}));
        add(Item.slider("Размер","Size",Category.FX,()->(fx().size-(0.02f))/0.43f,
                t->fx().size=0.02f+(float)t*0.43f,()->String.format(Locale.US,"%.2f",fx().size)));
        group("Палитра","Palette",Category.FX);
        add(Item.expand("Окраска","Color mode",Category.FX,null,null,
                d->{fx().colorMode=Math.floorMod(fx().colorMode+d,3);c.save();},()->ParticleProfile.COLORS[fx().colorMode],null,null));
        add(Item.expand("Основной","Color 1",Category.FX,null,null,null,null,
                ()->fx().first,v->{fx().first=v;c.save();}).when(()->fx().colorMode>=0));
        add(Item.expand("Второй","Color 2",Category.FX,null,null,null,null,
                ()->fx().second,v->{fx().second=v;c.save();}).when(()->fx().colorMode>=1));
        add(Item.expand("Третий","Color 3",Category.FX,null,null,null,null,
                ()->fx().third,v->{fx().third=v;c.save();}).when(()->fx().colorMode>=2));
        group("Движение","Motion",Category.FX);
        add(Item.expand("Траектория","Motion",Category.FX,null,null,
                d->{fx().motion=Math.floorMod(fx().motion+d,4);c.save();},()->ParticleProfile.MOVES[fx().motion],null,null));
        add(Item.toggle("Столкновения","Collisions",Category.FX,()->fx().collision,v->{fx().collision=v;c.save();}));
        add(Item.slider("Скорость","Speed",Category.FX,()->(fx().speed-(0f))/4f,
                t->fx().speed=0f+(float)t*4f,()->String.format(Locale.US,"%.2f",fx().speed)));
        add(Item.slider("Гравитация","Gravity",Category.FX,()->(fx().gravity-(-4f))/14f,
                t->fx().gravity=-4f+(float)t*14f,()->String.format(Locale.US,"%.2f",fx().gravity)));
        add(Item.slider("Ветер","Wind",Category.FX,()->(fx().wind-(0f))/3f,
                t->fx().wind=0f+(float)t*3f,()->String.format(Locale.US,"%.2f",fx().wind)));
        group("Время жизни","Fade in",Category.FX);
        add(Item.slider("Появление, с","Fade in",Category.FX,()->(fx().fadeIn-(0f))/3f,
                t->fx().fadeIn=0f+(float)t*3f,()->String.format(Locale.US,"%.2f",fx().fadeIn)));
        add(Item.slider("Жизнь, с","Hold",Category.FX,()->(fx().hold-(0.1f))/9.9f,
                t->fx().hold=0.1f+(float)t*9.9f,()->String.format(Locale.US,"%.2f",fx().hold)));
        add(Item.slider("Затухание, с","Fade out",Category.FX,()->(fx().fadeOut-(0f))/4f,
                t->fx().fadeOut=0f+(float)t*4f,()->String.format(Locale.US,"%.2f",fx().fadeOut)));
        group("Свечение","Radius",Category.FX);
        add(Item.slider("Радиус","Radius",Category.FX,()->(fx().glowSize-(1f))/4f,
                t->fx().glowSize=1f+(float)t*4f,()->String.format(Locale.US,"%.2f",fx().glowSize)));
        add(Item.slider("Интенсивность","Intensity",Category.FX,()->(fx().glow-(0f))/1f,
                t->fx().glow=0f+(float)t*1f,()->String.format(Locale.US,"%.2f",fx().glow)));
        add(Item.slider("Пульсация","Pulse",Category.FX,()->(fx().pulse-(0f))/1f,
                t->fx().pulse=0f+(float)t*1f,()->String.format(Locale.US,"%.2f",fx().pulse)));
        group("Бюджет частиц","Limit",Category.FX);
        add(Item.slider("Лимит","Limit",Category.FX,()->(fx().limit-(1f))/159f,
                t->fx().limit=Math.round(1f+(float)t*159f),()->String.format(Locale.US,"%d",fx().limit)));
        add(Item.slider("Дальность","Distance",Category.FX,()->(fx().distance-(3f))/45f,
                t->fx().distance=Math.round(3f+(float)t*45f),()->String.format(Locale.US,"%d",fx().distance)));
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
        add(Item.expand("Акцент и стекло меню", "HUD accent & glass tone", Category.STYLE,
                null, null, null, null,
                () -> c.uiAccentColor, v -> { c.uiAccentColor = v; c.save(); })
                .withSecondColor(() -> c.menuGlassColor, v -> { c.menuGlassColor = v; c.save(); }));
        add(Item.toggle("Звук кликов меню", "Menu Click Sound", Category.STYLE, () -> c.uiClickSounds, v -> { c.uiClickSounds = v; c.save(); }));
        add(Item.toggle("Камера к игроку в меню", "Menu Camera (Face Me)", Category.STYLE, () -> c.menuCamera, v -> { c.menuCamera = v; c.save(); }));

        group("Стекло", "Liquid Glass", Category.STYLE);
        add(Item.slider("Непрозрачность", "Opacity", Category.STYLE, () -> (c.glassOpacity-0.1f)/0.9f,
                t -> c.glassOpacity=0.1f+(float)t*0.9f, () -> Math.round(c.glassOpacity*100)+"%"));
        add(Item.slider("Размытие", "Blur", Category.STYLE, () -> (c.glassBlur-0f)/2f,
                t -> c.glassBlur=0f+(float)t*2f, () -> Math.round(c.glassBlur*100)+"%"));
        add(Item.slider("Преломление", "Refraction", Category.STYLE, () -> (c.glassRefraction-0f)/2f,
                t -> c.glassRefraction=0f+(float)t*2f, () -> Math.round(c.glassRefraction*100)+"%"));
        add(Item.slider("Блики", "Highlights", Category.STYLE, () -> (c.glassLight-0f)/2f,
                t -> c.glassLight=0f+(float)t*2f, () -> Math.round(c.glassLight*100)+"%"));
        add(Item.slider("Скорость перелива", "Shimmer speed", Category.STYLE, () -> (c.glassSweep-0.1f)/2.9f,
                t -> c.glassSweep=0.1f+(float)t*2.9f, () -> Math.round(c.glassSweep*100)+"%"));
        add(Item.slider("Скругление", "Radius", Category.STYLE, () -> (c.menuCornerRadius-1f)/21f,
                t -> c.menuCornerRadius=1f+(float)t*21f, () -> String.format(Locale.US,"%.1f",c.menuCornerRadius)));
        add(Item.slider("Обводка", "Border", Category.STYLE, () -> (c.glassBorder-0f)/3f,
                t -> c.glassBorder=0f+(float)t*3f, () -> String.format(Locale.US,"%.1f",c.glassBorder)));
        add(Item.slider("Тень", "Shadow", Category.STYLE, () -> (c.glassShadow-0f)/2f,
                t -> c.glassShadow=0f+(float)t*2f, () -> Math.round(c.glassShadow*100)+"%"));
        group("Движение", "Motion", Category.STYLE);
        add(Item.slider("Скорость анимаций", "Animation speed", Category.STYLE, () -> (c.menuSpeed-0.25f)/2.25f,
                t -> c.menuSpeed=0.25f+(float)t*2.25f, () -> Math.round(c.menuSpeed*100)+"%"));
        add(Item.expand("Открытие", "Open", Category.STYLE, null,null,
                d -> { c.openStyle=Math.floorMod(c.openStyle+d,3); c.save(); },
                () -> new String[]{"Вверх","Плавно","Сверху"}[Math.floorMod(c.openStyle,3)], null,null));
        add(Item.expand("Закрытие", "Close", Category.STYLE, null,null,
                d -> { c.closeStyle=Math.floorMod(c.closeStyle+d,3); c.save(); },
                () -> new String[]{"Осколки","Плавно","Вниз"}[Math.floorMod(c.closeStyle,3)], null,null));
        group("Градиент стекла", "Glass gradient", Category.STYLE);
        add(Item.toggle("Градиент", "Gradient", Category.STYLE, () -> c.glassGradient,
                v -> { c.glassGradient=v; c.save(); }));
        add(Item.expand("Слева", "Left", Category.STYLE,null,null,null,null,
                () -> c.glassLeft, v -> { c.glassLeft=v; c.save(); }));
        add(Item.expand("Центр", "Center", Category.STYLE,null,null,null,null,
                () -> c.glassCenter, v -> { c.glassCenter=v; c.save(); }));
        add(Item.expand("Справа", "Right", Category.STYLE,null,null,null,null,
                () -> c.glassRight, v -> { c.glassRight=v; c.save(); }));
        add(Item.slider("Средняя точка", "Middle stop", Category.STYLE, () -> (c.glassStop-0.05f)/0.9f,
                t -> c.glassStop=0.05f+(float)t*0.9f, () -> Math.round(c.glassStop*100)+"%"));
        group("Шрифт и фон", "Font and background", Category.STYLE);
        add(Item.expand("Шрифт", "Font", Category.STYLE,null,null,
                d -> { c.menuTypeface=assets.next(true,c.menuTypeface,d); c.save(); },
                () -> assets.label(true,c.menuTypeface),null,null));
        add(Item.expand("Фон", "Background", Category.STYLE,null,null,
                d -> { c.menuBackdrop=assets.next(false,c.menuBackdrop,d); c.save(); },
                () -> assets.label(false,c.menuBackdrop),null,null));
        add(Item.action("Свои файлы", "Custom files", Category.STYLE, () -> "Папка", assets::open));
        add(Item.action("Обновить файлы", "Reload files", Category.STYLE, () -> "Обновить", assets::refresh));

        // ===== HUD =====
        group("Основное", "General", Category.HUD);
        add(Item.toggle("Liquid Glass HUD", "Liquid Glass HUD", Category.HUD,
                () -> c.hudLiquidGlass, v -> { c.hudLiquidGlass=v; c.save(); }));
        add(Item.action("Редактор HUD (перетаскивание)", "HUD Layout Editor", Category.HUD,
                () -> Lang.tr("Открыть", "Open"),
                () -> MinecraftClient.getInstance().setScreen(new HudEditorScreen(this))));
        add(Item.toggle("Игровой HUD и Target HUD", "In-Game HUD & Target HUD", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
        add(Item.slider("Размер интерфейса игры", "In-Game HUD Scale", Category.HUD,
                () -> (c.getHudGlobalScale() - 0.55f) / 0.80f,
                t -> c.hudGlobalScale = 0.55f + (float) t * 0.80f,
                () -> Math.round(c.getHudGlobalScale() * 100f) + "%"));
        add(Item.toggle("Клавиатура", "Keystrokes", Category.HUD,
                () -> c.widgetKeyboard.enabled, v -> { c.widgetKeyboard.enabled = v; c.save(); }));
        add(Item.toggle("Фантомный инвентарь", "Phantom Inventory", Category.HUD,
                () -> c.widgetPhantom.enabled, v -> { c.widgetPhantom.enabled = v; c.save(); }));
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
        group("Подсветка игроков", "Player ESP", Category.COMBAT);
        add(Item.toggle("Контур игроков", "Player outlines", Category.COMBAT,
                () -> c.playerEsp, v -> { c.playerEsp = v; c.save(); }));
        add(Item.slider("Радиус подсветки", "Outline radius", Category.COMBAT,
                () -> (Math.clamp(c.playerEspRadius, 4, 128) - 4) / 124f,
                t -> c.playerEspRadius = 4 + Math.round((float)t * 124),
                () -> c.playerEspRadius + " м"));
        group("Радиус атаки", "Hit Range", Category.COMBAT);
        add(Item.toggle("Круг атаки", "Reach circle", Category.COMBAT,
                () -> c.ftRange, v -> { c.ftRange = v; c.save(); }));
        add(Item.slider("Толщина линии", "Line width", Category.COMBAT,
                () -> (Math.clamp(c.rangeWidth,.5f,3f)-.5f)/2.5f,
                t -> c.rangeWidth=.5f+2.5f*(float)t, () -> Math.round(c.rangeWidth*100)+"%"));
        add(Item.expand("Без цели", "Idle color", Category.COMBAT, null,null,null,null,
                () -> c.rangeIdle, v -> { c.rangeIdle=v; c.save(); }));
        add(Item.expand("Цель рядом", "In range color", Category.COMBAT, null,null,null,null,
                () -> c.rangeReady, v -> { c.rangeReady=v; c.save(); }));
        add(Item.expand("Градиент", "Gradient", Category.COMBAT,
                () -> c.rangeGradient, v -> { c.rangeGradient=v; c.save(); }, null,null,
                () -> c.rangeEnd, v -> { c.rangeEnd=v; c.save(); }));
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
                c::stepHitSound,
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
        group("Ключевые кадры", "Swing keyframes", Category.HANDS);
        add(Item.expand("Редактор удара", "Edit swing", Category.HANDS,
                () -> c.customSwing && c.swingStyle==4,
                v -> { c.customSwing=true; c.swingStyle=v?4:0; c.save(); },
                d -> keyIndex=Math.floorMod(keyIndex+d,5), () -> (keyIndex+1)+" / 5 · "+keyIndex*25+"%",null,null));
        for (int axis=0;axis<6;axis++) {
            int k=axis;
            float limit=k<3?180:.6f;
            String name=(k<3?"Поворот ":"Сдвиг ")+"XYZ".charAt(k%3);
            add(Item.slider(name,(k<3?"Angle ":"Offset ")+"XYZ".charAt(k%3),Category.HANDS,
                    () -> .5f+c.swingKeys[keyIndex][k]/(2*limit),
                    t -> c.swingKeys[keyIndex][k]=(float)(t*2-1)*limit,
                    () -> String.format(Locale.US,"%.2f",c.swingKeys[keyIndex][k])));
        }
        add(Item.action("Обнулить кадр","Clear frame",Category.HANDS,()->"Сброс",
                ()->{ java.util.Arrays.fill(c.swingKeys[keyIndex],0); c.save(); }));
        group("Покачивание", "Sway", Category.HANDS);
        add(Item.toggle("Позиция по предмету", "Per item position", Category.HANDS, () -> c.perItem, v -> { c.perItem=v; c.save(); }));
        add(Item.slider("Амплитуда", "Amplitude", Category.HANDS,
                () -> (c.swayAmplitude-(0f))/2f, t -> c.swayAmplitude=0f+(float)t*2f,
                () -> String.format(Locale.US,"%.2f",c.swayAmplitude)));
        add(Item.slider("Частота", "Frequency", Category.HANDS,
                () -> (c.swayRate-(0.2f))/2.8f, t -> c.swayRate=0.2f+(float)t*2.8f,
                () -> String.format(Locale.US,"%.2f",c.swayRate)));
        add(Item.slider("Сглаживание", "Smoothing", Category.HANDS,
                () -> (c.swaySmooth-(0f))/1f, t -> c.swaySmooth=0f+(float)t*1f,
                () -> String.format(Locale.US,"%.2f",c.swaySmooth)));
        group("Положение рук", "View Model", Category.HANDS);
        add(Item.toggle("ViewModel (Руки)", "ViewModel (Hands)", Category.HANDS,
                () -> c.viewModel, v -> { c.viewModel = v; c.save(); }));
        add(Item.slider("Инерция рук", "Hand Inertia", Category.HANDS,
                () -> c.handInertia / 100.0, t -> c.handInertia = (int)Math.round(t * 100),
                () -> c.handInertia + "%"));
        add(Item.toggle("Тренировка прицела (одиночная)", "Aim practice (singleplayer)", Category.HANDS,
                () -> c.practiceAim, v -> { c.practiceAim = v; c.save(); }));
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
        group("Физика предметов", "Item Physics", Category.WORLD);
        add(Item.toggle("Физика выброшенных предметов", "Dropped items", Category.WORLD,
                () -> c.itemPhysics, v -> { c.itemPhysics = v; c.save(); }));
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
        buildParticleEditor(c);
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
        add(Item.expand("Шейдер неба", "Sky Shader", Category.SKY,
                () -> c.customSky, v -> { c.customSky = v; c.save(); },
                d -> { c.skyMode = Math.floorMod(c.skyMode + d, SnowlessConfig.SKY_MODE_NAMES.length); c.save(); },
                c::getSkyModeName, null, null));
        add(Item.slider("Яркость неба", "Sky Brightness", Category.SKY,
                () -> (c.getSkyBrightness() - 0.20f) / 1.60f,
                t -> c.skyBrightness = 0.20f + (float) t * 1.60f,
                () -> Math.round(c.getSkyBrightness() * 100f) + "%").when(() -> c.customSky));
        add(Item.slider("Движение неба", "Sky Motion", Category.SKY,
                () -> c.getSkyMotion() / 100.0,
                t -> c.skyMotion = (int) Math.round(t * 100),
                () -> c.getSkyMotion() + "%").when(() -> c.customSky));
        add(Item.slider("Облачность", "Cloud Cover", Category.SKY,
                () -> c.skyClouds, t -> c.skyClouds=(float)t,
                () -> Math.round(c.skyClouds*100)+"%").when(() -> c.customSky));
        group("Светила","Celestial bodies",Category.SKY);
        add(Item.toggle("Своя палитра", "Custom palette", Category.SKY, () -> c.celestialColors, v -> { c.celestialColors=v; c.save(); }));
        add(Item.expand("Солнце","Sun",Category.SKY,null,null,null,null,()->c.sunTint,v->{c.sunTint=v;c.celestialColors=true;c.save();}));
        add(Item.expand("Луна","Moon",Category.SKY,null,null,null,null,()->c.moonTint,v->{c.moonTint=v;c.celestialColors=true;c.save();}));
        add(Item.expand("Облака","Clouds",Category.SKY,null,null,null,null,()->c.cloudTint,v->{c.cloudTint=v;c.celestialColors=true;c.save();}));
        add(Item.expand("Горизонт","Horizon",Category.SKY,null,null,null,null,()->c.horizonTint,v->{c.horizonTint=v;c.celestialColors=true;c.save();}));
        add(Item.slider("Размер солнца", "Sun size", Category.SKY,
                () -> (c.sunScale-(0f))/4f, t -> c.sunScale=0f+(float)t*4f,
                () -> String.format(Locale.US,"%.2f",c.sunScale)));
        add(Item.slider("Размер луны", "Moon size", Category.SKY,
                () -> (c.moonScale-(0f))/4f, t -> c.moonScale=0f+(float)t*4f,
                () -> String.format(Locale.US,"%.2f",c.moonScale)));
        add(Item.slider("Размер звёзд", "Star size", Category.SKY,
                () -> (c.starSize-(0.1f))/2.9f, t -> c.starSize=0.1f+(float)t*2.9f,
                () -> String.format(Locale.US,"%.2f",c.starSize)));
        add(Item.slider("Плотность звёзд", "Star density", Category.SKY,
                () -> (c.starDensity-(0f))/4f, t -> c.starDensity=0f+(float)t*4f,
                () -> String.format(Locale.US,"%.2f",c.starDensity)));
        add(Item.slider("Мерцание", "Twinkle", Category.SKY,
                () -> (c.twinkle-(0f))/1f, t -> c.twinkle=0f+(float)t*1f,
                () -> String.format(Locale.US,"%.2f",c.twinkle)));
        add(Item.expand("Панорама 360°","Panorama",Category.SKY,null,null,
                d->{ c.panorama=assets.nextSky(c.panorama,d); c.save(); },
                ()->c.panorama.isEmpty()?"Шейдер":c.panorama,null,null));
        add(Item.action("Папка панорам","Panorama folder",Category.SKY,()->"Открыть",assets::openSky));
        add(Item.action("Обновить панорамы","Refresh skies",Category.SKY,()->"Обновить",()->{assets.refresh(); com.snowless.visual.render.SkyImage.close();}));
        group("Вода", "Water", Category.SKY);
        add(Item.expand("Мягкая вода", "Soft Water", Category.SKY,
                () -> c.softWater, v -> { c.softWater=v; c.save(); },
                d -> { c.waterStyle=Math.floorMod(c.waterStyle+d,SnowlessConfig.WATER_NAMES.length); c.save(); },
                c::getWaterName, null, null));
        add(Item.slider("Прозрачность воды", "Water Transparency", Category.SKY,
                () -> c.waterTransparency, t -> c.waterTransparency=(float)t,
                () -> Math.round(c.waterTransparency*100)+"%").when(() -> c.softWater));
        add(Item.slider("Отражение неба", "Sky Reflection", Category.SKY,
                () -> c.waterReflection, t -> c.waterReflection=(float)t,
                () -> Math.round(c.waterReflection*100)+"%").when(() -> c.softWater));
        add(Item.slider("Скорость волн", "Wave Speed", Category.SKY,
                () -> c.waveSpeed, t -> c.waveSpeed=(float)t,
                () -> Math.round(c.waveSpeed*100)+"%").when(() -> c.softWater));
        add(Item.slider("Сила волн", "Wave Strength", Category.SKY,
                () -> c.waveStrength, t -> c.waveStrength=(float)t,
                () -> Math.round(c.waveStrength*100)+"%").when(() -> c.softWater));
        group("Время и свет", "Time & Light", Category.SKY);
        add(Item.expand("Время суток", "Time of Day", Category.SKY, null, null,
                d -> { c.timeMode = Math.floorMod(c.timeMode + d, SnowlessConfig.TIME_MODE_NAMES.length); c.save(); },
                c::getTimeModeName, null, null));
        add(Item.toggle("Плавный цикл суток", "Day cycle", Category.SKY, () -> c.dayCycle, v -> { c.dayCycle=v; c.save(); }));
        add(Item.slider("Сутки, мин", "Day minutes", Category.SKY,
                () -> (c.dayMinutes-(1f))/59f, t -> c.dayMinutes=1f+(float)t*59f,
                () -> String.format(Locale.US,"%.2f",c.dayMinutes)));
        add(Item.slider("Направление ветра", "Wind direction", Category.SKY,
                () -> (c.windAngle-(0f))/360f, t -> c.windAngle=0f+(float)t*360f,
                () -> String.format(Locale.US,"%.2f",c.windAngle)));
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
        add(Item.slider("Камень", "Stone gloss", Category.SKY,
                () -> (c.stoneGloss-(0f))/1f, t -> c.stoneGloss=0f+(float)t*1f,
                () -> String.format(Locale.US,"%.2f",c.stoneGloss)));
        add(Item.slider("Дерево", "Wood gloss", Category.SKY,
                () -> (c.woodGloss-(0f))/1f, t -> c.woodGloss=0f+(float)t*1f,
                () -> String.format(Locale.US,"%.2f",c.woodGloss)));
        add(Item.slider("Металл", "Metal gloss", Category.SKY,
                () -> (c.metalGloss-(0f))/1f, t -> c.metalGloss=0f+(float)t*1f,
                () -> String.format(Locale.US,"%.2f",c.metalGloss)));
        add(Item.slider("Остальные", "Other gloss", Category.SKY,
                () -> (c.otherGloss-(0f))/1f, t -> c.otherGloss=0f+(float)t*1f,
                () -> String.format(Locale.US,"%.2f",c.otherGloss)));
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
        add(Item.slider("Температура", "Temperature", Category.GRAPHICS,
                () -> (c.temperature-(-1f))/2f, t -> c.temperature=-1f+(float)t*2f,
                () -> String.format(Locale.US,"%.2f",c.temperature)));
        add(Item.slider("Экспозиция EV", "Exposure EV", Category.GRAPHICS,
                () -> (c.exposure-(-2f))/4f, t -> c.exposure=-2f+(float)t*4f,
                () -> String.format(Locale.US,"%.2f",c.exposure)));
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
        add(Item.slider("Размытие поворотов", "Turn Blur", Category.GRAPHICS,
                () -> c.turnBlur / 100.0, t -> c.turnBlur = (int)Math.round(t * 100),
                () -> c.turnBlur + "%"));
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
        add(Item.action("Сохранить свой профиль", "Save custom preset", Category.GRAPHICS,
                c::getOptPresetName, c::saveCustomPerformance));
        add(Item.toggle("Автонастройка эффектов", "Adaptive Effects", Category.GRAPHICS,
                () -> c.autoPerformance, v -> { c.autoPerformance=v; c.save(); }));
        add(Item.toggle("Время кадра", "Frame Times", Category.GRAPHICS,
                () -> c.frameMonitor, v -> { c.frameMonitor=v; c.save(); }));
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
                () -> (1.0 / c.getZoomFovFactor() - 1.0 / .60) / (20.0 - 1.0 / .60),
                t -> c.zoomFovFactor = (float)(1.0 / (1.0 / .60 + t * (20.0 - 1.0 / .60))),
                () -> String.format(Locale.US, "%.1fx", 1.0f / c.getZoomFovFactor())));
        add(Item.toggle("Камера осмотра (V)", "Inspect Camera (V)", Category.UTILITIES, () -> c.inspectCamera, v -> { c.inspectCamera = v; c.save(); }));
        add(Item.slider("Угол выхода (V)", "Start angle (V)", Category.UTILITIES,
                () -> c.inspectAngle / 360f, t -> c.inspectAngle = Math.round(t * 360),
                () -> Math.round(c.inspectAngle) + "°"));
        add(Item.slider("Скорость выхода", "Orbit speed", Category.UTILITIES,
                () -> (c.inspectSpeed - .25f) / 2.75f,
                t -> c.inspectSpeed = (5 + Math.round(t * 55)) / 20f,
                () -> String.format(Locale.US, "%.2fx", c.inspectSpeed)));
        add(Item.slider("Дистанция (V)", "Start distance (V)", Category.UTILITIES,
                () -> (c.getInspectDistance()-1f)/11f, t -> c.inspectDistance = 1f + Math.round(t*44)/4f,
                () -> String.format(Locale.US, "%.2f м", c.getInspectDistance())));
        add(Item.slider("Плавность зума", "Zoom smoothing", Category.UTILITIES,
                () -> (c.zoomSmooth-(0.1f))/2.9f, t -> c.zoomSmooth=0.1f+(float)t*2.9f,
                () -> String.format(Locale.US,"%.2f",c.zoomSmooth)));
        add(Item.slider("Чувствительность зума", "Zoom sensitivity", Category.UTILITIES,
                () -> (c.zoomSensitivity-(0.1f))/1.9f, t -> c.zoomSensitivity=0.1f+(float)t*1.9f,
                () -> String.format(Locale.US,"%.2f",c.zoomSensitivity)));
        add(Item.slider("Наклон в поворотах", "Turn roll", Category.UTILITIES,
                () -> (c.cameraRoll-(0f))/12f, t -> c.cameraRoll=0f+(float)t*12f,
                () -> String.format(Locale.US,"%.2f",c.cameraRoll)));
        add(Item.slider("Инерция камеры", "Camera inertia", Category.UTILITIES,
                () -> (c.cameraLag-(0f))/2f, t -> c.cameraLag=0f+(float)t*2f,
                () -> String.format(Locale.US,"%.2f",c.cameraLag)));
        add(Item.toggle("Раздельный FOV", "Separate FOV", Category.UTILITIES, () -> c.separateFov, v -> { c.separateFov=v; c.save(); }));
        add(Item.slider("FOV руки", "Hand FOV", Category.UTILITIES,
                () -> (c.handFov-(35f))/80f, t -> c.handFov=35f+(float)t*80f,
                () -> String.format(Locale.US,"%.2f",c.handFov)));
        add(Item.slider("FOV мира", "World FOV", Category.UTILITIES,
                () -> (c.worldFov-(35f))/85f, t -> c.worldFov=35f+(float)t*85f,
                () -> String.format(Locale.US,"%.2f",c.worldFov)));
        group("Третье лицо","Third person",Category.UTILITIES);
        add(Item.toggle("Положение камеры", "Camera offset", Category.UTILITIES, () -> c.thirdCustom, v -> { c.thirdCustom=v; c.save(); }));
        add(Item.slider("Дистанция", "Distance", Category.UTILITIES,
                () -> (c.thirdDistance-(1f))/11f, t -> c.thirdDistance=1f+(float)t*11f,
                () -> String.format(Locale.US,"%.2f",c.thirdDistance)));
        add(Item.slider("Плечо", "Shoulder", Category.UTILITIES,
                () -> (c.thirdX-(-3f))/6f, t -> c.thirdX=-3f+(float)t*6f,
                () -> String.format(Locale.US,"%.2f",c.thirdX)));
        add(Item.slider("Высота", "Height", Category.UTILITIES,
                () -> (c.thirdY-(-2f))/5f, t -> c.thirdY=-2f+(float)t*5f,
                () -> String.format(Locale.US,"%.2f",c.thirdY)));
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
        group("События", "Events", Category.FUNTIME);
        add(Item.action("Список анархий", "Event browser", Category.FUNTIME,
                () -> "Open", () -> MinecraftClient.getInstance().setScreen(new EventScreen(this))));
        add(Item.toggle("Метка из чата", "Chat waypoint", Category.FUNTIME,
                () -> c.ftMarker, v -> { c.ftMarker = v; c.save(); }));
        group("Видимость", "Visibility", Category.FUNTIME);
        add(Item.toggle("Антизатемнение", "Anti Darkness", Category.FUNTIME,
                () -> c.antiDarkness, v -> { c.antiDarkness = v; c.save(); }));
        group("Бутылочки опыта", "Fast XP", Category.FUNTIME);
        add(Item.toggle("Бросать под себя", "Fast throw", Category.FUNTIME,
                () -> c.ftXp, v -> { c.ftXp = v; c.save(); }));
        add(Item.toggle("Пополнение из инвентаря", "Refill stack", Category.FUNTIME,
                () -> c.ftRefill, v -> { c.ftRefill = v; c.save(); }));
        group("Проекции", "Placement", Category.FUNTIME);
        add(Item.toggle("Проекции предметов", "Item previews", Category.FUNTIME,
                () -> c.funtimeHelpers, v -> { c.funtimeHelpers = v; c.save(); }));
        add(Item.toggle("Подсказка у прицела", "Placement hint", Category.FUNTIME,
                () -> c.funtimeHints, v -> { c.funtimeHints = v; c.save(); }));
        add(Item.toggle("Сетка блоков", "Block grid", Category.FUNTIME,
                () -> c.funtimeGrid, v -> { c.funtimeGrid = v; c.save(); }));
        add(Item.slider("Наклон вверх / вниз", "Vertical threshold", Category.FUNTIME,
                () -> (c.getFuntimePitch() - 25) / 45.0,
                t -> c.funtimePitch = 25 + (int)Math.round(t * 45),
                () -> c.getFuntimePitch() + "°"));
        group("Автоматизация", "Automation", Category.UTILITIES);
        add(Item.toggle("Авто-тотем", "Auto-Totem", Category.UTILITIES, () -> c.autoTotem, v -> { c.autoTotem = v; c.save(); }));
        add(Item.slider("Порог авто-тотема", "Auto-Totem HP", Category.UTILITIES,
                () -> (c.getAutoTotemHealth() - 2f) / 14f, t -> c.autoTotemHealth = 2f + (float) t * 14f,
                () -> Math.round(c.getAutoTotemHealth()) + " HP"));
        add(Item.toggle("Автобег", "Auto-Sprint", Category.UTILITIES, () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        group("Автозельеварка", "Auto Alchemist", Category.FUNTIME);
        add(Item.action("Сила и скорость", "Potion workshop", Category.FUNTIME,
                () -> com.snowless.visual.util.AutoBrewer.running() ? "Работает" : "Настроить",
                () -> MinecraftClient.getInstance().setScreen(new BrewerScreen(this))));
        group("Автоварден", "Auto Warden", Category.FUNTIME);
        add(Item.action("Маршрут и добыча", "Route and loot", Category.FUNTIME,
                () -> com.snowless.visual.util.AutoWarden.running() ? "Работает" : "Настроить",
                () -> MinecraftClient.getInstance().setScreen(new WardenScreen(this))));

        add(Item.toggle("Зелье стремительности", "Speed potion", Category.FUNTIME,
                () -> c.wardenSpeed, v -> { c.wardenSpeed=v; c.save(); }));
        add(Item.toggle("Рисовать маршрут", "Show route", Category.FUNTIME,
                () -> c.wardenRoute, v -> { c.wardenRoute=v; c.save(); }));
        add(Item.toggle("Чистая видимость при автосборе", "Clear vision during runs", Category.FUNTIME,
                () -> c.wardenClear, v -> { c.wardenClear=v; c.save(); }));
        add(Item.toggle("HUD Автовардена", "Auto Warden HUD", Category.FUNTIME,
                () -> c.widgetWarden.enabled, v -> { c.widgetWarden.enabled=v; c.save(); }));

        // ===== PROGRAMS =====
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
        add(Item.bind("Impact Mode", "Impact Mode", Category.BINDS, () -> c.keyImpact, k -> { c.keyImpact = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Панель Impact", "Impact Panel", Category.BINDS, () -> c.keyCursor, k -> { c.keyCursor = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        add(Item.bind("Crush Aura", "Crush Aura", Category.BINDS, () -> c.keyCrushAura, k -> { c.keyCrushAura = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
    }

    private void wardrobe(Cosm acc) {
        var cfg=SnowlessClient.CONFIG;
        var cat=Category.COSMETICS;
        int slot=acc.preview;
        Supplier<SnowlessConfig.Accessory> a=()->cfg.accessory(slot,acc.get.getAsInt());
        boolean wings=slot==CosmeticsRenderer.PREVIEW_WINGS;
        boolean cloth=wings || slot==CosmeticsRenderer.PREVIEW_CAPE;
        String[] pages={"Посадка","Материал","Файлы","Физика"};
        BooleanSupplier enabled=()->acc.get.getAsInt()>0;
        acc.extras.add(Item.expand("Редактор","Editor",cat,null,null,
                d->acc.page=Math.floorMod(acc.page+d,cloth?4:3),()->pages[acc.page],null,null).when(enabled));
        class Controls {
            void slider(int page,String name,String en,float min,float max,DoubleSupplier g,DoubleConsumer set) {
                acc.extras.add(Item.slider(name,en,cat,()->(g.getAsDouble()-min)/(max-min),
                        v->set.accept(min+v*(max-min)),()->String.format(Locale.ROOT,"%.2f",g.getAsDouble()))
                        .when(()->enabled.getAsBoolean() && acc.page==page && (page!=3 || a.get().model.isEmpty())));
            }
            void zone(String name,int i,IntSupplier get,IntConsumer set) {
                acc.extras.add(Item.expand(name+" / "+i,"Zone "+i,cat,null,null,null,null,
                        ()->get.getAsInt()==0?0xffffffff:get.getAsInt(),v->{set.accept(v);cfg.save();})
                        .when(()->enabled.getAsBoolean() && acc.page==1));
            }
        }
        var ui=new Controls();
        ui.slider(0,"Смещение X","X",-1f,1f,()->a.get().x,v->a.get().x=(float)v);
        ui.slider(0,"Смещение Y","Y",-1f,1f,()->a.get().y,v->a.get().y=(float)v);
        ui.slider(0,"Смещение Z","Z",-1f,1f,()->a.get().z,v->a.get().z=(float)v);
        ui.slider(0,"Масштаб","Scale",0.25f,2.5f,()->a.get().scale,v->a.get().scale=(float)v);
        ui.slider(0,"Наклон X","Pitch",-180f,180f,()->a.get().pitch,v->a.get().pitch=(float)v);
        ui.slider(0,"Поворот Y","Yaw",-180f,180f,()->a.get().yaw,v->a.get().yaw=(float)v);
        ui.slider(0,"Крен Z","Roll",-180f,180f,()->a.get().roll,v->a.get().roll=(float)v);
        ui.slider(3,"Скорость","Speed",0f,3f,()->a.get().speed,v->a.get().speed=(float)v);
        ui.slider(3,"Амплитуда","Amplitude",0f,2f,()->a.get().amplitude,v->a.get().amplitude=(float)v);
        ui.slider(3,"Затухание","Damping",0.35f,2f,()->a.get().damping,v->a.get().damping=(float)v);

        acc.extras.add(Item.expand("Покрытие","Finish",cat,null,null,d->{
            var t=a.get();
            t.material=Math.floorMod(t.material+d,AccessoryStudio.MATERIALS.length);
            cfg.save();
        },()->AccessoryStudio.MATERIALS[a.get().material],null,null).when(()->enabled.getAsBoolean() && acc.page==1));
        ui.slider(1,"Интенсивность","Intensity",0,1,()->a.get().intensity,v->a.get().intensity=(float)v);
        boolean radial=wings || slot==CosmeticsRenderer.PREVIEW_KAGUNE;
        ui.zone(radial?"Основание":"Верх",1,()->a.get().first,v->a.get().first=v);
        ui.zone("Середина",2,()->a.get().second,v->a.get().second=v);
        ui.zone(radial?"Концы":"Низ",3,()->a.get().third,v->a.get().third=v);
        acc.extras.add(Item.action("Цвета зон","Zone colors",cat,()->"Сбросить",()->{
            var t=a.get(); t.first=t.second=t.third=0; cfg.save();
        }).when(()->enabled.getAsBoolean() && acc.page==1));
        for(boolean mesh:new boolean[]{true,false}) {
            acc.extras.add(Item.expand(mesh?"Модель OBJ":"Текстура PNG",mesh?"Model":"Texture",cat,null,null,d->{
                var t=a.get();
                if(mesh) t.model=assets.nextModel(true,t.model,d);
                else t.texture=assets.nextModel(false,t.texture,d);
                cfg.save();
            },()->AccessoryStudio.label(mesh?a.get().model:a.get().texture),null,null)
                    .when(()->enabled.getAsBoolean() && acc.page==2));
        }
        acc.extras.add(Item.action("Папка косметики","Folder",cat,()->"Открыть",assets::openWardrobe)
                .when(()->enabled.getAsBoolean() && acc.page==2));
        acc.extras.add(Item.action("Список файлов","Files",cat,()->"Обновить",()->{assets.refresh();AccessoryStudio.reload();})
                .when(()->enabled.getAsBoolean() && acc.page==2));
        acc.extras.add(Item.action("Статичная OBJ","Static OBJ",cat,()->"К файлам",()->acc.page=2)
                .when(()->enabled.getAsBoolean() && acc.page==3 && !a.get().model.isEmpty()));
        acc.extras.add(Item.action("Настройки модели","Model settings",cat,()->"Сбросить",
                ()->cfg.resetAccessory(slot,acc.get.getAsInt())).when(enabled));
    }

    private void buildCosmetics() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        cosmetics.add(new Cosm(Lang.tr("Меч", "Sword"), CosmeticsRenderer.PREVIEW_SWORD,
                Lang.isEn() ? Lang.SWORD_EN : SnowlessConfig.SWORD_STYLE_NAMES,
                c::getSwordStyle, v -> { c.swordStyle = v; c.save(); }, c::getSwordColor));
        cosmetics.add(new Cosm(Lang.tr("Броня", "Armor"), CosmeticsRenderer.PREVIEW_ARMOR,
                Lang.isEn() ? Lang.ARMOR_EN : SnowlessConfig.ARMOR_STYLE_NAMES,
                c::getArmorStyle, v -> { c.armorStyle = v; c.save(); }, c::getSwordColor));
        cosmetics.add(new Cosm(Lang.tr("Яблоко", "Apple"), CosmeticsRenderer.PREVIEW_APPLE,
                Lang.isEn() ? Lang.APPLE_EN : SnowlessConfig.APPLE_STYLE_NAMES,
                c::getAppleStyle, v -> { c.appleStyle = v; c.save(); }, c::getAppleColor));
        cosmetics.add(Cosm.empty(Lang.tr("Тотем", "Totem"), TOTEM));
        cosmetics.add(Cosm.empty(Lang.tr("Булава", "Mace"), MACE));

        Cosm wings = new Cosm(Lang.tr("Крылья", "Wings"), CosmeticsRenderer.PREVIEW_WINGS, Lang.isEn() ? Lang.WINGS_EN : SnowlessConfig.WINGS_STYLE_NAMES,
                c::getWingsStyle, v -> { c.wingsStyle = v; c.save(); }, c::getWingsColor);
        wings.extras.add(colorItem("Wings Color", () -> c.wingsColor, v -> { c.wingsColor = v; c.save(); }));
        wings.extras.add(wingsScaleSlider(c));
        wardrobe(wings);
        cosmetics.add(wings);

        Cosm hats = new Cosm(Lang.tr("Шляпы", "Hats"), CosmeticsRenderer.PREVIEW_HAT, Lang.isEn() ? Lang.HAT_EN : SnowlessConfig.HAT_STYLE_NAMES,
                c::getHatStyle, v -> { c.hatStyle = v; c.save(); }, c::getHatColor);
        hats.extras.add(colorItem("Hat Color", () -> c.hatColor, v -> { c.hatColor = v; c.save(); }));
        hats.extras.add(hatOpacitySlider(c));
        wardrobe(hats);
        cosmetics.add(hats);

        Cosm capes = new Cosm(Lang.tr("Плащи", "Capes"), CosmeticsRenderer.PREVIEW_CAPE, Lang.isEn() ? Lang.CAPE_EN : SnowlessConfig.CAPE_STYLE_NAMES,
                c::getCapeStyle, v -> { c.capeStyle = v; c.save(); }, c::getCapeColor);
        capes.extras.add(colorItem("Cape Color", () -> c.capeColor, v -> { c.capeColor = v; c.save(); }));
        wardrobe(capes);
        cosmetics.add(capes);

        Cosm kagune = new Cosm(Lang.tr("Кагуне", "Kagune"), CosmeticsRenderer.PREVIEW_KAGUNE, Lang.isEn() ? Lang.KAGUNE_EN : SnowlessConfig.KAGUNE_STYLE_NAMES,
                c::getKaguneStyle, v -> { c.kaguneStyle = v; c.save(); }, c::getKaguneColor);
        kagune.extras.add(colorItem("Kagune Color", () -> c.kaguneColor, v -> { c.kaguneColor = v; c.save(); }));
        wardrobe(kagune);
        cosmetics.add(kagune);

        String[] trailNames = new String[Lang.TRAIL_MODE_EN.length + 1];
        trailNames[0] = Lang.tr("Нет", "None");
        System.arraycopy(Lang.isEn() ? Lang.TRAIL_MODE_EN : SnowlessConfig.TRAIL_MODE_NAMES, 0, trailNames, 1, trailNames.length - 1);
        Cosm trails = new Cosm(Lang.tr("Тропы", "Trails"), TRAILS, trailNames,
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

        String[] partNames = new String[Lang.PARTICLE_STYLE_EN.length + 1];
        partNames[0] = Lang.tr("Нет", "None");
        System.arraycopy(Lang.isEn() ? Lang.PARTICLE_STYLE_EN : SnowlessConfig.PARTICLE_STYLE_NAMES, 0, partNames, 1, partNames.length - 1);
        Cosm particles = new Cosm(Lang.tr("Частицы", "Particles"), PARTICLES, partNames,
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

    private int windowDrag;
    private double gripX,gripY,sliderOrigin,sliderWidth;
    private float scaleX() { return cx+cw-61; }
    private void resizeMenu(double screenX) {
        SnowlessClient.CONFIG.menuSize=(float)Math.clamp((screenX-sliderOrigin)/sliderWidth,0,1);
        expandedMenu=false;
        computeLayout();
    }

    private void computeLayout() {
        MinecraftClient mc = MinecraftClient.getInstance();
        MenuLayout layout = MenuLayout.fit(width, height, mc.getWindow().getScaleFactor(),
                SnowlessClient.CONFIG.menuCamera && SnowlessClient.CONFIG.menuBackdrop.isEmpty() && mc.world != null && mc.player != null);
        var cfg=SnowlessClient.CONFIG;
        float maximum=Math.min(width*.98f/MenuLayout.WIDTH,height*.96f/MenuLayout.HEIGHT);
        float minimum=Math.min(maximum*.86f,layout.scale()*.85f);
        uiS=expandedMenu ? maximum : minimum+(maximum-minimum)*Math.clamp(cfg.menuSize,0f,1f);
        vw=width/uiS;
        vh=height/uiS;
        sideLayout=!expandedMenu && layout.preview();
        float fx=cfg.menuLeft<0 ? (sideLayout?.84f:.5f) : Math.clamp(cfg.menuLeft,0f,1f);
        float density=(float)mc.getWindow().getScaleFactor()*uiS;
        px=sideX=Math.round((vw-MenuLayout.WIDTH)*fx*density)/density;
        py=sideY=Math.round((vh-MenuLayout.HEIGHT)*Math.clamp(cfg.menuTop,0f,1f)*density)/density;
        pw = MenuLayout.WIDTH;
        ph = sideH = MenuLayout.HEIGHT;
        cx = px + SIDE_W + MenuLayout.INSET;
        cw = pw - SIDE_W - MenuLayout.INSET * 2f;
        listY0 = py + HEAD_H + MenuLayout.INSET;
        viewH = ph - HEAD_H - MenuLayout.INSET * 2f;
    }

    private float[] searchRect() {
        return new float[]{cx + cw*.255f, py + 7f, cw*.285f, 18f};
    }

    private boolean favoritesOnly;
    private List<View> favorites;
    private static final String[] TOOLS = {"sparkle","key","palette","camera","window"};

    private List<View> viewsOf(Category cat) {
        if (favoritesOnly && cat == Category.ALL) {
            if (favorites == null) favorites = catalog.get(cat).stream()
                    .filter(v -> SnowlessClient.CONFIG.menuFavorites.contains(v.group().key)).toList();
            return favorites;
        }
        return catalog.get(cat);
    }

    private static boolean isOpen(Group g) {
        return OPEN_CARDS.contains(g.key);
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
        if (!OPEN_CARDS.remove(g.key)) OPEN_CARDS.add(g.key);
        expanded = null;
        dragPickerPart = 0;
        listenBind = null;
        dragSlider = null;
    }

    private void selectCategory(Category cat) {
        if (favoritesOnly) {
            favoritesOnly = false;
            scrollY = targetScrollY = 0;
            hits.clear();
        }
        if (cat == selected && search.isEmpty()) {
            if (cat == Category.COSMETICS && accessory != null) {
                browse(null);
                playClick();
            }
            return;
        }
        accessory = null;
        galleryAnim = 1f;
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
        dragPickerPart = 0;
        dragSlider = null;
        hits.clear();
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
        hits.add(new Hit(kind, x, y1, w, y2 - y1, g, it, arg, aux0, aux1));
    }

    private Hit findHit(double mx, double my) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.contains(mx, my)) return h;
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
        if (closing) return;
        closing = true;
        dragSlider = null; listenBind = null; dragPickerPart = 0; searchFocus = false; dragCam = false;
    }

    private boolean camActive() {
        return InspectCamera.isMenuPreviewActive(MinecraftClient.getInstance());
    }

    private static void scissor(DrawContext ctx, float x1, float y1, float x2, float y2) {
        int sx1 = (int) Math.floor(x1), sy1 = (int) Math.floor(y1);
        int sx2 = (int) Math.ceil(x2), sy2 = (int) Math.ceil(y2);
        ctx.enableScissor(sx1, sy1, Math.max(sx1, sx2), Math.max(sy1, sy2));
    }

    private void text(DrawContext ctx, String s, float x, float y, int color, float scale) {
        GlassUi.drawText(ctx, this.textRenderer, s, x, y, color, scale);
    }

    private void textB(DrawContext ctx, String s, float x, float y, int color, float scale) {
        GlassUi.drawText(ctx, textRenderer, s, x, y, color, scale);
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

    private record FitKey(String s, float scale, int maxW, int fontWidth) {}
    private static final java.util.HashMap<FitKey, String> FIT_CACHE = new java.util.HashMap<>();

    /** Обрезка подписи по ширине; результат кэшируется — раньше подбор шёл посимвольно каждый кадр. */
    private String fit(String s, float scale, float maxW) {
        if (maxW <= 4f) return "";
        if (tw(s, scale) <= maxW) return s;
        FitKey key = new FitKey(s, scale, Math.round(maxW * 4f), Math.round(tw(s, scale) * 4f));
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
        glass.close();
        assets.close();
        super.removed();
    }

    // ===================== Отрисовка =====================

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        computeLayout();
        ctx.getMatrices().push();
        ctx.getMatrices().scale(uiS, uiS, 1f);
        assets.selectFont(SnowlessClient.CONFIG.menuTypeface);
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
        var style=SnowlessClient.CONFIG;
        WIN_R=Math.clamp(style.menuCornerRadius,1f,22f);
        dt *= Math.clamp(style.menuSpeed,.25f,2.5f);
        frameTime += dt;

        if (closing && breakStart != 0) {
            float t = (now - breakStart) * Math.clamp(style.menuSpeed,.25f,2.5f) / 460_000_000f;
            if (t >= 1f) { super.close(); return; }
            if (glass.frozen()) {
                ctx.draw();
                if (!glassPass(0, 0, 1, Math.max(.001f,t), false)) super.close();
                return;
            }
            if (t > .32f) { super.close(); return; }
            openAnim = Math.max(0f, 1f - t / .32f);
        } else if (!closing) {
            openAnim = Math.min(1f, openAnim + dt * 4.1f);
        }
        InspectCamera.setMenuWanted(sideLayout && style.menuBackdrop.isEmpty() && breakStart == 0, (px * .5f) / Math.max(1f, vw));
        boolean camOn = sideLayout && camActive();

        float ease = GlassUi.easeOutCubic(openAnim);
        if (tabAnim < 1f) { tabAnim = Math.min(1f, tabAnim + dt * 6.4f); if (tabAnim >= 1f) outgoing = null; }
        searchAnim = GlassUi.smooth(searchAnim, searchFocus ? 1f : 0f, 15f, dt);

        Pal pal = new Pal(0xECECEC, 0xFFFFFF, 0x858585);
        assets.draw(ctx,style.menuBackdrop,vw,vh,ease);
        if (!style.menuBackdrop.isEmpty()) camOn=false;
        if (camOn) {
            GlassUi.drawRoundedHorizontalGradient(ctx, 0, 0, vw, vh, 0,
                    a(0x13000000,ease), a(0x61000000,ease));
            camHintAnim = GlassUi.smooth(camHintAnim, !dragCam ? 1f : .35f, 4f, dt);
            String hint = "Drag to rotate   /   Scroll to zoom   /   RMB to reset";
            textC(ctx, fit(hint,.56f,px - 16), px*.5f, vh - 17f, a(0xFFEAEAEA, ease*.82f*camHintAnim), .56f);
        } else {
            ctx.fill(0, 0, (int) Math.ceil(vw), (int) Math.ceil(vh), a(0x50000000,ease));
        }

        // Анимации всех строк — даже свёрнутых, чтобы при раскрытии они были в актуальном состоянии
        for (Group g : groups) {
            if (g.master != null) g.switchAnim = approach(g.switchAnim, g.master.boolGet.getAsBoolean() ? 1f : 0f, 16f, dt);
            for (Item it : g.items) tickItem(it, dt);
        }
        if (accessory != null) for (Item it : accessory.extras) tickItem(it, dt);
        hits.clear();

        // Окно поднимается снизу и проявляется
        float travel=closing ? (style.closeStyle==2 ? 18f : 0f)
                : style.openStyle==1 ? 0f : style.openStyle==2 ? -14f : 8f;
        panelOffset = (1f-ease)*travel;
        mouseY -= Math.round(panelOffset);
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0f, panelOffset, 0f);

        drawWindow(ctx, ease, mouseX, mouseY);
        boolean inter = !closing;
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

        ctx.getMatrices().pop();
        if (closing && breakStart == 0) {
            ctx.draw();
            if (style.closeStyle==0) glassPass(0, 0, 1, 0, true);
            breakStart = now;
            InspectCamera.setMenuWanted(false, .5f);
        }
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
        it.shineT = Math.min(1f, it.shineT + dt * 2.1f * SnowlessClient.CONFIG.glassSweep);
        if (it.boolGet != null) it.toggleAnim = approach(it.toggleAnim, it.boolGet.getAsBoolean() ? 1f : 0f, 16f, dt);
        if (it.kind == Kind.SLIDER) {
            float tv = (float) Math.max(0.0, Math.min(1.0, it.slideGet.getAsDouble()));
            it.slideDisp = dragSlider == it ? tv : GlassUi.smooth(it.slideDisp, tv, 22f, dt);
        }
    }

    // ---------- Окно ----------

    private boolean glassPass(float mx, float my, float alpha, float progress, boolean snapshot) {
        int tint = SnowlessClient.CONFIG.menuGlassColor;
        float brightness = ((tint >> 16 & 255) * .21f + (tint >> 8 & 255) * .72f + (tint & 255) * .07f) / 255f;
        return glass.draw(px / vw, (py + panelOffset) / vh, pw / vw, ph / vh, WIN_R / ph,
                (mx - px) / pw, (my - py) / ph, alpha, brightness * .10f, progress, snapshot);
    }

    private void drawWindow(DrawContext ctx, float ease, int mx, int my) {
        var cfg=SnowlessClient.CONFIG;
        if (cfg.glassShadow>0) GlassUi.drawSoftShadow(ctx, px, py + 4f, pw, ph, WIN_R, 17f*cfg.glassShadow, a(0xB0000000,ease*Math.min(1,cfg.glassShadow)));
        GlassUi.drawSoftShadow(ctx, px, py, pw, ph, WIN_R, 7f, a(0x17FFFFFF,ease*cfg.glassLight));
        ctx.draw();
        if (!glassPass(mx,my,ease*cfg.glassOpacity,0,false)) {
            GlassUi.drawRoundedGradient(ctx,px,py,pw,ph,WIN_R,a(0xEE292929,ease*cfg.glassOpacity),a(0xF3090909,ease*cfg.glassOpacity));
        }
        if (cfg.glassBorder>0) GlassUi.drawRoundedOutline(ctx,px,py,pw,ph,WIN_R,cfg.glassBorder,a(0x4AFFFFFF,ease));
        GlassUi.drawTopHighlight(ctx,px,py,pw,WIN_R,a(0x73FFFFFF,ease*cfg.glassLight));
        GlassUi.drawRoundedHorizontalGradient(ctx,px+WIN_R,py+ph-.9f,pw-2*WIN_R,.55f,0f,
                a(0x08FFFFFF,ease),a(0x69FFFFFF,ease));
    }

    private void renderSidebar(DrawContext ctx, int mx, int my, float ease, float dt, Pal pal, boolean inter) {
        float x = sideX + 8f, w = SIDE_W - 16f, h = MenuLayout.NAV_HEIGHT;
        GlassUi.drawRoundedGradient(ctx,sideX+6,sideY+6,SIDE_W-6,sideH-12,8,
                a(0x86090909,ease),a(0x67050505,ease));
        GlassUi.drawRoundedOutline(ctx,sideX+6,sideY+6,SIDE_W-6,sideH-12,8,.55f,a(0x31FFFFFF,ease));
        for(int i=0;i<6;i++) GlassUi.drawCircle(ctx,x+3+i%2*4,sideY+12+i/2*4,1,a(TXT_SUB,ease));
        Icons.glyph(ctx,"snow",x+19,sideY+16,5.5f,a(0xFFFFFFFF,ease),frameTime);
        textB(ctx,"Snowless",x+30,sideY+11.7f,a(TXT_MAIN,ease),.86f);
        sectionLabel(ctx, x, sideY + MenuLayout.navTop(0) - 18, w, Lang.tr("Категории","Categories"), ease);
        sectionLabel(ctx, x, sideY + MenuLayout.navTop(FIRST_CLIENT) - 18, w, Lang.tr("Настройки","Settings"), ease);

        float target = MenuLayout.navTop(selected.ordinal());
        pillY = pillY < 0 ? target : approach(pillY,target,21f,dt);
        if (search.isEmpty()) {
            float y = sideY + pillY;
            float stretch = Math.min(2f, Math.abs(target-pillY)*.08f);
            GlassUi.drawRoundedGradient(ctx,x,y-stretch,w,h+2*stretch,5f,a(0x43FFFFFF,ease),a(0x14FFFFFF,ease));
            GlassUi.drawRoundedOutline(ctx,x,y-stretch,w,h+2*stretch,5f,.5f,a(0x53FFFFFF,ease));
            GlassUi.drawTopHighlight(ctx,x,y-stretch,w,5f,a(0x38FFFFFF,ease));
        }
        for (Category cat : Category.values()) {
            int i = cat.ordinal();
            float y = sideY + MenuLayout.navTop(i), mid = y + h*.5f;
            boolean selectedHere = cat == selected && search.isEmpty();
            boolean hot = inter && isInside(mx,my,x,y,w,h);
            catHover[i] = approach(catHover[i],hot ? 1f : 0f,20f,dt);
            float hover = catHover[i];
            if (!selectedHere && hover > .01f)
                GlassUi.drawRoundedRect(ctx,x,y,w,h,4f,a(0x18FFFFFF,hover*ease));
            int ink = a(GlassUi.lerpColor(0xFFC5C5C5,0xFFFFFFFF,selectedHere ? 1 : hover), ease);
            Icons.glyph(ctx,cat.icon,x+12f,mid,3.35f,ink,frameTime);
            float badge=i==0?22:0;
            text(ctx,fit(cat.title(),.76f,w-badge-22),x+20,mid-3.7f,ink,.76f);
            if (i==0) {
                GlassUi.drawRoundedRect(ctx,x+w-21,mid-4,19,8,4,a(0xEFFFFFFF,ease));
                textC(ctx,Integer.toString(totals[i]),x+w-11,mid-3,a(0xFF171717,ease),.62f);
            }
        }
        float bottom=sideY+sideH-20;
        GlassUi.drawCircle(ctx,x+12,bottom,7,a(0xEEF4F4F4,ease));
        Icons.glyph(ctx,"user",x+12,bottom,4,a(0xFF202020,ease),0);
        textB(ctx,fit(username(),.73f,w-26),x+24,bottom-8,a(TXT_MAIN,ease),.73f);
        text(ctx,"Fabric  1.21.4",x+24,bottom+1,a(TXT_SUB,ease),.62f);
    }

    private void sectionLabel(DrawContext ctx,float x,float y,float w,String title,float alpha) {
        text(ctx,title,x+7,y+6,a(TXT_DIM,alpha),.65f);
    }

    private static boolean expandedMenu;
    private float toolX(int i) { return cx+cw-88-(TOOLS.length-1-i)*23; }

    private void renderHeader(DrawContext ctx, float ease, Pal pal) {
        GlassUi.drawRoundedRect(ctx,cx,py+6,cw,20,6,a(0x69050505,ease));
        GlassUi.drawRoundedOutline(ctx,cx,py+6,cw,20,6,.5f,a(0x43FFFFFF,ease));
        Icons.glyph(ctx,selected.icon,cx+11,py+16,4,a(TXT_MAIN,ease),frameTime);
        String title = !search.isEmpty()?Lang.tr("Поиск","Search"):favoritesOnly?Lang.tr("Избранное","Favorites"):selected.title();
        textB(ctx,title,cx+22,py+12,a(TXT_MAIN,ease),.78f);
        float size=expandedMenu ? 1f:SnowlessClient.CONFIG.menuSize;
        GlassUi.drawRoundedRect(ctx,scaleX(),py+15,54,2,1,a(0x55ffffff,ease));
        GlassUi.drawRoundedRect(ctx,scaleX(),py+15,Math.max(1,54*size),2,1,a(0xbaffffff,ease));
        GlassUi.drawCircle(ctx,scaleX()+54*size,py+16,3.8f,a(0xffffffff,ease));
        float[] s = searchRect();
        float x = s[0], y = s[1], w = s[2], h = s[3];
        GlassUi.drawRoundedGradient(ctx,x,y,w,h,6f,a(0x59000000,ease),a(0x21000000,ease));
        GlassUi.drawRoundedOutline(ctx,x,y,w,h,6f,.55f,a(GlassUi.lerpColor(0x1FFFFFFF,0xAEFFFFFF,searchAnim),ease));
        Icons.glyph(ctx,"search",x+10,y+10,3.75f,a(TXT_SUB,ease),0f);
        boolean empty = search.isEmpty() && !searchFocus;
        boolean cursor = searchFocus && frameTime % 1f < .52f;
        String query = empty ? Lang.tr("Поиск...", "Search...") : search + (cursor ? "|" : "");
        text(ctx,fit(query,.68f,w-25f),x+19,y+6.6f,a(empty ? TXT_DIM : TXT_MAIN,ease),.68f);

        if (empty) text(ctx,"Tab",x+w-19,y+6,a(TXT_DIM,ease),.6f);
        if (client.player!=null && client.getNetworkHandler()!=null) {
            var entry=client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
            if (entry!=null) {
                String ping=entry.getLatency()+" ms";
                text(ctx,ping,toolX(0)-7-tw(ping,.62f),py+13,a(TXT_SUB,ease),.62f);
            }
        }
        for (int i=0;i<TOOLS.length;i++) {
            float left=toolX(i);
            boolean on=switch(i) {
                case 0 -> favoritesOnly;
                case 1 -> selected==Category.BINDS;
                case 2 -> selected==Category.STYLE;
                case 3 -> sideLayout;
                default -> expandedMenu;
            };
            GlassUi.drawRoundedRect(ctx,left,py+8,19,16,5,a(on?0x3DFFFFFF:0x10FFFFFF,ease));
            Icons.glyph(ctx,TOOLS[i],left+9.5f,py+16,3.8f,a(on?TXT_MAIN:TXT_SUB,ease),frameTime);
        }
    }

    private float renderContent(DrawContext ctx, Category cat, boolean searching, float x, float y, float w,
                                int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        if (alpha <= 0.015f) return 0f;
        recordHits = upd;
        float h;
        if (searching) h = renderSearch(ctx, getViews(search), x, y, w, mx, my, inter, alpha, dt, upd, pal);
        else if (cat == Category.TEMPLATES) h = renderTemplates(ctx,x,y,w,mx,my,inter,alpha,dt,upd);
        else if (cat == Category.COSMETICS) h = renderCosmetics(ctx, x, y, w, mx, my, inter, alpha, dt, upd, pal);
        else h = renderCards(ctx, viewsOf(cat), false, x, y, w, mx, my, inter, alpha, dt, upd, pal);
        recordHits = false;
        return h;
    }

    // ---------- Карточки модулей в три колонки ----------

    private float renderCards(DrawContext ctx, List<View> views, boolean searching, float x, float y0, float w,
                              int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        float width = MenuLayout.columnWidth(w);
        if (views.isEmpty()) {
            textC(ctx,Lang.tr("Добавьте карточки в избранное","Mark cards as favorites"),x+w/2,y0+30,a(TXT_SUB,alpha),.8f);
            return 42;
        }
        float[] heights = {0,0,0};
        for (int i=0; i<views.size(); i++) {
            int col = heights[1] < heights[0] ? 1 : 0;
            if (heights[2] < heights[col]) col = 2;
            float left = x + col*(width+COL_GAP);
            float top = y0 + heights[col];
            View view = views.get(i);
            Group g = view.group();
            if (upd) g.anim = approach(g.anim,isOpen(g) ? 1f : 0f,17f,dt);
            float progress = smoothstep(g.anim);
            float body = bodyHeight(view);
            float visible = body*progress;
            float gap = body > 0 ? 2f*progress : 0f;
            heights[col] += CARD_HEAD + gap + visible + CARD_GAP;
            if (!onScreen(top,CARD_HEAD + gap + visible)) continue;
            float appear = upd ? smoothstep(tabAnim*1.6f - Math.min(5,i/3)*.085f) : 1f;
            float al = alpha*appear;
            drawCard(ctx, view, left, top, width, body > 0, progress, searching,
                    mx, my, inter, al, dt, upd, pal);
            float bodyY = top + CARD_HEAD + gap;
            float clipT = Math.max(listY0,bodyY), clipB = Math.min(listY0+viewH,bodyY+visible);
            if (clipB <= clipT || progress < .005f) continue;
            GlassUi.drawRoundedGradient(ctx,left,bodyY,width,visible,Math.min(CARD_R,visible*.5f),
                    a(0x68000000,al*progress),a(0x30000000,al*progress));
            scissor(ctx,left,bodyY,left+width,bodyY+visible);
            try {
                float dim = g.master == null ? 1 : .78f+.22f*g.switchAnim;
                renderRows(ctx,view.items(),left+8,bodyY+BODY_TOP,width-16,mx,my,
                        inter && my>=clipT && my<=clipB,al*progress,dim,dt,upd,pal,clipT,clipB);
            } finally {
                ctx.disableScissor();
            }
        }
        return Math.max(0, Math.max(heights[2],Math.max(heights[0],heights[1]))-CARD_GAP);
    }

    private void drawCard(DrawContext ctx, View v, float x, float y, float w, boolean hasBody, float e,
                          boolean searching, int mx, int my, boolean inter, float alpha, float dt, boolean upd, Pal pal) {
        if (!onScreen(y,CARD_HEAD) || alpha <= .01f) return;
        Group g = v.group();
        boolean hover = inter && isInside(mx,my,x,y,w,CARD_HEAD);
        if (upd) g.hover = approach(g.hover,hover ? 1f : 0f,21f,dt);
        float light = Math.max(g.hover,Math.max(e*.8f,g.switchAnim*.52f));
        GlassUi.drawRoundedGradient(ctx,x,y,w,CARD_HEAD,CARD_R,
                a(GlassUi.lerpColor(0x0CFFFFFF,0x29FFFFFF,light),alpha),a(0x20000000,alpha));
        GlassUi.drawShapeOutline(ctx,x,y,w,CARD_HEAD,CARD_R,0,-1,.55f,
                a(GlassUi.lerpColor(0x23FFFFFF,0x7CFFFFFF,light),alpha),a(0x0AFFFFFF,alpha));
        if (g.hover > .01f) {
            float u = Math.max(0f,Math.min(1f,(mx-x)/w));
            GlassUi.drawTopHighlight(ctx,x+u*(w-52f),y,52f,5f,a(0x5CFFFFFF,alpha*g.hover));
        }
        int ink=a(GlassUi.lerpColor(0xFFBBBBBB,TXT_MAIN,light),alpha);
        Icons.glyph(ctx,g.cat.icon,x+10,y+12,3.8f,ink,frameTime);
        float star=x+w-32;
        boolean pinned=SnowlessClient.CONFIG.menuFavorites.contains(g.key);
        boolean overStar=inter && isInside(mx,my,star-6,y,12,CARD_HEAD);
        Icons.glyph(ctx,"sparkle",star,y+12,3.6f,a(pinned||overStar?TXT_MAIN:TXT_DIM,alpha),frameTime);
        float right=star-7;
        Item item = g.shortcut;
        if (item != null && item.shown()) {
            String key=listenBind==item?"...":SnowlessClient.getKeyDisplayName(item.keyGet.getAsInt());
            float badge=Math.min(36,tw(key,.62f)+9);
            right-=badge;
            GlassUi.drawRoundedRect(ctx,right,y+6.5f,badge,11,3,a(0x22FFFFFF,alpha));
            textC(ctx,fit(key,.62f,badge-4),right+badge/2,y+9,a(TXT_SUB,alpha),.62f);
        }
        textB(ctx,fit(g.title(),.81f,right-x-19),x+17,y+8,ink,.81f);
        if (g.master!=null) drawSwitch(ctx,x+w-23,y+7.5f,g.switchAnim,alpha,pal,g.master.shineT);
        else if (hasBody) drawChevron(ctx,x+w-14,y+12,2.7f,e,a(TXT_SUB,alpha));
        float clipB = listY0 + viewH;
        if (hasBody || g.master != null)
            addHit(HitKind.HEADER,x,y,w,CARD_HEAD,g,g.master,hasBody ? 1 : 0,0,0,listY0,clipB);
        if (g.master != null)
            addHit(HitKind.MASTER,x+w-26,y,26f,CARD_HEAD,g,g.master,0,0,0,listY0,clipB);
        addHit(HitKind.FAVORITE,star-6,y,12,CARD_HEAD,g,null,0,0,0,listY0,clipB);
        if (right < star-7)
            addHit(HitKind.BIND,right,y,star-7-right,CARD_HEAD,g,item,0,0,0,listY0,clipB);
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
        float ty = y + (ROW_H - 6.1f) * 0.5f;
        switch (type) {
            case R_TOGGLE -> {
                addHit(HitKind.TOGGLE, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                int tc = GlassUi.lerpColor(0xFFD9D9D9, 0xFFF7F7F7, it.toggleAnim);
                text(ctx, fit(it.label(), 0.58f, w - 16f), x, ty, a(tc, al), 0.58f);
                drawCheck(ctx, x + w - 9f, y + 5.5f, it.toggleAnim, al, pal, it.shineT);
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
                GlassUi.drawCircle(ctx, kx, ky, 3.2f + 0.5f * hs, a(0xFFF8F8F8, al));
                GlassUi.drawCircle(ctx, kx, ky, 1.1f, a(0xFF0B0B0B, al * (0.35f + 0.65f * hs)));
                text(ctx, vl, x + w - tw(vl, 0.54f), trY - 1.5f, a(0xFFF1F1F1, al), 0.54f);
            }
            case R_HEAD, R_COLOR -> {
                boolean head = type == R_HEAD;
                boolean bool = head && it.boolGet != null;
                if (bool) addHit(HitKind.TOGGLE, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                else if (it.colorGet != null) addHit(HitKind.SWATCH, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                float right = x + w;
                if (bool) {
                    drawCheck(ctx, right - 9f, y + 5.5f, it.toggleAnim, al, pal, it.shineT);
                    right -= 15f;
                }
                float left = it.colorGet != null ? drawSwatches(ctx, it, right, y, al, pal, clipT, clipB) : right;
                String lbl = head ? it.label() : (it.color2Get != null ? Lang.tr("Цвета", "Colors") : Lang.tr("Цвет", "Color"));
                int tc = bool ? GlassUi.lerpColor(0xFFD9D9D9, 0xFFF7F7F7, it.toggleAnim) : (head ? TXT_MAIN : TXT_SUB);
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
                int chL = a(hovZ && hovL ? 0xFFFFFFFF : GlassUi.lerpColor(0xFFB9B9B9, 0xFFB0B0B0, hz), al);
                int chR = a(hovZ && !hovL ? 0xFFFFFFFF : GlassUi.lerpColor(0xFFB9B9B9, 0xFFB0B0B0, hz), al);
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
                float kw = Math.max(24f, tw(kl, 0.54f) + 10f), kx = x + w - kw, ky = y + 4f, kh = 12f;
                text(ctx, fit(it.label(), 0.58f, w - kw - 6f), x, ty, a(TXT_MAIN, al), 0.58f);
                float hk = it.hoverAnim, pk = it.pressAnim;
                ky += pk * 0.6f;
                if (lis) {
                    // Ждём клавишу: белый кейкап мягко пульсирует свечением
                    float pulse = 0.5f + 0.5f * (float) Math.sin(frameTime * 6.0);
                    GlassUi.drawSoftShadow(ctx, kx, ky, kw, kh, 3f, 5f, a(0x50FFFFFF, al * (0.5f + 0.5f * pulse)));
                    GlassUi.drawShape(ctx, kx, ky, kw, kh, 3f, 0f, -1, a(0xFFF4F4F4, al), a(0xFFD8D8D8, al));
                } else {
                    // Кейкап: светлая кромка сверху, тёмная «толщина» снизу
                    GlassUi.drawRoundedRect(ctx, kx, ky + 1f, kw, kh, 3f, a(0x80000000, al));
                    GlassUi.drawShape(ctx, kx, ky, kw, kh, 3f, 0f, -1,
                            a(GlassUi.lerpColor(0xFF1E1E1E, 0xFF2A2A2A, hk), al), a(GlassUi.lerpColor(0xFF121212, 0xFF181818, hk), al));
                    GlassUi.drawShapeOutline(ctx, kx, ky, kw, kh, 3f, 0f, -1, 0.6f,
                            a(GlassUi.lerpColor(0x30FFFFFF, 0x60FFFFFF, hk), al), a(0x0AFFFFFF, al));
                }
                GlassUi.drawShape(ctx, kx, ky, kw, kh * 0.5f, 3f, 0f, -1, a(lis ? 0x70FFFFFF : 0x1CFFFFFF, al), 0x00FFFFFF);
                GlassUi.drawShine(ctx, kx, ky, kw, kh, it.shineT, 0xFFFFFF, al * (lis ? 1f : 0.55f));
                textC(ctx, kl, kx + kw * 0.5f, ky + 3.1f, a(lis ? 0xFF0B0B0B : GlassUi.lerpColor(0xFFC8C8C8, 0xFFFFFFFF, hk), al), 0.54f);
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
                int bt = GlassUi.lerpColor(0xFFE6E6E6, 0xFFFFFFFF, hb), bb = GlassUi.lerpColor(0xFFCFCFCF, 0xFFE4E4E4, hb);
                bt = GlassUi.lerpColor(bt, 0xFFBDBDBD, pb * 0.6f);
                GlassUi.drawShape(ctx, bx, by, bw, bh, 3f, 3f, 1, a(bt, al), a(bb, al));
                GlassUi.drawShape(ctx, bx, by, bw, bh * 0.5f, 3f, 0f, -1, a(0x32FFFFFF, al), a(0x14FFFFFF, al));
                GlassUi.drawShape(ctx, bx, by + bh - 1f, bw, 1f, 0f, 0f, -1, a(0x22000000, al), a(0x22000000, al));
                GlassUi.drawShine(ctx, bx, by, bw, bh, it.shineT, 0xFFFFFF, al * 0.25f);
                textC(ctx, bl, bx + bw * 0.5f, by + 3.1f, a(0xFF0B0B0B, al), 0.54f);
            }
            case R_THEME -> {
                addHit(HitKind.THEME, x - 4f, y, w + 8f, ROW_H, null, it, 0, 0f, 0f, clipT, clipB);
                int idx = it.themeIdx.getAsInt();
                boolean act = SnowlessClient.CONFIG.lastTheme == idx;
                if (act) {
                    GlassUi.drawRoundedRect(ctx, x - 4f, y + 0.5f, w + 8f, ROW_H - 1f, 4f, a(0x34000000 | pal.accent(), al));
                    GlassUi.drawRoundedOutline(ctx, x - 4f, y + 0.5f, w + 8f, ROW_H - 1f, 4f, 0.6f, a(0x90000000 | pal.bright(), al));
                }
                text(ctx, fit(it.label(), 0.58f, w - 34f), x, ty, a(act ? 0xFFFFFFFF : 0xFFC8C8C8, al), 0.58f);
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
                    a(0xFFF2F2F2, al * anim), a(0xFFDCDCDC, al * anim));
            GlassUi.drawRoundedGradient(ctx, x + o, y + o, cs, cs * 0.5f, r * k, a(0x32FFFFFF, al * anim), a(0x10FFFFFF, al * anim));
            Icons.glyph(ctx, "check", x + s * 0.5f, y + s * 0.5f, 2.6f, a(0xFF0B0B0B, al * anim), 0f);
        }
        GlassUi.drawShine(ctx, x, y, s, s, shine, 0xFFFFFF, al * 0.22f);
    }

    private void drawSwitch(DrawContext ctx, float x, float y, float anim, float al, Pal pal, float shine) {
        float w = 17f, h = 9f, r = 4.5f;
        if (anim > 0.02f) GlassUi.drawSoftShadow(ctx, x, y, w, h, r, 5f, a(0x24000000 | pal.accent(), al * anim));
        int trT = GlassUi.lerpColor(0x99151515, 0xFF000000 | pal.accent(), anim);
        int trB = GlassUi.lerpColor(0xC00B0B0B, 0xFF000000 | pal.dark(), anim);
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, r, a(trT, al), a(trB, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, r, 0.6f, a(GlassUi.lerpColor(0x30FFFFFF, 0x00FFFFFF, anim), al));
        GlassUi.drawRoundedGradient(ctx, x, y, w, h * 0.5f, r, a(GlassUi.lerpColor(0x14FFFFFF, 0x49FFFFFF, anim), al), 0x00FFFFFF);
        GlassUi.drawShine(ctx, x, y, w, h, shine, 0xFFFFFF, al * 0.22f);
        // Ручка с лёгким пружинящим перелётом
        float t1 = anim - 1f, bk = 1f + 2.2f * t1 * t1 * t1 + 1.2f * t1 * t1;
        float kx = x + r + (w - 2f * r) * Math.max(-0.05f, Math.min(1.08f, bk)), ky = y + h * 0.5f;
        GlassUi.drawCircle(ctx, kx, ky + 0.5f, 3.7f, a(0x50000000, al));
        GlassUi.drawCircle(ctx, kx, ky, 3.3f, a(GlassUi.lerpColor(0xFFD8D8D8, 0xFF141414, anim), al));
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
        text(ctx, fit(hex, 0.50f, iw - 62f), ix + 10.5f, footY + 3.4f, a(0xFFE0E0E0, al), 0.50f);
        float right = ix + iw;
        drawMiniPill(ctx, right - 51f, footY, 24f, 11f, "Copy", al);
        drawMiniPill(ctx, right - 25f, footY, 25f, 11f, "Paste", al);
    }

    private void drawMiniPill(DrawContext ctx, float x, float y, float w, float h, String lbl, float al) {
        GlassUi.drawRoundedRect(ctx, x, y, w, h, 4f, a(0x40000000, al));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 4f, 0.6f, a(0x26FFFFFF, al));
        textC(ctx, lbl, x + w * 0.5f, y + 3.2f, a(0xFFE6E6E6, al), 0.50f);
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

    // ---------- Cosmetics: equipment shelf, then the selected accessory's models ----------

    private int shelf;
    private static final int[][] SHELVES={{0,1,2,3,4},{5,6,7,8},{9,10}};
    private record TemplateCard(SnowlessConfig.Template preset, String ru, String en, String detail,
                                String detailEn, ItemStack icon, int tint) {}
    private final TemplateCard[] templates={
        new TemplateCard(SnowlessConfig.Template.PVP,"PVP","PVP","Боевой HUD · минимум эффектов",
                "Combat HUD · minimal effects",new ItemStack(Items.DIAMOND_SWORD),0xFF72D7EA),
        new TemplateCard(SnowlessConfig.Template.FUNTIME,"FunTime","FunTime","Метки · проекции · Альпы",
                "Waypoints · previews · Alps",new ItemStack(Items.ENDER_PEARL),0xFF71E1C0),
        new TemplateCard(SnowlessConfig.Template.VANILLA,"Ванилла","Vanilla","Обычное небо и интерфейс",
                "Default sky and HUD",new ItemStack(Items.GRASS_BLOCK),0xFFBAD780),
        new TemplateCard(SnowlessConfig.Template.GRAPHICS,"Графика","Graphics","Закат · вода · отражения",
                "Dusk · water · reflections",new ItemStack(Items.AMETHYST_CLUSTER),0xFFCAA0FF)
    };
    private final ItemStack talisman=new ItemStack(Items.TOTEM_OF_UNDYING);
    private final float[] templateHover=new float[templates.length];

    private float renderTemplates(DrawContext ctx,float x,float y,float w,int mx,int my,
                                  boolean inter,float alpha,float dt,boolean upd) {
        var current=SnowlessClient.CONFIG.template();
        float gap=6f, width=(w-gap)*.5f, height=(viewH-30-gap)*.5f;
        for(int i=0;i<templates.length;i++) {
            var card=templates[i];
            float left=x+(i%2)*(width+gap), top=y+(i/2)*(height+gap);
            float mid=left+width*.5f;
            boolean selected=current==card.preset();
            boolean hot=inter && isInside(mx,my,left,top,width,height);
            if(upd) templateHover[i]=approach(templateHover[i],hot?1f:0f,17f,dt);
            float hover=templateHover[i];
            surface(ctx,left,top,width,height,selected,hover,alpha);
            GlassUi.drawRoundedGradient(ctx,left+1,top+1,width-2,height-2,6,
                    a(card.tint(),alpha*(.08f+.09f*hover+(selected?.09f:0))),0);
            if(selected) {
                GlassUi.drawShapeOutline(ctx,left,top,width,height,7,0,-1,.9f,
                        a(card.tint(),alpha),a(card.tint(),alpha*.38f));
                GlassUi.drawCircle(ctx,left+width-12,top+12,4,a(card.tint(),alpha));
                GlassUi.drawCircle(ctx,left+width-12,top+12,2,a(0xFF17191F,alpha));
            }
            if(alpha>.08f) {
                float cy=top+32-hover*2, size=(39+hover*3)*Math.min(1,alpha*1.6f);
                if(card.preset()==SnowlessConfig.Template.PVP) {
                    // The sword sprite already points up-right. Tilt the charm across its blade.
                    drawVanillaItem(ctx,card.icon(),mid,cy,size+5);
                    var matrices=ctx.getMatrices();
                    matrices.push();
                    try {
                        matrices.translate(mid,cy,0);
                        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-43));
                        drawVanillaItem(ctx,talisman,0,0,size*.76f);
                    } finally { matrices.pop(); }
                } else drawVanillaItem(ctx,card.icon(),mid,cy,size);
            }
            String name=Lang.tr(card.ru(),card.en());
            float pixels=(float)MinecraftClient.getInstance().getWindow().getScaleFactor()*uiS;
            float k=Math.max(1,Math.round(pixels*1.22f))/pixels;
            var matrices=ctx.getMatrices();
            matrices.push();
            try {
                matrices.translate(Math.round(mid*pixels)/pixels,Math.round((top+61)*pixels)/pixels,0);
                matrices.scale(k,k,1);
                ctx.drawText(textRenderer,name,-textRenderer.getWidth(name)/2,0,a(TXT_MAIN,alpha),true);
            } finally { matrices.pop(); }
            textC(ctx,fit(Lang.tr(card.detail(),card.detailEn()),.71f,width-16),mid,top+82,a(TXT_SUB,alpha),.71f);
            galleryHit(HitKind.TEMPLATE,i,left,top,width,height);
        }
        float bottom=y+viewH-24;
        boolean hot=inter && isInside(mx,my,x,bottom,w,23);
        surface(ctx,x,bottom,w,23,false,hot && current!=null?1:0,alpha);
        String action=current==null ? Lang.tr("Выбери конфиг для применения","Choose a preset to apply")
                : Lang.tr("Вернуть мои настройки","Restore my settings");
        textC(ctx,action,x+w*.5f,bottom+8,a(current==null?TXT_SUB:TXT_MAIN,alpha),.72f);
        if(current!=null) galleryHit(HitKind.TEMPLATE,-1,x,bottom,w,23);
        return viewH;
    }

    private static final String[] SHELF_ICONS={"swords","plume","prism"};
    private static final String[] SHELF_RU={"Снаряжение","Облик","Эффекты"};
    private static final String[] SHELF_EN={"Equipment","Appearance","Effects"};

    private void browse(Cosm next) {
        if (accessory != null) for (Item it : accessory.extras) it.drawerAnim = 0;
        accessory = next;
        galleryAnim = 0f;
        expanded = dragSlider = listenBind = null;
        dragPickerPart = 0;
        scrollY = targetScrollY = contentH = 0f;
        hits.clear();
    }

    private float renderCosmetics(DrawContext ctx, float x, float y0, float w, int mx, int my, boolean inter,
                                  float alpha, float dt, boolean upd, Pal pal) {
        if (upd) galleryAnim = Math.min(1f, galleryAnim + dt * 6f);
        float e = GlassUi.easeOutCubic(galleryAnim);
        float y = y0 + (1f-e)*6f;
        float al = alpha*e;
        if (accessory == null) {
            float tab=(w-2*TILE_GAP)/3;
            for (int k=0;k<3;k++) {
                float left=x+k*(tab+TILE_GAP);
                boolean hot=inter && isInside(mx,my,left,y,tab,23);
                surface(ctx,left,y,tab,23,shelf==k,hot?1:0,al);
                int ink=a(shelf==k ? TXT_MAIN : TXT_SUB,al);
                Icons.glyph(ctx,SHELF_ICONS[k],left+11,y+11.5f,5.2f,ink,frameTime);
                text(ctx,fit(Lang.tr(SHELF_RU[k],SHELF_EN[k]),.66f,tab-25),left+21,y+8,ink,.66f);
                galleryHit(HitKind.SHELF,k,left,y,tab,23);
            }
            int columns=shelf==0 ? 3 : 2;
            float width=(w-(columns-1)*TILE_GAP)/columns;
            float height=82;
            int pos=0;
            for (int i:SHELVES[shelf]) {
                Cosm c=cosmetics.get(i);
                if (c.names.length==0) continue;
                float left=x+pos%columns*(width+TILE_GAP);
                float top=y+32+pos/columns*(height+TILE_GAP);
                pos++;
                if (!onScreen(top,height)) continue;
                boolean hot=inter && isInside(mx,my,left,top,width,height);
                int active=c.get.getAsInt();
                int sample=Math.floorMod(active==0 && c.names.length>1 ? 1 : active,c.names.length);
                tile(ctx,c,sample,true,left,top,width,height,active>0,hot,al,dt);
                text(ctx,Integer.toString(c.names.length),left+6,top+6,a(TXT_SUB,al),.52f);
                galleryHit(HitKind.ACCESSORY,i,left,top,width,height);
            }
            float bottom=32+((pos+columns-1)/columns)*(height+TILE_GAP);
            var cfg=SnowlessClient.CONFIG;
            if(!cfg.onServer()) return bottom;
            boolean saved=cfg.hasOutfit();
            float bw=saved?(w-TILE_GAP)/2:w;
            for(int i=0;i<(saved?2:1);i++) {
                float left=x+i*(bw+TILE_GAP), top=y+bottom;
                boolean hot=inter && isInside(mx,my,left,top,bw,23);
                surface(ctx,left,top,bw,23,i==0,hot?1:0,al);
                String title=i==1?Lang.tr("Удалить привязку","Unlink server"):
                        saved?Lang.tr("Обновить комплект","Update outfit"):Lang.tr("Сохранить для сервера","Save for server");
                text(ctx,fit(title,.66f,bw-16),left+8,top+8,a(TXT_MAIN,al),.66f);
                galleryHit(HitKind.OUTFIT,i,left,top,bw,23);
            }
            return bottom+28;
        }

        Cosm c = accessory;
        float offset = upd ? scrollY : 0f;
        y += offset; // Keep the back button above the scrolling gallery.
        boolean backHot = inter && isInside(mx,my,x,y,54,20);
        surface(ctx,x,y,54,20,false,backHot ? 1f : 0f,al);
        Icons.glyph(ctx,"chev-l",x+9,y+10,3f,a(TXT_MAIN,al),0);
        text(ctx,Lang.tr("Назад","Back"),x+17,y+6.6f,a(TXT_MAIN,al),.65f);
        galleryHit(HitKind.BACK,0,x,y,54,20);
        textBC(ctx,c.title,x+w*.5f,y+5.7f,a(TXT_MAIN,al),.82f);
        int n = c.names.length;
        String total = Integer.toString(n);
        text(ctx,total,x+w-3-tw(total,.64f),y+7,a(TXT_SUB,al),.64f);
        if (n == 0) {
            drawVanillaItem(ctx,c.stack,x+w*.5f,y+105,48);
            textBC(ctx,Lang.tr("Пока нет моделей","No models yet"),x+w*.5f,y+146,a(TXT_MAIN,al),.74f);
            return 180;
        }

        int active = Math.floorMod(c.get.getAsInt(),n);
        float clipTop = y+26, clipBottom = listY0 + viewH;
        float gridY = clipTop-offset;
        float width = (w-TILE_GAP*2)/3;
        float height = n > 6 ? 49f : 61f;
        float end = gridY + ((n+2)/3)*(height+TILE_GAP)-TILE_GAP;
        boolean inGrid = inter && my >= clipTop && my < clipBottom;
        scissor(ctx,x,clipTop,x+w,clipBottom);
        try {
            for (int i=0; i<n; i++) {
                float left = x+i%3*(width+TILE_GAP), top = gridY+i/3*(height+TILE_GAP);
                if (top+height <= clipTop || top >= clipBottom) continue;
                boolean hover = inGrid && isInside(mx,my,left,top,width,height);
                tile(ctx,c,i,false,left,top,width,height,i==active,hover,al,dt);
                addHit(HitKind.MODEL,left,top,width,height,null,null,i,0,0,clipTop,clipBottom);
            }
            if (!c.extras.isEmpty()) {
                float rh = rowsHeight(c.extras);
                end += 6;
                if (end < clipBottom && end+rh+8 > clipTop) {
                    GlassUi.drawRoundedGradient(ctx,x,end,w,rh+8,CARD_R,a(0x39000000,al),a(0x16000000,al));
                    renderRows(ctx,c.extras,x+8,end+4,w-16,mx,my,inGrid,al,1f,dt,upd,pal,clipTop,clipBottom);
                }
                end += rh+8;
            }
        } finally {
            ctx.disableScissor();
        }
        return end-y+offset;
    }

    private void galleryHit(HitKind kind, int index, float x, float y, float w, float h) {
        addHit(kind,x,y,w,h,null,null,index,0,0,listY0,listY0+viewH);
    }

    private static void surface(DrawContext ctx, float x, float y, float w, float h,
                                boolean selected, float hover, float al) {
        float r = h <= 20 ? 5 : 7;
        float power = selected ? 1f : hover*.65f;
        GlassUi.drawRoundedGradient(ctx,x,y,w,h,r,
                a(GlassUi.lerpColor(0x18FFFFFF,0x55FFFFFF,power),al),
                a(GlassUi.lerpColor(0x2C000000,0x11FFFFFF,power),al));
        GlassUi.drawShapeOutline(ctx,x,y,w,h,r,0,-1,selected ? .9f : .55f,
                a(GlassUi.lerpColor(0x44FFFFFF,0xDCFFFFFF,power),al),
                a(GlassUi.lerpColor(0x11FFFFFF,0x80FFFFFF,power),al));
        if (power > .01f) GlassUi.drawTopHighlight(ctx,x,y,w,r,a(0x98FFFFFF,al*power));
    }

    private void tile(DrawContext ctx, Cosm c, int i, boolean category, float x, float y, float w, float h,
                      boolean selected, boolean hot, float al, float dt) {
        float hv = approach(category ? c.hover : c.cellHover[i],hot ? 1 : 0,17,dt);
        if (category) c.hover = hv; else c.cellHover[i] = hv;
        surface(ctx,x,y,w,h,selected,hv,al);
        float cx = x+w*.5f, cy = y+(h-13)*.5f + 1 - hv;
        float size = Math.min(w-6,h-14)*(.91f+.08f*hv);
        if (al > .35f) {
            scissor(ctx,x+1,y+1,x+w-1,y+h-13);
            try {
                preview(ctx,c,i,cx,cy,size,al,hv);
            } finally {
                ctx.disableScissor();
            }
        }
        String label = category ? c.title : c.names[i];
        textC(ctx,fit(label,.62f,w-8),cx,y+h-10.5f,a(selected || hot ? TXT_MAIN : TXT_SUB,al),.62f);
        if (selected) {
            GlassUi.drawCircle(ctx,x+w-8,y+8,4.4f,a(0xFFFFFFFF,al));
            Icons.glyph(ctx,"check",x+w-8,y+8,2.4f,a(0xFF101010,al),0f);
        }
    }

    private void preview(DrawContext ctx, Cosm c, int i, float x, float y, float size, float al, float hover) {
        float yaw = 17f + hover * 22f * (float)Math.sin(frameTime*2.2f);
        switch (c.preview) {
            case TOTEM, MACE -> drawVanillaItem(ctx,c.stack,x,y,size*.76f);
            case CosmeticsRenderer.PREVIEW_SWORD -> {
                int saved = com.snowless.visual.util.SwordSkins.forcedStyle;
                com.snowless.visual.util.SwordSkins.forcedStyle = i;
                try {
                    drawVanillaItem(ctx,c.stack,x,y,size*.82f);
                } finally {
                    com.snowless.visual.util.SwordSkins.forcedStyle = saved;
                }
            }
            case CosmeticsRenderer.PREVIEW_APPLE -> {
                int saved = com.snowless.visual.util.AppleSkins.forcedStyle;
                com.snowless.visual.util.AppleSkins.forcedStyle = i;
                try {
                    drawVanillaItem(ctx,c.stack,x,y,size*.78f);
                } finally {
                    com.snowless.visual.util.AppleSkins.forcedStyle = saved;
                }
            }
            case CosmeticsRenderer.PREVIEW_ARMOR -> {
                ctx.draw();
                armorPreview.draw(ctx,i,"diamond",x-size*.31f,y,size,yaw);
                armorPreview.draw(ctx,i,"netherite",x+size*.31f,y,size,-yaw);
                ctx.draw();
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT);
            }
            case TRAILS, PARTICLES -> {
                if (i==0) return;
                int color = 0xFF000000 | c.color.getAsInt();
                int light = 0xFF000000 | GlassUi.brighten(color & 0xFFFFFF,.45f);
                if (c.preview==TRAILS) {
                    int shape = Math.floorMod(SnowlessClient.CONFIG.trailParticleShape,3);
                    Icons.trailPreview(ctx,i-1,shape,x,y,size*.48f,color,light,frameTime,al);
                } else {
                    Icons.particlePreview(ctx,i-1,x,y,size*.48f,color,light,frameTime,al);
                }
            }
            default -> draw3D(ctx,c.preview,i,x,y,size,yaw);
        }
    }

    private void draw3D(DrawContext ctx, int slot, int style, float x, float y, float size, float yaw) {
        ctx.draw();
        MatrixStack ms = ctx.getMatrices();
        ms.push();
        try {
            ms.translate(x, y, 120f);
            float s = size * 0.5f;
            ms.scale(s, -s, s);
            ms.multiply(RotationAxis.POSITIVE_X.rotationDegrees(10f));
            CosmeticsRenderer.renderGuiPreview(ms, slot, style, yaw);
        } finally {
            ms.pop();
        }
        // Глубина превью не должна мешать остальному интерфейсу
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private void drawVanillaItem(DrawContext ctx, ItemStack stack, float x, float y, float size) {
        float k = size / 16f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x - 8f * k, y - 8f * k, 0f);
        ctx.getMatrices().scale(k, k, 1f);
        try {
            ctx.drawItem(stack, 0, 0);
        } finally {
            ctx.getMatrices().pop();
        }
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
        mx /= uiS; my = my / uiS - panelOffset;
        if (closing) return true;
        computeLayout();
        if (!isInside(mx, my, px, py, pw, ph)) {
            if (camActive()) InspectCamera.addMenuZoom((float) (-v * 0.3));
            return true;
        }
        targetScrollY -= (float) (v * 26.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        mx /= uiS; my = my / uiS - panelOffset;
        if (closing || (button != 0 && button != 1)) return true;
        computeLayout();

        if (isInside(mx,my,px+5,py+5,SIDE_W-6,20) || isInside(mx,my,scaleX()-5,py+6,64,20)) {
            var cfg=SnowlessClient.CONFIG;
            if (button==1) {
                cfg.menuLeft=-1; cfg.menuTop=.5f; cfg.menuSize=.65f; expandedMenu=false; cfg.save();
            } else if (mx<px+SIDE_W) {
                windowDrag=1; gripX=mx-px; gripY=my-py;
            } else {
                windowDrag=2; sliderOrigin=scaleX()*uiS; sliderWidth=54*uiS;
                resizeMenu(mx*uiS);
            }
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

        if (button==0) for (int i=0;i<TOOLS.length;i++) {
            if (!isInside(mx,my,toolX(i),py+8,19,16)) continue;
            listenBind=null;
            switch(i) {
                case 0 -> {
                    boolean show=!favoritesOnly;
                    selectCategory(Category.ALL);
                    favoritesOnly=show;
                    scrollY=targetScrollY=0;
                }
                case 1 -> selectCategory(Category.BINDS);
                case 2 -> selectCategory(Category.STYLE);
                case 3 -> {
                    var cfg=SnowlessClient.CONFIG;
                    cfg.menuCamera=expandedMenu || !cfg.menuCamera;
                    expandedMenu=false;
                    cfg.save();
                }
                case 4 -> expandedMenu=!expandedMenu;
            }
            hits.clear();
            return true;
        }

        Category[] cats = Category.values();
        float navX = sideX + 8f, navW = SIDE_W - 16f;
        if (button == 0) {
            for (int i = 0; i < cats.length; i++) {
                if (isInside(mx, my, navX, sideY + MenuLayout.navTop(i), navW, MenuLayout.NAV_HEIGHT)) {
                    selectCategory(cats[i]);
                    return true;
                }
            }
        }

        if (!isInside(mx, my, cx - 2f, listY0 - 2f, cw + 4f, viewH + 4f)) { listenBind = null; return true; }

        Hit h = findHit(mx, my);
        if (h != null) handleHit(h, mx, my, button);
        else listenBind = null;
        return true;
    }

    private void handleHit(Hit h, double mx, double my, int button) {
        Item it = h.item();
        if (it != null && !it.shown()) return;
        if (h.kind() != HitKind.BIND) listenBind = null;
        switch (h.kind()) {
            case TEMPLATE -> {
                if(button==0) {
                    SnowlessClient.CONFIG.applyTemplate(h.arg()<0 ? null : templates[h.arg()].preset());
                    playClick();
                }
            }
            case OUTFIT -> {
                if(button==0) {
                    if(h.arg()==0) SnowlessClient.CONFIG.storeOutfit();
                    else SnowlessClient.CONFIG.removeOutfit();
                }
            }
            case SHELF -> {
                if (button==0 && shelf!=h.arg()) { shelf=h.arg(); browse(null); }
            }
            case ACCESSORY -> {
                if (button != 0) return;
                browse(cosmetics.get(h.arg()));
            }
            case BACK -> browse(null);
            case MODEL -> {
                if (button != 0 || accessory == null || h.arg() >= accessory.names.length) return;
                if (h.arg() != accessory.get.getAsInt()) accessory.set.accept(h.arg());
            }
            case FAVORITE -> {
                var cfg = SnowlessClient.CONFIG;
                favorites=null;
                if (!cfg.menuFavorites.remove(h.group().key)) cfg.menuFavorites.add(h.group().key);
                cfg.save();
                hits.clear();
            }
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
        if (windowDrag==2) { resizeMenu(mx); return true; }
        if (windowDrag==1) {
            var cfg=SnowlessClient.CONFIG;
            cfg.menuLeft=(float)Math.clamp((mx/uiS-gripX)/(vw-pw),0,1);
            cfg.menuTop=(float)Math.clamp((my/uiS-panelOffset-gripY)/(vh-ph),0,1);
            return true;
        }
        mx /= uiS; my = my / uiS - panelOffset;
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
        if (windowDrag!=0) { windowDrag=0; SnowlessClient.CONFIG.save(); return true; }
        mx /= uiS; my = my / uiS - panelOffset;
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
            if (accessory != null) browse(null);
            search += chr;
            hits.clear();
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
        if (closing) return true;
        if (listenBind != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) listenBind = null;
            else if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) { listenBind.keySet.accept(0); listenBind = null; }
            else { listenBind.keySet.accept(keyCode); listenBind = null; }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_TAB) {
            searchFocus=!searchFocus;
            return true;
        }
        if (searchFocus) {
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !search.isEmpty()) { search = search.substring(0, search.length() - 1); scrollY = targetScrollY = 0; hits.clear(); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { searchFocus = false; if (!search.isEmpty()) { search = ""; scrollY = targetScrollY = 0; hits.clear(); return true; } }
            if (keyCode == GLFW.GLFW_KEY_ENTER) { searchFocus = false; return true; }
            if (!SnowlessClient.matchesGuiKey(keyCode, scanCode)) return true;
        }
        if (accessory != null && search.isEmpty() && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            browse(null);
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
