package com.snowless.visual.ui;

import com.snowless.visual.config.SnowlessConfig.HudWidgetConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

import static org.lwjgl.glfw.GLFW.*;

/** Fixed physical keys. The legend is independent of the selected menu font and keyboard language. */
final class KeyboardOverlay {
    static final int WIDTH=108, HEIGHT=76;
    private static final int STRIDE=26, TILE=30, SPACE=82;
    private static final int ATLAS_W=116, ATLAS_H=130;
    private static final Identifier ID=Identifier.of("snowless","hud/keyboard");
    private record Key(String label,int code,int other,int col,int row) {
        boolean down(long window) {
            return glfwGetKey(window,code)==GLFW_PRESS || other!=0 && glfwGetKey(window,other)==GLFW_PRESS;
        }
    }
    private static final Key[] KEYS={
        new Key("Q",GLFW_KEY_Q,0,1,0), new Key("W",GLFW_KEY_W,0,2,0), new Key("E",GLFW_KEY_E,0,3,0),
        new Key("SHIFT",GLFW_KEY_LEFT_SHIFT,GLFW_KEY_RIGHT_SHIFT,0,1),
        new Key("A",GLFW_KEY_A,0,1,1), new Key("S",GLFW_KEY_S,0,2,1), new Key("D",GLFW_KEY_D,0,3,1),
        new Key("CTRL",GLFW_KEY_LEFT_CONTROL,GLFW_KEY_RIGHT_CONTROL,0,2),
        new Key("",GLFW_KEY_SPACE,0,1,2)
    };
    private static final float[] press=new float[KEYS.length];
    private static int resolution;

    static void draw(DrawContext ctx,MinecraftClient client,HudWidgetConfig style,float dt,float scale,boolean preview) {
        int density=Math.clamp((int)Math.ceil(client.getWindow().getScaleFactor()*scale),1,8);
        if(density!=resolution) upload(density);
        boolean live=client.isWindowFocused() && (client.currentScreen==null || preview);
        long handle=client.getWindow().getHandle();
        float attack=1-(float)Math.exp(-55*dt), release=1-(float)Math.exp(-23*dt);
        int idle=style.background!=0?style.background:0x4406090D;
        int active=0xE6000000 | (style.iconColor==0?style.getRgb():style.iconColor&0xffffff);
        int text=style.textColor==0?0xfffafafa:style.textColor;
        int edge=style.border==0?0xfaffffff:style.border;
        float opacity=style.getOpacity();
        for(int i=0;i<KEYS.length;i++) {
            Key key=KEYS[i];
            boolean down=live && key.down(handle);
            press[i]=!live?0:down?press[i]+(1-press[i])*attack:press[i]*(1-release);
            int x=key.col*STRIDE, y=key.row*STRIDE;
            boolean space=key.code==GLFW_KEY_SPACE;
            int width=space?SPACE:TILE, u=space?32:0;
            tile(ctx,x,y,width,u,0,GlassUi.applyAlpha(GlassUi.lerpColor(idle,active,press[i]),opacity));
            tile(ctx,x,y,width,u,STRIDE,GlassUi.applyAlpha(edge,opacity));
            if(!space) tile(ctx,x,y,width,x,y+STRIDE*2,GlassUi.applyAlpha(text,opacity));
        }
    }

    private static void tile(DrawContext ctx,int x,int y,int w,int u,int v,int color) {
        int r=resolution;
        ctx.drawTexture(RenderLayer::getGuiTextured,ID,x,y,u*r,v*r,w,24,w*r,24*r,ATLAS_W*r,ATLAS_H*r,color);
    }

    static void close() {
        if(resolution!=0) MinecraftClient.getInstance().getTextureManager().destroyTexture(ID);
        resolution=0;
    }

    private static void upload(int density) {
        BufferedImage image=raster(density);
        int w=image.getWidth(),h=image.getHeight();
        var pixels=new NativeImage(NativeImage.Format.RGBA,w,h,false);
        int[] data=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for(int i=0;i<data.length;i++) pixels.setColorArgb(i%w,i/w,data[i]|0xffffff);
        var texture=new NativeImageBackedTexture(pixels);
        close();
        MinecraftClient.getInstance().getTextureManager().registerTexture(ID,texture);
        texture.setFilter(true,false);
        resolution=density;
    }

    // Two reusable key masks and a separate row for each set of legends.
    private static BufferedImage raster(int density) {
        var image=new BufferedImage(ATLAS_W*density,ATLAS_H*density,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();
        try {
            g.scale(density,density);
            g.setColor(Color.WHITE);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);
            var base=g.getTransform();
            for(int i=0;i<4;i++) {
                g.setTransform(base);
                g.translate(6+(i%2)*32,(i/2)*STRIDE);
                g.shear(-.25,0);
                var shape=new RoundRectangle2D.Float(.55f,.55f,(i%2==0?24:76)-1.1f,22.9f,2.7f,2.7f);
                if(i<2) g.fill(shape);
                else {
                    g.setStroke(new BasicStroke(Math.max(.76f,1f/density)));
                    g.draw(shape);
                }
            }
            for(Key k:KEYS) {
                String s=k.label;
                if(s.isEmpty()) continue;
                g.setTransform(base);
                g.translate(k.col*STRIDE+15,k.row*STRIDE+STRIDE*2+12);
                g.shear(-.25,0);
                double size=s.length()==1?1.06:.79;
                g.scale(size,size);
                g.translate(-2.45*(s.length()-1),0);
                g.setStroke(new BasicStroke(1.16f,BasicStroke.CAP_SQUARE,BasicStroke.JOIN_BEVEL));
                for(int i=0;i<s.length();i++) {
                    glyph(g,s.charAt(i));
                    g.translate(4.9,0);
                }
            }
        } finally { g.dispose(); }
        return image;
    }

    // Condensed single-stroke lettering in a ten-unit cap height.
    private static void glyph(Graphics2D g,char c) {
        switch(c) {
            case 'Q' -> { stroke(g,-1.6f,-5,1.6f,-5,1.6f,5,-1.6f,5,-1.6f,-5); stroke(g,.4f,3.8f,2.4f,5); }
            case 'W' -> stroke(g,-3,-5,-2,5,0,-4,2,5,3,-5);
            case 'E','F' -> {
                stroke(g,-1.4f,5,-1.4f,-5,1.4f,-5); stroke(g,-1.4f,0,.7f,0);
                if(c=='E') stroke(g,-1.4f,5,1.4f,5);
            }
            case 'S' -> stroke(g,1.4f,-3,1.4f,-5,-1.4f,-5,-1.4f,-1,1.4f,1,1.4f,5,-1.4f,5,-1.4f,3);
            case 'H' -> { stroke(g,-1.4f,-5,-1.4f,5); stroke(g,1.4f,-5,1.4f,5); stroke(g,-1.4f,0,1.4f,0); }
            case 'I' -> stroke(g,0,-5,0,5);
            case 'T' -> { stroke(g,-1.5f,-5,1.5f,-5); stroke(g,0,-5,0,5); }
            case 'A' -> { stroke(g,-1.6f,5,-1.6f,-5,1.6f,-5,1.6f,5); stroke(g,-1.6f,1,1.6f,1); }
            case 'D' -> stroke(g,-1.6f,-5,.6f,-5,1.6f,-4,1.6f,4,.6f,5,-1.6f,5,-1.6f,-5);
            case 'C' -> stroke(g,1.4f,-3,1.4f,-5,-1.4f,-5,-1.4f,5,1.4f,5,1.4f,3);
            case 'R' -> { stroke(g,-1.4f,5,-1.4f,-5,1.4f,-5,1.4f,0,-1.4f,0); stroke(g,-.7f,0,1.4f,5); }
            case 'L' -> stroke(g,-1.3f,-5,-1.3f,5,1.3f,5);
        }
    }

    private static void stroke(Graphics2D g,float... points) {
        var path=new Path2D.Float();
        path.moveTo(points[0],points[1]);
        for(int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
        g.draw(path);
    }
}
