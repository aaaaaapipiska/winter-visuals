package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.GlassUi;
import com.snowless.visual.util.FunEvent;
import com.snowless.visual.util.FunEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.*;
import net.minecraft.item.Items;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector4f;

public final class FunTimeRenderer {
    private static final int N=96;
    private static final float[] X=new float[N+1], Z=new float[N+1];
    private static final Vector4f clip=new Vector4f();
    private static FunEvent projected;
    private static boolean inReach;
    static {
        for(int i=0;i<=N;i++) {
            X[i]=(float)Math.cos(2*Math.PI*i/N);
            Z[i]=(float)Math.sin(2*Math.PI*i/N);
        }
    }

    public static void tick(MinecraftClient mc) {
        inReach=false;
        var p=mc.player;
        if (!SnowlessClient.CONFIG.ftRange || p==null || mc.world==null || !p.isAlive()) return;
        double reach=p.getEntityInteractionRange();
        Vec3d eye=p.getEyePos();
        for (var other:mc.world.getPlayers()) {
            if (other==p || !other.isAlive() || other.isSpectator() || other.isRemoved()) continue;
            if (other.getBoundingBox().squaredMagnitude(eye)<=reach*reach && p.canSee(other)) {
                inReach=true;
                break;
            }
        }
    }

    public static void render(WorldRenderContext ctx) {
        var p=MinecraftClient.getInstance().player;
        projected=FunEvents.marker();
        if (p==null) return;
        var cam=ctx.camera().getPos();
        if (projected!=null) {
            var pos=projected.pos();
            clip.set((float)(pos.x()+.5-cam.x),(float)(pos.y()+1-cam.y),(float)(pos.z()+.5-cam.z),1)
                    .mul(ctx.positionMatrix()).mul(ctx.projectionMatrix());
        }
        if (!SnowlessClient.CONFIG.ftRange || !p.isAlive() || p.isSpectator()) return;
        Vec3d origin=p.getLerpedPos(ctx.tickCounter().getTickDelta(false)).subtract(cam);
        float r=(float)p.getEntityInteractionRange();
        int rgb=inReach?0x4AF592:0xFF4955;
        Matrix4f m=ctx.positionMatrix();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        try {
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            var buf=Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS,VertexFormats.POSITION_COLOR);
            band(buf,m,origin,r-.13f,r-.018f,rgb,0x68_000000|rgb);
            band(buf,m,origin,r-.018f,r+.018f,0xEF_000000|rgb,0xEF_000000|rgb);
            band(buf,m,origin,r+.018f,r+.09f,0x50_000000|rgb,rgb);
            BufferRenderer.drawWithGlobalProgram(buf.end());
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
    private static void band(BufferBuilder b,Matrix4f m,Vec3d o,float inner,float outer,int c1,int c2) {
        float x=(float)o.x,y=(float)o.y+.028f,z=(float)o.z;
        for(int i=0;i<N;i++) {
            b.vertex(m,x+X[i]*inner,y,z+Z[i]*inner).color(c1);
            b.vertex(m,x+X[i]*outer,y,z+Z[i]*outer).color(c2);
            b.vertex(m,x+X[i+1]*outer,y,z+Z[i+1]*outer).color(c2);
            b.vertex(m,x+X[i+1]*inner,y,z+Z[i+1]*inner).color(c1);
        }
    }

    public static void hud(DrawContext ctx) {
        var mc=MinecraftClient.getInstance();
        if (projected==null || mc.player==null || mc.options.hudHidden || projected!=FunEvents.marker()) return;
        var pos=projected.pos();
        int distance=(int)Math.round(mc.player.getPos().distanceTo(new Vec3d(pos.x(),pos.y(),pos.z())));
        String label=projected.name()+" · "+distance+"m";
        int w=ctx.getScaledWindowWidth(),h=ctx.getScaledWindowHeight();
        int half=mc.textRenderer.getWidth(label)/2+16;
        float dx=clip.x*w/2,dy=-clip.y*h/2;
        if (clip.w<=0 && Math.abs(dx)<.01f) dx=1;
        float divisor=Math.max(Math.max(dx==0?0:Math.abs(dx)/Math.max(1,w/2-half-4),
                Math.abs(dy)/Math.max(1,h/2-26)),Math.max(0,clip.w));
        int x=w/2+Math.round(dx/Math.max(.00001f,divisor)),y=h/2+Math.round(dy/Math.max(.00001f,divisor));
        GlassUi.drawRoundedRect(ctx,x-half,y-10,half*2,20,7,0xD509090B);
        GlassUi.drawRoundedOutline(ctx,x-half,y-10,half*2,20,7,1,0x66FFFFFF);
        var icon=switch(projected.name()) {
            case "Вулкан" -> Items.MAGMA_BLOCK;
            case "Маяк убийца","Маяк" -> Items.BEACON;
            case "Варден" -> Items.SCULK_SHRIEKER;
            case "Сундук смерти" -> Items.SKELETON_SKULL;
            case "Метеоритный дождь" -> Items.FIRE_CHARGE;
            case "Мистик" -> Items.ENDER_CHEST;
            default -> Items.CHEST;
        };
        ctx.drawItem(icon.getDefaultStack(),x-half+3,y-8);
        ctx.drawTextWithShadow(mc.textRenderer,label,x-half+22,y-4,0xFFFFFFFF);
    }
}
