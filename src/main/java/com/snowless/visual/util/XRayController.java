package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.text.Text;

import java.util.HashSet;
import java.util.Set;

public final class XRayController {
    private static boolean enabled = false;

    private static final Set<Block> ALWAYS_ORES = new HashSet<>();
    private static final Set<Block> COAL_ORES = new HashSet<>();
    private static final Set<Block> COPPER_ORES = new HashSet<>();
    private static final Set<Block> IRON_ORES = new HashSet<>();
    private static final Set<Block> GOLD_ORES = new HashSet<>();
    private static final Set<Block> REDSTONE_ORES = new HashSet<>();
    private static final Set<Block> LAPIS_ORES = new HashSet<>();
    private static final Set<Block> QUARTZ_ORES = new HashSet<>();
    private static final Set<Block> DUNGEON_BLOCKS = new HashSet<>();

    static {
        // Редкие руды (видны всегда)
        ALWAYS_ORES.add(Blocks.DIAMOND_ORE);
        ALWAYS_ORES.add(Blocks.DEEPSLATE_DIAMOND_ORE);
        ALWAYS_ORES.add(Blocks.DIAMOND_BLOCK);
        ALWAYS_ORES.add(Blocks.ANCIENT_DEBRIS);
        ALWAYS_ORES.add(Blocks.EMERALD_ORE);
        ALWAYS_ORES.add(Blocks.DEEPSLATE_EMERALD_ORE);

        // Фильтруемые руды
        COAL_ORES.add(Blocks.COAL_ORE);
        COAL_ORES.add(Blocks.DEEPSLATE_COAL_ORE);

        COPPER_ORES.add(Blocks.COPPER_ORE);
        COPPER_ORES.add(Blocks.DEEPSLATE_COPPER_ORE);
        COPPER_ORES.add(Blocks.RAW_COPPER_BLOCK);

        IRON_ORES.add(Blocks.IRON_ORE);
        IRON_ORES.add(Blocks.DEEPSLATE_IRON_ORE);
        IRON_ORES.add(Blocks.RAW_IRON_BLOCK);

        GOLD_ORES.add(Blocks.GOLD_ORE);
        GOLD_ORES.add(Blocks.DEEPSLATE_GOLD_ORE);
        GOLD_ORES.add(Blocks.NETHER_GOLD_ORE);
        GOLD_ORES.add(Blocks.GILDED_BLACKSTONE);
        GOLD_ORES.add(Blocks.RAW_GOLD_BLOCK);
        GOLD_ORES.add(Blocks.GOLD_BLOCK);

        REDSTONE_ORES.add(Blocks.REDSTONE_ORE);
        REDSTONE_ORES.add(Blocks.DEEPSLATE_REDSTONE_ORE);

        LAPIS_ORES.add(Blocks.LAPIS_ORE);
        LAPIS_ORES.add(Blocks.DEEPSLATE_LAPIS_ORE);

        QUARTZ_ORES.add(Blocks.NETHER_QUARTZ_ORE);

        // Спавнеры, лут, декор шахт и данжей
        Block[] dungeons = {
                Blocks.SPAWNER, Blocks.TRIAL_SPAWNER, Blocks.VAULT,
                Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL, Blocks.ENDER_CHEST,
                Blocks.BOOKSHELF, Blocks.CHISELED_BOOKSHELF, Blocks.COBWEB,
                Blocks.RAIL, Blocks.POWERED_RAIL, Blocks.DETECTOR_RAIL, Blocks.ACTIVATOR_RAIL,
                Blocks.TORCH, Blocks.WALL_TORCH, Blocks.SOUL_TORCH, Blocks.SOUL_WALL_TORCH,
                Blocks.LANTERN, Blocks.SOUL_LANTERN, Blocks.CHAIN, Blocks.LADDER, Blocks.IRON_BARS,
                Blocks.TNT, Blocks.ENCHANTING_TABLE, Blocks.BREWING_STAND, Blocks.CAULDRON,
                Blocks.ANVIL, Blocks.BELL, Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.SMOKER, Blocks.BLAST_FURNACE,
                // Сокровищницы и Крепость
                Blocks.MOSSY_COBBLESTONE, Blocks.COBBLESTONE,
                Blocks.STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS, Blocks.CHISELED_STONE_BRICKS,
                Blocks.INFESTED_STONE_BRICKS, Blocks.INFESTED_MOSSY_STONE_BRICKS,
                Blocks.INFESTED_CRACKED_STONE_BRICKS, Blocks.INFESTED_CHISELED_STONE_BRICKS,
                Blocks.END_PORTAL_FRAME, Blocks.END_PORTAL, Blocks.IRON_DOOR,
                // Древний город
                Blocks.REINFORCED_DEEPSLATE, Blocks.DEEPSLATE_BRICKS, Blocks.CRACKED_DEEPSLATE_BRICKS,
                Blocks.DEEPSLATE_TILES, Blocks.CRACKED_DEEPSLATE_TILES, Blocks.CHISELED_DEEPSLATE, Blocks.POLISHED_DEEPSLATE,
                Blocks.SCULK_SHRIEKER, Blocks.SCULK_CATALYST, Blocks.SCULK_SENSOR, Blocks.CALIBRATED_SCULK_SENSOR,
                Blocks.GRAY_WOOL, Blocks.BLUE_WOOL, Blocks.LIGHT_BLUE_WOOL, Blocks.CYAN_WOOL,
                // Дворец испытаний
                Blocks.TUFF_BRICKS, Blocks.POLISHED_TUFF, Blocks.CHISELED_TUFF, Blocks.CHISELED_TUFF_BRICKS,
                Blocks.COPPER_GRATE, Blocks.EXPOSED_COPPER_GRATE, Blocks.WEATHERED_COPPER_GRATE, Blocks.OXIDIZED_COPPER_GRATE,
                Blocks.WAXED_COPPER_GRATE, Blocks.WAXED_EXPOSED_COPPER_GRATE, Blocks.WAXED_WEATHERED_COPPER_GRATE, Blocks.WAXED_OXIDIZED_COPPER_GRATE,
                Blocks.COPPER_BULB, Blocks.EXPOSED_COPPER_BULB, Blocks.WEATHERED_COPPER_BULB, Blocks.OXIDIZED_COPPER_BULB,
                Blocks.WAXED_COPPER_BULB, Blocks.WAXED_EXPOSED_COPPER_BULB, Blocks.WAXED_WEATHERED_COPPER_BULB, Blocks.WAXED_OXIDIZED_COPPER_BULB,
                Blocks.CHISELED_COPPER, Blocks.EXPOSED_CHISELED_COPPER, Blocks.WEATHERED_CHISELED_COPPER, Blocks.OXIDIZED_CHISELED_COPPER,
                Blocks.WAXED_CHISELED_COPPER, Blocks.WAXED_EXPOSED_CHISELED_COPPER, Blocks.WAXED_WEATHERED_CHISELED_COPPER, Blocks.WAXED_OXIDIZED_CHISELED_COPPER,
                Blocks.CUT_COPPER, Blocks.OXIDIZED_CUT_COPPER, Blocks.WAXED_CUT_COPPER, Blocks.WAXED_OXIDIZED_CUT_COPPER,
                Blocks.WAXED_COPPER_BLOCK, Blocks.WAXED_OXIDIZED_COPPER,
                // Адская крепость и Бастион
                Blocks.NETHER_BRICKS, Blocks.NETHER_BRICK_FENCE, Blocks.NETHER_BRICK_STAIRS,
                Blocks.CHISELED_NETHER_BRICKS, Blocks.CRACKED_NETHER_BRICKS, Blocks.NETHER_WART,
                Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS,
                Blocks.CHISELED_POLISHED_BLACKSTONE, Blocks.POLISHED_BLACKSTONE,
                Blocks.LODESTONE, Blocks.RESPAWN_ANCHOR,
                // Храмы, монументы, руины, жеоды и безопасность
                Blocks.PRISMARINE, Blocks.PRISMARINE_BRICKS, Blocks.DARK_PRISMARINE, Blocks.SEA_LANTERN,
                Blocks.SPONGE, Blocks.WET_SPONGE, Blocks.CUT_SANDSTONE, Blocks.CHISELED_SANDSTONE,
                Blocks.TERRACOTTA, Blocks.ORANGE_TERRACOTTA, Blocks.BLUE_TERRACOTTA,
                Blocks.SUSPICIOUS_SAND, Blocks.SUSPICIOUS_GRAVEL, Blocks.BUDDING_AMETHYST,
                Blocks.LAVA
        };
        for (Block b : dungeons) {
            DUNGEON_BLOCKS.add(b);
        }
    }

    private XRayController() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static boolean isFullbrightActive() {
        return enabled || (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.fullbright);
    }

    public static void setEnabled(boolean value, MinecraftClient client, boolean notify) {
        if (enabled == value) return;
        enabled = value;
        reloadChunks(client);
        if (notify && client != null && client.player != null) {
            client.player.sendMessage(Text.literal("§bSnowless §7• §fX-Ray " + (enabled ? "§aвключён" : "§7выключен")), true);
        }
    }

    public static void toggle(MinecraftClient client) {
        setEnabled(!enabled, client, true);
    }

    public static void reloadChunksIfEnabled() {
        if (enabled) {
            reloadChunks(MinecraftClient.getInstance());
        }
    }

    private static void reloadChunks(MinecraftClient client) {
        if (client != null && client.worldRenderer != null) {
            client.worldRenderer.reload();
        }
    }

    public static boolean shouldHide(BlockState state) {
        if (!enabled || state == null) return false;
        // Не трогаем встроенный сервер в одиночной игре
        if ("Server thread".equals(Thread.currentThread().getName())) return false;
        return !isVisible(state);
    }

    public static boolean isVisible(BlockState state) {
        if (state == null || state.isAir()) return false;
        Block block = state.getBlock();
        SnowlessConfig cfg = SnowlessClient.CONFIG;

        if (ALWAYS_ORES.contains(block)) return true;
        if (COAL_ORES.contains(block)) return cfg == null || !cfg.xrayHideCoal;
        if (COPPER_ORES.contains(block)) return cfg == null || !cfg.xrayHideCopper;
        if (IRON_ORES.contains(block)) return cfg == null || !cfg.xrayHideIron;
        if (GOLD_ORES.contains(block)) return cfg == null || !cfg.xrayHideGold;
        if (REDSTONE_ORES.contains(block)) return cfg == null || !cfg.xrayHideRedstone;
        if (LAPIS_ORES.contains(block)) return cfg == null || !cfg.xrayHideLapis;
        if (QUARTZ_ORES.contains(block)) return cfg == null || !cfg.xrayHideQuartz;

        if (cfg == null || cfg.xrayShowDungeons) {
            if (DUNGEON_BLOCKS.contains(block)) return true;
            if (state.isIn(BlockTags.PLANKS)
                    || state.isIn(BlockTags.LOGS)
                    || state.isIn(BlockTags.FENCES)
                    || state.isIn(BlockTags.WOODEN_STAIRS)
                    || state.isIn(BlockTags.WOODEN_SLABS)
                    || state.isIn(BlockTags.WOODEN_DOORS)
                    || state.isIn(BlockTags.WOODEN_TRAPDOORS)) {
                return true;
            }
        }

        return false;
    }
}