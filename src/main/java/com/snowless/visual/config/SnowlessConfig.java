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

    public static final String[] HAT_COLOR_NAMES = {
            "Лёд", "Снег", "Аметист", "Рубин", "Сапфир", "Мята"
    };
    public static final int[] HAT_COLORS = {
            0x66C8FF, 0xF0F7FF, 0xB07CFF, 0xFF4D6A, 0x3366FF, 0x4DFFCA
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

    // 7 форм частиц на карте
    public static final String[] PARTICLE_STYLE_NAMES = {
            "Кристаллы", "Сферы", "Кубы", "Снежинки", "Атом", "Звёзды", "Кольца"
    };

    public static final String[] PARTICLE_COLOR_NAMES = {
            "Белый", "Лёд", "Аметист", "Рубин", "Мята", "Золото", "Сапфир", "Розовый", "Лайм"
    };
    public static final int[] PARTICLE_COLORS = {
            0xFFFFFF, 0x70D4FF, 0xB87AFF, 0xFF4567, 0x42FFD0, 0xFFD452, 0x3B7BFF, 0xFF70C8, 0x8BFF4D
    };

    public static final String[] TRAIL_COLOR_NAMES = {
            "Белый", "Лёд", "Аметист", "Рубин", "Мята", "Золото", "Сапфир"
    };
    public static final int[] TRAIL_COLORS = {
            0xF2F7FF, 0x54C8FF, 0xA86BFF, 0xFF3D5E, 0x3BFFBE, 0xFFCA4A, 0x3370FF
    };

    // Мир
    public boolean customSky = true;
    public boolean customFog = true;
    public boolean stormMood = true;
    public int fogColorIndex = 0;
    public int timeMode = 0;
    public boolean whiteCrystals = true;
    public int particleStyle = 0;
    public int particleColorIndex = 0;
    public boolean snowSteps = true;

    // Игрок
    public boolean chinaHat = true;
    public int hatColorIndex = 0;
    public float hatOpacity = 0.85f;
    public boolean playerTrail = true;
    public int trailColorIndex = 0;
    public boolean pearlTrajectory = true;
    public boolean pearlTrails = true;
    public boolean targetEsp = true;
    public int targetEspColorIndex = 0;
    public int hitCrystalCount = 5;
    public boolean autoSprint = true;

    // Рендер
    public boolean noFireOverlay = true;
    public boolean blockOverlay = true;
    public int blockPaletteIndex = 0;
    public boolean hitColor = true;
    public int hitColorIndex = 0;

    // Интерфейс
    public boolean hud = true;

    public int getHatColor() {
        return HAT_COLORS[Math.floorMod(hatColorIndex, HAT_COLORS.length)];
    }

    public String getHatColorName() {
        return HAT_COLOR_NAMES[Math.floorMod(hatColorIndex, HAT_COLOR_NAMES.length)];
    }

    public float getHatOpacity() {
        return Math.max(0.15f, Math.min(1.0f, hatOpacity));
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
                    cfg.hitCrystalCount = Math.max(0, Math.min(20, cfg.hitCrystalCount));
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