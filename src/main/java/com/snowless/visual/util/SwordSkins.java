package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Identifier;

import java.util.Set;

/**
 * Скины мечей из косметики. Модели лежат внутри мода (assets/snowless/items/*.json),
 * поэтому ничего качать не нужно: при отрисовке любого меча своего игрока (в руке, в инвентаре,
 * в хотбаре) вместо ванильной модели подставляется выбранная. Мечи других игроков не трогаем.
 */
public final class SwordSkins {
    /** После трёх отдельных моделей идут комплекты в порядке ArmorSkins. */
    private static final Identifier[] MODELS = {
            null,
            Identifier.of("snowless", "sword_iron"),
            Identifier.of("snowless", "sword_royal"),
            Identifier.of("snowless", "sword_scythe")
    };

    private static final Set<String> PIGLET = Set.of("diamond_sword", "netherite_sword");
    private static final Set<String> DRAGON = Set.of("diamond_sword", "golden_sword", "iron_sword", "netherite_sword", "stone_sword");
    private static final Set<String> GREY = Set.of("diamond_sword", "golden_sword", "iron_sword", "netherite_sword", "stone_sword", "wooden_sword");

    /** Превью в меню: принудительный стиль на время отрисовки ячейки (-1 — выключено). */
    public static int forcedStyle = -1;

    private static final java.util.Map<String, Identifier> ID_CACHE = new java.util.HashMap<>();

    private SwordSkins() {}

    public static Identifier override(ItemStack stack, LivingEntity entity, Identifier original) {
        if (SnowlessClient.CONFIG == null || stack.isEmpty()) return original;
        int style = forcedStyle >= 0 ? forcedStyle : SnowlessClient.CONFIG.getSwordStyle();
        int packStyle = style == 0 ? ArmorSkins.defaultPack() : style - (MODELS.length - 1);
        if (style == 0 && packStyle == 0) return original;
        if (!stack.isIn(ItemTags.SWORDS)) return original;
        if (packStyle != ArmorSkins.GREY && forcedStyle < 0 && entity != null && entity != MinecraftClient.getInstance().player) return original;
        if (style > 0 && style < MODELS.length) return MODELS[style];
        String pack = ArmorSkins.pack(packStyle);
        if (pack == null) return original;
        String name = Registries.ITEM.getId(stack.getItem()).getPath();
        Set<String> has = pack.equals("dragon") ? DRAGON : packStyle == ArmorSkins.PIGLET ? PIGLET : GREY;
        if (!has.contains(name)) name = name.equals("wooden_sword") && has.contains("stone_sword") ? "stone_sword" : "diamond_sword";
        String path = pack + "_" + name;
        Identifier id = ID_CACHE.get(path);
        if (id == null) { id = Identifier.of("snowless", path); ID_CACHE.put(path, id); }
        return id;
    }
}
