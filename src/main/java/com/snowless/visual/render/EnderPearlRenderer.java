package com.snowless.visual.render;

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
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class EnderPearlRenderer {
    private static final long TRAIL_LINGER_MS = 2200L;

    private static class PearlTrack {
        final List<Vec3d> points = new ArrayList<>();
        long lastSeenMs;
    }

    private static final Map<Integer, PearlTrack> OTHER_PEARLS = new LinkedHashMap<>();
    private static Object lastWorldRef = null;

    private EnderPearlRenderer() {}

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.pearlTrails
                || client.world == null || client.player == null) {
            OTHER_PEARLS.clear();
            return;
        }

        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            OTHER_PEARLS.clear();
        }

        long now = System.currentTimeMillis();
        for (Entity entity : client.world.getEntities()) {
            if (entity instanceof EnderPearlEntity pearl) {
                Entity owner = pearl.getOwner();
                // Пропускаем собственные пёрлы, отслеживаем чужие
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
            }
        }

        Iterator> it = OTHER_PEARLS.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue().lastSeenMs > TRAIL_LINGER_MS) {
                it.remove();
            }
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        boolean drawPred = SnowlessClient.CONFIG.pearlTrajectory;
        boolean drawOthers = SnowlessClient.CONFIG.pearlTrails && !OTHER_PEARLS.isEmpty();
        if (!drawPred && !drawOthers) return;

        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || client.world == null || matrices == null) return;

        Vec3d cam = context.camera().getPos();
        float tickDelta = context.tickCounter().getTickDelta(false);

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            RenderSystem.lineWidth(1.6f);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder lineBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
            boolean hasLines = false;

            // 1. Прогноз траектории собственного эндер перла в руке
            if (drawPred) {
                boolean mainPearl = player.getMainHandStack().isOf(Items.ENDER_PEARL);
                boolean offPearl = !mainPearl && player.getOffHandStack().isOf(Items.ENDER_PEARL);
                if (mainPearl || offPearl) {
                    hasLines |= buildPrediction(client, player, tickDelta, mainPearl, cam, m, lineBuf);
                }
            }

            // 2. Следы эндер перлов других игроков
            if (drawOthers) {
                long now = System.currentTimeMillis();
                int col = SnowlessClient.CONFIG.getPaletteStart();
                int cr = (col >> 16) & 0xFF;
                int cg = (col >> 8) & 0xFF;
                int cb = col & 0xFF;

                for (PearlTrack track : OTHER_PEARLS.values()) {
                    if (track.points.size() < 2) continue;
                    float ageFade = Math.max(0f, 1f - (now - track.lastSeenMs) / (float) TRAIL_LINGER_MS);
                    if (ageFade <= 0.02f) continue;

                    int n = track.points.size();
                    for (int i = 0; i < n - 1; i++) {
                        Vec3d p1 = track.points.get(i);
                        Vec3d p2 = track.points.get(i + 1);
                        float t1 = (float) i / (n - 1);
                        float t2 = (float) (i + 1) / (n - 1);
                        int a1 = Math.round(235f * ageFade * (0.25f + 0.75f * t1));
                        int a2 = Math.round(235f * ageFade * (0.25f + 0.75f * t2));

                        lineBuf.vertex(m, (float) (p1.x - cam.x), (float) (p1.y - cam.y), (float) (p1.z - cam.z))
                                .color(cr, cg, cb, a1);
                        lineBuf.vertex(m, (float) (p2.x - cam.x), (float) (p2.y - cam.y), (float) (p2.z - cam.z))
                                .color(cr, cg, cb, a2);
                        hasLines = true;
                    }

                    // Кольцо в последней точке (куда улетел чужой пёрл)
                    Vec3d end = track.points.get(n - 1);
                    drawHorizontalRing(lineBuf, m,
                            (float) (end.x - cam.x), (float) (end.y - cam.y + 0.05), (float) (end.z - cam.z),
                            0.35f, cr, cg, cb, Math.round(220f * ageFade));
                }
            }

            if (hasLines) {
                BuiltBuffer built = lineBuf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            } else {
                BuiltBuffer discard = lineBuf.endNullable();
                if (discard != null) discard.close();
            }
        } finally {
            RenderSystem.lineWidth(1.0f);
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static boolean buildPrediction(MinecraftClient client, ClientPlayerEntity player, float tickDelta,
                                           boolean mainHand, Vec3d cam, Matrix4f m, BufferBuilder lineBuf) {
        Vec3d eye = player.getCameraPosVec(tickDelta);
        Vec3d look = player.getRotationVec(tickDelta);

        // Смещаем старт чуть к руке, чтобы линия не лезла прямо в прицел
        Vec3d right = look.crossProduct(new Vec3d(0, 1, 0));
        if (right.lengthSquared() > 1e-6) {
            right = right.normalize();
        }
        double side = mainHand ? 0.16 : -0.16;
        Vec3d pos = eye.add(right.multiply(side)).add(0, -0.10, 0);
        Vec3d vel = look.multiply(1.5);

        List<Vec3d> path = new ArrayList<>(64);
        path.add(pos);
        Vec3d impact = null;

        for (int step = 0; step < 120; step++) {
            Vec3d next = pos.add(vel);
            BlockHitResult hit = client.world.raycast(new RaycastContext(
                    pos, next,
                    RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE,
                    player
            ));
            if (hit.getType() != HitResult.Type.MISS) {
                impact = hit.getPos();
                path.add(impact);
                break;
            }
            pos = next;
            path.add(pos);

            boolean inWater = client.world.getFluidState(BlockPos.ofFloored(pos)).isIn(FluidTags.WATER);
            double drag = inWater ? 0.80 : 0.99;
            vel = vel.multiply(drag).add(0.0, -0.03, 0.0);
        }

        if (path.size() < 2) return false;

        int col = SnowlessClient.CONFIG.getTrailColor();
        int cr = (col >> 16) & 0xFF;
        int cg = (col >> 8) & 0xFF;
        int cb = col & 0xFF;
        int wr = Math.round(cr + (255 - cr) * 0.65f);
        int wg = Math.round(cg + (255 - cg) * 0.65f);
        int wb = Math.round(cb + (255 - cb) * 0.65f);

        int n = path.size();
        for (int i = 0; i < n - 1; i++) {
            Vec3d p1 = path.get(i);
            Vec3d p2 = path.get(i + 1);
            float t1 = (float) i / (n - 1);
            float t2 = (float) (i + 1) / (n - 1);

            int r1 = Math.round(wr + (cr - wr) * t1);
            int g1 = Math.round(wg + (cg - wg) * t1);
            int b1 = Math.round(wb + (cb - wb) * t1);
            int r2 = Math.round(wr + (cr - wr) * t2);
            int g2 = Math.round(wg + (cg - wg) * t2);
            int b2 = Math.round(wb + (cb - wb) * t2);

            int a1 = Math.round(120 + 115 * t1);
            int a2 = Math.round(120 + 115 * t2);

            lineBuf.vertex(m, (float) (p1.x - cam.x), (float) (p1.y - cam.y), (float) (p1.z - cam.z)).color(r1, g1, b1, a1);
            lineBuf.vertex(m, (float) (p2.x - cam.x), (float) (p2.y - cam.y), (float) (p2.z - cam.z)).color(r2, g2, b2, a2);
        }

        if (impact != null) {
            drawHorizontalRing(lineBuf, m,
                    (float) (impact.x - cam.x), (float) (impact.y - cam.y + 0.04), (float) (impact.z - cam.z),
                    0.34f, wr, wg, wb, 235);
            drawHorizontalRing(lineBuf, m,
                    (float) (impact.x - cam.x), (float) (impact.y - cam.y + 0.04), (float) (impact.z - cam.z),
                    0.16f, cr, cg, cb, 210);
        }
        return true;
    }

    private static void drawHorizontalRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                           float radius, int r, int g, int b, int a) {
        int segs = 24;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            buf.vertex(m, cx + (float) Math.cos(a0) * radius, cy, cz + (float) Math.sin(a0) * radius).color(r, g, b, a);
            buf.vertex(m, cx + (float) Math.cos(a1) * radius, cy, cz + (float) Math.sin(a1) * radius).color(r, g, b, a);
        }
    }
}