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

/** Статичные панорамы из JAR. Текстуры живут в контексте клиента, независимо от смены мира. */
final class PanoramaSky {
    private static final Logger LOG = LoggerFactory.getLogger("snowless-panorama");
    private static final String[] FILES = {"northern-lights.jpg", "black-hole.jpg", "snowy-overcast.jpg"};
    private static final int[] textures = new int[FILES.length];
    private static final Matrix4f view = new Matrix4f(), inverse = new Matrix4f();
    private static int program, vao, matrixLoc, horizonLoc, lightLoc, indexLoc;

    private static final String FRAGMENT = """
            #version 150
            in vec2 vNdc;
            out vec4 fragColor;
            uniform sampler2D uMap;
            uniform mat4 uInvVP;
            uniform vec3 uHorizon;
            uniform float uLight;
            uniform int uIndex;

            void main() {
                vec4 pos = uInvVP * vec4(vNdc, 1.0, 1.0);
                vec3 ray = normalize(pos.xyz / pos.w);
                float height = ray.y;
                // Поворот сферы на 60 градусов поднимает диск NASA над горизонтом.
                if (uIndex == 1) ray.yz = mat2(0.5, 0.8660254, -0.8660254, 0.5) * ray.yz;
                float longitude = atan(ray.x, ray.z) * 0.15915494 + (uIndex == 0 ? 0.25 : 0.5);
                float latitude = 0.5 - asin(clamp(ray.y, -1.0, 1.0)) * 0.31830989;
                if (uIndex != 1) latitude *= 2.0;
                vec3 rgb = texture(uMap, vec2(longitude, latitude)).rgb;
                if (uIndex == 0) rgb *= vec3(0.66, 0.79, 0.93);
                if (uIndex == 1) rgb *= 1.32;
                if (uIndex == 2) rgb *= vec3(0.98, 1.10, 1.22);
                float band = uIndex == 2 ? 0.40 : 0.13;
                fragColor = vec4(mix(uHorizon, rgb * uLight, smoothstep(0.0, band, height)), 1.0);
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
            lightLoc = GL20.glGetUniformLocation(program, "uLight");
            indexLoc = GL20.glGetUniformLocation(program, "uIndex");
            int prev = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            GlStateManager._glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "uMap"), 0);
            GL20.glUniform1f(GL20.glGetUniformLocation(program, "uDepthZ"), 0.99999f);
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
                        textures[i] = upload(FILES[i], i == SnowlessConfig.SKY_BLACK_HOLE - SnowlessConfig.SKY_AURORA);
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

    private static int upload(String file, boolean fullSphere) throws IOException {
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
                pixels = STBImage.stbi_load_from_memory(encoded, w, h, stack.mallocInt(1), 3);
                if (pixels == null) throw new IOException(STBImage.stbi_failure_reason());
                if (w.get(0) != 2048 || h.get(0) != 1024) throw new IOException("Unexpected sky size");
                // Обе земные карты содержат однотонную нижнюю половину. Её на GPU не отправляем.
                id = GL11.glGenTextures();
                GlStateManager._bindTexture(id);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB8, w.get(0), fullSphere ? h.get(0) : h.get(0) / 2,
                        0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, pixels);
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

    static boolean draw(Matrix4f matrix, int mode, int horizon, float light) {
        int index = mode - SnowlessConfig.SKY_AURORA;
        if (index < 0 || index >= textures.length || textures[index] == 0) return false;
        view.set(RenderSystem.getModelViewMatrix()).mul(matrix).m30(0).m31(0).m32(0);
        inverse.set(RenderSystem.getProjectionMatrix()).mul(view).invert();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            GlStateManager._glBindVertexArray(vao);
            GlStateManager._glUseProgram(program);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(textures[index]);
            GL20.glUniformMatrix4fv(matrixLoc, false, inverse.get(stack.mallocFloat(16)));
            GL20.glUniform1i(indexLoc, index);
            GL20.glUniform1f(lightLoc, light);
            GL20.glUniform3f(horizonLoc, ((horizon >> 16) & 255) / 255f,
                    ((horizon >> 8) & 255) / 255f, (horizon & 255) / 255f);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            return true;
        } finally {
            GlStateManager._bindTexture(0);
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
    }
}
