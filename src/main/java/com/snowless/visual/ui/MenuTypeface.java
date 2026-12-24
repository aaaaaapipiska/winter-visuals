package com.snowless.visual.ui;

import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

/** One raster per selected face. Unsupported strings use Minecraft's existing renderer. */
final class MenuTypeface {
    private static final Identifier ID=Identifier.of("snowless","menu/typeface");
    private static final int CELL=40, SIDE=1024, COLS=SIDE/CELL;
    private static final HashMap<Character,Glyph> glyphs=new HashMap<>();
    private record Glyph(int u,int v,int advance) {}
    private static boolean loaded;

    static void clear() {
        if (loaded) MinecraftClient.getInstance().getTextureManager().destroyTexture(ID);
        loaded=false;
        glyphs.clear();
    }

    static void load(String name, Path file) throws Exception {
        clear();
        if (name.isEmpty()) return;
        Font font;
        try (InputStream in=file==null ? MenuTypeface.class.getResourceAsStream("/assets/snowless/fonts/"+name+".ttf")
                                        : Files.newInputStream(file)) {
            font=Font.createFont(Font.TRUETYPE_FONT,in).deriveFont(26f);
        }
        BufferedImage image=new BufferedImage(SIDE,SIDE,BufferedImage.TYPE_INT_ARGB);
        var g=image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(font);
            g.setColor(java.awt.Color.WHITE);
            var metrics=g.getFontMetrics();
            StringBuilder chars=new StringBuilder("°×·—–…№←→↑↓•«»“”−₽");
            for (char c=32;c<127;c++) chars.append(c);
            for (char c=0x400;c<0x500;c++) chars.append(c);
            for (char c:chars.toString().toCharArray()) {
                if (!font.canDisplay(c)) continue;
                int index=glyphs.size(), u=index%COLS*CELL, v=index/COLS*CELL;
                int advance=metrics.charWidth(c);
                if (advance>36) continue;
                glyphs.put(c,new Glyph(u,v,advance));
                g.drawString(String.valueOf(c),u+3,v+29);
            }
        } finally { g.dispose(); }
        var pixels=new NativeImage(NativeImage.Format.RGBA,SIDE,SIDE,false);
        for (int y=0;y<SIDE;y++) for (int x=0;x<SIDE;x++)
            pixels.setColorArgb(x,y,image.getRGB(x,y)|0xffffff);
        var texture=new NativeImageBackedTexture(pixels);
        MinecraftClient.getInstance().getTextureManager().registerTexture(ID,texture);
        texture.setFilter(true,false);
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
        return w/2.75f;
    }

    static void draw(DrawContext ctx,String s,float x,float y,int color,float scale) {
        var matrices=ctx.getMatrices();
        matrices.push();
        matrices.translate(x,y,0);
        matrices.scale(scale/2.75f,scale/2.75f,1);
        int cursor=-3;
        for (int i=0;i<s.length();i++) {
            var glyph=glyphs.get(s.charAt(i));
            if (s.charAt(i)!=' ') ctx.drawTexture(RenderLayer::getGuiTextured,ID,cursor,-8,
                    glyph.u,glyph.v,CELL,CELL,SIDE,SIDE,color);
            cursor+=glyph.advance;
        }
        matrices.pop();
    }
}
