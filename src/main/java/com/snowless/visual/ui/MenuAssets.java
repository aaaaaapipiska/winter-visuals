package com.snowless.visual.ui;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

final class MenuAssets {
    private static final Path ROOT=FabricLoader.getInstance().getConfigDir().resolve("snowless");
    private static final Identifier ID=Identifier.of("snowless","menu/background");
    private final List<String> fonts=new ArrayList<>(), backgrounds=new ArrayList<>();
    private String face, backdrop, fontError;
    private NativeImageBackedTexture texture;
    private Decoder decoder;
    private int width,height;

    MenuAssets() { refresh(); }

    private final List<String> skies=new ArrayList<>();
    private final List<String> sprites=new ArrayList<>();
    void openParticles() { Util.getOperatingSystem().open(ROOT.resolve("particles").toFile()); }
    String nextSprite(String name,int step) {
        if(sprites.isEmpty()) return "";
        int at=sprites.indexOf(name);
        return sprites.get(at<0?0:Math.floorMod(at+step,sprites.size()));
    }
    private final List<String> objects=new ArrayList<>(), skins=new ArrayList<>();
    void openWardrobe() { Util.getOperatingSystem().open(ROOT.resolve("cosmetics").toFile()); }
    String nextModel(boolean mesh,String name,int step) {
        var list=mesh?objects:skins;
        return list.get(Math.floorMod(Math.max(0,list.indexOf(name))+step,list.size()));
    }
    void openSky() { Util.getOperatingSystem().open(ROOT.resolve("skies").toFile()); }
    String nextSky(String name,int step) {
        return skies.get(Math.floorMod(Math.max(0,skies.indexOf(name))+step,skies.size()));
    }
    void open() { Util.getOperatingSystem().open(ROOT.toFile()); }

    void refresh() {
        close();
        sprites.clear();
        scan("particles",sprites,".*[.]png");
        objects.clear(); skins.clear();
        objects.add(""); skins.add("");
        scan("cosmetics",objects,".*[.]obj");
        scan("cosmetics",skins,".*[.]png");
        skies.clear();
        skies.add("");
        scan("skies",skies,".*[.](jpg|jpeg|png)");
        fonts.clear();
        backgrounds.clear();
        Collections.addAll(fonts,"","Manrope","Comfortaa");
        backgrounds.add("");
        scan("fonts",fonts,".*[.](ttf|otf)");
        scan("backgrounds",backgrounds,".*[.](jpg|jpeg|png|mp4|webm|mov|mkv|gif)");
    }

    private void scan(String sub,List<String> names,String pattern) {
        try (var files=Files.list(Files.createDirectories(ROOT.resolve(sub)))) {
            files.filter(Files::isRegularFile).map(p->p.getFileName().toString())
                .filter(n->n.toLowerCase(Locale.ROOT).matches(pattern)).sorted().forEach(names::add);
        } catch (IOException e) { log(e); }
    }

    String next(boolean font,String name,int step) {
        var list=font ? fonts : backgrounds;
        return list.get(Math.floorMod(Math.max(0,list.indexOf(name))+step,list.size()));
    }

    String label(boolean font,String name) {
        if (font && fontError!=null) return fontError;
        if (!font && decoder!=null && decoder.error!=null) return decoder.error;
        if (name.isEmpty()) return font ? "Стандарт" : "Мир";
        if (!(font ? fonts : backgrounds).contains(name)) return "Нет файла";
        return name;
    }

    void selectFont(String name) {
        if (Objects.equals(name,face)) return;
        face=name;
        fontError=null;
        try {
            int index=fonts.indexOf(name);
            MenuTypeface.load(index>0 ? name : "clean", index>2 ? ROOT.resolve("fonts").resolve(name) : null);
        } catch (Exception e) { MenuTypeface.clear(); fontError="Ошибка шрифта"; log(e); }
    }

    void draw(DrawContext ctx,String name,float w,float h,float alpha) {
        if (!Objects.equals(name,backdrop)) {
            stop();
            backdrop=name;
            if (backgrounds.contains(name) && !name.isEmpty()) {
                decoder=new Decoder(ROOT.resolve("backgrounds").resolve(name));
                decoder.start();
            }
        }
        if (decoder==null) return;
        BufferedImage frame=decoder.ready.getAndSet(null);
        if (frame!=null) {
            boolean first=texture==null;
            width=frame.getWidth();
            height=frame.getHeight();
            NativeImage img=first ? new NativeImage(NativeImage.Format.RGBA,width,height,false) : texture.getImage();
            int[] row=new int[width];
            for (int y=0;y<height;y++) {
                frame.getRGB(0,y,width,1,row,0,width);
                for (int x=0;x<width;x++) img.setColorArgb(x,y,row[x]);
            }
            if (first) {
                texture=new NativeImageBackedTexture(img);
                MinecraftClient.getInstance().getTextureManager().registerTexture(ID,texture);
            } else texture.upload();
            if (frame.getType()==BufferedImage.TYPE_3BYTE_BGR) decoder.spare.set(frame);
        }
        if (texture==null) return;
        float scale=Math.max(w/width,h/height);
        int dw=(int)Math.ceil(width*scale),dh=(int)Math.ceil(height*scale);
        ctx.drawTexture(RenderLayer::getGuiTextured,ID,Math.round((w-dw)/2),Math.round((h-dh)/2),
                0f,0f,dw,dh,width,height,width,height,GlassUi.applyAlpha(0xffffffff,alpha));
    }

    private void stop() {
        if (decoder!=null) decoder.cancel();
        decoder=null;
        if (texture!=null) MinecraftClient.getInstance().getTextureManager().destroyTexture(ID);
        texture=null;
        backdrop=null;
    }

    void close() {
        stop();
        MenuTypeface.clear();
        face=null;
    }

    private static void log(Exception e) {
        org.slf4j.LoggerFactory.getLogger(MenuAssets.class).warn("Menu asset unavailable",e);
    }

    // Only the most recent image crosses the thread boundary. No audio or network inputs.
    private static final class Decoder extends Thread {
        final Path file;
        final AtomicReference<BufferedImage> ready=new AtomicReference<>();
        final AtomicReference<BufferedImage> spare=new AtomicReference<>();
        volatile Process process;
        volatile String error;

        Decoder(Path path) { super("Snowless menu decoder"); file=path; setDaemon(true); }

        void cancel() {
            interrupt();
            if (process!=null) process.destroyForcibly();
        }

        public void run() {
            try {
                if (file.toString().toLowerCase(Locale.ROOT).matches(".*[.](jpg|jpeg|png)")) {
                    try (var stream=ImageIO.createImageInputStream(file.toFile())) {
                        var reader=ImageIO.getImageReaders(stream).next();
                        try {
                            reader.setInput(stream);
                            int side=Math.max(reader.getWidth(0),reader.getHeight(0));
                            int step=Math.max(1,(side+2559)/2560);
                            var params=reader.getDefaultReadParam();
                            params.setSourceSubsampling(step,step,0,0);
                            ready.set(reader.read(0,params));
                        } finally { reader.dispose(); }
                    }
                    return;
                }
                boolean windows=File.separatorChar==92;
                Path exe=Arrays.stream(System.getenv("PATH").split(File.pathSeparator))
                    .map(Path::of).filter(Path::isAbsolute).map(p->p.resolve(windows?"ffmpeg.exe":"ffmpeg"))
                    .filter(Files::isRegularFile).filter(Files::isExecutable).findFirst().orElse(null);
                if (exe==null) { error="Нужен FFmpeg"; return; }
                process=new ProcessBuilder(exe.toString(),"-nostdin","-loglevel","error","-re","-stream_loop","-1",
                    "-protocol_whitelist","file","-threads","2","-i",file.toString(),"-an","-sn","-vf",
                    "fps=24,scale=960:540:force_original_aspect_ratio=increase,crop=960:540",
                    "-pix_fmt","bgr24","-f","rawvideo","pipe:1")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                if (isInterrupted()) return;
                try (var stream=process.getInputStream()) {
                    BufferedImage next=null;
                    while (!isInterrupted()) {
                        if (next==null) next=spare.getAndSet(null);
                        if (next==null) next=new BufferedImage(960,540,BufferedImage.TYPE_3BYTE_BGR);
                        byte[] bytes=((java.awt.image.DataBufferByte)next.getRaster().getDataBuffer()).getData();
                        if (stream.readNBytes(bytes,0,bytes.length)!=bytes.length)
                            throw new IOException("Incomplete video stream");
                        next=ready.getAndSet(next);
                    }
                }
            } catch (Exception e) {
                if (!isInterrupted()) { error="Ошибка файла"; log(e); }
            } finally { if (process!=null) process.destroyForcibly(); }
        }
    }
}
