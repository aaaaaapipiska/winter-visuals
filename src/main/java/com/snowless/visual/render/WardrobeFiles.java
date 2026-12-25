package com.snowless.visual.render;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** Local OBJ/PNG library. Parsing never follows OBJ material or external file references. */
final class WardrobeFiles {
    private static final Path ROOT=FabricLoader.getInstance().getConfigDir().resolve("snowless/cosmetics");
    private static final LinkedHashMap<String,Entry> cache=new LinkedHashMap<>(16,.75f,true);
    private static final int MAX_VERTICES=90000;
    record Mesh(float[] vertices,int count) {}
    record Picture(int[] pixels,int w,int h) {}

    static final class Entry {
        CompletableFuture<Object> pending;
        NativeImageBackedTexture texture;
        int vao,vbo,count;
        boolean failed;
        void release() {
            if(texture!=null) texture.close();
            if(vao!=0) GL30.glDeleteVertexArrays(vao);
            if(vbo!=0) GL15.glDeleteBuffers(vbo);
        }
        void upload(Object source) {
            if(source instanceof Picture pic) {
                var image=new NativeImage(NativeImage.Format.RGBA,pic.w,pic.h,false);
                for(int y=0;y<pic.h;y++) for(int x=0;x<pic.w;x++)
                    image.setColorArgb(x,y,pic.pixels[y*pic.w+x]);
                texture=new NativeImageBackedTexture(image);
                texture.setFilter(true,false);
            } else if(source instanceof Mesh mesh) {
                int prev=GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
                int array=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
                try {
                    vao=GL30.glGenVertexArrays();
                    vbo=GL15.glGenBuffers();
                    GL30.glBindVertexArray(vao);
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,vbo);
                    GL15.glBufferData(GL15.GL_ARRAY_BUFFER,mesh.vertices,GL15.GL_STATIC_DRAW);
                    for(int i=0;i<3;i++) GL20.glEnableVertexAttribArray(i);
                    GL20.glVertexAttribPointer(0,3,GL11.GL_FLOAT,false,24,0L);
                    GL20.glVertexAttribPointer(1,2,GL11.GL_FLOAT,false,24,12L);
                    GL20.glVertexAttribPointer(2,1,GL11.GL_FLOAT,false,24,20L);
                    count=mesh.count;
                } finally {
                    GL30.glBindVertexArray(prev);
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,array);
                }
            } else failed=true;
        }
    }

    static Entry get(String name) {
        if(name==null || name.isEmpty()) return null;
        Entry entry=cache.get(name);
        if(entry==null) {
            if(cache.size()>=48) {
                var oldest=cache.keySet().iterator().next();
                cache.remove(oldest).release();
            }
            entry=new Entry();
            entry.pending=CompletableFuture.supplyAsync(()->read(name));
            cache.put(name,entry);
        }
        if(entry.pending!=null && entry.pending.isDone()) {
            try { entry.upload(entry.pending.join()); }
            catch(RuntimeException e) { entry.failed=true; }
            entry.pending=null;
        }
        return entry.pending==null && !entry.failed ? entry:null;
    }

    static String label(String name) {
        if(name==null || name.isEmpty()) return "Оригинал";
        Entry e=cache.get(name);
        return e==null?name:e.failed?"Ошибка файла":e.pending!=null?"Загрузка…":name;
    }
    static void clear() {
        cache.values().forEach(Entry::release);
        cache.clear();
    }

    private static Object read(String name) {
        try {
            var path=ROOT.resolve(name).normalize();
            if(!ROOT.equals(path.getParent()) || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                    || Files.size(path)>8*1024*1024) return null;
            String lower=name.toLowerCase(Locale.ROOT);
            if(lower.endsWith(".obj")) return parse(path);
            if(!lower.endsWith(".png")) return null;
            try(var in=ImageIO.createImageInputStream(path.toFile())) {
                var reader=ImageIO.getImageReaders(in).next();
                try {
                    reader.setInput(in);
                    if(!reader.getFormatName().equalsIgnoreCase("png")) return null;
                    int side=Math.max(reader.getWidth(0),reader.getHeight(0));
                    if(side>8192) return null;
                    int step=Math.max(1,(side+1023)/1024);
                    var params=reader.getDefaultReadParam();
                    params.setSourceSubsampling(step,step,0,0);
                    var image=reader.read(0,params);
                    int w=image.getWidth(),h=image.getHeight();
                    return new Picture(image.getRGB(0,0,w,h,null,0,w),w,h);
                } finally { reader.dispose(); }
            }
        } catch(Exception e) {
            org.slf4j.LoggerFactory.getLogger(WardrobeFiles.class).warn("Cannot read cosmetic {}",name,e);
            return null;
        }
    }

    private static float value(String text) {
        float f=Float.parseFloat(text);
        if(!Float.isFinite(f)||Math.abs(f)>100000) throw new IllegalArgumentException();
        return f;
    }
    private static float[] at(List<float[]> list,String token) {
        int n=Integer.parseInt(token);
        return list.get(n<0?list.size()+n:n-1);
    }

    static Mesh parse(Path file) throws java.io.IOException {
        List<float[]> xyz=new ArrayList<>(),uv=new ArrayList<>();
        Map<String,Integer> groups=new HashMap<>();
        float[] data=new float[MAX_VERTICES*6];
        int cursor=0,group=-1;
        float[] low={Float.MAX_VALUE,Float.MAX_VALUE,Float.MAX_VALUE};
        float[] high={-Float.MAX_VALUE,-Float.MAX_VALUE,-Float.MAX_VALUE};
        try(var in=Files.newBufferedReader(file)) {
            String line;
            while((line=in.readLine())!=null) {
                if(line.length()>65536 || xyz.size()+uv.size()>180000) throw new IllegalArgumentException();
                int comment=line.indexOf('#');
                if(comment>=0) line=line.substring(0,comment);
                String[] t=line.strip().split("\\s+");
                switch(t[0]) {
                    case "v" -> xyz.add(new float[]{value(t[1]),value(t[2]),value(t[3])});
                    case "vt" -> uv.add(new float[]{value(t[1]),1-value(t[2])});
                    case "g","usemtl" -> {
                        if(t.length>1) group=groups.computeIfAbsent(t[1],k->groups.size()%3);
                    }
                    case "f" -> {
                        for(int i=2;i+1<t.length;i++) {
                            if(cursor+18>data.length) throw new IllegalArgumentException("OBJ exceeds 30000 triangles");
                            for(int corner=0;corner<3;corner++) {
                                String[] ref=t[corner==0?1:i+corner-1].split("/",-1);
                                float[] v=at(xyz,ref[0]);
                                for(int j=0;j<3;j++) {
                                    low[j]=Math.min(low[j],v[j]);
                                    high[j]=Math.max(high[j],v[j]);
                                    data[cursor++]=v[j];
                                }
                                float[] st=ref.length>1 && !ref[1].isEmpty()?at(uv,ref[1]):null;
                                data[cursor++]=st==null?Float.NaN:st[0];
                                data[cursor++]=st==null?0:st[1];
                                data[cursor++]=group;
                            }
                        }
                    }
                }
            }
        }
        float extent=Math.max(high[0]-low[0],Math.max(high[1]-low[1],high[2]-low[2]));
        if(cursor==0 || extent<1e-6f) throw new IllegalArgumentException("Empty OBJ");
        for(int i=0;i<cursor;i+=6) {
            for(int j=0;j<3;j++) data[i+j]=(data[i+j]-(low[j]+high[j])*.5f)/extent;
            if(Float.isNaN(data[i+3])) {
                data[i+3]=data[i]+.5f;
                data[i+4]=.5f-data[i+1];
            }
            if(groups.size()<2 || data[i+5]<0) data[i+5]=Math.clamp((int)((.5f-data[i+1])*3),0,2);
        }
        return new Mesh(Arrays.copyOf(data,cursor),cursor/6);
    }
}
