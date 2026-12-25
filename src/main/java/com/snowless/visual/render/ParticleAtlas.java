package com.snowless.visual.render;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import com.snowless.visual.config.ParticleProfile;

/** Four columns. The last seven cells are reserved for per-emitter user artwork. */
final class ParticleAtlas {
    static final Identifier ID=Identifier.of("snowless","particle_studio");
    static final int GLOW=4, CUSTOM=5, SIZE=128;
    private static NativeImageBackedTexture atlas;
    private static final Slot[] slots=new Slot[ParticleProfile.COUNT];
    private static boolean dirty;
    private static final class Slot {
        String name;
        CompletableFuture<BufferedImage> load;
        boolean valid;
    }

    private static BufferedImage sprite(int index) {
        var image=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
        if(index==GLOW) {
            for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
                double d=Math.hypot(x-63.5,y-63.5)/62;
                int a=(int)(255*Math.pow(Math.max(0,1-d*d),3));
                image.setRGB(x,y,(a<<24)|0xffffff);
            }
            return image;
        }
        var g=image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.translate(64,64);
            g.scale(59,-59);
            Path2D.Float path=new Path2D.Float();
            if(index==1) {
                for(int i=0;i<10;i++) {
                    double t=i*Math.PI/5, r=i%2==0?1:.45;
                    if(i==0) path.moveTo(0,1); else path.lineTo(r*Math.sin(t),r*Math.cos(t));
                }
                path.closePath();
            } else {
                float[] m=AmbientShape.mesh(index==0?AmbientShape.SNOW:index==2?AmbientShape.HEARTS:AmbientShape.PETALS);
                for(int i=0;i<m.length;i+=6) {
                    path.moveTo(m[i],m[i+1]);
                    path.lineTo(m[i+2],m[i+3]);
                    path.lineTo(m[i+4],m[i+5]);
                    path.closePath();
                }
            }
            g.fill(path);
        } finally { g.dispose(); }
        return image;
    }

    private static BufferedImage read(String name) {
        Path dir=FabricLoader.getInstance().getConfigDir().resolve("snowless/particles");
        try {
            Path path=dir.resolve(name).normalize();
            if(!dir.equals(path.getParent()) || !Files.isRegularFile(path)) return null;
            try(var in=ImageIO.createImageInputStream(path.toFile())) {
                var reader=ImageIO.getImageReaders(in).next();
                try {
                    reader.setInput(in);
                    if(!"png".equalsIgnoreCase(reader.getFormatName())) return null;
                    int side=Math.max(reader.getWidth(0),reader.getHeight(0));
                    if(side>8192) return null;
                    var params=reader.getDefaultReadParam();
                    int step=Math.max(1,side/512);
                    params.setSourceSubsampling(step,step,0,0);
                    var original=reader.read(0,params);
                    var out=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
                    var g=out.createGraphics();
                    try {
                        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                        float k=124f/Math.max(original.getWidth(),original.getHeight());
                        int w=Math.max(1,Math.round(original.getWidth()*k)),h=Math.max(1,Math.round(original.getHeight()*k));
                        g.drawImage(original,(SIZE-w)/2,(SIZE-h)/2,w,h,null);
                    } finally { g.dispose(); }
                    return out;
                } finally { reader.dispose(); }
            }
        } catch(Exception e) { return null; }
    }

    private static void write(NativeImage img,int index,BufferedImage src) {
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++)
            img.setColorArgb(index%4*SIZE+x,index/4*SIZE+y,src.getRGB(x,y));
    }

    static int cell(int source,ParticleProfile p) {
        if(p.shape!=4) return p.shape;
        if(p.png==null || p.png.isEmpty()) return 1;
        Slot slot=slots[source];
        if(slot==null || !p.png.equals(slot.name)) {
            if(slot!=null && slot.load!=null && !slot.load.isDone()) return 1;
            slots[source]=slot=new Slot();
            String name=slot.name=p.png;
            slot.load=CompletableFuture.supplyAsync(()->read(name));
        }
        if(slot.load!=null && slot.load.isDone()) {
            var image=slot.load.getNow(null);
            slot.load=null;
            if(image!=null) {
                write(atlas.getImage(),CUSTOM+source,image);
                dirty=slot.valid=true;
            }
        }
        return slot.valid?CUSTOM+source:1;
    }

    static void prepare() {
        if(atlas!=null) return;
        var image=new NativeImage(NativeImage.Format.RGBA,4*SIZE,4*SIZE,true);
        for(int i=0;i<=GLOW;i++) write(image,i,sprite(i));
        atlas=new NativeImageBackedTexture(image);
        MinecraftClient.getInstance().getTextureManager().registerTexture(ID,atlas);
        atlas.setFilter(true,false);
    }

    static void upload() {
        if(dirty) { atlas.upload(); atlas.setFilter(true,false); dirty=false; }
    }

    static void close() {
        if(atlas!=null) MinecraftClient.getInstance().getTextureManager().destroyTexture(ID);
        atlas=null;
        dirty=false;
        java.util.Arrays.fill(slots,null);
    }
}
