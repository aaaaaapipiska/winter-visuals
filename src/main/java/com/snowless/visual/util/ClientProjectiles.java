package com.snowless.visual.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;

import java.util.LinkedHashSet;
import java.util.Set;

/** Client-thread index shared by trails and cooldown tracking. */
public final class ClientProjectiles {
    private static final Set<ThrownItemEntity> thrown = new LinkedHashSet<>();
    private static final Set<PersistentProjectileEntity> arrows = new LinkedHashSet<>();
    private static ClientWorld world;

    private ClientProjectiles() {}

    public static void register() {
        ClientEntityEvents.ENTITY_LOAD.register((entity, source) -> {
            if (source == world) add(entity);
        });
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, source) -> {
            if (source != world) return;
            if (entity instanceof ThrownItemEntity item) thrown.remove(item);
            if (entity instanceof PersistentProjectileEntity arrow) arrows.remove(arrow);
        });
    }

    private static void add(Entity entity) {
        if (entity instanceof ThrownItemEntity item) thrown.add(item);
        if (entity instanceof PersistentProjectileEntity arrow) arrows.add(arrow);
    }

    public static void switchWorld(ClientWorld current) {
        if (current == world) return;
        thrown.clear();
        arrows.clear();
        world = current;
        // Initial chunks can arrive before the first client tick.
        if (world != null) for (Entity entity : world.getEntities()) add(entity);
    }

    public static Iterable<ThrownItemEntity> thrown() { return thrown; }
    public static Iterable<PersistentProjectileEntity> arrows() { return arrows; }
}
