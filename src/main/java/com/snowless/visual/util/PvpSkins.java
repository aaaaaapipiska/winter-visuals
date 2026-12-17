package com.snowless.visual.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Lookup by original model ID keeps custom server models intact. */
public final class PvpSkins {
    private static final Map<Identifier, Identifier[]> ITEMS = new HashMap<>();
    private static final Map<Identifier, Identifier> HUD = new HashMap<>();

    static {
        for (String material : List.of("diamond", "netherite")) {
            for (String part : List.of("helmet", "chestplate", "leggings", "boots", "axe", "pickaxe", "shovel", "hoe")) {
                register(material + "_" + part);
            }
        }
        register("ender_pearl");
        register("totem_of_undying");
        for (String sprite : List.of("hotbar", "hotbar_selection", "hotbar_offhand_left", "hotbar_offhand_right",
                "food_full", "food_half", "food_empty", "heart/full", "heart/half", "heart/container",
                "heart/full_blinking", "heart/half_blinking", "heart/container_blinking")) {
            HUD.put(Identifier.ofVanilla("hud/" + sprite), Identifier.of("snowless", "hud/" + sprite));
        }
    }

    private PvpSkins() {}

    private static void register(String item) {
        Identifier original = Identifier.ofVanilla(item);
        Identifier[] variants = new Identifier[5];
        for (int i = ArmorSkins.GREY; i < variants.length; i++) {
            variants[i] = i == ArmorSkins.PIGLET && item.equals("ender_pearl")
                    ? original : Identifier.of("snowless", ArmorSkins.pack(i) + "_" + item);
        }
        ITEMS.put(original, variants);
    }

    public static Identifier item(Identifier original, LivingEntity owner) {
        if (com.snowless.visual.SnowlessClient.CONFIG == null) return original;
        int style = ArmorSkins.defaultPack();
        if (style == 0 || (style != ArmorSkins.GREY && owner != null && owner != MinecraftClient.getInstance().player)) return original;
        Identifier[] variants = ITEMS.get(original);
        return variants == null ? original : variants[style];
    }

    public static Identifier hud(Identifier original) {
        return ArmorSkins.grey() ? HUD.getOrDefault(original, original) : original;
    }
}
