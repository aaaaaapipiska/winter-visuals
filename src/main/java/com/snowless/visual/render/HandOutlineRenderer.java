package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.slf4j.LoggerFactory;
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
            uniform vec4 uColor, uEnd;
            uniform float uWidth, uPhase;
            in vec2 vUv;
            out vec4 fragColor;

            void main() {
                if (texture(uDepthTex,vUv).r < 0.99985) discard;
                const vec2 dirs[8] = vec2[8](
                    vec2(1,0), vec2(-1,0), vec2(0,1), vec2(0,-1),
                    vec2(0.707,0.707), vec2(-0.707,0.707), vec2(0.707,-0.707), vec2(-0.707,-0.707)
                );
                float coverage = 0.0;
                for (int i=0; i<8; i++) {
                    vec2 uv = vUv + dirs[i]*uTexel*(uWidth+0.45);
                    coverage += 1.0-step(0.99985,texture(uDepthTex,uv).r);
                }
                if (coverage == 0.0) discard;
                vec2 p = gl_FragCoord.xy*uTexel.y;
                float gradient = 0.5+0.5*sin(15.0*p.x+10.0*p.y+uPhase);
                vec4 ink = mix(uColor,uEnd,gradient);
                fragColor = vec4(ink.rgb,ink.a*smoothstep(0.0,1.65,coverage));
            }
            """;

    private static int programId = 0;
    private static int emptyVao = 0;
    private static int depthCopy, copyWidth, copyHeight;
    private static int uEndLoc, uPhaseLoc;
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

        try {
            if (programId == 0) init();
            // The main depth attachment is still attached for drawing. Sample a separate snapshot.
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            if (depthCopy == 0) {
                depthCopy = GL11.glGenTextures();
                GlStateManager._bindTexture(depthCopy);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            } else GlStateManager._bindTexture(depthCopy);
            if (w != copyWidth || h != copyHeight) {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, w, h, 0,
                        GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, 0L);
                copyWidth = w;
                copyHeight = h;
            }
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();

            GlStateManager._glUseProgram(programId);
            GL20.glUniform1i(uDepthLoc, 0);
            GL20.glUniform2f(uTexelLoc, 1.0f / w, 1.0f / h);
            color(uColorLoc, cfg.handGradient ? cfg.handGradientStart : cfg.handOutlineColor);
            color(uEndLoc, cfg.handGradient ? cfg.handGradientEnd : cfg.handOutlineColor);
            GL20.glUniform1f(uPhaseLoc, HandMaterialRenderer.seconds() * cfg.getHandGradientSpeed() * 0.065f);
            GL20.glUniform1f(uWidthLoc, cfg.getHandOutlineWidth());

            GlStateManager._glBindVertexArray(emptyVao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            LoggerFactory.getLogger("snowless-hands").warn("Hand outline unavailable", error);
        } finally {
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            GlStateManager._bindTexture(0);
            net.minecraft.client.render.BufferRenderer.resetCurrentVertexBuffer();

            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void color(int location, int argb) {
        GL20.glUniform4f(location, (argb >> 16 & 255)/255f, (argb >> 8 & 255)/255f,
                (argb & 255)/255f, (argb >>> 24)/255f);
    }

    private static void init() {
        programId = link(VERT_SRC, FRAG_SRC);
        uDepthLoc = GL20.glGetUniformLocation(programId, "uDepthTex");
        uTexelLoc = GL20.glGetUniformLocation(programId, "uTexel");
        uColorLoc = GL20.glGetUniformLocation(programId, "uColor");
        uEndLoc = GL20.glGetUniformLocation(programId, "uEnd");
        uPhaseLoc = GL20.glGetUniformLocation(programId, "uPhase");
        uWidthLoc = GL20.glGetUniformLocation(programId, "uWidth");
        emptyVao = GL30.glGenVertexArrays();
    }

    static int link(String vertex, String fragment) {
        int vs = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        int fs = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int program = GL20.glCreateProgram();
        try {
            compile(vs, vertex);
            compile(fs, fragment);
            GL20.glAttachShader(program, vs);
            GL20.glAttachShader(program, fs);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0)
                throw new IllegalStateException(GL20.glGetProgramInfoLog(program));
            return program;
        } catch (RuntimeException error) {
            GL20.glDeleteProgram(program);
            throw error;
        } finally {
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
        }
    }

    private static void compile(int id, String src) {
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == 0)
            throw new IllegalStateException(GL20.glGetShaderInfoLog(id));
    }

    public static void shutdown() {
        if (depthCopy != 0) GlStateManager._deleteTexture(depthCopy);
        if (emptyVao != 0) GL30.glDeleteVertexArrays(emptyVao);
        if (programId != 0) GL20.glDeleteProgram(programId);
        depthCopy = emptyVao = programId = copyWidth = copyHeight = 0;
        HandMaterialRenderer.shutdown();
    }
}
