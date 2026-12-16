package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.render.BufferRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** Панорамы из JAR и простые цветовые режимы. Текстуры живут в контексте клиента, независимо от смены мира. */
final class PanoramaSky {
    private static final Logger LOG = LoggerFactory.getLogger("snowless-panorama");
    private static final String[] FILES = {"northern-lights.jpg", "black-hole.jpg", "snowy-overcast.jpg",
            "anime-day-cloudy.jpg", "realistic-day-storm.jpg", "realistic-day-cumulus.jpg"};
    private static final int MONO_STORM = 4;
    private static final int WEATHER_CLOUDS = 100;
    private static final int[] textures = new int[FILES.length];
    private static final Matrix4f view = new Matrix4f(), inverse = new Matrix4f();
    private static int program, vao, matrixLoc, horizonLoc, midLoc, topLoc, indexLoc, splitLoc;
    private static final double[] angles = new double[SnowlessConfig.SKY_MODE_NAMES.length];
    private static long lastFrame;
    private static final double FULL_TURN = 2.0 * Math.PI;

    private static final String FRAGMENT = """
            #version 150
            in vec2 vNdc;
            out vec4 fragColor;
            uniform sampler2D uMap;
            uniform mat4 uInvVP;
            uniform vec3 uHorizon, uMid, uTop;
            uniform float uSplit;
            uniform int uIndex;
            const int MIRROR = 3, MONO_STORM = 4, WEATHER_CLOUDS = 100;

            void main() {
                vec4 pos = uInvVP * vec4(vNdc, 1.0, 1.0);
                vec3 ray = normalize(pos.xyz / pos.w);
                if (uIndex < 0) {
                    vec3 sky = mix(uHorizon, uMid, smoothstep(0.0, uSplit, ray.y));
                    fragColor = vec4(mix(sky, uTop, smoothstep(uSplit, 1.0, ray.y)), 1.0);
                    return;
                }
                // Поворот сферы на 60 градусов поднимает диск NASA над горизонтом.
                if (uIndex == 1) ray.yz = mat2(0.5, 0.8660254, -0.8660254, 0.5) * ray.yz;
                float longitude = atan(ray.x, ray.z) * 0.15915494 + (uIndex == 0 ? 0.25 : 0.5);
                float latitude = 0.5 - asin(clamp(ray.y, -1.0, 1.0)) * 0.31830989;
                // Последние строки земных карт содержат светлый край исходной склейки.
                if (uIndex == MIRROR || uIndex == MONO_STORM) {
                    latitude = 2.0 * min(latitude, 1.0 - latitude) * (uIndex == MIRROR ? 0.985 : 0.91);
                } else if (uIndex != 1) {
                    latitude = min(latitude * 2.0, uIndex == 5 ? 0.998 : 0.965);
                }
                vec3 rgb = texture(uMap, vec2(longitude, latitude)).rgb;
                if (uIndex == WEATHER_CLOUDS) {
                    // Уже загруженная пасмурная панорама. Палитра меняется вместе с погодой.
                    float ridge = texture(uMap, vec2(longitude * 3.0, max(0.0, latitude * 2.45 - 1.42))).g;
                    float detail = (ridge - 0.53) * smoothstep(0.0, 0.22, ray.y) * (1.0 - smoothstep(0.51, 0.62, ray.y));
                    float cloud = smoothstep(0.26, 0.76, rgb.g + 0.74 * detail);
                    vec3 shade = mix(uMid, uTop, smoothstep(0.12, 0.88, ray.y));
                    vec3 overcast = shade * (0.48 + 1.00 * cloud);
                    fragColor = vec4(mix(uHorizon, overcast, smoothstep(0.0, 0.19, ray.y)), 1.0);
                    return;
                }
                fragColor = vec4(uIndex == MONO_STORM ? rgb.rrr : rgb, 1.0);
            }
            """;

    private PanoramaSky() {}

    static void load() {
        if (program != 0) return;
        try {
            program = CustomSkyRenderer.linkSky(FRAGMENT);
            if (program == 0) return;
            vao = GL30.glGenVertexArrays();
            matrixLoc = GL20.glGetUniformLocation(program, "uInvVP");
            horizonLoc = GL20.glGetUniformLocation(program, "uHorizon");
            midLoc = GL20.glGetUniformLocation(program, "uMid");
            topLoc = GL20.glGetUniformLocation(program, "uTop");
            splitLoc = GL20.glGetUniformLocation(program, "uSplit");
            indexLoc = GL20.glGetUniformLocation(program, "uIndex");
            int prev = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            GlStateManager._glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "uMap"), 0);
            GlStateManager._glUseProgram(prev);
            int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int row = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
            int skipX = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
            int skipY = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
            try {
                GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
                GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
                GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
                for (int i = 0; i < FILES.length; i++) {
                    try {
                        textures[i] = upload(i);
                    } catch (IOException | RuntimeException e) {
                        LOG.warn("Cannot load sky {}", FILES[i], e);
                    }
                }
            } finally {
                GlStateManager._bindTexture(binding);
                GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, row);
                GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, skipX);
                GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, skipY);
            }
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Panoramas unavailable", e);
            close();
        }
    }

    private static int upload(int index) throws IOException {
        String file = FILES[index];
        boolean fullSphere = index == SnowlessConfig.SKY_BLACK_HOLE - SnowlessConfig.SKY_AURORA;
        boolean mono = index == MONO_STORM;
        try (InputStream input = PanoramaSky.class.getResourceAsStream("/assets/snowless/sky/" + file);
             MemoryStack stack = MemoryStack.stackPush()) {
            if (input == null) throw new IOException("Missing " + file);
            byte[] jpeg = input.readAllBytes();
            ByteBuffer encoded = MemoryUtil.memAlloc(jpeg.length);
            ByteBuffer pixels = null;
            int id = 0;
            try {
                encoded.put(jpeg).flip();
                IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1);
                pixels = STBImage.stbi_load_from_memory(encoded, w, h, stack.mallocInt(1), mono ? 1 : 3);
                if (pixels == null) throw new IOException(STBImage.stbi_failure_reason());
                if (w.get(0) != 2048 || h.get(0) != 1024) throw new IOException("Unexpected sky size");
                // Нижняя полусфера нужна только для космоса. У двух панорам отражаем верхнюю.
                id = GL11.glGenTextures();
                GlStateManager._bindTexture(id);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, mono ? GL30.GL_R8 : GL11.GL_RGB8, w.get(0),
                        fullSphere ? h.get(0) : h.get(0) / 2, 0, mono ? GL11.GL_RED : GL11.GL_RGB,
                        GL11.GL_UNSIGNED_BYTE, pixels);
                if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) == 0)
                    throw new IOException("Texture allocation failed");
                return id;
            } catch (IOException | RuntimeException e) {
                if (id != 0) GlStateManager._deleteTexture(id);
                throw e;
            } finally {
                if (pixels != null) STBImage.stbi_image_free(pixels);
                MemoryUtil.memFree(encoded);
            }
        }
    }

    static boolean isReady(int mode) {
        int index = mode - SnowlessConfig.SKY_AURORA;
        return program != 0 && vao != 0 && (index < 0 || (index < textures.length && textures[index] != 0));
    }

    private static void color(int location, int rgb) {
        GL20.glUniform3f(location, ((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f);
    }

    private static double advance(int mode, int speed, long now) {
        // При 25% оборот занимает 12 минут. Пауза и смена скорости не сбрасывают угол.
        double dt = lastFrame == 0 ? 0 : Math.clamp((now - lastFrame) * 1e-9, 0.0, 0.1);
        lastFrame = now;
        angles[mode] = (angles[mode] + dt * speed * (FULL_TURN / 18000.0)) % FULL_TURN;
        return angles[mode];
    }

    static void draw(int mode, CustomSkyRenderer.Palette colors, int weather, float wind, int speed) {
        int index = mode - SnowlessConfig.SKY_AURORA;
        boolean clouds = mode == SnowlessConfig.SKY_WEATHER && weather != 0;
        if (clouds) {
            index = SnowlessConfig.SKY_TUNDRA - SnowlessConfig.SKY_AURORA;
            speed = Math.round(speed * (0.25f + wind * (weather == 3 ? 2.4f : 1.5f)));
        }
        if (clouds && textures[index] == 0) index = -1;
        double angle = mode == SnowlessConfig.SKY_CUSTOM ? 0.0 : advance(mode, speed, System.nanoTime());
        view.set(RenderSystem.getModelViewMatrix()).m30(0).m31(0).m32(0);
        if (index >= 0) view.rotateY((float) -angle);
        inverse.set(RenderSystem.getProjectionMatrix()).mul(view).invert();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            GlStateManager._glBindVertexArray(vao);
            GlStateManager._glUseProgram(program);
            if (index >= 0) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(textures[index]);
            }
            if (index < 0 || clouds) {
                color(horizonLoc, colors.bot());
                color(midLoc, colors.mid());
                color(topLoc, colors.top());
                GL20.glUniform1f(splitLoc, 0.42f + 0.055f * (float) Math.sin(angle * 12.0));
            }
            GL20.glUniformMatrix4fv(matrixLoc, false, inverse.get(stack.mallocFloat(16)));
            GL20.glUniform1i(indexLoc, clouds && index >= 0 ? WEATHER_CLOUDS : index);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            if (index >= 0) GlStateManager._bindTexture(0);
            GlStateManager._glUseProgram(0);
            GlStateManager._glBindVertexArray(0);
            BufferRenderer.resetCurrentVertexBuffer();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
        }
    }

    static void close() {
        for (int i = 0; i < textures.length; i++) {
            if (textures[i] != 0) GlStateManager._deleteTexture(textures[i]);
            textures[i] = 0;
        }
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (program != 0) GL20.glDeleteProgram(program);
        vao = program = 0;
        lastFrame = 0;
    }
}
