package com.snowless.visual.render;

import com.snowless.visual.config.ParticleProfile;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.Items;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class EnderPearlRenderer {
    private static final long TRAIL_LINGER_MS = 2200L;

    private static class PearlTrack {
        final List<Vec3d> points = new ArrayList<>();
        long lastSeenMs;
        TrajectoryFx.Sim prediction;
    }

    private static final Map<Integer, PearlTrack> OTHER_PEARLS = new LinkedHashMap<>();
    private static Object lastWorldRef = null;

    private EnderPearlRenderer() {}

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.pearlTrails
                || client.world == null || client.player == null) {
            lastWorldRef = null;
            OTHER_PEARLS.clear();
            return;
        }

        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            OTHER_PEARLS.clear();
        }

        long now = System.currentTimeMillis();
        for (Entity entity : com.snowless.visual.util.ClientProjectiles.thrown()) {
            if (entity instanceof EnderPearlEntity pearl) {
                if (ParticleStudio.custom(ParticleProfile.PEARL)) {
                    ParticleStudio.emit(ParticleProfile.PEARL,pearl.getPos(),2);
                    continue;
                }
                Entity owner = pearl.getOwner();
                if (owner != null && owner.equals(client.player)) continue;

                PearlTrack track = OTHER_PEARLS.computeIfAbsent(pearl.getId(), k -> new PearlTrack());
                Vec3d pos = pearl.getPos();
                if (track.points.isEmpty() || track.points.get(track.points.size() - 1).squaredDistanceTo(pos) > 0.01) {
                    track.points.add(pos);
                    if (track.points.size() > 160) {
                        track.points.remove(0);
                    }
                }
                track.lastSeenMs = now;
                track.prediction = null;
            }
        }

        OTHER_PEARLS.entrySet().removeIf(entry -> now - entry.getValue().lastSeenMs > TRAIL_LINGER_MS);
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || client.world == null || matrices == null) return;

        boolean mainPearl = player.getMainHandStack().isOf(Items.ENDER_PEARL);
        boolean drawPred = SnowlessClient.CONFIG.pearlTrajectory
                && (mainPearl || player.getOffHandStack().isOf(Items.ENDER_PEARL));
        boolean drawOthers = SnowlessClient.CONFIG.pearlTrails && !OTHER_PEARLS.isEmpty();
        var route=com.snowless.visual.util.AutoWarden.route();
        if (!drawPred && !drawOthers && route.size()<2) return;

        Vec3d cam = context.camera().getPos();
        float tickDelta = context.tickCounter().getTickDelta(false);
        Matrix4f m = matrices.peek().getPositionMatrix();

        Fog prevFog = RenderSystem.getShaderFog();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (route.size()>=2) TrajectoryFx.drawPath(buf, m, cam, route, 0xC4BDFF, .8f, 1.4f);
            if (drawPred) drawPrediction(client, player, tickDelta, cam, m, buf);

            if (drawOthers) {
                long now = System.currentTimeMillis();
                int col = SnowlessClient.CONFIG.getPaletteStart();
                for (Map.Entry<Integer, PearlTrack> en : OTHER_PEARLS.entrySet()) {
                    PearlTrack track = en.getValue();
                    if (track.points.size() < 2) continue;
                    float fade = Math.max(0f, 1f - (now - track.lastSeenMs) / (float) TRAIL_LINGER_MS);
                    if (fade <= 0.02f) continue;
                    TrajectoryFx.drawPath(buf, m, cam, track.points, col, fade, 1.35f);

                    // Куда долетит чужой перл: досчитываем от текущей позиции и скорости
                    Entity e = client.world.getEntityById(en.getKey());
                    if (e instanceof EnderPearlEntity pearl && pearl.isAlive()) {
                        // Позиция и скорость сущности обновляются раз за тик.
                        if (track.prediction == null) {
                            Entity owner = pearl.getOwner();
                            track.prediction = TrajectoryFx.simulate(client.world, owner != null ? owner : pearl,
                                    pearl.getPos(), pearl.getVelocity(), 0.03, 0.99, 0.8, TrajectoryFx.Order.THROWN, 120);
                        }
                        TrajectoryFx.Sim sim = track.prediction;
                        if (sim.points.size() >= 2) TrajectoryFx.drawPath(buf, m, cam, sim.points, col, 0.45f, 1.25f);
                        if (sim.impact != null) TrajectoryFx.drawImpact(buf, m, cam, sim.impact, sim.face, col, 0.9f, 0.4f);
                    }
                }
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /**
     * Свой перл точно как в ванилле: EnderPearlItem → setVelocity(user, pitch, yaw, 0, 1.5, 1)
     * (со скоростью игрока), старт с глаз - 0.1, ThrownEntity: гравитация 0.03 → сопротивление → сдвиг.
     */
    private static void drawPrediction(MinecraftClient client, ClientPlayerEntity player, float tickDelta,
                                       Vec3d cam, Matrix4f m, BufferBuilder buf) {
        Vec3d start = player.getCameraPosVec(tickDelta).add(0, -0.1, 0);
        Vec3d vel = TrajectoryFx.launch(player, player.getPitch(tickDelta), player.getYaw(tickDelta), 0f, 1.5f, true);
        TrajectoryFx.Sim sim = TrajectoryFx.simulate(client.world, player, start, vel, 0.03, 0.99, 0.8,
                TrajectoryFx.Order.THROWN, 160);
        if (sim.points.size() < 2) return;
        int col = SnowlessClient.CONFIG.getTrailColor();
        TrajectoryFx.drawPath(buf, m, cam, sim.points, col, 1f, 1.65f);
        if (sim.entity != null) TrajectoryFx.drawEntityHit(buf, m, cam, sim.entity, sim.impact, col, 1f);
        else if (sim.impact != null) TrajectoryFx.drawImpact(buf, m, cam, sim.impact, sim.face, col, 1f, 0.45f);
    }
}
