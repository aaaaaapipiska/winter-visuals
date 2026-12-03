package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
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
    private static Category lastCategory = Category.VISUALS;

    private enum Category {
        VISUALS("Визуалы"),
        IMPACT("Impact Mode"),
        HELPER("Помощь"),
        COSMETICS("Косметика"),
        OPTIMIZATION("FPS"),
        RENDER("Рендер"),
        WORLD("Мир"),
        HUD("Интерфейс"),
        BINDS("Бинды"),
        MENU("Меню");

        final String title;
        Category(String title) { this.title = title; }
    }

    private enum ItemType { TOGGLE, COLOR, PALETTE, MODE, SLIDER, PRESET, BIND }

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

        IntSupplier keyGetter;
        IntConsumer keySetter;

        float toggleAnim;
        float hoverAnim;
        float activeAnim;
        float clickPulse;
        float sliderDisplay;
        float lastTrackX, lastTrackW;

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

        static ModuleItem bind(String name, Category cat, IntSupplier keyGet, IntConsumer keySet) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.BIND);
            m.keyGetter = keyGet;
            m.keySetter = keySet;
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
    private static final float CARD_H = 26.0f;
    private static final float CARD_GAP = 5.0f;

    private final List<ModuleItem> modules = new ArrayList<>();
    private final float[] catHover = new float[Category.values().length];

    private Category selectedCategory = lastCategory;
    private Category outgoingCategory = null;
    private float outgoingScrollY = 0f;
    private float tabAnim = 1f;
    private float slideDir = 1f;
    private float sidebarPillIndex = lastCategory.ordinal();
    private float cosmeticTabAnim = activeCosmeticTab;
    private float cosmeticColorRing = 0f;

    private ModuleItem draggingSlider = null;
    private ModuleItem listeningBind = null;
    private boolean draggingCosmeticSlider = false;
    private boolean draggingCharacter = false;
    private float lastCosmSliderX = 0f, lastCosmSliderW = 1f;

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

    public static boolean isCosmeticsTabOpen() {
        return lastCategory == Category.COSMETICS;
    }

    private float[] computeLayout() {
        boolean sideMode = SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.menuCameraTurn;
        float panelW = sideMode
                ? Math.max(246f, Math.min(340f, this.width * 0.49f))
                : Math.min(388f, this.width - 24f);
        float panelH = Math.min(276f, this.height - 14f);
        float margin = Math.max(10f, this.width * 0.022f);
        float px = sideMode ? (this.width - panelW - margin) : (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;
        float sideW = Math.min(84f, panelW * 0.275f);
        float headerH = 27f;
        return new float[]{px, py, panelW, panelH, sideW, headerH};
    }

    private void initModules() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        // 1. Визуалы
        modules.add(ModuleItem.toggle("Тропа за игроком", Category.VISUALS,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); }));
        modules.add(ModuleItem.mode("Режим тропы", Category.VISUALS,
                () -> { c.trailMode = (c.trailMode + 1) % SnowlessConfig.TRAIL_MODE_NAMES.length; c.save(); },
                c::getTrailModeName));
        modules.add(ModuleItem.color("Цвет тропы", Category.VISUALS, SnowlessConfig.TRAIL_COLORS,
                () -> Math.floorMod(c.trailColorIndex, SnowlessConfig.TRAIL_COLORS.length),
                idx -> { c.trailColorIndex = idx; c.save(); },
                c::getTrailColorName));
        modules.add(ModuleItem.slider("Частота голограмм", Category.VISUALS,
                () -> (c.getTrailHologramInterval() - 0.15f) / 1.35f,
                t -> c.trailHologramInterval = 0.15f + (float) t * 1.35f,
                () -> String.format(Locale.US, "%.2fс", c.getTrailHologramInterval())));
        modules.add(ModuleItem.mode("Частицы тропы", Category.VISUALS,
                () -> { c.trailParticleShape = (c.trailParticleShape + 1) % SnowlessConfig.TRAIL_PARTICLE_NAMES.length; c.save(); },
                c::getTrailParticleShapeName));
        modules.add(ModuleItem.toggle("Target ESP", Category.VISUALS,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(ModuleItem.mode("Стиль Target ESP", Category.VISUALS,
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
        modules.add(ModuleItem.toggle("Волна приземления", Category.VISUALS,
                () -> c.landingWave, v -> { c.landingWave = v; c.save(); }));
        modules.add(ModuleItem.slider("Дальность волны", Category.VISUALS,
                () -> (c.getLandingWaveRadius() - 1.0f) / 5.0f,
                t -> c.landingWaveRadius = 1.0f + (float) t * 5.0f,
                () -> String.format(Locale.US, "%.1f бл", c.getLandingWaveRadius())));
        modules.add(ModuleItem.slider("Яркость волны", Category.VISUALS,
                () -> (c.getLandingWaveOpacity() - 0.15f) / 0.85f,
                t -> c.landingWaveOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getLandingWaveOpacity() * 100f) + "%"));
        modules.add(ModuleItem.color("Цвет волны", Category.VISUALS, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.landingWaveColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.landingWaveColorIndex = idx; c.save(); },
                c::getLandingWaveColorName));
        modules.add(ModuleItem.slider("Гемы при ударе", Category.VISUALS,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? "Выкл" : c.getHitCrystalCount() + " шт"));
        modules.add(ModuleItem.toggle("Осмотр камеры", Category.VISUALS,
                () -> c.inspectCamera, v -> { c.inspectCamera = v; c.save(); }));
        modules.add(ModuleItem.slider("Сила зума", Category.VISUALS,
                () -> (0.60f - c.getZoomFovFactor()) / 0.48f,
                t -> c.zoomFovFactor = 0.60f - (float) t * 0.48f,
                () -> String.format(Locale.US, "%.1fx", 1.0f / c.getZoomFovFactor())));

        // 2. Impact Mode
        modules.add(ModuleItem.toggle("Включить Impact Mode", Category.IMPACT,
                ImpactModeController::isEnabled, v -> {
                    if (v != ImpactModeController.isEnabled()) {
                        ImpactModeController.toggle(MinecraftClient.getInstance());
                    }
                }));
        modules.add(ModuleItem.preset("Рекоменд. настройки", Category.IMPACT,
                () -> c.applyImpactPreset((c.impactPreset + 1) % SnowlessConfig.IMPACT_PRESET_NAMES.length),
                c::getImpactPresetName));
        modules.add(ModuleItem.toggle("Панель слева сверху", Category.IMPACT,
                () -> c.impactOverlayHud, v -> { c.impactOverlayHud = v; c.save(); }));
        modules.add(ModuleItem.slider("Скорость доводки", Category.IMPACT,
                () -> (c.getImpactSmooth() - 0.20f) / 0.80f,
                t -> c.impactSmooth = 0.20f + (float) t * 0.80f,
                () -> Math.round(c.getImpactSmooth() * 100f) + "%"));
        modules.add(ModuleItem.slider("Сенса / резкость", Category.IMPACT,
                () -> (c.getImpactSens() - 0.50f) / 2.00f,
                t -> c.impactSens = 0.50f + (float) t * 2.00f,
                () -> String.format(Locale.US, "%.2fx", c.getImpactSens())));
        modules.add(ModuleItem.slider("Реакция (задержка)", Category.IMPACT,
                () -> c.getImpactReactionMs() / 250.0,
                t -> c.impactReactionMs = (int) Math.round(t * 250.0),
                () -> c.getImpactReactionMs() == 0 ? "0 мс" : c.getImpactReactionMs() + " мс"));
        modules.add(ModuleItem.slider("Дистанция", Category.IMPACT,
                () -> (c.getImpactRange() - 3.0f) / 3.0f,
                t -> c.impactRange = 3.0f + (float) t * 3.0f,
                () -> String.format(Locale.US, "%.1f бл", c.getImpactRange())));
        modules.add(ModuleItem.slider("Сектор FOV (90°+)", Category.IMPACT,
                () -> (c.getImpactFov() - 30.0f) / 150.0f,
                t -> c.impactFov = 30.0f + (float) t * 150.0f,
                () -> Math.round(c.getImpactFov()) + "°"));
        modules.add(ModuleItem.slider("Порог срыва мышью", Category.IMPACT,
                () -> (c.getImpactOverrideThreshold() - 15.0f) / 105.0f,
                t -> c.impactOverrideThreshold = 15.0f + (float) t * 105.0f,
                () -> String.valueOf(Math.round(c.getImpactOverrideThreshold()))));
        modules.add(ModuleItem.toggle("Автоудар (комбо)", Category.IMPACT,
                () -> c.impactAutoAttack, v -> { c.impactAutoAttack = v; c.save(); }));
        modules.add(ModuleItem.toggle("Автокрит (в прыжке)", Category.IMPACT,
                () -> c.impactAutoCrit, v -> { c.impactAutoCrit = v; c.save(); }));
        modules.add(ModuleItem.toggle("Перекрит (после хита)", Category.IMPACT,
                () -> c.impactRecrit, v -> { c.impactRecrit = v; c.save(); }));
        modules.add(ModuleItem.toggle("Анти-бот (Tab-лист)", Category.IMPACT,
                () -> c.impactAntiBot, v -> { c.impactAntiBot = v; c.save(); }));
        modules.add(ModuleItem.toggle("Живой шум (Perlin)", Category.IMPACT,
                () -> c.impactOrganicNoise, v -> { c.impactOrganicNoise = v; c.save(); }));
        modules.add(ModuleItem.toggle("Проверка стен (3 т.)", Category.IMPACT,
                () -> c.impactWallCheck, v -> { c.impactWallCheck = v; c.save(); }));
        modules.add(ModuleItem.toggle("Пауза при еде/щите", Category.IMPACT,
                () -> c.impactPauseOnUse, v -> { c.impactPauseOnUse = v; c.save(); }));
        modules.add(ModuleItem.toggle("Окно нокбэка", Category.IMPACT,
                () -> c.impactKnockbackPause, v -> { c.impactKnockbackPause = v; c.save(); }));

        // 3. Помощь новичкам, Crush Aura и FunTime
        modules.add(ModuleItem.toggle("Crush Aura", Category.HELPER,
                CrushAuraController::isEnabled, v -> {
                    if (v != CrushAuraController.isEnabled()) {
                        CrushAuraController.toggle(MinecraftClient.getInstance());
                    }
                }));
        modules.add(ModuleItem.slider("Crush FOV", Category.HELPER,
                () -> (c.getCrushAuraFov() - 15.0f) / 60.0f,
                t -> c.crushAuraFov = 15.0f + (float) t * 60.0f,
                () -> Math.round(c.getCrushAuraFov()) + "°"));
        modules.add(ModuleItem.slider("Crush дистанция", Category.HELPER,
                () -> (c.getCrushAuraRange() - 2.50f) / 0.50f,
                t -> c.crushAuraRange = 2.50f + (float) t * 0.50f,
                () -> String.format(Locale.US, "%.2f бл", c.getCrushAuraRange())));
        modules.add(ModuleItem.slider("Crush мин. КД", Category.HELPER,
                () -> c.getCrushAuraMinCd(),
                t -> c.crushAuraMinCd = (float) t,
                () -> Math.round(c.getCrushAuraMinCd() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Crush MoveFix", Category.HELPER,
                () -> c.crushAuraMoveFix, v -> { c.crushAuraMoveFix = v; c.save(); }));
        modules.add(ModuleItem.toggle("Crush проверка стен", Category.HELPER,
                () -> c.crushAuraWallCheck, v -> { c.crushAuraWallCheck = v; c.save(); }));
        modules.add(ModuleItem.toggle("Crush не сбивать крит", Category.HELPER,
                () -> c.crushAuraSmartCrit, v -> { c.crushAuraSmartCrit = v; c.save(); }));
        modules.add(ModuleItem.toggle("Авто-крит (зажми ЛКМ)", Category.HELPER,
                () -> c.autoCritHold, v -> { c.autoCritHold = v; c.save(); }));
        modules.add(ModuleItem.toggle("Ждать падения (криты)", Category.HELPER,
                () -> c.smartCrits, v -> { c.smartCrits = v; c.save(); }));
        modules.add(ModuleItem.toggle("Предикт лука / арб.", Category.HELPER,
                () -> c.bowTrajectory, v -> { c.bowTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("Дымный след стрел", Category.HELPER,
                () -> c.arrowSmokeTrail, v -> { c.arrowSmokeTrail = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет дыма стрел", Category.HELPER, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.arrowSmokeColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.arrowSmokeColorIndex = idx; c.save(); },
                c::getArrowSmokeColorName));
        modules.add(ModuleItem.toggle("Предикт зелий + зона", Category.HELPER,
                () -> c.potionTrajectory, v -> { c.potionTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("Предметы FunTime", Category.HELPER,
                () -> c.funtimeHelpers, v -> { c.funtimeHelpers = v; c.save(); }));
        modules.add(ModuleItem.toggle("Траектория перла", Category.HELPER,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("След чужих перлов", Category.HELPER,
                () -> c.pearlTrails, v -> { c.pearlTrails = v; c.save(); }));
        modules.add(ModuleItem.toggle("Авто-тотем (колесо)", Category.HELPER,
                () -> c.autoTotem, v -> { c.autoTotem = v; c.save(); }));
        modules.add(ModuleItem.slider("Порог авто-тотема", Category.HELPER,
                () -> (c.getAutoTotemHealth() - 2.0f) / 14.0f,
                t -> c.autoTotemHealth = 2.0f + (float) t * 14.0f,
                () -> Math.round(c.getAutoTotemHealth()) + " HP"));
        modules.add(ModuleItem.toggle("Тотем при падении", Category.HELPER,
                () -> c.autoTotemOnFall, v -> { c.autoTotemOnFall = v; c.save(); }));
        modules.add(ModuleItem.toggle("Автобег", Category.HELPER,
                () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // 4. Оптимизация и FPS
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
        modules.add(ModuleItem.toggle("Отсечение за спиной", Category.OPTIMIZATION,
                () -> c.frustumCulling, v -> { c.frustumCulling = v; c.save(); }));
        modules.add(ModuleItem.toggle("Скрыть за стенами", Category.OPTIMIZATION,
                () -> c.occlusionCulling, v -> { c.occlusionCulling = v; c.save(); }));
        modules.add(ModuleItem.slider("Дальность мобов", Category.OPTIMIZATION,
                () -> (c.entityDistancePct - 0.25f) / 0.75f,
                t -> { c.entityDistancePct = 0.25f + (float) t * 0.75f; c.syncMinecraftVideoOptions(); },
                () -> Math.round(c.entityDistancePct * 100f) + "%"));
        modules.add(ModuleItem.mode("Детализация 3D", Category.OPTIMIZATION,
                () -> { c.visualQuality = (c.visualQuality + 1) % SnowlessConfig.VISUAL_QUALITY_NAMES.length; c.save(); },
                c::getVisualQualityName));
        modules.add(ModuleItem.mode("Частицы игры", Category.OPTIMIZATION,
                () -> { c.vanillaParticlesMode = (c.vanillaParticlesMode + 1) % SnowlessConfig.VANILLA_PARTICLES_NAMES.length; c.syncMinecraftVideoOptions(); c.save(); },
                c::getVanillaParticlesName));
        modules.add(ModuleItem.toggle("Тени сущностей", Category.OPTIMIZATION,
                () -> c.entityShadows, v -> { c.entityShadows = v; c.syncMinecraftVideoOptions(); c.save(); }));
        modules.add(ModuleItem.toggle("Облака Minecraft", Category.OPTIMIZATION,
                () -> c.vanillaClouds, v -> { c.vanillaClouds = v; c.syncMinecraftVideoOptions(); c.save(); }));
        modules.add(ModuleItem.slider("Сглаживание биомов", Category.OPTIMIZATION,
                () -> c.biomeBlend / 4.0,
                t -> { c.biomeBlend = (int) Math.round(t * 4.0); c.syncMinecraftVideoOptions(); },
                () -> c.biomeBlend == 0 ? "Выкл" : c.biomeBlend + "x"));

        // 5. Рендер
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

        // 6. Мир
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

        // 7. Интерфейс
        modules.add(ModuleItem.toggle("HUD и Target HUD", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
        modules.add(ModuleItem.toggle("Watermark (инфо)", Category.HUD,
                () -> c.hudWatermark, v -> { c.hudWatermark = v; c.save(); }));
        modules.add(ModuleItem.toggle("Список Hotkeys", Category.HUD,
                () -> c.hudHotkeys, v -> { c.hudHotkeys = v; c.save(); }));
        modules.add(ModuleItem.toggle("Список Cooldowns", Category.HUD,
                () -> c.hudCooldowns, v -> { c.hudCooldowns = v; c.save(); }));
        modules.add(ModuleItem.toggle("Эффекты зелий", Category.HUD,
                () -> c.hudPotions, v -> { c.hudPotions = v; c.save(); }));
        modules.add(ModuleItem.toggle("Панель Impact слева", Category.HUD,
                () -> c.impactOverlayHud, v -> { c.impactOverlayHud = v; c.save(); }));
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
        modules.add(ModuleItem.toggle("Кастом сердца", Category.HUD,
                () -> c.customHearts, v -> { c.customHearts = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет сердец", Category.HUD, SnowlessConfig.HEART_COLORS,
                () -> Math.floorMod(c.heartColorIndex, SnowlessConfig.HEART_COLORS.length),
                idx -> { c.heartColorIndex = idx; c.save(); },
                c::getHeartColorName));
        modules.add(ModuleItem.toggle("Кастом голод", Category.HUD,
                () -> c.customHunger, v -> { c.customHunger = v; c.save(); }));
        modules.add(ModuleItem.color("Цвет голода", Category.HUD, SnowlessConfig.HUNGER_COLORS,
                () -> Math.floorMod(c.hungerColorIndex, SnowlessConfig.HUNGER_COLORS.length),
                idx -> { c.hungerColorIndex = idx; c.save(); },
                c::getHungerColorName));
        modules.add(ModuleItem.toggle("Насыщенность", Category.HUD,
                () -> c.showSaturation, v -> { c.showSaturation = v; c.save(); }));

        // 8. Бинды (переназначение клавиш прямо в меню)
        modules.add(ModuleItem.bind("Impact Mode", Category.BINDS,
                () -> c.keyImpact, k -> { c.keyImpact = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        modules.add(ModuleItem.bind("Crush Aura", Category.BINDS,
                () -> c.keyCrushAura, k -> { c.keyCrushAura = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        modules.add(ModuleItem.bind("Курсор (Панель Impact)", Category.BINDS,
                () -> c.keyCursor, k -> { c.keyCursor = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        modules.add(ModuleItem.bind("Открыть меню", Category.BINDS,
                () -> c.keyGui, k -> { c.keyGui = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        modules.add(ModuleItem.bind("Камера осмотра", Category.BINDS,
                () -> c.keyInspect, k -> { c.keyInspect = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        modules.add(ModuleItem.bind("Колесо свапа", Category.BINDS,
                () -> c.keySwap, k -> { c.keySwap = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));
        modules.add(ModuleItem.bind("Зум", Category.BINDS,
                () -> c.keyZoom, k -> { c.keyZoom = k; c.save(); SnowlessClient.applyKeybindsFromConfig(); }));

        // 9. Меню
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
        listeningBind = null;
        outgoingCategory = searchQuery.isEmpty() ? selectedCategory : null;
        outgoingScrollY = scrollY;
        slideDir = (next.ordinal() >= selectedCategory.ordinal()) ? 1f : -1f;
        selectedCategory = next;
        lastCategory = next;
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
        listeningBind = null;
        draggingCosmeticSlider = false;
        draggingCharacter = false;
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
            openAnim = Math.max(0f, openAnim - dt * 10.5f);
            if (openAnim <= 0.01f) {
                super.close();
                return;
            }
        } else {
            openAnim = Math.min(1f, openAnim + dt * 7.8f);
        }

        float ease = GlassUi.easeOutCubic(openAnim);
        float slideX = 14.0f * (1.0f - ease);

        if (tabAnim < 1f) {
            tabAnim = Math.min(1f, tabAnim + dt * 6.5f);
            if (tabAnim >= 1f) outgoingCategory = null;
        }
        float tabEase = GlassUi.easeOutCubic(tabAnim);

        sidebarPillIndex = GlassUi.smooth(sidebarPillIndex, selectedCategory.ordinal(), 18f, dt);
        cosmeticTabAnim = GlassUi.smooth(cosmeticTabAnim, activeCosmeticTab, 18f, dt);
        searchFocusAnim = GlassUi.smooth(searchFocusAnim, searchFocused ? 1f : 0f, 15f, dt);

        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;
        int accentBright = GlassUi.brighten(accent, 0.32f);
        int accentDark = GlassUi.darken(accent, 0.60f);

        float[] lay = computeLayout();
        float px = lay[0] + slideX;
        float py = lay[1];
        float panelW = lay[2];
        float panelH = lay[3];
        float sideW = lay[4];
        float headerH = lay[5];

        float contentX = px + sideW + 9f;
        float contentW = panelW - sideW - 18f;
        float cardsStartY = py + headerH + 6f;
        float viewportH = panelH - headerH - 12f;

        float searchW = Math.min(88f, contentW * 0.44f);
        float searchH = 16.5f;
        float searchX = px + panelW - searchW - 9f;
        float searchY = py + 5.2f;

        boolean isCosmeticsView = (selectedCategory == Category.COSMETICS && searchQuery.isEmpty());
        List<ModuleItem> visible = isCosmeticsView ? List.of() : getModulesFor(selectedCategory, searchQuery);

        float totalListH = visible.size() * CARD_H + Math.max(0, visible.size() - 1) * CARD_GAP + 6f;
        float maxScroll = isCosmeticsView ? 0f : Math.max(0f, totalListH - viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        float prevScroll = scrollY;
        scrollY = GlassUi.smooth(scrollY, targetScrollY, 18f, dt);

        boolean scrolling = Math.abs(scrollY - prevScroll) > 0.05f;
        float targetBarAlpha = (maxScroll > 1f) ? (scrolling ? 0.9f : 0.30f) : 0f;
        scrollBarAlpha = GlassUi.smooth(scrollBarAlpha, targetBarAlpha, 10f, dt);

        // Корпус меню (справа)
        GlassUi.drawSoftShadow(context, px, py, panelW, panelH, 11f, 10f, GlassUi.applyAlpha(0x7A000000, ease));
        GlassUi.drawRoundedGradient(context, px, py, panelW, panelH, 11f,
                GlassUi.applyAlpha(0xDE0C0F15, ease),
                GlassUi.applyAlpha(0xE8080A0F, ease));
        GlassUi.drawGlowCircle(context, px + 32f, py + 18f, 48f, GlassUi.applyAlpha(0x16000000 | accent, ease));
        GlassUi.drawRoundedOutline(context, px, py, panelW, panelH, 11f, 0.85f,
                GlassUi.applyAlpha(0x1EFFFFFF, ease));
        GlassUi.drawTopHighlight(context, px, py, panelW, 11f, GlassUi.applyAlpha(0x2AFFFFFF, ease));

        // Внутренний сайдбар
        GlassUi.drawRoundedGradient(context, px + 4.5f, py + 4.5f, sideW - 4.5f, panelH - 9f, 8f,
                GlassUi.applyAlpha(0x7C121620, ease),
                GlassUi.applyAlpha(0x7C0B0E15, ease));
        GlassUi.drawRoundedOutline(context, px + 4.5f, py + 4.5f, sideW - 4.5f, panelH - 9f, 8f, 0.65f,
                GlassUi.applyAlpha(0x10FFFFFF, ease));
        GlassUi.drawRoundedHorizontalGradient(context, contentX, py + headerH, contentW, 0.7f, 0f,
                GlassUi.applyAlpha(0x1EFFFFFF, ease), GlassUi.applyAlpha(0x04FFFFFF, ease));

        // Логотип
        GlassUi.drawGlowCircle(context, px + 14.5f, py + 15.0f, 7f, GlassUi.applyAlpha(0x46000000 | accent, ease));
        GlassUi.drawCircle(context, px + 14.5f, py + 15.0f, 2.5f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        GlassUi.drawText(context, this.textRenderer, "Snowless", px + 21.5f, py + 11.5f,
                GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.78f);

        // Вкладки категорий
        Category[] cats = Category.values();
        float catStartY = py + 28f;
        float footH = 15.5f;
        float footY = py + panelH - footH - 5.5f;
        float availCatH = Math.max(150f, footY - catStartY - 4f);
        float catStep = Math.min(20.0f, availCatH / cats.length);
        float catH = Math.min(17.5f, catStep - 1.6f);

        if (searchQuery.isEmpty()) {
            float pillY = catStartY + sidebarPillIndex * catStep;
            GlassUi.drawRoundedHorizontalGradient(context, px + 7.5f, pillY, sideW - 10.5f, catH, 5f,
                    GlassUi.applyAlpha(0x36000000 | accent, ease),
                    GlassUi.applyAlpha(0x10000000 | accent, ease));
            GlassUi.drawRoundedOutline(context, px + 7.5f, pillY, sideW - 10.5f, catH, 5f, 0.7f,
                    GlassUi.applyAlpha(0x44000000 | accent, ease));
            GlassUi.drawRoundedRect(context, px + 8.0f, pillY + 2.8f, 2.0f, catH - 5.6f, 1.0f,
                    GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        }

        for (int i = 0; i < cats.length; i++) {
            Category cat = cats[i];
            float cy = catStartY + i * catStep;
            boolean active = (cat == selectedCategory && searchQuery.isEmpty());
            boolean hovered = !closing && isInside(mouseX, mouseY, px + 7.5f, cy, sideW - 10.5f, catH);
            catHover[i] = GlassUi.smooth(catHover[i], hovered && !active ? 1f : 0f, 15f, dt);

            if (catHover[i] > 0.01f) {
                GlassUi.drawRoundedRect(context, px + 7.5f, cy, sideW - 10.5f, catH, 5f,
                        GlassUi.applyAlpha(0x14FFFFFF, ease * catHover[i]));
            }
            int textCol = GlassUi.lerpColor(0xFF8C96A8, 0xFFF7FAFF, active ? 1f : catHover[i] * 0.55f);
            GlassUi.drawText(context, this.textRenderer, cat.title, px + 14.0f, cy + (catH - 6.0f) * 0.5f,
                    GlassUi.applyAlpha(textCol, ease), 0.66f);
        }

        // Нижняя карточка профиля
        GlassUi.drawRoundedRect(context, px + 7.5f, footY, sideW - 10.5f, footH, 4.5f, GlassUi.applyAlpha(0x70161B25, ease));
        GlassUi.drawCircle(context, px + 13.5f, footY + footH * 0.5f, 2.1f, GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        MinecraftClient mc = MinecraftClient.getInstance();
        String nick = (mc != null && mc.getSession() != null) ? mc.getSession().getUsername() : "User";
        if (nick.length() > 8) nick = nick.substring(0, 8);
        GlassUi.drawText(context, this.textRenderer, nick, px + 19f, footY + 4.6f,
                GlassUi.applyAlpha(0xFFD6DEEC, ease), 0.63f);

        // Заголовок раздела + Поиск
        String headerTitle = searchQuery.isEmpty() ? selectedCategory.title : "Поиск";
        GlassUi.drawText(context, this.textRenderer, headerTitle, contentX + 1f, py + 9.5f,
                GlassUi.applyAlpha(0xFFF3F6FC, ease), 0.80f);

        int searchBg = GlassUi.lerpColor(0x88131720, 0xB81A202D, searchFocusAnim);
        int searchBorder = GlassUi.lerpColor(0x1CFFFFFF, 0x88000000 | accent, searchFocusAnim);
        GlassUi.drawRoundedRect(context, searchX, searchY, searchW, searchH, 4.5f, GlassUi.applyAlpha(searchBg, ease));
        GlassUi.drawRoundedOutline(context, searchX, searchY, searchW, searchH, 4.5f, 0.75f, GlassUi.applyAlpha(searchBorder, ease));
        boolean blink = searchFocused && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String searchText = searchQuery.isEmpty() && !searchFocused ? "Поиск..." : searchQuery + (blink ? "|" : "");
        GlassUi.drawText(context, this.textRenderer, searchText, searchX + 6f, searchY + 4.8f,
                GlassUi.applyAlpha(searchQuery.isEmpty() && !searchFocused ? 0xFF6B7488 : 0xFFF0F4FC, ease), 0.65f);

        // Рабочая область
        boolean inViewport = !closing && isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f);
        context.enableScissor(
                (int) (contentX - 2f),
                (int) (cardsStartY - 1f),
                (int) (px + panelW - 5f),
                (int) (py + panelH - 5f)
        );

        if (isCosmeticsView) {
            renderCosmeticsStudio(context, contentX, cardsStartY, contentW, viewportH, mouseX, mouseY, inViewport, ease * tabEase, dt, accent, accentBright, accentDark);
        } else {
            if (outgoingCategory != null && outgoingCategory != Category.COSMETICS && tabAnim < 0.99f) {
                float outAlpha = ease * (1f - tabEase);
                float outShiftY = -slideDir * 8f * tabEase;
                List<ModuleItem> outItems = getModulesFor(outgoingCategory, "");
                renderSingleColumnList(context, outItems, contentX, cardsStartY + outShiftY - outgoingScrollY,
                        cardsStartY, py + panelH, contentW - 4f, mouseX, mouseY, false, outAlpha, dt, accent, accentBright, accentDark, false);
            }

            float inAlpha = ease * tabEase;
            float inShiftY = slideDir * 10f * (1f - tabEase);
            renderSingleColumnList(context, visible, contentX, cardsStartY + inShiftY - scrollY,
                    cardsStartY, py + panelH, contentW - 4f, mouseX, mouseY, inViewport, inAlpha, dt, accent, accentBright, accentDark, true);
        }

        context.disableScissor();

        if (scrollBarAlpha > 0.01f && maxScroll > 1f) {
            float sbX = px + panelW - 6.5f;
            float sbW = 2.0f;
            float thumbRatio = Math.max(0.20f, viewportH / (viewportH + maxScroll));
            float thumbH = Math.max(18f, viewportH * thumbRatio);
            float thumbY = cardsStartY + (scrollY / maxScroll) * (viewportH - thumbH);
            GlassUi.drawRoundedRect(context, sbX, cardsStartY, sbW, viewportH, 1f, GlassUi.applyAlpha(0x16FFFFFF, ease * scrollBarAlpha));
            GlassUi.drawRoundedRect(context, sbX, thumbY, sbW, thumbH, 1f, GlassUi.applyAlpha(0xCC000000 | accentBright, ease * scrollBarAlpha));
        }

        if (SnowlessClient.CONFIG.menuCameraTurn) {
            String hint = "ЛКМ слева — вращать персонажа";
            float hw = GlassUi.getTextWidth(this.textRenderer, hint, 0.64f);
            float leftCenterX = Math.max(hw * 0.5f + 12f, lay[0] * 0.5f);
            float pillW = hw + 14f;
            float hy = this.height - 22f;
            GlassUi.drawRoundedRect(context, leftCenterX - pillW * 0.5f, hy, pillW, 14f, 4.5f, GlassUi.applyAlpha(0x780A0C12, ease));
            GlassUi.drawText(context, this.textRenderer, hint, leftCenterX - hw * 0.5f, hy + 4.0f,
                    GlassUi.applyAlpha(0xCC9BA6BA, ease), 0.64f);
        }
    }

    private void renderCosmeticsStudio(DrawContext context, float x, float y, float w, float h,
                                       int mouseX, int mouseY, boolean interactive, float alpha, float dt,
                                       int accent, int accentBright, int accentDark) {
        if (alpha <= 0.02f) return;
        SnowlessConfig c = SnowlessClient.CONFIG;

        float tabGap = 3f;
        float tabW = (w - tabGap * 4f) / 5f;
        float tabH = 18f;

        float pillX = x + cosmeticTabAnim * (tabW + tabGap);
        GlassUi.drawRoundedHorizontalGradient(context, pillX, y, tabW, tabH, 5f,
                GlassUi.applyAlpha(0x38000000 | accent, alpha),
                GlassUi.applyAlpha(0x18000000 | accent, alpha));
        GlassUi.drawRoundedOutline(context, pillX, y, tabW, tabH, 5f, 0.7f, GlassUi.applyAlpha(0x88000000 | accentBright, alpha));

        for (int t = 0; t < 5; t++) {
            float tx = x + t * (tabW + tabGap);
            boolean sel = (t == activeCosmeticTab);
            float tw = GlassUi.getTextWidth(this.textRenderer, COSMETIC_TAB_NAMES[t], 0.60f);
            GlassUi.drawText(context, this.textRenderer, COSMETIC_TAB_NAMES[t],
                    tx + (tabW - tw) * 0.5f, y + 6.0f,
                    GlassUi.applyAlpha(sel ? 0xFFFFFFFF : 0xFF8E98AB, alpha), 0.60f);
        }

        boolean hasExtraSlider = (activeCosmeticTab == 0 || activeCosmeticTab == 1);
        float bottomH = hasExtraSlider ? 46f : 28f;
        float barY = y + h - bottomH;

        float gridY = y + tabH + 6f;
        float gridAvailH = Math.max(76f, barY - gridY - 6f);
        float cardGap = 5.5f;
        float cardW = (w - cardGap * 2f) / 3f;
        float cardH = Math.min(58f, (gridAvailH - cardGap) * 0.5f);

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

        for (int i = 0; i < styleNames.length; i++) {
            float cx = x + (i % 3) * (cardW + cardGap);
            float cy = gridY + (i / 3) * (cardH + cardGap);

            boolean selected = (i == selectedStyle);
            boolean hovered = interactive && isInside(mouseX, mouseY, cx, cy, cardW, cardH);

            int bgTop = selected ? (0x3A000000 | GlassUi.darken(activeCosmRgb, 0.45f)) : (hovered ? 0xBA1A202D : 0x99131721);
            int bgBot = selected ? (0x5A000000 | GlassUi.darken(activeCosmRgb, 0.25f)) : 0xAA0E1118;
            int border = selected ? (0xCC000000 | activeCosmRgb) : (hovered ? 0x3AFFFFFF : 0x16FFFFFF);

            GlassUi.drawRoundedGradient(context, cx, cy, cardW, cardH, 7f,
                    GlassUi.applyAlpha(bgTop, alpha), GlassUi.applyAlpha(bgBot, alpha));
            GlassUi.drawRoundedOutline(context, cx, cy, cardW, cardH, 7f, selected ? 0.95f : 0.7f,
                    GlassUi.applyAlpha(border, alpha));

            float artCy = cy + (cardH - 13f) * 0.52f;
            if (selected) {
                GlassUi.drawGlowCircle(context, cx + cardW * 0.5f, artCy, 16f,
                        GlassUi.applyAlpha(0x42000000 | activeCosmRgb, alpha));
            }
            int artCol = (i == 0) ? 0xFF687286 : (0xFF000000 | activeCosmRgb);
            drawCosmeticPreviewArt(context, activeCosmeticTab, i, cx + cardW * 0.5f, artCy, GlassUi.applyAlpha(artCol, alpha));

            String lbl = styleNames[i];
            float lw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.58f);
            GlassUi.drawText(context, this.textRenderer, lbl,
                    cx + (cardW - lw) * 0.5f, cy + cardH - 11.5f,
                    GlassUi.applyAlpha(selected ? 0xFFFFFFFF : 0xFFB0BACD, alpha), 0.58f);
        }

        GlassUi.drawRoundedGradient(context, x, barY, w, bottomH, 6.5f,
                GlassUi.applyAlpha(0xA4141822, alpha), GlassUi.applyAlpha(0xB40E1119, alpha));
        GlassUi.drawRoundedOutline(context, x, barY, w, bottomH, 6.5f, 0.7f, GlassUi.applyAlpha(0x1CFFFFFF, alpha));

        int selColorIdx = switch (activeCosmeticTab) {
            case 0 -> Math.floorMod(c.wingsColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            case 1 -> Math.floorMod(c.hatColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            case 2 -> Math.floorMod(c.capeColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            case 3 -> Math.floorMod(c.swordColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
            default -> Math.floorMod(c.appleColorIndex, SnowlessConfig.COSMETIC_COLORS.length);
        };
        cosmeticColorRing = GlassUi.smooth(cosmeticColorRing, selColorIdx, 18f, dt);

        GlassUi.drawText(context, this.textRenderer, "Цвет", x + 8f, barY + 9.5f,
                GlassUi.applyAlpha(0xFFBCC6D8, alpha), 0.64f);

        int count = SnowlessConfig.COSMETIC_COLORS.length;
        float startX = x + 42f;
        float spacing = (w - 52f) / Math.max(1, count - 1);
        float dotY = barY + 13.5f;
        for (int s = 0; s < count; s++) {
            float dx = startX + s * spacing;
            int rgb = SnowlessConfig.COSMETIC_COLORS[s] & 0x00FFFFFF;
            GlassUi.drawCircle(context, dx, dotY, (s == selColorIdx) ? 4.2f : 3.6f, GlassUi.applyAlpha(0xFF000000 | rgb, alpha));
        }
        GlassUi.drawRing(context, startX + cosmeticColorRing * spacing, dotY, 6.0f, 1.05f, GlassUi.applyAlpha(0xFFFFFFFF, alpha));

        if (hasExtraSlider) {
            boolean isWings = (activeCosmeticTab == 0);
            String sLabel = isWings ? "Размер" : "Плотность";
            float sVal = isWings
                    ? (c.getWingsScale() - 0.60f) / 0.85f
                    : (c.getHatOpacity() - 0.15f) / 0.85f;
            String valStr = Math.round((isWings ? c.getWingsScale() : c.getHatOpacity()) * 100f) + "%";

            float sy = barY + 32.5f;
            GlassUi.drawText(context, this.textRenderer, sLabel, x + 8f, sy - 3.5f,
                    GlassUi.applyAlpha(0xFF9EA8BC, alpha), 0.62f);

            float trackX = x + 62f;
            float trackW = w - 98f;
            float trackH = 3.8f;
            lastCosmSliderX = trackX;
            lastCosmSliderW = trackW;

            GlassUi.drawRoundedRect(context, trackX, sy - trackH * 0.5f, trackW, trackH, 1.9f, GlassUi.applyAlpha(0xFF191D2A, alpha));
            if (sVal > 0.005f) {
                GlassUi.drawRoundedHorizontalGradient(context, trackX, sy - trackH * 0.5f, Math.max(trackH, trackW * sVal), trackH, 1.9f,
                        GlassUi.applyAlpha(0xFF000000 | accentDark, alpha),
                        GlassUi.applyAlpha(0xFF000000 | accentBright, alpha));
            }
            GlassUi.drawCircle(context, trackX + trackW * sVal, sy, 3.5f, GlassUi.applyAlpha(0xFFFFFFFF, alpha));

            float vw = GlassUi.getTextWidth(this.textRenderer, valStr, 0.62f);
            GlassUi.drawText(context, this.textRenderer, valStr, x + w - vw - 8f, sy - 3.5f,
                    GlassUi.applyAlpha(0xFFD6DEEC, alpha), 0.62f);
        }
    }

    private static void drawCosmeticPreviewArt(DrawContext context, int tab, int style, float cx, float cy, int color) {
        if (style == 0) {
            GlassUi.drawRing(context, cx, cy, 6.8f, 1.0f, color);
            GlassUi.drawLine(context, cx - 4.5f, cy + 4.5f, cx + 4.5f, cy - 4.5f, 1.0f, color);
            return;
        }
        int bright = GlassUi.lerpColor(color, 0xFFFFFFFF, 0.55f);
        switch (tab) {
            case 0 -> {
                for (int s : new int[]{-1, 1}) {
                    GlassUi.drawLine(context, cx + s * 2f, cy + 1f, cx + s * 12f, cy - 7f, 1.3f, bright);
                    GlassUi.drawLine(context, cx + s * 12f, cy - 7f, cx + s * 10f, cy + 5f, 1.2f, color);
                    GlassUi.drawLine(context, cx + s * 10f, cy + 5f, cx + s * 3f, cy + 4f, 1.1f, color);
                    if (style == 2 || style == 4) {
                        GlassUi.drawLine(context, cx + s * 12f, cy - 7f, cx + s * 15f, cy - 10f, 1.1f, bright);
                    }
                }
            }
            case 1 -> {
                if (style == 1) {
                    GlassUi.drawLine(context, cx, cy - 6f, cx - 12f, cy + 4f, 1.3f, color);
                    GlassUi.drawLine(context, cx, cy - 6f, cx + 12f, cy + 4f, 1.3f, color);
                    GlassUi.drawLine(context, cx - 12f, cy + 4f, cx + 12f, cy + 4f, 1.4f, bright);
                } else if (style == 2) {
                    GlassUi.drawRing(context, cx, cy, 7.5f, 1.5f, color);
                    GlassUi.drawRing(context, cx, cy, 7.5f, 0.65f, bright);
                } else if (style == 3) {
                    GlassUi.drawLine(context, cx - 8f, cy + 5f, cx - 8f, cy - 4f, 1.2f, color);
                    GlassUi.drawLine(context, cx - 8f, cy - 4f, cx - 4f, cy + 1f, 1.1f, color);
                    GlassUi.drawLine(context, cx - 4f, cy + 1f, cx, cy - 6f, 1.2f, bright);
                    GlassUi.drawLine(context, cx, cy - 6f, cx + 4f, cy + 1f, 1.2f, bright);
                    GlassUi.drawLine(context, cx + 4f, cy + 1f, cx + 8f, cy - 4f, 1.1f, color);
                    GlassUi.drawLine(context, cx + 8f, cy - 4f, cx + 8f, cy + 5f, 1.2f, color);
                    GlassUi.drawLine(context, cx - 8f, cy + 5f, cx + 8f, cy + 5f, 1.3f, bright);
                } else {
                    for (int s : new int[]{-1, 1}) {
                        GlassUi.drawLine(context, cx + s * 3.5f, cy + 5f, cx + s * 8f, cy, 1.5f, color);
                        GlassUi.drawLine(context, cx + s * 8f, cy, cx + s * 6f, cy - 7f, 1.2f, bright);
                    }
                }
            }
            case 2 -> {
                GlassUi.drawRoundedRect(context, cx - 6.5f, cy - 7.5f, 13f, 15f, 2.2f, GlassUi.applyAlpha(color, 0.55f));
                GlassUi.drawRoundedOutline(context, cx - 6.5f, cy - 7.5f, 13f, 15f, 2.2f, 1.0f, bright);
                GlassUi.drawCircle(context, cx, cy, 2.2f, bright);
            }
            case 3 -> {
                if (style == 4) {
                    GlassUi.drawLine(context, cx - 4.5f, cy + 8f, cx + 4.5f, cy - 7f, 1.2f, bright);
                    GlassUi.drawLine(context, cx + 4.5f, cy - 7f, cx - 6.5f, cy - 5f, 1.5f, color);
                } else {
                    float w = (style == 2) ? 2.0f : 1.3f;
                    GlassUi.drawLine(context, cx - 6.5f, cy + 6.5f, cx + 7.5f, cy - 7.5f, w, color);
                    GlassUi.drawLine(context, cx - 5.5f, cy + 5.5f, cx + 6.5f, cy - 6.5f, 0.75f, bright);
                    GlassUi.drawLine(context, cx - 6.5f, cy + 1.5f, cx - 1.5f, cy + 6.5f, 1.3f, bright);
                }
            }
            default -> {
                GlassUi.drawCircle(context, cx, cy + 1f, 6.5f, GlassUi.applyAlpha(color, 0.72f));
                GlassUi.drawRing(context, cx, cy + 1f, 6.8f, 1.0f, bright);
                GlassUi.drawLine(context, cx, cy - 5.5f, cx + 2f, cy - 9f, 1.1f, bright);
            }
        }
    }

    private void renderSingleColumnList(DrawContext context, List<ModuleItem> items,
                                        float contentX, float startY, float clipTop, float clipBottom,
                                        float cardW, int mouseX, int mouseY,
                                        boolean interactive, float alpha, float dt,
                                        int accent, int accentBright, int accentDark, boolean updateLayout) {
        if (alpha <= 0.015f) return;

        for (int i = 0; i < items.size(); i++) {
            ModuleItem m = items.get(i);
            float cy = startY + i * (CARD_H + CARD_GAP);
            if (cy + CARD_H < clipTop - 4f || cy > clipBottom + 4f) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            boolean dragging = (draggingSlider == m);
            boolean listening = (listeningBind == m);
            boolean hovered = interactive && (dragging || listening || isInside(mouseX, mouseY, contentX, cy, cardW, CARD_H));

            if (hovered && m.onHover != null && m.hoverAnim < 0.25f) {
                m.onHover.run();
            }

            m.toggleAnim = GlassUi.smooth(m.toggleAnim, enabled ? 1f : 0f, 15f, dt);
            m.hoverAnim = GlassUi.smooth(m.hoverAnim, hovered ? 1f : 0f, 14f, dt);
            m.activeAnim = GlassUi.smooth(m.activeAnim, (dragging || listening) ? 1f : (hovered ? 0.55f : 0f), 16f, dt);
            m.clickPulse = GlassUi.smooth(m.clickPulse, 0f, 10f, dt);

            int bgTop = GlassUi.lerpColor(0xA2141822, 0xCC1B212E, m.hoverAnim);
            int bgBot = GlassUi.lerpColor(0xAC0F121A, 0xD4141822, m.hoverAnim);
            int borderCol = (m.type == ItemType.TOGGLE)
                    ? GlassUi.lerpColor(GlassUi.lerpColor(0x16FFFFFF, 0x32FFFFFF, m.hoverAnim), 0x58000000 | accent, m.toggleAnim)
                    : (listening ? (0xCC000000 | accentBright) : GlassUi.lerpColor(0x18FFFFFF, 0x4E000000 | accent, Math.max(m.activeAnim, m.clickPulse)));

            GlassUi.drawRoundedGradient(context, contentX, cy, cardW, CARD_H, 6.5f,
                    GlassUi.applyAlpha(bgTop, alpha), GlassUi.applyAlpha(bgBot, alpha));
            GlassUi.drawRoundedOutline(context, contentX, cy, cardW, CARD_H, 6.5f, 0.7f, GlassUi.applyAlpha(borderCol, alpha));
            GlassUi.drawTopHighlight(context, contentX, cy, cardW, 6.5f, GlassUi.applyAlpha(0x14FFFFFF, alpha));

            if (m.type == ItemType.TOGGLE && m.toggleAnim > 0.02f) {
                GlassUi.drawRoundedRect(context, contentX + 1.2f, cy + 6f, 1.8f, CARD_H - 12f, 0.9f,
                        GlassUi.applyAlpha(0xEE000000 | accentBright, alpha * m.toggleAnim));
            }

            int titleCol = (m.type == ItemType.TOGGLE)
                    ? GlassUi.lerpColor(0xFF9CA6B8, 0xFFF7FAFF, Math.max(m.toggleAnim, m.hoverAnim * 0.6f))
                    : GlassUi.lerpColor(0xFFD6DEEC, 0xFFFFFFFF, m.hoverAnim);
            GlassUi.drawText(context, this.textRenderer, m.name, contentX + 8.5f, cy + 9.0f,
                    GlassUi.applyAlpha(titleCol, alpha), 0.71f);

            if (m.type == ItemType.TOGGLE) {
                float swW = 23f, swH = 11.5f;
                float swX = contentX + cardW - swW - 8f;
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
                float trackW = Math.max(46f, Math.min(68f, cardW * 0.30f));
                float trackH = 4.0f;
                float trackX = contentX + cardW - trackW - 8f;
                float trackY = cy + (CARD_H - trackH) * 0.5f;
                if (updateLayout) {
                    m.lastTrackX = trackX;
                    m.lastTrackW = trackW;
                }

                GlassUi.drawText(context, this.textRenderer, val, trackX - tw - 6f, cy + 9.2f,
                        GlassUi.applyAlpha(0xFF9AA5B8, alpha), 0.63f);

                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 2.0f, GlassUi.applyAlpha(0xFF181C27, alpha));
                float fillW = Math.max(trackH, trackW * m.sliderDisplay);
                if (m.sliderDisplay > 0.005f) {
                    GlassUi.drawRoundedHorizontalGradient(context, trackX, trackY, fillW, trackH, 2.0f,
                            GlassUi.applyAlpha(0xFF000000 | accentDark, alpha),
                            GlassUi.applyAlpha(0xFF000000 | accentBright, alpha));
                }
                float kx = trackX + trackW * m.sliderDisplay;
                float ky = trackY + trackH * 0.5f;
                GlassUi.drawGlowCircle(context, kx, ky, 6.2f + m.activeAnim * 2.5f,
                        GlassUi.applyAlpha(0x42000000 | accent, alpha));
                GlassUi.drawCircle(context, kx, ky, 3.4f + m.activeAnim * 0.5f, GlassUi.applyAlpha(0xFFFFFFFF, alpha));

            } else if (m.type == ItemType.COLOR) {
                int rgb = m.swatchColors[Math.floorMod(m.indexGetter.getAsInt(), m.swatchColors.length)] & 0x00FFFFFF;
                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.64f);
                float dotX = contentX + cardW - 13f;
                float dotY = cy + CARD_H * 0.5f;

                GlassUi.drawText(context, this.textRenderer, val, dotX - tw - 9f, cy + 9.1f,
                        GlassUi.applyAlpha(0xFF9AA5B8, alpha), 0.64f);
                GlassUi.drawCircle(context, dotX, dotY, 4.5f, GlassUi.applyAlpha(0xFF000000 | rgb, alpha));
                GlassUi.drawRing(context, dotX, dotY, 5.8f, 0.9f, GlassUi.applyAlpha(0xDDFFFFFF, alpha));

            } else if (m.type == ItemType.BIND) {
                String lbl = listening ? "Нажми..." : SnowlessClient.getKeyDisplayName(m.keyGetter.getAsInt());
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.64f);
                float pillW = Math.max(46f, tw + 14f);
                float pillH = 15.0f;
                float pillX = contentX + cardW - pillW - 7.5f;
                float pillY = cy + (CARD_H - pillH) * 0.5f;

                int fillL = listening ? (0x55000000 | accent) : (0x24000000 | accentDark);
                int fillR = listening ? (0x77000000 | accentBright) : (0x3A000000 | accent);
                GlassUi.drawRoundedHorizontalGradient(context, pillX, pillY, pillW, pillH, 4.5f,
                        GlassUi.applyAlpha(fillL, alpha), GlassUi.applyAlpha(fillR, alpha));
                GlassUi.drawRoundedOutline(context, pillX, pillY, pillW, pillH, 4.5f, listening ? 1.0f : 0.7f,
                        GlassUi.applyAlpha(listening ? 0xFFFFFFFF : (0x70000000 | accentBright), alpha));
                GlassUi.drawText(context, this.textRenderer, lbl, pillX + (pillW - tw) * 0.5f, pillY + 4.2f,
                        GlassUi.applyAlpha(0xFFFFFFFF, alpha), 0.64f);

            } else if (m.type == ItemType.MODE || m.type == ItemType.PRESET) {
                String lbl = m.valueLabel.get();
                if (lbl.length() > 12) lbl = lbl.substring(0, 12);
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.64f);
                float pillW = Math.max(48f, tw + 14f);
                float pillH = 14.5f;
                float pillX = contentX + cardW - pillW - 7.5f;
                float pillY = cy + (CARD_H - pillH) * 0.5f;

                GlassUi.drawRoundedHorizontalGradient(context, pillX, pillY, pillW, pillH, 4.5f,
                        GlassUi.applyAlpha(0x28000000 | accentDark, alpha),
                        GlassUi.applyAlpha(0x42000000 | accent, alpha));
                GlassUi.drawRoundedOutline(context, pillX, pillY, pillW, pillH, 4.5f, 0.7f,
                        GlassUi.applyAlpha(0x70000000 | accentBright, alpha));
                GlassUi.drawText(context, this.textRenderer, lbl, pillX + (pillW - tw) * 0.5f, pillY + 4.0f,
                        GlassUi.applyAlpha(0xFFFFFFFF, alpha), 0.64f);

            } else if (m.type == ItemType.PALETTE) {
                int rgbA = m.colorA.getAsInt() & 0x00FFFFFF;
                int rgbB = m.colorB.getAsInt() & 0x00FFFFFF;
                float barW = 36f, barH = 10f;
                float barX = contentX + cardW - barW - 8f;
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
        double t = Math.max(0.0, Math.min(1.0, (mouseX - slider.lastTrackX) / Math.max(1f, slider.lastTrackW)));
        slider.sliderSetter.accept(t);
    }

    private void updateCosmeticSlider(double mouseX) {
        SnowlessConfig c = SnowlessClient.CONFIG;
        double t = Math.max(0.0, Math.min(1.0, (mouseX - lastCosmSliderX) / Math.max(1f, lastCosmSliderW)));
        if (activeCosmeticTab == 0) {
            c.wingsScale = 0.60f + (float) t * 0.85f;
        } else if (activeCosmeticTab == 1) {
            c.hatOpacity = 0.15f + (float) t * 0.85f;
        }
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
        if (button != 0 && button != 1) return super.mouseClicked(mouseX, mouseY, button);

        float[] lay = computeLayout();
        float px = lay[0], py = lay[1], panelW = lay[2], panelH = lay[3], sideW = lay[4], headerH = lay[5];

        if (!isInside(mouseX, mouseY, px, py, panelW, panelH)) {
            searchFocused = false;
            listeningBind = null;
            if (button == 0 && SnowlessClient.CONFIG.menuCameraTurn) {
                draggingCharacter = true;
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        float contentX = px + sideW + 9f;
        float contentW = panelW - sideW - 18f;
        float cardsStartY = py + headerH + 6f;
        float viewportH = panelH - headerH - 12f;

        float searchW = Math.min(88f, contentW * 0.44f);
        float searchH = 16.5f;
        float searchX = px + panelW - searchW - 9f;
        float searchY = py + 5.2f;

        if (button == 0 && isInside(mouseX, mouseY, searchX, searchY, searchW, searchH)) {
            searchFocused = true;
            listeningBind = null;
            return true;
        } else {
            searchFocused = false;
        }

        Category[] cats = Category.values();
        float catStartY = py + 28f;
        float footY = py + panelH - 15.5f - 5.5f;
        float availCatH = Math.max(150f, footY - catStartY - 4f);
        float catStep = Math.min(20.0f, availCatH / cats.length);
        float catH = Math.min(17.5f, catStep - 1.6f);

        if (button == 0) {
            for (int i = 0; i < cats.length; i++) {
                float cy = catStartY + i * catStep;
                if (isInside(mouseX, mouseY, px + 7.5f, cy, sideW - 10.5f, catH)) {
                    switchCategory(cats[i]);
                    return true;
                }
            }
        }

        if (!isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f)) {
            return true;
        }

        if (selectedCategory == Category.COSMETICS && searchQuery.isEmpty() && button == 0) {
            SnowlessConfig c = SnowlessClient.CONFIG;
            float tabGap = 3f;
            float tabW = (contentW - tabGap * 4f) / 5f;
            float tabH = 18f;
            for (int t = 0; t < 5; t++) {
                float tx = contentX + t * (tabW + tabGap);
                if (isInside(mouseX, mouseY, tx, cardsStartY, tabW, tabH)) {
                    activeCosmeticTab = t;
                    return true;
                }
            }

            boolean hasExtraSlider = (activeCosmeticTab == 0 || activeCosmeticTab == 1);
            float bottomH = hasExtraSlider ? 46f : 28f;
            float barY = cardsStartY + viewportH - bottomH;

            float gridY = cardsStartY + tabH + 6f;
            float gridAvailH = Math.max(76f, barY - gridY - 6f);
            float cardGap = 5.5f;
            float cardW = (contentW - cardGap * 2f) / 3f;
            float cardH = Math.min(58f, (gridAvailH - cardGap) * 0.5f);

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

            int count = SnowlessConfig.COSMETIC_COLORS.length;
            float startX = contentX + 42f;
            float spacing = (contentW - 52f) / Math.max(1, count - 1);
            float dotY = barY + 13.5f;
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

            if (hasExtraSlider && isInside(mouseX, mouseY, contentX + 56f, barY + 24f, contentW - 86f, 18f)) {
                draggingCosmeticSlider = true;
                updateCosmeticSlider(mouseX);
                return true;
            }
            return true;
        }

        List<ModuleItem> visible = getModulesFor(selectedCategory, searchQuery);
        float cardW = contentW - 4f;
        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            float cy = cardsStartY - scrollY + i * (CARD_H + CARD_GAP);
            if (isInside(mouseX, mouseY, contentX, cy, cardW, CARD_H)) {
                m.clickPulse = 1f;
                if (m.type == ItemType.BIND) {
                    if (button == 1) {
                        m.keySetter.accept(0);
                        listeningBind = null;
                    } else {
                        listeningBind = (listeningBind == m) ? null : m;
                    }
                    return true;
                }
                listeningBind = null;
                if (m.type == ItemType.TOGGLE && button == 0) {
                    m.boolSetter.accept(!m.boolGetter.getAsBoolean());
                } else if (m.type == ItemType.SLIDER && button == 0) {
                    draggingSlider = m;
                    updateSliderFromMouse(m, mouseX);
                } else if (m.type == ItemType.COLOR) {
                    int step = (button == 1) ? -1 : 1;
                    m.indexSetter.accept(Math.floorMod(m.indexGetter.getAsInt() + step, m.swatchColors.length));
                } else if (m.onCycle != null && button == 0) {
                    m.onCycle.run();
                }
                return true;
            }
        }
        listeningBind = null;
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (draggingCharacter && button == 0) {
            InspectCamera.addMenuDrag((float) deltaX, (float) deltaY);
            return true;
        }
        if (draggingCosmeticSlider && button == 0) {
            updateCosmeticSlider(mouseX);
            return true;
        }
        if (draggingSlider != null && button == 0) {
            updateSliderFromMouse(draggingSlider, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            if (draggingCharacter) {
                draggingCharacter = false;
                return true;
            }
            if (draggingCosmeticSlider) {
                draggingCosmeticSlider = false;
                SnowlessClient.CONFIG.save();
                return true;
            }
            if (draggingSlider != null) {
                draggingSlider = null;
                SnowlessClient.CONFIG.save();
                return true;
            }
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (listeningBind != null) return true;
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
        if (listeningBind != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                listeningBind = null;
            } else if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) {
                listeningBind.keySetter.accept(0);
                listeningBind = null;
            } else {
                listeningBind.keySetter.accept(keyCode);
                listeningBind = null;
            }
            return true;
        }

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
            if (!SnowlessClient.matchesGuiKey(keyCode, scanCode)) return true;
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