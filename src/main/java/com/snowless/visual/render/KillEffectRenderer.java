package com.snowless.visual.render;

import com.snowless.visual.config.ParticleProfile;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class KillEffectRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("snowless-kill");
    private static final long TRACK_NS = 4_500_000_000L;
    private static final int MAX_ACTIVE = 4;
    private static final Map<LivingEntity, Long> tracked = new IdentityHashMap<>();
    private static final List<DeathEffect> active = new ArrayList<>(MAX_ACTIVE);
    private static ClientWorld world;
    private static long lastPreview;

    private KillEffectRenderer() {}

    public static void preload() { DeathMaterial.load(); }
    public static void shutdown() {
        DeathMaterial.close();
        active.clear();
        tracked.clear();
        world = null;
    }

    private static boolean ready(MinecraftClient client) {
        boolean enabled = client.world != null && client.player != null
                && SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.killEffect;
        if (world != client.world || !enabled) {
            if (!tracked.isEmpty()) tracked.clear();
            active.clear();
            world = client.world;
        }
        return enabled;
    }

    public static boolean isHidden(Entity entity) {
        if (active.isEmpty() || entity.isAlive()) return false;
        for (int i = 0; i < active.size(); i++) {
            if (active.get(i).victim == entity) return true;
        }
        return false;
    }

    public static void triggerPreview(boolean force) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!ready(client)) return;
        long now = System.nanoTime();
        if (!force && now - lastPreview < 1_350_000_000L) return;
        lastPreview = now;
        active.removeIf(effect -> effect.victim == null);
        spawn(client.player, true, now);
    }

    public static void onAttack(LivingEntity target) {
        if (target == null || target instanceof ArmorStandEntity || !target.isAlive()) return;
        if (ready(MinecraftClient.getInstance())) tracked.put(target, System.nanoTime());
    }

    public static void tick(MinecraftClient client) {
        if (!ready(client) || tracked.isEmpty()) return;
        long now = System.nanoTime();
        var it = tracked.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            LivingEntity target = entry.getKey();
            if (now - entry.getValue() <= TRACK_NS && target.getWorld() == world) {
                if (target.isDead() || target.getHealth() <= 0 || target.deathTime > 0) {
                    spawn(target, false, now);
                } else if (!target.isRemoved()) {
                    continue;
                }
            }
            it.remove();
        }
    }

    private static void spawn(LivingEntity entity, boolean preview, long now) {
        if (entity.isInvisible() || (preview && active.size() >= MAX_ACTIVE)) return;
        try {
            var cfg = SnowlessClient.CONFIG;
            int style = cfg.getKillEffectStyle();
            DeathModel model = DeathModel.capture(entity, style);
            if (model == null) return;
            var effect = new DeathEffect(entity, preview, model, style, cfg.getKillEffectColor(), now);
            if (active.size() >= MAX_ACTIVE) active.remove(0);
            active.add(effect);
            ParticleStudio.emit(ParticleProfile.KILL,entity.getPos().add(0,entity.getHeight()*.6,0),28);
        } catch (RuntimeException | LinkageError error) {
            // Несовместимая сторонняя модель остаётся в ванильном рендере.
            LOG.warn("Cannot capture death model for {}", entity.getType(), error);
        }
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!ready(client) || active.isEmpty() || context.matrixStack() == null) return;
        long now = System.nanoTime();
        Vec3d camera = context.camera().getPos();
        Matrix4f view = context.matrixStack().peek().getPositionMatrix();
        boolean accents = false;
        for (int i = active.size() - 1; i >= 0; i--) {
            DeathEffect effect = active.get(i);
            if (!effect.update(now, client.isPaused(), view, camera)) active.remove(i);
            else accents |= effect.hasAccents();
        }
        if (active.isEmpty()) return;

        int previousTexture = RenderSystem.getShaderTexture(0);
        var shader = RenderSystem.getShader();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(ShaderProgramKeys.POSITION_TEX_COLOR);
            for (int i = 0; i < active.size(); i++) active.get(i).drawModel();
            if (!accents) return;

            // Все нимбы и все осколки кадра попадают в один буфер.
            RenderSystem.disableCull();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            BufferBuilder buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            for (int i = 0; i < active.size(); i++) active.get(i).drawAccents(buffer);
            BuiltBuffer built = buffer.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.setShaderTexture(0, previousTexture);
            if (shader != null) RenderSystem.setShader(shader);
            else RenderSystem.clearShader();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
