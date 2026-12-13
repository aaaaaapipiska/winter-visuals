package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.ui.GlassUi;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public final class WeatherRenderer {
    private static final Random RANDOM = new Random();

    private static class PrecipDrop {
        double x, y, z;
        double vx, vy, vz;
        float size;
        float phase;
    }

    private static class SnowFootprint {
        double x, y, z;
        float yawRad;
        long createdMs;
    }

    private static class DistantBolt {
        final List<Vector3f> points = new ArrayList<>();
        final long startMs;
        final long durationMs;

        DistantBolt(double bx, double by, double bz, float height) {
            this.startMs = System.currentTimeMillis();
            this.durationMs = 360L + RANDOM.nextInt(180);
            int segs = 12;
            float curX = (float) bx;
            float curZ = (float) bz;
            for (int i = 0; i <= segs; i++) {
                float t = (float) i / segs;
                float py = (float) by + height * (1.0f - t);
                if (i > 0 && i < segs) {
                    curX += (RANDOM.nextFloat() - 0.5f) * 7.5f;
                    curZ += (RANDOM.nextFloat() - 0.5f) * 7.5f;
                }
                points.add(new Vector3f(curX, py, curZ));
            }
        }
    }

    private static class ScreenDrop {
        float xPct, yPct;
        float radius;
        float fallSpeed;
        long createdMs, lifeMs;
    }

    private static class ScreenFlake {
        float xPct, yPct;
        float size;
        float spin, spinSpeed;
        long createdMs, lifeMs;
    }

    private static class Splash {
        double x, y, z;
        float size;
        long createdMs;
    }

    private static final List<PrecipDrop> DROPS = new ArrayList<>();
    private static final List<SnowFootprint> FOOTPRINTS = new ArrayList<>();
    private static final List<DistantBolt> BOLTS = new ArrayList<>();
    private static final List<ScreenDrop> SCREEN_DROPS = new ArrayList<>();
    private static final List<ScreenFlake> SCREEN_FLAKES = new ArrayList<>();
    private static final List<Splash> SPLASHES = new ArrayList<>();

    private static Object lastWorldRef = null;
    private static double lastStepX = Double.NaN, lastStepZ = Double.NaN;
    private static boolean leftFoot = false;
    private static long nextBoltMs = 0L;
    private static float lightningFlash = 0.0f;
    private static float smoothSunFlare = 0.0f;
    private static long lastHudNanos = System.nanoTime();

    private WeatherRenderer() {}

    public static float getLightningFlash() {
        return lightningFlash;
    }

    public static void tick(MinecraftClient client) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || client.player == null || client.world == null) {
            clearAll();
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            clearAll();
        }

        long now = System.currentTimeMillis();
        int mode = cfg.getWeatherMode(); // 0=Ясно, 1=Дождь, 2=Снег, 3=Гроза
        boolean enabled = cfg.weatherEnabled;

        lightningFlash = Math.max(0.0f, lightningFlash - 0.08f);
        BOLTS.removeIf(b -> now - b.startMs >= b.durationMs);
        FOOTPRINTS.removeIf(f -> now - f.createdMs >= 7500L);
        SCREEN_DROPS.removeIf(d -> now - d.createdMs >= d.lifeMs);
        SCREEN_FLAKES.removeIf(f -> now - f.createdMs >= f.lifeMs);
        SPLASHES.removeIf(s -> now - s.createdMs >= 380L);

        if (!enabled || mode == 0) {
            DROPS.clear();
            return;
        }

        ClientPlayerEntity player = client.player;
        boolean isSnow = (mode == 2);
        boolean isRain = (mode == 1 || mode == 3);
        int qualityMult = switch (Math.floorMod(cfg.visualQuality, 3)) {
            case 0 -> 110;
            case 1 -> 180;
            default -> 260;
        };
        int maxDrops = Math.max(40, Math.round(qualityMult * cfg.getWeatherIntensity()));

        // Обновление 3D-осадков вокруг игрока (быстро, без создания новых объектов каждый кадр)
        Iterator<PrecipDrop> it = DROPS.iterator();
        while (it.hasNext()) {
            PrecipDrop d = it.next();
            d.x += d.vx;
            d.y += d.vy;
            d.z += d.vz;
            if (isSnow) {
                d.x += Math.sin(now * 0.002 + d.phase) * 0.015;
                d.z += Math.cos(now * 0.0018 + d.phase) * 0.015;
            }

            double dx = d.x - player.getX();
            double dz = d.z - player.getZ();
            if (dx * dx + dz * dz > 22.0 * 22.0 || d.y < player.getY() - 5.0) {
                it.remove();
                continue;
            }
            BlockPos bp = BlockPos.ofFloored(d.x, d.y, d.z);
            if (!client.world.getBlockState(bp).isAir()) {
                // Брызги от удара каплю о землю (меньше при низком FPS)
                int maxSplash = Math.max(6, Math.round(42 * SnowlessClient.perfScale()));
                if (!isSnow && SPLASHES.size() < maxSplash && RANDOM.nextFloat() < 0.30f * SnowlessClient.perfScale()) {
                    Splash sp = new Splash();
                    sp.x = d.x;
                    sp.y = d.y + 0.06;
                    sp.z = d.z;
                    sp.size = 0.16f + RANDOM.nextFloat() * 0.14f;
                    sp.createdMs = now;
                    SPLASHES.add(sp);
                }
                it.remove();
            }
        }

        while (DROPS.size() < maxDrops) {
            PrecipDrop d = new PrecipDrop();
            double ang = RANDOM.nextDouble() * Math.PI * 2.0;
            double dist = 1.2 + RANDOM.nextDouble() * 18.0;
            d.x = player.getX() + Math.cos(ang) * dist;
            d.z = player.getZ() + Math.sin(ang) * dist;
            d.y = player.getY() + 6.0 + RANDOM.nextDouble() * 14.0;
            if (isSnow) {
                d.vx = (RANDOM.nextDouble() - 0.5) * 0.03;
                d.vy = -0.08 - RANDOM.nextDouble() * 0.05;
                d.vz = (RANDOM.nextDouble() - 0.5) * 0.03;
                d.size = 0.045f + RANDOM.nextFloat() * 0.04f;
            } else {
                d.vx = (mode == 3 ? 0.05 : 0.02) + (RANDOM.nextDouble() - 0.5) * 0.01;
                d.vy = -0.82 - RANDOM.nextDouble() * 0.25;
                d.vz = (RANDOM.nextDouble() - 0.5) * 0.015;
                d.size = 0.42f + RANDOM.nextFloat() * 0.25f;
            }
            d.phase = RANDOM.nextFloat() * 6.283f;
            DROPS.add(d);
        }

        // Следы на снегу (только если включены в настройках)
        if (isSnow && cfg.snowFootprints && player.isOnGround() && !player.isTouchingWater()) {
            if (Double.isNaN(lastStepX)) {
                lastStepX = player.getX();
                lastStepZ = player.getZ();
            } else {
                double movedSq = (player.getX() - lastStepX) * (player.getX() - lastStepX)
                        + (player.getZ() - lastStepZ) * (player.getZ() - lastStepZ);
                if (movedSq >= 0.42 * 0.42) {
                    lastStepX = player.getX();
                    lastStepZ = player.getZ();
                    BlockPos under = player.getBlockPos().down();
                    BlockState st = client.world.getBlockState(under);
                    BlockState at = client.world.getBlockState(player.getBlockPos());
                    boolean solidGround = !st.isAir() || at.isOf(Blocks.SNOW);
                    if (solidGround) {
                        leftFoot = !leftFoot;
                        float yawRad = (float) Math.toRadians(player.getYaw());
                        double sideOff = (leftFoot ? -0.14 : 0.14);
                        SnowFootprint fp = new SnowFootprint();
                        fp.x = player.getX() + Math.cos(yawRad) * sideOff;
                        fp.y = player.getY() + 0.015;
                        fp.z = player.getZ() + Math.sin(yawRad) * sideOff;
                        fp.yawRad = yawRad;
                        fp.createdMs = now;
                        FOOTPRINTS.add(fp);
                        if (FOOTPRINTS.size() > 70) FOOTPRINTS.remove(0);
                    }
                }
            }
        }

        // Далёкие молнии и звук грома при грозе (дальность зависит от прорисовки)
        if (mode == 3) {
            if (nextBoltMs == 0L) nextBoltMs = now + 2200L + RANDOM.nextInt(3000);
            if (now >= nextBoltMs) {
                nextBoltMs = now + 2600L + RANDOM.nextInt(4200);
                float viewDist = Math.max(48.0f, client.options.getClampedViewDistance() * 16.0f);
                double dist = viewDist * (0.62 + RANDOM.nextDouble() * 0.28);
                double ang = RANDOM.nextDouble() * Math.PI * 2.0;
                double bx = player.getX() + Math.cos(ang) * dist;
                double bz = player.getZ() + Math.sin(ang) * dist;
                double by = player.getY() - 12.0;
                BOLTS.add(new DistantBolt(bx, by, bz, 95.0f + RANDOM.nextFloat() * 35.0f));
                lightningFlash = 0.72f;

                if (cfg.weatherSounds) {
                    float pitch = 0.75f + RANDOM.nextFloat() * 0.25f;
                    player.playSound(SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER, 0.35f, pitch);
                }
            }
        }

        // 2D-эффекты на экране (только под открытым небом)
        boolean underSky = isPlayerUnderOpenSky(client, player);
        if (underSky && cfg.weatherScreenEffects) {
            if (isRain && SCREEN_DROPS.size() < 26 && RANDOM.nextFloat() < 0.28f * cfg.getWeatherIntensity()) {
                ScreenDrop sd = new ScreenDrop();
                sd.xPct = 0.04f + RANDOM.nextFloat() * 0.92f;
                sd.yPct = 0.05f + RANDOM.nextFloat() * 0.85f;
                sd.radius = 2.6f + RANDOM.nextFloat() * 4.4f;
                sd.fallSpeed = 0.008f + RANDOM.nextFloat() * 0.020f;
                sd.createdMs = now;
                sd.lifeMs = 2400L + RANDOM.nextInt(2200);
                SCREEN_DROPS.add(sd);
            } else if (isSnow && SCREEN_FLAKES.size() < 28 && RANDOM.nextFloat() < 0.24f * cfg.getWeatherIntensity()) {
                // Неравномерная красивая дуга по верхней и нижней части экрана
                ScreenFlake sf = new ScreenFlake();
                sf.xPct = 0.03f + RANDOM.nextFloat() * 0.94f;
                float edgeNorm = Math.abs(sf.xPct - 0.5f) * 2.0f; // 0 в центре, 1 по краям
                float arcOffset = (edgeNorm * edgeNorm) * 0.14f;  // мягкий изгиб дуги к краям
                float jitter = (RANDOM.nextFloat() - 0.5f) * 0.065f;
                boolean topArc = RANDOM.nextBoolean();
                sf.yPct = topArc
                        ? MathHelper.clamp(0.035f + arcOffset + jitter, 0.015f, 0.24f)
                        : MathHelper.clamp(0.965f - arcOffset + jitter, 0.76f, 0.985f);
                sf.size = 3.2f + RANDOM.nextFloat() * 4.2f;
                sf.spin = RANDOM.nextFloat() * 6.283f;
                sf.spinSpeed = (RANDOM.nextBoolean() ? 1f : -1f) * (0.4f + RANDOM.nextFloat() * 0.9f);
                sf.createdMs = now;
                sf.lifeMs = 2000L + RANDOM.nextInt(1500);
                SCREEN_FLAKES.add(sf);
            }
        }
    }

    public static void renderWorld(WorldRenderContext context) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.weatherEnabled) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        int mode = cfg.getWeatherMode();
        if (mode == 0) return;

        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(camRot);
        float tickDelta = context.tickCounter().getTickDelta(false);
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

            // 1. Тонкие реалистичные капли дождя в мире
            if ((mode == 1 || mode == 3) && !DROPS.isEmpty()) {
                RenderSystem.lineWidth(1.15f);
                BufferBuilder lines = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
                for (PrecipDrop d : DROPS) {
                    float rx = (float) (d.x + d.vx * tickDelta - cam.x);
                    float ry = (float) (d.y + d.vy * tickDelta - cam.y);
                    float rz = (float) (d.z + d.vz * tickDelta - cam.z);
                    lines.vertex(m, rx, ry, rz).color(195, 222, 255, 135);
                    lines.vertex(m, rx - (float) d.vx * 1.4f, ry + d.size, rz - (float) d.vz * 1.4f).color(220, 238, 255, 20);
                }
                BuiltBuffer built = lines.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);
                RenderSystem.lineWidth(1.0f);
            }

            // 1.5. Кольца-брызги от капель, ударяющихся о землю
            if (!SPLASHES.isEmpty()) {
                BufferBuilder splashBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                boolean anySplash = false;
                for (Splash sp : SPLASHES) {
                    float st = (float) (now - sp.createdMs) / 380.0f;
                    if (st >= 1.0f) continue;
                    float r = 0.04f + st * sp.size * 2.2f;
                    int a = Math.round(150f * (1.0f - st) * (1.0f - st));
                    if (a <= 2) continue;
                    drawFlatRing(splashBuf, m,
                            (float) (sp.x - cam.x), (float) (sp.y - cam.y), (float) (sp.z - cam.z),
                            Math.max(0.02f, r - 0.035f), r + 0.02f, 195, 222, 255, a, 18);
                    anySplash = true;
                }
                BuiltBuffer sb = splashBuf.endNullable();
                if (sb != null) {
                    if (anySplash) BufferRenderer.drawWithGlobalProgram(sb);
                    else sb.close();
                }
            }

            // 2. Мягкие снежинки в мире + следы на снегу
            if (mode == 2) {
                BufferBuilder tri = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                boolean any = false;

                for (PrecipDrop d : DROPS) {
                    float rx = (float) (d.x + d.vx * tickDelta - cam.x);
                    float ry = (float) (d.y + d.vy * tickDelta - cam.y);
                    float rz = (float) (d.z + d.vz * tickDelta - cam.z);
                    drawBillboardQuad(tri, m, right, up, rx, ry, rz, d.size, 240, 248, 255, 195);
                    any = true;
                }

                if (cfg.snowFootprints && !FOOTPRINTS.isEmpty()) {
                    for (SnowFootprint fp : FOOTPRINTS) {
                        float t = (now - fp.createdMs) / 7500.0f;
                        if (t >= 1.0f) continue;
                        int a = Math.round(135f * (1.0f - t * t));
                        if (a <= 2) continue;
                        float fx = (float) (fp.x - cam.x);
                        float fy = (float) (fp.y - cam.y);
                        float fz = (float) (fp.z - cam.z);
                        drawFootprintQuad(tri, m, fx, fy, fz, fp.yawRad, 0.095f, 0.135f, 22, 28, 38, a);
                        any = true;
                    }
                }

                BuiltBuffer built = tri.endNullable();
                if (built != null) {
                    if (any) BufferRenderer.drawWithGlobalProgram(built);
                    else built.close();
                }
            }

            // 3. Далёкие молнии при грозе
            if (mode == 3 && !BOLTS.isEmpty()) {
                RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                BufferBuilder boltBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                boolean anyBolt = false;

                for (DistantBolt b : BOLTS) {
                    float t = (float) (now - b.startMs) / (float) b.durationMs;
                    if (t >= 1.0f) continue;
                    float fade = (t < 0.18f) ? 1.0f : (float) Math.pow(1.0f - (t - 0.18f) / 0.82f, 1.4);
                    for (int i = 0; i < b.points.size() - 1; i++) {
                        Vector3f p1 = b.points.get(i);
                        Vector3f p2 = b.points.get(i + 1);
                        Vector3f a1 = new Vector3f(p1.x - (float) cam.x, p1.y - (float) cam.y, p1.z - (float) cam.z);
                        Vector3f a2 = new Vector3f(p2.x - (float) cam.x, p2.y - (float) cam.y, p2.z - (float) cam.z);
                        drawBoltRibbon(boltBuf, m, a1, a2, 1.65f, 155, 200, 255, Math.round(115f * fade));
                        drawBoltRibbon(boltBuf, m, a1, a2, 0.55f, 255, 255, 255, Math.round(245f * fade));
                        anyBolt = true;
                    }
                }

                BuiltBuffer built = boltBuf.endNullable();
                if (built != null) {
                    if (anyBolt) BufferRenderer.drawWithGlobalProgram(built);
                    else built.close();
                }
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // 2D-наложения на экран: капли дождя, тающие дугой снежинки, солнечные кольца при ясной погоде
    public static void renderScreenOverlay(DrawContext ctx, RenderTickCounter tickCounter) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.weatherEnabled || !cfg.weatherScreenEffects) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden) return;

        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (nowNanos - lastHudNanos) / 1_000_000_000f));
        lastHudNanos = nowNanos;

        int sw = ctx.getScaledWindowWidth();
        int sh = ctx.getScaledWindowHeight();
        long now = System.currentTimeMillis();
        int mode = cfg.getWeatherMode();

        // 1. Ясная погода: оптические кольца от света при взгляде на солнце
        if (mode == 0) {
            renderSunLensFlare(ctx, mc, tickCounter.getTickDelta(false), sw, sh, dt);
            return;
        }

        // 2. Капли дождя на экране
        if ((mode == 1 || mode == 3) && !SCREEN_DROPS.isEmpty()) {
            for (ScreenDrop d : SCREEN_DROPS) {
                float t = (float) (now - d.createdMs) / (float) d.lifeMs;
                if (t < 0f || t >= 1f) continue;
                float fade = t < 0.14f ? (t / 0.14f) : (float) Math.pow(1.0f - (t - 0.14f) / 0.86f, 1.3);
                float x = d.xPct * sw;
                float y = (d.yPct + d.fallSpeed * t) * sh;

                GlassUi.drawCircle(ctx, x, y, d.radius, GlassUi.applyAlpha(0x34B8D8FF, fade));
                GlassUi.drawRing(ctx, x, y, d.radius, 0.85f, GlassUi.applyAlpha(0x72E6F4FF, fade));
                GlassUi.drawCircle(ctx, x - d.radius * 0.30f, y - d.radius * 0.30f, d.radius * 0.28f,
                        GlassUi.applyAlpha(0xCCFFFFFF, fade));
            }
        }

        // 3. Тающие снежинки дугой в верхней и нижней части экрана
        if (mode == 2 && !SCREEN_FLAKES.isEmpty()) {
            for (ScreenFlake f : SCREEN_FLAKES) {
                float t = (float) (now - f.createdMs) / (float) f.lifeMs;
                if (t < 0f || t >= 1f) continue;
                float fade = t < 0.16f ? (t / 0.16f) : (float) Math.pow(1.0f - (t - 0.16f) / 0.84f, 1.5);
                float sz = f.size * (1.0f - 0.25f * t); // слегка уменьшается при таянии
                float x = f.xPct * sw;
                float y = f.yPct * sh;
                float rot = f.spin + f.spinSpeed * t;

                GlassUi.drawGlowCircle(ctx, x, y, sz * 1.45f, GlassUi.applyAlpha(0x30D8EEFF, fade));
                for (int k = 0; k < 3; k++) {
                    float a = rot + (float) (k * Math.PI / 3.0);
                    float dx = (float) Math.cos(a) * sz;
                    float dy = (float) Math.sin(a) * sz;
                    GlassUi.drawLine(ctx, x - dx, y - dy, x + dx, y + dy, 0.85f, GlassUi.applyAlpha(0xE8F4FF, fade) | (Math.round(215f * fade) << 24));
                }
            }
        }
    }

    private static void renderSunLensFlare(DrawContext ctx, MinecraftClient mc, float tickDelta, int sw, int sh, float dt) {
        float skyAngle = mc.world.getSkyAngle(tickDelta);
        double sunRad = skyAngle * Math.PI * 2.0;
        // Направление на солнце в мировых координатах (X = -sin, Y = cos)
        Vec3d sunDir = new Vec3d(-Math.sin(sunRad), Math.cos(sunRad), 0.0).normalize();
        float targetIntensity = 0.0f;

        if (sunDir.y > -0.05 && isPlayerUnderOpenSky(mc, mc.player)) {
            Vec3d look = mc.player.getRotationVec(tickDelta).normalize();
            double dot = look.dotProduct(sunDir);
            if (dot > 0.72) {
                float sunVis = (float) MathHelper.clamp((sunDir.y + 0.05) / 0.25, 0.0, 1.0);
                targetIntensity = (float) Math.pow((dot - 0.72) / 0.28, 1.35) * sunVis;
            }
        }

        smoothSunFlare = GlassUi.smooth(smoothSunFlare, targetIntensity, 8.0f, dt);
        if (smoothSunFlare <= 0.015f) return;

        // Вычисляем смещение солнца относительно центра экрана
        Quaternionf camRot = mc.gameRenderer.getCamera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);
        float rx = (float) (sunDir.x * camRight.x + sunDir.y * camRight.y + sunDir.z * camRight.z);
        float ry = (float) (sunDir.x * camUp.x + sunDir.y * camUp.y + sunDir.z * camUp.z);

        float cx = sw * 0.5f;
        float cy = sh * 0.5f;
        float sunX = cx + rx * (sw * 0.62f);
        float sunY = cy - ry * (sh * 0.62f);
        float dx = cx - sunX;
        float dy = cy - sunY;

        // Тёплый ореол + 5 оптических колец вдоль оси «солнце -> центр экрана»
        GlassUi.drawGlowCircle(ctx, sunX, sunY, 54f, GlassUi.applyAlpha(0x36FFF0C2, smoothSunFlare));
        float[] pos = {0.35f, 0.72f, 1.15f, 1.55f, 1.92f};
        float[] rads = {14f, 24f, 10f, 32f, 18f};
        int[] cols = {0xFFE8B0, 0x9EE2FF, 0xFFD0A8, 0xA8FFDF, 0xFFB8E2};

        for (int i = 0; i < pos.length; i++) {
            float fx = sunX + dx * pos[i];
            float fy = sunY + dy * pos[i];
            int rgb = cols[i];
            GlassUi.drawGlowCircle(ctx, fx, fy, rads[i] * 1.15f, GlassUi.applyAlpha(0x1C000000 | rgb, smoothSunFlare));
            GlassUi.drawRing(ctx, fx, fy, rads[i], 1.25f, GlassUi.applyAlpha(0x52000000 | rgb, smoothSunFlare));
        }
    }

    private static boolean isPlayerUnderOpenSky(MinecraftClient client, ClientPlayerEntity player) {
        BlockPos pos = player.getBlockPos();
        int topY = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, pos.getX(), pos.getZ());
        return player.getY() + 1.5 >= topY;
    }

    private static void drawBillboardQuad(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                          float x, float y, float z, float s, int r, int g, int b, int a) {
        float x0 = x - (right.x + up.x) * s, y0 = y - (right.y + up.y) * s, z0 = z - (right.z + up.z) * s;
        float x1 = x + (right.x - up.x) * s, y1 = y + (right.y - up.y) * s, z1 = z + (right.z - up.z) * s;
        float x2 = x + (right.x + up.x) * s, y2 = y + (right.y + up.y) * s, z2 = z + (right.z + up.z) * s;
        float x3 = x - (right.x - up.x) * s, y3 = y - (right.y - up.y) * s, z3 = z - (right.z - up.z) * s;

        buf.vertex(m, x0, y0, z0).color(r, g, b, a);
        buf.vertex(m, x1, y1, z1).color(r, g, b, a);
        buf.vertex(m, x2, y2, z2).color(r, g, b, a);
        buf.vertex(m, x0, y0, z0).color(r, g, b, a);
        buf.vertex(m, x2, y2, z2).color(r, g, b, a);
        buf.vertex(m, x3, y3, z3).color(r, g, b, a);
    }

    private static void drawFootprintQuad(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                          float yawRad, float hw, float hl, int r, int g, int b, int a) {
        float c = (float) Math.cos(yawRad), s = (float) Math.sin(yawRad);
        float rx = c * hw, rz = s * hw;
        float fx = -s * hl, fz = c * hl;

        buf.vertex(m, cx - rx - fx, cy, cz - rz - fz).color(r, g, b, a);
        buf.vertex(m, cx + rx - fx, cy, cz + rz - fz).color(r, g, b, a);
        buf.vertex(m, cx + rx + fx, cy, cz + rz + fz).color(r, g, b, a);
        buf.vertex(m, cx - rx - fx, cy, cz - rz - fz).color(r, g, b, a);
        buf.vertex(m, cx + rx + fx, cy, cz + rz + fz).color(r, g, b, a);
        buf.vertex(m, cx - rx + fx, cy, cz - rz + fz).color(r, g, b, a);
    }

    private static void drawBoltRibbon(BufferBuilder buf, Matrix4f m, Vector3f p1, Vector3f p2,
                                       float halfW, int r, int g, int b, int a) {
        if (a <= 1) return;
        Vector3f tangent = new Vector3f(p2).sub(p1);
        if (tangent.lengthSquared() < 1e-6f) return;
        tangent.normalize();
        Vector3f mid = new Vector3f(p1).add(p2).mul(0.5f);
        Vector3f view = new Vector3f(-mid.x, -mid.y, -mid.z);
        if (view.lengthSquared() < 1e-6f) view.set(0f, 0f, 1f); else view.normalize();
        Vector3f side = new Vector3f(tangent).cross(view);
        if (side.lengthSquared() < 1e-6f) side.set(1f, 0f, 0f); else side.normalize();
        side.mul(halfW);

        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p1.x - side.x, p1.y - side.y, p1.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x + side.x, p2.y + side.y, p2.z + side.z).color(r, g, b, a);
    }

    private static void drawFlatRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                      float rIn, float rOut, int r, int g, int b, int a, int segs) {
        if (a <= 1 || rOut <= 0.01f) return;
        rIn = Math.max(0.01f, rIn);
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rOut, cy, cz + s0 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rIn, cy, cz + s1 * rIn).color(r, g, b, a);
        }
    }

    private static void clearAll() {
        DROPS.clear();
        FOOTPRINTS.clear();
        BOLTS.clear();
        SCREEN_DROPS.clear();
        SCREEN_FLAKES.clear();
        SPLASHES.clear();
        lastStepX = Double.NaN;
        lastStepZ = Double.NaN;
        lightningFlash = 0.0f;
    }
}