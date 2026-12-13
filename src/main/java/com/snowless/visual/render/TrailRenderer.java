package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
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
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public final class TrailRenderer {
    private static final long RIBBON_LIFE_MS = 820L;
    private static final long HOLOGRAM_LIFE_MS = 1050L;
    private static final long WIND_LIFE_MS = 950L;
    private static final Random RANDOM = new Random();

    private static class RibbonPoint {
        final double x, yBottom, yTop, z;
        final long timeMs;
        RibbonPoint(double x, double yBottom, double yTop, double z, long timeMs) {
            this.x = x; this.yBottom = yBottom; this.yTop = yTop; this.z = z; this.timeMs = timeMs;
        }
    }

    private static class WindNode {
        final double x, y, z;
        final float sideX, sideZ;
        final long timeMs;
        WindNode(double x, double y, double z, float sideX, float sideZ, long timeMs) {
            this.x = x; this.y = y; this.z = z; this.sideX = sideX; this.sideZ = sideZ; this.timeMs = timeMs;
        }
    }

    private static class Hologram {
        final double x, y, z;
        final float bodyYaw, headYaw, headPitch, limbAngle, limbSpeed, swingProgress;
        final boolean sneaking;
        final long createdMs;
        final int colorRgb;
        Hologram(double x, double y, double z, float bodyYaw, float headYaw, float headPitch,
                 float limbAngle, float limbSpeed, float swingProgress, boolean sneaking, long createdMs, int colorRgb) {
            this.x = x; this.y = y; this.z = z; this.bodyYaw = bodyYaw; this.headYaw = headYaw; this.headPitch = headPitch;
            this.limbAngle = limbAngle; this.limbSpeed = limbSpeed; this.swingProgress = swingProgress;
            this.sneaking = sneaking; this.createdMs = createdMs; this.colorRgb = colorRgb;
        }
    }

    private static class BackParticle {
        double x, y, z, vx, vy, vz;
        float size, spin, spinSpeed;
        long createdMs, lifeMs;
        int colorRgb, shape;
    }

    private static final List<RibbonPoint> RIBBON = new ArrayList<>();
    private static final List<WindNode> WIND_NODES = new ArrayList<>();
    private static final List<Hologram> HOLOGRAMS = new ArrayList<>();
    private static final List<BackParticle> BACK_PARTICLES = new ArrayList<>();

    private static Object lastWorldRef = null;
    private static long lastHologramSpawnMs = 0L;
    private static long lastParticleSpawnMs = 0L;
    private static long lastUpdateNanos = System.nanoTime();
    private static Vec3d lastPlayerPos = null;
    private static float trailAlphaMul = 1f;

    private TrailRenderer() {}

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.playerTrail) {
            clearAll();
            return;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || client.world == null || matrices == null) {
            clearAll();
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            clearAll();
        }

        long nowMs = System.currentTimeMillis();
        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (nowNanos - lastUpdateNanos) / 1_000_000_000f));
        lastUpdateNanos = nowNanos;

        float tickDelta = context.tickCounter().getTickDelta(false);
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX());
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY());
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ());
        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevHeadYaw, player.headYaw);
        float headPitch = MathHelper.lerp(tickDelta, player.prevPitch, player.getPitch());

        Vec3d curPos = new Vec3d(px, py, pz);
        double movedSq = (lastPlayerPos == null) ? 0.0 : curPos.squaredDistanceTo(lastPlayerPos);
        if (movedSq > 100.0) clearAll();
        lastPlayerPos = curPos;

        int mode = SnowlessClient.CONFIG.getTrailMode(); // 0=Полоса, 1=Голограммы, 2=Частицы, 3=Ветер
        int col = SnowlessClient.CONFIG.getTrailColor();
        // Прозрачность цвета тропы из редактора цвета в меню
        trailAlphaMul = ((SnowlessClient.CONFIG.trailColor >>> 24) & 0xFF) / 255f;

        double backRad = Math.toRadians(bodyYaw);
        double backDirX = Math.sin(backRad);
        double backDirZ = -Math.cos(backRad);

        if (mode == 0) {
            double bx = px + backDirX * 0.22;
            double bz = pz + backDirZ * 0.22;
            double yBot = py + 0.14;
            double yTop = py + (player.isSneaking() ? 1.18 : 1.46);
            boolean needAdd = RIBBON.isEmpty();
            if (!needAdd) {
                RibbonPoint last = RIBBON.get(RIBBON.size() - 1);
                double dSq = (last.x - bx) * (last.x - bx) + (last.yBottom - yBot) * (last.yBottom - yBot) + (last.z - bz) * (last.z - bz);
                needAdd = dSq > 0.0025;
            }
            if (needAdd) {
                RIBBON.add(new RibbonPoint(bx, yBot, yTop, bz, nowMs));
                if (RIBBON.size() > 140) RIBBON.remove(0);
            }
        } else if (mode == 1) {
            long intervalMs = Math.round(SnowlessClient.CONFIG.getTrailHologramInterval() * 1000.0f);
            boolean moving = player.getVelocity().horizontalLengthSquared() > 0.0012 || movedSq > 0.00025 || !player.isOnGround();
            if (moving && (nowMs - lastHologramSpawnMs >= intervalMs)) {
                lastHologramSpawnMs = nowMs;
                HOLOGRAMS.add(new Hologram(px, py, pz, bodyYaw, headYaw, headPitch,
                        player.limbAnimator.getPos(tickDelta), Math.min(1.0f, player.limbAnimator.getSpeed(tickDelta)),
                        player.getHandSwingProgress(tickDelta), player.isSneaking(), nowMs, col));
                if (HOLOGRAMS.size() > 16) HOLOGRAMS.remove(0);
            }
        } else if (mode == 2) {
            double hSpeedSq = player.getVelocity().horizontalLengthSquared();
            boolean moving = hSpeedSq > 0.0025 || movedSq > 0.0004;
            long spawnDelay = (hSpeedSq > 0.025 || player.isSprinting()) ? 32L : 65L;
            if (moving && (nowMs - lastParticleSpawnMs >= spawnDelay)) {
                lastParticleSpawnMs = nowMs;
                int burst = player.isSprinting() ? 2 : 1;
                int shape = SnowlessClient.CONFIG.getTrailParticleShape();
                for (int i = 0; i < burst; i++) {
                    BackParticle p = new BackParticle();
                    double sideSpread = (RANDOM.nextDouble() - 0.5) * 0.44;
                    p.x = px + backDirX * 0.28 + (-backDirZ) * sideSpread;
                    p.y = py + 0.32 + RANDOM.nextDouble() * (player.isSneaking() ? 0.85 : 1.08);
                    p.z = pz + backDirZ * 0.28 + backDirX * sideSpread;
                    p.vx = backDirX * (0.25 + RANDOM.nextDouble() * 0.45) + (RANDOM.nextDouble() - 0.5) * 0.35;
                    p.vy = (shape == 0) ? (-0.18 + RANDOM.nextDouble() * 0.25) : (0.10 + RANDOM.nextDouble() * 0.35);
                    p.vz = backDirZ * (0.25 + RANDOM.nextDouble() * 0.45) + (RANDOM.nextDouble() - 0.5) * 0.35;
                    p.size = 0.085f + RANDOM.nextFloat() * 0.055f;
                    p.spin = RANDOM.nextFloat() * 6.283f;
                    p.spinSpeed = (RANDOM.nextBoolean() ? 1f : -1f) * (2.0f + RANDOM.nextFloat() * 2.8f);
                    p.createdMs = nowMs;
                    p.lifeMs = 850L + RANDOM.nextInt(450);
                    p.colorRgb = col;
                    p.shape = shape;
                    BACK_PARTICLES.add(p);
                }
                while (BACK_PARTICLES.size() > 140) BACK_PARTICLES.remove(0);
            }
        } else {
            // Режим 3: Ветер (поток из 5 светящихся струящихся нитей за игроком, как на видео)
            double bx = px + backDirX * 0.24;
            double bz = pz + backDirZ * 0.24;
            double by = py + 0.82;
            boolean needAdd = WIND_NODES.isEmpty();
            if (!needAdd) {
                WindNode last = WIND_NODES.get(WIND_NODES.size() - 1);
                double dSq = (last.x - bx) * (last.x - bx) + (last.y - by) * (last.y - by) + (last.z - bz) * (last.z - bz);
                needAdd = dSq > 0.003;
            }
            if (needAdd) {
                WIND_NODES.add(new WindNode(bx, by, bz, (float) (-backDirZ), (float) backDirX, nowMs));
                if (WIND_NODES.size() > 130) WIND_NODES.remove(0);
            }
        }

        RIBBON.removeIf(rp -> nowMs - rp.timeMs > RIBBON_LIFE_MS);
        WIND_NODES.removeIf(wn -> nowMs - wn.timeMs > WIND_LIFE_MS);
        HOLOGRAMS.removeIf(h -> nowMs - h.createdMs > HOLOGRAM_LIFE_MS);
        Iterator<BackParticle> pIt = BACK_PARTICLES.iterator();
        while (pIt.hasNext()) {
            BackParticle bp = pIt.next();
            if (nowMs - bp.createdMs > bp.lifeMs) { pIt.remove(); continue; }
            bp.x += bp.vx * dt; bp.y += bp.vy * dt; bp.z += bp.vz * dt;
            bp.vx *= Math.pow(0.28, dt); bp.vz *= Math.pow(0.28, dt);
            bp.vy -= (bp.shape == 0 ? 0.18 : 0.32) * dt;
            bp.spin += bp.spinSpeed * dt;
        }

        if (RIBBON.size() < 2 && WIND_NODES.size() < 2 && HOLOGRAMS.isEmpty() && BACK_PARTICLES.isEmpty()) return;

        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);
        Vec3d camLook = Vec3d.fromPolar(context.camera().getPitch(), context.camera().getYaw());

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (RIBBON.size() >= 2) renderWideBackRibbon(matrices, cam, nowMs, col);
            if (WIND_NODES.size() >= 2) renderWindStreams(matrices, cam, nowMs, col);
            if (!HOLOGRAMS.isEmpty()) renderHolograms(matrices, cam, nowMs);
            if (!BACK_PARTICLES.isEmpty()) renderBackParticles(matrices, cam, camRight, camUp, camLook, nowMs);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.lineWidth(1.0f);
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== РЕЖИМ 3: ПОТОК ВЕТРА (5 СВЕТЯЩИХСЯ НИТЕЙ) ====================
    private static void renderWindStreams(MatrixStack matrices, Vec3d cam, long nowMs, int col) {
        int cr = (col >> 16) & 0xFF, cg = (col >> 8) & 0xFF, cb = col & 0xFF;
        int wr = Math.min(255, cr + (255 - cr) * 3 / 4);
        int wg = Math.min(255, cg + (255 - cg) * 3 / 4);
        int wb = Math.min(255, cb + (255 - cb) * 3 / 4);

        float timeSec = (nowMs % 100000L) / 1000.0f;
        Matrix4f m = matrices.peek().getPositionMatrix();
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        RenderSystem.lineWidth(1.75f);

        BufferBuilder lines = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
        int n = WIND_NODES.size();
        float[] baseYOff = {-0.48f, -0.22f, 0.02f, 0.28f, 0.52f};
        float[] baseSide = {-0.26f, 0.24f, -0.06f, 0.28f, -0.22f};

        for (int s = 0; s < 5; s++) {
            float phase = s * 1.35f;
            for (int i = 0; i < n - 1; i++) {
                WindNode n0 = WIND_NODES.get(i);
                WindNode n1 = WIND_NODES.get(i + 1);
                float t0 = (float) i / (n - 1);
                float t1 = (float) (i + 1) / (n - 1);

                float f0 = Math.max(0f, 1f - (float) (nowMs - n0.timeMs) / (float) WIND_LIFE_MS) * t0;
                float f1 = Math.max(0f, 1f - (float) (nowMs - n1.timeMs) / (float) WIND_LIFE_MS) * t1;
                if (f0 <= 0.01f && f1 <= 0.01f) continue;

                float spread0 = 1.0f + (1.0f - t0) * 0.95f;
                float spread1 = 1.0f + (1.0f - t1) * 0.95f;
                float wave0 = (float) Math.sin(timeSec * 5.2f - i * 0.28f + phase) * 0.14f * spread0;
                float wave1 = (float) Math.sin(timeSec * 5.2f - (i + 1) * 0.28f + phase) * 0.14f * spread1;
                float sw0 = (float) Math.cos(timeSec * 4.4f - i * 0.24f + phase) * 0.12f * spread0;
                float sw1 = (float) Math.cos(timeSec * 4.4f - (i + 1) * 0.24f + phase) * 0.12f * spread1;

                float x0 = (float) (n0.x - cam.x) + n0.sideX * (baseSide[s] * spread0 + sw0);
                float y0 = (float) (n0.y - cam.y) + baseYOff[s] + wave0;
                float z0 = (float) (n0.z - cam.z) + n0.sideZ * (baseSide[s] * spread0 + sw0);

                float x1 = (float) (n1.x - cam.x) + n1.sideX * (baseSide[s] * spread1 + sw1);
                float y1 = (float) (n1.y - cam.y) + baseYOff[s] + wave1;
                float z1 = (float) (n1.z - cam.z) + n1.sideZ * (baseSide[s] * spread1 + sw1);

                int a0 = Math.round(230f * f0 * trailAlphaMul);
                int a1 = Math.round(230f * f1 * trailAlphaMul);
                lines.vertex(m, x0, y0, z0).color(wr, wg, wb, a0);
                lines.vertex(m, x1, y1, z1).color(wr, wg, wb, a1);
            }
        }
        BuiltBuffer built = lines.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void renderWideBackRibbon(MatrixStack matrices, Vec3d cam, long nowMs, int col) {
        int cr = (col >> 16) & 0xFF, cg = (col >> 8) & 0xFF, cb = col & 0xFF;
        int wr = Math.min(255, cr + (255 - cr) * 2 / 3);
        int wg = Math.min(255, cg + (255 - cg) * 2 / 3);
        int wb = Math.min(255, cb + (255 - cb) * 2 / 3);

        Matrix4f m = matrices.peek().getPositionMatrix();
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);

        BufferBuilder fill = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        int n = RIBBON.size();
        for (int i = 0; i < n - 1; i++) {
            RibbonPoint p0 = RIBBON.get(i), p1 = RIBBON.get(i + 1);
            float f0 = ribbonFade(p0.timeMs, nowMs, (float) i / (n - 1));
            float f1 = ribbonFade(p1.timeMs, nowMs, (float) (i + 1) / (n - 1));
            if (f0 <= 0.01f && f1 <= 0.01f) continue;

            float x0 = (float) (p0.x - cam.x), z0 = (float) (p0.z - cam.z);
            float x1 = (float) (p1.x - cam.x), z1 = (float) (p1.z - cam.z);
            float mid0 = (float) ((p0.yBottom + p0.yTop) * 0.5 - cam.y);
            float half0 = (float) ((p0.yTop - p0.yBottom) * 0.5) * (0.45f + 0.55f * f0);
            float mid1 = (float) ((p1.yBottom + p1.yTop) * 0.5 - cam.y);
            float half1 = (float) ((p1.yTop - p1.yBottom) * 0.5) * (0.45f + 0.55f * f1);

            int aEdge0 = Math.round(135f * f0 * trailAlphaMul), aMid0 = Math.round(62f * f0 * trailAlphaMul);
            int aEdge1 = Math.round(135f * f1 * trailAlphaMul), aMid1 = Math.round(62f * f1 * trailAlphaMul);

            fill.vertex(m, x0, mid0 - half0, z0).color(cr, cg, cb, aEdge0);
            fill.vertex(m, x1, mid1 - half1, z1).color(cr, cg, cb, aEdge1);
            fill.vertex(m, x1, mid1, z1).color(cr, cg, cb, aMid1);
            fill.vertex(m, x0, mid0 - half0, z0).color(cr, cg, cb, aEdge0);
            fill.vertex(m, x1, mid1, z1).color(cr, cg, cb, aMid1);
            fill.vertex(m, x0, mid0, z0).color(cr, cg, cb, aMid0);

            fill.vertex(m, x0, mid0, z0).color(cr, cg, cb, aMid0);
            fill.vertex(m, x1, mid1, z1).color(cr, cg, cb, aMid1);
            fill.vertex(m, x1, mid1 + half1, z1).color(wr, wg, wb, aEdge1);
            fill.vertex(m, x0, mid0, z0).color(cr, cg, cb, aMid0);
            fill.vertex(m, x1, mid1 + half1, z1).color(wr, wg, wb, aEdge1);
            fill.vertex(m, x0, mid0 + half0, z0).color(wr, wg, wb, aEdge0);
        }
        BuiltBuffer fillBuilt = fill.endNullable();
        if (fillBuilt != null) BufferRenderer.drawWithGlobalProgram(fillBuilt);

        RenderSystem.lineWidth(2.0f);
        BufferBuilder lines = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
        for (int i = 0; i < n - 1; i++) {
            RibbonPoint p0 = RIBBON.get(i), p1 = RIBBON.get(i + 1);
            float f0 = ribbonFade(p0.timeMs, nowMs, (float) i / (n - 1));
            float f1 = ribbonFade(p1.timeMs, nowMs, (float) (i + 1) / (n - 1));
            if (f0 <= 0.01f && f1 <= 0.01f) continue;

            float x0 = (float) (p0.x - cam.x), z0 = (float) (p0.z - cam.z);
            float x1 = (float) (p1.x - cam.x), z1 = (float) (p1.z - cam.z);
            float mid0 = (float) ((p0.yBottom + p0.yTop) * 0.5 - cam.y);
            float half0 = (float) ((p0.yTop - p0.yBottom) * 0.5) * (0.45f + 0.55f * f0);
            float mid1 = (float) ((p1.yBottom + p1.yTop) * 0.5 - cam.y);
            float half1 = (float) ((p1.yTop - p1.yBottom) * 0.5) * (0.45f + 0.55f * f1);
            int a0 = Math.round(235f * f0 * trailAlphaMul), a1 = Math.round(235f * f1 * trailAlphaMul);
            lines.vertex(m, x0, mid0 + half0, z0).color(wr, wg, wb, a0);
            lines.vertex(m, x1, mid1 + half1, z1).color(wr, wg, wb, a1);
            lines.vertex(m, x0, mid0 - half0, z0).color(cr, cg, cb, a0);
            lines.vertex(m, x1, mid1 - half1, z1).color(cr, cg, cb, a1);
        }
        BuiltBuffer lineBuilt = lines.endNullable();
        if (lineBuilt != null) BufferRenderer.drawWithGlobalProgram(lineBuilt);
    }

    private static float ribbonFade(long ptMs, long nowMs, float indexT) {
        float ageT = Math.max(0.0f, 1.0f - (float) (nowMs - ptMs) / (float) RIBBON_LIFE_MS);
        return ageT * ageT * (0.25f + 0.75f * indexT);
    }

    private static void renderHolograms(MatrixStack matrices, Vec3d cam, long nowMs) {
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        RenderSystem.lineWidth(1.35f);

        for (Hologram h : HOLOGRAMS) {
            float progress = (float) (nowMs - h.createdMs) / (float) HOLOGRAM_LIFE_MS;
            if (progress < 0f || progress >= 1f) continue;

            float fade = (float) Math.pow(1.0f - progress, 1.45);
            int r = (h.colorRgb >> 16) & 0xFF, g = (h.colorRgb >> 8) & 0xFF, b = h.colorRgb & 0xFF;
            int wr = Math.min(255, r + (255 - r) * 2 / 3), wg = Math.min(255, g + (255 - g) * 2 / 3), wb = Math.min(255, b + (255 - b) * 2 / 3);
            int fillA = Math.round(58f * fade), edgeA = Math.round(195f * fade);
            if (edgeA <= 2) continue;

            float legSwing = (float) Math.cos(h.limbAngle * 0.6662f) * 1.35f * h.limbSpeed;
            float armSwing = (float) Math.cos(h.limbAngle * 0.6662f + Math.PI) * 1.15f * h.limbSpeed;
            float punchPitch = (float) Math.sin(Math.sqrt(h.swingProgress) * Math.PI) * 1.1f;

            matrices.push();
            matrices.translate(h.x - cam.x, h.y - cam.y + progress * 0.08, h.z - cam.z);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - h.bodyYaw));

            BufferBuilder tri = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            BufferBuilder lin = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
            float hipY = h.sneaking ? 0.66f : 0.75f, shoulderY = h.sneaking ? 1.24f : 1.44f;

            matrices.push(); matrices.translate(0.12f, hipY, 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(legSwing));
            drawHoloBox(tri, lin, matrices.peek().getPositionMatrix(), 0f, -0.375f, 0f, 0.12f, 0.375f, 0.12f, r, g, b, fillA, wr, wg, wb, edgeA); matrices.pop();

            matrices.push(); matrices.translate(-0.12f, hipY, 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(-legSwing));
            drawHoloBox(tri, lin, matrices.peek().getPositionMatrix(), 0f, -0.375f, 0f, 0.12f, 0.375f, 0.12f, r, g, b, fillA, wr, wg, wb, edgeA); matrices.pop();

            matrices.push(); matrices.translate(0f, hipY, 0f); if (h.sneaking) matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-24f));
            drawHoloBox(tri, lin, matrices.peek().getPositionMatrix(), 0f, 0.375f, 0f, 0.24f, 0.375f, 0.12f, r, g, b, fillA, wr, wg, wb, edgeA); matrices.pop();

            matrices.push(); matrices.translate(0.35f, shoulderY, h.sneaking ? -0.10f : 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(armSwing - punchPitch));
            drawHoloBox(tri, lin, matrices.peek().getPositionMatrix(), 0f, -0.32f, 0f, 0.11f, 0.36f, 0.11f, r, g, b, fillA, wr, wg, wb, edgeA); matrices.pop();

            matrices.push(); matrices.translate(-0.35f, shoulderY, h.sneaking ? -0.10f : 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(-armSwing));
            drawHoloBox(tri, lin, matrices.peek().getPositionMatrix(), 0f, -0.32f, 0f, 0.11f, 0.36f, 0.11f, r, g, b, fillA, wr, wg, wb, edgeA); matrices.pop();

            matrices.push(); matrices.translate(0f, shoulderY + 0.05f, h.sneaking ? -0.12f : 0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-MathHelper.wrapDegrees(h.headYaw - h.bodyYaw)));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-h.headPitch));
            drawHoloBox(tri, lin, matrices.peek().getPositionMatrix(), 0f, 0.24f, 0f, 0.24f, 0.24f, 0.24f, r, g, b, fillA, wr, wg, wb, edgeA); matrices.pop();

            matrices.pop();
            BuiltBuffer tb = tri.endNullable(); if (tb != null) BufferRenderer.drawWithGlobalProgram(tb);
            BuiltBuffer lb = lin.endNullable(); if (lb != null) BufferRenderer.drawWithGlobalProgram(lb);
        }
    }

    private static void renderBackParticles(MatrixStack matrices, Vec3d cam, Vector3f right, Vector3f up, Vec3d camLook, long nowMs) {
        boolean cullBehind = SnowlessClient.CONFIG.frustumCulling;
        Matrix4f m = matrices.peek().getPositionMatrix();
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        boolean any = false;

        for (BackParticle p : BACK_PARTICLES) {
            float t = (float) (nowMs - p.createdMs) / (float) p.lifeMs;
            if (t < 0f || t >= 1f) continue;
            double rx = p.x - cam.x, ry = p.y - cam.y, rz = p.z - cam.z;
            if (cullBehind && (rx * camLook.x + ry * camLook.y + rz * camLook.z) < -0.35) continue;

            float fade = (t < 0.15f) ? (t / 0.15f) : (float) Math.pow(1.0f - (t - 0.15f) / 0.85f, 1.3);
            float sz = p.size * (0.65f + 0.35f * fade);
            int r = (p.colorRgb >> 16) & 0xFF, g = (p.colorRgb >> 8) & 0xFF, b = p.colorRgb & 0xFF, a = Math.round(230f * fade);
            if (a <= 2) continue;

            float cs = (float) Math.cos(p.spin), sn = (float) Math.sin(p.spin);
            Vector3f u = new Vector3f(right.x * cs + up.x * sn, right.y * cs + up.y * sn, right.z * cs + up.z * sn);
            Vector3f v = new Vector3f(-right.x * sn + up.x * cs, -right.y * sn + up.y * cs, -right.z * sn + up.z * cs);
            float cx = (float) rx, cy = (float) ry, cz = (float) rz;
            if (p.shape == 0) drawBillboardSnowflake(buf, m, u, v, cx, cy, cz, sz, r, g, b, a);
            else if (p.shape == 1) drawBillboardStar(buf, m, u, v, cx, cy, cz, sz, r, g, b, a);
            else drawBillboardFlower(buf, m, u, v, cx, cy, cz, sz, r, g, b, a);
            any = true;
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) { if (any) BufferRenderer.drawWithGlobalProgram(built); else built.close(); }
    }

    private static void drawBillboardSnowflake(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                               float cx, float cy, float cz, float rad, int r, int g, int b, int a) {
        float w = rad * 0.15f;
        int wr = Math.min(255, r + (255 - r) / 2), wg = Math.min(255, g + (255 - g) / 2), wb = Math.min(255, b + (255 - b) / 2);
        for (int i = 0; i < 3; i++) {
            float ang = (float) (i * Math.PI / 3.0), dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            float px = -dy * w, py = dx * w;
            putBillboardTri(buf, m, u, v, cx, cy, cz, dx * rad, dy * rad, px, py, -dx * rad, -dy * rad, wr, wg, wb, a);
            putBillboardTri(buf, m, u, v, cx, cy, cz, dx * rad, dy * rad, -dx * rad, -dy * rad, -px, -py, r, g, b, a);
        }
    }

    private static void drawBillboardStar(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                          float cx, float cy, float cz, float rad, int r, int g, int b, int a) {
        float innerR = rad * 0.42f;
        for (int i = 0; i < 5; i++) {
            float a0 = (float) (2.0 * Math.PI * i / 5), aMid = (float) (2.0 * Math.PI * (i + 0.5) / 5), aPrev = (float) (2.0 * Math.PI * (i - 0.5) / 5);
            putBillboardTri(buf, m, u, v, cx, cy, cz, 0f, 0f, (float) Math.cos(aPrev) * innerR, (float) Math.sin(aPrev) * innerR, (float) Math.cos(a0) * rad, (float) Math.sin(a0) * rad, 255, 255, 255, a);
            putBillboardTri(buf, m, u, v, cx, cy, cz, 0f, 0f, (float) Math.cos(a0) * rad, (float) Math.sin(a0) * rad, (float) Math.cos(aMid) * innerR, (float) Math.sin(aMid) * innerR, r, g, b, a);
        }
    }

    private static void drawBillboardFlower(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                            float cx, float cy, float cz, float rad, int r, int g, int b, int a) {
        for (int i = 0; i < 5; i++) {
            float ang = (float) (2.0 * Math.PI * i / 5), dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            float px = -dy, py = dx, midX = dx * rad * 0.58f, midY = dy * rad * 0.58f, pw = rad * 0.34f;
            putBillboardTri(buf, m, u, v, cx, cy, cz, 0f, 0f, midX - px * pw, midY - py * pw, dx * rad, dy * rad, r, g, b, a);
            putBillboardTri(buf, m, u, v, cx, cy, cz, 0f, 0f, dx * rad, dy * rad, midX + px * pw, midY + py * pw, r, g, b, a);
        }
    }

    private static void putBillboardTri(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                        float cx, float cy, float cz, float x0, float y0, float x1, float y1, float x2, float y2,
                                        int r, int g, int b, int a) {
        buf.vertex(m, cx + u.x * x0 + v.x * y0, cy + u.y * x0 + v.y * y0, cz + u.z * x0 + v.z * y0).color(r, g, b, a);
        buf.vertex(m, cx + u.x * x1 + v.x * y1, cy + u.y * x1 + v.y * y1, cz + u.z * x1 + v.z * y1).color(r, g, b, a);
        buf.vertex(m, cx + u.x * x2 + v.x * y2, cy + u.y * x2 + v.y * y2, cz + u.z * x2 + v.z * y2).color(r, g, b, a);
    }

    private static void drawHoloBox(BufferBuilder tri, BufferBuilder lin, Matrix4f m,
                                    float cx, float cy, float cz, float hx, float hy, float hz,
                                    int r, int g, int b, int fillA, int er, int eg, int eb, int edgeA) {
        float x0 = cx - hx, x1 = cx + hx, y0 = cy - hy, y1 = cy + hy, z0 = cz - hz, z1 = cz + hz;
        quad(tri, m, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, fillA);
        quad(tri, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, fillA);
        quad(tri, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, fillA);
        quad(tri, m, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, fillA);
        quad(tri, m, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, fillA);
        quad(tri, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, fillA);

        line(lin, m, x0, y0, z0, x1, y0, z0, er, eg, eb, edgeA); line(lin, m, x1, y0, z0, x1, y0, z1, er, eg, eb, edgeA);
        line(lin, m, x1, y0, z1, x0, y0, z1, er, eg, eb, edgeA); line(lin, m, x0, y0, z1, x0, y0, z0, er, eg, eb, edgeA);
        line(lin, m, x0, y1, z0, x1, y1, z0, er, eg, eb, edgeA); line(lin, m, x1, y1, z0, x1, y1, z1, er, eg, eb, edgeA);
        line(lin, m, x1, y1, z1, x0, y1, z1, er, eg, eb, edgeA); line(lin, m, x0, y1, z1, x0, y1, z0, er, eg, eb, edgeA);
        line(lin, m, x0, y0, z0, x0, y1, z0, er, eg, eb, edgeA); line(lin, m, x1, y0, z0, x1, y1, z0, er, eg, eb, edgeA);
        line(lin, m, x1, y0, z1, x1, y1, z1, er, eg, eb, edgeA); line(lin, m, x0, y0, z1, x0, y1, z1, er, eg, eb, edgeA);
    }

    private static void quad(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz, int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, bx, by, bz).color(r, g, b, a); buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, cx, cy, cz).color(r, g, b, a); buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }

    private static void line(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz, int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a); buf.vertex(m, bx, by, bz).color(r, g, b, a);
    }

    private static void clearAll() {
        RIBBON.clear();
        WIND_NODES.clear();
        HOLOGRAMS.clear();
        BACK_PARTICLES.clear();
        lastPlayerPos = null;
    }
}