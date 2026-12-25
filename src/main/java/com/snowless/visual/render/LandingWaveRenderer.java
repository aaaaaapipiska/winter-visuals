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
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

public final class LandingWaveRenderer {

    private static class Wave {
        final double x, y, z;
        final long startMs;
        final long durationMs;
        final float maxRadius;
        final float opacity;
        final int colorRgb;

        Wave(double x, double y, double z, float maxRadius, float opacity, int colorRgb) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.startMs = System.currentTimeMillis();
            this.durationMs = (long) (460 + maxRadius * 95);
            this.maxRadius = maxRadius;
            this.opacity = opacity;
            this.colorRgb = colorRgb;
        }
    }

    private static final List<Wave> WAVES = new ArrayList<>();
    private static Object lastWorldRef = null;
    private static boolean wasOnGround = true;
    private static int airTicks = 0;

    private LandingWaveRenderer() {}

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || SnowlessClient.CONFIG == null) {
            lastWorldRef = null;
            WAVES.clear();
            wasOnGround = true;
            airTicks = 0;
            return;
        }

        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            WAVES.clear();
            wasOnGround = player.isOnGround();
            airTicks = 0;
        }

        long now = System.currentTimeMillis();
        WAVES.removeIf(w -> now - w.startMs >= w.durationMs);

        if (!SnowlessClient.CONFIG.landingWave) {
            wasOnGround = player.isOnGround();
            airTicks = 0;
            return;
        }

        boolean onGround = player.isOnGround();
        boolean validAir = !onGround
                && !player.isTouchingWater()
                && !player.isInLava()
                && !player.isClimbing()
                && !player.getAbilities().flying;

        if (validAir) {
            airTicks++;
        } else if (onGround) {
            if (!wasOnGround && airTicks >= 3) {
                ParticleStudio.emit(ParticleProfile.LAND,player.getPos().add(0,.1,0),20);
                WAVES.add(new Wave(
                        player.getX(),
                        player.getY() + 0.03,
                        player.getZ(),
                        SnowlessClient.CONFIG.getLandingWaveRadius(),
                        SnowlessClient.CONFIG.getLandingWaveOpacity(),
                        SnowlessClient.CONFIG.getLandingWaveColor()
                ));
                if (WAVES.size() > 8) {
                    WAVES.remove(0);
                }
            }
            airTicks = 0;
        } else {
            airTicks = 0;
        }

        wasOnGround = onGround;
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.landingWave || WAVES.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        Vec3d cam = context.camera().getPos();
        long now = System.currentTimeMillis();

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            for (Wave w : WAVES) {
                float t = (float) (now - w.startMs) / (float) w.durationMs;
                if (t < 0f || t >= 1f) continue;

                // Плавное расширение волны (резкий старт, мягкое затухание к пределу радиуса)
                float ease = 1.0f - (float) Math.pow(1.0f - t, 2.35);
                float radius = 0.28f + (w.maxRadius - 0.28f) * ease;
                float fade = (t < 0.08f)
                        ? (t / 0.08f)
                        : (float) Math.pow(1.0f - (t - 0.08f) / 0.92f, 1.35);

                float alphaScale = fade * w.opacity;
                if (alphaScale <= 0.01f) continue;

                float cx = (float) (w.x - cam.x);
                float cy = (float) (w.y - cam.y);
                float cz = (float) (w.z - cam.z);

                int cr = (w.colorRgb >> 16) & 0xFF;
                int cg = (w.colorRgb >> 8) & 0xFF;
                int cb = w.colorRgb & 0xFF;
                int wr = Math.min(255, cr + (255 - cr) * 2 / 3);
                int wg = Math.min(255, cg + (255 - cg) * 2 / 3);
                int wb = Math.min(255, cb + (255 - cb) * 2 / 3);

                float bandWidth = Math.min(radius * 0.72f, 0.35f + w.maxRadius * 0.14f);
                float innerR = Math.max(0.04f, radius - bandWidth);
                float outerR = radius + 0.14f;
                float crestLift = 0.032f * fade;

                // 1. Внутренний мягкий шлейф волны (уходит в 0 к центру)
                drawGradientRing(buf, m, cx, cy, cz,
                        innerR, 0.0f, radius, crestLift,
                        cr, cg, cb, 0,
                        cr, cg, cb, Math.round(145f * alphaScale), 48);

                // 2. Внешний мягкий спад гребня волны
                drawGradientRing(buf, m, cx, cy, cz,
                        radius, crestLift, outerR, 0.0f,
                        cr, cg, cb, Math.round(145f * alphaScale),
                        cr, cg, cb, 0, 48);

                // 3. Яркий чёткий гребень по контуру волны
                float edgeHalf = 0.036f + 0.015f * (1.0f - t);
                drawGradientRing(buf, m, cx, cy + crestLift + 0.004f, cz,
                        Math.max(0.04f, radius - edgeHalf), 0.0f, radius, 0.0f,
                        wr, wg, wb, Math.round(40f * alphaScale),
                        wr, wg, wb, Math.round(235f * alphaScale), 48);
                drawGradientRing(buf, m, cx, cy + crestLift + 0.004f, cz,
                        radius, 0.0f, radius + edgeHalf, 0.0f,
                        wr, wg, wb, Math.round(235f * alphaScale),
                        wr, wg, wb, Math.round(25f * alphaScale), 48);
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

    private static void drawGradientRing(BufferBuilder buf, Matrix4f m,
                                         float cx, float cy, float cz,
                                         float rIn, float yOffIn, float rOut, float yOffOut,
                                         int r1, int g1, int b1, int a1,
                                         int r2, int g2, int b2, int a2,
                                         int segs) {
        if (a1 <= 1 && a2 <= 1) return;
        for (int i = 0; i < segs; i++) {
            float ang0 = (float) (2.0 * Math.PI * i / segs);
            float ang1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(ang0), s0 = (float) Math.sin(ang0);
            float c1 = (float) Math.cos(ang1), s1 = (float) Math.sin(ang1);

            float ix0 = cx + c0 * rIn,  iy0 = cy + yOffIn,  iz0 = cz + s0 * rIn;
            float ox0 = cx + c0 * rOut, oy0 = cy + yOffOut, oz0 = cz + s0 * rOut;
            float ox1 = cx + c1 * rOut, oy1 = cy + yOffOut, oz1 = cz + s1 * rOut;
            float ix1 = cx + c1 * rIn,  iy1 = cy + yOffIn,  iz1 = cz + s1 * rIn;

            buf.vertex(m, ix0, iy0, iz0).color(r1, g1, b1, a1);
            buf.vertex(m, ox0, oy0, oz0).color(r2, g2, b2, a2);
            buf.vertex(m, ox1, oy1, oz1).color(r2, g2, b2, a2);

            buf.vertex(m, ix0, iy0, iz0).color(r1, g1, b1, a1);
            buf.vertex(m, ox1, oy1, oz1).color(r2, g2, b2, a2);
            buf.vertex(m, ix1, iy1, iz1).color(r1, g1, b1, a1);
        }
    }
}