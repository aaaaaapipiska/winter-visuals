package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Мокрый пол: не рисованные пятна, а сама поверхность блоков.
 *
 * Каждый кадр копируются цвет и глубина сцены. Поверх верхних граней открытых небу блоков
 * рисуется слой, который берёт настоящий цвет блока под собой и делает его мокрым
 * (темнее и насыщеннее), а в лужах — отражает мир трассировкой лучей по экрану (SSR)
 * с отражением по Френелю, рябью от капель и кругами от шагов. Что не попало на экран,
 * отражается небом.
 *
 * Чтобы тянуло даже встроенное видео: форма луж — маска, посчитанная один раз на процессоре,
 * рябь — маленькая текстура 128×128, повторяющаяся плиткой; трассировка только на пикселях луж.
 */
final class WetFloorRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("snowless-wetfloor");

    static final int MAX_FOOT = 24, MAX_STEPS = 8;
    private static final int FOOT_RES = 256, FOOT_BLOCKS = 16; // карта отпечатков: 16 текселей на блок
    private static final int MASK_RES = 4;        // текселей маски на блок
    private static final int RIPPLE_RES = 128;    // текстура ряби: плитка 2×2 блока

    // ------------------------------------------------------------------ пол

    private static final String VERT = """
            #version 150
            in vec3 aPos;
            uniform int uMode;
            uniform mat4 uMV;
            uniform mat4 uProj;
            uniform vec3 uOrigin;
            out vec3 vView;
            out vec3 vWorld;
            void main() {
                if (uMode == 1) {
                    vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
                    gl_Position = vec4(p, 0.0, 1.0);
                    vView = vWorld = vec3(0);
                    return;
                }
                vec4 v = uMV * vec4(aPos, 1.0);
                vView = v.xyz;
                vWorld = aPos + uOrigin;
                gl_Position = uProj * v;
            }
            """;

    private static final String FRAG = """
            #version 150
            uniform sampler2D uScene;
            uniform sampler2D uDepth;
            uniform sampler2D uMask;
            uniform sampler2D uRipple;
            uniform vec4 uMaskRect;
            uniform mat4 uProj;
            uniform mat4 uInvProj;
            uniform mat4 uMV;
            uniform vec2 uScreen;
            uniform float uTime;
            uniform float uWet;
            uniform float uRain;
            uniform vec3 uSky;
            uniform vec3 uHorizon;
            uniform vec3 uSunView;
            uniform vec3 uSunColor;
            uniform float uFlash;
            uniform vec3 uCam;
            uniform float uRadius;
            uniform int uSteps;
            uniform sampler2D uFootMap;
            uniform sampler2D uEdge;
            uniform vec4 uEdgeRect;
            uniform vec4 uFootRect;
            uniform vec4 uStep[8];
            uniform int uStepN;
            uniform vec4 uStepBox;
            uniform int uMode;
            uniform vec4 uWater;
            uniform vec3 uWaterTint;
            uniform float uGloss;
            uniform float uEnvDim;

            in vec3 vView;
            in vec3 vWorld;
            out vec4 fragColor;

            float viewZ(vec2 uv, float d) {
                vec4 v = uInvProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
                return v.z / v.w;
            }
            float sceneViewZ(vec2 uv) {
                float d = textureLod(uDepth, uv, 0.0).r;
                vec4 v = uInvProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
                return v.z / v.w;
            }
            vec3 project(vec3 p) {
                vec4 c = uProj * vec4(p, 1.0);
                return vec3(c.xy / c.w * 0.5 + 0.5, c.w);
            }
            float edgeFade(vec2 uv) {
                vec2 e = smoothstep(vec2(0.0), vec2(0.08), uv) * (1.0 - smoothstep(vec2(0.92), vec2(1.0), uv));
                return e.x * e.y;
            }

            // Отражение по экрану: шаги вдоль отражённого луча, уточнение пересечения делением пополам
            vec4 trace(vec3 o, vec3 r, int steps, float blur) {
                float stepL = 0.12 + 0.02 * length(o);
                // Keep roughly the same reach when fewer samples are available.
                float growth = uMode != 1 ? 1.28 :
                    (steps <= 6 ? 1.78 : steps <= 8 ? 1.53 : steps <= 12 ? 1.28 : 1.145);
                // Сдвиг начала луча по шуму: вместо полос от редких шагов — незаметное зерно
                float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                vec3 p = o + r * stepL * (0.3 + jit);
                vec2 skyUV = vec2(-1.0);
                for (int i = 0; i < 48; i++) {
                    if (i >= steps) break;
                    vec3 previous = p;
                    float stride = stepL;
                    p += r * stride;
                    stepL *= growth;
                    vec3 s = project(p);
                    if (s.z <= 0.0 || s.x < 0.0 || s.x > 1.0 || s.y < 0.0 || s.y > 1.0) break;
                    float d = textureLod(uDepth, s.xy, 0.0).r;
                    if (d >= 0.99999) { skyUV = s.xy; continue; }
                    float sz = viewZ(s.xy, d);
                    if (p.z < sz) {
                        if (sz - p.z > stride * 3.2 + 0.6) break;
                        vec3 a = previous, b = p;
                        int refinements = uMode == 1 && steps <= 8 ? 2 : 4;
                        for (int k = 0; k < refinements; k++) {
                            vec3 m = (a + b) * 0.5;
                            vec3 ms = project(m);
                            if (m.z < sceneViewZ(ms.xy)) b = m; else a = m;
                        }
                        vec3 hs = project(b);
                        // Distance, unlike sample index, stays stable when the budget changes.
                        float attenuation = uMode == 1
                            ? 1.0 - smoothstep(2.5, 12.0, length(b-o))
                            : 1.0 - float(i) / float(steps);
                        float conf = edgeFade(hs.xy) * attenuation;
                        // Отражения на воде вытянуты по вертикали — как огни на мокром асфальте
                        if (uMode == 1) return vec4(textureLod(uScene, hs.xy, 0.0).rgb, conf);
                        vec2 st = vec2(0.0, 0.0035 + blur);
                        vec3 c = textureLod(uScene, hs.xy, 0.0).rgb * 0.5
                               + textureLod(uScene, hs.xy + st, 0.0).rgb * 0.25
                               + textureLod(uScene, hs.xy - st, 0.0).rgb * 0.25;
                        return vec4(c, conf);
                    }
                }
                if (skyUV.x >= 0.0) return vec4(textureLod(uScene, skyUV, 0.0).rgb, edgeFade(skyUV) * 0.85);
                return vec4(0.0);
            }

            vec3 positionAt(vec2 uv, float depth) {
                vec4 p = uInvProj * vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
                return p.xyz / p.w;
            }

            // Choose the neighbour on the same plane at block silhouettes.
            vec3 tangentAt(vec2 uv, vec2 delta, vec3 p) {
                float f = textureLod(uDepth, uv + delta, 0.0).r;
                float b = textureLod(uDepth, uv - delta, 0.0).r;
                vec3 forward = positionAt(uv + delta, f) - p;
                vec3 backward = p - positionAt(uv - delta, b);
                return abs(forward.z) < abs(backward.z) ? forward : backward;
            }
            vec4 glassSurface() {
                vec2 uv = gl_FragCoord.xy / uScreen;
                float d = textureLod(uDepth, uv, 0.0).r;
                if (d >= 1.0) discard;
                vec3 p = positionAt(uv, d);
                float dist = length(p);
                float fade = uRadius > 0.0 ? 1.0 - smoothstep(uRadius * 0.84, uRadius, dist) : 1.0;
                if (fade <= 0.0) discard;
                vec3 dx = tangentAt(uv, vec2(1.0/uScreen.x,0), p);
                vec3 dy = tangentAt(uv, vec2(0,1.0/uScreen.y), p);
                vec3 n = cross(dx,dy);
                if (dot(n,n) < 1e-20) discard;
                // Snap to the closest world axis to suppress depth quantisation at a distance.
                vec3 nw = transpose(mat3(uMV)) * normalize(n);
                vec3 an = abs(nw);
                int axis = an.x > an.y ? (an.x > an.z ? 0 : 2) : (an.y > an.z ? 1 : 2);
                if (an[axis] < 0.87) discard;
                vec3 N = uMV[axis].xyz * sign(nw[axis]);
                vec3 V = p / dist;
                vec3 Rv = reflect(V, N);
                vec3 Rw = transpose(mat3(uMV)) * Rv;
                vec3 base = textureLod(uScene, gl_FragCoord.xy / uScreen, 0.0).rgb;
                // При промахе SSR отражение ниже горизонта получает цвет поверхности.
                vec3 sky = mix(uHorizon, uSky, smoothstep(0.0, 0.65, Rw.y)) * uEnvDim;
                vec3 env = mix(base * 0.72, sky, smoothstep(-0.4, 0.16, Rw.y));
                float up = max(dot(N, uMV[1].xyz), 0.0);
                float grazing = 1.0 - clamp(dot(-V, N), 0.0, 1.0);
                float fresnel = 0.32 + 0.64 * pow(grazing, 4.0);
                float coat = uGloss * mix(0.65, 1.0, up);
                if (uMaskRect.w>0.5) {
                    vec3 cell=uMaskRect.xyz+transpose(mat3(uMV))*(p-N*.025);
                    vec3 margin=min(cell,vec3(32.,16.,32.)-cell);
                    float inside=min(margin.x,min(margin.y,margin.z));
                    if (inside>0.) {
                        ivec3 b=ivec3(floor(cell));
                        float material=texelFetch(uMask,ivec2(b.x,b.y*32+b.z),0).r;
                        coat*=mix(1.,material,smoothstep(0.,2.,inside));
                    }
                }
                if (coat<.001) discard;
                vec3 refl = env;
                float nearSSR = 1.0 - smoothstep(9.0, 28.0, dist);
                float facing = 1.0 - smoothstep(0.12, 0.65, Rv.z);
                // The same fallback covers screen edges and misses at every quality.
                if (Rv.z < -0.02) {
                    vec2 st = project(Rv).xy;
                    float weight = edgeFade(st) * 0.38;
                    if (weight > 0.0) refl = mix(env, textureLod(uScene,st,0.0).rgb,weight);
                }
                if (up < 0.5) nearSSR *= 1.0 - smoothstep(5.0, 12.0, dist);
                if (nearSSR * facing * fade * coat > 0.01) {
                    int steps = up < 0.5 || dist > 17.0 ? 6 : uSteps;
                    vec4 hit = trace(p + N * 0.025, Rv, steps, 0.0);
                    refl = mix(refl, hit.rgb, nearSSR * hit.a * facing);
                }
                refl += max(refl - 0.68, 0.0) * 0.52;
                vec3 col = mix(base * (1.0 - coat * 0.09), refl, fresnel * coat);
                float spec = clamp(dot(Rv, uSunView), 0.0, 1.0);
                float light = smoothstep(0.0, 0.14, dot(N, uSunView));
                col += uSunColor * light * coat * (0.32 * pow(spec, 32.0) + 1.85 * pow(spec, 420.0));
                return vec4(col, fade);
            }

            vec3 wetColor(vec3 c, float w) {
                float l = dot(c, vec3(0.299, 0.587, 0.114));
                vec3 sat = max(mix(vec3(l), c, 1.0 + 0.4 * w), 0.0);
                return sat * (1.0 - 0.36 * w);
            }

            // Снег и следы используют ту же сетку открытых поверхностей, что и лужи.
            // Один пиксель отпечатка равен одному текселю стандартного блока.
            float snowPrint(vec2 p) {
                ivec2 pixel = ivec2(floor((p - uFootRect.xy) * 16.0));
                if (any(lessThan(pixel, ivec2(0))) || any(greaterThanEqual(pixel, textureSize(uFootMap, 0)))) return 0.0;
                return texelFetch(uFootMap, pixel, 0).r;
            }

            vec4 snowCover(vec2 xz, float fade, float dist) {
                vec2 pixel = floor(mod(xz + uFootRect.zw, 64.0) * 16.0);
                vec3 h = fract(vec3(pixel.xyx) * vec3(0.1031, 0.1030, 0.0973));
                h += dot(h, h.yzx + 33.33);
                float grain = fract((h.x + h.y) * h.z) - 0.5;
                vec4 edges = textureLod(uEdge, (floor(xz) + 0.5 - uEdgeRect.xy) * uEdgeRect.zw, 0.0);
                vec2 f = fract(xz);
                vec4 proximity = 1.0 - smoothstep(0.0, 0.22, vec4(f.x, 1.0-f.x, f.y, 1.0-f.y));
                float shade = dot(proximity, max(vec4(0.0), 1.0 - edges * 2.0));
                float edge = dot(proximity, max(vec4(0.0), edges * 2.0 - 1.0));
                float detail = 1.0 - smoothstep(5.0, 16.0, dist);
                vec3 snow = vec3(0.79, 0.835, 0.915) * uEnvDim *
                        (1.0 + grain * 0.075 * detail - 0.085 * shade + 0.035 * edge);
                float depth = snowPrint(xz);
                // Неровный покров у края блока. Дальние пиксели сглаживаются до однотонного снега.
                vec2 patchCell = floor(pixel / 7.0);
                float patchiness = fract(dot(patchCell, vec2(0.4142, 0.7321)));
                float thin = smoothstep(0.32, 0.49, grain + edge * 0.18)
                        * smoothstep(0.65, 0.90, patchiness);
                float coverage = 0.94 - 0.36 * thin * detail;
                if (depth > 0.0) {
                    // Ближняя кромка закрывает часть дна при взгляде под углом.
                    vec2 offset = (xz - uCam.xz) * (0.046 / max(uCam.y - vWorld.y, 0.6));
                    float wall = 1.0 - smoothstep(0.0, depth, snowPrint(xz + offset));
                    float contact = 1.0 - smoothstep(0.0, depth, snowPrint(xz + vec2(0.014, -0.014)));
                    vec3 pit = mix(vec3(0.115, 0.15, 0.205), vec3(0.065, 0.085, 0.14), wall);
                    snow = mix(snow, pit * (1.0 - 0.23 * contact), depth);
                    coverage = mix(coverage, 0.44 + wall * 0.41, depth);
                }
                return vec4(snow, fade * coverage);
            }

            // Analytic slopes in world space. Only the flat surface of exposed source water is drawn.
            vec4 softWater() {
                vec3 toEye=uCam-vWorld;
                if (toEye.y<=0.0) discard;
                vec3 v=normalize(toEye);
                float dist=length(toEye.xz);
                float detail=1.0-smoothstep(uRadius*0.42,uRadius,dist);
                vec2 p=vWorld.xz+uWater.zw;
                vec2 slope=vec2(0.0);
                if (detail>0.0 && uWater.x>0.0) {
                    vec2 a=vec2(0.785398,0.392699), b=vec2(-0.589049,1.178097);
                    slope=a*cos(dot(p,a)+uTime)*0.63 + b*cos(dot(p,b)-uTime*1.3)*0.34;
                    if (uSteps>1) slope+=vec2(0.24,-0.16)*cos(dot(p,vec2(2.159845,-1.374447))+uTime*1.8);
                }
                vec3 n=normalize(vec3(slope.x*uWater.x*detail,1.0,slope.y*uWater.x*detail));
                vec3 r=reflect(-v,n);
                float edge=1.0-max(0.0,dot(n,v));
                float fresnel=(0.17+0.83*edge*edge*edge)*uWater.y;
                vec3 env=mix(uHorizon,uSky,smoothstep(0.0,0.9,r.y));
                float shine=pow(max(0.0,dot(r,uSunView)),92.0)*uWater.y;
                vec3 base=uWaterTint*uEnvDim;
                vec3 color=mix(base,env,fresnel)+uSunColor*shine*0.46;
                float alpha=mix(uGloss,0.95,fresnel);
                float border=smoothstep(uRadius-4.0,uRadius,dist);
                return vec4(mix(color,base,border),mix(alpha,0.48,border));
            }

            void main() {
                if (uMode == 3) { fragColor=softWater(); return; }
                if (uMode == 1) { fragColor = glassSurface(); return; }
                vec2 xz = vWorld.xz;
                float dist = length(xz - uCam.xz);
                float fade = 1.0 - smoothstep(uRadius - 6.0, uRadius, dist);
                if (fade <= 0.0) discard;
                if (uMode == 2) { fragColor = snowCover(xz, fade, dist); return; }

                // Лужи: маска шума, чем дольше дождь — тем ниже порог и тем их больше
                float n = textureLod(uMask, (xz - uMaskRect.xy) * uMaskRect.zw, 0.0).r;
                // Рельеф: с края блока, под которым ниже, вода стекает; у стенки и во впадине — копится
                float thr = mix(0.82, 0.58, uWet);
                if (n > thr - 0.2) { // дальше от порога рельеф лужу всё равно не создаст
                    vec2 bc = floor(xz);
                    vec4 e = textureLod(uEdge, (bc + 0.5 - uEdgeRect.xy) * uEdgeRect.zw, 0.0);
                    vec2 fr = xz - bc;
                    vec4 nearE = 1.0 - smoothstep(0.0, 0.34, vec4(fr.x, 1.0 - fr.x, fr.y, 1.0 - fr.y));
                    vec4 drain = max(e * 2.0 - 1.0, 0.0);
                    vec4 wall = max(1.0 - e * 2.0, 0.0);
                    n += dot(wall, nearE) * 0.07 + dot(wall, vec4(0.03)) - dot(drain, nearE) * 0.26 - dot(drain, vec4(0.025));
                }
                float puddle = smoothstep(thr, thr + 0.03, n) * smoothstep(0.2, 0.55, uWet);
                float rim = smoothstep(thr - 0.06, thr, n) * (1.0 - puddle);
                float depth = smoothstep(thr, thr + 0.16, n);

                // Отпечатки подошв на мокром (карта рядом с игроком)
                float foot = textureLod(uFootMap, (xz - uFootRect.xy) * uFootRect.zw, 0.0).r;

                vec3 N0 = normalize(mat3(uMV) * vec3(0.0, 1.0, 0.0));
                vec3 V = normalize(vView);
                vec3 base = textureLod(uScene, gl_FragCoord.xy / uScreen, 0.0).rgb;
                float damp = uWet * (0.8 + 0.2 * foot);
                vec3 col = wetColor(base, damp) * (1.0 - 0.12 * rim * uWet);

                // Просто мокрое: шероховатый блеск неба без чёткого изображения
                vec3 Rw0 = transpose(mat3(uMV)) * reflect(V, N0);
                vec3 env0 = mix(uHorizon, uSky, smoothstep(-0.05, 0.5, Rw0.y));
                float F0 = 0.02 + 0.98 * pow(1.0 - max(dot(-V, N0), 0.0), 5.0);
                col = mix(col, env0 * 0.85, F0 * 0.45 * damp * (1.0 - puddle) * (1.0 + 0.6 * foot));
                vec3 H = normalize(uSunView - V);
                col += uSunColor * pow(max(dot(N0, H), 0.0), 50.0) * 0.18 * damp * (1.0 - puddle);

                vec4 rp = (puddle > 0.01 || uRain > 0.0) ? textureLod(uRipple, xz * 0.5, 0.0) : vec4(0.0);
                if (puddle > 0.01) {
                    // Вода: рябь от капель (плитка), круги от шагов
                    vec2 g = rp.rg;
                    bool nearSteps = uStepN > 0 && xz.x > uStepBox.x && xz.y > uStepBox.y && xz.x < uStepBox.z && xz.y < uStepBox.w;
                    for (int i = 0; i < 8; i++) {
                        if (!nearSteps) break;
                        if (i >= uStepN) break;
                        vec4 st = uStep[i];
                        float age = uTime - st.z;
                        if (age < 0.0) age += 3600.0;
                        if (age > 1.8) continue;
                        vec2 d = xz - st.xy;
                        float dd = length(d);
                        if (dd > 2.0) continue;
                        float k = 1.0 - age / 1.8;
                        for (int ring = 0; ring < 2; ring++) {
                            float x = dd - age * (ring == 0 ? 0.95 : 0.6);
                            g += (d / max(dd, 1e-3)) * sin(x * 30.0) * exp(-x * x * 70.0) * k * k * 0.22 * st.w;
                        }
                    }
                    vec3 N = normalize(mat3(uMV) * normalize(vec3(-g.x, 1.0, -g.y)));
                    // Мелкий край — сквозь воду видна земля, в глубине вода темнее и холоднее
                    vec3 deep = mix(wetColor(base, 1.0) * 0.78, wetColor(base, 1.0) * 0.34 + vec3(0.006, 0.009, 0.013), depth);
                    vec3 Rv = reflect(V, N);
                    vec3 Rw = transpose(mat3(uMV)) * Rv;
                    vec3 env = mix(uHorizon, uSky, smoothstep(-0.05, 0.5, Rw.y));
                    vec4 t = uSteps > 0 ? trace(vView, Rv, dist > 14.0 ? uSteps / 2 : uSteps, length(g) * 0.05) : vec4(0.0);
                    t.a *= 1.0 - smoothstep(-0.15, 0.35, Rv.z); // луч к камере — данных на экране нет
                    vec3 refl = mix(env, t.rgb, t.a);
                    refl += max(refl - 0.62, 0.0) * 1.6;      // огни и освещённое солнцем — ярче
                    // Зеркало по Френелю (вода F0 = 0.02)
                    float F = 0.02 + 0.98 * pow(1.0 - max(dot(-V, N), 0.0), 5.0);
                    vec3 water = mix(deep, refl, max(F, 0.06));
                    water += uSunColor * pow(max(dot(N, H), 0.0), 700.0) * 7.0;
                    water += vec3(0.55, 0.6, 0.78) * uFlash * max(F, 0.08) * 1.3;
                    water += vec3(0.8, 0.85, 0.9) * rp.b * uRain * 0.9;   // брызги от капель
                    col = mix(col, water, puddle);
                }
                col += vec3(0.7, 0.75, 0.8) * rp.b * uRain * 0.25 * damp * (1.0 - puddle);
                col += vec3(0.55, 0.6, 0.78) * uFlash * 0.07 * damp * (1.0 - puddle);

                fragColor = vec4(col, fade);
            }
            """;

    // ------------------------------------------------------------------ рябь (плитка 2×2 блока)

    private static final String RIPPLE_VERT = """
            #version 150
            out vec2 vUv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                vUv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String RIPPLE_FRAG = """
            #version 150
            uniform float uTime;
            uniform float uDensity;
            uniform float uWind;
            in vec2 vUv;
            out vec4 fragColor;

            float hash12(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }
            // Кольца в ячейках сетки; ячейки повторяются с периодом n, чтобы плитка была бесшовной
            vec3 layer(vec2 p, float sc, float n, float seed, float t) {
                vec2 q = p * sc;
                vec2 cell = floor(q);
                vec3 acc = vec3(0.0);
                for (int j = -1; j <= 1; j++)
                for (int i = -1; i <= 1; i++) {
                    vec2 c = cell + vec2(float(i), float(j));
                    vec2 cw = mod(c, n);
                    float h = hash12(cw + seed);
                    vec2 ctr = c + 0.15 + 0.7 * vec2(hash12(cw + 3.17 + seed), hash12(cw + 8.71 + seed));
                    float cyc = t * (0.75 + 0.35 * h) + h * 7.0;
                    float ph = fract(cyc);
                    // Сила дождя — доля ячеек, в которые в этом цикле падает капля
                    if (hash12(cw + floor(cyc) * 0.731 + seed) > uDensity) continue;
                    vec2 d = q - ctr;
                    float dist = length(d);
                    float x = dist - ph * 0.85;
                    float env = (1.0 - ph) * (1.0 - ph) * exp(-x * x * 110.0);
                    acc.xy += (d / max(dist, 1e-3)) * sin(x * 42.0) * env;
                    // Брызга в момент удара
                    acc.z += exp(-dist * dist * 260.0) * max(0.0, 1.0 - ph / 0.07);
                }
                return acc;
            }
            void main() {
                vec2 p = vUv * 2.0;
                vec3 r = vec3(0.0);
                if (uDensity > 0.0) r = layer(p, 2.5, 5.0, 0.0, uTime) + layer(p, 3.5, 7.0, 13.7, uTime * 1.13);
                // Зыбь от ветра: волны с целым числом периодов на плитку — без швов
                const float PI = 3.14159265;
                vec2 w = vec2(0.0);
                vec2 k1 = PI * vec2(1.0, 2.0), k2 = PI * vec2(3.0, -1.0), k3 = PI * vec2(-2.0, 3.0);
                w += k1 * cos(dot(k1, p) - uTime * 1.7) * 0.0045;
                w += k2 * cos(dot(k2, p) - uTime * 2.3) * 0.0030;
                w += k3 * cos(dot(k3, p) - uTime * 2.9) * 0.0022;
                fragColor = vec4(r.xy * 0.09 + w * uWind, min(r.z, 1.0), 1.0);
            }
            """;

    private static boolean initialized = false, failed = false;
    private static int program, vao, vbo, vertexCount, waterVertices, uWater, uWaterTint;
    private static long waterLast;
    private static double waterTime;
    private static boolean meshWater, meshLand;
    private static final Matrix4f waterView=new Matrix4f();
    private static final float[][] WATER_TINT={{.13f,.34f,.49f},{.24f,.46f,.58f},{.08f,.48f,.49f}};
    private static int uMV, uProj, uOrigin, uInvProj, uScreen, uTime, uWet, uRain, uSky, uHorizon, uSunView, uSunColor,
            uFlash, uCam, uRadius, uSteps, uFootMap, uFootRect, uStep, uStepN, uStepBox, uScene, uDepth, uMask, uRipple, uMaskRect;
    private static int footTex, footX0, footZ0;
    private static long footBuiltMs = 0L, footSig = 0L;
    private static ByteBuffer footBuf;
    private static FloatBuffer meshVertices;
    private static ByteBuffer meshEdges;
    private static int rippleProgram, rippleTime, rippleDensity, rippleWind, rippleTex, rippleFbo, emptyVao;
    private static int edgeTex, edgeX0, edgeZ0, edgeSize, uEdge, uEdgeRect;
    private static int maskTex;
    private static SimpleFramebuffer copy;
    private static int uMode, uGloss, uEnvDim;
    private static ByteBuffer maskPixels, spareMask;
    private static int meshRadius;
    private static int[] heightGrid, spareHeight;
    private static byte[] surfaceGrid, spareSurface;
    private static long gridRefreshMs;

    // Сетка верхних граней вокруг игрока
    private static int meshX = Integer.MIN_VALUE, meshZ, originX, originY, originZ;
    private static Object meshWorld = null;
    // Маска луж
    private static int maskX = Integer.MIN_VALUE, maskZ, maskX0, maskZ0, maskBlocks;

    private WetFloorRenderer() {}

    static void invalidate() {
        meshX = Integer.MIN_VALUE;
        meshWorld = null;
        footSig = Long.MIN_VALUE;
        maskPixels = spareMask = null;
        maskX = Integer.MIN_VALUE;
        vertexCount = waterVertices = 0;
        waterLast=0;
    }

    // After opaque geometry and before vanilla translucency. A depth-tested surface just
    // above the vanilla source plane prevents applying water opacity twice.
    static void renderWater(net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext ctx,boolean needLand) {
        var cfg=SnowlessClient.CONFIG;
        if (cfg==null || !cfg.softWater || failed || ctx.camera().getSubmersionType()!=CameraSubmersionType.NONE) return;
        var mc=MinecraftClient.getInstance();
        if (mc.world==null || mc.player==null) return;
        int quality=Math.floorMod(cfg.visualQuality,3);
        boolean snow=cfg.weatherEnabled && cfg.getWeatherMode()==2;
        int radius=snow ? 18+quality*8 : 16+quality*6;
        Vec3d cam=ctx.camera().getPos();
        long age=System.currentTimeMillis()-gridRefreshMs;
        boolean cached=meshWorld==mc.world && meshRadius==radius && meshWater && meshLand==needLand &&
                meshX!=Integer.MIN_VALUE && Math.abs(mc.player.getBlockX()-meshX)<2 &&
                Math.abs(mc.player.getBlockZ()-meshZ)<2 && age<1500L;
        if (cached && waterVertices==0) return;
        if (!WorldTarget.active(mc.getFramebuffer()) || (!initialized && !init())) return;
        if (!cached) {
            int unit=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            int tex=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int buffer=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            try {
                rebuildMeshIfNeeded(mc.world,mc.player.getBlockX(),mc.player.getBlockZ(),radius,needLand);
            } finally {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,buffer);
                GlStateManager._bindTexture(tex);
                GlStateManager._activeTexture(unit);
            }
        }
        if (waterVertices==0) return;
        long now=System.nanoTime();
        if (waterLast!=0 && !mc.isPaused())
            waterTime+=Math.min(.1,(now-waterLast)*1e-9)*Math.clamp(cfg.waveSpeed,0f,1f)*2.5;
        waterLast=now;
        float tick=ctx.tickCounter().getTickDelta(false);
        var palette=CustomSkyRenderer.palette(tick);
        int sky=palette!=null ? palette.mid() : mc.world.getSkyColor(cam,tick);
        int horizon=palette!=null ? palette.bot() : sky;
        double angle=palette==null ? mc.world.getSkyAngle(tick)*Math.PI*2
                : ShaderSky.lightAngle(cfg.getSkyMode(),mc.world.getSkyAngle(tick));
        float day=Math.clamp(mc.world.getSkyBrightness(tick),.12f,1f);
        float[] tint=WATER_TINT[cfg.getWaterStyle()];
        int prev=GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), prevVao=GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int src=GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), dst=GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int srcA=GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), dstA=GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        boolean blend=GL11.glIsEnabled(GL11.GL_BLEND), cull=GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST), mask=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        try (MemoryStack stack=MemoryStack.stackPush()) {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(true);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL20.glUseProgram(program);
            GL30.glBindVertexArray(vao);
            FloatBuffer matrix=stack.mallocFloat(16);
            waterView.set(ctx.positionMatrix()).translate((float)(originX-cam.x),(float)(originY-cam.y),(float)(originZ-cam.z));
            GL20.glUniformMatrix4fv(uMV,false,waterView.get(matrix));
            GL20.glUniformMatrix4fv(uProj,false,ctx.projectionMatrix().get(matrix));
            GL20.glUniform1i(uMode,3);
            GL20.glUniform3f(uOrigin,0,0,0);
            GL20.glUniform3f(uCam,(float)(cam.x-originX),(float)(cam.y-originY),(float)(cam.z-originZ));
            GL20.glUniform3f(uSky,(sky>>16&255)/255f,(sky>>8&255)/255f,(sky&255)/255f);
            GL20.glUniform3f(uHorizon,(horizon>>16&255)/255f,(horizon>>8&255)/255f,(horizon&255)/255f);
            GL20.glUniform3f(uSunView,(float)-Math.sin(angle),(float)Math.cos(angle),0);
            float glint=palette==null ? day : Math.min(1f,((sky>>16&255)+(sky>>8&255)+(sky&255))/420f);
            GL20.glUniform3f(uSunColor,glint,glint*.94f,glint*.84f);
            GL20.glUniform3f(uWaterTint,tint[0],tint[1],tint[2]);
            GL20.glUniform1f(uRadius,radius);
            GL20.glUniform1f(uTime,(float)waterTime);
            GL20.glUniform1f(uEnvDim,day);
            GL20.glUniform1f(uGloss,1f-Math.clamp(cfg.waterTransparency,0f,1f));
            GL20.glUniform4f(uWater,.30f*Math.clamp(cfg.waveStrength,0f,1f),Math.clamp(cfg.waterReflection,0f,1f),
                    originX&31,originZ&31);
            GL20.glUniform1i(uSteps,quality>0 && SnowlessClient.perfScale()>.5f ? 3 : 1);
            GL11.glDrawArrays(GL11.GL_TRIANGLES,vertexCount,waterVertices);
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL20.glUseProgram(prev);
            GL14.glBlendFuncSeparate(src,dst,srcA,dstA);
            GL11.glDepthMask(mask);
            if (!blend) GL11.glDisable(GL11.GL_BLEND);
            if (!cull) GL11.glDisable(GL11.GL_CULL_FACE);
            if (!depth) GL11.glDisable(GL11.GL_DEPTH_TEST);
        }
    }

    // Для снега не нужны копирование кадра, рябь, отражения и маска луж.
    static void renderSnow(MinecraftClient mc, Matrix4f view, Matrix4f proj, Vec3d cam, float[] foot, int count) {
        if (failed || mc.world == null || mc.player == null || (!initialized && !init())) return;
        int radius = switch (Math.floorMod(SnowlessClient.CONFIG.visualQuality, 3)) {
            case 0 -> 18;
            case 1 -> 26;
            default -> 34;
        };
        int px = mc.player.getBlockX(), pz = mc.player.getBlockZ();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            rebuildMeshIfNeeded(mc.world, px, pz, radius,true);
            if (vertexCount == 0) return;
            rebuildFootIfNeeded(px, pz, foot, count, true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableCull();
            RenderSystem.enablePolygonOffset();
            RenderSystem.polygonOffset(-1f, -5f);
            GlStateManager._glUseProgram(program);
            GL20.glUniform1i(uMode, 2);
            GL20.glUniform1f(uEnvDim, 0.42f + 0.48f * mc.world.getSkyBrightness(1f));
            FloatBuffer matrix = stack.mallocFloat(16);
            view.translate((float) (originX - cam.x), (float) (originY - cam.y), (float) (originZ - cam.z));
            GL20.glUniformMatrix4fv(uMV, false, view.get(matrix));
            GL20.glUniformMatrix4fv(uProj, false, proj.get(matrix));
            // Координаты рядом с нулём сохраняют точность отпечатка далеко от спавна.
            GL20.glUniform3f(uOrigin, 0, 0, 0);
            GL20.glUniform3f(uCam, (float) (cam.x - originX), (float) (cam.y - originY), (float) (cam.z - originZ));
            GL20.glUniform1f(uRadius, radius);
            GL20.glUniform4f(uFootRect, footX0 - originX, footZ0 - originZ, originX & 63, originZ & 63);
            GL20.glUniform4f(uEdgeRect, edgeX0 - originX, edgeZ0 - originZ, 1f / edgeSize, 1f / edgeSize);
            GL20.glUniform1i(uFootMap, 0);
            GL20.glUniform1i(uEdge, 1);
            GlStateManager._bindTexture(footTex);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(edgeTex);
            GlStateManager._glBindVertexArray(vao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount);
        } finally {
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(0);
            BufferRenderer.resetCurrentVertexBuffer();
            RenderSystem.polygonOffset(0, 0);
            RenderSystem.disablePolygonOffset();
        }
    }

    /**
     * @param viewRot  матрица вида (поворот камеры), как у остальной отрисовки погоды
     * @param foot     до 16 отпечатков: x, z, yaw, сила
     * @param steps    до 8 шагов по лужам: x, z, время, сила
     */
    static void render(MinecraftClient mc, Matrix4f viewRot, Matrix4f proj, Vec3d cam, float wet, float rain,
                       float flash, float time, Vector3f sunWorld, float sunStrength, Vector3f sunColor,
                       float skyR, float skyG, float skyB, float horR, float horG, float horB,
                       int quality, float[] foot, int footN, float[] steps, int stepN) {
        if (failed || mc.world == null || mc.player == null) return;
        Framebuffer main = mc.getFramebuffer();
        if (main == null || main.getDepthAttachment() <= 0) return;
        int w = main.textureWidth, h = main.textureHeight;
        if (w <= 0 || h <= 0) return;
        if (!initialized && !init()) return;

        int radius = quality == 0 ? 16 : quality == 1 ? 22 : 28;
        int px = mc.player.getBlockX(), pz = mc.player.getBlockZ();
        try {
            rebuildMeshIfNeeded(mc.world, px, pz, radius,true);
            rebuildMaskIfNeeded(px, pz, radius);
            rebuildFootIfNeeded(px, pz, foot, footN, false);
        } catch (Throwable t) {
            failed = true;
            LOG.error("Wet floor mesh failed", t);
            return;
        }
        if (vertexCount == 0) return;

        try {
            // 1. Рябь от капель, брызги и зыбь — маленькая плитка
            {
                RenderSystem.disableBlend();
                RenderSystem.disableDepthTest();
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, rippleFbo);
                GlStateManager._viewport(0, 0, RIPPLE_RES, RIPPLE_RES);
                GlStateManager._glUseProgram(rippleProgram);
                GL20.glUniform1f(rippleTime, time);
                GL20.glUniform1f(rippleDensity, rain > 0f ? Math.max(0.15f, Math.min(1f, rain * 0.75f)) : 0f);
                GL20.glUniform1f(rippleWind, SnowlessClient.CONFIG.getWeatherWind());
                GlStateManager._glBindVertexArray(emptyVao);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }

            // 2. Копия кадра: цвет блоков под лужей и то, что в ней отражается
            if (copy == null) copy = new SimpleFramebuffer(w, h, true);
            else if (copy.textureWidth != w || copy.textureHeight != h) copy.resize(w, h);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.fbo);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.fbo);
            GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h,
                    GL11.GL_COLOR_BUFFER_BIT | (SnowlessClient.CONFIG.puddleReflections ? GL11.GL_DEPTH_BUFFER_BIT : 0), GL11.GL_NEAREST);
            main.beginWrite(true);

            // 3. Сам пол
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.enablePolygonOffset();
            RenderSystem.polygonOffset(-1.0f, -6.0f);

            GlStateManager._glUseProgram(program);
            GL20.glUniform1i(uMode, 0);
            GL20.glUniform1f(uEnvDim, 1f);
            Matrix4f mv = new Matrix4f(viewRot).translate((float) (originX - cam.x), (float) (originY - cam.y), (float) (originZ - cam.z));
            Vector3f sunView = new Vector3f(sunWorld);
            viewRot.transformDirection(sunView).normalize();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer m16 = stack.mallocFloat(16);
                GL20.glUniformMatrix4fv(uMV, false, mv.get(m16));
                GL20.glUniformMatrix4fv(uProj, false, proj.get(m16));
                GL20.glUniformMatrix4fv(uInvProj, false, new Matrix4f(proj).invert().get(m16));
                FloatBuffer sb = stack.mallocFloat(MAX_STEPS * 4);
                sb.put(steps, 0, MAX_STEPS * 4).flip();
                GL20.glUniform4fv(uStep, sb);
            }
            float inv = 1f / (maskBlocks);
            GL20.glUniform4f(uMaskRect, maskX0, maskZ0, inv, inv);
            GL20.glUniform3f(uOrigin, originX, originY, originZ);
            GL20.glUniform2f(uScreen, w, h);
            GL20.glUniform1f(uTime, time);
            GL20.glUniform1f(uWet, wet);
            GL20.glUniform1f(uRain, rain);
            GL20.glUniform3f(uSky, skyR, skyG, skyB);
            GL20.glUniform3f(uHorizon, horR, horG, horB);
            GL20.glUniform3f(uSunView, sunView.x, sunView.y, sunView.z);
            GL20.glUniform3f(uSunColor, sunColor.x * sunStrength, sunColor.y * sunStrength, sunColor.z * sunStrength);
            GL20.glUniform1f(uFlash, flash);
            GL20.glUniform3f(uCam, (float) cam.x, (float) cam.y, (float) cam.z);
            GL20.glUniform1f(uRadius, radius);
            GL20.glUniform1i(uSteps, !SnowlessClient.CONFIG.puddleReflections ? 0
                    : quality == 0 || SnowlessClient.perfScale() < 0.5f ? 8 : quality == 1 ? 12 : 18);
            int sn = Math.min(stepN, MAX_STEPS);
            float bx0 = Float.MAX_VALUE, bz0 = Float.MAX_VALUE, bx1 = -Float.MAX_VALUE, bz1 = -Float.MAX_VALUE;
            for (int i = 0; i < sn; i++) {
                float age = time - steps[i * 4 + 2];
                if (age < 0f) age += 3600f;
                if (age > 1.8f) continue;
                bx0 = Math.min(bx0, steps[i * 4]); bx1 = Math.max(bx1, steps[i * 4]);
                bz0 = Math.min(bz0, steps[i * 4 + 1]); bz1 = Math.max(bz1, steps[i * 4 + 1]);
            }
            if (bx0 > bx1) sn = 0;
            GL20.glUniform1i(uStepN, sn);
            GL20.glUniform4f(uStepBox, bx0 - 2f, bz0 - 2f, bx1 + 2f, bz1 + 2f);
            GL20.glUniform4f(uFootRect, footX0, footZ0, 1f / FOOT_BLOCKS, 1f / FOOT_BLOCKS);
            GL20.glUniform1i(uFootMap, 4);
            GL20.glUniform1i(uEdge, 5);
            GL20.glUniform4f(uEdgeRect, edgeX0, edgeZ0, 1f / edgeSize, 1f / edgeSize);
            GL20.glUniform1i(uScene, 0);
            GL20.glUniform1i(uDepth, 1);
            GL20.glUniform1i(uMask, 2);
            GL20.glUniform1i(uRipple, 3);

            GlStateManager._activeTexture(GL13.GL_TEXTURE5);
            GlStateManager._bindTexture(edgeTex);
            GlStateManager._activeTexture(GL13.GL_TEXTURE4);
            GlStateManager._bindTexture(footTex);
            GlStateManager._activeTexture(GL13.GL_TEXTURE3);
            GlStateManager._bindTexture(rippleTex);
            GlStateManager._activeTexture(GL13.GL_TEXTURE2);
            GlStateManager._bindTexture(maskTex);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(copy.getDepthAttachment());
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(copy.getColorAttachment());

            GlStateManager._glBindVertexArray(vao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount);
        } catch (Throwable t) {
            failed = true;
            LOG.error("Wet floor disabled", t);
        } finally {
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            for (int unit = 5; unit >= 0; unit--) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
                GlStateManager._bindTexture(0);
            }
            BufferRenderer.resetCurrentVertexBuffer();
            main.beginWrite(true);
            RenderSystem.polygonOffset(0.0f, 0.0f);
            RenderSystem.disablePolygonOffset();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableBlend();
            RenderSystem.enableCull();
        }
    }

    // ------------------------------------------------------------------ стеклянный пол

    /** Глянцевый стеклянный слой на всём полу: трава, камень, шахты — отражает мир и небо. */
    static void renderGlass(MinecraftClient mc, Matrix4f viewRot, Matrix4f proj, Vec3d cam, float time,
                            Vector3f sunWorld, float sunStrength, Vector3f sunColor,
                            float skyR, float skyG, float skyB, float horR, float horG, float horB,
                            float envDim, float gloss, int quality) {
        if (gloss <= 0.001f || !proj.isFinite() || !viewRot.isFinite()) return;
        if (failed || mc.world == null || mc.player == null) return;
        Framebuffer main = mc.getFramebuffer();
        if (main == null || main.getDepthAttachment() <= 0) return;
        int w = main.textureWidth, h = main.textureHeight;
        if (w <= 0 || h <= 0) return;
        if (!initialized && !init()) return;
        var cfg = SnowlessClient.CONFIG;
        int radius = cfg.glassRadiusEnabled ? cfg.getGlassRadius() : 0;
        int previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int previousTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE1);
        int texture1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int texture0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GlStateManager._activeTexture(GL13.GL_TEXTURE2);
        int texture2=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        try {
            if (copy == null) copy = new SimpleFramebuffer(w, h, true);
            else if (copy.textureWidth != w || copy.textureHeight != h) copy.resize(w, h);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.fbo);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.fbo);
            GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h,
                    GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            main.beginWrite(true);

            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            GlStateManager._glUseProgram(program);
            Vector3f sunView = new Vector3f(sunWorld);
            viewRot.transformDirection(sunView).normalize();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer m16 = stack.mallocFloat(16);
                GL20.glUniformMatrix4fv(uMV, false, viewRot.get(m16));
                GL20.glUniformMatrix4fv(uProj, false, proj.get(m16));
                GL20.glUniformMatrix4fv(uInvProj, false, new Matrix4f(proj).invert().get(m16));
            }
            GL20.glUniform1i(uMode, 1);
            GlStateManager._activeTexture(GL13.GL_TEXTURE2);
            GL20.glUniform1i(uMask,2);
            SurfaceGloss.bind(mc.world,cam,uMaskRect);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture2);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GL20.glUniform1f(uGloss, gloss);
            GL20.glUniform1f(uEnvDim, envDim);
            GL20.glUniform2f(uScreen, w, h);
            GL20.glUniform1f(uTime, time);
            GL20.glUniform3f(uSky, skyR, skyG, skyB);
            GL20.glUniform3f(uHorizon, horR, horG, horB);
            GL20.glUniform3f(uSunView, sunView.x, sunView.y, sunView.z);
            GL20.glUniform3f(uSunColor, sunColor.x * sunStrength, sunColor.y * sunStrength, sunColor.z * sunStrength);
            GL20.glUniform3f(uCam, (float) cam.x, (float) cam.y, (float) cam.z);
            GL20.glUniform1f(uRadius, radius);
            GL20.glUniform1i(uSteps, com.snowless.visual.util.FrameBudget.reflectionSteps(quality, SnowlessClient.perfScale()));
            GL20.glUniform1i(uScene, 0);
            GL20.glUniform1i(uDepth, 1);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(copy.getDepthAttachment());
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(copy.getColorAttachment());

            GlStateManager._glBindVertexArray(emptyVao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } catch (Throwable t) {
            failed = true;
            LOG.error("Glass floor disabled", t);
        } finally {
            GlStateManager._activeTexture(GL13.GL_TEXTURE2);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture2);
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(previousProgram);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(texture1);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(texture0);
            GlStateManager._activeTexture(previousTexture);
            BufferRenderer.resetCurrentVertexBuffer();
            main.beginWrite(true);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,previousRead);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableBlend();
            RenderSystem.enableCull();
        }
    }

    // ------------------------------------------------------------------ сетка пола

    /** Верхние грани открытых небу полных блоков; пересборка при сдвиге на 2 блока или раз в 1.5 с. */
    private static void rebuildMeshIfNeeded(ClientWorld world, int px, int pz, int radius,boolean needLand) {
        long nowMs = System.currentTimeMillis();
        boolean includeWater=SnowlessClient.CONFIG.softWater;
        if (meshWater!=includeWater || meshLand!=needLand) {
            meshWater=includeWater;
            meshLand=needLand;
            meshX=Integer.MIN_VALUE;
        }
        if (meshWorld == world && meshRadius == radius && meshX != Integer.MIN_VALUE && Math.abs(px - meshX) < 2 && Math.abs(pz - meshZ) < 2
                && nowMs - gridRefreshMs < 1500L) return;
        int shiftX = px - meshX, shiftZ = pz - meshZ;
        boolean reuse = meshWorld == world && meshRadius == radius && meshX != Integer.MIN_VALUE
                && nowMs - gridRefreshMs < 1500L;
        if (!reuse) gridRefreshMs = nowMs;
        meshWorld = world;
        meshRadius = radius;
        meshX = px;
        meshZ = pz;
        originX = px;
        originZ = pz;
        originY = world.getTopY(Heightmap.Type.MOTION_BLOCKING, px, pz);

        // Высоты в квадрате на блок шире радиуса: по ним и сетка пола, и карта перепадов для луж
        int er = radius + 1, size = 2 * er + 1, g = size + 2;
        // При движении берём совпадающие колонки из предыдущей сетки.
        if (heightGrid == null || heightGrid.length != g * g) {
            heightGrid = new int[g * g]; spareHeight = new int[g * g];
            surfaceGrid = new byte[g * g]; spareSurface = new byte[g * g];
            reuse = false;
        }
        int[] tops = spareHeight;
        byte[] kind = spareSurface;
        BlockPos.Mutable mp = new BlockPos.Mutable();
        for (int j = 0; j < g; j++) {
            for (int i = 0; i < g; i++) {
                int oldX = i + shiftX, oldZ = j + shiftZ;
                if (reuse && oldX >= 0 && oldX < g && oldZ >= 0 && oldZ < g) {
                    tops[j * g + i] = heightGrid[oldZ * g + oldX];
                    kind[j * g + i] = surfaceGrid[oldZ * g + oldX];
                    continue;
                }
                kind[j * g + i] = 0;
                int bx = px - er - 1 + i, bz = pz - er - 1 + j;
                if (!world.getChunkManager().isChunkLoaded(bx>>4,bz>>4)) {
                    tops[j*g+i]=world.getBottomY();
                    continue;
                }
                int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, bx, bz);
                tops[j * g + i] = top;
                if (top <= world.getBottomY()) continue;
                mp.set(bx, top - 1, bz);
                BlockState st = world.getBlockState(mp);
                if (includeWater && st.isOf(Blocks.WATER) && st.getFluidState().isStill()) kind[j*g+i]=3;
                else if (!needLand) continue;
                else if (!st.getFluidState().isEmpty()) kind[j * g + i] = 2;
                else if (!st.isAir() && !st.isIn(BlockTags.LEAVES) && st.isSideSolidFullSquare(world, mp, Direction.UP)) kind[j * g + i] = 1;
            }
        }

        spareHeight = heightGrid; heightGrid = tops;
        spareSurface = surfaceGrid; surfaceGrid = kind;
        int maxQuads = (2 * radius + 1) * (2 * radius + 1);
        if (meshVertices == null || meshVertices.capacity() < maxQuads * 18) {
            meshVertices = org.lwjgl.BufferUtils.createFloatBuffer(maxQuads * 18);
        }
        if (meshEdges == null || meshEdges.capacity() < size * size * 4) {
            meshEdges = org.lwjgl.BufferUtils.createByteBuffer(size * size * 4);
        }
        FloatBuffer data = meshVertices.clear();
        ByteBuffer edges = meshEdges.clear();
        try {
            int quads = 0;
            if (needLand) for (int dz = -radius; dz <= radius; dz++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    if (dx * dx + dz * dz > radius * radius) continue;
                    int k = (dz + er + 1) * g + (dx + er + 1);
                    if (kind[k] != 1) continue;
                    float x0 = dx, x1 = dx + 1, z0 = dz, z1 = dz + 1, y = tops[k] - originY;
                    data.put(x0).put(y).put(z0).put(x0).put(y).put(z1).put(x1).put(y).put(z1);
                    data.put(x0).put(y).put(z0).put(x1).put(y).put(z1).put(x1).put(y).put(z0);
                    quads++;
                }
            }
            // A column is either land or water. Both ranges fit in the original allocation.
            if (includeWater) {
                for (int dz=-radius;dz<=radius;dz++) {
                    int row=(dz+er+1)*g+er+1;
                    for (int dx=-radius;dx<=radius;dx++) {
                        int k=row+dx;
                        if (kind[k]!=3 || dx*dx+dz*dz>radius*radius) continue;
                        int end=dx;
                        while (end<radius && kind[row+end+1]==3 && tops[row+end+1]==tops[k]
                                && (end+1)*(end+1)+dz*dz<=radius*radius) end++;
                        float x0=dx, x1=end+1, z0=dz, z1=dz+1, y=tops[k]-originY-.109f;
                        data.put(x0).put(y).put(z0).put(x0).put(y).put(z1).put(x1).put(y).put(z1);
                        data.put(x0).put(y).put(z0).put(x1).put(y).put(z1).put(x1).put(y).put(z0);
                        dx=end;
                    }
                }
            }
            waterVertices=data.position()/3-quads*6;
            if (!needLand && waterVertices==0) { vertexCount=0; return; }
            data.flip();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            vertexCount = quads * 6;
            if (!needLand) return;

            // Перепады: для каждой стороны блока — ниже (вода стекает), вровень или стенка (вода копится)
            int[][] nb = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}}; // запад, восток, север, юг
            for (int j = 0; j < size; j++) {
                for (int i = 0; i < size; i++) {
                    int k = (j + 1) * g + (i + 1);
                    int h = tops[k];
                    for (int[] d : nb) {
                        int kn = k + d[1] * g + d[0];
                        int hn = tops[kn];
                        int code;
                        if (kind[kn] >= 2 || hn < h) code = 255;
                        else if (hn > h) code = 0;
                        else code = kind[kn] == 1 ? 128 : 255;
                        edges.put((byte) code);
                    }
                }
            }
            edges.flip();
            edgeX0 = px - er;
            edgeZ0 = pz - er;
            GlStateManager._bindTexture(edgeTex);
            GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 1);
            if (edgeSize == size) {
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size, size, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, edges);
            } else {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, edges);
                edgeSize = size;
            }
        } finally {
            GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
            GlStateManager._bindTexture(0);
        }
    }

    // ------------------------------------------------------------------ маска луж

    /** Форма луж привязана к миру; пересчёт, только когда игрок отошёл от центра маски на 6+ блоков. */
    private static void rebuildMaskIfNeeded(int px, int pz, int radius) {
        if (maskX != Integer.MIN_VALUE && Math.abs(px - maskX) < 6 && Math.abs(pz - maskZ) < 6 && maskBlocks >= 2 * radius + 16) return;
        int blocks = 2 * radius + 16, res = blocks * MASK_RES;
        int x0 = px - blocks / 2, z0 = pz - blocks / 2;
        ByteBuffer old = maskBlocks == blocks ? maskPixels : null;
        ByteBuffer next = spareMask;
        if (next == null || next.capacity() != res * res) next = ByteBuffer.allocateDirect(res * res);
        fillMask(next, old, res, x0, z0, maskX0, maskZ0);
        uploadR8(maskTex, next, res, false);
        spareMask = maskPixels;
        maskPixels = next;
        maskX = px;
        maskZ = pz;
        maskBlocks = blocks;
        maskX0 = x0;
        maskZ0 = z0;
    }

    /** Переносим совпадающие тексели построчно, считаем шум только на новых полосах. */
    private static void fillMask(ByteBuffer next, ByteBuffer old, int res, int x0, int z0, int oldX, int oldZ) {
        int dx = (x0 - oldX) * MASK_RES, dz = (z0 - oldZ) * MASK_RES;
        int left = Math.max(0, -dx), right = Math.min(res, res - dx);
        next.clear();
        for (int j = 0; j < res; j++) {
            float z = z0 + (j + 0.5f) / MASK_RES;
            int row = j + dz;
            boolean shared = old != null && row >= 0 && row < res && left < right;
            for (int i = 0; i < res; ) {
                if (shared && i == left) {
                    next.put(j * res + i, old, row * res + i + dx, right - left);
                    next.position(j * res + right);
                    i = right;
                    continue;
                }
                float x = x0 + (i + 0.5f) / MASK_RES;
                float n = fbm(x * 0.17f, z * 0.17f) + (vnoise(x * 1.9f, z * 1.9f) - 0.5f) * 0.07f;
                next.put((byte) Math.round(Math.max(0f, Math.min(1f, n)) * 255f));
                i++;
            }
        }
        next.flip();
    }

    private static void uploadR8(int tex, ByteBuffer data, int res, boolean clear) {
        if (clear) {
            data.clear();
            for (int i = 0; i < res * res; i++) data.put((byte) 0);
            data.flip();
        }
        GlStateManager._bindTexture(tex);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 1);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, res, res, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, data);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GlStateManager._bindTexture(0);
    }

    // ------------------------------------------------------------------ карта отпечатков

    /** Отпечатки подошв рисуются на процессоре в карту 16×16 блоков вокруг игрока — шейдеру один выбор текстуры. */
    private static void rebuildFootIfNeeded(int px, int pz, float[] foot, int footN, boolean snow) {
        long sig = snow ? -1 - footN + 31L * px + 1000003L * pz : footN;
        for (int i = 0; i < footN; i++) sig = sig * 31 + Float.floatToIntBits(foot[i * 4]) + Float.floatToIntBits(foot[i * 4 + 1]) * 7L;
        long nowMs = System.currentTimeMillis();
        int x0 = px - FOOT_BLOCKS / 2, z0 = pz - FOOT_BLOCKS / 2;
        boolean moved = Math.abs(x0 - footX0) >= 3 || Math.abs(z0 - footZ0) >= 3;
        if (!moved && sig == footSig && (footN == 0 || nowMs - footBuiltMs < 250L)) return;
        if (moved) { footX0 = x0; footZ0 = z0; }
        footSig = sig;
        footBuiltMs = nowMs;
        ByteBuffer b = footBuf;
        MemoryUtil.memSet(MemoryUtil.memAddress(b), 0, FOOT_RES * FOOT_RES);
        float tpb = FOOT_RES / (float) FOOT_BLOCKS;
        for (int n = 0; n < footN; n++) {
            float fx = foot[n * 4], fz = foot[n * 4 + 1], yaw = foot[n * 4 + 2], wgt = foot[n * 4 + 3];
            float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
            fx = snow ? fx + (px - footX0) : fx - footX0;
            fz = snow ? fz + (pz - footZ0) : fz - footZ0;
            int cx = Math.round(fx * tpb), cz = Math.round(fz * tpb);
            int r = (int) Math.ceil(0.28f * tpb);
            for (int j = Math.max(1, cz - r); j <= Math.min(FOOT_RES - 2, cz + r); j++) {
                for (int i = Math.max(1, cx - r); i <= Math.min(FOOT_RES - 2, cx + r); i++) {
                    float dx = (i + 0.5f) / tpb - fx, dz = (j + 0.5f) / tpb - fz;
                    float lf = dx * -s + dz * c, ls = dx * c + dz * s;
                    float v;
                    if (snow) {
                        // Широкий носок и короткая пятка. При повороте контур остаётся пиксельным.
                        boolean toe = lf >= -0.045f && lf <= 0.164f && Math.abs(ls) < 0.115f;
                        boolean heel = lf < -0.045f && lf >= -0.14f && Math.abs(ls) < 0.067f;
                        if (!toe && !heel) continue;
                        v = 1f;
                    } else {
                        float toe = len((lf - 0.05f) / 0.115f, ls / 0.062f);
                        float heel = len((lf + 0.115f) / 0.055f, ls / 0.05f);
                        float t = Math.min(toe, heel);
                        v = t <= 0.7f ? 1f : t >= 1f ? 0f : 1f - smoothstep((t - 0.7f) / 0.3f);
                    }
                    v *= wgt;
                    if (v <= 0f) continue;
                    int idx = j * FOOT_RES + i;
                    int old = b.get(idx) & 0xFF;
                    int nv = Math.round(v * 255f);
                    if (nv > old) b.put(idx, (byte) nv);
                }
            }
        }
        b.position(0).limit(FOOT_RES * FOOT_RES);
        GlStateManager._bindTexture(footTex);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, FOOT_RES, FOOT_RES, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, b);
        GlStateManager._bindTexture(0);
    }

    private static float len(float x, float y) {
        return (float) Math.sqrt(x * x + y * y);
    }

    private static float smoothstep(float t) {
        return t * t * (3f - 2f * t);
    }

    private static float hash(float x, float y) {
        float a = fract(x * 0.1031f), b = fract(y * 0.1031f), c = fract(x * 0.1031f);
        float d = a * (b + 33.33f) + b * (c + 33.33f) + c * (a + 33.33f);
        a += d; b += d; c += d;
        return fract((a + b) * c);
    }

    private static float fract(float v) {
        return v - (float) Math.floor(v);
    }

    private static float vnoise(float x, float y) {
        float ix = (float) Math.floor(x), iy = (float) Math.floor(y);
        float fx = x - ix, fy = y - iy;
        float ux = fx * fx * (3f - 2f * fx), uy = fy * fy * (3f - 2f * fy);
        float a = hash(ix, iy), b = hash(ix + 1f, iy), c = hash(ix, iy + 1f), d = hash(ix + 1f, iy + 1f);
        float top = a + (b - a) * ux, bot = c + (d - c) * ux;
        return top + (bot - top) * uy;
    }

    private static float fbm(float x, float y) {
        float s = 0f, amp = 0.5f;
        for (int i = 0; i < 4; i++) {
            s += amp * vnoise(x, y);
            x = x * 2.03f + 17.1f;
            y = y * 2.03f + 9.7f;
            amp *= 0.5f;
        }
        return s / 0.9375f;
    }

    // ------------------------------------------------------------------ инициализация

    static void shutdown() {
        SurfaceGloss.close();
        invalidate();
        if (copy != null) { copy.delete(); copy = null; }
        if (footBuf != null) { MemoryUtil.memFree(footBuf); footBuf = null; }
        meshVertices = null;
        meshEdges = null;
        heightGrid = spareHeight = null;
        surfaceGrid = spareSurface = null;
        if (rippleFbo != 0) GL30.glDeleteFramebuffers(rippleFbo);
        for (int tex : new int[]{footTex, maskTex, edgeTex, rippleTex}) {
            if (tex != 0) GlStateManager._deleteTexture(tex);
        }
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (emptyVao != 0) GL30.glDeleteVertexArrays(emptyVao);
        if (vbo != 0) GL15.glDeleteBuffers(vbo);
        if (program != 0) GL20.glDeleteProgram(program);
        if (rippleProgram != 0) GL20.glDeleteProgram(rippleProgram);
        rippleFbo = footTex = maskTex = edgeTex = rippleTex = edgeSize = 0;
        vao = emptyVao = vbo = program = rippleProgram = 0;
        initialized = false;
    }

    private static boolean init() {
        initialized = true;
        try {
            program = link(VERT, FRAG, true);
            rippleProgram = link(RIPPLE_VERT, RIPPLE_FRAG, false);
            if (program == 0 || rippleProgram == 0) { failed = true; return false; }
            uMV = loc("uMV"); uProj = loc("uProj"); uOrigin = loc("uOrigin"); uInvProj = loc("uInvProj");
            uScreen = loc("uScreen"); uTime = loc("uTime"); uWet = loc("uWet"); uRain = loc("uRain");
            uSky = loc("uSky"); uHorizon = loc("uHorizon"); uSunView = loc("uSunView"); uSunColor = loc("uSunColor");
            uFlash = loc("uFlash"); uCam = loc("uCam"); uRadius = loc("uRadius"); uSteps = loc("uSteps");
            uFootMap = loc("uFootMap"); uFootRect = loc("uFootRect"); uStep = loc("uStep"); uStepN = loc("uStepN");
            uStepBox = loc("uStepBox");
            uScene = loc("uScene"); uDepth = loc("uDepth"); uMask = loc("uMask"); uRipple = loc("uRipple");
            uMaskRect = loc("uMaskRect");
            uWater = loc("uWater"); uWaterTint=loc("uWaterTint");
            uMode = loc("uMode"); uGloss = loc("uGloss"); uEnvDim = loc("uEnvDim");
            rippleTime = GL20.glGetUniformLocation(rippleProgram, "uTime");
            rippleDensity = GL20.glGetUniformLocation(rippleProgram, "uDensity");
            rippleWind = GL20.glGetUniformLocation(rippleProgram, "uWind");
            uEdge = loc("uEdge"); uEdgeRect = loc("uEdgeRect");

            vao = GL30.glGenVertexArrays();
            vbo = GL15.glGenBuffers();
            GlStateManager._glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L);
            GlStateManager._glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            emptyVao = GL30.glGenVertexArrays();
            maskTex = GL11.glGenTextures();
            GlStateManager._bindTexture(maskTex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

            edgeTex = GL11.glGenTextures();
            GlStateManager._bindTexture(edgeTex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

            footTex = GL11.glGenTextures();
            GlStateManager._bindTexture(footTex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            footBuf = MemoryUtil.memAlloc(FOOT_RES * FOOT_RES);
            footX0 = Integer.MIN_VALUE / 4;
            uploadR8(footTex, footBuf, FOOT_RES, true);

            rippleTex = GL11.glGenTextures();
            GlStateManager._bindTexture(rippleTex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, RIPPLE_RES, RIPPLE_RES, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
            GlStateManager._bindTexture(0);
            rippleFbo = GL30.glGenFramebuffers();
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, rippleFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, rippleTex, 0);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            MinecraftClient.getInstance().getFramebuffer().beginWrite(true);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                LOG.error("Ripple framebuffer incomplete: {}", status);
                failed = true;
                return false;
            }
            BufferRenderer.resetCurrentVertexBuffer();
            return true;
        } catch (Throwable t) {
            LOG.error("Wet floor init failed", t);
            failed = true;
            return false;
        } finally {
            if (failed) shutdown();
        }
    }

    private static int loc(String name) {
        return GL20.glGetUniformLocation(program, name);
    }

    private static int link(String vsSrc, String fsSrc, boolean floorAttrib) {
        int vs = compile(GL20.GL_VERTEX_SHADER, vsSrc);
        int fs = compile(GL20.GL_FRAGMENT_SHADER, fsSrc);
        if (vs == 0 || fs == 0) {
            if (vs != 0) GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
            return 0;
        }
        int p = GL20.glCreateProgram();
        GL20.glAttachShader(p, vs);
        GL20.glAttachShader(p, fs);
        if (floorAttrib) GL20.glBindAttribLocation(p, 0, "aPos");
        GL20.glLinkProgram(p);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            LOG.error("Wet floor link failed: {}", GL20.glGetProgramInfoLog(p));
            GL20.glDeleteProgram(p);
            return 0;
        }
        return p;
    }

    private static int compile(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            LOG.error("Wet floor shader compile failed: {}", GL20.glGetShaderInfoLog(id));
            GL20.glDeleteShader(id);
            return 0;
        }
        return id;
    }
}
