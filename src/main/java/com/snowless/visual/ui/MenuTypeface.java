package com.snowless.visual.ui;

import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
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
import org.joml.Matrix4f;

/** One raster per selected face. Unsupported strings use Minecraft's existing renderer. */
final class MenuTypeface {
    private static final Identifier ID=Identifier.of("snowless","menu/typeface");
    private static final int SIDE=1024;
    private static final float TYPICAL_TEXT_SCALE=.70f;
    private static final float MAX_ADVANCE=36.5f;

    private static final HashMap<Character,Glyph> glyphs=new HashMap<>();
    /** Tight atlas rectangle (u,v,w,h), its origin inside the raster cell (dx,dy) and raw advance at the current point size. */
    private record Glyph(int u,int v,int w,int h,int dx,int dy,int advance) {}
    private static Font baseFont;
    private static boolean loaded;
    private static int pointSize=26;
    private static int cellSize=50, pad=3, top=8;

    static void clear() {
        if (loaded) MinecraftClient.getInstance().getTextureManager().destroyTexture(ID);
        loaded=false;
        glyphs.clear();
        baseFont=null;
        pointSize=26;
    }

    static void load(String name, Path file) throws Exception {
        clear();
        if (name.isEmpty()) return;
        try (InputStream in=file==null ? MenuTypeface.class.getResourceAsStream("/assets/snowless/font/"+name.toLowerCase(Locale.ROOT)+".ttf")
                                        : Files.newInputStream(file)) {
            if (in==null) throw new java.io.FileNotFoundException(name);
            baseFont=Font.createFont(Font.TRUETYPE_FONT,in);
        }
    }

    /** Rebuilds the atlas for the current screen density so glyphs stay near 1:1 physical pixels. */
    static void setDensity(float pixelsPerUnit) {
        if (baseFont==null || pixelsPerUnit<=.01f) return;
        int wanted=Math.round(26f*TYPICAL_TEXT_SCALE*pixelsPerUnit/2.75f);
        wanted=Math.max(9,Math.min(32,wanted));
        if (!loaded || wanted!=pointSize) rasterize(wanted);
    }

    private static void rasterize(int pt) {
        float ratio=pt/26f;
        int cell=Math.max(8,(int)Math.ceil(40f*ratio)+1);
        int padding=Math.max(1,Math.round(3f*ratio));
        int topPad=Math.max(2,Math.round(8f*ratio));
        float baseline=topPad+21f*ratio;
        int cols=SIDE/cell;
        int capacity=cols*(SIDE/cell);
        if (cols<=0 || capacity<369) { // keep the whole supported alphabet inside the fixed atlas
            pt=26; ratio=1f; cell=41; padding=3; topPad=8; baseline=29f; cols=SIDE/cell;
        }

        Font font=baseFont.deriveFont((float)pt);
        BufferedImage image=new BufferedImage(SIDE,SIDE,BufferedImage.TYPE_INT_ARGB);
        var g=image.createGraphics();
        HashMap<Character,Glyph> next=new HashMap<>();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(font);
            g.setColor(java.awt.Color.WHITE);
            var metrics=g.getFontMetrics();
            StringBuilder chars=new StringBuilder("°×·—–…№←→↑↓•«»“”−₽");
            for (char c=32;c<127;c++) chars.append(c);
            for (char c=0x400;c<0x500;c++) chars.append(c);
            int[] cellPixels=new int[cell*cell];
            for (char c:chars.toString().toCharArray()) {
                if (!font.canDisplay(c)) continue;
                int advance=metrics.charWidth(c);
                if (advance/ratio>MAX_ADVANCE) continue;
                int index=next.size(), u=index%cols*cell, v=index/cols*cell;
                if (v+cell>SIDE) continue;
                g.drawString(String.valueOf(c),u+padding,v+baseline);
                image.getRGB(u,v,cell,cell,cellPixels,0,cell);
                int minX=cell,minY=cell,maxX=-1,maxY=-1;
                for (int y=0;y<cell;y++) for (int x=0;x<cell;x++) {
                    if ((cellPixels[y*cell+x]>>>24)==0) continue;
                    if (x<minX) minX=x;
                    if (x>maxX) maxX=x;
                    if (y<minY) minY=y;
                    if (y>maxY) maxY=y;
                }
                if (maxX<minX) {
                    next.put(c,new Glyph(u,v,0,0,padding,topPad,advance));
                    continue;
                }
                int x0=Math.max(0,minX-1), y0=Math.max(0,minY-1);
                int x1=Math.min(cell-1,maxX+1), y1=Math.min(cell-1,maxY+1);
                next.put(c,new Glyph(u+x0,v+y0,x1-x0+1,y1-y0+1,x0,y0,advance));
            }
        } finally { g.dispose(); }

        var pixels=new NativeImage(NativeImage.Format.RGBA,SIDE,SIDE,false);
        for (int y=0;y<SIDE;y++) for (int x=0;x<SIDE;x++)
            pixels.setColorArgb(x,y,image.getRGB(x,y)|0xffffff);
        if (loaded) MinecraftClient.getInstance().getTextureManager().destroyTexture(ID);
        var texture=new NativeImageBackedTexture(pixels);
        MinecraftClient.getInstance().getTextureManager().registerTexture(ID,texture);
        texture.setFilter(true,false);

        glyphs.clear();
        glyphs.putAll(next);
        pointSize=pt;
        cellSize=cell;
        pad=padding;
        top=topPad;
        loaded=true;
    }

    static boolean supports(String text) {
        if (!loaded || text==null) return false;
        for (int i=0;i<text.length();i++) if (!glyphs.containsKey(text.charAt(i))) return false;
        return true;
    }

    static float width(String s) {
        int w=0;
        for (int i=0;i<s.length();i++) w+=glyphs.get(s.charAt(i)).advance;
        return w*(26f/pointSize)/2.75f;
    }

    static void draw(DrawContext ctx,String s,float x,float y,int color,float scale) {
        float norm=26f/pointSize;
        double gs=MinecraftClient.getInstance().getWindow().getScaleFactor();
        var matrices=ctx.getMatrices();
        matrices.push();
        matrices.translate(x,y,0);
        float k=scale/2.75f*norm;
        matrices.scale(k,k,1);
        Matrix4f m=matrices.peek().getPositionMatrix();
        float ax=m.m00()*(float)gs, ay=m.m11()*(float)gs;
        float ox=m.m30()*(float)gs, oy=m.m31()*(float)gs;
        boolean snap=gs>0 && Math.abs(m.m01())<1e-4f && Math.abs(m.m10())<1e-4f && ax>1e-4f && ay>1e-4f;
        int cursor=-pad;
        for (int i=0;i<s.length();i++) {
            var glyph=glyphs.get(s.charAt(i));
            if (glyph.w>0) {
                int gx=cursor+glyph.dx, gy=-top+glyph.dy;
                if (snap) { // привязываем каждый глиф к физическому пикселю: буквы не «плывут» при анимации панели
                    gx=Math.round((Math.round(ox+ax*gx)-ox)/ax);
                    gy=Math.round((Math.round(oy+ay*gy)-oy)/ay);
                }
                ctx.drawTexture(RenderLayer::getGuiTextured,ID,gx,gy,glyph.u,glyph.v,glyph.w,glyph.h,glyph.w,glyph.h,SIDE,SIDE,color);
            }
            cursor+=glyph.advance;
        }
        matrices.pop();
    }
}
