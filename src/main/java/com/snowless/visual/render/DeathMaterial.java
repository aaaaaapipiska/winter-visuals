package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.render.BufferRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.slf4j.LoggerFactory;

import static com.snowless.visual.render.DeathMotion.*;

/** Лёд и угли на исходной развёртке модели. Координаты узора движутся вместе с телом. */
final class DeathMaterial {
    private static final String VERT = """
            #version 150
            in vec3 position;
            in vec2 uv;
            in float shade;
            uniform mat4 uMatrix;
            uniform vec2 uBody;
            out vec3 local;
            out vec2 tex;
            out vec2 face;
            out float lighting;
            void main() {
                int corner = gl_VertexID & 3;
                face = vec2(corner == 1 || corner == 2 ? 1.0 : 0.0, corner >= 2 ? 1.0 : 0.0);
                local = (position - vec3(0.0, uBody.x, 0.0)) / uBody.y;
                tex = uv;
                lighting = shade;
                gl_Position = uMatrix * vec4(position, 1.0);
            }
            """;

    private static final String FRAG = """
            #version 150
            uniform sampler2D uSkin;
            uniform vec4 uPhase;
            uniform int uIce;
            in vec3 local;
            in vec2 tex;
            in vec2 face;
            in float lighting;
            out vec4 fragColor;
            float hash(vec3 p) {
                p = fract(p * vec3(0.1031, 0.11369, 0.13787));
                p += dot(p, p.yzx + 19.19);
                return fract((p.x + p.y) * p.z);
            }
            void main() {
                vec4 skin = texture(uSkin, tex);
                if (skin.a < 0.10) discard;
                vec3 base = skin.rgb * lighting;
                float age = uPhase.x;
                float level = uPhase.y - local.y;
                float coating = smoothstep(-0.085, 0.085, level);
                float band = 1.0 - smoothstep(0.0, 0.095, abs(level));
                vec3 rgb;
                float alpha = skin.a * uPhase.w;
                if (uIce == 1) {
                    vec2 border = min(face, 1.0 - face);
                    float rim = 1.0 - smoothstep(0.0, 0.043, min(border.x, border.y));
                    // Planar cuts in model space continue across the seams between body parts.
                    vec3 planes = vec3(local.y + 0.61 * local.x - 0.28 * local.z,
                                       local.y - 0.97 * local.x + 0.44 * local.z,
                                       local.y + 0.22 * local.x + 1.82 * local.z);
                    vec3 cut = fract(planes * vec3(3.2, 1.85, 1.32) + vec3(0.13,0.42,0.28)) - 0.5;
                    float seam = min(abs(cut.x), min(abs(cut.y), abs(cut.z)));
                    float aa = clamp(fwidth(seam), 0.002, 0.035);
                    float crack = 1.0 - smoothstep(0.002, 0.009 + aa, seam);
                    float facet = step(0.0, cut.x) * 0.08 + step(0.0, cut.y) * 0.06;
                    vec3 frost = mix(base * 0.72, vec3(0.46,0.63,0.76), 0.36) + facet;
                    frost += vec3(0.76,0.93,1.0) * (rim * 0.24 + crack * 0.73);
                    rgb = mix(base, frost, coating) + vec3(0.22,0.29,0.30) * band;
                    alpha *= 1.0 - coating * 0.12 * (1.0 - crack);
                } else {
                    float line = 0.79 - 0.72 * local.y + 0.54 * local.x;
                    float dist = line - uPhase.z;
                    if (dist < -0.02) discard;
                    vec3 p = local * 38.0;
                    p += 0.84 * sin(p.zxy * 1.37 + 0.53 * sin(p.yzx * 2.4));
                    float seam = abs(sin(p.x + p.z * 0.69) + sin(p.y - p.z * 0.83) * 0.89);
                    float crack = 1.0 - smoothstep(0.014, 0.062 + min(fwidth(seam),0.11), seam);
                    vec3 coal = vec3(0.043,0.048,0.054) + 0.045 * base;
                    coal += vec3(0.92,0.42,0.11) * crack * (0.72 + 0.18 * sin(age * 19.0 + p.y));
                    rgb = mix(base, coal, coating) + vec3(0.96,0.45,0.08) * band;
                    rgb = mix(rgb, vec3(1.0,0.82,0.37), 1.0 - smoothstep(0.0,0.064,dist));
                    alpha *= smoothstep(-0.02,0.0,dist);
                }
                fragColor = vec4(rgb,alpha);
            }
            """;

    private static final Matrix4f matrix = new Matrix4f();
    private static int program, vao, vbo, elements, matLoc, bodyLoc, phaseLoc, iceLoc;
    private static DeathModel uploaded;

    private DeathMaterial() {}

    static void load() {
        if (program != 0) return;
        try {
            program = GL20.glCreateProgram();
            attach(GL20.GL_VERTEX_SHADER, VERT);
            attach(GL20.GL_FRAGMENT_SHADER, FRAG);
            GL20.glBindAttribLocation(program, 0, "position");
            GL20.glBindAttribLocation(program, 1, "uv");
            GL20.glBindAttribLocation(program, 2, "shade");
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0)
                throw new IllegalStateException(GL20.glGetProgramInfoLog(program));
            matLoc = GL20.glGetUniformLocation(program, "uMatrix");
            bodyLoc = GL20.glGetUniformLocation(program, "uBody");
            phaseLoc = GL20.glGetUniformLocation(program, "uPhase");
            iceLoc = GL20.glGetUniformLocation(program, "uIce");
            vao = GL30.glGenVertexArrays();
            vbo = GL15.glGenBuffers();
            elements = GL15.glGenBuffers();
            GlStateManager._glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            int stride = DeathModel.STRIDE * Float.BYTES;
            for (int i = 0; i < 3; i++) GL20.glEnableVertexAttribArray(i);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0L);
            GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, stride, 12L);
            GL20.glVertexAttribPointer(2, 1, GL11.GL_FLOAT, false, stride, 20L);
            short[] indices = new short[4096 * 6];
            for (int i = 0, k = 0; i < 16384; i += 4) {
                indices[k++] = (short) i; indices[k++] = (short) (i+1); indices[k++] = (short) (i+2);
                indices[k++] = (short) i; indices[k++] = (short) (i+2); indices[k++] = (short) (i+3);
            }
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, elements);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
        } catch (RuntimeException | LinkageError error) {
            LoggerFactory.getLogger("snowless-kill").warn("Using basic death materials", error);
            close();
        } finally {
            GlStateManager._glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            BufferRenderer.resetCurrentVertexBuffer();
        }
    }

    private static void attach(int type, String src) {
        int shader = GL20.glCreateShader(type);
        try {
            GL20.glShaderSource(shader, src);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0)
                throw new IllegalStateException(GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
        } finally {
            GL20.glDeleteShader(shader);
        }
    }

    static boolean draw(DeathModel model, Matrix4f transform, boolean ice, float age, float opacity) {
        if (program == 0) return false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GlStateManager._glBindVertexArray(vao);
            if (uploaded != model) {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
                model.uploadVertices();
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
                uploaded = model;
            }
            GlStateManager._glUseProgram(program);
            RenderSystem.setShaderTexture(0, model.texture);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(RenderSystem.getShaderTexture(0));
            matrix.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(transform);
            GL20.glUniformMatrix4fv(matLoc, false, matrix.get(stack.mallocFloat(16)));
            GL20.glUniform2f(bodyLoc, model.bottom, model.height());
            float progress = Math.min(1f, age / (ice ? FREEZE_END : BURN_END));
            GL20.glUniform4f(phaseLoc, age, progress * 1.2f - 0.1f, (age - ASH_START) / ASH_SWEEP, opacity);
            GL20.glUniform1i(iceLoc, ice ? 1 : 0);
            GL11.glDrawElements(GL11.GL_TRIANGLES, model.vertexCount() / 4 * 6, GL11.GL_UNSIGNED_SHORT, 0L);
            return true;
        } finally {
            GlStateManager._bindTexture(0);
            GlStateManager._glUseProgram(0);
            GlStateManager._glBindVertexArray(0);
            BufferRenderer.resetCurrentVertexBuffer();
        }
    }

    static void close() {
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (vbo != 0) GL15.glDeleteBuffers(vbo);
        if (elements != 0) GL15.glDeleteBuffers(elements);
        if (program != 0) GL20.glDeleteProgram(program);
        vao = vbo = elements = program = 0;
        uploaded = null;
    }
}
