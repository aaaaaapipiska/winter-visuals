package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.ui.GlassUi;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.DimensionEffects;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

import java.util.Random;

public final class CustomSkyRenderer {
    private static final int STAR_COUNT = 240;
    private static final float[] STAR_X = new float[STAR_COUNT];
    private static final float[] STAR_Y = new float[STAR_COUNT];
    private static final float[] STAR_Z = new float[STAR_COUNT];
    private static final float[] STAR_SIZE = new float[STAR_COUNT];
    private static final float[] STAR_PHASE = new float[STAR_COUNT];

    static {
        Random rnd = new Random(20261129L);
        for (int i = 0; i < STAR_COUNT; i++) {
            float theta = rnd.nextFloat() * (float) (Math.PI * 2.0);
            float elev = 0.14f + rnd.nextFloat() * 0.84f;
            float horiz = (float) Math.sqrt(1.0f - elev * elev);
            STAR_X[i] = (float) Math.cos(theta) * horiz;
            STAR_Y[i] = elev;
            STAR_Z[i] = (float) Math.sin(theta) * horiz;
            STAR_SIZE[i] = 0.35f + rnd.nextFloat() * 0.55f;
            STAR_PHASE[i] = rnd.nextFloat() * 6.283f;
        }
    }

    /** Цвета купола (горизонт, середина, зенит) и яркость звёзд. Общие для купола, тумана и ванильного неба. */
    public record Palette(int bot, int mid, int top, float stars) {}

    private static final Palette DAY = new Palette(0xFFA4D8FF, 0xFF5EA8F0, 0xFF2B6BD6, 0.0f);
    private static final Palette NIGHT = new Palette(0xFF162238, 0xFF0C1426, 0xFF050814, 1.0f);
    private static final Palette SUNSET = new Palette(0xFFE8865A, 0xFF7B4A7E, 0xFF1E2248, 0.55f);
    private static final Palette RAIN = new Palette(0xFF47556B, 0xFF2D394E, 0xFF1A2232, 0.18f);
    private static final Palette SNOW = new Palette(0xFF8AA1BA, 0xFF5A718B, 0xFF2E3F57, 0.35f);

    private CustomSkyRenderer() {}

    /** Текущая палитра неба или null, если перекрас выключен или в этом измерении нет обычного неба. */
    public static Palette palette(float tickDelta) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.customSky) return null;
        ClientWorld world = MinecraftClient.getInstance().world;
        if (world == null) return null;
        if (world.getDimensionEffects().getSkyType() != DimensionEffects.SkyType.NORMAL) return null;

        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;
        Palette raw = switch (cfg.getSkyMode()) {
            case 1 -> {
                int base = cfg.skySolidColor & 0x00FFFFFF;
                yield new Palette(0xFF000000 | GlassUi.brighten(base, 0.18f), 0xFF000000 | base,
                        0xFF000000 | GlassUi.darken(base, 0.45f), 0.65f);
            }
            case 2 -> {
                float shift = 0.5f + 0.5f * (float) Math.sin(timeSec * 0.35f);
                int g1 = opaque(cfg.skyGradColor1), g2 = opaque(cfg.skyGradColor2), g3 = opaque(cfg.skyGradColor3);
                yield new Palette(GlassUi.lerpColor(g1, g2, shift * 0.35f), GlassUi.lerpColor(g2, g3, shift * 0.35f),
                        GlassUi.lerpColor(g3, g1, shift * 0.25f), 0.72f);
            }
            // Custom: горизонт — «свой цвет», середина и зенит — цвета градиента
            case 3 -> new Palette(opaque(cfg.skySolidColor), opaque(cfg.skyGradColor2), opaque(cfg.skyGradColor3), 0.75f);
            default -> weatherPalette(cfg, world, tickDelta);
        };
        return cfg.skyGlossy ? raw : flatten(raw);
    }

    private static Palette weatherPalette(SnowlessConfig cfg, ClientWorld world, float tickDelta) {
        int wMode = cfg.weatherEnabled ? cfg.getWeatherMode() : 0;
        if (wMode == 1) return RAIN;
        if (wMode == 2) return SNOW;
        if (wMode == 3) {
            float fl = WeatherRenderer.getLightningFlash();
            return new Palette(GlassUi.lerpColor(0xFF242B3B, 0xFF9EC5FF, fl * 0.55f),
                    GlassUi.lerpColor(0xFF151B28, 0xFF6B96D8, fl * 0.50f),
                    GlassUi.lerpColor(0xFF0B0E18, 0xFF3E5E96, fl * 0.45f), 0.12f);
        }

        Palette base;
        if (cfg.timeMode == 2 || cfg.stormMood) {
            base = NIGHT;
        } else if (cfg.timeMode == 3 || cfg.timeMode == 4) {
            base = SUNSET;
        } else if (cfg.timeMode == 1) {
            base = DAY;
        } else {
            // Серверное время: плавный цикл день → закат → ночь по углу солнца
            float angle = world.getSkyAngle(tickDelta) * (float) (Math.PI * 2.0);
            float day = MathHelper.clamp(MathHelper.cos(angle) * 2.0f + 0.5f, 0.0f, 1.0f);
            base = mix(NIGHT, DAY, day);
            base = mix(base, SUNSET, (1.0f - Math.abs(day * 2.0f - 1.0f)) * 0.65f);
        }
        float rain = world.getRainGradient(tickDelta);
        return rain > 0.01f ? mix(base, RAIN, rain * 0.75f) : base;
    }

    private static Palette mix(Palette a, Palette b, float t) {
        return new Palette(GlassUi.lerpColor(a.bot(), b.bot(), t), GlassUi.lerpColor(a.mid(), b.mid(), t),
                GlassUi.lerpColor(a.top(), b.top(), t), a.stars() + (b.stars() - a.stars()) * t);
    }

    // Матовое небо: мягкий плоский градиент, приглушённый контраст и звёзды
    private static Palette flatten(Palette p) {
        int avgR = (((p.bot() >> 16) & 0xFF) + ((p.mid() >> 16) & 0xFF) + ((p.top() >> 16) & 0xFF)) / 3;
        int avgG = (((p.bot() >> 8) & 0xFF) + ((p.mid() >> 8) & 0xFF) + ((p.top() >> 8) & 0xFF)) / 3;
        int avgB = ((p.bot() & 0xFF) + (p.mid() & 0xFF) + (p.top() & 0xFF)) / 3;
        int avg = 0xFF000000 | (avgR << 16) | (avgG << 8) | avgB;
        return new Palette(GlassUi.lerpColor(p.bot(), avg, 0.35f), GlassUi.lerpColor(p.mid(), avg, 0.35f),
                GlassUi.lerpColor(p.top(), avg, 0.35f), p.stars() * 0.7f);
    }

    private static int opaque(int argb) {
        return 0xFF000000 | (argb & 0x00FFFFFF);
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;
        Palette p = palette(context.tickCounter().getTickDelta(false));
        if (p == null) return;

        boolean glossy = SnowlessClient.CONFIG.skyGlossy;
        float viewDist = client.options.getClampedViewDistance() * 16.0f;
        float radius = Math.max(95.0f, viewDist * 2.2f);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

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

            int rings = 12;
            int sectors = 24;
            for (int r = 0; r < rings; r++) {
                float phi0 = (float) (-Math.PI * 0.5 + Math.PI * r / rings);
                float phi1 = (float) (-Math.PI * 0.5 + Math.PI * (r + 1) / rings);

                float y0 = (float) Math.sin(phi0);
                float y1 = (float) Math.sin(phi1);
                float rad0 = (float) Math.cos(phi0) * radius;
                float rad1 = (float) Math.cos(phi1) * radius;

                int col0 = sampleDome(y0, p, glossy);
                int col1 = sampleDome(y1, p, glossy);

                for (int s = 0; s < sectors; s++) {
                    float t0 = (float) (2.0 * Math.PI * s / sectors);
                    float t1 = (float) (2.0 * Math.PI * (s + 1) / sectors);

                    float x00 = (float) Math.cos(t0) * rad0, z00 = (float) Math.sin(t0) * rad0;
                    float x01 = (float) Math.cos(t1) * rad0, z01 = (float) Math.sin(t1) * rad0;
                    float x10 = (float) Math.cos(t0) * rad1, z10 = (float) Math.sin(t0) * rad1;
                    float x11 = (float) Math.cos(t1) * rad1, z11 = (float) Math.sin(t1) * rad1;

                    putVertex(buf, m, x00, y0 * radius, z00, col0);
                    putVertex(buf, m, x01, y0 * radius, z01, col0);
                    putVertex(buf, m, x11, y1 * radius, z11, col1);

                    putVertex(buf, m, x00, y0 * radius, z00, col0);
                    putVertex(buf, m, x11, y1 * radius, z11, col1);
                    putVertex(buf, m, x10, y1 * radius, z10, col1);
                }
            }

            if (p.stars() > 0.02f) {
                float starDist = radius * 0.94f;
                for (int i = 0; i < STAR_COUNT; i++) {
                    float nx = STAR_X[i], ny = STAR_Y[i], nz = STAR_Z[i];
                    float cx = nx * starDist, cy = ny * starDist, cz = nz * starDist;

                    float ux = -nz, uz = nx;
                    float uLen = (float) Math.sqrt(ux * ux + uz * uz);
                    if (uLen < 0.001f) continue;
                    ux /= uLen; uz /= uLen;

                    float vx = ny * uz, vy = nz * ux - nx * uz, vz = -ny * ux;
                    float twinkleAmp = glossy ? 0.45f : 0.22f;
                    float twinkle = (1.0f - twinkleAmp) + twinkleAmp * (float) Math.sin(timeSec * 2.2f + STAR_PHASE[i]);
                    float sz = STAR_SIZE[i] * (radius / 120.0f);
                    int starCol = (Math.round(235f * twinkle * p.stars()) << 24) | 0xE6F4FF;

                    putVertex(buf, m, cx - (ux + vx) * sz, cy - vy * sz, cz - (uz + vz) * sz, starCol);
                    putVertex(buf, m, cx + (ux - vx) * sz, cy - vy * sz, cz + (uz - vz) * sz, starCol);
                    putVertex(buf, m, cx + (ux + vx) * sz, cy + vy * sz, cz + (uz + vz) * sz, starCol);

                    putVertex(buf, m, cx - (ux + vx) * sz, cy - vy * sz, cz - (uz + vz) * sz, starCol);
                    putVertex(buf, m, cx + (ux + vx) * sz, cy + vy * sz, cz + (uz + vz) * sz, starCol);
                    putVertex(buf, m, cx - (ux - vx) * sz, cy + vy * sz, cz - (uz - vz) * sz, starCol);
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

    private static int sampleDome(float y, Palette p, boolean glossy) {
        int col;
        if (y <= 0.02f) col = p.bot();
        else if (y < 0.42f) col = GlassUi.lerpColor(p.bot(), p.mid(), (y - 0.02f) / 0.40f);
        else col = GlassUi.lerpColor(p.mid(), p.top(), Math.min(1.0f, (y - 0.42f) / 0.58f));

        if (glossy) {
            // Глянцевый блик: светлая полоса у горизонта, как от полированной поверхности
            float sheen = (float) Math.exp(-Math.abs(y - 0.10f) * 9.0f) * 0.28f;
            if (sheen > 0.01f) col = GlassUi.lerpColor(col, 0xFFFFFFFF, sheen);
        }
        return col;
    }

    private static void putVertex(BufferBuilder buf, Matrix4f m, float x, float y, float z, int argb) {
        buf.vertex(m, x, y, z).color((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF);
    }
}
