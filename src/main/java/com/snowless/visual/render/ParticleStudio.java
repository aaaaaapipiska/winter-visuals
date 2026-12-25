package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.ParticleProfile;
import com.snowless.visual.ui.GlassUi;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.*;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.Random;
import static com.snowless.visual.config.ParticleProfile.*;

public final class ParticleStudio {
    private static final Random random=new Random();
    private static final ArrayList<Dot> dots=new ArrayList<>(384);
    private static final int[] counts=new int[COUNT], cells=new int[COUNT];
    private static final Vector3f right=new Vector3f(), up=new Vector3f();
    private static Object world;
    private static final class Dot {
        int source,age,choice;
        boolean preview,rest;
        ParticleProfile profile;
        double x,y,z,px,py,pz;
        float phase,radial,vertical,fall;
    }

    public static void reload() { ParticleAtlas.close(); }
    public static void reset() {
        world=null;
        dots.clear();
        java.util.Arrays.fill(counts,0);
    }
    public static boolean custom(int source) {
        var c=SnowlessClient.CONFIG;
        return c!=null && ParticleProfile.active(c,source) && c.particles(source).enabled;
    }

    public static void preview(int source) {
        var mc=MinecraftClient.getInstance();
        if(mc.player==null) return;
        var cam=mc.gameRenderer.getCamera();
        var v=cam.getRotation().transform(new Vector3f(-1.1f,0,-2.3f));
        burst(source,cam.getPos().add(v.x,v.y,v.z),18,true);
    }

    static void emit(int source,Vec3d origin,int amount) {
        if(custom(source)) burst(source,origin,amount,false);
    }

    private static int limit(ParticleProfile p) {
        return Math.clamp(Math.round(p.limit*SnowlessClient.perfScale()),1,160);
    }

    private static void burst(int source,Vec3d origin,int amount,boolean preview) {
        var mc=MinecraftClient.getInstance();
        if(mc.world==null || mc.player==null) return;
        if(world!=mc.world) { reset(); world=mc.world; }
        var p=SnowlessClient.CONFIG.particles(source);
        if(!preview && mc.player.squaredDistanceTo(origin)>p.distance*p.distance) return;
        int max=limit(p);
        if(preview) {
            for(int i=dots.size()-1;i>=0 && counts[source]+amount>max;i--)
                if(dots.get(i).source==source) { dots.remove(i); counts[source]--; }
        }
        int total=Math.min(Math.min(amount,max-counts[source]),384-dots.size());
        for(int i=0;i<total;i++) {
            Dot d=new Dot();
            d.profile=p; d.source=source; d.preview=preview;
            d.phase=random.nextFloat()*6.283185f;
            float radius=source==WORLD && !preview ? 1.8f+random.nextFloat()*Math.min(14,p.distance*.65f) : random.nextFloat()*.19f;
            d.x=d.px=origin.x+MathHelper.cos(d.phase)*radius;
            d.z=d.pz=origin.z+MathHelper.sin(d.phase)*radius;
            d.y=d.py=origin.y+(source==WORLD && !preview ? .5+random.nextDouble()*(p.motion==1?5:2.5) : random.nextDouble()*.24);
            d.radial=.45f+random.nextFloat()*.85f;
            d.vertical=random.nextFloat()*1.25f-.25f;
            d.choice=random.nextInt(3);
            counts[source]++;
            dots.add(d);
        }
    }

    public static void tick(MinecraftClient mc) {
        if(mc.world!=world) { reset(); world=mc.world; }
        if(mc.world==null || mc.player==null || mc.isPaused()) return;
        var cfg=SnowlessClient.CONFIG;
        double yaw=Math.toRadians(cfg.windAngle);
        double windX=Math.cos(yaw)*cfg.getWeatherWind(), windZ=Math.sin(yaw)*cfg.getWeatherWind();
        for(int i=dots.size()-1;i>=0;i--) {
            Dot d=dots.get(i);
            var p=d.profile;
            if(++d.age>=(p.fadeIn+p.hold+p.fadeOut)*20 || counts[d.source]>limit(p)
                    || (!d.preview && (!p.enabled || !ParticleProfile.active(cfg,d.source)))
                    || cfg.particles(d.source)!=p
                    || mc.gameRenderer.getCamera().getPos().squaredDistanceTo(d.x,d.y,d.z)>p.distance*p.distance) {
                counts[d.source]--;
                dots.remove(i);
                continue;
            }
            d.px=d.x; d.py=d.y; d.pz=d.z;
            if(d.rest) continue;
            float t=d.age*.05f*p.speed, a=d.phase+t*2.7f;
            float vx,vy,vz;
            switch(p.motion) {
                case 0 -> { vx=-MathHelper.sin(a)*d.radial; vz=MathHelper.cos(a)*d.radial; vy=.58f; }
                case 1 -> { vx=.24f*MathHelper.sin(a); vz=.15f*MathHelper.cos(a); vy=-d.radial; }
                case 2 -> { vx=.16f*MathHelper.cos(a); vz=.13f*MathHelper.sin(a); vy=.22f*MathHelper.cos(a*.7f); }
                default -> { vx=MathHelper.cos(d.phase)*d.radial; vz=MathHelper.sin(d.phase)*d.radial; vy=d.vertical; }
            }
            d.fall+=p.gravity*.05f;
            d.x+=(vx*p.speed+windX*p.wind)*.05;
            d.y+=(vy*p.speed-d.fall)*.05;
            d.z+=(vz*p.speed+windZ*p.wind)*.05;
            if(p.collision) {
                var hit=mc.world.raycast(new RaycastContext(new Vec3d(d.px,d.py,d.pz),new Vec3d(d.x,d.y,d.z),
                        RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,mc.player));
                if(hit.getType()==HitResult.Type.BLOCK) {
                    var n=hit.getSide();
                    d.x=hit.getPos().x+n.getOffsetX()*.025;
                    d.y=hit.getPos().y+n.getOffsetY()*.025;
                    d.z=hit.getPos().z+n.getOffsetZ()*.025;
                    d.rest=true;
                }
            }
        }
        if(custom(WORLD)) emit(WORLD,mc.player.getPos(),4);
        if(custom(TRAIL) && mc.player.getVelocity().horizontalLengthSquared()>.0004)
            emit(TRAIL,mc.player.getPos().add(0,.72,0),2);
    }

    private static float smooth(float x) {
        x=Math.clamp(x,0f,1f);
        return x*x*(3-2*x);
    }

    public static void render(WorldRenderContext ctx) {
        if(dots.isEmpty() || ctx.matrixStack()==null || ctx.world()!=world) return;
        ParticleAtlas.prepare();
        java.util.Arrays.fill(cells,-1);
        for(Dot d:dots) if(cells[d.source]<0) cells[d.source]=ParticleAtlas.cell(d.source,d.profile);
        ParticleAtlas.upload();
        var camera=ctx.camera();
        var cam=camera.getPos();
        right.set(1,0,0).rotate(camera.getRotation());
        up.set(0,1,0).rotate(camera.getRotation());
        var m=ctx.matrixStack().peek().getPositionMatrix();
        float partial=ctx.tickCounter().getTickDelta(false);
        int previous=RenderSystem.getShaderTexture(0);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        try {
            RenderSystem.setShader(ShaderProgramKeys.POSITION_TEX_COLOR);
            RenderSystem.setShaderTexture(0,ParticleAtlas.ID);
            var b=Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS,VertexFormats.POSITION_TEXTURE_COLOR);
            for(Dot d:dots) {
                var p=d.profile;
                float x=(float)(MathHelper.lerp(partial,d.px,d.x)-cam.x);
                float y=(float)(MathHelper.lerp(partial,d.py,d.y)-cam.y);
                float z=(float)(MathHelper.lerp(partial,d.pz,d.z)-cam.z);
                float distance=(float)Math.sqrt(x*x+y*y+z*z);
                if(distance>p.distance || distance<.38f) continue;
                float t=(d.age+partial)*.05f, life=p.fadeIn+p.hold+p.fadeOut;
                float alpha=smooth(t/Math.max(.001f,p.fadeIn))*smooth((life-t)/Math.max(.001f,p.fadeOut))
                        *smooth((p.distance-distance)/Math.min(3f,p.distance*.25f))*smooth((distance-.38f)/.5f);
                if(alpha<.005f) continue;
                int color=switch(p.colorMode) {
                    case 1 -> GlassUi.lerpColor(p.first,p.second,t/life);
                    case 2 -> d.choice==0?p.first:d.choice==1?p.second:p.third;
                    default -> p.first;
                };
                float size=p.size*(.8f+.22f*d.radial);
                float glow=p.glow*(1-p.pulse*(.5f+.5f*MathHelper.sin(t*5+d.phase)));
                if(glow>.005f) quad(b,m,x,y,z,size*p.glowSize,ParticleAtlas.GLOW,GlassUi.applyAlpha(color,alpha*glow));
                quad(b,m,x,y,z,size,cells[d.source],GlassUi.applyAlpha(color,alpha));
            }
            var mesh=b.endNullable();
            if(mesh!=null) BufferRenderer.drawWithGlobalProgram(mesh);
        } finally {
            RenderSystem.setShaderTexture(0,previous);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void quad(BufferBuilder b,Matrix4f m,float x,float y,float z,float r,int tile,int color) {
        for(int i=0;i<4;i++) {
            int u=i==1 || i==2?1:0, v=i>=2?1:0;
            float dx=(u*2-1)*r, dy=(1-v*2)*r;
            b.vertex(m,x+right.x*dx+up.x*dy,y+right.y*dx+up.y*dy,z+right.z*dx+up.z*dy)
                    .texture((tile%4+u)*.25f,(tile/4+v)*.25f).color(color);
        }
    }
}
