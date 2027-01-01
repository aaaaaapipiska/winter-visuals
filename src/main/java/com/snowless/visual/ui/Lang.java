package com.snowless.visual.ui;

public final class Lang {
    private Lang() {}

    /** Клиент полностью на английском (переключатель RU/ENG убран из меню) */
    public static boolean isEn() {
        return true;
    }

    public static String tr(String ru, String en) {
        return isEn() ? en : ru;
    }

    public static String pick(String[] ruArr, String[] enArr, int idx) {
        String[] arr = isEn() ? enArr : ruArr;
        return arr[Math.floorMod(idx, arr.length)];
    }

    public static final String[] HAND_MATERIALS_EN = {"Cosmos", "Abyss", "Magma", "Vanilla"};
    public static final String[] WINGS_EN = {"None", "Angel", "Seraph", "Demon"};
    public static final String[] HAT_EN = {"None", "China Hat", "Halo", "Crown", "Horns"};
    public static final String[] CAPE_EN = {"None", "Winter", "Starry", "Neon", "Gradient"};
    public static final String[] KAGUNE_EN = {"None", "Tendrils", "Twin Tails", "Shards", "Tail"};
    public static final String[] SWORD_EN = {"Default", "Iron Blade", "Royal Blue", "Pink Scythe", "Dragon PvP", "Grey PvP", "Piglet PvP", "PASIKK"};
    public static final String[] APPLE_EN = {"Default", "Dragon PvP", "Grey PvP", "Piglet PvP", "PASIKK"};
    public static final String[] ARMOR_EN = {"Vanilla", "Dragon PvP", "Grey PvP", "Piglet PvP", "PASIKK"};
    public static final String[] TARGET_ESP_EN = {"Spheres", "Lightning", "Crystals", "Star", "Corners", "Vortex", "Scanner", "Iron Dust", "Chains"};
    public static final String[] KILL_EFFECT_EN = {"Soul", "Ice", "Shatter", "Ember", "Balloon"};
    public static final String[] THEME_EN = {"Snowless", "Neon", "Sunset", "Emerald", "Crimson", "Mono", "Gold", "Ocean", "Rowan Frost"};
    public static final String[] TRAIL_MODE_EN = {"Ribbon", "Holograms", "Particles", "Wind"};
    public static final String[] TRAIL_PARTICLE_EN = {"Snowflakes", "Stars", "Flowers"};
    public static final String[] HIT_EFFECT_EN = {"Sparks", "Shockwave", "Swarm", "Frost", "Blood"};
    public static final String[] PARTICLE_STYLE_EN = {"Snowflakes", "Sunset Petals", "Constellations", "Dandelion", "Hearts"};
    public static final String[] OPT_PRESET_EN = {"Performance", "Balanced", "Quality", "Ultra", "Custom"};
    public static final String[] IMPACT_PRESET_EN = {"Balanced", "Legit", "Aggressive", "Offline"};
    public static final String[] VANILLA_PARTICLES_EN = {"Off", "Minimal", "All"};
    public static final String[] VISUAL_QUALITY_EN = {"Low", "Medium", "High"};
    public static final String[] TIME_MODE_EN = {"Server", "Day", "Night", "Sunset", "Dawn"};
    public static final String[] SHADER_PRESET_EN = {"Off", "Vibrant PvP", "Warm Sunset", "Frost Ice", "Cinema"};
    public static final String[] HIT_SOUND_EN = {"Off", "Relax Mix", "Relax 1", "Relax 2", "Relax 3", "Relax 4", "Relax 5", "PVP · video"};
    public static final String[] WEATHER_MODE_EN = {"Clear", "Rain", "Snow", "Thunder"};
    public static final String[] SKY_MODE_EN = {"Dynamic", "Alpine", "Silk Sunset", "Starlight"};
    public static final String[] WATER_EN = {"Soft", "Glacier", "Lagoon"};
}
