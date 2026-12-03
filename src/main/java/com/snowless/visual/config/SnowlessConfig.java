package com.snowless.visual.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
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
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("snowless.json");

    public static final String[] UI_ACCENT_NAMES = {
            "Красный", "Голубой", "Синий", "Фиолет", "Розовый", "Мята", "Оранж", "Белый"
    };
    public static final int[] UI_ACCENT_COLORS = {
            0xFF334B, 0x33C8FF, 0x3B7BFF, 0xA855FF, 0xFF54B0, 0x35F5BE, 0xFF8C33, 0xEBF2FA
    };

    public static final String[] INV_COLOR_NAMES = {
            "Чёрный", "Графит", "Красный", "Синий", "Фиолет", "Голубой", "Мята"
    };
    public static final int[] INV_COLORS = {
            0x0E1015, 0x1D2028, 0x2B1117, 0x101B30, 0x1F1230, 0x102530, 0x102922
    };

    public static final String[] CROSSHAIR_COLOR_NAMES = {
            "Белый", "Красный", "Голубой", "Синий", "Фиолет", "Мята", "Жёлтый", "Чёрный"
    };
    public static final int[] CROSSHAIR_COLORS = {
            0xFFFFFF, 0xFF2E46, 0x33D4FF, 0x3B7BFF, 0xB466FF, 0x38FFBE, 0xFFE44D, 0x101218
    };

    public static final String[] HEART_COLOR_NAMES = {
            "Рубин", "Розовый", "Лёд", "Фиолет", "Золото", "Мята", "Белый", "Оранж"
    };
    public static final int[] HEART_COLORS = {
            0xFF2B4A, 0xFF5CB8, 0x38D4FF, 0xA855FF, 0xFFD452, 0x35F5BE, 0xF0F6FF, 0xFF7B2E
    };

    public static final String[] HUNGER_COLOR_NAMES = {
            "Янтарь", "Мёд", "Лёд", "Мята", "Рубин", "Фиолет", "Белый"
    };
    public static final int[] HUNGER_COLORS = {
            0xFF9C38, 0xFFD24D, 0x45D6FF, 0x38FFBE, 0xFF4567, 0xB466FF, 0xEEF4FF
    };

    public static final String[] COSMETIC_COLOR_NAMES = {
            "Лёд", "Белый", "Золото", "Рубин", "Аметист", "Сапфир", "Мята", "Неон", "Закат", "Тьма"
    };
    public static final int[] COSMETIC_COLORS = {
            0x52D0FF, 0xF4F8FF, 0xFFD452, 0xFF3352, 0xB466FF, 0x3370FF, 0x38FFBE, 0xFF54C8, 0xFF7A33, 0x1A1E2B
    };

    public static final String[] WINGS_STYLE_NAMES = {
            "Без крыльев", "Ангел", "Демон", "Кристалл", "Феникс"
    };
    public static final String[] HAT_STYLE_NAMES = {
            "Без шляпы", "China Hat", "Нимб", "Корона", "Рога"
    };
    public static final String[] CAPE_STYLE_NAMES = {
            "Без плаща", "Зимний", "Звёздный", "Неон", "Градиент"
    };
    public static final String[] SWORD_STYLE_NAMES = {
            "Стандарт", "Катана", "Клеймор", "Кинжал", "Коса"
    };
    public static final String[] APPLE_STYLE_NAMES = {
            "Стандарт", "Кристалл", "Рубин", "Изумруд", "Космос"
    };

    public static final String[] TARGET_ESP_STYLE_NAMES = {
            "Сферы", "Молнии", "Кристаллы", "Звезда", "Уголки"
    };

    public static final String[] KILL_EFFECT_STYLE_NAMES = {
            "Молния", "Луч света", "Распад"
    };

    public static final String[] SWING_STYLE_NAMES = {
            "Default", "Mode 1", "Mode 2", "HMI"
    };

    public static final String[] TRAIL_MODE_NAMES = {
            "Полоса", "Голограммы", "Частицы"
    };

    public static final String[] TRAIL_PARTICLE_NAMES = {
            "Снежинки", "Звёзды", "Цветочки"
    };

    public static final String[] OPT_PRESET_NAMES = {
            "Картошка", "Низкие", "Средние", "Супер"
    };

    public static final String[] IMPACT_PRESET_NAMES = {
            "Рекоменд.", "Легит", "Агрессив"
    };

    public static final String[] VANILLA_PARTICLES_NAMES = {
            "Выкл", "Минимум", "Все"
    };

    public static final String[] VISUAL_QUALITY_NAMES = {
            "Низкое", "Среднее", "Высокое"
    };

    public static final String[] FOG_COLOR_NAMES = {
            "Буря", "Лёд", "Сумрак", "Пепел", "Багровый", "Бездна"
    };
    public static final int[] FOG_COLORS = {
            0x1C283B, 0x304D6B, 0x261B3B, 0x292E36, 0x3A1925, 0x0D121E
    };

    public static final String[] TIME_MODE_NAMES = {
            "Сервер", "День", "Ночь"
    };

    public static final String[] PALETTE_NAMES = {
            "Голубо-белый", "Красно-чёрный", "Мятно-жёлтый", "Неон", "Закат", "Север"
    };
    public static final int[] PALETTE_START = {
            0x38C6FF, 0xFF1F3D, 0x38FFBE, 0x8A3DFF, 0xFF551A, 0x00F0FF
    };
    public static final int[] PALETTE_END = {
            0xF2FAFF, 0x160910, 0xFFE84D, 0xFF4DC4, 0xFFD24D, 0x6B4DFF
    };

    public static final String[] HIT_COLOR_NAMES = {
            "Красный", "Чёрный", "Синий", "Белый", "Фиолет", "Мята"
    };
    public static final int[] HIT_COLORS = {
            0xFF2438, 0x0A0C12, 0x2E7BFF, 0xFFFFFF, 0xA855FF, 0x38FFBE
    };

    public static final String[] PARTICLE_STYLE_NAMES = {
            "Кристаллы", "Сферы", "Кубы", "Снежинки", "Атом", "Звёзды", "Кольца"
    };

    public static final String[] PARTICLE_COLOR_NAMES = {
            "Голубой", "Белый", "Аметист", "Рубин", "Мята", "Золото", "Сапфир", "Розовый", "Лайм"
    };
    public static final int[] PARTICLE_COLORS = {
            0x45D6FF, 0xFFFFFF, 0xB87AFF, 0xFF4567, 0x42FFD0, 0xFFD452, 0x3B7BFF, 0xFF70C8, 0x8BFF4D
    };

    public static final String[] TRAIL_COLOR_NAMES = {
            "Голубой", "Белый", "Аметист", "Рубин", "Мята", "Золото", "Сапфир"
    };
    public static final int[] TRAIL_COLORS = {
            0x45D6FF, 0xF2F7FF, 0xA86BFF, 0xFF3D5E, 0x3BFFBE, 0xFFCA4A, 0x3370FF
    };

    // Бинды клавиш
    public int keyGui = GLFW.GLFW_KEY_RIGHT_SHIFT;
    public int keyImpact = GLFW.GLFW_KEY_G;
    public int keyCursor = GLFW.GLFW_KEY_H;
    public int keyInspect = GLFW.GLFW_KEY_V;
    public int keySwap = GLFW.GLFW_KEY_R;
    public int keyZoom = GLFW.GLFW_KEY_C;
    public int keyCrushAura = GLFW.GLFW_KEY_X;

    // Impact Mode
    public int impactPreset = 0;
    public boolean impactOverlayHud = true;
    public float impactSmooth = 0.84f;            // 0.20 .. 1.00
    public float impactSens = 1.45f;              // 0.50 .. 2.50 (резкость и стрейфы)
    public int impactReactionMs = 25;             // 0 .. 250 мс
    public float impactRange = 4.5f;              // 3.0 .. 6.0 блоков
    public float impactFov = 145.0f;              // 30 .. 180 градусов (для разворотов 90°+)
    public float impactOverrideThreshold = 60.0f; // 15 .. 120 импульс мыши
    public boolean impactAutoAttack = true;       // Автоудар с разной периодичностью
    public boolean impactAutoCrit = true;         // Криты в прыжке / комбо на земле
    public boolean impactRecrit = true;           // Перекрит при падении после нокбэка
    public boolean impactAntiBot = true;          // Фильтр античит-ботов и невидимок
    public boolean impactOrganicNoise = true;
    public boolean impactWallCheck = true;
    public boolean impactPauseOnUse = true;
    public boolean impactKnockbackPause = true;

    // Crush Aura
    public boolean crushAura = false;
    public float crushAuraFov = 35.0f;            // 15 .. 75 градусов
    public float crushAuraRange = 2.95f;          // 2.50 .. 3.00 блока
    public float crushAuraMinCd = 0.85f;          // 0.00 .. 1.00 мин. КД удара
    public boolean crushAuraMoveFix = true;
    public boolean crushAuraWallCheck = true;
    public boolean crushAuraSmartCrit = true;

    // Меню и экран
    public int uiAccentIndex = 0;
    public boolean aspect43 = false;
    public boolean menuCameraTurn = true;

    // Помощь новичкам и FunTime
    public boolean autoCritHold = true;
    public boolean smartCrits = true;
    public boolean bowTrajectory = true;
    public boolean arrowSmokeTrail = true;
    public int arrowSmokeColorIndex = 1;
    public boolean potionTrajectory = true;
    public boolean funtimeHelpers = true;

    // Свап-колесо и Авто-тотем
    public boolean autoTotem = true;
    public float autoTotemHealth = 7.0f;
    public boolean autoTotemOnFall = true;
    public String preferredTotemName = "";

    // Интерфейс, сердца/голод и зум
    public boolean hud = true;
    public boolean hudWatermark = true;
    public boolean hudHotkeys = true;
    public boolean hudCooldowns = true;
    public boolean hudPotions = true;
    public boolean customCrosshair = true;
    public int crosshairColorIndex = 0;
    public boolean customInventory = true;
    public int inventoryColorIndex = 0;
    public boolean customHearts = true;
    public int heartColorIndex = 0;
    public boolean customHunger = true;
    public int hungerColorIndex = 0;
    public boolean showSaturation = true;
    public float zoomFovFactor = 0.25f;

    // Камера осмотра
    public boolean inspectCamera = true;
    public float inspectDistance = 3.5f;

    // Волна при приземлении
    public boolean landingWave = true;
    public float landingWaveRadius = 3.0f;
    public float landingWaveOpacity = 0.75f;
    public int landingWaveColorIndex = 0;

    // Косметика
    public int wingsStyle = 0;
    public int wingsColorIndex = 0;
    public float wingsScale = 1.0f;

    public int hatStyle = 1;
    public int hatColorIndex = 0;
    public float hatOpacity = 0.85f;

    public int capeStyle = 0;
    public int capeColorIndex = 0;

    public int swordStyle = 0;
    public int swordColorIndex = 0;

    public int appleStyle = 0;
    public int appleColorIndex = 2;

    // Тропа за игроком
    public boolean playerTrail = true;
    public int trailMode = 0;
    public int trailColorIndex = 0;
    public float trailHologramInterval = 0.35f;
    public int trailParticleShape = 0;

    // Таргет и убийства
    public boolean targetEsp = true;
    public int targetEspStyle = 0;
    public int targetEspColorIndex = 0;
    public boolean killEffect = true;
    public int killEffectStyle = 0;

    // Пёрлы, удары, бег
    public boolean pearlTrajectory = true;
    public boolean pearlTrails = true;
    public int hitCrystalCount = 5;
    public boolean autoSprint = true;

    // Руки, анимации меча и Small-режимы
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

    // Мир и туман
    public boolean customSky = true;
    public boolean customFog = true;
    public float fogStartPct = 0.42f;
    public float fogEndPct = 0.92f;
    public boolean stormMood = true;
    public int fogColorIndex = 0;
    public int timeMode = 0;
    public boolean whiteCrystals = true;
    public int particleStyle = 0;
    public int particleColorIndex = 0;
    public int ambientParticleCount = 32;
    public boolean snowSteps = true;

    // Рендер
    public boolean blockOverlay = true;
    public int blockPaletteIndex = 0;
    public boolean hitColor = true;
    public int hitColorIndex = 0;

    // Оптимизация и FPS
    public int optPreset = 2;
    public boolean fogCulling = true;
    public boolean frustumCulling = true;
    public boolean occlusionCulling = true;
    public float entityDistancePct = 0.85f;
    public int visualQuality = 1;
    public int vanillaParticlesMode = 1;
    public boolean entityShadows = false;
    public boolean vanillaClouds = false;
    public int biomeBlend = 1;

    public String getImpactPresetName() {
        return IMPACT_PRESET_NAMES[Math.floorMod(impactPreset, IMPACT_PRESET_NAMES.length)];
    }

    public void applyImpactPreset(int preset) {
        this.impactPreset = Math.floorMod(preset, IMPACT_PRESET_NAMES.length);
        switch (this.impactPreset) {
            case 0 -> {
                this.impactSmooth = 0.84f;
                this.impactSens = 1.45f;
                this.impactReactionMs = 25;
                this.impactRange = 4.5f;
                this.impactFov = 145.0f;
                this.impactOverrideThreshold = 60.0f;
                this.impactAutoAttack = true;
                this.impactAutoCrit = true;
                this.impactRecrit = true;
                this.impactAntiBot = true;
                this.impactOrganicNoise = true;
                this.impactWallCheck = true;
                this.impactPauseOnUse = true;
                this.impactKnockbackPause = true;
            }
            case 1 -> {
                this.impactSmooth = 0.66f;
                this.impactSens = 1.05f;
                this.impactReactionMs = 70;
                this.impactRange = 4.0f;
                this.impactFov = 110.0f;
                this.impactOverrideThreshold = 42.0f;
                this.impactAutoAttack = false;
                this.impactAutoCrit = true;
                this.impactRecrit = true;
                this.impactAntiBot = true;
                this.impactOrganicNoise = true;
                this.impactWallCheck = true;
                this.impactPauseOnUse = true;
                this.impactKnockbackPause = true;
            }
            case 2 -> {
                this.impactSmooth = 0.96f;
                this.impactSens = 2.05f;
                this.impactReactionMs = 0;
                this.impactRange = 5.2f;
                this.impactFov = 180.0f;
                this.impactOverrideThreshold = 85.0f;
                this.impactAutoAttack = true;
                this.impactAutoCrit = true;
                this.impactRecrit = true;
                this.impactAntiBot = true;
                this.impactOrganicNoise = true;
                this.impactWallCheck = true;
                this.impactPauseOnUse = true;
                this.impactKnockbackPause = false;
            }
        }
        save();
    }

    public float getImpactSmooth() { return Math.max(0.20f, Math.min(1.00f, impactSmooth)); }
    public float getImpactSens() { return Math.max(0.50f, Math.min(2.50f, impactSens)); }
    public int getImpactReactionMs() { return Math.max(0, Math.min(250, impactReactionMs)); }
    public float getImpactRange() { return Math.max(3.0f, Math.min(6.0f, impactRange)); }
    public float getImpactFov() { return Math.max(30.0f, Math.min(180.0f, impactFov)); }
    public float getImpactOverrideThreshold() { return Math.max(15.0f, Math.min(120.0f, impactOverrideThreshold)); }

    public float getCrushAuraFov() { return Math.max(15.0f, Math.min(75.0f, crushAuraFov)); }
    public float getCrushAuraRange() { return Math.max(2.50f, Math.min(3.00f, crushAuraRange)); }
    public float getCrushAuraMinCd() { return Math.max(0.0f, Math.min(1.0f, crushAuraMinCd)); }

    public int getTrailMode() { return Math.floorMod(trailMode, TRAIL_MODE_NAMES.length); }
    public String getTrailModeName() { return TRAIL_MODE_NAMES[getTrailMode()]; }
    public float getTrailHologramInterval() { return Math.max(0.15f, Math.min(1.50f, trailHologramInterval)); }
    public int getTrailParticleShape() { return Math.floorMod(trailParticleShape, TRAIL_PARTICLE_NAMES.length); }
    public String getTrailParticleShapeName() { return TRAIL_PARTICLE_NAMES[getTrailParticleShape()]; }

    public void applyOptimizationPreset(int preset) {
        this.optPreset = Math.floorMod(preset, OPT_PRESET_NAMES.length);
        switch (this.optPreset) {
            case 0 -> {
                this.fogCulling = true;
                this.frustumCulling = true;
                this.occlusionCulling = true;
                this.fogStartPct = 0.32f;
                this.fogEndPct = 0.84f;
                this.entityDistancePct = 0.45f;
                this.visualQuality = 0;
                this.ambientParticleCount = 14;
                this.hitCrystalCount = 3;
                this.vanillaParticlesMode = 0;
                this.entityShadows = false;
                this.vanillaClouds = false;
                this.biomeBlend = 0;
            }
            case 1 -> {
                this.fogCulling = true;
                this.frustumCulling = true;
                this.occlusionCulling = true;
                this.fogStartPct = 0.38f;
                this.fogEndPct = 0.88f;
                this.entityDistancePct = 0.65f;
                this.visualQuality = 0;
                this.ambientParticleCount = 24;
                this.hitCrystalCount = 4;
                this.vanillaParticlesMode = 1;
                this.entityShadows = false;
                this.vanillaClouds = false;
                this.biomeBlend = 1;
            }
            case 2 -> {
                this.fogCulling = true;
                this.frustumCulling = true;
                this.occlusionCulling = true;
                this.fogStartPct = 0.45f;
                this.fogEndPct = 0.93f;
                this.entityDistancePct = 0.85f;
                this.visualQuality = 1;
                this.ambientParticleCount = 38;
                this.hitCrystalCount = 5;
                this.vanillaParticlesMode = 1;
                this.entityShadows = true;
                this.vanillaClouds = false;
                this.biomeBlend = 2;
            }
            case 3 -> {
                this.fogCulling = true;
                this.frustumCulling = true;
                this.occlusionCulling = false;
                this.fogStartPct = 0.55f;
                this.fogEndPct = 0.98f;
                this.entityDistancePct = 1.00f;
                this.visualQuality = 2;
                this.ambientParticleCount = 65;
                this.hitCrystalCount = 8;
                this.vanillaParticlesMode = 2;
                this.entityShadows = true;
                this.vanillaClouds = true;
                this.biomeBlend = 3;
            }
        }
        syncMinecraftVideoOptions();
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
        } catch (Throwable ignored) {
        }
    }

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
    public int getArrowSmokeColor() { return PARTICLE_COLORS[Math.floorMod(arrowSmokeColorIndex, PARTICLE_COLORS.length)]; }
    public String getArrowSmokeColorName() { return PARTICLE_COLOR_NAMES[Math.floorMod(arrowSmokeColorIndex, PARTICLE_COLOR_NAMES.length)]; }

    public int getUiAccent() { return UI_ACCENT_COLORS[Math.floorMod(uiAccentIndex, UI_ACCENT_COLORS.length)]; }
    public String getUiAccentName() { return UI_ACCENT_NAMES[Math.floorMod(uiAccentIndex, UI_ACCENT_NAMES.length)]; }
    public int getInventoryColor() { return INV_COLORS[Math.floorMod(inventoryColorIndex, INV_COLORS.length)]; }
    public String getInventoryColorName() { return INV_COLOR_NAMES[Math.floorMod(inventoryColorIndex, INV_COLOR_NAMES.length)]; }
    public int getCrosshairColor() { return CROSSHAIR_COLORS[Math.floorMod(crosshairColorIndex, CROSSHAIR_COLORS.length)]; }
    public String getCrosshairColorName() { return CROSSHAIR_COLOR_NAMES[Math.floorMod(crosshairColorIndex, CROSSHAIR_COLOR_NAMES.length)]; }
    public int getHeartColor() { return HEART_COLORS[Math.floorMod(heartColorIndex, HEART_COLORS.length)]; }
    public String getHeartColorName() { return HEART_COLOR_NAMES[Math.floorMod(heartColorIndex, HEART_COLOR_NAMES.length)]; }
    public int getHungerColor() { return HUNGER_COLORS[Math.floorMod(hungerColorIndex, HUNGER_COLORS.length)]; }
    public String getHungerColorName() { return HUNGER_COLOR_NAMES[Math.floorMod(hungerColorIndex, HUNGER_COLOR_NAMES.length)]; }
    public float getZoomFovFactor() { return Math.max(0.12f, Math.min(0.60f, zoomFovFactor)); }

    public float getInspectDistance() { return Math.max(2.0f, Math.min(6.0f, inspectDistance)); }
    public float getLandingWaveRadius() { return Math.max(1.0f, Math.min(6.0f, landingWaveRadius)); }
    public float getLandingWaveOpacity() { return Math.max(0.15f, Math.min(1.0f, landingWaveOpacity)); }
    public int getLandingWaveColor() { return PARTICLE_COLORS[Math.floorMod(landingWaveColorIndex, PARTICLE_COLORS.length)]; }
    public String getLandingWaveColorName() { return PARTICLE_COLOR_NAMES[Math.floorMod(landingWaveColorIndex, PARTICLE_COLOR_NAMES.length)]; }

    public int getWingsStyle() { return Math.floorMod(wingsStyle, WINGS_STYLE_NAMES.length); }
    public String getWingsStyleName() { return WINGS_STYLE_NAMES[getWingsStyle()]; }
    public int getWingsColor() { return COSMETIC_COLORS[Math.floorMod(wingsColorIndex, COSMETIC_COLORS.length)]; }
    public String getWingsColorName() { return COSMETIC_COLOR_NAMES[Math.floorMod(wingsColorIndex, COSMETIC_COLOR_NAMES.length)]; }
    public float getWingsScale() { return Math.max(0.60f, Math.min(1.45f, wingsScale)); }

    public int getHatStyle() { return Math.floorMod(hatStyle, HAT_STYLE_NAMES.length); }
    public String getHatStyleName() { return HAT_STYLE_NAMES[getHatStyle()]; }
    public int getHatColor() { return COSMETIC_COLORS[Math.floorMod(hatColorIndex, COSMETIC_COLORS.length)]; }
    public String getHatColorName() { return COSMETIC_COLOR_NAMES[Math.floorMod(hatColorIndex, COSMETIC_COLOR_NAMES.length)]; }
    public float getHatOpacity() { return Math.max(0.15f, Math.min(1.0f, hatOpacity)); }

    public int getCapeStyle() { return Math.floorMod(capeStyle, CAPE_STYLE_NAMES.length); }
    public String getCapeStyleName() { return CAPE_STYLE_NAMES[getCapeStyle()]; }
    public int getCapeColor() { return COSMETIC_COLORS[Math.floorMod(capeColorIndex, COSMETIC_COLORS.length)]; }
    public String getCapeColorName() { return COSMETIC_COLOR_NAMES[Math.floorMod(capeColorIndex, COSMETIC_COLOR_NAMES.length)]; }

    public int getSwordStyle() { return Math.floorMod(swordStyle, SWORD_STYLE_NAMES.length); }
    public String getSwordStyleName() { return SWORD_STYLE_NAMES[getSwordStyle()]; }
    public int getSwordColor() { return COSMETIC_COLORS[Math.floorMod(swordColorIndex, COSMETIC_COLORS.length)]; }
    public String getSwordColorName() { return COSMETIC_COLOR_NAMES[Math.floorMod(swordColorIndex, COSMETIC_COLOR_NAMES.length)]; }

    public int getAppleStyle() { return Math.floorMod(appleStyle, APPLE_STYLE_NAMES.length); }
    public String getAppleStyleName() { return APPLE_STYLE_NAMES[getAppleStyle()]; }
    public int getAppleColor() { return COSMETIC_COLORS[Math.floorMod(appleColorIndex, COSMETIC_COLORS.length)]; }
    public String getAppleColorName() { return COSMETIC_COLOR_NAMES[Math.floorMod(appleColorIndex, COSMETIC_COLOR_NAMES.length)]; }

    public int getSwingStyle() { return Math.floorMod(swingStyle, SWING_STYLE_NAMES.length); }
    public String getSwingStyleName() { return SWING_STYLE_NAMES[getSwingStyle()]; }
    public float getHandDistance() { return Math.max(0.0f, Math.min(0.65f, handDistance)); }
    public float getHandScale() { return Math.max(0.50f, Math.min(1.0f, handScale)); }
    public int getAmbientParticleCount() { return Math.max(0, Math.min(100, ambientParticleCount)); }

    public int getTargetEspStyle() { return Math.floorMod(targetEspStyle, TARGET_ESP_STYLE_NAMES.length); }
    public String getTargetEspStyleName() { return TARGET_ESP_STYLE_NAMES[getTargetEspStyle()]; }
    public int getKillEffectStyle() { return Math.floorMod(killEffectStyle, KILL_EFFECT_STYLE_NAMES.length); }
    public String getKillEffectStyleName() { return KILL_EFFECT_STYLE_NAMES[getKillEffectStyle()]; }

    public int getFogColor() { return FOG_COLORS[Math.floorMod(fogColorIndex, FOG_COLORS.length)]; }
    public String getFogColorName() { return FOG_COLOR_NAMES[Math.floorMod(fogColorIndex, FOG_COLOR_NAMES.length)]; }
    public String getTimeModeName() { return TIME_MODE_NAMES[Math.floorMod(timeMode, TIME_MODE_NAMES.length)]; }
    public int getPaletteStart() { return PALETTE_START[Math.floorMod(blockPaletteIndex, PALETTE_START.length)]; }
    public int getPaletteEnd() { return PALETTE_END[Math.floorMod(blockPaletteIndex, PALETTE_END.length)]; }
    public String getPaletteName() { return PALETTE_NAMES[Math.floorMod(blockPaletteIndex, PALETTE_NAMES.length)]; }
    public int getHitColor() { return HIT_COLORS[Math.floorMod(hitColorIndex, HIT_COLORS.length)]; }
    public String getHitColorName() { return HIT_COLOR_NAMES[Math.floorMod(hitColorIndex, HIT_COLOR_NAMES.length)]; }

    public int getParticleStyle() { return Math.floorMod(particleStyle, PARTICLE_STYLE_NAMES.length); }
    public String getParticleStyleName() { return PARTICLE_STYLE_NAMES[getParticleStyle()]; }
    public int getParticleColor() { return PARTICLE_COLORS[Math.floorMod(particleColorIndex, PARTICLE_COLORS.length)]; }
    public String getParticleColorName() { return PARTICLE_COLOR_NAMES[Math.floorMod(particleColorIndex, PARTICLE_COLOR_NAMES.length)]; }
    public int getTargetEspColor() { return PARTICLE_COLORS[Math.floorMod(targetEspColorIndex, PARTICLE_COLORS.length)]; }
    public String getTargetEspColorName() { return PARTICLE_COLOR_NAMES[Math.floorMod(targetEspColorIndex, PARTICLE_COLOR_NAMES.length)]; }
    public int getTrailColor() { return TRAIL_COLORS[Math.floorMod(trailColorIndex, TRAIL_COLORS.length)]; }
    public String getTrailColorName() { return TRAIL_COLOR_NAMES[Math.floorMod(trailColorIndex, TRAIL_COLOR_NAMES.length)]; }
    public int getHitCrystalCount() { return Math.max(0, Math.min(20, hitCrystalCount)); }

    public String getOptPresetName() { return OPT_PRESET_NAMES[Math.floorMod(optPreset, OPT_PRESET_NAMES.length)]; }
    public String getVanillaParticlesName() { return VANILLA_PARTICLES_NAMES[Math.floorMod(vanillaParticlesMode, VANILLA_PARTICLES_NAMES.length)]; }
    public String getVisualQualityName() { return VISUAL_QUALITY_NAMES[Math.floorMod(visualQuality, VISUAL_QUALITY_NAMES.length)]; }

    public static SnowlessConfig load() {
        if (Files.exists(FILE)) {
            try {
                String json = Files.readString(FILE);
                SnowlessConfig cfg = GSON.fromJson(json, SnowlessConfig.class);
                if (cfg != null) {
                    if (cfg.keyGui <= 0) cfg.keyGui = GLFW.GLFW_KEY_RIGHT_SHIFT;
                    if (cfg.keyImpact <= 0) cfg.keyImpact = GLFW.GLFW_KEY_G;
                    if (cfg.keyCursor <= 0) cfg.keyCursor = GLFW.GLFW_KEY_H;
                    if (cfg.keyInspect <= 0) cfg.keyInspect = GLFW.GLFW_KEY_V;
                    if (cfg.keySwap <= 0) cfg.keySwap = GLFW.GLFW_KEY_R;
                    if (cfg.keyZoom <= 0) cfg.keyZoom = GLFW.GLFW_KEY_C;
                    if (cfg.keyCrushAura <= 0) cfg.keyCrushAura = GLFW.GLFW_KEY_X;
                    if (cfg.impactSmooth < 0.20f) cfg.impactSmooth = 0.84f;
                    if (cfg.impactSens < 0.50f) cfg.impactSens = 1.45f;
                    cfg.impactReactionMs = Math.max(0, Math.min(250, cfg.impactReactionMs));
                    if (cfg.impactRange < 3.0f) cfg.impactRange = 4.5f;
                    if (cfg.impactFov < 30.0f) cfg.impactFov = 145.0f;
                    if (cfg.impactOverrideThreshold < 15.0f) cfg.impactOverrideThreshold = 60.0f;
                    if (cfg.crushAuraFov < 15.0f || cfg.crushAuraFov > 75.0f) cfg.crushAuraFov = 35.0f;
                    if (cfg.crushAuraRange < 2.50f || cfg.crushAuraRange > 3.00f) cfg.crushAuraRange = 2.95f;
                    cfg.crushAuraMinCd = Math.max(0.0f, Math.min(1.0f, cfg.crushAuraMinCd));
                    if (cfg.zoomFovFactor < 0.12f || cfg.zoomFovFactor > 0.60f) cfg.zoomFovFactor = 0.25f;
                    if (cfg.hatOpacity < 0.15f) cfg.hatOpacity = 0.85f;
                    if (cfg.handScale < 0.50f) cfg.handScale = 0.80f;
                    if (cfg.inspectDistance < 2.0f) cfg.inspectDistance = 3.5f;
                    if (cfg.wingsScale < 0.55f) cfg.wingsScale = 1.0f;
                    if (cfg.landingWaveRadius < 1.0f) cfg.landingWaveRadius = 3.0f;
                    if (cfg.landingWaveOpacity < 0.15f) cfg.landingWaveOpacity = 0.75f;
                    if (cfg.fogEndPct < 0.30f) cfg.fogEndPct = 0.92f;
                    if (cfg.entityDistancePct < 0.25f) cfg.entityDistancePct = 0.85f;
                    if (cfg.autoTotemHealth < 2.0f) cfg.autoTotemHealth = 7.0f;
                    if (cfg.trailHologramInterval < 0.15f) cfg.trailHologramInterval = 0.35f;
                    if (cfg.preferredTotemName == null) cfg.preferredTotemName = "";
                    cfg.hitCrystalCount = Math.max(0, Math.min(20, cfg.hitCrystalCount));
                    cfg.ambientParticleCount = Math.max(0, Math.min(100, cfg.ambientParticleCount));
                    return cfg;
                }
            } catch (Exception ignored) {
            }
        }
        SnowlessConfig cfg = new SnowlessConfig();
        cfg.save();
        return cfg;
    }

    public void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(this));
        } catch (IOException ignored) {
        }
    }
}