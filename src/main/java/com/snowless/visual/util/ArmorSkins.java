package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.item.equipment.EquipmentAsset;
import net.minecraft.item.equipment.EquipmentAssetKeys;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.Identifier;

/**
 * Скины алмазной и незеритовой брони на своём игроке. Остальная броня и броня других игроков — ванильная.
 * Ассеты лежат в assets/snowless/equipment/<пак>_<материал>.json.
 */
public final class ArmorSkins {
    private static final String[] PACKS = {null, "dragon", "grey"};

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
        if (!renderingSelf || SnowlessClient.CONFIG == null) return original;
        String pack = pack(SnowlessClient.CONFIG.getArmorStyle());
        if (pack == null) return original;
        String mat;
        if (original.equals(EquipmentAssetKeys.DIAMOND)) mat = "diamond";
        else if (original.equals(EquipmentAssetKeys.NETHERITE)) mat = "netherite";
        else return original;
        return RegistryKey.of(EquipmentAssetKeys.REGISTRY_KEY, Identifier.of("snowless", pack + "_" + mat));
    }
}
