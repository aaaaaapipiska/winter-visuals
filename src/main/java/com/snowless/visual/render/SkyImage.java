package com.snowless.visual.render;

import java.nio.file.*;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

public final class SkyImage {
    private static String name="";
    private static int texture;
    private static CompletableFuture<Frame> pending;
    private record Frame(int w,int h,java.nio.ByteBuffer pixels) {}

    private static Frame decode(String file) {
        try {
            var dir=FabricLoader.getInstance().getConfigDir().resolve("snowless/skies");
            var path=dir.resolve(file).normalize();
            if (!dir.equals(path.getParent()) || !Files.isRegularFile(path)) return null;
            try(var in=ImageIO.createImageInputStream(path.toFile())) {
                var reader=ImageIO.getImageReaders(in).next();
                try {
                    reader.setInput(in);
                    int step=Math.max(1,(Math.max(reader.getWidth(0),reader.getHeight(0))+4095)/4096);
                    var params=reader.getDefaultReadParam();
                    params.setSourceSubsampling(step,step,0,0);
                    var image=reader.read(0,params);
                    int w=image.getWidth(),h=image.getHeight();
                    var bytes=org.lwjgl.BufferUtils.createByteBuffer(w*h*4);
                    int[] row=new int[w];
                    for(int y=0;y<h;y++) {
                        image.getRGB(0,y,w,1,row,0,w);
                        for(int c:row) bytes.put((byte)(c>>16)).put((byte)(c>>8)).put((byte)c).put((byte)255);
                    }
                    return new Frame(w,h,bytes.flip());
                } finally { reader.dispose(); }
            }
        } catch(Exception e) {
            org.slf4j.LoggerFactory.getLogger(SkyImage.class).warn("Sky panorama unavailable",e);
            return null;
        }
    }

    static int texture(String requested) {
        if (!requested.equals(name)) {
            if (pending!=null && !pending.isDone()) return 0;
            close();
            name=requested;
            if (!requested.isEmpty()) pending=CompletableFuture.supplyAsync(()->decode(requested));
        }
        if (pending!=null && pending.isDone()) {
            var frame=pending.getNow(null);
            pending=null;
            if (frame==null) return 0;
            texture=GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,frame.w,frame.h,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,frame.pixels);
        }
        return texture;
    }

    public static void close() {
        if (texture!=0) GL11.glDeleteTextures(texture);
        texture=0; name=""; pending=null;
    }
}
