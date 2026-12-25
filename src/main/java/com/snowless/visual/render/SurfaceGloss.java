package com.snowless.visual.render;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.sound.BlockSoundGroup;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.ByteBuffer;

// Each texture row holds a horizontal strip. Refresh four depth slices per tick.
final class SurfaceGloss {
    private static int texture,x0,y0,z0,strip;
    private static long tick=Long.MIN_VALUE;
    private static java.lang.ref.WeakReference<ClientWorld> previous=new java.lang.ref.WeakReference<>(null);
    private static final ByteBuffer pixels=org.lwjgl.BufferUtils.createByteBuffer(32*32*16);

    static int bind(ClientWorld world,Vec3d cam,int rect) {
        var c=SnowlessClient.CONFIG;
        if(c.stoneGloss==1 && c.woodGloss==1 && c.metalGloss==1 && c.otherGloss==1) {
            org.lwjgl.opengl.GL20.glUniform4f(rect,0,0,0,0);
            return 0;
        }
        var center=BlockPos.ofFloored(cam);
        boolean reset=previous.get()!=world || texture==0 || Math.abs(center.getX()-x0-16)>4
                || Math.abs(center.getZ()-z0-16)>4 || Math.abs(center.getY()-y0-8)>2;
        if(texture==0) texture=GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
        if(reset) {
            previous=new java.lang.ref.WeakReference<>(world);
            x0=center.getX()-16; y0=center.getY()-8; z0=center.getZ()-16;
            strip=0;
        }
        if(reset || tick!=world.getTime()) {
            tick=world.getTime();
            BlockPos.Mutable pos=new BlockPos.Mutable();
            int start=reset?0:strip, end=reset?32:strip+4;
            for(int z=start;z<end;z++) for(int x=0;x<32;x++) {
                boolean loaded=world.getChunkManager().isChunkLoaded((x0+x)>>4,(z0+z)>>4);
                for(int y=0;y<16;y++) {
                    float value=1;
                    if(loaded) {
                        var state=world.getBlockState(pos.set(x0+x,y0+y,z0+z));
                        if(!state.isAir()) {
                            var sound=state.getSoundGroup();
                            if(sound==BlockSoundGroup.METAL || sound==BlockSoundGroup.COPPER ||
                                    sound==BlockSoundGroup.NETHERITE) value=c.metalGloss;
                            else if(state.isIn(BlockTags.AXE_MINEABLE)) value=c.woodGloss;
                            else if(state.isIn(BlockTags.PICKAXE_MINEABLE)) value=c.stoneGloss;
                            else value=c.otherGloss;
                        }
                    }
                    pixels.put((y*32+z)*32+x,(byte)Math.round(value*255));
                }
            }
            strip=end%32;
            if(reset) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL30.GL_R8,32,512,0,GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,pixels);
            } else GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,32,512,GL11.GL_RED,GL11.GL_UNSIGNED_BYTE,pixels);
        }
        org.lwjgl.opengl.GL20.glUniform4f(rect,(float)(cam.x-x0),(float)(cam.y-y0),(float)(cam.z-z0),1);
        return texture;
    }

    static void close() {
        if(texture!=0) GL11.glDeleteTextures(texture);
        texture=0;
    }
}
