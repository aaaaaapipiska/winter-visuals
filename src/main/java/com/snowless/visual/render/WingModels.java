package com.snowless.visual.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.GlUsage;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.resource.Resource;
import net.minecraft.util.Identifier;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Модели крыльев из models_in/wings, сконвертированные в assets/snowless/wings/*.bin.
 * Геометрия загружается в видеопамять один раз (VertexBuffer) и дальше только рисуется
 * с матрицами суставов — покадровой пересборки нет, поэтому даже 28k треугольников почти
 * не стоят FPS.
 *
 * Формат: "SWNG", версия, число частей; по 2 стороны × 2 шарнира (локоть, кисть) xyz;
 * части: сторона (-1/1), сегмент (0 плечо, 1 локоть, 2 кисть), номер текстуры, число вершин,
 * вершины: xyz (float16), uv (float32), rgb (байты, запечённый свет и цвет материала).
 */
public final class WingModels {
    /** Стиль из меню → файл модели (0 — без крыльев). */
    private static final String[] IDS = {null, "angel", "seraph", "demon"};

    public static final class Part {
        final VertexBuffer vb;
        final Identifier texture;
        final int side, seg;

        Part(VertexBuffer vb, Identifier texture, int side, int seg) {
            this.vb = vb; this.texture = texture; this.side = side; this.seg = seg;
        }
    }

    public static final class Model {
        final List<Part> parts = new ArrayList<>();
        /** [0] левое, [1] правое крыло: локоть xyz, кисть xyz — относительно корня крыла. */
        final float[][] pivots = new float[2][6];
    }

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("snowless-wings");
    private static final Model[] CACHE = new Model[IDS.length];
    private static final boolean[] FAILED = new boolean[IDS.length];

    private WingModels() {}

    public static Model get(int style) {
        if (style <= 0 || style >= IDS.length || FAILED[style]) return null;
        if (CACHE[style] == null) {
            try {
                CACHE[style] = load(IDS[style]);
            } catch (Exception e) {
                FAILED[style] = true;
                LOGGER.error("Wings model '{}' failed to load", IDS[style], e);
                return null;
            }
        }
        return CACHE[style];
    }

    private static Model load(String id) throws Exception {
        MinecraftClient mc = MinecraftClient.getInstance();
        Optional<Resource> res = mc.getResourceManager().getResource(Identifier.of("snowless", "wings/" + id + ".bin"));
        if (res.isEmpty()) throw new IllegalStateException("missing wings/" + id + ".bin");
        Model model = new Model();
        try (InputStream raw = res.get().getInputStream();
             DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 1 << 16))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (magic[0] != 'S' || magic[1] != 'W' || magic[2] != 'N' || magic[3] != 'G') throw new IllegalStateException("bad magic");
            int version = in.readInt();
            if (version != 1) throw new IllegalStateException("version " + version);
            int nParts = in.readInt();
            for (int s = 0; s < 2; s++) for (int k = 0; k < 6; k++) model.pivots[s][k] = in.readFloat();

            for (int p = 0; p < nParts; p++) {
                int side = in.readByte();
                int seg = in.readByte();
                int tex = in.readShort();
                int n = in.readInt();
                try (BufferAllocator alloc = new BufferAllocator(Math.max(256, n * VertexFormats.POSITION_TEXTURE_COLOR.getVertexSizeByte()))) {
                    BufferBuilder b = new BufferBuilder(alloc, VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_TEXTURE_COLOR);
                    for (int i = 0; i < n; i++) {
                        float x = Float.float16ToFloat(in.readShort());
                        float y = Float.float16ToFloat(in.readShort());
                        float z = Float.float16ToFloat(in.readShort());
                        float u = in.readFloat(), v = in.readFloat();
                        int r = in.readUnsignedByte(), g = in.readUnsignedByte(), bl = in.readUnsignedByte();
                        b.vertex(x, y, z).texture(u, v).color(r, g, bl, 255);
                    }
                    BuiltBuffer built = b.endNullable();
                    if (built == null) continue;
                    VertexBuffer vb = new VertexBuffer(GlUsage.STATIC_WRITE);
                    vb.bind();
                    vb.upload(built);
                    VertexBuffer.unbind();
                    Identifier texId = Identifier.of("snowless", "textures/wings/" + id + "_" + tex + ".png");
                    model.parts.add(new Part(vb, texId, side, seg));
                }
            }
        }
        // Текстуры уменьшены заранее — линейная фильтрация убирает «шум» перьев на расстоянии
        for (Part part : model.parts) {
            AbstractTexture t = mc.getTextureManager().getTexture(part.texture);
            t.setFilter(true, false);
        }
        return model;
    }
}
