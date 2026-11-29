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

    public boolean customSky = true;
    public boolean customFog = true;
    public boolean stormMood = true;
    public int fogColorIndex = 0;
    public int timeMode = 0; // 0 = Сервер, 1 = День, 2 = Ночь

    public boolean whiteCrystals = true;
    public boolean targetEsp = true;
    public boolean chinaHat = true;
    public int hatColorIndex = 0;
    public boolean snowSteps = true;
    public boolean autoSprint = true;
    public boolean hud = true;

    public int getHatColor() {
        return HAT_COLORS[Math.floorMod(hatColorIndex, HAT_COLORS.length)];
    }

    public String getHatColorName() {
        return HAT_COLOR_NAMES[Math.floorMod(hatColorIndex, HAT_COLOR_NAMES.length)];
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

    public static SnowlessConfig load() {
        if (Files.exists(FILE)) {
            try {
                String json = Files.readString(FILE);
                SnowlessConfig cfg = GSON.fromJson(json, SnowlessConfig.class);
                if (cfg != null) return cfg;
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