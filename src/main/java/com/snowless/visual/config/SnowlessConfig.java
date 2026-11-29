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

    public boolean customSky = true;
    public boolean whiteCrystals = true;
    public boolean targetEsp = true;
    public boolean chinaHat = true;
    public boolean snowSteps = true;
    public boolean hud = true;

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