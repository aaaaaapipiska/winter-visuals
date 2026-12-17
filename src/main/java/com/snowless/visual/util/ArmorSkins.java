package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.item.equipment.EquipmentAsset;
import net.minecraft.item.equipment.EquipmentAssetKeys;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.Identifier;

/**
 * Локальные скины брони. Grey также меняет экипировку в мире, в том числе на стойках.
 * Ассеты лежат в assets/snowless/equipment/<пак>_<материал>.json.
 */
public final class ArmorSkins {
    public static final int GREY = 2;
    public static final int PIGLET = 3;
    private static final String[] PACKS = {null, "dragon", "grey", "piglet", "pasikk"};

    public static boolean grey() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.getArmorStyle() == GREY;
    }

    public static int defaultPack() {
        int style = SnowlessClient.CONFIG.getArmorStyle();
        return style >= GREY ? style : 0;
    }

    /** Сейчас рисуется броня своего игрока (ставится в ArmorFeatureRendererMixin). */
    public static boolean renderingSelf = false;

    private ArmorSkins() {}

    public static String pack(int style) {
        return style > 0 && style < PACKS.length ? PACKS[style] : null;
    }

    /** Текстура для превью в меню: humanoid (верх и ботинки) или humanoid_leggings. */
    public static Identifier texture(int style, String material, boolean leggings) {
        String pack = pack(style);
        String layer = leggings ? "humanoid_leggings" : "humanoid";
        if (pack == null) return Identifier.ofVanilla("textures/entity/equipment/" + layer + "/" + material + ".png");
        return Identifier.of("snowless", "textures/entity/equipment/" + layer + "/" + pack + "_" + material + ".png");
    }

    public static RegistryKey<EquipmentAsset> override(RegistryKey<EquipmentAsset> original) {
        if (SnowlessClient.CONFIG == null || (!renderingSelf && !grey())) return original;
        String pack = pack(SnowlessClient.CONFIG.getArmorStyle());
        if (pack == null) return original;
        String mat;
        if (original.equals(EquipmentAssetKeys.DIAMOND)) mat = "diamond";
        else if (original.equals(EquipmentAssetKeys.NETHERITE)) mat = "netherite";
        else return original;
        return RegistryKey.of(EquipmentAssetKeys.REGISTRY_KEY, Identifier.of("snowless", pack + "_" + mat));
    }
}
