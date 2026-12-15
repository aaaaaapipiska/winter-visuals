package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.util.AnimTime;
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
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Локальная погода: осадки, лужи, следы, молнии и эффекты на экране.
 *
 * Принцип детализации: подробно рисуется только то, что бросается в глаза — ближнее и перед
 * камерой. Дальние хлопья — простые мягкие точки, брызги и рябь — только рядом, всё, что за
 * спиной, не рисуется вовсе.
 */
public final class WeatherRenderer {
    private static final Random RANDOM = new Random();

    // ================================================================ состояние

    /** Капля или хлопок: физика по тикам, кадр интерполирует. */
    private static final class Drop {
        double x, y, z, px, py, pz;
        float vx, vy, vz;
        float size, phase, spin, flutter;
    }

    private static final class Puddle {
        double x, y, z;      // центр
        float r;             // радиус
        float a1, a2, a3;    // форма края
        float seed;
    }

    private static final class Ripple {
        double x, y, z;
        float born, size;
    }

    private static final class Footprint {
        double x, y, z;
        float yaw, born;
        boolean snow, left;
    }

    private static final class Splash {
        double x, y, z;
        float born, size;
    }

    /** Молния: ломаная из отрезков (основной канал и ветви), несколько вспышек подряд. */
    private static final class Bolt {
        final List<float[]> segs = new ArrayList<>(); // x1,y1,z1,x2,y2,z2,ширина,яркость
        float born;
        float[] strokes;      // моменты повторных разрядов
        float dist;
        boolean close;
    }

    private static final class Thunder {
        float at, volume, pitch;
    }

    private static final class ScreenFlake {
        float x, y, size, rot, born, hold, melt;
        int arms;
        float branch;
    }

    private static final class ScreenDrop {
        float x, y, x0, y0, r, born, slideAt, speed, wob;
    }

    private static final List<Drop> DROPS = new ArrayList<>();
    private static final List<Puddle> PUDDLES = new ArrayList<>();
    private static final List<Ripple> RIPPLES = new ArrayList<>();
    private static final List<Footprint> FOOTPRINTS = new ArrayList<>();
    private static final List<Splash> SPLASHES = new ArrayList<>();
    private static final List<Bolt> BOLTS = new ArrayList<>();
    private static final List<Thunder> THUNDER = new ArrayList<>();
    private static final List<ScreenFlake> SCREEN_FLAKES = new ArrayList<>();
    private static final List<ScreenDrop> SCREEN_DROPS = new ArrayList<>();

    private static Object lastWorldRef = null;
    private static int lastMode = -1;
    private static double lastStepX = Double.NaN, lastStepZ = Double.NaN;
    private static boolean leftFoot = false;
    private static float nextBoltAt = -1f;
    private static int puddleScanX = Integer.MIN_VALUE, puddleScanZ = Integer.MIN_VALUE, puddleScanAge = 0;
    /** Намокание мира 0..1: лужи растут под дождём и высыхают после. */
    private static float wetness = 0f;
    private static boolean underSky = false, sunVisible = false;
    private static float sunFlare = 0f, screenSpawnAcc = 0f;
    private static long lastHudNanos = System.nanoTime();

    private WeatherRenderer() {}

    private static float now() { return AnimTime.sec(); }

    private static float age(float now, float born) {
        float t = now - born;
        return t < 0f ? t + 3600f : t;
    }

    /** Яркость вспышки молнии 0..1 — для неба и луж. Считается от времени, мерцает как настоящая. */
    public static float getLightningFlash() {
        if (BOLTS.isEmpty()) return 0f;
        float now = now(), best = 0f;
        for (Bolt b : BOLTS) best = Math.max(best, boltEnvelope(b, age(now, b.born)) * (b.close ? 1f : 0.65f));
        return Math.min(1f, best);
    }

    private static float boltEnvelope(Bolt b, float t) {
        float e = 0f;
        for (int i = 0; i < b.strokes.length; i++) {
            float d = t - b.strokes[i];
            if (d < 0f) continue;
            float k = i == 0 ? 1f : 0.75f;
            e = Math.max(e, k * (float) Math.exp(-d / 0.055f));
        }
        // длинное послесвечение канала
        return Math.max(e, 0.18f * (float) Math.exp(-t / 0.35f));
    }

    // ================================================================ тик

    public static void tick(MinecraftClient client) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || client.player == null || client.world == null) { clearAll(); return; }
        if (lastWorldRef != client.world) { lastWorldRef = client.world; clearAll(); }

        int mode = cfg.weatherEnabled ? cfg.getWeatherMode() : 0; // 0 ясно, 1 дождь, 2 снег, 3 гроза
        if (mode != lastMode) {
            DROPS.clear();
            lastMode = mode;
        }
        float now = now();
        ClientPlayerEntity player = client.player;
        ClientWorld world = client.world;
        boolean rain = mode == 1 || mode == 3, snow = mode == 2;

        underSky = player.getY() + 1.5 >= world.getTopY(Heightmap.Type.MOTION_BLOCKING, player.getBlockX(), player.getBlockZ());
        // Намокание: ~25 с до полных луж, ~40 с на высыхание
        wetness = MathHelper.clamp(wetness + (rain ? 0.05f / 25f * 20f / 20f : -0.05f / 40f * 20f / 20f), 0f, 1f);

        RIPPLES.removeIf(r -> age(now, r.born) > 0.7f);
        SPLASHES.removeIf(s -> age(now, s.born) > 0.35f);
        FOOTPRINTS.removeIf(f -> age(now, f.born) > (f.snow ? 14f : 9f));
        BOLTS.removeIf(b -> age(now, b.born) > 1.2f);
        SCREEN_FLAKES.removeIf(f -> age(now, f.born) > f.hold + f.melt);
        SCREEN_DROPS.removeIf(d -> d.y > 1.08f || age(now, d.born) > 9f);

        tickPrecipitation(client, cfg, mode, now);
        if (cfg.weatherPuddles && (wetness > 0.01f)) tickPuddles(world, player, cfg, rain, now);
        else PUDDLES.clear();
        if (cfg.snowFootprints) tickFootprints(world, player, snow, rain, now);
        if (mode == 3) tickStorm(client, cfg, now);
        tickThunder(player, now);
        tickSun(client, mode);
    }

    private static int qualityBase(SnowlessConfig cfg) {
        return switch (Math.floorMod(cfg.visualQuality, 3)) {
            case 0 -> 140;
            case 1 -> 220;
            default -> 320;
        };
    }

    private static void tickPrecipitation(MinecraftClient client, SnowlessConfig cfg, int mode, float now) {
        if (mode == 0) { DROPS.clear(); return; }
        ClientPlayerEntity player = client.player;
        ClientWorld world = client.world;
        boolean snow = mode == 2;
        int max = Math.round(qualityBase(cfg) * cfg.getWeatherIntensity() * SnowlessClient.perfScale() * (snow ? 1.3f : 1f));
        Vec3d c = client.gameRenderer.getCamera().getPos();

        Iterator<Drop> it = DROPS.iterator();
        while (it.hasNext()) {
            Drop d = it.next();
            d.px = d.x; d.py = d.y; d.pz = d.z;
            d.x += d.vx; d.y += d.vy; d.z += d.vz;
            double dx = d.x - c.x, dz = d.z - c.z;
            if (dx * dx + dz * dz > 24 * 24 || d.y < c.y - 12) { it.remove(); continue; }
            int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, MathHelper.floor(d.x), MathHelper.floor(d.z));
            if (d.y <= top) {
                // Капля упала: брызги только рядом — дальше их всё равно не видно
                if (!snow && dx * dx + dz * dz < 10 * 10 && SPLASHES.size() < 50 && RANDOM.nextFloat() < 0.45f) {
                    Splash s = new Splash();
                    s.x = d.x; s.y = top + 0.02; s.z = d.z; s.born = now; s.size = 0.10f + RANDOM.nextFloat() * 0.10f;
                    SPLASHES.add(s);
                }
                it.remove();
            }
        }
        int add = Math.min(snow ? 14 : 40, max - DROPS.size());
        for (int i = 0; i < add; i++) {
            Drop d = new Drop();
            double ang = RANDOM.nextDouble() * Math.PI * 2.0;
            // Ближе к камере гуще: именно ближние капли и хлопья заметны
            double dist = 0.8 + Math.pow(RANDOM.nextDouble(), 1.4) * 20.0;
            d.x = c.x + Math.cos(ang) * dist;
            d.z = c.z + Math.sin(ang) * dist;
            d.y = c.y + (snow ? 3.0 + RANDOM.nextDouble() * 12.0 : 6.0 + RANDOM.nextDouble() * 14.0);
            if (DROPS.size() < max / 3 && !snow) d.y = c.y - 2.0 + RANDOM.nextDouble() * 12.0; // заполняем сразу, без «пустого» начала
            if (snow) {
                d.vx = 0.010f + (RANDOM.nextFloat() - 0.5f) * 0.02f;
                d.vy = -0.035f - RANDOM.nextFloat() * 0.035f;
                d.vz = 0.006f + (RANDOM.nextFloat() - 0.5f) * 0.02f;
                d.size = 0.028f + RANDOM.nextFloat() * 0.03f;
            } else {
                float wind = mode == 3 ? 0.10f : 0.035f;
                d.vx = wind + (RANDOM.nextFloat() - 0.5f) * 0.012f;
                d.vy = -0.95f - RANDOM.nextFloat() * 0.3f;
                d.vz = wind * 0.4f + (RANDOM.nextFloat() - 0.5f) * 0.012f;
                d.size = 0.010f + RANDOM.nextFloat() * 0.006f;
            }
            d.phase = RANDOM.nextFloat() * 6.283f;
            d.spin = (RANDOM.nextBoolean() ? 1 : -1) * (0.8f + RANDOM.nextFloat() * 1.8f);
            d.flutter = 1.5f + RANDOM.nextFloat() * 2.5f;
            d.px = d.x; d.py = d.y; d.pz = d.z;
            DROPS.add(d);
        }
    }

    // ---------------------------------------------------------------- лужи

    private static int hash(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return h ^ (h >>> 16);
    }

    /** Гладкий шум по клеткам 4×4 блока — лужи собираются в пятна, а не рябят по одному блоку. */
    private static float valueNoise(float x, float z) {
        int x0 = MathHelper.floor(x), z0 = MathHelper.floor(z);
        float fx = x - x0, fz = z - z0;
        fx = fx * fx * (3 - 2 * fx); fz = fz * fz * (3 - 2 * fz);
        float a = (hash(x0, z0) & 1023) / 1023f, b = (hash(x0 + 1, z0) & 1023) / 1023f;
        float c = (hash(x0, z0 + 1) & 1023) / 1023f, d = (hash(x0 + 1, z0 + 1) & 1023) / 1023f;
        return MathHelper.lerp(fz, MathHelper.lerp(fx, a, b), MathHelper.lerp(fx, c, d));
    }

    private static void tickPuddles(ClientWorld world, ClientPlayerEntity player, SnowlessConfig cfg, boolean raining, float now) {
        int px = player.getBlockX(), pz = player.getBlockZ();
        // Пересчёт раскладки — при переходе на 2+ блока или раз в секунду (рост луж)
        if (Math.abs(px - puddleScanX) >= 2 || Math.abs(pz - puddleScanZ) >= 2 || ++puddleScanAge >= 20) {
            puddleScanX = px; puddleScanZ = pz; puddleScanAge = 0;
            PUDDLES.clear();
            float thr = 0.70f - 0.16f * wetness * Math.min(1.2f, cfg.getWeatherIntensity());
            BlockPos.Mutable mp = new BlockPos.Mutable();
            for (int dx = -16; dx <= 16; dx++) {
                for (int dz = -16; dz <= 16; dz++) {
                    if (dx * dx + dz * dz > 16 * 16) continue;
                    int bx = px + dx, bz = pz + dz;
                    float n = valueNoise(bx / 4.2f, bz / 4.2f) * 0.8f + ((hash(bx, bz) & 255) / 255f) * 0.2f;
                    if (n < thr) continue;
                    int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, bx, bz);
                    mp.set(bx, top - 1, bz);
                    BlockState st = world.getBlockState(mp);
                    if (st.isAir() || st.isIn(BlockTags.LEAVES) || !st.getFluidState().isEmpty()) continue;
                    if (!st.isSideSolidFullSquare(world, mp, Direction.UP)) continue;
                    Puddle p = new Puddle();
                    int h = hash(bx * 31, bz * 17);
                    p.x = bx + 0.5 + ((h & 63) / 63f - 0.5f) * 0.25f;
                    p.z = bz + 0.5 + (((h >> 6) & 63) / 63f - 0.5f) * 0.25f;
                    p.y = top + 0.012;
                    // Чем глубже «впадина» шума, тем шире лужа; соседние сливаются в одну
                    p.r = (0.42f + 0.55f * MathHelper.clamp((n - thr) / 0.18f, 0f, 1f)) * (0.55f + 0.45f * wetness);
                    p.a1 = ((h >> 12) & 255) / 255f * 6.283f;
                    p.a2 = ((h >> 20) & 255) / 255f * 6.283f;
                    p.a3 = ((h >> 4) & 255) / 255f * 6.283f;
                    p.seed = (h & 1023) / 1023f;
                    PUDDLES.add(p);
                }
            }
        }
        // Рябь от капель — только на ближних лужах (дальше её не видно)
        if (raining) {
            for (Puddle p : PUDDLES) {
                double dx = p.x - player.getX(), dz = p.z - player.getZ();
                if (dx * dx + dz * dz > 9 * 9) continue;
                if (RANDOM.nextFloat() < 0.18f * cfg.getWeatherIntensity() && RIPPLES.size() < 70) {
                    Ripple r = new Ripple();
                    float a = RANDOM.nextFloat() * 6.283f, d = (float) Math.sqrt(RANDOM.nextFloat()) * p.r * 0.75f;
                    r.x = p.x + MathHelper.cos(a) * d; r.z = p.z + MathHelper.sin(a) * d; r.y = p.y + 0.003;
                    r.born = now; r.size = 0.12f + RANDOM.nextFloat() * 0.12f;
                    RIPPLES.add(r);
                }
            }
        }
    }

    // ---------------------------------------------------------------- следы

    private static void tickFootprints(ClientWorld world, ClientPlayerEntity player, boolean snow, boolean rain, float now) {
        boolean wet = rain && wetness > 0.25f;
        if ((!snow && !wet) || !player.isOnGround() || player.isTouchingWater()) {
            lastStepX = Double.NaN;
            return;
        }
        if (Double.isNaN(lastStepX)) { lastStepX = player.getX(); lastStepZ = player.getZ(); return; }
        double mx = player.getX() - lastStepX, mz = player.getZ() - lastStepZ;
        if (mx * mx + mz * mz < 0.55 * 0.55) return;
        lastStepX = player.getX(); lastStepZ = player.getZ();
        BlockPos at = player.getBlockPos();
        BlockState ground = world.getBlockState(at.down());
        if (ground.isAir() && !world.getBlockState(at).isOf(Blocks.SNOW)) return;
        // Ступни — по направлению движения, а не взгляда: при стрейфе следы идут как надо
        float yaw = (float) Math.atan2(-mx, mz);
        leftFoot = !leftFoot;
        float side = leftFoot ? 0.13f : -0.13f;
        Footprint f = new Footprint();
        f.x = player.getX() + MathHelper.cos(yaw) * side;
        f.z = player.getZ() + MathHelper.sin(yaw) * side;
        f.y = player.getY() + 0.014;
        f.yaw = yaw; f.born = now; f.snow = snow; f.left = leftFoot;
        FOOTPRINTS.add(f);
        if (FOOTPRINTS.size() > 80) FOOTPRINTS.remove(0);
    }

    // ---------------------------------------------------------------- гроза

    private static void tickStorm(MinecraftClient client, SnowlessConfig cfg, float now) {
        if (nextBoltAt < 0f) nextBoltAt = now + 2f + RANDOM.nextFloat() * 3f;
        if (age(now, nextBoltAt) > 1800f) return; // ещё не время (с учётом перехода часов)
        nextBoltAt = now + 3.5f + RANDOM.nextFloat() * 6f;
        ClientPlayerEntity player = client.player;
        float view = Math.max(64f, client.options.getClampedViewDistance() * 16f);
        boolean close = RANDOM.nextFloat() < 0.28f;
        double dist = close ? 28 + RANDOM.nextDouble() * 34 : view * (0.45 + RANDOM.nextDouble() * 0.45);
        double ang = RANDOM.nextDouble() * Math.PI * 2.0;
        double bx = player.getX() + Math.cos(ang) * dist, bz = player.getZ() + Math.sin(ang) * dist;
        int ground = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, MathHelper.floor(bx), MathHelper.floor(bz));
        double gy = ground > client.world.getBottomY() + 1 ? ground : player.getY() - 6;
        double top = Math.max(gy + 70, player.getY() + 85 + RANDOM.nextDouble() * 25);
        Bolt b = makeBolt(bx, top, bz, gy, close);
        b.born = now;
        b.dist = (float) dist;
        BOLTS.add(b);
        if (cfg.weatherSounds) {
            // Звук идёт ~17 блоков за тик: дальний гром запаздывает
            Thunder t = new Thunder();
            t.at = now + (float) (dist / 343.0);
            t.volume = close ? 0.85f : 0.45f * (float) MathHelper.clamp(1.4 - dist / view, 0.3, 1.0);
            t.pitch = close ? 0.9f + RANDOM.nextFloat() * 0.2f : 0.6f + RANDOM.nextFloat() * 0.2f;
            THUNDER.add(t);
        }
    }

    private static void tickThunder(ClientPlayerEntity player, float now) {
        Iterator<Thunder> it = THUNDER.iterator();
        while (it.hasNext()) {
            Thunder t = it.next();
            if (age(now, t.at) < 1800f) {
                player.playSound(SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER, t.volume, t.pitch);
                it.remove();
            }
        }
    }

    /** Канал молнии: деление отрезков со смещением середины + ветви, уходящие в стороны и вниз. */
    private static Bolt makeBolt(double x, double topY, double z, double groundY, boolean close) {
        Bolt b = new Bolt();
        b.close = close;
        int n = 1 + RANDOM.nextInt(3);
        b.strokes = new float[n];
        float t = 0f;
        for (int i = 0; i < n; i++) { b.strokes[i] = t; t += 0.06f + RANDOM.nextFloat() * 0.10f; }
        float w = close ? 0.55f : 1.4f;
        double ex = x + (RANDOM.nextDouble() - 0.5) * 18, ez = z + (RANDOM.nextDouble() - 0.5) * 18;
        branch(b, x, topY, z, ex, groundY, ez, w, 1f, 6, true);
        return b;
    }

    private static void branch(Bolt b, double x1, double y1, double z1, double x2, double y2, double z2,
                               float width, float bright, int depth, boolean main) {
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[]{x1, y1, z1});
        pts.add(new double[]{x2, y2, z2});
        double disp = Math.sqrt((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1) + (z2 - z1) * (z2 - z1)) * 0.22;
        for (int d = 0; d < depth; d++) {
            List<double[]> next = new ArrayList<>(pts.size() * 2);
            for (int i = 0; i < pts.size() - 1; i++) {
                double[] a = pts.get(i), c = pts.get(i + 1);
                next.add(a);
                next.add(new double[]{(a[0] + c[0]) * 0.5 + (RANDOM.nextDouble() - 0.5) * disp,
                        (a[1] + c[1]) * 0.5 + (RANDOM.nextDouble() - 0.5) * disp * 0.3,
                        (a[2] + c[2]) * 0.5 + (RANDOM.nextDouble() - 0.5) * disp});
            }
            next.add(pts.get(pts.size() - 1));
            pts = next;
            disp *= 0.52;
        }
        for (int i = 0; i < pts.size() - 1; i++) {
            double[] a = pts.get(i), c = pts.get(i + 1);
            float taper = main ? 1f : 1f - 0.7f * i / (pts.size() - 1f);
            b.segs.add(new float[]{(float) a[0], (float) a[1], (float) a[2], (float) c[0], (float) c[1], (float) c[2], width * taper, bright * taper});
            // Ветвление: от основного канала отходят тонкие ветви
            if (depth >= 4 && RANDOM.nextFloat() < (main ? 0.10f : 0.05f) && i < pts.size() - 4) {
                double len = Math.abs(y1 - y2) * (main ? 0.25 + RANDOM.nextDouble() * 0.25 : 0.15);
                double ang = RANDOM.nextDouble() * Math.PI * 2;
                branch(b, c[0], c[1], c[2], c[0] + Math.cos(ang) * len * 0.6, c[1] - len, c[2] + Math.sin(ang) * len * 0.6,
                        width * 0.45f, bright * 0.6f, depth - 2, false);
            }
        }
    }

    // ---------------------------------------------------------------- солнце

    private static void tickSun(MinecraftClient client, int mode) {
        sunVisible = false;
        if (mode != 0 || client.world == null) return;
        Camera cam = client.gameRenderer.getCamera();
        Vec3d sun = sunDir(client.world, 1f);
        if (sun.y < -0.05) return;
        Vec3d from = cam.getPos();
        Vec3d to = from.add(sun.multiply(160));
        HitResult hit = client.world.raycast(new RaycastContext(from, to, RaycastContext.ShapeType.VISUAL,
                RaycastContext.FluidHandling.NONE, client.player));
        sunVisible = hit.getType() == HitResult.Type.MISS;
    }

    private static Vec3d sunDir(ClientWorld world, float td) {
        double a = world.getSkyAngle(td) * Math.PI * 2.0;
        return new Vec3d(-Math.sin(a), Math.cos(a), 0.0);
    }

    // ================================================================ мир

    public static void renderWorld(WorldRenderContext context) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (cfg == null || mc.world == null) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;
        int mode = cfg.weatherEnabled ? cfg.getWeatherMode() : 0;
        boolean anything = !DROPS.isEmpty() || !PUDDLES.isEmpty() || !FOOTPRINTS.isEmpty() || !BOLTS.isEmpty();
        if (!anything) return;

        Vec3d cam = context.camera().getPos();
        Quaternionf rot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(rot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(rot);
        Vector3f fwd = new Vector3f(0f, 0f, -1f).rotate(rot);
        float td = context.tickCounter().getTickDelta(false);
        float now = now();
        Matrix4f m = matrices.peek().getPositionMatrix();

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            // 1. Лужи, рябь, следы — на земле, под осадками
            BufferBuilder ground = begin();
            boolean g = drawPuddles(ground, m, mc.world, cam, td, now);
            g |= drawFootprints(ground, m, cam, now);
            finish(ground, g);

            // 2. Осадки и брызги
            if (mode == 2) {
                BufferBuilder buf = begin();
                finish(buf, drawSnow(buf, m, cam, right, up, fwd, td, now));
            } else if (mode == 1 || mode == 3) {
                BufferBuilder buf = begin();
                boolean any = drawRain(buf, m, cam, fwd, td);
                any |= drawSplashes(buf, m, cam, now);
                finish(buf, any);
            }

            // 3. Молнии — свет, складываются с небом
            if (!BOLTS.isEmpty()) {
                RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                BufferBuilder buf = begin();
                finish(buf, drawBolts(buf, m, cam, now));
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static BufferBuilder begin() {
        return Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
    }

    private static void finish(BufferBuilder buf, boolean any) {
        BuiltBuffer built = buf.endNullable();
        if (built == null) return;
        if (any) BufferRenderer.drawWithGlobalProgram(built);
        else built.close();
    }

    // ---------------------------------------------------------------- лужи

    /**
     * Лужа — тёмная гладь, в которой отражается небо: под косым углом отражение сильнее (Френель),
     * сверху видно тёмное «дно». Блик солнца или луны там, где он должен отразиться в глаз, и вспышки
     * молний. Края мягкие, форма неровная.
     */
    private static boolean drawPuddles(BufferBuilder buf, Matrix4f m, ClientWorld world, Vec3d cam, float td, float now) {
        if (PUDDLES.isEmpty() || wetness < 0.01f) return false;
        int sky = world.getSkyColor(cam, td);
        int sr = (sky >> 16) & 0xFF, sg = (sky >> 8) & 0xFF, sb = sky & 0xFF;
        Vec3d sun = sunDir(world, td);
        float flash = getLightningFlash();
        float dayLight = (float) MathHelper.clamp(sun.y * 3 + 0.3, 0.15, 1.0);
        boolean any = false;
        for (Puddle p : PUDDLES) {
            float x = (float) (p.x - cam.x), y = (float) (p.y - cam.y), z = (float) (p.z - cam.z);
            float d2 = x * x + y * y + z * z;
            if (d2 > 19 * 19 || y > 0.4f) continue;
            float dist = (float) Math.sqrt(d2);
            float vx = x / dist, vy = y / dist, vz = z / dist;
            float fres = 0.18f + 0.82f * (float) Math.pow(1f - Math.abs(vy), 3.0);
            int r = Math.round(MathHelper.lerp(fres, 18, sr * dayLight + 12)), g = Math.round(MathHelper.lerp(fres, 21, sg * dayLight + 14)),
                    b = Math.round(MathHelper.lerp(fres, 27, sb * dayLight + 20));
            r = Math.min(255, r + Math.round(flash * 150)); g = Math.min(255, g + Math.round(flash * 170)); b = Math.min(255, b + Math.round(flash * 210));
            float fade = wetness * (1f - smooth(14f, 19f, dist));
            int a = Math.round((95 + 110 * fres) * fade);
            blob(buf, m, x, y, z, p, r, g, b, a);
            // Блик: отражённый луч совпадает с направлением на солнце/луну
            if (dist < 14f) {
                float rx = vx, ry = -vy, rz = vz;
                Vec3d light = sun.y > -0.1 ? sun : sun.multiply(-1);
                float spec = (float) Math.pow(Math.max(0.0, rx * light.x + ry * light.y + rz * light.z), 90.0);
                if (spec > 0.02f) {
                    int sa = Math.round(230 * spec * fade);
                    softDiscFlat(buf, m, x, y + 0.002f, z, p.r * 0.45f, 255, 250, 235, sa);
                }
            }
            any = true;
        }
        // Рябь от капель
        for (Ripple rp : RIPPLES) {
            float t = age(now, rp.born) / 0.7f;
            if (t >= 1f) continue;
            float x = (float) (rp.x - cam.x), y = (float) (rp.y - cam.y), z = (float) (rp.z - cam.z);
            float rad = rp.size * (0.15f + 0.85f * (1f - (1f - t) * (1f - t)));
            int a = Math.round(120 * (1f - t) * wetness);
            ringFlat(buf, m, x, y, z, rad, 0.012f, 220, 232, 245, a, 16);
            any = true;
        }
        return any;
    }

    /** Неровное пятно лужи: веер с мягким краем. */
    private static void blob(BufferBuilder buf, Matrix4f m, float x, float y, float z, Puddle p, int r, int g, int b, int a) {
        if (a <= 2) return;
        int segs = 18;
        float pcx = 0, pcz = 0, pox = 0, poz = 0;
        for (int i = 0; i <= segs; i++) {
            float ang = (float) (Math.PI * 2 * i / segs);
            float rr = p.r * (1f + 0.16f * MathHelper.sin(2 * ang + p.a1) + 0.10f * MathHelper.sin(3 * ang + p.a2) + 0.06f * MathHelper.sin(5 * ang + p.a3));
            float c = MathHelper.cos(ang), s = MathHelper.sin(ang);
            float ix = c * rr * 0.72f, iz = s * rr * 0.72f, ox = c * rr, oz = s * rr;
            if (i > 0) {
                buf.vertex(m, x, y, z).color(r, g, b, a);
                buf.vertex(m, x + pcx, y, z + pcz).color(r, g, b, a);
                buf.vertex(m, x + ix, y, z + iz).color(r, g, b, a);
                buf.vertex(m, x + pcx, y, z + pcz).color(r, g, b, a);
                buf.vertex(m, x + pox, y, z + poz).color(r, g, b, 0);
                buf.vertex(m, x + ox, y, z + oz).color(r, g, b, 0);
                buf.vertex(m, x + pcx, y, z + pcz).color(r, g, b, a);
                buf.vertex(m, x + ox, y, z + oz).color(r, g, b, 0);
                buf.vertex(m, x + ix, y, z + iz).color(r, g, b, a);
            }
            pcx = ix; pcz = iz; pox = ox; poz = oz;
        }
    }

    // ---------------------------------------------------------------- следы

    private static boolean drawFootprints(BufferBuilder buf, Matrix4f m, Vec3d cam, float now) {
        boolean any = false;
        for (Footprint f : FOOTPRINTS) {
            float t = age(now, f.born) / (f.snow ? 14f : 9f);
            if (t >= 1f) continue;
            float x = (float) (f.x - cam.x), y = (float) (f.y - cam.y), z = (float) (f.z - cam.z);
            if (x * x + z * z > 22 * 22) continue;
            float fade = 1f - t * t;
            float c = MathHelper.cos(f.yaw), s = MathHelper.sin(f.yaw);
            // Направление шага: вперёд (-sin, cos) повёрнуто по yaw движения
            float fx = -s, fz = c;
            if (f.snow) {
                // Вдавленный след: тень вглубь и светлый край сверху
                footShape(buf, m, x, y, z, fx, fz, 1.15f, 150, 165, 190, Math.round(70 * fade));
                footShape(buf, m, x, y + 0.001f, z, fx, fz, 0.92f, 95, 108, 135, Math.round(120 * fade));
            } else {
                // Мокрый след: тёмный, с лёгким блеском
                footShape(buf, m, x, y, z, fx, fz, 1f, 22, 26, 32, Math.round(105 * fade * Math.max(0.3f, wetness)));
            }
            any = true;
        }
        return any;
    }

    /** Подошва: носок (эллипс побольше) и пятка. */
    private static void footShape(BufferBuilder buf, Matrix4f m, float x, float y, float z, float fx, float fz,
                                  float k, int r, int g, int b, int a) {
        if (a <= 2) return;
        float sx = fz, sz = -fx; // вбок
        ellipseFlat(buf, m, x + fx * 0.05f * k, y, z + fz * 0.05f * k, fx, fz, sx, sz, 0.115f * k, 0.065f * k, r, g, b, a);
        ellipseFlat(buf, m, x - fx * 0.11f * k, y, z - fz * 0.11f * k, fx, fz, sx, sz, 0.055f * k, 0.05f * k, r, g, b, a);
    }

    // ---------------------------------------------------------------- осадки

    /** Дождь: тонкие мягкие штрихи вдоль скорости, повёрнутые к камере. Дальние — тоньше и бледнее. */
    private static boolean drawRain(BufferBuilder buf, Matrix4f m, Vec3d cam, Vector3f fwd, float td) {
        boolean any = false;
        int i = 0;
        for (Drop d : DROPS) {
            i++;
            float x = (float) (MathHelper.lerp(td, d.px, d.x) - cam.x);
            float y = (float) (MathHelper.lerp(td, d.py, d.y) - cam.y);
            float z = (float) (MathHelper.lerp(td, d.pz, d.z) - cam.z);
            float dot = x * fwd.x + y * fwd.y + z * fwd.z;
            if (dot < -0.5f) continue;
            float d2 = x * x + y * y + z * z;
            if (d2 > 22 * 22) continue;
            float dist = (float) Math.sqrt(d2);
            if (dist > 13f && (i & 1) == 0) continue; // вдали половины хватает — глаз не различит
            float len = 0.55f + 0.25f * Math.min(1f, dist / 10f);
            float tx = x - d.vx * len, ty = y - d.vy * len, tz = z - d.vz * len;
            float near = smooth(0.4f, 1.4f, dist);
            int a = Math.round(95 * near * (1f - smooth(12f, 22f, dist)));
            streak(buf, m, tx, ty, tz, x, y, z, d.size * (1f + dist * 0.06f), 205, 222, 245, a);
            any = true;
        }
        return any;
    }

    /**
     * Снег: хлопья кувыркаются (видимая ширина «дышит» с поворотом) и чуть мерцают. Рядом —
     * шестилучевой кристалл, на средней дистанции — мягкий диск, вдали — простая точка.
     */
    private static boolean drawSnow(BufferBuilder buf, Matrix4f m, Vec3d cam, Vector3f right, Vector3f up, Vector3f fwd,
                                    float td, float now) {
        boolean any = false;
        for (Drop d : DROPS) {
            float sway = 0.22f * MathHelper.sin(now * 0.9f + d.phase);
            float swayZ = 0.16f * MathHelper.sin(now * 0.7f + d.phase * 1.7f);
            float x = (float) (MathHelper.lerp(td, d.px, d.x) + sway - cam.x);
            float y = (float) (MathHelper.lerp(td, d.py, d.y) - cam.y);
            float z = (float) (MathHelper.lerp(td, d.pz, d.z) + swayZ - cam.z);
            if (x * fwd.x + y * fwd.y + z * fwd.z < -0.4f) continue;
            float d2 = x * x + y * y + z * z;
            if (d2 > 24 * 24) continue;
            float dist = (float) Math.sqrt(d2);
            float tumble = Math.abs(MathHelper.cos(now * d.flutter + d.phase));
            float shimmer = 0.82f + 0.18f * MathHelper.sin(now * 7.5f + d.phase * 3f);
            float fade = smooth(0.3f, 1.0f, dist) * (1f - smooth(16f, 24f, dist)) * shimmer;
            int a = Math.round(225 * fade);
            if (a <= 3) continue;
            float s = d.size;
            if (dist < 6f) {
                float ang = now * d.spin + d.phase;
                crystal(buf, m, right, up, x, y, z, s * 1.6f, ang, 0.35f + 0.65f * tumble, 245, 250, 255, a);
                softDisc(buf, m, right, up, x, y, z, s * 1.3f, 235, 243, 255, Math.round(a * 0.35f), 8);
            } else if (dist < 14f) {
                softDisc(buf, m, right, up, x, y, z, s * (1.2f + 0.4f * tumble), 240, 246, 255, a, 7);
            } else {
                diamond(buf, m, right, up, x, y, z, s * 1.3f, 240, 246, 255, Math.round(a * 0.8f));
            }
            any = true;
        }
        return any;
    }

    private static boolean drawSplashes(BufferBuilder buf, Matrix4f m, Vec3d cam, float now) {
        boolean any = false;
        for (Splash s : SPLASHES) {
            float t = age(now, s.born) / 0.35f;
            if (t >= 1f) continue;
            float x = (float) (s.x - cam.x), y = (float) (s.y - cam.y), z = (float) (s.z - cam.z);
            float rad = s.size * (0.2f + 0.8f * (1f - (1f - t) * (1f - t)));
            ringFlat(buf, m, x, y, z, rad, 0.015f, 210, 225, 245, Math.round(140 * (1f - t)), 12);
            any = true;
        }
        return any;
    }

    // ---------------------------------------------------------------- молнии

    private static boolean drawBolts(BufferBuilder buf, Matrix4f m, Vec3d cam, float now) {
        boolean any = false;
        for (Bolt b : BOLTS) {
            float env = boltEnvelope(b, age(now, b.born));
            if (env < 0.02f) continue;
            float glowW = b.close ? 1.4f : 1f;
            for (float[] s : b.segs) {
                float ax = (float) (s[0] - cam.x), ay = (float) (s[1] - cam.y), az = (float) (s[2] - cam.z);
                float bx = (float) (s[3] - cam.x), by = (float) (s[4] - cam.y), bz = (float) (s[5] - cam.z);
                float br = env * s[7];
                beam(buf, m, ax, ay, az, bx, by, bz, s[6] * 4.5f * glowW, 120, 160, 255, Math.round(70 * br));
                beam(buf, m, ax, ay, az, bx, by, bz, s[6] * 1.3f, 200, 220, 255, Math.round(170 * br));
                beam(buf, m, ax, ay, az, bx, by, bz, s[6] * 0.45f, 255, 255, 255, Math.round(255 * br));
            }
            any = true;
        }
        return any;
    }

    // ================================================================ экран

    public static void renderScreenOverlay(DrawContext ctx, RenderTickCounter tickCounter) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.weatherEnabled || !cfg.weatherScreenEffects) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden) return;

        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (nowNanos - lastHudNanos) / 1_000_000_000f));
        lastHudNanos = nowNanos;
        float sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float now = now();
        int mode = cfg.getWeatherMode();
        float td = tickCounter.getTickDelta(false);
        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();

        RenderSystem.enableBlend();
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        try {
            if (mode == 0) {
                renderSunFlare(m, mc, td, sw, sh, dt);
                return;
            }
            spawnScreen(mc, cfg, mode, now, dt);
            RenderSystem.defaultBlendFunc();
            BufferBuilder buf = begin();
            boolean any = false;
            if (mode == 2) any = drawScreenFlakes(buf, m, sw, sh, now);
            else any = drawScreenDrops(buf, m, sw, sh, now, dt);
            finish(buf, any);
            if (mode == 3) {
                float fl = getLightningFlash();
                if (fl > 0.02f && underSky) {
                    BufferBuilder f = begin();
                    quad2(f, m, 0, 0, sw, sh, 200, 215, 255, Math.round(48 * fl));
                    finish(f, true);
                }
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
        }
    }

    /** Новые снежинки и капли прилетают по краям обзора; чем выше взгляд, тем чаще. */
    private static void spawnScreen(MinecraftClient mc, SnowlessConfig cfg, int mode, float now, float dt) {
        if (!underSky) { screenSpawnAcc = 0f; return; }
        float lookUp = (float) Math.max(0.0, -mc.player.getPitch() / 90.0);
        float rate = (mode == 2 ? 1.6f : 2.4f) * cfg.getWeatherScreenRate() * 2f * (0.45f + 1.1f * lookUp)
                * Math.min(1.3f, cfg.getWeatherIntensity());
        screenSpawnAcc += rate * dt;
        int cap = mode == 2 ? 22 : 26;
        while (screenSpawnAcc >= 1f) {
            screenSpawnAcc -= 1f;
            // Точка у края: эллипс, середина экрана остаётся чистой
            float ang = RANDOM.nextFloat() * 6.283f, r = 0.70f + RANDOM.nextFloat() * 0.28f;
            float x = 0.5f + 0.5f * r * MathHelper.cos(ang), y = 0.5f + 0.5f * r * MathHelper.sin(ang);
            if (mode == 2) {
                if (SCREEN_FLAKES.size() >= cap) continue;
                ScreenFlake f = new ScreenFlake();
                f.x = x; f.y = y; f.born = now;
                f.size = 3.2f + RANDOM.nextFloat() * 3.8f;
                f.rot = RANDOM.nextFloat() * 6.283f;
                f.hold = 0.5f + RANDOM.nextFloat() * 0.9f;
                f.melt = 1.1f + RANDOM.nextFloat() * 0.6f;
                f.arms = 6;
                f.branch = 0.45f + RANDOM.nextFloat() * 0.25f;
                SCREEN_FLAKES.add(f);
            } else {
                if (SCREEN_DROPS.size() >= cap) continue;
                ScreenDrop d = new ScreenDrop();
                d.x = d.x0 = x; d.y = d.y0 = y; d.born = now;
                d.r = 0.9f + RANDOM.nextFloat() * 1.6f;
                d.slideAt = 0.4f + RANDOM.nextFloat() * 1.8f;
                d.speed = 0.05f + RANDOM.nextFloat() * 0.07f;
                d.wob = RANDOM.nextFloat() * 6.283f;
                SCREEN_DROPS.add(d);
            }
        }
    }

    /** Хлопья на «стекле»: прилетают, держат форму кристалла, затем тают в каплю и исчезают. */
    private static boolean drawScreenFlakes(BufferBuilder buf, Matrix4f m, float sw, float sh, float now) {
        boolean any = false;
        for (ScreenFlake f : SCREEN_FLAKES) {
            float t = age(now, f.born);
            if (t >= f.hold + f.melt) continue;
            float x = f.x * sw, y = f.y * sh;
            float arrive = smooth(0f, 0.12f, t);
            float melt = smooth(f.hold, f.hold + f.melt, t);
            float scale = (1.35f - 0.35f * arrive) * (1f - 0.55f * melt);
            float s = f.size * scale;
            int aCrystal = Math.round(225 * arrive * (1f - melt));
            int aWater = Math.round(150 * arrive * melt * (1f - smooth(0.65f, 1f, melt)));
            // мягкий иней под кристаллом
            disc2(buf, m, x, y, s * 1.5f, 220, 235, 255, Math.round(45 * arrive * (1f - melt)), 14);
            for (int k = 0; k < f.arms; k++) {
                float a = f.rot + (float) (Math.PI * 2 * k / f.arms);
                float cx = MathHelper.cos(a), cy = MathHelper.sin(a);
                line2(buf, m, x, y, x + cx * s, y + cy * s, 0.55f, 240, 248, 255, aCrystal);
                // веточки
                float bx = x + cx * s * f.branch, by = y + cy * s * f.branch, bl = s * 0.32f;
                for (int side = -1; side <= 1; side += 2) {
                    float ba = a + side * 0.75f;
                    line2(buf, m, bx, by, bx + MathHelper.cos(ba) * bl, by + MathHelper.sin(ba) * bl, 0.45f, 235, 245, 255, Math.round(aCrystal * 0.85f));
                }
            }
            // растаявшая капля: линза с бликом
            if (aWater > 2) waterDrop(buf, m, x, y + melt * 2f, f.size * 0.38f, aWater);
            any = true;
        }
        return any;
    }

    /** Капли дождя: садятся по краям, через миг начинают стекать, оставляя тонкий влажный след. */
    private static boolean drawScreenDrops(BufferBuilder buf, Matrix4f m, float sw, float sh, float now, float dt) {
        boolean any = false;
        for (ScreenDrop d : SCREEN_DROPS) {
            float t = age(now, d.born);
            if (t > d.slideAt) {
                float k = Math.min(1f, (t - d.slideAt) * 1.5f);
                d.y += d.speed * k * dt;
                d.x += 0.002f * MathHelper.sin(t * 3f + d.wob) * dt * 10f;
            }
            float arrive = smooth(0f, 0.08f, t);
            float fade = arrive * (1f - smooth(6f, 9f, t));
            int a = Math.round(255 * fade);
            if (a <= 3) continue;
            float x = d.x * sw, y = d.y * sh;
            if (d.y - d.y0 > 0.005f) line2(buf, m, d.x0 * sw, d.y0 * sh, x, y - d.r, d.r * 0.55f, 190, 210, 235, Math.round(40 * fade));
            waterDrop(buf, m, x, y, d.r, a);
            any = true;
        }
        return any;
    }

    /** Капля-линза: прозрачное тело, тёмная кромка снизу, яркий блик сверху. */
    private static void waterDrop(BufferBuilder buf, Matrix4f m, float x, float y, float r, int a) {
        disc2(buf, m, x, y + r * 0.15f, r * 1.25f, 20, 30, 45, Math.round(a * 0.22f), 12);
        disc2(buf, m, x, y, r, 200, 220, 245, Math.round(a * 0.30f), 12);
        disc2(buf, m, x - r * 0.32f, y - r * 0.35f, r * 0.38f, 255, 255, 255, Math.round(a * 0.85f), 8);
    }

    /**
     * Солнце: мягкий ореол, тонкий горизонтальный луч и бледные кольца-призраки на оси
     * «солнце → центр». Всё полупрозрачное, обзор не закрывает; за блоками — гаснет.
     */
    private static void renderSunFlare(Matrix4f m, MinecraftClient mc, float td, float sw, float sh, float dt) {
        Camera camera = mc.gameRenderer.getCamera();
        Vec3d sun = sunDir(mc.world, td);
        Quaternionf rot = camera.getRotation();
        Vector3f fwd = new Vector3f(0f, 0f, -1f).rotate(rot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(rot);
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(rot);
        float fz = (float) (sun.x * fwd.x + sun.y * fwd.y + sun.z * fwd.z);
        float target = 0f;
        if (sunVisible && fz > 0.5f && sun.y > -0.05) {
            float rain = mc.world.getRainGradient(td);
            target = (float) Math.pow((fz - 0.5f) / 0.5f, 2.2) * (float) MathHelper.clamp((sun.y + 0.05) / 0.2, 0, 1) * (1f - rain);
        }
        sunFlare += (target - sunFlare) * (1f - (float) Math.exp(-7f * dt));
        if (sunFlare < 0.01f || fz <= 0.05f) return;

        float fov = mc.options.getFov().getValue();
        float focal = (sh * 0.5f) / (float) Math.tan(Math.toRadians(fov) * 0.5);
        float sx = sw * 0.5f + (float) (sun.x * right.x + sun.y * right.y + sun.z * right.z) / fz * focal;
        float sy = sh * 0.5f - (float) (sun.x * up.x + sun.y * up.y + sun.z * up.z) / fz * focal;
        float cx = sw * 0.5f, cy = sh * 0.5f;
        float k = sunFlare;

        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BufferBuilder buf = begin();
        // Ореол и горячее ядро
        disc2(buf, m, sx, sy, sh * 0.22f, 255, 236, 200, Math.round(55 * k), 24);
        disc2(buf, m, sx, sy, sh * 0.06f, 255, 250, 235, Math.round(120 * k), 18);
        // Анаморфный луч
        streak2(buf, m, sx - sw * 0.35f, sy, sx + sw * 0.35f, sy, 1.6f, 255, 230, 200, Math.round(45 * k));
        // Гало 22°: едва заметное кольцо
        ring2(buf, m, sx, sy, focal * 0.40f, 3.5f, 255, 225, 205, Math.round(14 * k));
        // Призраки по оси
        float dx = cx - sx, dy = cy - sy;
        float[] pos = {0.45f, 0.8f, 1.25f, 1.6f, 2.05f};
        float[] rad = {7f, 15f, 5f, 22f, 11f};
        int[] col = {0xFFD8A0, 0x9FD8FF, 0xFFC0E0, 0xB0FFD8, 0xC8B8FF};
        for (int i = 0; i < pos.length; i++) {
            float gx = sx + dx * pos[i], gy = sy + dy * pos[i];
            int c = col[i];
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            disc2(buf, m, gx, gy, rad[i], r, g, b, Math.round(22 * k), 16);
            ring2(buf, m, gx, gy, rad[i], 1.1f, r, g, b, Math.round(40 * k));
        }
        finish(buf, true);
        RenderSystem.defaultBlendFunc();
    }

    // ================================================================ примитивы мира

    private static void softDisc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                 float x, float y, float z, float radius, int r, int g, int b, int a, int segs) {
        if (a <= 2) return;
        float pc = radius, ps = 0f;
        for (int i = 1; i <= segs; i++) {
            float ang = (float) (Math.PI * 2 * i / segs);
            float c = MathHelper.cos(ang) * radius, s = MathHelper.sin(ang) * radius;
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x + right.x * pc + up.x * ps, y + right.y * pc + up.y * ps, z + right.z * pc + up.z * ps).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c + up.x * s, y + right.y * c + up.y * s, z + right.z * c + up.z * s).color(r, g, b, 0);
            pc = c; ps = s;
        }
    }

    private static void diamond(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                float x, float y, float z, float s, int r, int g, int b, int a) {
        if (a <= 2) return;
        float[][] q = {{right.x * s, right.y * s, right.z * s}, {up.x * s, up.y * s, up.z * s},
                {-right.x * s, -right.y * s, -right.z * s}, {-up.x * s, -up.y * s, -up.z * s}};
        for (int i = 0; i < 4; i++) {
            float[] p0 = q[i], p1 = q[(i + 1) & 3];
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x + p0[0], y + p0[1], z + p0[2]).color(r, g, b, 0);
            buf.vertex(m, x + p1[0], y + p1[1], z + p1[2]).color(r, g, b, 0);
        }
    }

    /** Шестилучевой кристалл к камере; squash — сжатие по одной оси (кувыркание). */
    private static void crystal(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up, float x, float y, float z,
                                float s, float ang, float squash, int r, int g, int b, int a) {
        float w = s * 0.12f;
        for (int k = 0; k < 3; k++) {
            float t = ang + (float) (Math.PI * k / 3);
            float c = MathHelper.cos(t), sn = MathHelper.sin(t) * squash;
            float ax = right.x * c + up.x * sn, ay = right.y * c + up.y * sn, az = right.z * c + up.z * sn;
            float c2 = -MathHelper.sin(t), s2 = MathHelper.cos(t) * squash;
            float wx = (right.x * c2 + up.x * s2) * w, wy = (right.y * c2 + up.y * s2) * w, wz = (right.z * c2 + up.z * s2) * w;
            // луч: яркий центр, острые прозрачные концы
            buf.vertex(m, x + ax * s, y + ay * s, z + az * s).color(r, g, b, 0);
            buf.vertex(m, x + wx, y + wy, z + wz).color(r, g, b, a);
            buf.vertex(m, x - wx, y - wy, z - wz).color(r, g, b, a);
            buf.vertex(m, x - ax * s, y - ay * s, z - az * s).color(r, g, b, 0);
            buf.vertex(m, x - wx, y - wy, z - wz).color(r, g, b, a);
            buf.vertex(m, x + wx, y + wy, z + wz).color(r, g, b, a);
        }
    }

    private static void streak(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                               float halfW, int r, int g, int b, int a) {
        if (a <= 2) return;
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float sx = dy * -bz - dz * -by, sy = dz * -bx - dx * -bz, sz = dx * -by - dy * -bx;
        float l = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (l < 1e-7f) return;
        float k = halfW / l;
        sx *= k; sy *= k; sz *= k;
        buf.vertex(m, ax, ay, az).color(r, g, b, 0);
        buf.vertex(m, bx + sx, by + sy, bz + sz).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, bx - sx, by - sy, bz - sz).color(r, g, b, 0);
    }

    private static void beam(BufferBuilder buf, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                             float halfW, int r, int g, int b, int a) {
        if (a <= 2) return;
        float tx = bx - ax, ty = by - ay, tz = bz - az;
        float vx = -(ax + bx) * 0.5f, vy = -(ay + by) * 0.5f, vz = -(az + bz) * 0.5f;
        float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
        float l = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (l < 1e-7f) return;
        float k = halfW / l;
        sx *= k; sy *= k; sz *= k;
        buf.vertex(m, ax + sx, ay + sy, az + sz).color(r, g, b, 0);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, ax + sx, ay + sy, az + sz).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, bx + sx, by + sy, bz + sz).color(r, g, b, 0);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, ax - sx, ay - sy, az - sz).color(r, g, b, 0);
        buf.vertex(m, bx - sx, by - sy, bz - sz).color(r, g, b, 0);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx - sx, by - sy, bz - sz).color(r, g, b, 0);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
    }

    private static void softDiscFlat(BufferBuilder buf, Matrix4f m, float x, float y, float z, float radius, int r, int g, int b, int a) {
        if (a <= 2) return;
        int segs = 14;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x + MathHelper.cos(a0) * radius, y, z + MathHelper.sin(a0) * radius).color(r, g, b, 0);
            buf.vertex(m, x + MathHelper.cos(a1) * radius, y, z + MathHelper.sin(a1) * radius).color(r, g, b, 0);
        }
    }

    private static void ringFlat(BufferBuilder buf, Matrix4f m, float x, float y, float z, float radius, float halfW,
                                 int r, int g, int b, int a, int segs) {
        if (a <= 2) return;
        float ri = Math.max(0f, radius - halfW), ro = radius + halfW;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
            buf.vertex(m, x + c0 * ri, y, z + s0 * ri).color(r, g, b, 0);
            buf.vertex(m, x + c0 * radius, y, z + s0 * radius).color(r, g, b, a);
            buf.vertex(m, x + c1 * radius, y, z + s1 * radius).color(r, g, b, a);
            buf.vertex(m, x + c0 * ri, y, z + s0 * ri).color(r, g, b, 0);
            buf.vertex(m, x + c1 * radius, y, z + s1 * radius).color(r, g, b, a);
            buf.vertex(m, x + c1 * ri, y, z + s1 * ri).color(r, g, b, 0);
            buf.vertex(m, x + c0 * radius, y, z + s0 * radius).color(r, g, b, a);
            buf.vertex(m, x + c0 * ro, y, z + s0 * ro).color(r, g, b, 0);
            buf.vertex(m, x + c1 * ro, y, z + s1 * ro).color(r, g, b, 0);
            buf.vertex(m, x + c0 * radius, y, z + s0 * radius).color(r, g, b, a);
            buf.vertex(m, x + c1 * ro, y, z + s1 * ro).color(r, g, b, 0);
            buf.vertex(m, x + c1 * radius, y, z + s1 * radius).color(r, g, b, a);
        }
    }

    /** Эллипс на земле с мягким краем: f — ось вперёд, s — вбок. */
    private static void ellipseFlat(BufferBuilder buf, Matrix4f m, float x, float y, float z, float fx, float fz, float sx, float sz,
                                    float rf, float rs, int r, int g, int b, int a) {
        int segs = 12;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
            float x0 = x + fx * c0 * rf + sx * s0 * rs, z0 = z + fz * c0 * rf + sz * s0 * rs;
            float x1 = x + fx * c1 * rf + sx * s1 * rs, z1 = z + fz * c1 * rf + sz * s1 * rs;
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x0, y, z0).color(r, g, b, a / 4);
            buf.vertex(m, x1, y, z1).color(r, g, b, a / 4);
        }
    }

    // ================================================================ примитивы экрана

    private static void disc2(BufferBuilder buf, Matrix4f m, float x, float y, float radius, int r, int g, int b, int a, int segs) {
        if (a <= 2 || radius <= 0.05f) return;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            buf.vertex(m, x, y, 0f).color(r, g, b, a);
            buf.vertex(m, x + MathHelper.cos(a0) * radius, y + MathHelper.sin(a0) * radius, 0f).color(r, g, b, 0);
            buf.vertex(m, x + MathHelper.cos(a1) * radius, y + MathHelper.sin(a1) * radius, 0f).color(r, g, b, 0);
        }
    }

    private static void ring2(BufferBuilder buf, Matrix4f m, float x, float y, float radius, float halfW, int r, int g, int b, int a) {
        if (a <= 2 || radius <= 0.5f) return;
        int segs = Math.max(20, Math.min(64, Math.round(radius * 1.2f)));
        float ri = Math.max(0f, radius - halfW), ro = radius + halfW;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (Math.PI * 2 * i / segs), a1 = (float) (Math.PI * 2 * (i + 1) / segs);
            float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
            buf.vertex(m, x + c0 * ri, y + s0 * ri, 0f).color(r, g, b, 0);
            buf.vertex(m, x + c0 * radius, y + s0 * radius, 0f).color(r, g, b, a);
            buf.vertex(m, x + c1 * radius, y + s1 * radius, 0f).color(r, g, b, a);
            buf.vertex(m, x + c0 * ri, y + s0 * ri, 0f).color(r, g, b, 0);
            buf.vertex(m, x + c1 * radius, y + s1 * radius, 0f).color(r, g, b, a);
            buf.vertex(m, x + c1 * ri, y + s1 * ri, 0f).color(r, g, b, 0);
            buf.vertex(m, x + c0 * radius, y + s0 * radius, 0f).color(r, g, b, a);
            buf.vertex(m, x + c0 * ro, y + s0 * ro, 0f).color(r, g, b, 0);
            buf.vertex(m, x + c1 * ro, y + s1 * ro, 0f).color(r, g, b, 0);
            buf.vertex(m, x + c0 * radius, y + s0 * radius, 0f).color(r, g, b, a);
            buf.vertex(m, x + c1 * ro, y + s1 * ro, 0f).color(r, g, b, 0);
            buf.vertex(m, x + c1 * radius, y + s1 * radius, 0f).color(r, g, b, a);
        }
    }

    /** Мягкая линия на экране: яркая середина, прозрачные края. */
    private static void line2(BufferBuilder buf, Matrix4f m, float x1, float y1, float x2, float y2, float halfW, int r, int g, int b, int a) {
        if (a <= 2) return;
        float dx = x2 - x1, dy = y2 - y1, l = (float) Math.sqrt(dx * dx + dy * dy);
        if (l < 0.01f) return;
        float nx = -dy / l * halfW, ny = dx / l * halfW;
        buf.vertex(m, x1 + nx, y1 + ny, 0f).color(r, g, b, 0);
        buf.vertex(m, x1, y1, 0f).color(r, g, b, a);
        buf.vertex(m, x2, y2, 0f).color(r, g, b, a);
        buf.vertex(m, x1 + nx, y1 + ny, 0f).color(r, g, b, 0);
        buf.vertex(m, x2, y2, 0f).color(r, g, b, a);
        buf.vertex(m, x2 + nx, y2 + ny, 0f).color(r, g, b, 0);
        buf.vertex(m, x1, y1, 0f).color(r, g, b, a);
        buf.vertex(m, x1 - nx, y1 - ny, 0f).color(r, g, b, 0);
        buf.vertex(m, x2 - nx, y2 - ny, 0f).color(r, g, b, 0);
        buf.vertex(m, x1, y1, 0f).color(r, g, b, a);
        buf.vertex(m, x2 - nx, y2 - ny, 0f).color(r, g, b, 0);
        buf.vertex(m, x2, y2, 0f).color(r, g, b, a);
    }

    /** Линия, гаснущая к концам (луч блика). */
    private static void streak2(BufferBuilder buf, Matrix4f m, float x1, float y1, float x2, float y2, float halfW, int r, int g, int b, int a) {
        float mx = (x1 + x2) * 0.5f, my = (y1 + y2) * 0.5f;
        if (a <= 2) return;
        float dx = x2 - x1, dy = y2 - y1, l = (float) Math.sqrt(dx * dx + dy * dy);
        float nx = -dy / l * halfW, ny = dx / l * halfW;
        for (int side = -1; side <= 1; side += 2) {
            float ex = side < 0 ? x1 : x2, ey = side < 0 ? y1 : y2;
            buf.vertex(m, mx + nx, my + ny, 0f).color(r, g, b, 0);
            buf.vertex(m, mx, my, 0f).color(r, g, b, a);
            buf.vertex(m, ex, ey, 0f).color(r, g, b, 0);
            buf.vertex(m, mx - nx, my - ny, 0f).color(r, g, b, 0);
            buf.vertex(m, mx, my, 0f).color(r, g, b, a);
            buf.vertex(m, ex, ey, 0f).color(r, g, b, 0);
        }
    }

    private static void quad2(BufferBuilder buf, Matrix4f m, float x, float y, float w, float h, int r, int g, int b, int a) {
        buf.vertex(m, x, y, 0f).color(r, g, b, a);
        buf.vertex(m, x, y + h, 0f).color(r, g, b, a);
        buf.vertex(m, x + w, y + h, 0f).color(r, g, b, a);
        buf.vertex(m, x, y, 0f).color(r, g, b, a);
        buf.vertex(m, x + w, y + h, 0f).color(r, g, b, a);
        buf.vertex(m, x + w, y, 0f).color(r, g, b, a);
    }

    private static float smooth(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static void clearAll() {
        DROPS.clear();
        PUDDLES.clear();
        RIPPLES.clear();
        FOOTPRINTS.clear();
        SPLASHES.clear();
        BOLTS.clear();
        THUNDER.clear();
        SCREEN_FLAKES.clear();
        SCREEN_DROPS.clear();
        lastStepX = Double.NaN;
        lastStepZ = Double.NaN;
        puddleScanX = Integer.MIN_VALUE;
        wetness = 0f;
        nextBoltAt = -1f;
    }
}
