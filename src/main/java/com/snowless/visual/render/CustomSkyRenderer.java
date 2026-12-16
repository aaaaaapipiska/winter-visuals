package com.snowless.visual.render;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.ui.GlassUi;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.DimensionEffects;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CustomSkyRenderer {
    public record Palette(int bot, int mid, int top) {}

    private static final Palette DAY = new Palette(0xFFA4D8FF, 0xFF5EA8F0, 0xFF2B6BD6);
    private static final Palette NIGHT = new Palette(0xFF162238, 0xFF0C1426, 0xFF050814);
    private static final Palette SUNSET = new Palette(0xFFE8865A, 0xFF7B4A7E, 0xFF1E2248);
    private static final Palette RAIN = new Palette(0xFF47556B, 0xFF2D394E, 0xFF1A2232);
    private static final Palette SNOW = new Palette(0xFF8AA1BA, 0xFF5A718B, 0xFF2E3F57);

    private static final Palette AURORA = new Palette(0xFF657693, 0xFF53679A, 0xFF293F78);
    private static final Palette SPACE = new Palette(0xFF17131F, 0xFF13101D, 0xFF080712);
    private static final Palette TUNDRA = new Palette(0xFFD8E6F3, 0xFFA8BBD3, 0xFF8293AE);

    private CustomSkyRenderer() {}

    public static void preload() { PanoramaSky.load(); }
    public static void shutdown() { PanoramaSky.close(); }

    public static boolean isActive() {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.customSky || !PanoramaSky.isReady()) return false;
        ClientWorld world = MinecraftClient.getInstance().world;
        return world != null && world.getDimensionEffects().getSkyType() == DimensionEffects.SkyType.NORMAL;
    }

    public static boolean hasPanorama() {
        return isActive() && SnowlessClient.CONFIG.getSkyMode() >= SnowlessConfig.SKY_AURORA;
    }

    private static Palette basePanorama(int mode) {
        return switch (mode) {
            case SnowlessConfig.SKY_BLACK_HOLE -> SPACE;
            case SnowlessConfig.SKY_TUNDRA -> TUNDRA;
            default -> AURORA;
        };
    }

    public static Palette palette(float tickDelta) {
        if (!isActive()) return null;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        int mode = cfg.getSkyMode();
        Palette raw = switch (mode) {
            case 0 -> weatherPalette(cfg, MinecraftClient.getInstance().world, tickDelta);
            case 1 -> new Palette(cfg.skySolidColor, cfg.skySolidColor, cfg.skySolidColor);
            case 2 -> new Palette(cfg.skyGradColor1, cfg.skyGradColor2, cfg.skyGradColor3);
            case 3 -> new Palette(cfg.skySolidColor, cfg.skyGradColor2, cfg.skyGradColor3);
            default -> basePanorama(mode);
        };
        float light = cfg.getSkyBrightness();
        if (light == 1f) return raw;
        return new Palette(opaque(GlassUi.darken(raw.bot(), light)), opaque(GlassUi.darken(raw.mid(), light)),
                opaque(GlassUi.darken(raw.top(), light)));
    }

    private static Palette weatherPalette(SnowlessConfig cfg, ClientWorld world, float tickDelta) {
        int wMode = cfg.weatherEnabled ? cfg.getWeatherMode() : 0;
        if (wMode == 1) return RAIN;
        if (wMode == 2) return SNOW;
        if (wMode == 3) {
            float fl = WeatherRenderer.getLightningFlash();
            return new Palette(GlassUi.lerpColor(0xFF242B3B, 0xFF9EC5FF, fl * 0.55f),
                    GlassUi.lerpColor(0xFF151B28, 0xFF6B96D8, fl * 0.50f),
                    GlassUi.lerpColor(0xFF0B0E18, 0xFF3E5E96, fl * 0.45f));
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
                GlassUi.lerpColor(a.top(), b.top(), t));
    }

    private static int opaque(int argb) {
        return 0xFF000000 | (argb & 0x00FFFFFF);
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;
        Palette colors = palette(context.tickCounter().getTickDelta(false));
        if (colors == null) return;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        int mode = cfg.getSkyMode();
        PanoramaSky.draw(matrices.peek().getPositionMatrix(), mode, colors,
                cfg.getSkyBrightness(), client.isPaused() ? 0 : cfg.getSkyMotion());
    }

    private static final Logger LOG = LoggerFactory.getLogger("snowless-sky");

    private static final String SKY_VERT = """
            #version 150
            out vec2 vNdc;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)) * 2.0 - 1.0;
                vNdc = p;
                gl_Position = vec4(p, 1.0, 1.0);
            }
            """;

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

}
