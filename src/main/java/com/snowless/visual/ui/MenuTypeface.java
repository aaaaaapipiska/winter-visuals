package com.snowless.visual.ui;

import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

/** Each atlas texel maps to one framebuffer pixel. Keep sizes across slider drags. */
final class MenuTypeface {
    private static final HashMap<Integer,Atlas> sizes=new HashMap<>();
    private static Font baseFont;
    private static float density=1;
    private static final String ALPHABET;
    static {
        var letters=new StringBuilder("ЁёІіЇїЄєҐґ°×·—–…№←→↑↓•«»“”−₽✓★☆∞±²³↔▸◂●○");
        for(char c=32;c<127;c++) letters.append(c);
        for(char c='А';c<='я';c++) letters.append(c);
        ALPHABET=letters.toString();
    }

    private record Glyph(int u,int v,int w,int h,int dx,int dy,float advance) {}
    private record Atlas(Identifier id,int side,HashMap<Character,Glyph> glyphs) {}

    static void clear() {
        for(var atlas:sizes.values()) MinecraftClient.getInstance().getTextureManager().destroyTexture(atlas.id);
        sizes.clear();
        baseFont=null;
    }

    static void load(String name,Path file) throws Exception {
        clear();
        try(InputStream in=file==null ? MenuTypeface.class.getResourceAsStream("/assets/snowless/font/"+name.toLowerCase(Locale.ROOT)+".ttf")
                                      : Files.newInputStream(file)) {
            if(in==null) throw new java.io.FileNotFoundException(name);
            baseFont=Font.createFont(Font.TRUETYPE_FONT,in);
        }
    }

    static void setDensity(float pixelsPerUnit) {
        density=Math.max(.01f,pixelsPerUnit);
    }

    private static Atlas atlas(float scale) {
        int pt=Math.clamp(Math.round(9.5f*scale*density),10,64);
        Atlas result=sizes.get(pt);
        if(result==null) {
            result=rasterize(pt);
            sizes.put(pt,result);
        }
        return result;
    }

    private static Atlas rasterize(int pt) {
        Font primary=baseFont.deriveFont((float)pt);
        Font fallback=new Font(Font.SANS_SERIF,Font.PLAIN,pt);
        // The bundled variable Manrope defaults to its lightest weight in Java2D.
        boolean light=primary.getFamily(Locale.ROOT).toLowerCase(Locale.ROOT).contains("manrope");
        int side=pt<=13?256:pt<=27?512:1024;
        var image=new BufferedImage(side,side,BufferedImage.TYPE_INT_ARGB);
        var g=image.createGraphics();
        var glyphs=new HashMap<Character,Glyph>();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setColor(java.awt.Color.WHITE);
            int x=1,y=1,row=0;
            var frc=g.getFontRenderContext();
            for(int i=0;i<ALPHABET.length();i++) {
                char c=ALPHABET.charAt(i);
                Font face=primary.canDisplay(c)?primary:fallback;
                if(!face.canDisplay(c)) continue;
                var vector=face.createGlyphVector(frc,String.valueOf(c));
                var bounds=vector.getPixelBounds(frc,0,0);
                float advance=vector.getGlyphMetrics(0).getAdvanceX();
                if(advance>pt*2 || bounds.width>pt*2 || bounds.height>pt*2) continue;
                if(x+bounds.width>=side) { x=1; y+=row+2; row=0; }
                if(y+bounds.height>=side) continue;
                g.drawGlyphVector(vector,x-bounds.x,y-bounds.y);
                if(light && face==primary) g.drawGlyphVector(vector,x-bounds.x,y-bounds.y);
                glyphs.put(c,new Glyph(x,y,bounds.width,bounds.height,bounds.x,
                        Math.round(pt*.81f)+bounds.y,advance));
                row=Math.max(row,bounds.height);
                x+=bounds.width+2;
            }
        } finally { g.dispose(); }
        var pixels=new NativeImage(NativeImage.Format.RGBA,side,side,false);
        int[] argb=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for(int i=0;i<argb.length;i++) pixels.setColorArgb(i%side,i/side,argb[i]|0xffffff);
        var texture=new NativeImageBackedTexture(pixels);
        var id=Identifier.of("snowless","menu/typeface_"+pt);
        MinecraftClient.getInstance().getTextureManager().registerTexture(id,texture);
        texture.setFilter(false,false);
        return new Atlas(id,side,glyphs);
    }

    static boolean supports(String text,float scale) {
        if(baseFont==null || text==null || text.isEmpty()) return false;
        var glyphs=atlas(scale).glyphs;
        for(int i=0;i<text.length();i++) if(!glyphs.containsKey(text.charAt(i))) return false;
        return true;
    }

    static float width(String text,float scale) {
        var glyphs=atlas(scale).glyphs;
        float cursor=0;
        for(int i=0;i<text.length();i++) cursor+=glyphs.get(text.charAt(i)).advance;
        return Math.round(cursor)/density;
    }

    static void draw(DrawContext ctx,String text,float x,float y,int color,float scale) {
        var a=atlas(scale);
        var matrices=ctx.getMatrices();
        matrices.push();
        try {
            // GlassUi has already aligned the origin. Round cumulative advances, never individual widths.
            matrices.translate(x,y,0);
            matrices.scale(1/density,1/density,1);
            float cursor=0;
            for(int i=0;i<text.length();i++) {
                var glyph=a.glyphs.get(text.charAt(i));
                if(glyph.w>0 && glyph.h>0) {
                    ctx.drawTexture(RenderLayer::getGuiTextured,a.id,Math.round(cursor)+glyph.dx,glyph.dy,
                            glyph.u,glyph.v,glyph.w,glyph.h,glyph.w,glyph.h,a.side,a.side,color);
                }
                cursor+=glyph.advance;
            }
        } finally { matrices.pop(); }
    }
}
