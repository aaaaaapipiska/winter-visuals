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
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.client.world.ClientWorld;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import org.joml.Matrix4f;
import org.joml.Vector4f;

public final class FunTimeRenderer {
    private static final ReachRing ring=new ReachRing();
    private static final ArrayList<Box> surfaces=new ArrayList<>();
    private static WeakReference<ClientWorld> cachedWorld=new WeakReference<>(null);
    private static BlockPos center;
    private static float cachedRadius;
    private static int refresh;
    private static final Vector4f clip=new Vector4f();
    private static FunEvent projected;
    private static boolean inReach;
    private static void collectGround(ClientWorld world, BlockPos pos, float radius) {
        if (cachedWorld.get()==world && pos.equals(center) && radius==cachedRadius && refresh>0) return;
        if (cachedWorld.get()!=world) cachedWorld=new WeakReference<>(world);
        center=pos;
        cachedRadius=radius;
        refresh=4;
        surfaces.clear();
        var cursor=new BlockPos.Mutable();
        int extent=(int)Math.ceil(radius+1.8);
        for (int dx=-extent; dx<=extent; dx++) for (int dz=-extent; dz<=extent; dz++) {
            // Allow for player and surface positions anywhere inside their blocks.
            if (Math.abs(Math.sqrt(dx*dx+dz*dz)-radius)>1.8) continue;
            int x=pos.getX()+dx, z=pos.getZ()+dz;
            if (!world.getChunkManager().isChunkLoaded(x>>4,z>>4)) continue;
            for (int y=pos.getY()+1; y>=pos.getY()-5; y--) {
                cursor.set(x,y,z);
                var state=world.getBlockState(cursor);
                if (state.isAir()) continue;
                var shape=state.getCollisionShape(world,cursor);
                for (Box box:shape.getBoundingBoxes()) {
                    if (y+box.maxY<=pos.getY()+1.5) surfaces.add(box.offset(x,y,z));
                }
                if (y<=pos.getY() && state.isFullCube(world,cursor)) break;
            }
        }
    }

    public static void tick(MinecraftClient mc) {
        inReach=false;
        if (refresh>0) refresh--;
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
        if (ctx.matrixStack()==null) return;
        Vec3d origin=p.getLerpedPos(ctx.tickCounter().getTickDelta(false));
        float r=(float)p.getEntityInteractionRange();
        var cfg=SnowlessClient.CONFIG;
        int color=inReach ? cfg.rangeReady : cfg.rangeIdle;
        float width=Math.min(Math.clamp(cfg.rangeWidth,.5f,3f),r*9f);
        if (r<=.1f || !Float.isFinite(r)) return;
        var world=MinecraftClient.getInstance().world;
        if (world==null) return;
        collectGround(world,BlockPos.ofFloored(origin),r);
        if (surfaces.isEmpty()) return;
        Matrix4f m=ctx.matrixStack().peek().getPositionMatrix();
        RenderSystem.enableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        try {
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            var buf=Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES,VertexFormats.POSITION_COLOR);
            var vertices=new GroundVertices(buf,m,(float)(origin.x-cam.x),(float)(origin.z-cam.z),color,cfg.rangeGradient ? cfg.rangeEnd : color,r);
            for (Box face:surfaces) {
                vertices.y=(float)(face.maxY-cam.y+.004);
                ring.draw(r,width,(float)(face.minX-origin.x),(float)(face.maxX-origin.x),
                        (float)(face.minZ-origin.z),(float)(face.maxZ-origin.z),vertices);
            }
            var mesh=buf.endNullable();
            if (mesh!=null) BufferRenderer.drawWithGlobalProgram(mesh);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static final class GroundVertices implements ReachRing.Sink {
        final BufferBuilder buffer;
        final Matrix4f matrix;
        final float x,z;
        final int color,end;
        final float radius;
        float y;

        GroundVertices(BufferBuilder buffer, Matrix4f matrix, float x, float z, int color, int end, float radius) {
            this.buffer=buffer;
            this.matrix=matrix;
            this.x=x;
            this.z=z;
            this.color=color;
            this.end=end;
            this.radius=radius;
        }

        public void vertex(float dx,float dz,float alpha) {
            int tint=color==end ? color : GlassUi.lerpColor(color,end,.5f+.353553f*(dx+dz)/radius);
            int opacity=Math.round(alpha*(tint>>>24)/255f);
            buffer.vertex(matrix,x+dx,y,z+dz).color((opacity<<24)|(tint&0xFFFFFF));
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
