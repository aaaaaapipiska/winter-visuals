package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

public final class HandOutlineRenderer {
    private static final String VERT_SRC = """
            #version 150
            out vec2 vUv;
            void main() {
                vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0, (gl_VertexID == 2) ? 3.0 : -1.0);
                vUv = pos * 0.5 + 0.5;
                gl_Position = vec4(pos, 0.0, 1.0);
            }
            """;

    private static final String FRAG_SRC = """
            #version 150
            uniform sampler2D uDepthTex;
            uniform vec2 uTexel;
            uniform vec4 uColor;
            uniform float uWidth;

            in vec2 vUv;
            out vec4 fragColor;

            float isHand(vec2 uv) {
                float d = texture(uDepthTex, clamp(uv, vec2(0.0), vec2(1.0))).r;
                return step(d, 0.99985);
            }

            void main() {
                float center = isHand(vUv);
                if (center > 0.5) discard;

                float edge = 0.0;
                float glow = 0.0;

                // 8 направлений для чёткого контура
                vec2 dirs[8] = vec2[8](
                    vec2(1.0, 0.0), vec2(-1.0, 0.0), vec2(0.0, 1.0), vec2(0.0, -1.0),
                    vec2(0.707, 0.707), vec2(-0.707, 0.707), vec2(0.707, -0.707), vec2(-0.707, -0.707)
                );

                for (int i = 0; i < 8; i++) {
                    edge = max(edge, isHand(vUv + dirs[i] * uTexel * uWidth));
                    glow += isHand(vUv + dirs[i] * uTexel * (uWidth * 2.1));
                    glow += isHand(vUv + dirs[i] * uTexel * (uWidth * 3.4)) * 0.55;
                }

                float halo = clamp(glow / 9.5, 0.0, 1.0);
                float alpha = max(edge * 0.95, halo * 0.55) * uColor.a;
                if (alpha <= 0.01) discard;

                // Яркое белое ядро на самом крае + цветной неон наружу
                vec3 col = mix(uColor.rgb, vec3(1.0), edge * 0.42);
                fragColor = vec4(col, alpha);
            }
            """;

    private static int programId = 0;
    private static int emptyVao = 0;
    private static boolean initialized = false;
    private static boolean failed = false;

    private static int uDepthLoc = -1;
    private static int uTexelLoc = -1;
    private static int uColorLoc = -1;
    private static int uWidthLoc = -1;

    private HandOutlineRenderer() {}

    public static void renderOutline() {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.handOutline || failed) return;
        if (InspectCamera.isRendering()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || !mc.options.getPerspective().isFirstPerson()) return;
        Framebuffer fb = mc.getFramebuffer();
        if (fb == null) return;

        int depthTex = fb.getDepthAttachment();
        int w = fb.textureWidth;
        int h = fb.textureHeight;
        if (depthTex <= 0 || w <= 0 || h <= 0) return;

        if (!initialized && !init()) return;

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        int argb = cfg.handOutlineColor;
        float r = ((argb >>> 16) & 0xFF) / 255.0f;
        float g = ((argb >>> 8) & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;
        float a = Math.max(0.15f, ((argb >>> 24) & 0xFF) / 255.0f);

        try {
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();

            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTex);
            GL20.glUseProgram(programId);
            GL20.glUniform1i(uDepthLoc, 0);
            GL20.glUniform2f(uTexelLoc, 1.0f / w, 1.0f / h);
            GL20.glUniform4f(uColorLoc, r, g, b, a);
            GL20.glUniform1f(uWidthLoc, cfg.getHandOutlineWidth());

            GL30.glBindVertexArray(emptyVao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } catch (Throwable t) {
            failed = true;
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL20.glUseProgram(prevProgram);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2D);
            GL13.glActiveTexture(prevActiveTex);

            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static boolean init() {
        initialized = true;
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, VERT_SRC);
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FRAG_SRC);
            if (vs == 0 || fs == 0) {
                failed = true;
                return false;
            }
            programId = GL20.glCreateProgram();
            GL20.glAttachShader(programId, vs);
            GL20.glAttachShader(programId, fs);
            GL20.glLinkProgram(programId);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);

            if (GL20.glGetProgrami(programId, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                GL20.glDeleteProgram(programId);
                programId = 0;
                failed = true;
                return false;
            }

            uDepthLoc = GL20.glGetUniformLocation(programId, "uDepthTex");
            uTexelLoc = GL20.glGetUniformLocation(programId, "uTexel");
            uColorLoc = GL20.glGetUniformLocation(programId, "uColor");
            uWidthLoc = GL20.glGetUniformLocation(programId, "uWidth");
            emptyVao = GL30.glGenVertexArrays();
            return true;
        } catch (Throwable t) {
            failed = true;
            return false;
        }
    }

    private static int compileShader(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            GL20.glDeleteShader(id);
            return 0;
        }
        return id;
    }
}