package com.snowless.visual.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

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

    public static final String[] HAT_COLOR_NAMES = {
            "Лёд", "Снег", "Аметист", "Рубин", "Сапфир", "Мята"
    };
    public static final int[] HAT_COLORS = {
            0x66C8FF, 0xF0F7FF, 0xB07CFF, 0xFF4D6A, 0x3366FF, 0x4DFFCA
    };

    public static final String[] COSMETIC_COLOR_NAMES = {
            "Белый", "Золото", "Лёд", "Рубин", "Аметист", "Сапфир", "Мята", "Тьма"
    };
    public static final int[] COSMETIC_COLORS = {
            0xF2F7FF, 0xFFD452, 0x52D0FF, 0xFF3352, 0xB466FF, 0x3370FF, 0x38FFBE, 0x1A1D28
    };

    public static final String[] WINGS_STYLE_NAMES = {
            "Ангел", "Демон", "Кристалл"
    };

    public static final String[] TARGET_ESP_STYLE_NAMES = {
            "Сферы", "Молнии", "Кристаллы", "Звезда"
    };

    public static final String[] KILL_EFFECT_STYLE_NAMES = {
            "Молния", "Солнце"
    };

    public static final String[] SWING_STYLE_NAMES = {
            "Default", "Mode 1", "Mode 2", "HMI"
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

    // Меню и экран
    public int uiAccentIndex = 0;
    public boolean aspect43 = false;

    // Интерфейс
    public boolean hud = true;
    public boolean customCrosshair = true;
    public int crosshairColorIndex = 0;
    public boolean customInventory = true;
    public int inventoryColorIndex = 0;

    // Камера осмотра
    public boolean inspectCamera = true;
    public float inspectDistance = 3.5f;

    // Волна при приземлении
    public boolean landingWave = true;
    public float landingWaveRadius = 3.0f;  // 1.0 .. 6.0 блоков (дефолт 3.0)
    public float landingWaveOpacity = 0.75f; // 0.15 .. 1.0
    public int landingWaveColorIndex = 0;

    // Косметика
    public boolean chinaHat = true;
    public int hatColorIndex = 0;
    public float hatOpacity = 0.85f;
    public boolean halo = false;
    public int haloColorIndex = 1;
    public boolean wings = false;
    public int wingsStyle = 0;
    public int wingsColorIndex = 0;
    public float wingsScale = 1.0f;
    public boolean playerTrail = true;
    public int trailColorIndex = 0;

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
    public int swingStyle = 0; // 0 = Default, 1 = Mode 1, 2 = Mode 2, 3 = HMI

    public boolean noFireOverlay = false;
    public boolean smallFire = true;
    public boolean renderShield = true;
    public boolean smallShield = true;
    public boolean renderTotem = true;
    public boolean smallTotem = true;

    // Мир и частицы
    public boolean customSky = true;
    public boolean customFog = true;
    public boolean stormMood = true;
    public int fogColorIndex = 0;
    public int timeMode = 0;
    public boolean whiteCrystals = true;
    public int particleStyle = 0;
    public int particleColorIndex = 0;
    public int ambientParticleCount = 40;
    public boolean snowSteps = true;

    // Рендер
    public boolean blockOverlay = true;
    public int blockPaletteIndex = 0;
    public boolean hitColor = true;
    public int hitColorIndex = 0;

    public int getUiAccent() {
        return UI_ACCENT_COLORS[Math.floorMod(uiAccentIndex, UI_ACCENT_COLORS.length)];
    }

    public String getUiAccentName() {
        return UI_ACCENT_NAMES[Math.floorMod(uiAccentIndex, UI_ACCENT_NAMES.length)];
    }

    public int getInventoryColor() {
        return INV_COLORS[Math.floorMod(inventoryColorIndex, INV_COLORS.length)];
    }

    public String getInventoryColorName() {
        return INV_COLOR_NAMES[Math.floorMod(inventoryColorIndex, INV_COLOR_NAMES.length)];
    }

    public int getCrosshairColor() {
        return CROSSHAIR_COLORS[Math.floorMod(crosshairColorIndex, CROSSHAIR_COLORS.length)];
    }

    public String getCrosshairColorName() {
        return CROSSHAIR_COLOR_NAMES[Math.floorMod(crosshairColorIndex, CROSSHAIR_COLOR_NAMES.length)];
    }

    public float getInspectDistance() {
        return Math.max(2.0f, Math.min(6.0f, inspectDistance));
    }

    public float getLandingWaveRadius() {
        return Math.max(1.0f, Math.min(6.0f, landingWaveRadius));
    }

    public float getLandingWaveOpacity() {
        return Math.max(0.15f, Math.min(1.0f, landingWaveOpacity));
    }

    public int getLandingWaveColor() {
        return PARTICLE_COLORS[Math.floorMod(landingWaveColorIndex, PARTICLE_COLORS.length)];
    }

    public String getLandingWaveColorName() {
        return PARTICLE_COLOR_NAMES[Math.floorMod(landingWaveColorIndex, PARTICLE_COLOR_NAMES.length)];
    }

    public int getSwingStyle() {
        return Math.floorMod(swingStyle, SWING_STYLE_NAMES.length);
    }

    public String getSwingStyleName() {
        return SWING_STYLE_NAMES[getSwingStyle()];
    }

    public float getHandDistance() {
        return Math.max(0.0f, Math.min(0.65f, handDistance));
    }

    public float getHandScale() {
        return Math.max(0.50f, Math.min(1.0f, handScale));
    }

    public int getAmbientParticleCount() {
        return Math.max(0, Math.min(100, ambientParticleCount));
    }

    public int getHatColor() {
        return HAT_COLORS[Math.floorMod(hatColorIndex, HAT_COLORS.length)];
    }

    public String getHatColorName() {
        return HAT_COLOR_NAMES[Math.floorMod(hatColorIndex, HAT_COLOR_NAMES.length)];
    }

    public float getHatOpacity() {
        return Math.max(0.15f, Math.min(1.0f, hatOpacity));
    }

    public int getHaloColor() {
        return COSMETIC_COLORS[Math.floorMod(haloColorIndex, COSMETIC_COLORS.length)];
    }

    public String getHaloColorName() {
        return COSMETIC_COLOR_NAMES[Math.floorMod(haloColorIndex, COSMETIC_COLOR_NAMES.length)];
    }

    public int getWingsStyle() {
        return Math.floorMod(wingsStyle, WINGS_STYLE_NAMES.length);
    }

    public String getWingsStyleName() {
        return WINGS_STYLE_NAMES[getWingsStyle()];
    }

    public int getWingsColor() {
        return COSMETIC_COLORS[Math.floorMod(wingsColorIndex, COSMETIC_COLORS.length)];
    }

    public String getWingsColorName() {
        return COSMETIC_COLOR_NAMES[Math.floorMod(wingsColorIndex, COSMETIC_COLOR_NAMES.length)];
    }

    public float getWingsScale() {
        return Math.max(0.60f, Math.min(1.45f, wingsScale));
    }

    public int getTargetEspStyle() {
        return Math.floorMod(targetEspStyle, TARGET_ESP_STYLE_NAMES.length);
    }

    public String getTargetEspStyleName() {
        return TARGET_ESP_STYLE_NAMES[getTargetEspStyle()];
    }

    public int getKillEffectStyle() {
        return Math.floorMod(killEffectStyle, KILL_EFFECT_STYLE_NAMES.length);
    }

    public String getKillEffectStyleName() {
        return KILL_EFFECT_STYLE_NAMES[getKillEffectStyle()];
    }

    public int getFogColor() {
        return FOG_COLORS[Math.floorMod(fogColorIndex, FOG_COLORS.length)];
    }

    public String getFogColorName() {
        return FOG_COLOR_NAMES[Math.floorMod(fogColorIndex, FOG_COLOR_NAMES.length)];
    }

    public String getTimeModeName() {
        return TIME_MODE_NAMES[Math.floorMod(timeMode, TIME_MODE_NAMES.length)];
    }

    public int getPaletteStart() {
        return PALETTE_START[Math.floorMod(blockPaletteIndex, PALETTE_START.length)];
    }

    public int getPaletteEnd() {
        return PALETTE_END[Math.floorMod(blockPaletteIndex, PALETTE_END.length)];
    }

    public String getPaletteName() {
        return PALETTE_NAMES[Math.floorMod(blockPaletteIndex, PALETTE_NAMES.length)];
    }

    public int getHitColor() {
        return HIT_COLORS[Math.floorMod(hitColorIndex, HIT_COLORS.length)];
    }

    public String getHitColorName() {
        return HIT_COLOR_NAMES[Math.floorMod(hitColorIndex, HIT_COLOR_NAMES.length)];
    }

    public int getParticleStyle() {
        return Math.floorMod(particleStyle, PARTICLE_STYLE_NAMES.length);
    }

    public String getParticleStyleName() {
        return PARTICLE_STYLE_NAMES[getParticleStyle()];
    }

    public int getParticleColor() {
        return PARTICLE_COLORS[Math.floorMod(particleColorIndex, PARTICLE_COLORS.length)];
    }

    public String getParticleColorName() {
        return PARTICLE_COLOR_NAMES[Math.floorMod(particleColorIndex, PARTICLE_COLOR_NAMES.length)];
    }

    public int getTargetEspColor() {
        return PARTICLE_COLORS[Math.floorMod(targetEspColorIndex, PARTICLE_COLORS.length)];
    }

    public String getTargetEspColorName() {
        return PARTICLE_COLOR_NAMES[Math.floorMod(targetEspColorIndex, PARTICLE_COLOR_NAMES.length)];
    }

    public int getTrailColor() {
        return TRAIL_COLORS[Math.floorMod(trailColorIndex, TRAIL_COLORS.length)];
    }

    public String getTrailColorName() {
        return TRAIL_COLOR_NAMES[Math.floorMod(trailColorIndex, TRAIL_COLOR_NAMES.length)];
    }

    public int getHitCrystalCount() {
        return Math.max(0, Math.min(20, hitCrystalCount));
    }

    public static SnowlessConfig load() {
        if (Files.exists(FILE)) {
            try {
                String json = Files.readString(FILE);
                SnowlessConfig cfg = GSON.fromJson(json, SnowlessConfig.class);
                if (cfg != null) {
                    if (cfg.hatOpacity < 0.15f) cfg.hatOpacity = 0.85f;
                    if (cfg.handScale < 0.50f) cfg.handScale = 0.80f;
                    if (cfg.inspectDistance < 2.0f) cfg.inspectDistance = 3.5f;
                    if (cfg.wingsScale < 0.55f) cfg.wingsScale = 1.0f;
                    if (cfg.landingWaveRadius < 1.0f) cfg.landingWaveRadius = 3.0f;
                    if (cfg.landingWaveOpacity < 0.15f) cfg.landingWaveOpacity = 0.75f;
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