package com.snowless.visual.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.snowless.visual.ui.Lang;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GameOptions;
import net.minecraft.particle.ParticlesMode;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class SnowlessConfig {
    public java.util.Map<String,ParticleProfile> particleProfiles=new java.util.HashMap<>();
    public ParticleProfile particles(int source) {
        if(particleProfiles==null) particleProfiles=new java.util.HashMap<>();
        return particleProfiles.computeIfAbsent(ParticleProfile.key(this,source),k->new ParticleProfile(source));
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("snowless.json");

    public float menuSize=.65f, menuLeft=-1f, menuTop=.5f;
    public boolean hudGrid=true, hudSnap=true;
    public static class HudWidgetConfig implements Cloneable {
        public float rotation, textScale=1f, offsetX, offsetY;
        public int material=-1, font, condition, group, layout;
        public int textColor, iconColor, background, border;
        public HudWidgetConfig copy() {
            try { return (HudWidgetConfig)super.clone(); }
            catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
        }

        public boolean enabled = true;
        public float xPct = 0.015f;
        public float yPct = 0.015f;
        public float scale = 1.0f;
        public int color = 0xCC33C8FF;

        public HudWidgetConfig() {}

        public HudWidgetConfig(boolean enabled, float xPct, float yPct, float scale, int color) {
            this.enabled = enabled;
            this.xPct = xPct;
            this.yPct = yPct;
            this.scale = scale;
            this.color = color;
            material=0;
        }

        public float getScale() { return Math.max(0.55f, Math.min(1.55f, scale)); }
        public float getXPct() { return Math.max(0.0f, Math.min(1.0f, xPct)); }
        public float getYPct() { return Math.max(0.0f, Math.min(1.0f, yPct)); }
        public int getRgb() { return color & 0x00FFFFFF; }
        public float getOpacity() { return Math.max(0.10f, ((color >>> 24) & 0xFF) / 255.0f); }
    }

    public static final String[] WINGS_STYLE_NAMES = {"Без крыльев", "Ангел", "Серафим", "Демон"};
    public static final String[] HAT_STYLE_NAMES = {"Без шляпы", "China Hat", "Нимб", "Корона", "Рога"};
    public static final String[] CAPE_STYLE_NAMES = {"Без плаща", "Зимний", "Звёздный", "Неон", "Градиент"};
    public static final String[] SWORD_STYLE_NAMES = {"Стандарт", "Iron Blade", "Royal Blue", "Pink Scythe", "Dragon PvP", "Grey PvP", "Piglet PvP", "PASIKK"};
    public static final String[] APPLE_STYLE_NAMES = {"Стандарт", "Dragon PvP", "Grey PvP", "Piglet PvP", "PASIKK"};
    public static final String[] ARMOR_STYLE_NAMES = {"Стандарт", "Dragon PvP", "Grey PvP", "Piglet PvP", "PASIKK"};
    public static final String[] TARGET_ESP_STYLE_NAMES = {"Сферы", "Молнии", "Кристаллы", "Звезда", "Уголки", "Вихрь", "Сканер", "Железная пыль", "Цепи"};
    public static final int HIT_BLOOD = 4;
    public static final String[] HIT_EFFECT_NAMES = {"Искры", "Волна", "Рой", "Иней", "Кровь"};
    // Индекс 2 сохраняет выбор «Распад» из старых конфигов.
    public static final int KILL_SOUL = 0, KILL_ICE = 1, KILL_SHATTER = 2, KILL_EMBER = 3, KILL_BALLOON = 4;
    public static final String[] KILL_EFFECT_STYLE_NAMES = {"Душа", "Лёд", "Распад", "Угли", "Воздушный шар"};
    public static final String[] SWING_STYLE_NAMES = {"Default", "Mode 1", "Mode 2", "Mode 3","Ключевые кадры"};
    public static final String[] TRAIL_MODE_NAMES = {"Полоса", "Голограммы", "Частицы", "Ветер"};
    public static final String[] TRAIL_PARTICLE_NAMES = {"Снежинки", "Звёзды", "Цветочки"};
    public static final String[] PARTICLE_STYLE_NAMES = {"Снежинки", "Закатные лепестки", "Созвездия", "Пух", "Сердечки"};
    public static final String[] OPT_PRESET_NAMES = {"Экономия", "Баланс", "Качество", "Ультра", "Свой"};
    public static final String[] IMPACT_PRESET_NAMES = {"FunTime", "Рекоменд.", "Легит", "Агрессив", "Офлайн"};
    private static final String[] IMPACT_LEGACY_RU = {"Рекоменд.", "Легит", "Агрессив", "Офлайн"};
    public static final String[] VANILLA_PARTICLES_NAMES = {"Выкл", "Минимум", "Все"};
    public static final String[] VISUAL_QUALITY_NAMES = {"Низкое", "Среднее", "Высокое"};
    public static final String[] TIME_MODE_NAMES = {"Сервер", "День", "Ночь", "Закат", "Рассвет"};
    public static final String[] SHADER_PRESET_NAMES = {"Выкл", "Яркий PvP", "Закат", "Лёд", "Кино"};
    public static final int HIT_PVP = 7;
    public static final String[] HIT_SOUND_NAMES = {"Выкл", "Relax Mix", "Relax 1", "Relax 2", "Relax 3", "Relax 4", "Relax 5", "PVP · из видео"};
    public static final String[] WEATHER_MODE_NAMES = {"Ясно", "Дождь", "Снег", "Гроза"};
    public static final int SKY_WEATHER=0, SKY_ALPINE=1, SKY_DUSK=2, SKY_NIGHT=3;
    public static final String[] SKY_MODE_NAMES = {"Живое небо", "Альпы", "Шёлковый закат", "Звёздная ночь"};
    public static final String[] WATER_NAMES = {"Мягкая", "Ледяная", "Лагуна"};
    public static final String[] KAGUNE_STYLE_NAMES = {"Без кагуне", "Щупальца", "Двойные", "Осколки", "Хвост"};
    public static final String[] THEME_NAMES = {"Snowless", "Неон", "Закат", "Изумруд", "Багрянец", "Моно", "Золото", "Океан", "Рябина"};
    /** «Рябина»: морозное графитовое стекло, рябиново-алый акцент и снежно-белые эффекты — основная тема визуала. */
    public static final int THEME_ROWAN = 8;
    /** Версия палитры по умолчанию: при обновлении старые конфиги один раз перекрашиваются в основную тему. */
    private static final int THEME_VERSION = 2;

    /**
     * Полные цветовые палитры «перекрас всего».
     * Порядок полей: accent, glass, crosshair, heart, hunger, trail, esp, landingWave,
     * particle, arrowSmoke, fog, blockStart, blockEnd, hit, wings, hat, cape, sword, apple,
     * skySolid, grad1, grad2, grad3, handOutline.
     */
    private static final int[][] THEME_PALETTES = {
            {0xFF3B82FF, 0xDC0C0F16, 0xFFFFFFFF, 0xFFFF2B4A, 0xFFFF9C38, 0xFF45D6FF, 0xFF45D6FF, 0xFF45D6FF,
                    0xFF45D6FF, 0xFFFFFFFF, 0xFF1C283B, 0xFF38C6FF, 0xFFF2FAFF, 0xFFFF2438, 0xFF52D0FF, 0xFF52D0FF,
                    0xFF52D0FF, 0xFF52D0FF, 0xFFFFD452, 0xFF1A2847, 0xFF6BCBFF, 0xFF4A6BFF, 0xFF111833, 0xFF52D0FF, 0xFFE8324A},
            {0xFFB44CFF, 0xDC120C1E, 0xFFF4E8FF, 0xFFFF4CC8, 0xFFFFB84C, 0xFFD96BFF, 0xFFD96BFF, 0xFFB44CFF,
                    0xFFB44CFF, 0xFFF0E0FF, 0xFF241C3B, 0xFFB44CFF, 0xFFF2E8FF, 0xFFFF2489, 0xFFC77DFF, 0xFFC77DFF,
                    0xFFC77DFF, 0xFFC77DFF, 0xFFFFD452, 0xFF2A1A47, 0xFFB44CFF, 0xFF7A4AFF, 0xFF1A1133, 0xFFC77DFF, 0xFFFF4CC8},
            {0xFFFF8A3C, 0xDC160F0C, 0xFFFFE8D8, 0xFFFF5470, 0xFFFFC148, 0xFFFFB86B, 0xFFFFB86B, 0xFFFF8A3C,
                    0xFFFFA45B, 0xFFFFE8D0, 0xFF3B2820, 0xFFFF8A3C, 0xFFFDF2E8, 0xFFFF3824, 0xFFFFB86B, 0xFFFFB86B,
                    0xFFFF8A6B, 0xFFFFB86B, 0xFFFFE08A, 0xFF47263A, 0xFFFFB86B, 0xFFFF6B9D, 0xFF2A1133, 0xFFFFB86B, 0xFFFF7A45},
            {0xFF34D77B, 0xDC0C1610, 0xFFE8FFF2, 0xFFFF4A5E, 0xFFFFD452, 0xFF5BE8A8, 0xFF5BE8A8, 0xFF34D77B,
                    0xFF4AE895, 0xFFE8FFF0, 0xFF16302A, 0xFF34D77B, 0xFFEAFFF4, 0xFFFF2450, 0xFF5BE8A8, 0xFF5BE8A8,
                    0xFF34D79B, 0xFF5BE8A8, 0xFFFFD452, 0xFF123328, 0xFF5BE8A8, 0xFF2BB673, 0xFF0A1F18, 0xFF5BE8A8, 0xFF3AE88A},
            {0xFFFF3B4E, 0xDC160C10, 0xFFFFE8EA, 0xFFFF6B52, 0xFFFF9C38, 0xFFFF6B6B, 0xFFFF6B6B, 0xFFFF3B4E,
                    0xFFFF5A5A, 0xFFFFD8DA, 0xFF33161C, 0xFFFF3B4E, 0xFFFFE8EA, 0xFFFF0A26, 0xFFFF6B6B, 0xFFFF6B6B,
                    0xFFFF4A5A, 0xFFFF6B6B, 0xFFFFD452, 0xFF331018, 0xFFFF6B6B, 0xFFB8243A, 0xFF1A080C, 0xFFFF6B6B, 0xFFFF2440},
            {0xFFE8ECF4, 0xDC0E1014, 0xFFFFFFFF, 0xFFF4F7FC, 0xFFB8C2D4, 0xFFD4DCE8, 0xFFD4DCE8, 0xFFE8ECF4,
                    0xFFC8D2E2, 0xFFFFFFFF, 0xFF22262E, 0xFFE8ECF4, 0xFF2A2E38, 0xFFFFFFFF, 0xFFD4DCE8, 0xFFD4DCE8,
                    0xFFB8C2D4, 0xFFD4DCE8, 0xFFE8ECF4, 0xFF1A1D24, 0xFFD4DCE8, 0xFF8A93A6, 0xFF10131A, 0xFFD4DCE8, 0xFFE8ECF4},
            {0xFFFFC148, 0xDC16120C, 0xFFFFF0D8, 0xFFFF6B4A, 0xFFFFE08A, 0xFFFFD97A, 0xFFFFD97A, 0xFFFFC148,
                    0xFFFFCE6B, 0xFFFFE8C8, 0xFF33281A, 0xFFFFC148, 0xFFFDF6E8, 0xFFFF4A2D, 0xFFFFD97A, 0xFFFFD97A,
                    0xFFE8A23A, 0xFFFFD97A, 0xFFFFE8A8, 0xFF3A2A14, 0xFFFFD97A, 0xFFE8A23A, 0xFF1F160A, 0xFFFFD97A, 0xFFFFC148},
            {0xFF2BD9C8, 0xDC0C1416, 0xFFE8FFFD, 0xFFFF4A6E, 0xFFFFB84C, 0xFF5BE8FF, 0xFF5BE8FF, 0xFF2BD9C8,
                    0xFF45D6E8, 0xFFE0FBFF, 0xFF122E33, 0xFF2BD9C8, 0xFFE8FFFD, 0xFFFF2450, 0xFF5BE8FF, 0xFF5BE8FF,
                    0xFF2BB6D9, 0xFF5BE8FF, 0xFFFFD452, 0xFF0E2A33, 0xFF5BE8FF, 0xFF2BD9C8, 0xFF081A20, 0xFF5BE8FF, 0xFF3AE8D9},
            // Рябина: алые ягоды на снегу. Акцент и «боевые» цвета — рябиновый алый, мир и эффекты — снег и иней,
            // стекло — холодный графит с инеем, кагуне — глубокий кровавый кармин
            {0xFFE5383B, 0xDA454A55, 0xFFFFFFFF, 0xFFE5383B, 0xFFF2A65A, 0xFFF2F5FA, 0xFFE5383B, 0xFFF0F3F8,
                    0xFFF4F7FB, 0xFFFFFFFF, 0xFF262931, 0xFFE5383B, 0xFFF5F7FA, 0xFFFF2D3A, 0xFFF4F6FA, 0xFFE5383B,
                    0xFFB3202A, 0xFFE5383B, 0xFFFFD452, 0xFF22252D, 0xFFC9D3E0, 0xFF7A8497, 0xFF16181E, 0xFFE5383B, 0xFFD3142A}
    };

    public boolean english = true;
    public int lastTheme = THEME_ROWAN;
    public int themeVersion = 0;

    // Бинды клавиш
    public int keyGui = GLFW.GLFW_KEY_RIGHT_SHIFT;
    public int keyImpact = GLFW.GLFW_KEY_G;
    public int keyCursor = GLFW.GLFW_KEY_H;
    public int keyInspect = GLFW.GLFW_KEY_V;
    public int keySwap = GLFW.GLFW_KEY_R;
    public int keyZoom = GLFW.GLFW_KEY_C;
    public int keyCrushAura = GLFW.GLFW_KEY_X;
    public int keyTargetCd = GLFW.GLFW_KEY_LEFT_ALT;
    public int keyTargetInv = GLFW.GLFW_KEY_B;
    public int keyAdvisor = GLFW.GLFW_KEY_GRAVE_ACCENT;
    public int keyXray = GLFW.GLFW_KEY_K;

    // Палитры ARGB
    public int uiAccentColor = 0xFF3B82FF;
    public int menuGlassColor = 0xDC0C0F16;
    public int inventoryColor = 0xEA0E1015;
    public int crosshairColor = 0xFFFFFFFF;
    public int heartColor = 0xFFFF2B4A;
    public int hungerColor = 0xFFFF9C38;

    public int trailColor = 0xFF45D6FF;
    public int targetEspColor = 0xFF45D6FF;
    public int landingWaveColor = 0xFF45D6FF;
    public int particleColor = 0xFF45D6FF;
    public int arrowSmokeColor = 0xFFFFFFFF;
    public int fogColor = 0xFF1C283B;
    public int blockColorStart = 0xFF38C6FF;
    public int blockColorEnd = 0xFFF2FAFF;
    public int hitColorArgb = 0xFFFF2438;

    public int wingsColor = 0xFF52D0FF;
    public int hatColor = 0xFF52D0FF;
    public int capeColor = 0xFF52D0FF;
    public int swordColor = 0xFF52D0FF;
    public int appleColor = 0xFFFFD452;

    // Пещеры, вода/лава, X-Ray и поиск данжей (соло / Атернос)
    public boolean fullbright = true;
    public boolean clearLiquidFog = true;
    public boolean structureTracker = true;
    public boolean xrayShowDungeons = true;
    public boolean xrayHideCoal = false;
    public boolean xrayHideCopper = true;
    public boolean xrayHideIron = false;
    public boolean xrayHideGold = false;
    public boolean xrayHideRedstone = false;
    public boolean xrayHideLapis = false;
    public boolean xrayHideQuartz = false;

    // Погода и своё небо
    public boolean weatherEnabled = true;
    public int weatherMode = 0;
    public float weatherIntensity = 0.85f;
    public boolean weatherScreenEffects = true;
    public boolean snowFootprints = true;
    public boolean weatherSounds = true;
    /** Частота снежинок/капель на экране 0..1. */
    public float weatherScreenRate = 0.5f;
    public float weatherWind = 0.65f;
    public float weatherHaze = 0.60f;
    public boolean weatherPuddles = true;
    public boolean puddleReflections = true;
    public boolean localMist = false;
    public float mistDensity = 0.48f;
    public int mistColor = 0xFFD4DCF5;
    public boolean glassRadiusEnabled = false;
    public int glassRadius = 32;
    public boolean glassFloor = false;
    public float glassFloorStrength = 0.6f;

    public boolean customSky = true;
    public int skyMode = SKY_WEATHER;
    public float skyBrightness = 1f;
    public int skyMotion = 25;
    public float skyClouds = 0.44f;
    public boolean softWater = true;
    public int waterStyle;
    public float waterTransparency = .58f, waterReflection = .37f, waveSpeed = .25f, waveStrength = .32f;

    public static final String[] HAND_MATERIALS = {"Космос", "Бездна", "Магма", "Ваниль"};
    public static final int HAND_VANILLA = 3;
    public int handMaterial = HAND_VANILLA;
    public boolean handGradient = true;
    public int handGradientStart = 0xFFFF4219;
    public int handGradientEnd = 0xFFFFED79;
    public int handGradientSpeed = 35;
    public boolean handOutline = false;
    public int handOutlineColor = 0xFF52D0FF;
    public float handOutlineWidth = 1.6f;

    // Кагуне: стиль 0 = выключено, остальные — варианты из KAGUNE_STYLE_NAMES
    public int kaguneStyle = 0;
    public int kaguneColor = 0xFFE8324A;

    // Авто-оптимизация: при просадках FPS сокращает частицы и эффекты
    public boolean autoPerformance = true;

    // Интерфейс, HUD, советник и инвентарь
    public boolean hud = true;
    public float hudGlobalScale = 1.0f;
    public boolean hudWatermark = true;
    public boolean hudHotkeys = true;
    public boolean hudCooldowns = true;
    public boolean hudPotions = true;
    public boolean hudAdvisor = true;
    public boolean hudTargetCooldowns = true;
    public boolean targetHudArmorPct = true;
    public boolean ctrlQuickMove = true;
    public boolean shulkerPreview = true;

    public HudWidgetConfig widgetWatermark = new HudWidgetConfig(true, 0.012f, 0.015f, 1.0f, 0xCC3B82FF);
    public HudWidgetConfig widgetHotkeys = new HudWidgetConfig(true, 0.012f, 0.135f, 1.0f, 0xCC3B82FF);
    public HudWidgetConfig widgetCooldowns = new HudWidgetConfig(true, 0.340f, 0.015f, 1.0f, 0xCC3B82FF);
    public HudWidgetConfig widgetPotions = new HudWidgetConfig(true, 0.985f, 0.015f, 1.0f, 0xCC3B82FF);
    public HudWidgetConfig widgetTargetHud = new HudWidgetConfig(true, 0.015f, 0.400f, 1.0f, 0xCC3B82FF);
    public HudWidgetConfig widgetAdvisor = new HudWidgetConfig(true, 0.500f, 0.620f, 1.0f, 0xCC3B82FF);
    public HudWidgetConfig widgetTargetCooldowns = new HudWidgetConfig(true, 0.015f, 0.560f, 1.0f, 0xCC3B82FF);
    public boolean itemPhysics = true;
    private static HudWidgetConfig phantomDefaults() {
        var widget=new HudWidgetConfig(false,.02f,.72f,1f,0xffffffff);
        widget.material=3;
        return widget;
    }
    private static HudWidgetConfig keyboardDefaults() {
        var widget=new HudWidgetConfig(true,.018f,.89f,1f,0xFFCFC849);
        widget.material=3;
        return widget;
    }
    public HudWidgetConfig widgetKeyboard = keyboardDefaults();
    public HudWidgetConfig widgetPhantom = phantomDefaults();
    public HudWidgetConfig widgetWarden = new HudWidgetConfig(true, 0.015f, 0.35f, 1.0f, 0xCC3B82FF);

    public boolean customCrosshair = true;
    public boolean customInventory = true;
    public boolean customHearts = true;
    public boolean customHunger = true;
    public boolean showSaturation = true;
    public float cameraRoll, cameraLag, handFov=70, worldFov=70;
    public boolean separateFov, thirdCustom, perItem=true, dayCycle, celestialColors;
    public float thirdX,thirdY,thirdDistance=4,zoomSmooth=1,zoomSensitivity=1;
    public float swayAmplitude,swayRate=1,swaySmooth=.5f;
    public float windAngle=20, stoneGloss=1,woodGloss=1,metalGloss=1,otherGloss=1;
    public float temperature,exposure,dayMinutes=20,sunScale=1,moonScale=1,starSize=1,starDensity=1,twinkle=.25f;
    public int sunTint=0xffffc582, moonTint=0xffabcaff, cloudTint=0xffced7ec, horizonTint=0xffffbd91;
    public String panorama="";
    public float[][] swingKeys={{0,0,0,0,0,0},{-18,8,-14,-.05f,.04f,0},{-64,-28,-35,-.18f,-.08f,-.16f},{-25,-8,-12,-.06f,-.04f,0},{0,0,0,0,0,0}};
    public float zoomFovFactor = 0.25f;

    // Видео
    public boolean aspect43 = false;
    public float videoSaturation = 1.35f;
    public float videoContrast = 1.04f;
    public float videoBrightness = 1.02f;
    public int videoShaderPreset = 0;
    public boolean videoVignette = false;
    public int handInertia = 40, turnBlur = 25;
    public boolean practiceAim = false;
    public int timeMode = 0;
    public boolean stormMood = false;

    // Звук
    public boolean snowSteps = true;
    public float snowStepVolume = 0.24f;
    public int hitSoundStyle = 1;
    private int pvpHitSoundStyle = HIT_PVP;
    public float hitSoundVolume = 0.45f;
    public boolean uiClickSounds = true;


    // Программы: Impact Mode (по умолчанию FunTime — «живая рука»)
    public int impactPreset = 0;
    public boolean impactTargetMobs = false;
    public boolean impactOverlayHud = true;
    public float impactSmooth = 0.82f;
    public float impactSens = 1.25f;
    public int impactReactionMs = 35;
    public float impactRange = 4.4f;
    public float impactFov = 120.0f;
    public float impactOverrideThreshold = 58.0f;
    public float impactCritMinCd = 0.91f;
    public boolean impactAutoAttack = true;
    public boolean impactAutoCrit = true;
    public boolean impactRecrit = true;
    public boolean impactAntiBot = true;
    public boolean impactManualPriority = true;
    public boolean impactOrganicNoise = true;
    public boolean impactWallCheck = true;
    public boolean impactPauseOnUse = true;
    public boolean impactKnockbackPause = false;

    // Программы: Crush Aura и помощники
    public boolean crushAura = false;
    public float crushAuraFov = 32.0f;
    public float crushAuraRange = 2.90f;
    public float crushAuraMinCd = 0.88f;
    public boolean crushAuraMoveFix = true;
    public boolean crushAuraWallCheck = true;
    public boolean crushAuraSmartCrit = true;

    public boolean autoCritHold = true;
    public boolean smartCrits = true;
    public boolean bowTrajectory = true;
    public boolean arrowSmokeTrail = true;
    public boolean potionTrajectory = true;
    public java.util.Set<String> menuFavorites = new java.util.HashSet<>();
    public boolean ftMarker, ftRange, ftXp;
    public float glassOpacity=.95f, glassBlur=1f, glassRefraction=1f, glassLight=1f;
    public float glassSweep=1f, menuCornerRadius=12f, glassBorder=.55f, glassShadow=1f, menuSpeed=1f;
    public int openStyle=0, closeStyle=0;
    public boolean glassGradient;
    public int glassLeft=0xFF899DC8, glassCenter=0xFF473C60, glassRight=0xFFB7CFDA;
    public float glassStop=.5f;
    public String menuTypeface="Manrope", menuBackdrop="";
    public boolean hudLiquidGlass = true;
    public float rangeWidth = 1f;
    public boolean rangeGradient;
    public int rangeIdle = 0xFFFF4955, rangeReady = 0xFF4AF592, rangeEnd = 0xFFF2F6FF;
    public java.util.Map<String, Long> brewery = new java.util.HashMap<>();
    public boolean brewCombine;
    public int brewWater = 6;
    public boolean playerEsp, antiDarkness;
    public int playerEspRadius = 48;
    public boolean ftRefill = true;
    public int ftHundreds;
    public String ftEvent = "";
    public boolean funtimeHelpers = true;
    public String wardenEvent = "/home", wardenBase = "", wardenNames = "";
    public int wardenChests = 5, wardenReserve = 50;
    public boolean wardenSpeed, wardenRoute = true, wardenClear = true;
    public boolean wardenPotions = true, wardenArmor = true, wardenFood = true;
    public boolean wardenDust = true, wardenDisorient = true, wardenTrap = true, wardenAura = true;
    public boolean funtimeHints = true;
    public boolean funtimeGrid = true;
    public int funtimePitch = 42;

    public int getFuntimePitch() { return Math.max(25, Math.min(70, funtimePitch)); }
    public boolean autoTotem = true;
    public float autoTotemHealth = 7.0f;
    public boolean autoTotemOnFall = true;
    public String preferredTotemName = "";
    public boolean autoSprint = true;

    // Камера и визуалы
    /** Камера плавно разворачивается к игроку, пока открыто меню */
    public boolean menuCamera = true;
    public boolean inspectCamera = true;
    public float inspectDistance = 3.5f;
    public float inspectAngle = 0f;
    public float inspectSpeed = 1f;

    public boolean landingWave = true;
    public float landingWaveRadius = 3.0f;
    public float landingWaveOpacity = 0.75f;

    public int wingsStyle = 0;
    public float wingsScale = 1.0f;
    public int hatStyle = 1;
    public float hatOpacity = 0.85f;
    public int capeStyle = 0;
    public int swordStyle = 0;
    public int appleStyle = 0;
    public int armorStyle = 0;

    public boolean playerTrail = true;
    public int trailMode = 0;
    public float trailHologramInterval = 0.35f;
    public int trailParticleShape = 0;

    public boolean targetEsp = true;
    public int targetEspStyle = 4;
    /** 0 = чистый минимализм (PvE), 1 = максимум неона */
    public float targetEspGlow = 0.55f;
    public boolean killEffect = true;
    public int killEffectStyle = 0;
    public int killEffectColor = 0xFF45D6FF;

    public boolean pearlTrajectory = true;
    public boolean pearlTrails = true;
    public int hitCrystalCount = 5;
    public boolean hitEffect = true;
    public int hitEffectStyle = 0;
    public int bloodColor = 0xFF85080C;
    public int hitEffectColor = 0xFFFFFFFF;

    public static final class HandPlacement {
        public float x, y, depth;
        public void set(float x, float y, float depth) {
            this.x = Math.clamp(x, -0.95f, 0.95f);
            this.y = Math.clamp(y, -0.95f, 0.95f);
            this.depth = Math.clamp(depth, -0.55f, 0.20f);
        }
    }

    private HandPlacement leftHand = new HandPlacement(), rightHand = new HandPlacement();
    private HandPlacement leftItem = new HandPlacement(), rightItem = new HandPlacement();

    public HandPlacement placement(boolean left, boolean item) {
        if (item) return left ? leftItem : rightItem;
        return left ? leftHand : rightHand;
    }

    private java.util.Map<String,HandPlacement> itemSlots=new java.util.HashMap<>();
    public HandPlacement itemSlot(boolean left,net.minecraft.item.ItemStack stack,boolean edit) {
        HandPlacement base=placement(left,!stack.isEmpty());
        if (!perItem || stack.isEmpty() || (!edit && itemSlots.isEmpty())) return base;
        String id=(left?"L/":"R/")+net.minecraft.registry.Registries.ITEM.getId(stack.getItem());
        if (!edit) return itemSlots.getOrDefault(id,base);
        return itemSlots.computeIfAbsent(id,key->{
            HandPlacement copy=new HandPlacement();
            copy.set(base.x,base.y,base.depth);
            return copy;
        });
    }

    public boolean viewModel = true;
    public float handDistance = 0.28f;
    public float handScale = 0.80f;
    public boolean customSwing = true;
    public int swingStyle = 0;
    public boolean noFireOverlay = false;
    public boolean smallFire = true;
    public boolean renderShield = true;
    public boolean smallShield = true;
    public boolean renderTotem = true;
    public boolean smallTotem = true;

    public boolean customFog = true;
    public float fogStartPct = 0.42f;
    public float fogEndPct = 0.92f;
    public boolean whiteCrystals = true;
    public int particleStyle = 0;
    public int ambientParticleCount = 32;
    public boolean blockOverlay = true;
    public boolean hitColor = true;

    public int optPreset = 2;
    public boolean frameMonitor;
    private PerformanceSettings customPerformance;

    private record PerformanceSettings(
            boolean fogCulling,
            boolean frustumCulling,
            boolean occlusionCulling,
            float fogStartPct,
            float fogEndPct,
            float entityDistancePct,
            int visualQuality,
            int ambientParticleCount,
            int hitCrystalCount,
            int vanillaParticlesMode,
            boolean entityShadows,
            boolean vanillaClouds,
            int biomeBlend,
            boolean autoPerformance) {
        PerformanceSettings(SnowlessConfig c) {
            this(c.fogCulling,
                    c.frustumCulling,
                    c.occlusionCulling,
                    c.fogStartPct,
                    c.fogEndPct,
                    c.entityDistancePct,
                    c.visualQuality,
                    c.ambientParticleCount,
                    c.hitCrystalCount,
                    c.vanillaParticlesMode,
                    c.entityShadows,
                    c.vanillaClouds,
                    c.biomeBlend,
                    c.autoPerformance);
        }
        void restore(SnowlessConfig c) {
            c.fogCulling=fogCulling;
            c.frustumCulling=frustumCulling;
            c.occlusionCulling=occlusionCulling;
            c.fogStartPct=fogStartPct;
            c.fogEndPct=fogEndPct;
            c.entityDistancePct=entityDistancePct;
            c.visualQuality=visualQuality;
            c.ambientParticleCount=ambientParticleCount;
            c.hitCrystalCount=hitCrystalCount;
            c.vanillaParticlesMode=vanillaParticlesMode;
            c.entityShadows=entityShadows;
            c.vanillaClouds=vanillaClouds;
            c.biomeBlend=biomeBlend;
            c.autoPerformance=autoPerformance;
        }
    }

    public void saveCustomPerformance() {
        optPreset=4;
        save();
    }
    public boolean fogCulling = true;
    public boolean frustumCulling = true;
    public boolean occlusionCulling = true;
    // Режим толпы (спавн FunTime): рисуем только ближайших игроков, прячем «стопки» в одной точке
    public boolean crowdMode = false;
    public int crowdMaxPlayers = 14;
    public float crowdRadius = 28.0f;
    public boolean hideStacked = true;
    public boolean crowdLite = true;
    public float crowdLiteDist = 16.0f;
    public float entityDistancePct = 0.85f;
    public int visualQuality = 1;
    public int vanillaParticlesMode = 1;
    public boolean entityShadows = false;
    public boolean vanillaClouds = false;
    public int biomeBlend = 1;

    // Пресеты Impact Mode
    public String getImpactPresetName() {
        int idx = Math.floorMod(impactPreset, IMPACT_PRESET_NAMES.length);
        if (idx == 0) return "FunTime";
        return Lang.pick(IMPACT_LEGACY_RU, Lang.IMPACT_PRESET_EN, idx - 1);
    }

    public boolean isImpactFuntimePreset() {
        return Math.floorMod(impactPreset, IMPACT_PRESET_NAMES.length) == 0;
    }

    public boolean isImpactOfflinePreset() {
        return Math.floorMod(impactPreset, IMPACT_PRESET_NAMES.length) == 4;
    }

    public void applyImpactPreset(int preset) {
        this.impactPreset = Math.floorMod(preset, IMPACT_PRESET_NAMES.length);
        switch (this.impactPreset) {
            case 0 -> { // FunTime (Быстрая «живая рука» по модельке под GrimAC + Polar)
                this.impactSmooth = 0.82f; this.impactSens = 1.25f; this.impactReactionMs = 35;
                this.impactRange = 4.4f; this.impactFov = 120.0f; this.impactOverrideThreshold = 58.0f;
                this.impactCritMinCd = 0.91f;
                this.impactAutoAttack = true; this.impactAutoCrit = true; this.impactRecrit = true;
                this.impactAntiBot = true; this.impactOrganicNoise = true; this.impactWallCheck = true;
                this.impactPauseOnUse = true; this.impactKnockbackPause = false; this.impactTargetMobs = false;
            }
            case 1 -> { // Рекоменд. (Универсальный баланс)
                this.impactSmooth = 0.72f; this.impactSens = 1.12f; this.impactReactionMs = 45;
                this.impactRange = 4.2f; this.impactFov = 110.0f; this.impactOverrideThreshold = 52.0f;
                this.impactCritMinCd = 0.92f;
                this.impactAutoAttack = true; this.impactAutoCrit = true; this.impactRecrit = true;
                this.impactAntiBot = true; this.impactOrganicNoise = true; this.impactWallCheck = true;
                this.impactPauseOnUse = true; this.impactKnockbackPause = false; this.impactTargetMobs = false;
            }
            case 2 -> { // Легит (Мягкий Ghost)
                this.impactSmooth = 0.56f; this.impactSens = 0.95f; this.impactReactionMs = 70;
                this.impactRange = 3.8f; this.impactFov = 85.0f; this.impactOverrideThreshold = 42.0f;
                this.impactCritMinCd = 0.93f;
                this.impactAutoAttack = false; this.impactAutoCrit = true; this.impactRecrit = true;
                this.impactAntiBot = true; this.impactOrganicNoise = true; this.impactWallCheck = true;
                this.impactPauseOnUse = true; this.impactKnockbackPause = true; this.impactTargetMobs = false;
            }
            case 3 -> { // Агрессив (Максимально быстрый)
                this.impactSmooth = 0.90f; this.impactSens = 1.48f; this.impactReactionMs = 22;
                this.impactRange = 4.6f; this.impactFov = 145.0f; this.impactOverrideThreshold = 70.0f;
                this.impactCritMinCd = 0.90f;
                this.impactAutoAttack = true; this.impactAutoCrit = true; this.impactRecrit = true;
                this.impactAntiBot = true; this.impactOrganicNoise = true; this.impactWallCheck = true;
                this.impactPauseOnUse = true; this.impactKnockbackPause = false; this.impactTargetMobs = false;
            }
            case 4 -> { // Офлайн (одиночка / свой сервер)
                this.impactSmooth = 0.96f; this.impactSens = 1.80f; this.impactReactionMs = 0;
                this.impactRange = 4.8f; this.impactFov = 180.0f; this.impactOverrideThreshold = 85.0f;
                this.impactCritMinCd = 0.90f;
                this.impactAutoAttack = true; this.impactAutoCrit = true; this.impactRecrit = true;
                this.impactAntiBot = false; this.impactOrganicNoise = false; this.impactWallCheck = true;
                this.impactPauseOnUse = true; this.impactKnockbackPause = false; this.impactTargetMobs = true;
            }
        }
        save();
    }

    public enum Template { PVP, FUNTIME, VANILLA, GRAPHICS }

    private Template template;
    private JsonObject templateBackup;
    public Template template() { return template; }

    // Only settings managed by the cards participate in restore. Never copy keybinds,
    // server outfits, item packs, command strings or the layout of individual widgets.
    private static final String[] TEMPLATE_FIELDS = ("""
            optPreset customPerformance autoPerformance fogCulling frustumCulling occlusionCulling
            fogStartPct fogEndPct entityDistancePct visualQuality ambientParticleCount hitCrystalCount
            vanillaParticlesMode entityShadows vanillaClouds biomeBlend customSky skyMode skyBrightness
            skyMotion skyClouds panorama softWater glassFloor glassFloorStrength weatherEnabled
            localMist weatherPuddles puddleReflections stormMood customFog fullbright clearLiquidFog
            whiteCrystals playerTrail hitEffect killEffect landingWave pearlTrails arrowSmokeTrail
            itemPhysics blockOverlay turnBlur handMaterial handOutline videoShaderPreset videoSaturation
            videoBrightness videoContrast videoVignette exposure temperature dayCycle timeMode
            hud hudHotkeys hudCooldowns hudPotions hudTargetCooldowns hudAdvisor hudLiquidGlass
            ftMarker ftRange funtimeHelpers funtimeHints funtimeGrid shulkerPreview showSaturation
            pearlTrajectory bowTrajectory potionTrajectory customCrosshair customInventory customHearts
            customHunger customSwing viewModel hitColor targetEsp smallFire smallShield smallTotem
            noFireOverlay renderShield renderTotem antiDarkness cameraRoll cameraLag
            """).trim().split("\\s+");

    private JsonObject captureTemplate() {
        JsonObject data=GSON.toJsonTree(this).getAsJsonObject();
        JsonObject snapshot=new JsonObject();
        for(String key:TEMPLATE_FIELDS) if(data.has(key)) snapshot.add(key,data.get(key));
        snapshot.addProperty("cooldownsEnabled",widgetCooldowns.enabled);
        snapshot.addProperty("potionsEnabled",widgetPotions.enabled);
        snapshot.addProperty("targetEnabled",widgetTargetHud.enabled);
        snapshot.addProperty("advisorEnabled",widgetAdvisor.enabled);
        snapshot.addProperty("targetCdEnabled",widgetTargetCooldowns.enabled);
        return snapshot;
    }

    public void applyTemplate(Template next) {
        if(next==null && templateBackup==null) return;
        if(templateBackup==null) templateBackup=captureTemplate();
        SnowlessConfig original=GSON.fromJson(templateBackup,SnowlessConfig.class);
        // Keep this instance alive because open screens hold references to its fields.
        new PerformanceSettings(original).restore(this);
        optPreset=original.optPreset;
        customPerformance=original.customPerformance;
        template=next;
        boolean restore=next==null;
        boolean ft=next==Template.FUNTIME;
        boolean combat=ft || next==Template.PVP;
        boolean graphics=next==Template.GRAPHICS;
        boolean vanilla=next==Template.VANILLA;
        if(!restore) setQuality(combat?0:graphics?3:2);
        if(combat) entityDistancePct=.8f;
        if(vanilla) {
            entityShadows=vanillaClouds=true;
            vanillaParticlesMode=2;
        }
        customSky=restore ? original.customSky : ft || graphics;
        skyMode=restore ? original.skyMode : ft?SKY_ALPINE:graphics?SKY_DUSK:original.skyMode;
        skyBrightness=restore ? original.skyBrightness : 1f;
        skyMotion=restore ? original.skyMotion : ft?8:25;
        skyClouds=restore ? original.skyClouds : ft?.18f:.44f;
        panorama=restore ? original.panorama : "";
        softWater=restore ? original.softWater : graphics;
        glassFloor=restore ? original.glassFloor : graphics;
        weatherPuddles=restore ? original.weatherPuddles : graphics;
        puddleReflections=restore ? original.puddleReflections : graphics;
        whiteCrystals=restore ? original.whiteCrystals : graphics;
        playerTrail=restore ? original.playerTrail : graphics;
        hitEffect=restore ? original.hitEffect : graphics;
        killEffect=restore ? original.killEffect : graphics;
        landingWave=restore ? original.landingWave : graphics;
        pearlTrails=restore ? original.pearlTrails : graphics;
        arrowSmokeTrail=restore ? original.arrowSmokeTrail : graphics;
        itemPhysics=restore ? original.itemPhysics : graphics;
        blockOverlay=restore ? original.blockOverlay : graphics;
        glassFloorStrength=restore ? original.glassFloorStrength : .65f;
        weatherEnabled=restore ? original.weatherEnabled : false;
        localMist=restore ? original.localMist : false;
        stormMood=restore ? original.stormMood : false;
        customFog=restore ? original.customFog : false;
        handOutline=restore ? original.handOutline : false;
        videoVignette=restore ? original.videoVignette : false;
        dayCycle=restore ? original.dayCycle : false;
        noFireOverlay=restore ? original.noFireOverlay : false;
        fullbright=restore ? original.fullbright : combat;
        clearLiquidFog=restore ? original.clearLiquidFog : combat;
        turnBlur=restore ? original.turnBlur : 0;
        videoShaderPreset=restore ? original.videoShaderPreset : 0;
        exposure=restore ? original.exposure : 0;
        temperature=restore ? original.temperature : 0;
        timeMode=restore ? original.timeMode : 0;
        cameraRoll=restore ? original.cameraRoll : 0;
        cameraLag=restore ? original.cameraLag : 0;
        handMaterial=restore ? original.handMaterial : HAND_VANILLA;
        videoSaturation=restore ? original.videoSaturation : graphics?1.18f:1f;
        videoContrast=restore ? original.videoContrast : graphics?1.04f:1f;
        videoBrightness=restore ? original.videoBrightness : 1f;
        hud=restore ? original.hud : !vanilla;
        hudPotions=restore ? original.hudPotions : !vanilla;
        hudCooldowns=restore ? original.hudCooldowns : !vanilla;
        customCrosshair=restore ? original.customCrosshair : !vanilla;
        customInventory=restore ? original.customInventory : !vanilla;
        customHearts=restore ? original.customHearts : !vanilla;
        customHunger=restore ? original.customHunger : !vanilla;
        customSwing=restore ? original.customSwing : !vanilla;
        viewModel=restore ? original.viewModel : !vanilla;
        hudHotkeys=restore ? original.hudHotkeys : ft;
        ftMarker=restore ? original.ftMarker : ft;
        funtimeHelpers=restore ? original.funtimeHelpers : ft;
        funtimeHints=restore ? original.funtimeHints : ft;
        funtimeGrid=restore ? original.funtimeGrid : ft;
        antiDarkness=restore ? original.antiDarkness : ft;
        hudTargetCooldowns=restore ? original.hudTargetCooldowns : combat;
        hudAdvisor=restore ? original.hudAdvisor : combat;
        ftRange=restore ? original.ftRange : combat;
        shulkerPreview=restore ? original.shulkerPreview : combat;
        showSaturation=restore ? original.showSaturation : combat;
        pearlTrajectory=restore ? original.pearlTrajectory : combat;
        bowTrajectory=restore ? original.bowTrajectory : combat;
        potionTrajectory=restore ? original.potionTrajectory : combat;
        hitColor=restore ? original.hitColor : combat;
        smallFire=restore ? original.smallFire : combat;
        smallShield=restore ? original.smallShield : combat;
        smallTotem=restore ? original.smallTotem : combat;
        hudLiquidGlass=restore ? original.hudLiquidGlass : graphics;
        targetEsp=restore ? original.targetEsp : false;
        renderShield=restore ? original.renderShield : true;
        renderTotem=restore ? original.renderTotem : true;

        widgetCooldowns.enabled=combat || templateBackup.get("cooldownsEnabled").getAsBoolean();
        widgetPotions.enabled=combat || templateBackup.get("potionsEnabled").getAsBoolean();
        widgetTargetHud.enabled=combat || templateBackup.get("targetEnabled").getAsBoolean();
        widgetAdvisor.enabled=combat || templateBackup.get("advisorEnabled").getAsBoolean();
        widgetTargetCooldowns.enabled=combat || templateBackup.get("targetCdEnabled").getAsBoolean();
        if(restore) templateBackup=null;
        syncMinecraftVideoOptions();
        save();
    }

    public void applyOptimizationPreset(int preset) {
        setQuality(preset);
        syncMinecraftVideoOptions();
        save();
    }

    private void setQuality(int preset) {
        if (optPreset==4 || customPerformance==null) customPerformance=new PerformanceSettings(this);
        this.optPreset = Math.floorMod(preset, OPT_PRESET_NAMES.length);
        this.autoPerformance = this.optPreset!=3;
        switch (this.optPreset) {
            case 0 -> {
                this.fogCulling = true; this.frustumCulling = true; this.occlusionCulling = true;
                this.fogStartPct = 0.32f; this.fogEndPct = 0.84f; this.entityDistancePct = 0.45f;
                this.visualQuality = 0; this.ambientParticleCount = 14; this.hitCrystalCount = 3;
                this.vanillaParticlesMode = 0; this.entityShadows = false; this.vanillaClouds = false; this.biomeBlend = 0;
            }
            case 1 -> {
                this.fogCulling = true; this.frustumCulling = true; this.occlusionCulling = true;
                this.fogStartPct = 0.38f; this.fogEndPct = 0.88f; this.entityDistancePct = 0.65f;
                this.visualQuality = 0; this.ambientParticleCount = 24; this.hitCrystalCount = 4;
                this.vanillaParticlesMode = 1; this.entityShadows = false; this.vanillaClouds = false; this.biomeBlend = 1;
            }
            case 2 -> {
                this.fogCulling = true; this.frustumCulling = true; this.occlusionCulling = true;
                this.fogStartPct = 0.45f; this.fogEndPct = 0.93f; this.entityDistancePct = 0.85f;
                this.visualQuality = 1; this.ambientParticleCount = 38; this.hitCrystalCount = 5;
                this.vanillaParticlesMode = 1; this.entityShadows = true; this.vanillaClouds = false; this.biomeBlend = 2;
            }
            case 3 -> {
                this.fogCulling = true; this.frustumCulling = true; this.occlusionCulling = false;
                this.fogStartPct = 0.55f; this.fogEndPct = 0.98f; this.entityDistancePct = 1.00f;
                this.visualQuality = 2; this.ambientParticleCount = 65; this.hitCrystalCount = 8;
                this.vanillaParticlesMode = 2; this.entityShadows = true; this.vanillaClouds = true; this.biomeBlend = 3;
            }
            case 4 -> customPerformance.restore(this);
        }
    }

    // Перекрас всего: тема применяет полную палитру одним кликом
    public void applyTheme(int idx) {
        this.lastTheme = Math.floorMod(idx, THEME_PALETTES.length);
        int[] p = THEME_PALETTES[this.lastTheme];
        this.uiAccentColor = p[0];
        this.menuGlassColor = p[1];
        this.crosshairColor = p[2];
        this.heartColor = p[3];
        this.hungerColor = p[4];
        this.trailColor = p[5];
        this.targetEspColor = p[6];
        this.killEffectColor = p[6];
        this.landingWaveColor = p[7];
        this.particleColor = p[8];
        this.hitEffectColor = p[8];
        this.arrowSmokeColor = p[9];
        this.fogColor = p[10];
        this.blockColorStart = p[11];
        this.blockColorEnd = p[12];
        this.hitColorArgb = p[13];
        this.wingsColor = p[14];
        this.hatColor = p[15];
        this.capeColor = p[16];
        this.swordColor = p[17];
        this.appleColor = p[18];
        this.handOutlineColor = p[23];
        this.kaguneColor = p[24];
        // Виджеты HUD тоже берут акцент темы
        int acc = (p[0] & 0x00FFFFFF) | 0xCC000000;
        for (HudWidgetConfig w : new HudWidgetConfig[]{widgetWatermark, widgetHotkeys, widgetCooldowns, widgetPotions,
                widgetTargetHud, widgetAdvisor, widgetTargetCooldowns, widgetWarden}) {
            if (w != null) w.color = acc;
        }
        save();
    }

    public String getThemeName() {
        return Lang.pick(THEME_NAMES, Lang.THEME_EN, lastTheme);
    }

    /** Превью темы для меню: {акцент, ESP, сердца} */
    public int[] getThemePreview(int idx) {
        int[] p = THEME_PALETTES[Math.floorMod(idx, THEME_PALETTES.length)];
        return new int[]{p[0], p[6], p[3]};
    }

    public void resetHudLayout() {
        int acc = (uiAccentColor & 0x00FFFFFF) | 0xCC000000;
        widgetWatermark = new HudWidgetConfig(true, 0.012f, 0.015f, 1.0f, acc);
        widgetHotkeys = new HudWidgetConfig(true, 0.012f, 0.135f, 1.0f, acc);
        widgetCooldowns = new HudWidgetConfig(true, 0.340f, 0.015f, 1.0f, acc);
        widgetPotions = new HudWidgetConfig(true, 0.985f, 0.015f, 1.0f, acc);
        widgetTargetHud = new HudWidgetConfig(true, 0.015f, 0.400f, 1.0f, acc);
        widgetAdvisor = new HudWidgetConfig(true, 0.500f, 0.620f, 1.0f, acc);
        widgetTargetCooldowns = new HudWidgetConfig(true, 0.015f, 0.560f, 1.0f, acc);
        widgetKeyboard = keyboardDefaults();
        widgetPhantom = phantomDefaults();
        widgetWarden = new HudWidgetConfig(true, 0.015f, 0.35f, 1.0f, acc);
        hudGlobalScale = 1.0f;
        save();
    }

    public void syncMinecraftVideoOptions() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.options == null) return;
            GameOptions opts = mc.options;
            opts.getEntityShadows().setValue(this.entityShadows);
            opts.getBiomeBlendRadius().setValue(Math.max(0, Math.min(5, this.biomeBlend)));
            opts.getEntityDistanceScaling().setValue((double) Math.max(0.5f, Math.min(2.0f, this.entityDistancePct * 1.25f)));
            opts.getCloudRenderMode().setValue(this.vanillaClouds ? CloudRenderMode.FANCY : CloudRenderMode.OFF);
            ParticlesMode pm = switch (Math.floorMod(this.vanillaParticlesMode, 3)) {
                case 0 -> ParticlesMode.MINIMAL;
                case 1 -> ParticlesMode.DECREASED;
                default -> ParticlesMode.ALL;
            };
            opts.getParticles().setValue(pm);
        } catch (Throwable ignored) {}
    }


    // Геттеры погоды, неба и обводки руки
    public int getWeatherMode() { return Math.floorMod(weatherMode, WEATHER_MODE_NAMES.length); }
    public String getWeatherModeName() { return Lang.pick(WEATHER_MODE_NAMES, Lang.WEATHER_MODE_EN, weatherMode); }
    public float getMistDensity() { return Math.clamp(mistDensity, 0f, 1f); }
    public int getGlassRadius() { return Math.clamp(glassRadius, 8, 128); }
    public float getGlassFloorStrength() { return Math.max(0f, Math.min(1f, glassFloorStrength)); }
    public float getWeatherWind() { return Math.clamp(weatherWind, 0f, 1f); }
    public float getWeatherHaze() { return Math.clamp(weatherHaze, 0f, 1f); }
    public float getWeatherScreenRate() { return Math.max(0f, Math.min(1f, weatherScreenRate)); }
    public float getWeatherIntensity() { return Math.max(0.25f, Math.min(1.50f, weatherIntensity)); }
    public int getWaterStyle() { return Math.floorMod(waterStyle,WATER_NAMES.length); }
    public String getWaterName() { return Lang.pick(WATER_NAMES,Lang.WATER_EN,getWaterStyle()); }
    public int getSkyMotion() { return Math.max(0, Math.min(100, skyMotion)); }
    public float getSkyBrightness() { return Math.max(0.20f, Math.min(1.80f, skyBrightness)); }
    public int getSkyMode() { return Math.floorMod(skyMode, SKY_MODE_NAMES.length); }
    public String getSkyModeName() { return Lang.pick(SKY_MODE_NAMES, Lang.SKY_MODE_EN, getSkyMode()); }
    public int getHandMaterial() { return Math.floorMod(handMaterial, HAND_MATERIALS.length); }
    public String getHandMaterialName() { return Lang.pick(HAND_MATERIALS, Lang.HAND_MATERIALS_EN, handMaterial); }
    public int getHandGradientSpeed() { return Math.clamp(handGradientSpeed, 0, 100); }
    public int getHandOutlineColor() { return handOutlineColor & 0x00FFFFFF; }
    public int getKaguneStyle() { return Math.floorMod(kaguneStyle, KAGUNE_STYLE_NAMES.length); }
    public String getKaguneStyleName() { return Lang.pick(KAGUNE_STYLE_NAMES, Lang.KAGUNE_EN, kaguneStyle); }
    public int getKaguneColor() { return kaguneColor & 0x00FFFFFF; }
    public float getHandOutlineWidth() { return Math.max(0.8f, Math.min(4.0f, handOutlineWidth)); }

    // Геттеры видео, HUD, звука
    public float getHudGlobalScale() { return Math.max(0.55f, Math.min(1.35f, hudGlobalScale)); }
    public float getVideoSaturation() { return Math.max(0.0f, Math.min(2.20f, videoSaturation)); }
    public float getVideoContrast() { return Math.max(0.60f, Math.min(1.50f, videoContrast)); }
    public float getVideoBrightness() { return Math.max(0.65f, Math.min(1.45f, videoBrightness)); }
    public int getVideoShaderPreset() { return Math.floorMod(videoShaderPreset, SHADER_PRESET_NAMES.length); }
    public String getVideoShaderPresetName() { return Lang.pick(SHADER_PRESET_NAMES, Lang.SHADER_PRESET_EN, videoShaderPreset); }
    public float getSnowStepVolume() { return Math.max(0.05f, Math.min(1.0f, snowStepVolume)); }
    public int getHitSoundStyle() {
        return Math.floorMod(template==Template.PVP ? pvpHitSoundStyle : hitSoundStyle, HIT_SOUND_NAMES.length);
    }
    public void stepHitSound(int step) {
        int value=Math.floorMod(getHitSoundStyle()+step,HIT_SOUND_NAMES.length);
        if(template==Template.PVP) pvpHitSoundStyle=value;
        else hitSoundStyle=value;
        save();
    }
    public String getHitSoundStyleName() { return Lang.pick(HIT_SOUND_NAMES, Lang.HIT_SOUND_EN, getHitSoundStyle()); }
    public float getHitSoundVolume() { return Math.max(0.05f, Math.min(1.0f, hitSoundVolume)); }

    public float getImpactSmooth() { return Math.max(0.20f, Math.min(1.00f, impactSmooth)); }
    public float getImpactSens() { return Math.max(0.50f, Math.min(2.50f, impactSens)); }
    public int getImpactReactionMs() { return Math.max(0, Math.min(250, impactReactionMs)); }
    public float getImpactRange() { return Math.max(3.0f, Math.min(6.0f, impactRange)); }
    public float getImpactFov() { return Math.max(30.0f, Math.min(180.0f, impactFov)); }
    public float getImpactOverrideThreshold() { return Math.max(15.0f, Math.min(120.0f, impactOverrideThreshold)); }
    public float getImpactCritMinCd() { return Math.max(0.90f, Math.min(1.00f, impactCritMinCd)); }

    public float getCrushAuraFov() { return Math.max(15.0f, Math.min(75.0f, crushAuraFov)); }
    public float getCrushAuraRange() { return Math.max(2.50f, Math.min(3.00f, crushAuraRange)); }
    public float getCrushAuraMinCd() { return Math.max(0.0f, Math.min(1.0f, crushAuraMinCd)); }

    public int getTrailMode() { return Math.floorMod(trailMode, TRAIL_MODE_NAMES.length); }
    public String getTrailModeName() { return Lang.pick(TRAIL_MODE_NAMES, Lang.TRAIL_MODE_EN, trailMode); }
    public float getTrailHologramInterval() { return Math.max(0.15f, Math.min(1.50f, trailHologramInterval)); }
    public int getTrailParticleShape() { return Math.floorMod(trailParticleShape, TRAIL_PARTICLE_NAMES.length); }
    public String getTrailParticleShapeName() { return Lang.pick(TRAIL_PARTICLE_NAMES, Lang.TRAIL_PARTICLE_EN, trailParticleShape); }

    public float getFogCutoffDistance() {
        MinecraftClient mc = MinecraftClient.getInstance();
        float viewDist = (mc != null && mc.options != null) ? mc.options.getClampedViewDistance() * 16.0f : 128.0f;
        return Math.max(16.0f, viewDist * Math.max(0.30f, Math.min(1.0f, fogEndPct)) + 1.5f);
    }

    public int getQualitySegments(int highSegs) {
        return switch (Math.floorMod(visualQuality, 3)) {
            case 0 -> Math.max(10, highSegs / 3);
            case 1 -> Math.max(14, (highSegs * 2) / 3);
            default -> highSegs;
        };
    }

    public float getAutoTotemHealth() { return Math.max(2.0f, Math.min(16.0f, autoTotemHealth)); }
    public int getArrowSmokeColor() { return arrowSmokeColor & 0x00FFFFFF; }
    public int getUiAccent() { return uiAccentColor & 0x00FFFFFF; }
    public int getInventoryColor() { return inventoryColor & 0x00FFFFFF; }
    public int getCrosshairColor() { return crosshairColor & 0x00FFFFFF; }
    public int getHeartColor() { return heartColor & 0x00FFFFFF; }
    public int getHungerColor() { return hungerColor & 0x00FFFFFF; }
    public float getZoomFovFactor() { return Math.clamp(zoomFovFactor, 0.05f, 0.60f); }

    public float getInspectDistance() { return Math.clamp(inspectDistance, 1f, 12f); }
    public float getLandingWaveRadius() { return Math.max(1.0f, Math.min(6.0f, landingWaveRadius)); }
    public float getLandingWaveOpacity() { return Math.max(0.15f, Math.min(1.0f, landingWaveOpacity)); }
    public int getLandingWaveColor() { return landingWaveColor & 0x00FFFFFF; }

    public int getWingsStyle() { return Math.floorMod(wingsStyle, WINGS_STYLE_NAMES.length); }
    public String getWingsStyleName() { return Lang.pick(WINGS_STYLE_NAMES, Lang.WINGS_EN, wingsStyle); }
    public int getWingsColor() { return wingsColor & 0x00FFFFFF; }
    public float getWingsScale() { return Math.max(0.60f, Math.min(1.45f, wingsScale)); }

    public int getHatStyle() { return Math.floorMod(hatStyle, HAT_STYLE_NAMES.length); }
    public String getHatStyleName() { return Lang.pick(HAT_STYLE_NAMES, Lang.HAT_EN, hatStyle); }
    public int getHatColor() { return hatColor & 0x00FFFFFF; }
    public float getHatOpacity() { return Math.max(0.15f, Math.min(1.0f, hatOpacity)); }

    public int getCapeStyle() { return Math.floorMod(capeStyle, CAPE_STYLE_NAMES.length); }
    public String getCapeStyleName() { return Lang.pick(CAPE_STYLE_NAMES, Lang.CAPE_EN, capeStyle); }
    public int getCapeColor() { return capeColor & 0x00FFFFFF; }

    public int getSwordStyle() { return Math.floorMod(swordStyle, SWORD_STYLE_NAMES.length); }
    public String getSwordStyleName() { return Lang.pick(SWORD_STYLE_NAMES, Lang.SWORD_EN, swordStyle); }
    public int getSwordColor() { return swordColor & 0x00FFFFFF; }

    public int getAppleStyle() { return Math.floorMod(appleStyle, APPLE_STYLE_NAMES.length); }
    public int getArmorStyle() { return Math.floorMod(armorStyle, ARMOR_STYLE_NAMES.length); }
    public String getAppleStyleName() { return Lang.pick(APPLE_STYLE_NAMES, Lang.APPLE_EN, appleStyle); }
    public int getAppleColor() { return appleColor & 0x00FFFFFF; }

    public int getSwingStyle() { return Math.floorMod(swingStyle, SWING_STYLE_NAMES.length); }
    public String getSwingStyleName() { return SWING_STYLE_NAMES[getSwingStyle()]; }
    public float getHandDistance() { return Math.max(0.0f, Math.min(0.65f, handDistance)); }
    public float getHandScale() { return Math.max(0.50f, Math.min(1.0f, handScale)); }
    public int getAmbientParticleCount() { return Math.max(0, Math.min(100, ambientParticleCount)); }

    public int getTargetEspStyle() { return Math.floorMod(targetEspStyle, TARGET_ESP_STYLE_NAMES.length); }
    public String getTargetEspStyleName() { return Lang.pick(TARGET_ESP_STYLE_NAMES, Lang.TARGET_ESP_EN, targetEspStyle); }
    public int getKillEffectStyle() { return Math.floorMod(killEffectStyle, KILL_EFFECT_STYLE_NAMES.length); }
    public String getKillEffectStyleName() { return Lang.pick(KILL_EFFECT_STYLE_NAMES, Lang.KILL_EFFECT_EN, killEffectStyle); }

    public int getFogColor() { return fogColor & 0x00FFFFFF; }
    public String getTimeModeName() { return Lang.pick(TIME_MODE_NAMES, Lang.TIME_MODE_EN, timeMode); }
    public int getPaletteStart() { return blockColorStart & 0x00FFFFFF; }
    public int getPaletteEnd() { return blockColorEnd & 0x00FFFFFF; }
    public int getHitColor() { return hitColorArgb & 0x00FFFFFF; }

    public int getParticleStyle() { return Math.floorMod(particleStyle, PARTICLE_STYLE_NAMES.length); }
    public String getParticleStyleName() { return Lang.pick(PARTICLE_STYLE_NAMES, Lang.PARTICLE_STYLE_EN, particleStyle); }
    public int getParticleColor() { return particleColor & 0x00FFFFFF; }
    public int getTargetEspColor() { return targetEspColor & 0x00FFFFFF; }
    public int getKillEffectColor() { return killEffectColor & 0x00FFFFFF; }
    public float getTargetEspGlow() { return Math.max(0f, Math.min(1f, targetEspGlow)); }
    public int getTrailColor() { return trailColor & 0x00FFFFFF; }
    public int getHitEffectStyle() { return Math.floorMod(hitEffectStyle, HIT_EFFECT_NAMES.length); }
    public String getHitEffectStyleName() { return Lang.pick(HIT_EFFECT_NAMES, Lang.HIT_EFFECT_EN, hitEffectStyle); }
    public int getHitCrystalCount() { return Math.max(0, Math.min(20, hitCrystalCount)); }

    public String getOptPresetName() { return Lang.pick(OPT_PRESET_NAMES, Lang.OPT_PRESET_EN, optPreset); }
    public String getVanillaParticlesName() { return Lang.pick(VANILLA_PARTICLES_NAMES, Lang.VANILLA_PARTICLES_EN, vanillaParticlesMode); }
    public String getVisualQualityName() { return Lang.pick(VISUAL_QUALITY_NAMES, Lang.VISUAL_QUALITY_EN, visualQuality); }

    public static SnowlessConfig load() {
        if (Files.exists(FILE)) {
            try {
                String json = Files.readString(FILE);
                JsonObject data = GSON.fromJson(json, JsonObject.class);
                SnowlessConfig cfg = GSON.fromJson(data, SnowlessConfig.class);
                if (cfg != null) {
                    if (cfg.localMist) cfg.customFog = false;
                    if (cfg.itemSlots==null) cfg.itemSlots=new java.util.HashMap<>();
                    if (cfg.swingKeys==null || cfg.swingKeys.length!=5 ||
                            java.util.Arrays.stream(cfg.swingKeys).anyMatch(k->k==null || k.length!=6))
                        cfg.swingKeys=new float[5][6];
                    if (cfg.leftHand == null) cfg.leftHand = new HandPlacement();
                    if (cfg.rightHand == null) cfg.rightHand = new HandPlacement();
                    if (cfg.leftItem == null) cfg.leftItem = new HandPlacement();
                    if (cfg.rightItem == null) cfg.rightItem = new HandPlacement();
                    for (HandPlacement p : new HandPlacement[]{cfg.leftHand, cfg.rightHand, cfg.leftItem, cfg.rightItem})
                        p.set(p.x, p.y, p.depth);
                    if (cfg.keyGui <= 0) cfg.keyGui = GLFW.GLFW_KEY_RIGHT_SHIFT;
                    if (cfg.keyImpact <= 0) cfg.keyImpact = GLFW.GLFW_KEY_G;
                    if (cfg.keyCursor <= 0) cfg.keyCursor = GLFW.GLFW_KEY_H;
                    if (cfg.keyInspect <= 0) cfg.keyInspect = GLFW.GLFW_KEY_V;
                    if (cfg.keySwap <= 0) cfg.keySwap = GLFW.GLFW_KEY_R;
                    if (cfg.keyZoom <= 0) cfg.keyZoom = GLFW.GLFW_KEY_C;
                    if (cfg.keyCrushAura <= 0) cfg.keyCrushAura = GLFW.GLFW_KEY_X;
                    if (cfg.keyTargetCd <= 0) cfg.keyTargetCd = GLFW.GLFW_KEY_LEFT_ALT;
                    if (cfg.keyTargetInv <= 0) cfg.keyTargetInv = GLFW.GLFW_KEY_B;
                    if (cfg.keyAdvisor <= 0) cfg.keyAdvisor = GLFW.GLFW_KEY_GRAVE_ACCENT;
                    if (cfg.keyXray <= 0) cfg.keyXray = GLFW.GLFW_KEY_K;


                    if ((cfg.uiAccentColor & 0x00FFFFFF) == 0) cfg.uiAccentColor = 0xFF3B82FF;
                    if (cfg.menuGlassColor == 0) cfg.menuGlassColor = 0xDC0C0F16;
                    if (!data.has("handGradient") && cfg.handOutline) cfg.handGradient = false;
                    if (cfg.handOutlineColor == 0) cfg.handOutlineColor = 0xFF52D0FF;
                    if (cfg.handOutlineWidth < 0.8f || cfg.handOutlineWidth > 4.0f) cfg.handOutlineWidth = 1.6f;
                    if (cfg.weatherIntensity < 0.25f || cfg.weatherIntensity > 1.50f) cfg.weatherIntensity = 0.85f;
                    if (cfg.hudGlobalScale < 0.55f || cfg.hudGlobalScale > 1.35f) cfg.hudGlobalScale = 1.0f;
                    if (cfg.videoSaturation < 0.0f || cfg.videoSaturation > 2.20f) cfg.videoSaturation = 1.35f;
                    if (cfg.videoContrast < 0.60f || cfg.videoContrast > 1.50f) cfg.videoContrast = 1.04f;
                    if (cfg.videoBrightness < 0.65f || cfg.videoBrightness > 1.45f) cfg.videoBrightness = 1.02f;

                    if (cfg.widgetWatermark == null) cfg.widgetWatermark = new HudWidgetConfig(true, 0.012f, 0.015f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetHotkeys == null) cfg.widgetHotkeys = new HudWidgetConfig(true, 0.012f, 0.135f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetCooldowns == null) cfg.widgetCooldowns = new HudWidgetConfig(true, 0.340f, 0.015f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetPotions == null) cfg.widgetPotions = new HudWidgetConfig(true, 0.985f, 0.015f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetTargetHud == null) cfg.widgetTargetHud = new HudWidgetConfig(true, 0.015f, 0.400f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetAdvisor == null) cfg.widgetAdvisor = new HudWidgetConfig(true, 0.500f, 0.620f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetTargetCooldowns == null) cfg.widgetTargetCooldowns = new HudWidgetConfig(true, 0.015f, 0.560f, 1.0f, 0xCC3B82FF);
                    if (cfg.widgetKeyboard == null) cfg.widgetKeyboard = keyboardDefaults();
                    if (cfg.widgetPhantom == null) cfg.widgetPhantom = phantomDefaults();
                    if (cfg.widgetPhantom.material<0) cfg.widgetPhantom.material=3;
                    if (cfg.widgetWarden == null) cfg.widgetWarden = new HudWidgetConfig(true, 0.015f, 0.35f, 1.0f, 0xCC3B82FF);

                    cfg.impactPreset = Math.floorMod(cfg.impactPreset, IMPACT_PRESET_NAMES.length);
                    if (cfg.impactSmooth < 0.20f) cfg.impactSmooth = 0.82f;
                    if (cfg.impactSens < 0.50f) cfg.impactSens = 1.25f;
                    cfg.impactReactionMs = Math.max(0, Math.min(250, cfg.impactReactionMs));
                    if (cfg.impactRange < 3.0f) cfg.impactRange = 4.4f;
                    if (cfg.impactFov < 30.0f) cfg.impactFov = 120.0f;
                    if (cfg.impactOverrideThreshold < 15.0f) cfg.impactOverrideThreshold = 58.0f;
                    if (cfg.impactCritMinCd < 0.90f || cfg.impactCritMinCd > 1.00f) cfg.impactCritMinCd = 0.91f;

                    if (cfg.crushAuraFov < 15.0f || cfg.crushAuraFov > 75.0f) cfg.crushAuraFov = 32.0f;
                    if (cfg.crushAuraRange < 2.50f || cfg.crushAuraRange > 3.00f) cfg.crushAuraRange = 2.90f;
                    cfg.crushAuraMinCd = Math.max(0.0f, Math.min(1.0f, cfg.crushAuraMinCd));
                    if (cfg.zoomFovFactor < 0.05f || cfg.zoomFovFactor > 0.60f) cfg.zoomFovFactor = 0.25f;
                    if (cfg.hatOpacity < 0.15f) cfg.hatOpacity = 0.85f;
                    if (cfg.handScale < 0.50f) cfg.handScale = 0.80f;
                    cfg.inspectDistance = cfg.getInspectDistance();
                    cfg.inspectAngle = Math.clamp(cfg.inspectAngle, 0f, 360f);
                    cfg.inspectSpeed = Math.clamp(cfg.inspectSpeed, .25f, 3f);
                    if (cfg.wingsScale < 0.55f) cfg.wingsScale = 1.0f;
                    if (cfg.landingWaveRadius < 1.0f) cfg.landingWaveRadius = 3.0f;
                    if (cfg.landingWaveOpacity < 0.15f) cfg.landingWaveOpacity = 0.75f;
                    if (cfg.fogEndPct < 0.30f) cfg.fogEndPct = 0.92f;
                    if (cfg.entityDistancePct < 0.25f) cfg.entityDistancePct = 0.85f;
                    if (cfg.autoTotemHealth < 2.0f) cfg.autoTotemHealth = 7.0f;
                    if (cfg.trailHologramInterval < 0.15f) cfg.trailHologramInterval = 0.35f;
                    if (cfg.snowStepVolume < 0.05f) cfg.snowStepVolume = 0.24f;
                    if (cfg.hitSoundVolume < 0.05f) cfg.hitSoundVolume = 0.45f;
                    if (cfg.preferredTotemName == null) cfg.preferredTotemName = "";
                    cfg.hitCrystalCount = Math.max(0, Math.min(20, cfg.hitCrystalCount));
                    cfg.ambientParticleCount = Math.max(0, Math.min(100, cfg.ambientParticleCount));
                    if (!data.has("skyClouds")) cfg.skyMode = SKY_WEATHER;
                    cfg.upgradeTheme();
                    return cfg;
                }
            } catch (Exception ignored) {}
        }
        SnowlessConfig cfg = new SnowlessConfig();
        cfg.upgradeTheme();
        cfg.save();
        return cfg;
    }

    /** Один раз переводит палитру на основную тему «Рябина»; дальше выбор темы остаётся за игроком. */
    private void upgradeTheme() {
        if (themeVersion >= THEME_VERSION) return;
        themeVersion = THEME_VERSION;
        applyTheme(THEME_ROWAN);
    }

    public static final class Accessory {
        public float x,y,z,pitch,yaw,roll, scale=1, speed=1, amplitude=1, damping=1;
        public float intensity=.8f;
        public int first,second,third, material;
        public String model="", texture="";
    }

    private java.util.Map<Integer,Accessory> accessories=new java.util.HashMap<>();
    private java.util.Map<String,JsonObject> outfits=new java.util.HashMap<>();
    private transient String serverKey;
    private transient JsonObject beforeServer, joinedOutfit;
    public Accessory accessory(int slot,int style) {
        return accessories.computeIfAbsent(slot*1000+style,k->new Accessory());
    }
    public void resetAccessory(int slot,int style) {
        accessories.remove(slot*1000+style);
        save();
    }
    private static final String[] OUTFIT_KEYS={
        "wingsStyle", "hatStyle", "capeStyle", "kaguneStyle", "swordStyle", "appleStyle", "armorStyle", "wingsColor", "hatColor", "capeColor", "kaguneColor", "swordColor", "appleColor", "wingsScale", "hatOpacity", "trailColor", "particleColor", "playerTrail", "trailMode", "trailParticleShape", "trailHologramInterval", "whiteCrystals", "particleStyle", "ambientParticleCount", "accessories"
    };
    private JsonObject captureOutfit() {
        JsonObject all=GSON.toJsonTree(this).getAsJsonObject(), result=new JsonObject();
        for(String key:OUTFIT_KEYS) {
            // Save the underlying outfit, keeping temporary graphics overrides out of it.
            var source=templateBackup!=null && templateBackup.has(key) ? templateBackup : all;
            if(source.has(key)) result.add(key,source.get(key));
        }
        return result;
    }
    private void wear(JsonObject data) {
        SnowlessConfig other=GSON.fromJson(data,SnowlessConfig.class);
        wingsStyle=other.wingsStyle;
        hatStyle=other.hatStyle;
        capeStyle=other.capeStyle;
        kaguneStyle=other.kaguneStyle;
        swordStyle=other.swordStyle;
        appleStyle=other.appleStyle;
        armorStyle=other.armorStyle;
        wingsColor=other.wingsColor;
        hatColor=other.hatColor;
        capeColor=other.capeColor;
        kaguneColor=other.kaguneColor;
        swordColor=other.swordColor;
        appleColor=other.appleColor;
        wingsScale=other.wingsScale;
        hatOpacity=other.hatOpacity;
        trailColor=other.trailColor;
        particleColor=other.particleColor;
        if(templateBackup==null) {
            playerTrail=other.playerTrail;
            whiteCrystals=other.whiteCrystals;
            ambientParticleCount=other.ambientParticleCount;
        } else {
            templateBackup.addProperty("playerTrail",other.playerTrail);
            templateBackup.addProperty("whiteCrystals",other.whiteCrystals);
            templateBackup.addProperty("ambientParticleCount",other.ambientParticleCount);
        }
        trailMode=other.trailMode;
        trailParticleShape=other.trailParticleShape;
        trailHologramInterval=other.trailHologramInterval;
        particleStyle=other.particleStyle;
        accessories=other.accessories;
    }
    public void enterServer(String address) {
        leaveServer();
        joinedOutfit=captureOutfit();
        if(address==null || address.isBlank()) return;
        serverKey=address.trim().toLowerCase(java.util.Locale.ROOT);
        if(outfits.containsKey(serverKey)) {
            beforeServer=captureOutfit();
            wear(outfits.get(serverKey));
        }
    }
    public boolean onServer() { return serverKey!=null; }
    public boolean hasOutfit() { return serverKey!=null && outfits.containsKey(serverKey); }
    public void storeOutfit() {
        if(serverKey==null) return;
        if(beforeServer==null) beforeServer=joinedOutfit;
        outfits.put(serverKey,captureOutfit());
        save();
    }
    public void removeOutfit() {
        if(serverKey==null) return;
        outfits.remove(serverKey);
        if(beforeServer!=null) wear(beforeServer);
        beforeServer=null;
        save();
    }
    public void leaveServer() {
        if(beforeServer!=null) wear(beforeServer);
        beforeServer=null;
        serverKey=null;
    }

    public void save() {
        if (optPreset==4) customPerformance=new PerformanceSettings(this);
        try {
            Files.createDirectories(FILE.getParent());
            JsonObject data=GSON.toJsonTree(this).getAsJsonObject();
            if(beforeServer!=null) beforeServer.entrySet().forEach(e->{
                var target=templateBackup!=null && templateBackup.has(e.getKey())
                        ? data.getAsJsonObject("templateBackup") : data;
                target.add(e.getKey(),e.getValue());
            });
            Files.writeString(FILE, GSON.toJson(data));
        } catch (IOException ignored) {}
    }
}
