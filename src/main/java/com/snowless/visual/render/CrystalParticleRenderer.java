package com.snowless.visual.render;

import com.snowless.visual.config.ParticleProfile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.AnimTime;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import static com.snowless.visual.render.AmbientShape.*;

/**
 * Фоновые частицы в мире.
 *
 * Всё движение — формулы от реального времени, поэтому плавно при любом FPS. Вблизи частицы
 * детальные, вдали упрощаются; позади камеры и в тумане не рисуются.
 *
 */
public final class CrystalParticleRenderer {
    private static final Random RANDOM = new Random();

    private static final class Mote {
        double x0, y0, z0;
        float vx, vy, vz;
        float born, life, size;
        float ph1, ph2, ph3, f1, f2, f3, amp, twinkle;
        float[] pts;   // созвездие: смещения звёзд (x, y, z, размер)
        int[] links;   // созвездие: пары индексов
    }

    private static final List<Mote> MOTES = new ArrayList<>();
    private static int lastStyle = -1;
    private static Object lastWorld;
    /** Ширина одного пикселя экрана на расстоянии 1 блок — тонкие линии не становятся тоньше пикселя. */
    private static float pxSize = 0.0016f;

    private CrystalParticleRenderer() {}

    private static boolean enabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.whiteCrystals && !ParticleStudio.custom(ParticleProfile.WORLD);
    }

    // ================================================================ тик: рождение и смерть

    public static void tick(MinecraftClient client) {
        if (!enabled() || client.player == null || client.world == null) {
            MOTES.clear();
            lastWorld=null;
            return;
        }
        int style = SnowlessClient.CONFIG.getParticleStyle();
        if (style != lastStyle || lastWorld != client.world) {
            MOTES.clear();
            lastStyle = style;
            lastWorld = client.world;
        }
        float now = AnimTime.sec();
        double px = client.player.getX(), py = client.player.getY(), pz = client.player.getZ();
        int base = Math.round(SnowlessClient.CONFIG.getAmbientParticleCount() * SnowlessClient.perfScale());
        if (base==0) { MOTES.clear(); return; }
        int target = switch (style) {
            case HEARTS -> MathHelper.clamp(base/2,1,32);
            case STARS -> MathHelper.clamp(base/9,2,6);
            case FLUFF -> MathHelper.clamp(base,8,80);
            default -> Math.min(base,80);
        };

        Iterator<Mote> it = MOTES.iterator();
        while (it.hasNext()) {
            Mote m = it.next();
            float t = age(now, m.born);
            if (t >= m.life) { it.remove(); continue; }
            double dx = m.x0 + m.vx * t - px, dz = m.z0 + m.vz * t - pz, dy = m.y0 + m.vy * t - py;
            if (dx * dx + dz * dz > 24 * 24 || Math.abs(dy) > 16) it.remove();
        }
        if (style==STARS) {
            if (MOTES.size()<target && RANDOM.nextFloat()<.12f) MOTES.add(newConstellation(client,now));
        } else {
            int spawn=Math.min(style==HEARTS ? 1 : 3,target-MOTES.size());
            for(int i=0;i<spawn;i++)
                MOTES.add(style==FLUFF ? newFluff(client,now) : newDrifter(client,now,style));
        }
        while (MOTES.size() > target + 4) MOTES.remove(0);
    }

    private static float age(float now, float born) {
        float t = now - born;
        return t < 0f ? t + 3600f : t; // AnimTime оборачивается раз в час
    }

    private static Mote around(MinecraftClient c, float now, double dMin, double dMax, double yMin, double yMax) {
        Mote m = new Mote();
        double a = RANDOM.nextDouble() * Math.PI * 2.0, d = dMin + Math.sqrt(RANDOM.nextDouble()) * (dMax - dMin);
        m.x0 = c.player.getX() + Math.cos(a) * d;
        m.z0 = c.player.getZ() + Math.sin(a) * d;
        m.y0 = c.player.getY() + yMin + RANDOM.nextDouble() * (yMax - yMin);
        m.born = now;
        m.ph1 = RANDOM.nextFloat() * 6.283f; m.ph2 = RANDOM.nextFloat() * 6.283f; m.ph3 = RANDOM.nextFloat() * 6.283f;
        m.twinkle = RANDOM.nextFloat() * 6.283f;
        return m;
    }

    private static Mote newDrifter(MinecraftClient client,float now,int style) {
        boolean rising=style==HEARTS;
        Mote m=around(client,now,1.8,rising ? 8 : 11,rising ? .18 : 2.3,rising ? 1.6 : 5.6);
        m.life=6f+RANDOM.nextFloat()*4f;
        m.vx=.08f+RANDOM.nextFloat()*.14f;
        m.vz=(RANDOM.nextFloat()-.5f)*.18f;
        m.vy=rising ? .22f+RANDOM.nextFloat()*.17f : -(float)(m.y0-client.player.getY()+.1)/m.life;
        m.size=(style==SNOW ? .065f : .082f)+RANDOM.nextFloat()*.061f;
        m.f1=.65f+RANDOM.nextFloat()*.65f;
        m.amp=.14f+RANDOM.nextFloat()*.27f;
        return m;
    }

    private static Mote newConstellation(MinecraftClient c, float now) {
        Mote m = around(c, now, 4.0, 11.0, 1.4, 4.2);
        m.vy = 0.03f;
        m.life = 10f + RANDOM.nextFloat() * 3.5f;
        m.f1 = (RANDOM.nextBoolean() ? 1f : -1f) * (0.04f + RANDOM.nextFloat() * 0.04f); // медленный поворот
        int n = 5 + RANDOM.nextInt(3);
        m.pts = new float[n * 4];
        for (int i = 0; i < n; i++) {
            m.pts[i * 4] = (RANDOM.nextFloat() - 0.5f) * 2.6f;
            m.pts[i * 4 + 1] = (RANDOM.nextFloat() - 0.5f) * 1.4f;
            m.pts[i * 4 + 2] = (RANDOM.nextFloat() - 0.5f) * 2.6f;
            m.pts[i * 4 + 3] = 0.03f + RANDOM.nextFloat() * 0.035f;
        }
        // Линии: цепочка «к ближайшей ещё не соединённой» + одна ветка — как настоящие созвездия
        boolean[] used = new boolean[n];
        int[] order = new int[n];
        used[0] = true;
        for (int k = 1; k < n; k++) {
            int prev = order[k - 1], best = -1;
            float bd = Float.MAX_VALUE;
            for (int j = 0; j < n; j++) {
                if (used[j]) continue;
                float d = dist2(m.pts, prev, j);
                if (d < bd) { bd = d; best = j; }
            }
            order[k] = best;
            used[best] = true;
        }
        int branchFrom = order[1 + RANDOM.nextInt(n - 2)], branchTo = -1;
        float bd = Float.MAX_VALUE;
        for (int j = 0; j < n; j++) {
            if (j == branchFrom) continue;
            boolean adjacent = false;
            for (int k = 0; k < n - 1; k++) {
                if ((order[k] == branchFrom && order[k + 1] == j) || (order[k + 1] == branchFrom && order[k] == j)) adjacent = true;
            }
            if (adjacent) continue;
            float d = dist2(m.pts, branchFrom, j);
            if (d < bd) { bd = d; branchTo = j; }
        }
        int links = n - 1 + (branchTo >= 0 ? 1 : 0);
        m.links = new int[links * 2];
        for (int k = 0; k < n - 1; k++) { m.links[k * 2] = order[k]; m.links[k * 2 + 1] = order[k + 1]; }
        if (branchTo >= 0) { m.links[(n - 1) * 2] = branchFrom; m.links[(n - 1) * 2 + 1] = branchTo; }
        return m;
    }

    private static float dist2(float[] p, int a, int b) {
        float dx = p[a * 4] - p[b * 4], dy = p[a * 4 + 1] - p[b * 4 + 1], dz = p[a * 4 + 2] - p[b * 4 + 2];
        return dx * dx + dy * dy + dz * dz;
    }

    private static Mote newFluff(MinecraftClient c, float now) {
        Mote m = around(c, now, 1.5, 13.0, 0.2, 4.0);
        // Ветер общий для всех, медленно поворачивается со временем
        float wind = 0.9f + 0.8f * MathHelper.sin(now * 0.02f);
        float spd = 0.22f + RANDOM.nextFloat() * 0.25f;
        m.vx = MathHelper.cos(wind) * spd;
        m.vz = MathHelper.sin(wind) * spd;
        m.vy = 0.02f + RANDOM.nextFloat() * 0.03f;
        m.life = 12f + RANDOM.nextFloat() * 7f;
        m.size = 0.065f + RANDOM.nextFloat() * 0.035f;
        m.f1 = 0.5f + RANDOM.nextFloat() * 0.5f;
        m.f2 = 0.4f + RANDOM.nextFloat() * 0.5f;
        m.f3 = 0.6f + RANDOM.nextFloat() * 0.6f;
        m.amp = 0.6f + RANDOM.nextFloat() * 0.8f; // скорость вращения
        return m;
    }

    // ================================================================ кадр

    public static void render(WorldRenderContext context) {
        if (!enabled() || MOTES.isEmpty() || lastStyle!=SnowlessClient.CONFIG.getParticleStyle()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;
        var cfg = SnowlessClient.CONFIG;
        MinecraftClient mc = MinecraftClient.getInstance();

        float now = AnimTime.sec();
        Vec3d cam = context.camera().getPos();
        Quaternionf rot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(rot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(rot);
        Vec3d look = Vec3d.fromPolar(context.camera().getPitch(), context.camera().getYaw());
        Matrix4f m = matrices.peek().getPositionMatrix();
        float fov = mc.options.getFov().getValue();
        pxSize = 2f * (float) Math.tan(Math.toRadians(fov) * 0.5) / Math.max(240, mc.getWindow().getFramebufferHeight());

        Ctx c = new Ctx();
        c.m = m; c.right = right; c.up = up; c.look = look; c.cam = cam;
        c.cullBehind = cfg.frustumCulling;
        c.cullFog = cfg.fogCulling && cfg.customFog;
        double fogCut = cfg.getFogCutoffDistance();
        c.fogCutSq = fogCut * fogCut;
        int col = cfg.getParticleColor();
        c.r = (col >> 16) & 0xFF; c.g = (col >> 8) & 0xFF; c.b = col & 0xFF;
        int ca = (cfg.particleColor >>> 24) & 0xFF;
        c.opacity = ca == 0 ? 1f : ca / 255f;
        int style = cfg.getParticleStyle();

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
        try {
            if (style != STARS) RenderSystem.defaultBlendFunc();
            else RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            c.buf = buf;
            boolean any = false;
            for (Mote p : MOTES) {
                float t = age(now, p.born);
                if (t >= p.life) continue;
                any |= switch (style) {
                    case STARS -> drawConstellation(c,p,t);
                    case FLUFF -> drawFluff(c,p,t);
                    default -> drawDrifter(c,p,t,style);
                };
            }
            BuiltBuffer built = buf.endNullable();
            if (built != null) {
                if (any) BufferRenderer.drawWithGlobalProgram(built);
                else built.close();
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /** Общие параметры кадра. Все координаты — относительно камеры. */
    // Render-thread scratch space shared by all motes, never retained by the vertex buffer.
    private static final float[] starPoints=new float[7*3], segment=new float[6], strand=new float[9];
    private static final int[] ribbonAlpha=new int[3];
    private static final float[] ribbonLeft=new float[9], ribbonRight=new float[9];
    private static final Vector3f axisScratch=new Vector3f(), tangent=new Vector3f(), bitangent=new Vector3f();

    private static final class Ctx {
        BufferBuilder buf;
        Matrix4f m;
        Vector3f right, up;
        Vec3d look, cam;
        boolean cullBehind, cullFog;
        double fogCutSq;
        int r, g, b;
        float opacity;
    }

    /** Видимость центра: за камерой и в тумане — нет; возвращает расстояние или -1. */
    private static float visible(Ctx c, float x, float y, float z, float margin) {
        if (c.cullBehind && x * c.look.x + y * c.look.y + z * c.look.z < -margin) return -1f;
        float d2 = x * x + y * y + z * z;
        if (c.cullFog && d2 > c.fogCutSq) return -1f;
        return (float) Math.sqrt(d2);
    }

    private static boolean drawDrifter(Ctx c,Mote p,float t,int style) {
        float sway=t*p.f1+p.ph1;
        float gust=MathHelper.sin(.84f*t+p.ph2)*MathHelper.sin(.39f*t+p.ph3);
        float drift=style==SNOW ? .42f : style==PETALS ? .29f : .07f;
        float x=(float)(p.x0+p.vx*t+p.amp*MathHelper.sin(sway)+drift*gust-c.cam.x);
        float y=(float)(p.y0+p.vy*t+(style==PETALS ? .16f : .055f)*MathHelper.sin(t*1.6f+p.ph2)-c.cam.y);
        float z=(float)(p.z0+p.vz*t+.22f*MathHelper.cos(sway*.78f+p.ph3)-c.cam.z);
        float dist=visible(c,x,y,z,.3f);
        if (dist<=.95f || dist>=19) return false;
        float fade=smooth(0,.9f,t)*smooth(0,1.35f,p.life-t)*smooth(.95f,2.4f,dist)
                *(1-smooth(12,19,dist))*c.opacity;
        if (fade<.02f) return false;
        float angle=style==HEARTS ? .18f*MathHelper.sin(sway)
                : style==PETALS ? p.ph2+t*.72f+.47f*MathHelper.sin(sway) : p.ph2+t*.39f;
        float size=p.size*(style==HEARTS ? 1+.08f*MathHelper.sin(3*t+p.twinkle) : 1);
        float fold=style==PETALS ? .25f+.75f*Math.abs(MathHelper.cos(sway)) : 1;
        float ca=MathHelper.cos(angle)*size, sa=MathHelper.sin(angle)*size;
        int color=AmbientShape.tint(style,(c.r<<16)|(c.g<<8)|c.b,p.ph3*.15915f);
        int r=color>>16&255,g=color>>8&255,b=color&255;
        float glint=.5f+.5f*MathHelper.sin(t*1.9f+p.twinkle);
        int alpha=(int)(fade*(178+40*glint));
        float detail=smooth(2f,3.8f,size/(dist*pxSize));
        if (detail<1f) disc(c,x,y,z,size,r,g,b,Math.round(alpha*(1-detail)),6);
        if (detail<=0f) return true;
        alpha=Math.round(alpha*detail);
        if (style!=PETALS && detail>.01f)
            disc(c,x,y,z,size*1.75f,r,g,b,Math.round(alpha*(.07f+.09f*glint)),8);
        float[] shape=AmbientShape.mesh(style);
        for(int i=0;i<shape.length;i+=2) {
            float u=shape[i]*fold,v=shape[i+1];
            float dx=u*ca-v*sa, dy=u*sa+v*ca;
            float shine=.10f+.28f*v+.12f*u+.13f*glint;
            shine=Math.max(0,shine);
            c.buf.vertex(c.m,x+c.right.x*dx+c.up.x*dy,y+c.right.y*dx+c.up.y*dy,z+c.right.z*dx+c.up.z*dy)
                    .color(lighten(r,shine),lighten(g,shine),lighten(b,shine),alpha);
        }
        return true;
    }

    private static boolean drawConstellation(Ctx c, Mote p, float t) {
        float ox = (float) (p.x0 - c.cam.x), oy = (float) (p.y0 + p.vy * t - c.cam.y), oz = (float) (p.z0 - c.cam.z);
        float dist = visible(c, ox, oy, oz, 2.5f);
        if (dist < 0f) return false;
        float fadeOut = 1f - smooth(p.life - 2.4f, p.life, t);
        float glow = fadeOut * (1f - smooth(16f, 22f, dist)) * smooth(1.0f, 2.5f, dist) * c.opacity;
        if (glow <= 0.01f) return false;
        int n = p.pts.length / 4;
        float ang = p.f1 * t, ca = MathHelper.cos(ang), sa = MathHelper.sin(ang);
        float[] sp = starPoints;
        for (int i = 0; i < n; i++) {
            float x = p.pts[i * 4], z = p.pts[i * 4 + 2];
            sp[i * 3] = ox + x * ca - z * sa;
            sp[i * 3 + 1] = oy + p.pts[i * 4 + 1];
            sp[i * 3 + 2] = oz + x * sa + z * ca;
        }
        int lr = lighten(c.r, 0.5f), lg = lighten(c.g, 0.5f), lb = lighten(c.b, 0.5f);
        // Линии прочерчиваются по очереди, кончик линии — яркое «перо»
        float[] seg = segment;
        int links = p.links.length / 2;
        for (int k = 0; k < links; k++) {
            float st = 1.0f + 0.45f * k;
            float prog = smooth(st, st + 0.6f, t);
            if (prog <= 0f) continue;
            int a = p.links[k * 2], b = p.links[k * 2 + 1];
            seg[0] = sp[a * 3]; seg[1] = sp[a * 3 + 1]; seg[2] = sp[a * 3 + 2];
            seg[3] = MathHelper.lerp(prog, sp[a * 3], sp[b * 3]);
            seg[4] = MathHelper.lerp(prog, sp[a * 3 + 1], sp[b * 3 + 1]);
            seg[5] = MathHelper.lerp(prog, sp[a * 3 + 2], sp[b * 3 + 2]);
            ribbon(c, seg, 2, 0.012f, 0.012f, 0.42f * glow, 0.42f * glow, c.r, c.g, c.b);
            if (prog < 1f) disc(c, seg[3], seg[4], seg[5], 0.06f, lr, lg, lb, Math.round(220 * glow), 8);
        }
        // Звёзды: ореол, четыре луча и ядро; мерцают
        for (int i = 0; i < n; i++) {
            float appear = smooth(0.25f * i, 0.25f * i + 0.7f, t);
            if (appear <= 0f) continue;
            float s = p.pts[i * 4 + 3];
            float tw = 0.65f + 0.35f * MathHelper.sin(t * 3.1f + i * 2.3f + p.twinkle);
            float k = glow * appear;
            float x = sp[i * 3], y = sp[i * 3 + 1], z = sp[i * 3 + 2];
            disc(c, x, y, z, s * 5f, c.r, c.g, c.b, Math.round(45 * k * tw), 10);
            float rotA = t * 0.3f + i;
            sparkle(c, x, y, z, s * 6.5f * tw, s * 0.45f, rotA, lr, lg, lb, Math.round(200 * k * tw));
            sparkle(c, x, y, z, s * 3.0f * tw, s * 0.35f, rotA + 0.785f, lr, lg, lb, Math.round(120 * k * tw));
            disc(c, x, y, z, s, 255, 255, 255, Math.round(255 * k), 8);
        }
        return true;
    }

    /** Четырёхлучевая искра к камере: два тонких ромба крестом. */
    private static void sparkle(Ctx c, float x, float y, float z, float len, float wid, float rot, int r, int g, int b, int a) {
        if (a <= 2) return;
        float cr = MathHelper.cos(rot), sr = MathHelper.sin(rot);
        for (int k = 0; k < 2; k++) {
            float ax = k == 0 ? cr : -sr, ay = k == 0 ? sr : cr;
            float dx = c.right.x * ax + c.up.x * ay, dy = c.right.y * ax + c.up.y * ay, dz = c.right.z * ax + c.up.z * ay;
            float wx = c.right.x * -ay + c.up.x * ax, wy = c.right.y * -ay + c.up.y * ax, wz = c.right.z * -ay + c.up.z * ax;
            for (int s = -1; s <= 1; s += 2) {
                float tx = x + dx * len * s, ty = y + dy * len * s, tz = z + dz * len * s;
                c.buf.vertex(c.m, x + wx * wid, y + wy * wid, z + wz * wid).color(r, g, b, a);
                c.buf.vertex(c.m, x - wx * wid, y - wy * wid, z - wz * wid).color(r, g, b, a);
                c.buf.vertex(c.m, tx, ty, tz).color(r, g, b, 0);
            }
        }
    }

    // ---------------------------------------------------------------- пух одуванчика

    private static boolean drawFluff(Ctx c, Mote p, float t) {
        float x = (float) (p.x0 + p.vx * t + 0.3f * MathHelper.sin(p.f1 * t + p.ph1) - c.cam.x);
        float y = (float) (p.y0 + p.vy * t + 0.22f * MathHelper.sin(p.f3 * t + p.ph3) - c.cam.y);
        float z = (float) (p.z0 + p.vz * t + 0.3f * MathHelper.sin(p.f2 * t + p.ph2) - c.cam.z);
        float dist = visible(c, x, y, z, 0.4f);
        if (dist < 0f) return false;
        float a = smooth(0f, 1.5f, t) * (1f - smooth(p.life - 2f, p.life, t))
                * smooth(0.35f, 0.9f, dist) * (1f - smooth(14f, 19f, dist)) * c.opacity;
        if (a <= 0.01f) return false;
        int wr = lighten(c.r, 0.82f), wg = lighten(c.g, 0.82f), wb = lighten(c.b, 0.82f);

        // Ось зонтика покачивается, сам зонтик медленно вращается вокруг неё
        float ax = 0.35f * MathHelper.sin(1.1f * t + p.ph1), az = 0.35f * MathHelper.sin(0.9f * t + p.ph2);
        Vector3f axis = axisScratch.set(ax, 1f, az).normalize();
        Vector3f e1 = tangent.set(1f, 0f, 0f).fma(-axis.x,axis).normalize();
        Vector3f e2 = bitangent.set(axis).cross(e1);
        float h = p.size * 1.15f;
        float tx = x + axis.x * h, ty = y + axis.y * h, tz = z + axis.z * h;

        if (dist > 6f) {
            // Издалека — мягкий белый комочек и черточка семечка
            disc(c, tx, ty, tz, p.size * 1.1f, wr, wg, wb, Math.round(120 * a), 8);
            float[] st = {x, y, z, tx, ty, tz};
            ribbon(c, st, 2, 0.004f, 0.004f, 0.5f * a, 0.5f * a, 170, 160, 140);
            return true;
        }
        // Семечко и тонкий носик
        float[] seed = {x, y, z, x + axis.x * h * 0.3f, y + axis.y * h * 0.3f, z + axis.z * h * 0.3f};
        ribbon(c, seed, 2, 0.008f, 0.005f, 0.8f * a, 0.8f * a, 150, 125, 95);
        float[] beak = {seed[3], seed[4], seed[5], tx, ty, tz};
        ribbon(c, beak, 2, 0.0025f, 0.0025f, 0.7f * a, 0.7f * a, 230, 225, 210);
        // Хохолок: волоски куполом, кончики чуть провисают
        float spin = t * p.amp + p.ph3;
        int hairs = 14;
        float[] hair = strand;
        for (int k = 0; k < hairs; k++) {
            float ph = spin + k * (float) (Math.PI * 2 / hairs);
            float cp = MathHelper.cos(ph), sp = MathHelper.sin(ph);
            float len = p.size * (0.92f + 0.16f * fract(k * 0.618f));
            float dx = e1.x * cp + e2.x * sp + axis.x * 0.45f;
            float dy = e1.y * cp + e2.y * sp + axis.y * 0.45f;
            float dz = e1.z * cp + e2.z * sp + axis.z * 0.45f;
            float dl = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            dx /= dl; dy /= dl; dz /= dl;
            hair[0] = tx; hair[1] = ty; hair[2] = tz;
            hair[3] = tx + dx * len * 0.5f - axis.x * len * 0.02f;
            hair[4] = ty + dy * len * 0.5f - axis.y * len * 0.02f;
            hair[5] = tz + dz * len * 0.5f - axis.z * len * 0.02f;
            hair[6] = tx + dx * len - axis.x * len * 0.12f;
            hair[7] = ty + dy * len - axis.y * len * 0.12f;
            hair[8] = tz + dz * len - axis.z * len * 0.12f;
            ribbon(c, hair, 3, 0.0022f, 0.0016f, 0.85f * a, 0.35f * a, wr, wg, wb);
            disc(c, hair[6], hair[7], hair[8], 0.006f, wr, wg, wb, Math.round(120 * a), 5);
        }
        disc(c, tx, ty, tz, p.size * 0.9f, wr, wg, wb, Math.round(28 * a), 10);
        return true;
    }

    // ================================================================ примитивы

    /**
     * Мягкая лента к камере по точкам (координаты относительно камеры): яркая середина,
     * прозрачные края. Тоньше пикселя не становится — вместо этого бледнеет.
     */
    private static void ribbon(Ctx c, float[] p, int n, float w0, float w1, float a0, float a1, int r, int g, int b) {
        if (n < 2 || Math.max(a0, a1) <= 0.004f) return;
        float[] lx = ribbonLeft, rx = ribbonRight;
        int[] al = ribbonAlpha;
        for (int i = 0; i < n; i++) {
            int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
            float tx = p[i1 * 3] - p[i0 * 3], ty = p[i1 * 3 + 1] - p[i0 * 3 + 1], tz = p[i1 * 3 + 2] - p[i0 * 3 + 2];
            float vx = p[i * 3], vy = p[i * 3 + 1], vz = p[i * 3 + 2];
            float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
            float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            float s = n == 1 ? 0f : i / (float) (n - 1);
            float w = w0 + (w1 - w0) * s, a = a0 + (a1 - a0) * s;
            float d = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
            float minW = pxSize * d * 1.2f;
            if (w < minW) { a *= w / minW; w = minW; }
            float k = sl < 1e-7f ? 0f : w * 0.5f / sl;
            lx[i * 3] = vx + sx * k; lx[i * 3 + 1] = vy + sy * k; lx[i * 3 + 2] = vz + sz * k;
            rx[i * 3] = vx - sx * k; rx[i * 3 + 1] = vy - sy * k; rx[i * 3 + 2] = vz - sz * k;
            al[i] = Math.round(255f * MathHelper.clamp(a, 0f, 1f));
        }
        BufferBuilder buf = c.buf;
        Matrix4f m = c.m;
        for (int i = 0; i < n - 1; i++) {
            int j = i + 1;
            if (al[i] <= 1 && al[j] <= 1) continue;
            // Левая половина: край → середина
            buf.vertex(m, lx[i * 3], lx[i * 3 + 1], lx[i * 3 + 2]).color(r, g, b, 0);
            buf.vertex(m, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]).color(r, g, b, al[i]);
            buf.vertex(m, p[j * 3], p[j * 3 + 1], p[j * 3 + 2]).color(r, g, b, al[j]);
            buf.vertex(m, lx[i * 3], lx[i * 3 + 1], lx[i * 3 + 2]).color(r, g, b, 0);
            buf.vertex(m, p[j * 3], p[j * 3 + 1], p[j * 3 + 2]).color(r, g, b, al[j]);
            buf.vertex(m, lx[j * 3], lx[j * 3 + 1], lx[j * 3 + 2]).color(r, g, b, 0);
            // Правая половина
            buf.vertex(m, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]).color(r, g, b, al[i]);
            buf.vertex(m, rx[i * 3], rx[i * 3 + 1], rx[i * 3 + 2]).color(r, g, b, 0);
            buf.vertex(m, rx[j * 3], rx[j * 3 + 1], rx[j * 3 + 2]).color(r, g, b, 0);
            buf.vertex(m, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]).color(r, g, b, al[i]);
            buf.vertex(m, rx[j * 3], rx[j * 3 + 1], rx[j * 3 + 2]).color(r, g, b, 0);
            buf.vertex(m, p[j * 3], p[j * 3 + 1], p[j * 3 + 2]).color(r, g, b, al[j]);
        }
    }

    /** Мягкий диск к камере: яркий центр → прозрачный край. */
    private static void disc(Ctx c, float x, float y, float z, float radius, int r, int g, int b, int a, int segs) {
        if (a <= 1 || radius <= 0.0005f) return;
        Vector3f right = c.right, up = c.up;
        float pc = 1f, ps = 0f;
        for (int i = 1; i <= segs; i++) {
            float ang = (float) (Math.PI * 2.0 * i / segs);
            float cs = MathHelper.cos(ang), sn = MathHelper.sin(ang);
            float c0 = pc * radius, s0 = ps * radius, c1 = cs * radius, s1 = sn * radius;
            c.buf.vertex(c.m, x, y, z).color(r, g, b, Math.min(255, a));
            c.buf.vertex(c.m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            c.buf.vertex(c.m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
            pc = cs; ps = sn;
        }
    }

    private static float fract(float v) {
        return v - (float) Math.floor(v);
    }

    private static float smooth(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static int lighten(int c, float k) {
        return Math.min(255, Math.round(c + (255 - c) * k));
    }
}
