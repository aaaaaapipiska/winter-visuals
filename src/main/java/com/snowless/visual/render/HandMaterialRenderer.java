package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.mixin.ModelPartAccessor;
import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.slf4j.LoggerFactory;

public final class HandMaterialRenderer {
    private static final String VERT = """
            #version 150
            uniform mat4 uMatrix;
            out vec3 pos;
            out vec3 skyCoord;
            uniform float uAspect;
            flat out vec3 normal;
            const int corners[6] = int[6](0,1,2,2,1,3);
            void main() {
                int side = gl_VertexID / 6;
                int corner = corners[gl_VertexID % 6];
                vec2 uv = vec2(corner & 1, corner >> 1) * 2.0 - 1.0;
                float signFace = (side & 1) == 0 ? 1.0 : -1.0;
                vec3 p = vec3(uv, signFace);
                vec3 n = vec3(0,0,signFace);
                pos = side < 2 ? p : side < 4 ? p.zxy : p.yzx;
                normal = side < 2 ? n : side < 4 ? n.zxy : n.yzx;
                gl_Position = uMatrix * vec4(pos,1);
                vec2 pivot = uMatrix[3].xy / max(0.15, uMatrix[3].w);
                skyCoord = vec3((gl_Position.xy - pivot*gl_Position.w)*vec2(uAspect,1.0), gl_Position.w);
            }
            """;

    private static final String FRAG = """
            #version 150
            in vec3 pos;
            in vec3 skyCoord;
            flat in vec3 normal;
            uniform vec3 uEye, uAccent;
            uniform vec3 uHalf;
            uniform float uTime;
            uniform int uMode;
            out vec4 color;

            float hash(vec2 p) {
                vec3 q = fract(vec3(p.xyx)*vec3(0.1031,0.1030,0.0973));
                q += dot(q,q.yzx+33.33);
                return fract((q.x+q.y)*q.z);
            }
            float noise(vec2 p) {
                vec2 a = floor(p), f = fract(p);
                f = f*f*(3.0-2.0*f);
                return mix(mix(hash(a),hash(a+vec2(1,0)),f.x),
                           mix(hash(a+vec2(0,1)),hash(a+1.0),f.x),f.y);
            }
            float mist(vec2 p) {
                mat2 turn = mat2(1.63,1.21,-1.21,1.63);
                float v = noise(p)*0.54;
                p = turn*p+5.4;
                v += noise(p)*0.28;
                return v + noise(turn*p)*0.18;
            }
            float stars(vec2 p) {
                vec2 id = floor(p);
                float seed = hash(id);
                vec2 xy = fract(p)-0.25-0.5*vec2(hash(id+9.2),hash(id-1.6));
                float a = dot(xy,xy);
                return step(0.76,seed) * exp(-a*240.0) * (0.72+0.27*sin(seed*140.0+uTime*1.6));
            }
            vec3 cosmos(vec2 p) {
                vec2 drift = vec2(0.041,-0.025)*uTime;
                float dust = mist(p*2.35+drift);
                float cloud = mist(p*3.1-drift+dust*1.55);
                vec3 nebula = mix(vec3(0.26,0.16,0.32),vec3(0.54,0.25,0.20),dust);
                float s = stars(p*20.0+drift) + 0.56*stars(p*34.0-drift*2.0);
                return vec3(0.018,0.012,0.039)+nebula*smoothstep(0.38,0.89,cloud)*0.82
                       +vec3(0.95,0.90,1.0)*s;
            }
            float edge(vec3 p) {
                vec3 d = 1.0-abs(p);
                return min(max(d.x,d.y), min(max(d.y,d.z), max(d.x,d.z)));
            }
            vec4 abyss(vec3 back, vec3 viewDir) {
                float front = 1.0-smoothstep(0.0,0.038,edge(pos));
                float inner = 1.0-smoothstep(0.0,0.054,edge(back));
                float grazing = pow(1.0-abs(dot(normal,viewDir)),3.0);
                vec3 reflected = reflect(viewDir,normal);
                float line = dot(reflected,vec3(1.6,-1.2,0.65)) + dot(pos,vec3(0.45,0.75,0.32));
                float sweep = 0.5+0.5*cos(4.0*line+uTime*1.35);
                float shine = pow(sweep,22.0);
                vec3 mid = mix(pos,back,0.57);
                float depth = noise(mid.xy*2.3+mid.z*0.55+uTime*0.055);
                float echo = 1.0-smoothstep(0.0,0.03,abs(max(abs(mid.x),abs(mid.z))-0.54));
                vec3 silver = mix(vec3(0.96,0.98,1.0),uAccent,0.09);
                float light = 0.027+0.08*depth*depth+0.13*grazing+0.06*sweep
                              +0.43*shine+0.47*inner+0.66*front+0.095*echo;
                return vec4(silver*light,clamp(0.89-0.24*grazing+front*0.15+inner*0.12,0.63,1.0));
            }
            float fissure(vec2 p) {
                vec2 id = floor(p), local = fract(p);
                vec2 best = vec2(8);
                for (int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) {
                    vec2 cell = vec2(i,j);
                    vec2 offset = vec2(hash(id+cell),hash(id+cell+5.42));
                    vec2 v = cell+0.12+0.76*offset-local;
                    float d = dot(v,v);
                    best = vec2(min(best.x,d),min(best.y,max(best.x,d)));
                }
                return best.y-best.x;
            }
            vec3 magma(vec2 p, vec2 parallax) {
                vec2 q = p*3.6;
                float rock = mist(q*5.8);
                vec2 flow = vec2(0.0,uTime*0.095);
                float warp = mist(q+flow);
                float gap = fissure(q + 0.48*vec2(warp,noise(q*1.7-flow)) + 0.13*rock);
                float hot = mist(q*1.6 + flow*2.1 + parallax);
                float width = 0.034 + 0.46*hot*hot + 0.07*warp;
                float seam = 1.0-smoothstep(0.012,width,gap);
                float pool = smoothstep(0.56,0.8,hot+0.22*warp-0.18*gap);
                seam = max(seam,pool);
                float heat = seam*(0.28+0.88*hot)+0.38*exp(-gap*5.4)*warp;
                vec3 crust = vec3(0.23,0.185,0.17)*rock*rock + vec3(0.025,0.016,0.021);
                vec3 lava = vec3(1.42,0.078,0.005)*heat + vec3(0.18,0.59,0.075)*pow(heat,3.8);
                return crust + lava;
            }
            void main() {
                vec3 ray = pos-uEye;
                if (dot(normal,ray) >= 0.0) discard;
                vec3 dir = normalize(ray*uHalf);
                vec3 exitT = (mix(vec3(-1),vec3(1),step(vec3(0),ray))-pos)
                           / (ray + mix(vec3(-1e-6),vec3(1e-6),step(vec3(0),ray)));
                vec3 back = pos+ray*min(exitT.x,min(exitT.y,exitT.z));
                vec3 p = pos*uHalf*4.0;
                vec2 plane = vec2(p.x-0.76*p.z,0.87*p.y+0.54*p.z+0.23*p.x);
                if (uMode == 0) {
                    vec2 sky = skyCoord.xy / skyCoord.z;
                    color = vec4(cosmos(sky * 0.83 + dir.xy * 0.055),1);
                } else if (uMode == 1) {
                    color = abyss(back,dir);
                } else {
                    color = vec4(magma(plane,dir.xz*0.54)*(0.86+0.14*abs(dot(normal,dir))),1);
                }
            }
            """;

    private static final Matrix4f model = new Matrix4f(), matrix = new Matrix4f();
    private static final Vector3f eye = new Vector3f();
    private static int program, vao, matrixLoc, eyeLoc, halfLoc, modeLoc, timeLoc, accentLoc, aspectLoc;
    private static boolean failed;
    private static final long START = System.nanoTime();

    private HandMaterialRenderer() {}

    static float seconds() { return (System.nanoTime() - START) * 1e-9f; }

    private static void init() {
        program = HandOutlineRenderer.link(VERT, FRAG);
        vao = GL30.glGenVertexArrays();
        matrixLoc = GL20.glGetUniformLocation(program, "uMatrix");
        eyeLoc = GL20.glGetUniformLocation(program, "uEye");
        halfLoc = GL20.glGetUniformLocation(program, "uHalf");
        modeLoc = GL20.glGetUniformLocation(program, "uMode");
        timeLoc = GL20.glGetUniformLocation(program, "uTime");
        aspectLoc = GL20.glGetUniformLocation(program, "uAspect");
        accentLoc = GL20.glGetUniformLocation(program, "uAccent");
    }

    public static boolean draw(MatrixStack stack, ModelPart arm) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (failed || cfg == null || cfg.getHandMaterial() == SnowlessConfig.HAND_VANILLA
                || InspectCamera.isRendering() || !MinecraftClient.getInstance().options.getPerspective().isFirstPerson())
            return false;
        var boxes = ((ModelPartAccessor) (Object) arm).snowless$getCuboids();
        if (boxes.size() != 1) return false;
        ModelPart.Cuboid box = boxes.getFirst();
        float x = (box.maxX - box.minX) / 32f, y = (box.maxY - box.minY) / 32f, z = (box.maxZ - box.minZ) / 32f;
        if (x <= 0 || y <= 0 || z <= 0) return false;
        stack.push();
        try {
            arm.rotate(stack);
            model.set(RenderSystem.getModelViewMatrix()).mul(stack.peek().getPositionMatrix())
                    .translate((box.maxX+box.minX)/32f, (box.maxY+box.minY)/32f, (box.maxZ+box.minZ)/32f)
                    .scale(x, y, z);
        } finally {
            stack.pop();
        }
        matrix.set(RenderSystem.getProjectionMatrix()).mul(model);
        model.invert().transformPosition(eye.zero());
        if (!eye.isFinite() || Math.max(Math.abs(eye.x), Math.max(Math.abs(eye.y), Math.abs(eye.z))) <= 1f)
            return false;
        try (MemoryStack mem = MemoryStack.stackPush()) {
            if (program == 0) init();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            GlStateManager._glUseProgram(program);
            GlStateManager._glBindVertexArray(vao);
            GL20.glUniformMatrix4fv(matrixLoc, false, matrix.get(mem.mallocFloat(16)));
            GL20.glUniform3f(eyeLoc, eye.x, eye.y, eye.z);
            GL20.glUniform3f(halfLoc, x, y, z);
            GL20.glUniform1i(modeLoc, cfg.getHandMaterial());
            GL20.glUniform1f(timeLoc, seconds());
            var target = MinecraftClient.getInstance().getFramebuffer();
            GL20.glUniform1f(aspectLoc, target.textureWidth / (float) Math.max(1, target.textureHeight));
            int accent = cfg.uiAccentColor;
            GL20.glUniform3f(accentLoc, (accent >> 16 & 255)/255f, (accent >> 8 & 255)/255f, (accent & 255)/255f);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
            return true;
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            LoggerFactory.getLogger("snowless-hands").warn("Using vanilla arm", error);
            return false;
        } finally {
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            BufferRenderer.resetCurrentVertexBuffer();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    static void shutdown() {
        if (program != 0) GL20.glDeleteProgram(program);
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        program = vao = 0;
    }
}
