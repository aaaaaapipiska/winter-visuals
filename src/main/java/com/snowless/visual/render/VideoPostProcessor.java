package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

public final class VideoPostProcessor {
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
            uniform sampler2D uTex;
            uniform float uSaturation;
            uniform float uContrast;
            uniform float uBrightness;
            uniform float uTemperature;
            uniform int uPreset;
            uniform int uVignette;
            uniform vec2 uTurn;
            uniform int uGrade;

            in vec2 vUv;
            out vec4 fragColor;

            void main() {
                vec4 src = texture(uTex, vUv);
                vec3 c = src.rgb;
                if (dot(uTurn,uTurn) > 0.0) {
                    // Symmetric taps keep the image centred. Preserve the reticle area.
                    vec2 offset = uTurn * smoothstep(0.10, 0.55, length(vUv - 0.5));
                    c = (c * 4.0 + 2.0 * (texture(uTex,vUv + offset).rgb
                            + texture(uTex,vUv - offset).rgb) + texture(uTex,vUv + 2.0*offset).rgb
                            + texture(uTex,vUv - 2.0*offset).rgb) * 0.1;
                }

                if (uGrade == 0) {
                    fragColor = vec4(c,src.a);
                    return;
                }
                // Встроенные цветовые шейдер-пресеты
                if (uPreset == 1) {
                    // Яркий PvP: сочный микроконтраст + чистый свет
                    c = pow(max(c, vec3(0.0)), vec3(0.95));
                    c *= vec3(1.03, 1.02, 1.04);
                } else if (uPreset == 2) {
                    // Тёплый закат
                    c *= vec3(1.12, 0.99, 0.88);
                    c += vec3(0.03, 0.01, -0.01);
                } else if (uPreset == 3) {
                    // Холодный лёд
                    c *= vec3(0.91, 1.01, 1.13);
                    c += vec3(-0.01, 0.01, 0.03);
                } else if (uPreset == 4) {
                    // Кино (teal & orange + мягкая S-кривая)
                    vec3 s = c * c * (3.0 - 2.0 * c);
                    c = mix(c, s, 0.35);
                    float lum0 = dot(c, vec3(0.2126, 0.7152, 0.0722));
                    vec3 shadows = vec3(0.92, 1.02, 1.10);
                    vec3 highs = vec3(1.08, 1.01, 0.94);
                    c *= mix(shadows, highs, clamp(lum0, 0.0, 1.0));
                }

                // Насыщенность + умный vibrance (поднимает цвета сочно, не выжигая белое)
                float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
                float maxC = max(c.r, max(c.g, c.b));
                float minC = min(c.r, min(c.g, c.b));
                float curSat = maxC - minC;
                float effSat = uSaturation > 1.0
                        ? mix(uSaturation, 1.0 + (uSaturation - 1.0) * 0.76, curSat)
                        : uSaturation;
                c = mix(vec3(luma), c, effSat);

                // Контраст и яркость
                c = (c - 0.5) * uContrast + 0.5;
                c *= uBrightness*vec3(1.+.24*uTemperature,1.,1.-.24*uTemperature);

                // Мягкая виньетка по краям экрана
                if (uVignette == 1) {
                    vec2 d = vUv - 0.5;
                    float vig = 1.0 - smoothstep(0.30, 0.82, length(d));
                    c *= mix(0.70, 1.0, vig);
                }

                fragColor = vec4(clamp(c, 0.0, 1.0), src.a);
            }
            """;

    private static int programId = 0;
    private static int emptyVao = 0;
    private static int copyTex = 0;
    private static int copyW = 0;
    private static int copyH = 0;
    private static boolean initialized = false;
    private static boolean failed = false;

    private static int uTexLoc = -1;
    private static int uSatLoc = -1;
    private static int uConLoc = -1;
    private static int tempLoc;
    private static int uBriLoc = -1;
    private static int uPreLoc = -1;
    private static int uVigLoc = -1, uTurnLoc = -1, uGradeLoc = -1;

    private VideoPostProcessor() {}

    public static void applyWorldColorGrade() {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null || failed) return;

        float sat = cfg.getVideoSaturation();
        float con = cfg.getVideoContrast();
        float bri = cfg.getVideoBrightness()*(float)Math.pow(2,cfg.exposure);
        int preset = cfg.getVideoShaderPreset();
        boolean vig = cfg.videoVignette;

        // 0% нагрузки на GPU, когда всё на стандарте
        boolean neutral = Math.abs(cfg.temperature)<.001f && Math.abs(sat - 1.0f) < 0.01f
                && Math.abs(con - 1.0f) < 0.01f
                && Math.abs(bri - 1.0f) < 0.01f
                && preset == 0
                && !vig;
        if (neutral && FirstPersonMotion.blurX == 0 && FirstPersonMotion.blurY == 0) {
            return;
        }

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getFramebuffer() == null) return;
        Framebuffer fb = mc.getFramebuffer();
        int w = fb.textureWidth;
        int h = fb.textureHeight;
        if (w <= 0 || h <= 0 || fb.getColorAttachment()<=0 || !WorldTarget.active(fb)) return;

        if (!initialized && !init()) return;

        int readFbo=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST), blend=GL11.glIsEnabled(GL11.GL_BLEND);
        boolean cull=GL11.glIsEnabled(GL11.GL_CULL_FACE), mask=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,fb.fbo);

            GL11.glBindTexture(GL11.GL_TEXTURE_2D, copyTex);
            if (w != copyW || h != copyH) {
                copyW = w;
                copyH = h;
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            }
            // Копируем кадр мира в отдельную текстуру (без feedback-loop на драйверах NVIDIA)
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);

            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();

            GL20.glUseProgram(programId);
            GL20.glUniform1i(uTexLoc, 0);
            GL20.glUniform1i(uGradeLoc,neutral ? 0 : 1);
            GL20.glUniform1f(uSatLoc, sat);
            GL20.glUniform1f(uConLoc, con);
            GL20.glUniform1f(uBriLoc, bri);
            GL20.glUniform1f(tempLoc,cfg.temperature);
            GL20.glUniform1i(uPreLoc, preset);
            GL20.glUniform1i(uVigLoc, vig ? 1 : 0);
            GL20.glUniform2f(uTurnLoc, FirstPersonMotion.blurX * h / w, FirstPersonMotion.blurY);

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

            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,readFbo);
            RenderSystem.depthMask(mask);
            if (depth) RenderSystem.enableDepthTest();
            if (cull) RenderSystem.enableCull();
            if (blend) RenderSystem.enableBlend();
        }
    }

    public static void shutdown() {
        if (programId != 0) GL20.glDeleteProgram(programId);
        if (emptyVao != 0) GL30.glDeleteVertexArrays(emptyVao);
        if (copyTex != 0) GL11.glDeleteTextures(copyTex);
        programId = emptyVao = copyTex = copyW = copyH = 0;
        initialized = false;
    }

    private static boolean init() {
        initialized = true;
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, VERT_SRC);
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FRAG_SRC);
            if (vs == 0 || fs == 0) {
                if (vs != 0) GL20.glDeleteShader(vs);
                if (fs != 0) GL20.glDeleteShader(fs);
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

            uTexLoc = GL20.glGetUniformLocation(programId, "uTex");
            uSatLoc = GL20.glGetUniformLocation(programId, "uSaturation");
            uConLoc = GL20.glGetUniformLocation(programId, "uContrast");
            tempLoc=GL20.glGetUniformLocation(programId,"uTemperature");
            uBriLoc = GL20.glGetUniformLocation(programId, "uBrightness");
            uPreLoc = GL20.glGetUniformLocation(programId, "uPreset");
            uVigLoc = GL20.glGetUniformLocation(programId, "uVignette");
            uTurnLoc = GL20.glGetUniformLocation(programId, "uTurn");
            uGradeLoc = GL20.glGetUniformLocation(programId, "uGrade");

            emptyVao = GL30.glGenVertexArrays();
            copyTex = GL11.glGenTextures();
            int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, copyTex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
            return true;
        } catch (Throwable t) {
            failed = true;
            return false;
        } finally {
            if (failed) shutdown();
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