package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Identifier;

/**
 * Скины мечей из косметики. Модели лежат внутри мода (assets/snowless/items/sword_*.json),
 * поэтому ничего качать не нужно: при отрисовке любого меча своего игрока (в руке, в инвентаре,
 * в хотбаре) вместо ванильной модели подставляется выбранная. Мечи других игроков не трогаем.
 */
public final class SwordSkins {
    /** Индекс стиля 1..N → модель. 0 — ванилла. */
    private static final Identifier[] MODELS = {
            null,
            Identifier.of("snowless", "sword_iron"),
            Identifier.of("snowless", "sword_royal"),
            Identifier.of("snowless", "sword_scythe")
    };

    /** Превью в меню: принудительный стиль на время отрисовки ячейки (-1 — выключено). */
    public static int forcedStyle = -1;

    private SwordSkins() {}

    public static Identifier override(ItemStack stack, LivingEntity entity, Identifier original) {
        if (SnowlessClient.CONFIG == null || stack.isEmpty() || !stack.isIn(ItemTags.SWORDS)) return original;
        int style = forcedStyle >= 0 ? forcedStyle : SnowlessClient.CONFIG.getSwordStyle();
        if (style <= 0 || style >= MODELS.length) return original;
        if (forcedStyle < 0 && entity != null && entity != MinecraftClient.getInstance().player) return original;
        return MODELS[style];
    }
}
