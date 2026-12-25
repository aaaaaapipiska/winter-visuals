package com.snowless.visual.render;

import com.snowless.visual.config.ParticleProfile;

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
    private static final long WIND_LIFE_MS = 1150L;
    private static int previousMode = -1;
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
        double distanceSquared(double px, double py, double pz) {
            double dx = px - x, dy = py - y, dz = pz - z;
            return dx * dx + dy * dy + dz * dz;
        }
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

        int mode = SnowlessClient.CONFIG.getTrailMode();
        if (mode==2 && ParticleStudio.custom(ParticleProfile.TRAIL)) {
            if (!BACK_PARTICLES.isEmpty()) clearAll();
            return;
        }
        if (previousMode != mode) {
            clearAll();
            previousMode = mode;
        }
        long nowMs = System.nanoTime() / 1_000_000L;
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
        if (movedSq > 16.0) clearAll();
        lastPlayerPos = curPos;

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
            // Sample by distance, keeping a stable anchor when the player turns in place.
            WindNode last = WIND_NODES.isEmpty() ? null : WIND_NODES.getLast();
            double by = py + (player.isSneaking() ? 0.83 : 1.02);
            if (movedSq > 1e-8 && (last == null || last.distanceSquared(px, by, pz) > 0.0144)) {
                if (last != null && nowMs - last.timeMs > 220) WIND_NODES.clear();
                WIND_NODES.add(new WindNode(px, by, pz, (float) -backDirZ, (float) backDirX, nowMs));
                if (WIND_NODES.size() > 64) WIND_NODES.remove(0);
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

    private static final float[] HEIGHTS = {-0.41f, -0.29f, -0.17f, -0.06f, 0.08f, 0.19f, 0.31f, 0.43f};
    private static final float[] SIDES = {-0.13f, 0.21f, -0.25f, 0.09f, -0.04f, 0.28f, -0.21f, 0.15f};

    private static void renderWindStreams(MatrixStack matrices, Vec3d cam, long nowMs, int col) {
        int r = (col >> 16) & 255, g = (col >> 8) & 255, b = col & 255;
        int core = ((192 + r / 4) << 16) | ((192 + g / 4) << 8) | (192 + b / 4);
        Matrix4f m = matrices.peek().getPositionMatrix();
        RenderSystem.defaultBlendFunc();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        Vector3f a = new Vector3f(), p = new Vector3f(), normal = new Vector3f(), previous = new Vector3f();
        int n = WIND_NODES.size();
        float clock = (nowMs % 12000L) * ((float) (Math.PI * 2.0) / 12000f);
        for (int s = 0; s < HEIGHTS.length; s++) {
            int alpha = 0;
            float phase = s * 2.4f + clock * 3f;
            for (int i = 0; i < n; i++) {
                WindNode node = WIND_NODES.get(i);
                float age = Math.clamp((nowMs - node.timeMs) / (float) WIND_LIFE_MS, 0f, 1f);
                float wave = phase - age * (6.6f + s * 0.32f);
                float side = SIDES[s] * (1f + age) + MathHelper.cos(wave) * (0.04f + age * 0.28f);
                float y = HEIGHTS[s] + MathHelper.sin(wave) * (0.055f + age * 0.4f);
                p.set((float) (node.x - cam.x) + node.sideX * side, (float) (node.y - cam.y) + y,
                        (float) (node.z - cam.z) + node.sideZ * side);
                float fade = 1f - age * age * (3f - 2f * age);
                int next = Math.round(230f * trailAlphaMul * fade * Math.min(1f, i * 0.32f));
                if (i > 0) {
                    // A shared cross section keeps neighboring quads joined even on sharp turns.
                    normal.set(a).cross(p);
                    if (normal.lengthSquared() < 1e-10f) normal.set(previous);
                    else normal.normalize((0.009f + 0.005f * fade) * (s % 3 == 0 ? 1.18f : 1f));
                    if (i == 1) previous.set(normal);
                    if (normal.dot(previous) < 0f) normal.negate();
                    strip(buf, m, a, p, previous, normal, -4f, -1f, col, core, 0, alpha / 3, 0, next / 3);
                    strip(buf, m, a, p, previous, normal, -1f, 1f, core, core, alpha, alpha, next, next);
                    strip(buf, m, a, p, previous, normal, 1f, 4f, core, col, alpha / 3, 0, next / 3, 0);
                    previous.set(normal);
                }
                a.set(p);
                alpha = next;
            }
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void strip(BufferBuilder buf, Matrix4f m, Vector3f a, Vector3f b, Vector3f u, Vector3f v,
                              float low, float high, int c0, int c1, int a0, int a1, int b0, int b1) {
        buf.vertex(m, a.x + u.x * low, a.y + u.y * low, a.z + u.z * low).color(c0 | a0 << 24);
        buf.vertex(m, a.x + u.x * high, a.y + u.y * high, a.z + u.z * high).color(c1 | a1 << 24);
        buf.vertex(m, b.x + v.x * high, b.y + v.y * high, b.z + v.z * high).color(c1 | b1 << 24);
        buf.vertex(m, b.x + v.x * low, b.y + v.y * low, b.z + v.z * low).color(c0 | b0 << 24);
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
        RenderSystem.defaultBlendFunc();
        BufferBuilder glass = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        for (Hologram h : HOLOGRAMS) {
            float progress = (float) (nowMs - h.createdMs) / (float) HOLOGRAM_LIFE_MS;
            if (progress < 0f || progress >= 1f) continue;

            float fade = trailAlphaMul * (1f - progress * progress * (3f - 2f * progress))
                    * Math.min(1f, progress * 10f);
            fade *= (float) Math.clamp((cam.squaredDistanceTo(h.x, h.y + 1.1, h.z) - 0.45) * 1.7, 0.0, 1.0);
            int r = (h.colorRgb >> 16) & 0xFF, g = (h.colorRgb >> 8) & 0xFF, b = h.colorRgb & 0xFF;
            int edge = ((192 + r / 4) << 16) | ((192 + g / 4) << 8) | (192 + b / 4);
            int tint = ((108 + r * 147 / 255) << 16) | ((108 + g * 147 / 255) << 8) | (108 + b * 147 / 255);
            int fill = tint | Math.round(32f * fade) << 24;
            int rim = edge | Math.round(196f * fade) << 24;
            if ((rim >>> 24) <= 2) continue;

            float legSwing = (float) Math.cos(h.limbAngle * 0.6662f) * 1.35f * h.limbSpeed;
            float armSwing = (float) Math.cos(h.limbAngle * 0.6662f + Math.PI) * 1.15f * h.limbSpeed;
            float punchPitch = (float) Math.sin(Math.sqrt(h.swingProgress) * Math.PI) * 1.1f;

            matrices.push();
            matrices.translate(h.x - cam.x, h.y - cam.y, h.z - cam.z);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - h.bodyYaw));

            float hipY = h.sneaking ? 0.66f : 0.75f, shoulderY = h.sneaking ? 1.24f : 1.44f;

            matrices.push(); matrices.translate(0.12f, hipY, 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(legSwing));
            drawHoloBox(glass, matrices.peek().getPositionMatrix(), 0f, -0.375f, 0f, 0.12f, 0.375f, 0.12f, fill, rim); matrices.pop();

            matrices.push(); matrices.translate(-0.12f, hipY, 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(-legSwing));
            drawHoloBox(glass, matrices.peek().getPositionMatrix(), 0f, -0.375f, 0f, 0.12f, 0.375f, 0.12f, fill, rim); matrices.pop();

            matrices.push(); matrices.translate(0f, hipY, 0f); if (h.sneaking) matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-24f));
            drawHoloBox(glass, matrices.peek().getPositionMatrix(), 0f, 0.375f, 0f, 0.24f, 0.375f, 0.12f, fill, rim); matrices.pop();

            matrices.push(); matrices.translate(0.35f, shoulderY, h.sneaking ? -0.25f : 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(armSwing - punchPitch));
            drawHoloBox(glass, matrices.peek().getPositionMatrix(), 0f, -0.32f, 0f, 0.12f, 0.36f, 0.12f, fill, rim); matrices.pop();

            matrices.push(); matrices.translate(-0.35f, shoulderY, h.sneaking ? -0.25f : 0f); matrices.multiply(RotationAxis.POSITIVE_X.rotation(-armSwing));
            drawHoloBox(glass, matrices.peek().getPositionMatrix(), 0f, -0.32f, 0f, 0.12f, 0.36f, 0.12f, fill, rim); matrices.pop();

            matrices.push(); matrices.translate(0f, shoulderY + 0.05f, h.sneaking ? -0.30f : 0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-MathHelper.wrapDegrees(h.headYaw - h.bodyYaw)));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-h.headPitch));
            drawHoloBox(glass, matrices.peek().getPositionMatrix(), 0f, 0.24f, 0f, 0.24f, 0.24f, 0.24f, fill, rim); matrices.pop();

            matrices.pop();
        }
        BuiltBuffer built = glass.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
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

    // Face axes cycle XYZ -> YZX -> ZXY. Inset each face in model units so the
    // bright rim is equally thick on the head, torso and limbs at any angle.
    private static void drawHoloBox(BufferBuilder buf, Matrix4f m, float x, float y, float z,
                                    float hx, float hy, float hz, int fill, int rim) {
        for (int sign = -1; sign <= 1; sign += 2) {
            glassFace(buf, m, x, y, z + sign * hz, hx, hy, 0, fill, rim);
            glassFace(buf, m, x + sign * hx, y, z, hy, hz, 1, fill, rim);
            glassFace(buf, m, x, y + sign * hy, z, hz, hx, 2, fill, rim);
        }
    }

    private static void glassFace(BufferBuilder buf, Matrix4f m, float x, float y, float z,
                                  float w, float h, int axis, int fill, int rim) {
        float innerW = w - 0.035f, innerH = h - 0.035f;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) & 3;
            corner(buf, m, x, y, z, axis, i, w, h, rim);
            corner(buf, m, x, y, z, axis, j, w, h, rim);
            corner(buf, m, x, y, z, axis, j, innerW, innerH, fill);
            corner(buf, m, x, y, z, axis, i, innerW, innerH, fill);
        }
        for (int i = 0; i < 4; i++) corner(buf, m, x, y, z, axis, i, innerW, innerH, fill);
    }

    private static void corner(BufferBuilder buf, Matrix4f m, float x, float y, float z, int axis,
                               int index, float w, float h, int color) {
        float u = index == 0 || index == 3 ? -w : w;
        float v = index < 2 ? -h : h;
        switch (axis) {
            case 0 -> buf.vertex(m, x + u, y + v, z).color(color);
            case 1 -> buf.vertex(m, x, y + u, z + v).color(color);
            default -> buf.vertex(m, x + v, y, z + u).color(color);
        }
    }

    public static void resetWorld() {
        lastWorldRef = null;
        clearAll();
    }

    private static void clearAll() {
        RIBBON.clear();
        WIND_NODES.clear();
        HOLOGRAMS.clear();
        lastHologramSpawnMs = 0;
        BACK_PARTICLES.clear();
        lastPlayerPos = null;
    }
}