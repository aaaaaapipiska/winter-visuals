package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;

import java.util.Random;

/** Integrates wind-driven pockets of mist between the camera and the nearest opaque surface. */
public final class LocalMistRenderer {
    private static final String VERT = """
            #version 150
            out vec2 uv;
            void main() {
                uv = vec2(gl_VertexID == 1 ? 2.0 : 0.0, gl_VertexID == 2 ? 2.0 : 0.0);
                gl_Position = vec4(uv * 2.0 - 1.0, 0, 1);
            }
            """;
    private static final String FRAG = """
            #version 150
            in vec2 uv;
            uniform sampler2D depthTex, field;
            uniform mat4 inverseVP;
            uniform vec3 origin;
            uniform vec4 mist;
            uniform int steps;
            out vec4 color;

            // Adjacent altitude slices share one bilinear fetch.
            float sampleFog(vec3 q) {
                vec3 cell = floor(q);
                vec3 f = fract(q);
                f = f*f*(3.0-2.0*f);
                vec2 at = cell.xz + f.xz + cell.y * vec2(37,17);
                vec2 pair = textureLod(field, (at+0.5)/256.0, 0.0).rg;
                return mix(pair.x, pair.y, f.y);
            }
            void main() {
                float d = textureLod(depthTex,uv,0.0).r;
                vec4 world = inverseVP * vec4(uv*2.0-1.0,d*2.0-1.0,1.0);
                vec3 endPoint = world.xyz / max(world.w, 1e-6);
                float distanceToSurface = length(endPoint);
                if (distanceToSurface < 1.4) { color = vec4(0); return; }
                vec3 dir = endPoint / distanceToSurface;
                float reach = min(54.0, distanceToSurface);
                float stride = (reach-1.4) / float(steps*steps);
                float mass = 0.0;
                for (int i=0; i<12; ++i) {
                    if (i >= steps) break;
                    float width = float(i*2+1)*stride;
                    float t = 1.4 + float(i*i)*stride + width*0.5;
                    vec3 q = (origin+dir*t)*vec3(0.105,0.44,0.105);
                    float cloud = sampleFog(q);
                    float detail = sampleFog(q*2.0 + vec3(7,11,43));
                    float pocket = smoothstep(0.30,0.73,cloud*0.68+detail*0.32);
                    float layer = 1.0-smoothstep(1.0,12.0,abs(dir.y*t+0.9));
                    float local = 1.0 - smoothstep(6.0,28.0,t);
                    mass += (0.048+pocket*pocket)*layer*smoothstep(1.4,5.5,t)*width*(0.68+1.55*local);
                }
                float opacity = 1.0-exp(-mass * mist.a * 0.092);
                color = vec4(mist.rgb, min(0.84,opacity));
            }
            """;

    private static final String RESOLVE = """
            #version 150
            in vec2 uv;
            uniform sampler2D depthTex, lowMist;
            uniform vec2 projectionZ;
            out vec4 color;
            void main() {
                float depth = textureLod(depthTex,uv,0.0).r;
                float z = projectionZ.y / (depth*2.0-1.0+projectionZ.x);
                if (z < 1.0) discard;
                vec4 fog = textureLod(lowMist,uv,0.0);
                // Keep foreground edges clean where a low-resolution pixel spans two depths.
                float transmittance = 1.0-exp(-max(z-1.0,0.0)*0.065);
                color = vec4(fog.rgb,min(fog.a,transmittance));
            }
            """;

    private static SimpleFramebuffer reduced;
    private static int program, resolve, projectionLoc, vao, field, inverseLoc, originLoc, mistLoc, stepsLoc;
    private static final Matrix4f inverse = new Matrix4f();
    private static boolean failed;
    private static double drift;
    private static long last;

    private LocalMistRenderer() {}

    private static void init() {
        program = HandOutlineRenderer.link(VERT, FRAG);
        resolve = HandOutlineRenderer.link(VERT, RESOLVE);
        GlStateManager._glUseProgram(resolve);
        GL20.glUniform1i(GL20.glGetUniformLocation(resolve, "depthTex"), 0);
        GL20.glUniform1i(GL20.glGetUniformLocation(resolve, "lowMist"), 1);
        projectionLoc = GL20.glGetUniformLocation(resolve, "projectionZ");
        vao = GL30.glGenVertexArrays();
        inverseLoc = GL20.glGetUniformLocation(program, "inverseVP");
        originLoc = GL20.glGetUniformLocation(program, "origin");
        mistLoc = GL20.glGetUniformLocation(program, "mist");
        stepsLoc = GL20.glGetUniformLocation(program, "steps");
        GlStateManager._glUseProgram(program);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "depthTex"), 0);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "field"), 1);
        field = GL11.glGenTextures();
        GlStateManager._bindTexture(field);
        var data = MemoryUtil.memAlloc(256 * 256 * 2);
        try {
            var random = new Random(0x513E);
            for (int i = 0; i < 65536; i++) data.put(2*i,(byte)random.nextInt(256));
            for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
                int next = ((y+17)&255)*256 + ((x+37)&255);
                data.put((y*256+x)*2+1, data.get(next*2));
            }
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG8, 256, 256, 0, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, data);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    public static void render(WorldRenderContext context) {
        var cfg = SnowlessClient.CONFIG;
        if (failed || cfg == null || !cfg.localMist || cfg.getMistDensity() <= 0) return;
        var camera = context.camera();
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) return;
        if (camera.getFocusedEntity() instanceof LivingEntity e &&
                (e.hasStatusEffect(StatusEffects.BLINDNESS) || e.hasStatusEffect(StatusEffects.DARKNESS))) return;
        var mc = MinecraftClient.getInstance();
        var fb = mc.getFramebuffer();
        if (!WorldTarget.active(fb)) return;
        if (fb.textureWidth <= 0 || fb.textureHeight <= 0 || fb.getDepthAttachment() <= 0) return;
        long now = System.nanoTime();
        if (last != 0 && !mc.isPaused()) drift += Math.min(0.1, (now-last)*1e-9) * cfg.getWeatherWind() * 1.4;
        last = now;
        var cam = camera.getPos();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int quality = Math.floorMod(cfg.visualQuality,3);
            int divisor = 3 - quality;
            if (divisor > 1) {
                int w = Math.max(1,fb.textureWidth/divisor), h = Math.max(1,fb.textureHeight/divisor);
                if (reduced == null || reduced.textureWidth != w || reduced.textureHeight != h) {
                    if (reduced == null) reduced = new SimpleFramebuffer(w,h,false);
                    else reduced.resize(w,h);
                    GlStateManager._bindTexture(reduced.getColorAttachment());
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                    GlStateManager._bindTexture(0);
                    fb.beginWrite(true);
                }
            }
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            if (program == 0) init();
            GlStateManager._bindTexture(field);
            SceneDepth.capture(fb.textureWidth, fb.textureHeight);
            inverse.set(context.projectionMatrix()).mul(context.positionMatrix()).invert();
            GlStateManager._glUseProgram(program);
            GlStateManager._glBindVertexArray(vao);
            GL20.glUniformMatrix4fv(inverseLoc, false, inverse.get(stack.mallocFloat(16)));
            // Wrap on whole noise periods to keep precision at large Minecraft coordinates.
            double period = 256.0 / 0.105;
            GL20.glUniform3f(originLoc, (float)((cam.x-drift)%period), (float)cam.y, (float)((cam.z-drift*0.38)%period));
            int c = cfg.mistColor;
            GL20.glUniform4f(mistLoc, (c >> 16 & 255)/255f, (c >> 8 & 255)/255f, (c & 255)/255f,
                    cfg.getMistDensity() * (c >>> 24)/255f);
            int steps = 6 + 3 * quality;
            GL20.glUniform1i(stepsLoc, Math.clamp(Math.round(steps * SnowlessClient.perfScale()), 5, 12));
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            if (divisor > 1) {
                RenderSystem.disableBlend();
                reduced.beginWrite(true);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                fb.beginWrite(true);
                GlStateManager._activeTexture(GL13.GL_TEXTURE1);
                GlStateManager._bindTexture(reduced.getColorAttachment());
                GlStateManager._glUseProgram(resolve);
                var proj = context.projectionMatrix();
                GL20.glUniform2f(projectionLoc, proj.m22(), proj.m32());
            }
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } catch (RuntimeException | LinkageError error) {
            fb.beginWrite(true);
            failed = true;
            LoggerFactory.getLogger("snowless-mist").warn("Local mist unavailable", error);
        } finally {
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(0);
            BufferRenderer.resetCurrentVertexBuffer();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    public static void shutdown() {
        if (reduced != null) { reduced.delete(); reduced = null; }
        if (resolve != 0) GL20.glDeleteProgram(resolve);
        if (field != 0) GlStateManager._deleteTexture(field);
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (program != 0) GL20.glDeleteProgram(program);
        field = vao = program = resolve = 0;
    }
}
