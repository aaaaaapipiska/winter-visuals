package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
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
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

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

    private static final Palette AURORA = new Palette(0xFF657693, 0xFF53679A, 0xFF293F78, 0.6f);
    private static final Palette SPACE = new Palette(0xFF17131F, 0xFF13101D, 0xFF080712, 1f);
    private static final Palette TUNDRA = new Palette(0xFFD8E6F3, 0xFFA8BBD3, 0xFF8293AE, 0f);

    private CustomSkyRenderer() {}

    public static void preload() { PanoramaSky.load(); }
    public static void shutdown() { PanoramaSky.close(); }

    /** Текущая палитра неба или null, если перекрас выключен или в этом измерении нет обычного неба. */
    public static Palette palette(float tickDelta) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.customSky) return null;
        ClientWorld world = MinecraftClient.getInstance().world;
        if (world == null) return null;
        if (world.getDimensionEffects().getSkyType() != DimensionEffects.SkyType.NORMAL) return null;

        int mode = cfg.getSkyMode();
        Palette raw = switch (mode) {
            case SnowlessConfig.SKY_AURORA -> AURORA;
            case SnowlessConfig.SKY_BLACK_HOLE -> SPACE;
            case SnowlessConfig.SKY_TUNDRA -> TUNDRA;
            case 1 -> {
                int base = cfg.skySolidColor & 0x00FFFFFF;
                yield new Palette(0xFF000000 | GlassUi.brighten(base, 0.18f), 0xFF000000 | base,
                        0xFF000000 | GlassUi.darken(base, 0.45f), 0.65f);
            }
            case 2 -> {
                float shift = 0.5f + 0.5f * (float) Math.sin(com.snowless.visual.util.AnimTime.sec() * 0.35f);
                int g1 = opaque(cfg.skyGradColor1), g2 = opaque(cfg.skyGradColor2), g3 = opaque(cfg.skyGradColor3);
                yield new Palette(GlassUi.lerpColor(g1, g2, shift * 0.35f), GlassUi.lerpColor(g2, g3, shift * 0.35f),
                        GlassUi.lerpColor(g3, g1, shift * 0.25f), 0.72f);
            }
            // Custom: горизонт — «свой цвет», середина и зенит — цвета градиента
            case 3 -> new Palette(opaque(cfg.skySolidColor), opaque(cfg.skyGradColor2), opaque(cfg.skyGradColor3), 0.75f);
            default -> weatherPalette(cfg, world, tickDelta);
        };
        if (!cfg.skyGlossy && mode < SnowlessConfig.SKY_AURORA) raw = flatten(raw);
        float light = cfg.getSkyBrightness();
        if (light == 1f) return raw;
        return new Palette(opaque(GlassUi.darken(raw.bot(), light)), opaque(GlassUi.darken(raw.mid(), light)),
                opaque(GlassUi.darken(raw.top(), light)), raw.stars());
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
        float tickDelta = context.tickCounter().getTickDelta(false);
        Palette p = palette(tickDelta);
        if (p == null) return;
        int mode = SnowlessClient.CONFIG.getSkyMode();
        if (mode >= SnowlessConfig.SKY_AURORA) {
            if (PanoramaSky.draw(matrices.peek().getPositionMatrix(), mode, p.bot(), SnowlessClient.CONFIG.getSkyBrightness())) return;
        } else if (renderShaderSky(client, matrices.peek().getPositionMatrix(), p, tickDelta)) return;

        boolean glossy = SnowlessClient.CONFIG.skyGlossy;
        float viewDist = client.options.getClampedViewDistance() * 16.0f;
        float radius = Math.max(95.0f, viewDist * 2.2f);
        float timeSec = com.snowless.visual.util.AnimTime.sec();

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

    // ================================================================ небо шейдером

    private static final Logger LOG = LoggerFactory.getLogger("snowless-sky");
    private static final int NOISE_RES = 256;

    private static final String SKY_VERT = """
            #version 150
            uniform float uDepthZ;
            out vec2 vNdc;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)) * 2.0 - 1.0;
                vNdc = p;
                // Почти на дальней плоскости: проходит только там, где буфер глубины пуст — то есть по небу
                gl_Position = vec4(p, uDepthZ, 1.0);
            }
            """;

    /** Общее начало обоих проходов неба. */
    private static final String SKY_HEAD = """
            #version 150
            uniform mat4 uInvVP;
            uniform mat3 uSkyRot;
            uniform vec3 uBot;
            uniform vec3 uMid;
            uniform vec3 uTop;
            uniform vec3 uSun;
            uniform float uStars;
            uniform float uDay;
            uniform float uSunset;
            uniform float uCloud;
            uniform float uFlash;
            uniform float uTime;
            uniform float uGloss;
            uniform vec2 uScreen;
            uniform sampler2D uNoise;
            uniform sampler2D uLow;
            in vec2 vNdc;
            out vec4 fragColor;

            vec3 hash33(vec3 p) {
                p = fract(p * vec3(0.1031, 0.1030, 0.0973));
                p += dot(p, p.yxz + 33.33);
                return fract((p.xxy + p.yxx) * p.zyx);
            }
            vec3 viewDir() {
                vec4 wp = uInvVP * vec4(vNdc, 1.0, 1.0);
                return normalize(wp.xyz / wp.w);
            }
            """;

    /** Проход 1, треть разрешения: всё плавное — градиент, дымка, закат, ореол солнца, Млечный Путь, облака. */
    private static final String SKY_LOW = """
            void main() {
                vec3 d = viewDir();
                float y = d.y;
                float h = max(y, 0.0);

                // Градиент: у горизонта — толща воздуха, к зениту — глубокий цвет
                vec3 col = mix(uBot, uMid, smoothstep(0.0, 0.45, h));
                col = mix(col, uTop, smoothstep(0.30, 1.0, h));
                col = mix(col, uBot * 0.82, smoothstep(0.0, -0.25, y));

                // Закат тёплый со стороны солнца, напротив — холодная «тень Земли»
                vec2 sxz = uSun.xz;
                float sl = length(sxz);
                vec2 dxz = d.xz / max(length(d.xz), 1e-4);
                float az = sl > 1e-3 ? dot(dxz, sxz / sl) : 0.0;
                float clear = 1.0 - uCloud * 0.85;
                float low = (1.0 - h) * (1.0 - h) * (1.0 - h);
                float warm = uSunset * smoothstep(-0.4, 1.0, az) * low;
                col = mix(col, vec3(1.0, 0.52, 0.28) * (0.75 + 0.25 * uDay), warm * 0.55 * (1.0 - uCloud * 0.6));
                float shadow = uSunset * smoothstep(0.1, -1.0, az) * exp(-h * 7.0);
                col = mix(col, vec3(0.36, 0.30, 0.52), shadow * 0.32 * (1.0 - uCloud * 0.6));

                // Дымка у горизонта — светлая полоса воздуха, даёт ощущение дали
                col = mix(col, uBot * 1.18 + vec3(0.03), exp(-abs(y) * 11.0) * 0.38);

                // Млечный Путь: полоса в системе звёзд, неровная, с тёмными пылевыми прожилками
                float night = uStars * smoothstep(-0.02, 0.22, y) * (1.0 - uCloud * 0.85) * (1.0 - uDay) * (1.0 - uDay);
                if (night > 0.01) {
                    vec3 ds = uSkyRot * d;
                    vec3 nB = normalize(vec3(0.32, 0.52, 0.79));
                    vec3 t1 = normalize(cross(nB, vec3(0.0, 1.0, 0.0)));
                    vec3 t2 = cross(nB, t1);
                    float bd = dot(ds, nB);
                    float band = exp(-bd * bd * 22.0);
                    float u = atan(dot(ds, t2), dot(ds, t1)) * 0.477465; // 3 оборота текстуры на круг — шов совпадает
                    float n1 = textureLod(uNoise, vec2(u, bd * 4.0), 1.0).r;
                    float n2 = textureLod(uNoise, vec2(u * 2.0, bd * 9.0) + 0.37, 1.0).r;
                    float dust = smoothstep(0.42, 0.70, n2) * exp(-bd * bd * 160.0);
                    float mw = band * (0.35 + 0.65 * n1) * (1.0 - dust * 0.75);
                    col += vec3(0.62, 0.68, 0.92) * mw * 0.22 * night;
                }

                // Ореол солнца: широкое рассеяние в дымке и плотное свечение вокруг диска
                float sd = max(dot(d, uSun), 0.0);
                vec3 sunCol = mix(vec3(1.0, 0.94, 0.84), vec3(1.0, 0.56, 0.26), uSunset);
                float above = smoothstep(-0.12, 0.05, uSun.y);
                float s2 = sd * sd, s4 = s2 * s2, s8 = s4 * s4, s16 = s8 * s8, s64 = s16 * s16 * s16 * s16;
                float mie = s4 * s2 * 0.22 + s64 * 0.45;
                col += sunCol * mie * above * (0.35 + 0.65 * clear) * (0.5 + 0.5 * uDay + uSunset * 0.6);
                float md = max(-dot(d, uSun), 0.0);
                float m2 = md * md, m4 = m2 * m2, m16 = m4 * m4 * m4 * m4, m64 = m16 * m16 * m16 * m16;
                col += vec3(0.55, 0.62, 0.80) * m64 * m64 * 0.22 * smoothstep(-0.12, 0.05, -uSun.y) * clear;

                // Два слоя облаков на высоте: нижний крупный и высокий перистый — параллакс даёт объём
                float cov = clamp(0.40 + uCloud * 0.52, 0.0, 0.95);
                vec2 cuv = d.xz / (h + 0.10);
                float l1 = texture(uNoise, cuv * 0.045 + uTime * vec2(0.0035, 0.0016)).r;
                float l2 = texture(uNoise, cuv * 0.16 + uTime * vec2(-0.0024, 0.0052)).r;
                float horizonFade = smoothstep(0.0, 0.16, y);
                float c1 = smoothstep(1.0 - cov, 1.18 - cov * 0.55, l1 * 0.78 + l2 * 0.22) * horizonFade;
                float c2 = smoothstep(0.62, 0.86, l2) * (1.0 - cov * 0.6) * 0.35 * horizonFade;
                vec3 cloudLit = mix(uMid * 0.55 + uBot * 0.45, vec3(0.96, 0.97, 1.0), 0.62 * uDay * (1.0 - uCloud * 0.55));
                cloudLit = mix(cloudLit, vec3(1.0, 0.64, 0.46), uSunset * 0.45 * clear);
                cloudLit *= 0.72 + 0.28 * l2;
                cloudLit += sunCol * s4 * sd * 0.45 * above * (uDay + uSunset);
                col = mix(col, cloudLit, c2);
                float c1a = c1 * (0.55 + 0.4 * uCloud);
                col = mix(col, cloudLit * (0.86 + 0.14 * l1), c1a);

                if (uGloss > 0.5) col = mix(col, vec3(1.0), exp(-abs(y - 0.10) * 9.0) * 0.12);
                col += vec3(0.55, 0.66, 1.0) * uFlash * 0.45;
                // В альфе — насколько небо открыто: облака закрывают звёзды и диски светил
                fragColor = vec4(col, (1.0 - c1a) * (1.0 - c2 * 0.5));
            }
            """;

    /** Проход 2, полное разрешение: растянутый проход 1 плюс резкое — звёзды, диски солнца и луны. */
    private static final String SKY_COMP = """
            void main() {
                vec4 base = texture(uLow, gl_FragCoord.xy / uScreen);
                vec3 col = base.rgb;
                float open = base.a * (1.0 - uCloud * 0.85);
                vec3 d = viewDir();
                float y = d.y;

                // Звёзды: случайная точка в ячейке, разные яркость и цвет; вращаются вместе с небом
                float night = uStars * smoothstep(-0.02, 0.22, y) * open * (1.0 - 0.7 * uDay);
                if (night > 0.01) {
                    vec3 ds = uSkyRot * d;
                    vec3 sp = ds * 150.0;
                    vec3 cell = floor(sp);
                    vec3 rh = hash33(cell);
                    float bd = dot(ds, vec3(0.3317, 0.5390, 0.8189));
                    float thr = 0.965 - exp(-bd * bd * 22.0) * 0.05;
                    if (rh.x > thr) {
                        vec3 c = cell + 0.2 + 0.6 * hash33(cell + 7.1);
                        float dd = length(sp - c);
                        float mag = pow((rh.x - thr) / (1.0 - thr), 2.2);
                        float tw = 0.65 + 0.35 * sin(uTime * (1.3 + rh.z * 3.0) + rh.y * 40.0);
                        float s = smoothstep(0.32, 0.0, dd) * (0.25 + 1.6 * mag) * tw;
                        col += mix(vec3(1.0, 0.82, 0.66), vec3(0.72, 0.82, 1.0), rh.y) * s * night;
                    }
                }

                // Диск солнца с мягким краем и потемнением к краю
                float sd = dot(d, uSun);
                if (sd > 0.9990) {
                    vec3 sunCol = mix(vec3(1.0, 0.94, 0.84), vec3(1.0, 0.56, 0.26), uSunset);
                    float disc = smoothstep(0.99955, 0.99975, sd);
                    float limb = 0.75 + 0.25 * smoothstep(0.99955, 0.99995, sd);
                    col += sunCol * disc * limb * 2.2 * smoothstep(-0.12, 0.05, uSun.y) * open;
                }
                // Луна напротив солнца: пепельный диск с пятнами морей
                float md = -sd;
                if (md > 0.9990) {
                    float disc = smoothstep(0.99960, 0.99975, md);
                    vec3 ms = uSkyRot * d * 900.0;
                    float mare = smoothstep(0.55, 0.75, hash33(floor(ms * 0.35)).x) * 0.18;
                    vec3 mc = vec3(0.88, 0.91, 1.0) * (1.0 - mare);
                    col = mix(col, mc, disc * smoothstep(-0.12, 0.05, -uSun.y) * open);
                }

                // Дизеринг: без ступенек на плавном градиенте
                col += (hash33(vec3(gl_FragCoord.xy, fract(uTime) * 61.0)).x - 0.5) / 255.0;
                fragColor = vec4(col, 1.0);
            }
            """;

    private static boolean skyInit = false, skyFailed = false;
    private static int lowProgram, compProgram, skyVao, noiseTex, lowTex, lowFbo, lowW, lowH;

    /** Небо с глубиной шейдером. false — шейдер недоступен, рисуется старый купол. */
    private static boolean renderShaderSky(MinecraftClient mc, Matrix4f m, Palette p, float tickDelta) {
        if (skyFailed || mc.world == null) return false;
        if (!skyInit && !initSky()) return false;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        ClientWorld world = mc.world;
        net.minecraft.client.gl.Framebuffer main = mc.getFramebuffer();
        int w = main.textureWidth, h = main.textureHeight;
        if (w <= 0 || h <= 0) return false;
        try {
            int lw = Math.max(1, (w + 2) / 3), lh = Math.max(1, (h + 2) / 3);
            if (lw != lowW || lh != lowH) {
                lowW = lw; lowH = lh;
                GlStateManager._bindTexture(lowTex);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, lw, lh, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
                GlStateManager._bindTexture(0);
            }
            Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(m);
            view.m30(0f).m31(0f).m32(0f);
            Matrix4f invVP = new Matrix4f(RenderSystem.getProjectionMatrix()).mul(view).invert();

            float angle = world.getSkyAngle(tickDelta) * (float) (Math.PI * 2.0);
            float sx = -MathHelper.sin(angle), sy = MathHelper.cos(angle);
            float day = MathHelper.clamp(sy * 2.0f + 0.5f, 0f, 1f);
            float sunset = 1f - Math.abs(day * 2f - 1f);
            if (cfg.stormMood) { day = 0f; sunset = 0f; }
            int wMode = cfg.weatherEnabled ? cfg.getWeatherMode() : 0;
            float cloud = switch (wMode) {
                case 1 -> 0.85f;
                case 2 -> 0.70f;
                case 3 -> 1.0f;
                default -> world.getRainGradient(tickDelta) * 0.85f + world.getThunderGradient(tickDelta) * 0.15f;
            };
            float time = com.snowless.visual.util.AnimTime.sec();
            float c = MathHelper.cos(angle), s = MathHelper.sin(angle);

            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            GlStateManager._glBindVertexArray(skyVao);

            // Проход 1: треть разрешения, без глубины
            RenderSystem.disableDepthTest();
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, lowFbo);
            GlStateManager._viewport(0, 0, lw, lh);
            GlStateManager._glUseProgram(lowProgram);
            setUniforms(lowProgram, invVP, c, s, p, sx, sy, day, sunset, cloud, time, cfg.skyGlossy, lw, lh, 0.0f);
            GL20.glUniform1i(GL20.glGetUniformLocation(lowProgram, "uNoise"), 0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(noiseTex);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

            // Проход 2: полный кадр, только там, где ещё нет геометрии
            main.beginWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            GlStateManager._glUseProgram(compProgram);
            setUniforms(compProgram, invVP, c, s, p, sx, sy, day, sunset, cloud, time, cfg.skyGlossy, w, h, 0.99999f);
            GL20.glUniform1i(GL20.glGetUniformLocation(compProgram, "uLow"), 0);
            GlStateManager._bindTexture(lowTex);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            return true;
        } catch (Throwable t) {
            skyFailed = true;
            LOG.error("Shader sky disabled", t);
            return false;
        } finally {
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            GlStateManager._bindTexture(0);
            BufferRenderer.resetCurrentVertexBuffer();
            main.beginWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
        }
    }

    private static void setUniforms(int prog, Matrix4f invVP, float c, float s, Palette p, float sx, float sy, float day,
                                    float sunset, float cloud, float time, boolean glossy, int sw, int sh, float depthZ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer fb = stack.mallocFloat(16);
            GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(prog, "uInvVP"), false, invVP.get(fb));
            // Небо вращается вокруг оси z вместе с солнцем: обратный поворот переводит луч в систему звёзд
            FloatBuffer r9 = stack.mallocFloat(9);
            r9.put(c).put(-s).put(0f).put(s).put(c).put(0f).put(0f).put(0f).put(1f).flip();
            GL20.glUniformMatrix3fv(GL20.glGetUniformLocation(prog, "uSkyRot"), false, r9);
        }
        GL20.glUniform3f(GL20.glGetUniformLocation(prog, "uBot"), r(p.bot()), g(p.bot()), b(p.bot()));
        GL20.glUniform3f(GL20.glGetUniformLocation(prog, "uMid"), r(p.mid()), g(p.mid()), b(p.mid()));
        GL20.glUniform3f(GL20.glGetUniformLocation(prog, "uTop"), r(p.top()), g(p.top()), b(p.top()));
        GL20.glUniform3f(GL20.glGetUniformLocation(prog, "uSun"), sx, sy, 0f);
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uStars"), p.stars());
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uDay"), day);
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uSunset"), sunset);
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uCloud"), cloud);
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uFlash"), WeatherRenderer.getLightningFlash());
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uTime"), time);
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uGloss"), glossy ? 1f : 0f);
        GL20.glUniform2f(GL20.glGetUniformLocation(prog, "uScreen"), sw, sh);
        GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uDepthZ"), depthZ);
    }

    private static float r(int c) { return ((c >> 16) & 0xFF) / 255f; }
    private static float g(int c) { return ((c >> 8) & 0xFF) / 255f; }
    private static float b(int c) { return (c & 0xFF) / 255f; }

    private static boolean initSky() {
        skyInit = true;
        try {
            lowProgram = linkSky(SKY_HEAD + SKY_LOW);
            compProgram = linkSky(SKY_HEAD + SKY_COMP);
            if (lowProgram == 0 || compProgram == 0) { skyFailed = true; return false; }
            skyVao = GL30.glGenVertexArrays();

            noiseTex = GL11.glGenTextures();
            GlStateManager._bindTexture(noiseTex);
            ByteBuffer buf = MemoryUtil.memAlloc(NOISE_RES * NOISE_RES);
            try {
                fillNoise(buf);
                GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 1);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, NOISE_RES, NOISE_RES, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, buf);
                GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
            } finally {
                MemoryUtil.memFree(buf);
            }
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);

            lowTex = GL11.glGenTextures();
            GlStateManager._bindTexture(lowTex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, 4, 4, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            lowW = 4; lowH = 4;
            lowFbo = GL30.glGenFramebuffers();
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, lowFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, lowTex, 0);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            MinecraftClient.getInstance().getFramebuffer().beginWrite(true);
            GlStateManager._bindTexture(0);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                LOG.error("Sky framebuffer incomplete: {}", status);
                skyFailed = true;
                return false;
            }
            return true;
        } catch (Throwable t) {
            LOG.error("Shader sky init failed", t);
            skyFailed = true;
            return false;
        }
    }

    static int linkSky(String frag) {
        int vs = compileSky(GL20.GL_VERTEX_SHADER, SKY_VERT), fs = compileSky(GL20.GL_FRAGMENT_SHADER, frag);
        if (vs == 0 || fs == 0) {
            if (vs != 0) GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
            return 0;
        }
        int prog = GL20.glCreateProgram();
        GL20.glAttachShader(prog, vs);
        GL20.glAttachShader(prog, fs);
        GL20.glLinkProgram(prog);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) {
            LOG.error("Sky link failed: {}", GL20.glGetProgramInfoLog(prog));
            GL20.glDeleteProgram(prog);
            return 0;
        }
        return prog;
    }

    private static int compileSky(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == 0) {
            LOG.error("Sky shader compile failed: {}", GL20.glGetShaderInfoLog(id));
            GL20.glDeleteShader(id);
            return 0;
        }
        return id;
    }

    /** Бесшовный fbm-шум 256²: 5 октав периодического value noise. Для облаков и Млечного Пути. */
    static void fillNoise(ByteBuffer out) {
        Random rnd = new Random(7_340_211L);
        int[] periods = {8, 16, 32, 64, 128};
        float[][] lattices = new float[periods.length][];
        for (int o = 0; o < periods.length; o++) {
            int pr = periods[o];
            float[] l = new float[pr * pr];
            for (int i = 0; i < l.length; i++) l[i] = rnd.nextFloat();
            lattices[o] = l;
        }
        float[] tmp = new float[NOISE_RES * NOISE_RES];
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int y = 0; y < NOISE_RES; y++) {
            for (int x = 0; x < NOISE_RES; x++) {
                float v = 0f, amp = 1f;
                for (int o = 0; o < periods.length; o++) {
                    int pr = periods[o];
                    float fx = x * pr / (float) NOISE_RES, fy = y * pr / (float) NOISE_RES;
                    int x0 = (int) fx, y0 = (int) fy;
                    float tx = fx - x0, ty = fy - y0;
                    tx = tx * tx * (3f - 2f * tx);
                    ty = ty * ty * (3f - 2f * ty);
                    float[] l = lattices[o];
                    int x1 = (x0 + 1) % pr, y1 = (y0 + 1) % pr;
                    float a = l[y0 * pr + x0], b = l[y0 * pr + x1], c = l[y1 * pr + x0], d = l[y1 * pr + x1];
                    v += amp * ((a + (b - a) * tx) * (1f - ty) + (c + (d - c) * tx) * ty);
                    amp *= 0.5f;
                }
                tmp[y * NOISE_RES + x] = v;
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
        }
        float span = Math.max(1e-6f, max - min);
        for (float v : tmp) out.put((byte) Math.round((v - min) / span * 255f));
        out.flip();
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
