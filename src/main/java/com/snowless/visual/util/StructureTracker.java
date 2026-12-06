package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BrushableBlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.EndPortalBlockEntity;
import net.minecraft.block.entity.MobSpawnerBlockEntity;
import net.minecraft.block.entity.SculkCatalystBlockEntity;
import net.minecraft.block.entity.SculkShriekerBlockEntity;
import net.minecraft.block.entity.TrappedChestBlockEntity;
import net.minecraft.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.block.entity.VaultBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.vehicle.ChestMinecartEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class StructureTracker {

    public static final class Entry {
        public final String kind;
        public String label;
        public final int color;
        public BlockPos pos;
        public double distance;
        public int count;

        Entry(String kind, String label, int color, BlockPos pos, double distance) {
            this.kind = kind;
            this.label = label;
            this.color = color;
            this.pos = pos;
            this.distance = distance;
            this.count = 1;
        }
    }

    private static List<Entry> entries = List.of();
    private static int tickCounter = 0;

    private StructureTracker() {}

    public static List<Entry> getEntries() {
        return entries;
    }

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.structureTracker
                || client == null || client.player == null || client.world == null) {
            entries = List.of();
            return;
        }

        if (++tickCounter < 15) return;
        tickCounter = 0;

        ClientWorld world = client.world;
        BlockPos playerPos = client.player.getBlockPos();
        ChunkPos centerChunk = client.player.getChunkPos();
        int radius = Math.min(12, client.options.getClampedViewDistance());
        boolean isOverworld = world.getRegistryKey() == World.OVERWORLD;
        boolean isNether = world.getRegistryKey() == World.NETHER;

        List<Entry> found = new ArrayList<>();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int cx = centerChunk.x + dx;
                int cz = centerChunk.z + dz;
                if (!world.getChunkManager().isChunkLoaded(cx, cz)) continue;

                WorldChunk chunk = world.getChunk(cx, cz);
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getPos();
                    double dist = Math.sqrt(pos.getSquaredDistance(playerPos));

                    if (be instanceof MobSpawnerBlockEntity spawner) {
                        String mob = getSpawnerMobName(spawner, world, pos);
                        String title = mob.isEmpty() ? "Спавнер" : ("Спавнер: " + mob);
                        mergeOrAdd(found, "spawner_" + mob, title, 0xFF4757, pos, dist, 5.0);
                    } else if (be instanceof TrialSpawnerBlockEntity || be instanceof VaultBlockEntity) {
                        mergeOrAdd(found, "trial", "Дворец испытаний", 0xFF9F43, pos, dist, 52.0);
                    } else if (be instanceof EndPortalBlockEntity) {
                        mergeOrAdd(found, "stronghold", "Портал в Энд", 0xA855FF, pos, dist, 40.0);
                    } else if ((be instanceof SculkShriekerBlockEntity || be instanceof SculkCatalystBlockEntity)
                            && pos.getY() < 0) {
                        mergeOrAdd(found, "ancient_city", "Древний город", 0x2EE6D6, pos, dist, 56.0);
                    } else if (be instanceof BrushableBlockEntity) {
                        mergeOrAdd(found, "trail_ruins", "Руины тропы", 0xD4A373, pos, dist, 36.0);
                    } else if (be instanceof ChestBlockEntity || be instanceof TrappedChestBlockEntity) {
                        if (isOverworld && pos.getY() < 54) {
                            mergeOrAdd(found, "ug_chest", "Подзем. сундук", 0xFFD452, pos, dist, 20.0);
                        } else if (isNether) {
                            mergeOrAdd(found, "nether_chest", "Бастион / Крепость", 0xFFCA3A, pos, dist, 36.0);
                        } else if (!isOverworld) {
                            mergeOrAdd(found, "end_chest", "Город Энда", 0xC77DFF, pos, dist, 36.0);
                        }
                    }
                }
            }
        }

        // Вагонетки с сундуками — верный признак заброшенной шахты
        for (Entity e : world.getEntities()) {
            if (e instanceof ChestMinecartEntity) {
                BlockPos pos = e.getBlockPos();
                double dist = Math.sqrt(pos.getSquaredDistance(playerPos));
                mergeOrAdd(found, "mineshaft", "Шахта (вагонетка)", 0x7BED9F, pos, dist, 42.0);
            }
        }

        found.sort(Comparator.comparingDouble(a -> a.distance));
        if (found.size() > 8) {
            entries = new ArrayList<>(found.subList(0, 8));
        } else {
            entries = found;
        }
    }

    private static void mergeOrAdd(List<Entry> list, String kind, String baseLabel, int color,
                                   BlockPos pos, double dist, double mergeRadius) {
        double maxSq = mergeRadius * mergeRadius;
        for (Entry e : list) {
            if (e.kind.equals(kind) && e.pos.getSquaredDistance(pos) <= maxSq) {
                e.count++;
                if (dist < e.distance) {
                    e.distance = dist;
                    e.pos = pos;
                }
                if (e.count > 1) {
                    e.label = baseLabel + " x" + e.count;
                }
                return;
            }
        }
        list.add(new Entry(kind, baseLabel, color, pos, dist));
    }

    private static String getSpawnerMobName(MobSpawnerBlockEntity spawner, ClientWorld world, BlockPos pos) {
        try {
            Entity rendered = spawner.getLogic().getRenderedEntity(world, pos);
            if (rendered != null) {
                String name = rendered.getType().getName().getString();
                if (name != null && name.length() > 14) {
                    return name.substring(0, 14);
                }
                return name != null ? name : "";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}