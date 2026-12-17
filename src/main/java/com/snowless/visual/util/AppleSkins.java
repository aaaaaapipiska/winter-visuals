package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;

/**
 * Скины золотого и зачарованного яблока. У зачарованного остаётся ванильный блеск —
 * он берётся из самого предмета, а не из модели.
 */
public final class AppleSkins {
    private static final Identifier[] MODELS = {
            null,
            Identifier.of("snowless", "dragon_golden_apple"),
            Identifier.of("snowless", "grey_golden_apple"),
            Identifier.of("snowless", "piglet_golden_apple"),
            Identifier.of("snowless", "pasikk_golden_apple")
    };

    public static int forcedStyle = -1;

    private AppleSkins() {}

    public static Identifier override(ItemStack stack, LivingEntity entity, Identifier original) {
        if (SnowlessClient.CONFIG == null || stack.isEmpty()) return original;
        if (!stack.isOf(Items.GOLDEN_APPLE) && !stack.isOf(Items.ENCHANTED_GOLDEN_APPLE)) return original;
        int style = forcedStyle >= 0 ? forcedStyle : SnowlessClient.CONFIG.getAppleStyle();
        if (style == 0) style = ArmorSkins.defaultPack();
        if (style <= 0 || style >= MODELS.length) return original;
        if (style != ArmorSkins.GREY && forcedStyle < 0 && entity != null && entity != MinecraftClient.getInstance().player) return original;
        return MODELS[style];
    }
}
