package com.snowless.visual.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import org.joml.Matrix4f;

/** Векторные иконки меню: рисуются треугольниками в единичном квадрате [-1..1] (Y вниз). */
public final class Icons {
    private Icons() {}

    /** Пакет треугольников одной иконки — один draw call на иконку. */
    static final class Pen {
        private final BufferBuilder buf;
        private final Matrix4f m;
        private final float cx, cy, s;
        private final float alphaMul;
        private int r, g, b, a;

        Pen(DrawContext ctx, float cx, float cy, float s, int argb, float alphaMul) {
            this.alphaMul = Math.max(0f, Math.min(1f, alphaMul));
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            this.m = ctx.getMatrices().peek().getPositionMatrix();
            this.buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            this.cx = cx; this.cy = cy; this.s = s;
            color(argb);
        }

        Pen color(int argb) {
            a = Math.round(((argb >>> 24) & 0xFF) * alphaMul); r = (argb >>> 16) & 0xFF; g = (argb >>> 8) & 0xFF; b = argb & 0xFF;
            return this;
        }

        private void v(float x, float y, int alpha) {
            buf.vertex(m, cx + x * s, cy + y * s, 0f).color(r, g, b, alpha);
        }

        void tri(float x1, float y1, float x2, float y2, float x3, float y3) {
            v(x1, y1, a); v(x2, y2, a); v(x3, y3, a);
        }

        void triA(float x1, float y1, float a1, float x2, float y2, float a2, float x3, float y3, float a3) {
            v(x1, y1, Math.round(a * a1)); v(x2, y2, Math.round(a * a2)); v(x3, y3, Math.round(a * a3));
        }

        void quad(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4) {
            tri(x1, y1, x2, y2, x3, y3);
            tri(x1, y1, x3, y3, x4, y4);
        }

        void rect(float x, float y, float w, float h) {
            quad(x, y, x + w, y, x + w, y + h, x, y + h);
        }

        void disc(float x, float y, float rad) {
            int seg = 18;
            for (int i = 0; i < seg; i++) {
                double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg;
                tri(x, y, x + (float) Math.cos(a0) * rad, y + (float) Math.sin(a0) * rad,
                        x + (float) Math.cos(a1) * rad, y + (float) Math.sin(a1) * rad);
            }
        }

        void ellipse(float x, float y, float rx, float ry, float rot) {
            int seg = 20;
            float cr = (float) Math.cos(rot), sr = (float) Math.sin(rot);
            for (int i = 0; i < seg; i++) {
                double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg;
                float x0 = (float) Math.cos(a0) * rx, y0 = (float) Math.sin(a0) * ry;
                float x1 = (float) Math.cos(a1) * rx, y1 = (float) Math.sin(a1) * ry;
                tri(x, y, x + x0 * cr - y0 * sr, y + x0 * sr + y0 * cr, x + x1 * cr - y1 * sr, y + x1 * sr + y1 * cr);
            }
        }

        void line(float x1, float y1, float x2, float y2, float w) {
            float dx = x2 - x1, dy = y2 - y1;
            float len = (float) Math.hypot(dx, dy);
            if (len < 1e-4f) return;
            float nx = -dy / len * w * 0.5f, ny = dx / len * w * 0.5f;
            quad(x1 + nx, y1 + ny, x2 + nx, y2 + ny, x2 - nx, y2 - ny, x1 - nx, y1 - ny);
            capDisc(x1, y1, w * 0.5f);
            capDisc(x2, y2, w * 0.5f);
        }

        private void capDisc(float x, float y, float rad) {
            int seg = 8;
            for (int i = 0; i < seg; i++) {
                double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg;
                tri(x, y, x + (float) Math.cos(a0) * rad, y + (float) Math.sin(a0) * rad,
                        x + (float) Math.cos(a1) * rad, y + (float) Math.sin(a1) * rad);
            }
        }

        void polyline(float w, boolean closed, float... xy) {
            int n = xy.length / 2;
            for (int i = 0; i < n - 1; i++) line(xy[i * 2], xy[i * 2 + 1], xy[i * 2 + 2], xy[i * 2 + 3], w);
            if (closed && n > 2) line(xy[n * 2 - 2], xy[n * 2 - 1], xy[0], xy[1], w);
        }

        /** Сужающийся мазок по точкам: ширина и прозрачность плавно меняются от начала к концу. */
        void taper(float[] xy, float w0, float w1, float a0, float a1) {
            int n = xy.length / 2;
            if (n < 2) return;
            float[] lx = new float[n], ly = new float[n], rx = new float[n], ry = new float[n];
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                float dx = xy[i1 * 2] - xy[i0 * 2], dy = xy[i1 * 2 + 1] - xy[i0 * 2 + 1];
                float len = (float) Math.hypot(dx, dy);
                if (len < 1e-5f) len = 1f;
                float t = i / (float) (n - 1);
                float w = (w0 + (w1 - w0) * t) * 0.5f;
                float nx = -dy / len * w, ny = dx / len * w;
                lx[i] = xy[i * 2] + nx; ly[i] = xy[i * 2 + 1] + ny;
                rx[i] = xy[i * 2] - nx; ry[i] = xy[i * 2 + 1] - ny;
            }
            for (int i = 0; i < n - 1; i++) {
                float t0 = i / (float) (n - 1), t1 = (i + 1) / (float) (n - 1);
                float al0 = a0 + (a1 - a0) * t0, al1 = a0 + (a1 - a0) * t1;
                triA(lx[i], ly[i], al0, lx[i + 1], ly[i + 1], al1, rx[i + 1], ry[i + 1], al1);
                triA(lx[i], ly[i], al0, rx[i + 1], ry[i + 1], al1, rx[i], ry[i], al0);
            }
        }

        void ring(float x, float y, float rad, float w) {
            arc(x, y, rad, 0f, (float) (Math.PI * 2), w);
        }

        void arc(float x, float y, float rad, float from, float to, float w) {
            int seg = Math.max(6, Math.round(Math.abs(to - from) / (float) (Math.PI * 2) * 30f));
            float ro = rad + w * 0.5f, ri = Math.max(0f, rad - w * 0.5f);
            for (int i = 0; i < seg; i++) {
                float a0 = from + (to - from) * i / seg, a1 = from + (to - from) * (i + 1) / seg;
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                quad(x + c0 * ro, y + s0 * ro, x + c1 * ro, y + s1 * ro, x + c1 * ri, y + s1 * ri, x + c0 * ri, y + s0 * ri);
            }
        }

        void ellipseRing(float x, float y, float rx, float ry, float rot, float w) {
            int seg = 28;
            float cr = (float) Math.cos(rot), sr = (float) Math.sin(rot);
            float px = 0, py = 0;
            for (int i = 0; i <= seg; i++) {
                double an = Math.PI * 2 * i / seg;
                float ex = (float) Math.cos(an) * rx, ey = (float) Math.sin(an) * ry;
                float qx = x + ex * cr - ey * sr, qy = y + ex * sr + ey * cr;
                if (i > 0) {
                    float dx = qx - px, dy = qy - py;
                    float len = (float) Math.hypot(dx, dy);
                    if (len > 1e-5f) {
                        float nx = -dy / len * w * 0.5f, ny = dx / len * w * 0.5f;
                        quad(px + nx, py + ny, qx + nx, qy + ny, qx - nx, qy - ny, px - nx, py - ny);
                    }
                }
                px = qx; py = qy;
            }
        }

        /** Веер из центра — для звёздчатых многоугольников. */
        void fan(float x, float y, float... xy) {
            int n = xy.length / 2;
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                tri(x, y, xy[i * 2], xy[i * 2 + 1], xy[j * 2], xy[j * 2 + 1]);
            }
        }

        void star(float x, float y, float ro, float ri, int points, float rot) {
            float[] pts = new float[points * 4];
            for (int i = 0; i < points * 2; i++) {
                double an = rot + Math.PI * i / points - Math.PI / 2;
                float rr = (i % 2 == 0) ? ro : ri;
                pts[i * 2] = x + (float) Math.cos(an) * rr;
                pts[i * 2 + 1] = y + (float) Math.sin(an) * rr;
            }
            fan(x, y, pts);
        }

        void rrectOutline(float x, float y, float w, float h, float rad, float lw) {
            line(x + rad, y, x + w - rad, y, lw);
            line(x + rad, y + h, x + w - rad, y + h, lw);
            line(x, y + rad, x, y + h - rad, lw);
            line(x + w, y + rad, x + w, y + h - rad, lw);
            arc(x + rad, y + rad, rad, (float) Math.PI, (float) (Math.PI * 1.5), lw);
            arc(x + w - rad, y + rad, rad, (float) (Math.PI * 1.5), (float) (Math.PI * 2), lw);
            arc(x + w - rad, y + h - rad, rad, 0f, (float) (Math.PI * 0.5), lw);
            arc(x + rad, y + h - rad, rad, (float) (Math.PI * 0.5), (float) Math.PI, lw);
        }

        void end() {
            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ===================== Маленькие глифы для навигации и плиток =====================

    public static void glyph(DrawContext ctx, String id, float cx, float cy, float s, int color, float t) {
        if (((color >>> 24) & 0xFF) <= 2) return;
        Pen p = new Pen(ctx, cx, cy, s, color, 1f);
        float lw = 0.19f;
        switch (id) {
            case "palette" -> {
                p.ring(0, 0, 0.80f, lw);
                p.disc(-0.32f, -0.24f, 0.16f);
                p.disc(0.18f, -0.40f, 0.16f);
                p.disc(0.40f, 0.10f, 0.16f);
                p.disc(-0.12f, 0.38f, 0.12f);
            }
            case "hud" -> {
                p.rrectOutline(-0.9f, -0.72f, 1.8f, 1.44f, 0.28f, lw);
                p.rect(-0.52f, 0.04f, 0.24f, 0.36f);
                p.rect(-0.12f, -0.30f, 0.24f, 0.70f);
                p.rect(0.28f, -0.10f, 0.24f, 0.50f);
            }
            case "swords" -> {
                p.line(-0.72f, 0.72f, 0.66f, -0.66f, lw);
                p.line(0.72f, 0.72f, -0.66f, -0.66f, lw);
                p.line(-0.72f, 0.28f, -0.28f, 0.72f, lw);
                p.line(0.72f, 0.28f, 0.28f, 0.72f, lw);
            }
            case "sword", "hand" -> {
                p.line(-0.52f, 0.52f, 0.72f, -0.72f, lw * 1.2f);
                p.line(-0.66f, 0.14f, -0.14f, 0.66f, lw);
                p.disc(-0.76f, 0.76f, 0.15f);
                if (id.equals("hand")) p.arc(0.0f, 0.0f, 0.92f, (float) (Math.PI * 0.95), (float) (Math.PI * 1.45), lw * 0.7f);
            }
            case "user" -> {
                p.disc(0, -0.40f, 0.34f);
                float[] sh = new float[26];
                for (int i = 0; i <= 12; i++) {
                    double an = Math.PI + Math.PI * i / 12.0;
                    sh[i * 2] = (float) Math.cos(an) * 0.74f;
                    sh[i * 2 + 1] = 0.88f + (float) Math.sin(an) * 0.66f;
                }
                p.fan(0, 0.80f, sh);
            }
            case "crown" -> p.fan(0, 0.32f, -0.78f, 0.58f, 0.78f, 0.58f, 0.84f, -0.52f, 0.40f, -0.04f,
                    0.0f, -0.70f, -0.40f, -0.04f, -0.84f, -0.52f);
            case "globe" -> {
                p.ring(0, 0, 0.82f, lw);
                p.ellipseRing(0, 0, 0.36f, 0.82f, 0f, lw * 0.85f);
                p.line(-0.82f, 0, 0.82f, 0, lw * 0.85f);
            }
            case "cloud" -> cloud(p, 0f, 0.06f, 1f);
            case "rain" -> {
                cloud(p, 0f, -0.22f, 0.9f);
                p.line(-0.42f, 0.50f, -0.54f, 0.86f, lw * 0.8f);
                p.line(0.0f, 0.50f, -0.12f, 0.86f, lw * 0.8f);
                p.line(0.42f, 0.50f, 0.30f, 0.86f, lw * 0.8f);
            }
            case "sun" -> {
                p.disc(0, 0, 0.36f);
                for (int i = 0; i < 8; i++) {
                    double an = Math.PI * 2 * i / 8 + t * 0.4;
                    float c = (float) Math.cos(an), sn = (float) Math.sin(an);
                    p.line(c * 0.58f, sn * 0.58f, c * 0.86f, sn * 0.86f, lw * 0.8f);
                }
            }
            case "moon" -> {
                int seg = 16;
                for (int i = 0; i < seg; i++) {
                    float u0 = i / (float) seg, u1 = (i + 1) / (float) seg;
                    double o0 = Math.PI * (0.35 + 1.3 * u0), o1 = Math.PI * (0.35 + 1.3 * u1);
                    double i0 = Math.PI * (0.42 + 1.16 * u0), i1 = Math.PI * (0.42 + 1.16 * u1);
                    float ox0 = (float) Math.cos(o0) * 0.82f, oy0 = (float) Math.sin(o0) * 0.82f;
                    float ox1 = (float) Math.cos(o1) * 0.82f, oy1 = (float) Math.sin(o1) * 0.82f;
                    float ix0 = 0.30f + (float) Math.cos(i0) * 0.60f, iy0 = (float) Math.sin(i0) * 0.66f;
                    float ix1 = 0.30f + (float) Math.cos(i1) * 0.60f, iy1 = (float) Math.sin(i1) * 0.66f;
                    p.quad(ox0, oy0, ox1, oy1, ix1, iy1, ix0, iy0);
                }
            }
            case "eye" -> {
                p.ellipseRing(0, 0, 0.86f, 0.48f, 0f, lw);
                p.disc(0, 0, 0.26f);
            }
            case "cube", "xray" -> {
                float k = id.equals("xray") ? 0.62f : 1f;
                p.polyline(lw, true, 0, -0.85f * k, 0.75f * k, -0.42f * k, 0.75f * k, 0.42f * k,
                        0, 0.85f * k, -0.75f * k, 0.42f * k, -0.75f * k, -0.42f * k);
                p.line(0, 0, 0, 0.85f * k, lw * 0.85f);
                p.line(0, 0, -0.75f * k, -0.42f * k, lw * 0.85f);
                p.line(0, 0, 0.75f * k, -0.42f * k, lw * 0.85f);
                if (id.equals("xray")) p.ring(0, 0, 0.88f, lw * 0.7f);
            }
            case "fog" -> {
                for (int row = -1; row <= 1; row++) {
                    float[] w = new float[18];
                    for (int i = 0; i < 9; i++) {
                        float x = -0.85f + 1.7f * i / 8f;
                        w[i * 2] = x;
                        w[i * 2 + 1] = row * 0.45f + (float) Math.sin(x * 4.2f + row + t * 1.5f) * 0.10f;
                    }
                    p.taper(w, lw, lw, 1f, 1f);
                }
            }
            case "sparkle" -> {
                p.star(-0.12f, 0.12f, 0.78f, 0.20f, 4, 0f);
                p.star(0.60f, -0.60f, 0.32f, 0.09f, 4, 0f);
            }
            case "contrast" -> {
                p.ring(0, 0, 0.80f, lw);
                float[] half = new float[26];
                for (int i = 0; i <= 12; i++) {
                    double an = -Math.PI / 2 + Math.PI * i / 12.0;
                    half[i * 2] = (float) Math.cos(an) * 0.80f;
                    half[i * 2 + 1] = (float) Math.sin(an) * 0.80f;
                }
                p.fan(0, 0, half);
            }
            case "monitor" -> {
                p.rrectOutline(-0.9f, -0.75f, 1.8f, 1.18f, 0.2f, lw);
                p.line(0, 0.45f, 0, 0.72f, lw);
                p.line(-0.42f, 0.80f, 0.42f, 0.80f, lw);
            }
            case "bolt" -> {
                p.tri(0.28f, -0.95f, -0.56f, 0.16f, 0.14f, 0.16f);
                p.tri(-0.14f, -0.16f, 0.56f, -0.16f, -0.28f, 0.95f);
            }
            case "kill" -> {
                p.ring(0, 0, 0.82f, lw);
                p.line(-0.38f, -0.38f, 0.38f, 0.38f, lw);
                p.line(0.38f, -0.38f, -0.38f, 0.38f, lw);
            }
            case "camera" -> {
                p.rrectOutline(-0.86f, -0.45f, 1.72f, 1.18f, 0.22f, lw);
                p.ring(0, 0.14f, 0.34f, lw);
                p.rect(-0.36f, -0.70f, 0.46f, 0.26f);
            }
            case "grid" -> {
                for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) p.rect(-0.82f + i * 0.58f, -0.82f + j * 0.58f, 0.46f, 0.46f);
            }
            case "arrow" -> {
                p.line(-0.72f, 0.72f, 0.58f, -0.58f, lw);
                p.tri(0.84f, -0.84f, 0.24f, -0.64f, 0.64f, -0.24f);
                p.line(-0.72f, 0.72f, -0.72f, 0.34f, lw * 0.8f);
                p.line(-0.72f, 0.72f, -0.34f, 0.72f, lw * 0.8f);
            }
            case "gear" -> {
                p.ring(0, 0, 0.50f, lw * 1.35f);
                for (int i = 0; i < 8; i++) {
                    double an = Math.PI * 2 * i / 8 + t * 0.3;
                    float c = (float) Math.cos(an), sn = (float) Math.sin(an);
                    p.line(c * 0.62f, sn * 0.62f, c * 0.86f, sn * 0.86f, lw * 1.5f);
                }
            }
            case "key" -> {
                p.rrectOutline(-0.88f, -0.62f, 1.76f, 1.24f, 0.30f, lw);
                p.disc(-0.44f, -0.16f, 0.11f);
                p.disc(0.0f, -0.16f, 0.11f);
                p.disc(0.44f, -0.16f, 0.11f);
                p.line(-0.40f, 0.26f, 0.40f, 0.26f, lw);
            }
            case "code" -> {
                p.polyline(lw, false, -0.34f, -0.55f, -0.84f, 0f, -0.34f, 0.55f);
                p.polyline(lw, false, 0.34f, -0.55f, 0.84f, 0f, 0.34f, 0.55f);
                p.line(0.14f, -0.70f, -0.14f, 0.70f, lw);
            }
            case "heart" -> {
                float[] h = new float[48];
                for (int i = 0; i < 24; i++) {
                    double an = Math.PI * 2 * i / 24;
                    double sn = Math.sin(an);
                    h[i * 2] = (float) (16 * sn * sn * sn / 18.0);
                    h[i * 2 + 1] = (float) (-(13 * Math.cos(an) - 5 * Math.cos(2 * an) - 2 * Math.cos(3 * an) - Math.cos(4 * an)) / 18.0) + 0.05f;
                }
                p.fan(0, 0.05f, h);
            }
            case "crosshair" -> {
                p.ring(0, 0, 0.55f, lw);
                p.line(0, -0.95f, 0, -0.66f, lw);
                p.line(0, 0.95f, 0, 0.66f, lw);
                p.line(-0.95f, 0, -0.66f, 0, lw);
                p.line(0.95f, 0, 0.66f, 0, lw);
                p.disc(0, 0, 0.11f);
            }
            case "target" -> {
                p.ring(0, 0, 0.84f, lw);
                p.ring(0, 0, 0.46f, lw);
                p.disc(0, 0, 0.15f);
            }
            case "burst" -> {
                p.disc(0, 0, 0.20f);
                for (int i = 0; i < 8; i++) {
                    double an = Math.PI * 2 * i / 8;
                    float c = (float) Math.cos(an), sn = (float) Math.sin(an);
                    float len = (i % 2 == 0) ? 0.92f : 0.66f;
                    p.line(c * 0.38f, sn * 0.38f, c * len, sn * len, lw * 0.85f);
                }
            }
            case "swoosh" -> {
                float[] w = new float[24];
                for (int i = 0; i < 12; i++) {
                    float u = i / 11f;
                    w[i * 2] = -0.86f + 1.62f * u;
                    w[i * 2 + 1] = 0.62f - 1.2f * u * u + (float) Math.sin(u * 3.2f + t * 2f) * 0.06f;
                }
                p.taper(w, 0.04f, 0.30f, 0.15f, 1f);
                p.disc(w[22], w[23], 0.17f);
            }
            case "waves" -> {
                p.ellipseRing(0, 0.30f, 0.86f, 0.30f, 0f, lw * 0.85f);
                p.ellipseRing(0, 0.30f, 0.46f, 0.15f, 0f, lw * 0.85f);
                p.disc(0, -0.45f, 0.17f);
            }
            case "steps" -> {
                p.ellipse(-0.36f, 0.30f, 0.20f, 0.34f, -0.2f);
                p.disc(-0.30f, -0.16f, 0.12f);
                p.ellipse(0.36f, -0.12f, 0.20f, 0.34f, 0.2f);
                p.disc(0.30f, -0.58f, 0.12f);
            }
            case "shield" -> p.fan(0, 0, 0, -0.90f, 0.74f, -0.60f, 0.66f, 0.16f, 0, 0.92f, -0.66f, 0.16f, -0.74f, -0.60f);
            case "glow" -> {
                p.ring(0, 0, 0.70f, lw);
                p.ring(0, 0, 0.36f, lw * 0.6f);
                p.star(0.70f, -0.70f, 0.28f, 0.08f, 4, 0f);
            }
            case "window" -> {
                p.rrectOutline(-0.9f, -0.74f, 1.8f, 1.48f, 0.26f, lw);
                p.line(-0.9f, -0.30f, 0.9f, -0.30f, lw * 0.8f);
                p.disc(-0.56f, -0.52f, 0.09f);
                p.disc(-0.28f, -0.52f, 0.09f);
            }
            case "sliders" -> {
                p.line(-0.82f, -0.55f, 0.82f, -0.55f, lw * 0.8f);
                p.line(-0.82f, 0f, 0.82f, 0f, lw * 0.8f);
                p.line(-0.82f, 0.55f, 0.82f, 0.55f, lw * 0.8f);
                p.disc(-0.30f, -0.55f, 0.20f);
                p.disc(0.36f, 0f, 0.20f);
                p.disc(-0.06f, 0.55f, 0.20f);
            }
            case "none" -> {
                p.ring(0, 0, 0.62f, lw);
                p.line(-0.44f, 0.44f, 0.44f, -0.44f, lw);
            }
            case "snow" -> {
                for (int i = 0; i < 3; i++) {
                    double an = Math.PI * i / 3 + Math.PI / 2;
                    float c = (float) Math.cos(an), sn = (float) Math.sin(an);
                    p.line(-c * 0.86f, -sn * 0.86f, c * 0.86f, sn * 0.86f, lw);
                    for (int sgn = -1; sgn <= 1; sgn += 2) {
                        float bx = c * 0.52f * sgn, by = sn * 0.52f * sgn;
                        double a1 = an + (sgn > 0 ? 0 : Math.PI);
                        p.line(bx, by, bx + (float) Math.cos(a1 + 0.7) * 0.26f, by + (float) Math.sin(a1 + 0.7) * 0.26f, lw * 0.8f);
                        p.line(bx, by, bx + (float) Math.cos(a1 - 0.7) * 0.26f, by + (float) Math.sin(a1 - 0.7) * 0.26f, lw * 0.8f);
                    }
                }
            }
            case "search" -> {
                p.ring(-0.16f, -0.16f, 0.52f, lw);
                p.line(0.24f, 0.24f, 0.80f, 0.80f, lw * 1.2f);
            }
            case "close" -> {
                p.line(-0.6f, -0.6f, 0.6f, 0.6f, lw * 1.1f);
                p.line(0.6f, -0.6f, -0.6f, 0.6f, lw * 1.1f);
            }
            case "check" -> p.polyline(lw * 1.3f, false, -0.62f, 0.02f, -0.18f, 0.48f, 0.66f, -0.44f);
            case "chev-l" -> p.polyline(lw * 1.1f, false, 0.28f, -0.62f, -0.30f, 0f, 0.28f, 0.62f);
            case "chev-r" -> p.polyline(lw * 1.1f, false, -0.28f, -0.62f, 0.30f, 0f, -0.28f, 0.62f);
            case "chev-d" -> p.polyline(lw * 1.1f, false, -0.62f, -0.28f, 0f, 0.30f, 0.62f, -0.28f);
            default -> p.disc(0, 0, 0.5f);
        }
        p.end();
    }

    private static void cloud(Pen p, float ox, float oy, float k) {
        p.disc(ox - 0.36f * k, oy + 0.12f * k, 0.34f * k);
        p.disc(ox + 0.04f * k, oy - 0.16f * k, 0.46f * k);
        p.disc(ox + 0.46f * k, oy + 0.14f * k, 0.31f * k);
        p.rect(ox - 0.70f * k, oy + 0.12f * k, 1.16f * k, 0.34f * k);
    }

    // ===================== Крупные иллюстрации плиток косметики =====================

    /** main — цвет предмета, light — подсветка; hover 0..1 оживляет рисунок. */
    public static void cosmeticArt(DrawContext ctx, String kind, float cx, float cy, float s, int main, int light,
                                   float t, float hover, float alpha) {
        if (alpha <= 0.01f) return;
        Pen p = new Pen(ctx, cx, cy, s, main, alpha);
        switch (kind) {
            case "wings" -> {
                float flap = (float) Math.sin(t * (2.0f + hover * 4.0f)) * (0.10f + hover * 0.16f);
                p.color(GlassUi.applyAlpha(light, 0.55f));
                p.ellipse(0, 0.05f, 0.13f, 0.34f, 0f);
                for (int side = -1; side <= 1; side += 2) {
                    for (int k = 0; k < 6; k++) {
                        float ang = -0.55f + k * 0.34f + flap * (1.0f - k * 0.12f);
                        float len = 0.92f - k * 0.10f;
                        float rx = side * 0.14f, ry = -0.12f + k * 0.05f;
                        float tx = rx + side * (float) Math.cos(ang) * len, ty = ry + (float) Math.sin(ang) * len;
                        float mx = (rx + tx) * 0.5f + side * 0.02f, my = (ry + ty) * 0.5f - 0.10f;
                        p.color(k < 2 ? light : main);
                        p.taper(new float[]{rx, ry, mx, my, tx, ty}, 0.24f - k * 0.015f, 0.03f, 1f, 0.75f);
                    }
                }
            }
            case "hat" -> {
                float bob = (float) Math.sin(t * 2.4f) * 0.04f * (0.4f + hover);
                p.color(GlassUi.applyAlpha(light, 0.35f));
                p.ellipse(0, 0.62f, 0.62f, 0.10f, 0f);
                p.color(main);
                p.ellipse(0, 0.30f + bob, 0.84f, 0.17f, 0f);
                p.quad(-0.50f, -0.58f + bob, 0.50f, -0.58f + bob, 0.54f, 0.30f + bob, -0.54f, 0.30f + bob);
                p.ellipse(0, -0.58f + bob, 0.50f, 0.10f, 0f);
                p.color(light);
                p.quad(-0.53f, 0.06f + bob, 0.53f, 0.06f + bob, 0.54f, 0.22f + bob, -0.54f, 0.22f + bob);
                p.color(GlassUi.applyAlpha(0xFFFFFFFF, 0.35f));
                p.quad(-0.40f, -0.50f + bob, -0.30f, -0.50f + bob, -0.30f, 0.02f + bob, -0.40f, 0.02f + bob);
            }
            case "cape" -> {
                p.color(light);
                p.rect(-0.58f, -0.80f, 1.16f, 0.14f);
                int rows = 10;
                for (int i = 0; i < rows; i++) {
                    float u0 = i / (float) rows, u1 = (i + 1) / (float) rows;
                    float y0 = -0.66f + u0 * 1.44f, y1 = -0.66f + u1 * 1.44f;
                    float w0 = 0.52f + u0 * 0.24f, w1 = 0.52f + u1 * 0.24f;
                    float sw0 = (float) Math.sin(t * (1.6f + hover * 3f) + u0 * 3f) * 0.07f * u0;
                    float sw1 = (float) Math.sin(t * (1.6f + hover * 3f) + u1 * 3f) * 0.07f * u1;
                    p.color(GlassUi.lerpColor(main, GlassUi.darken(main, 0.55f) | 0xFF000000, u0));
                    p.quad(-w0 + sw0, y0, w0 + sw0, y0, w1 + sw1, y1, -w1 + sw1, y1);
                }
                p.color(light);
                p.fan(0, -0.04f, 0, -0.26f, 0.18f, -0.04f, 0, 0.18f, -0.18f, -0.04f);
            }
            case "kagune" -> {
                for (int k = 0; k < 4; k++) {
                    int side = (k % 2 == 0) ? 1 : -1;
                    boolean upper = k < 2;
                    float ph = k * 1.7f;
                    float[] pts = new float[24];
                    for (int i = 0; i < 12; i++) {
                        float u = i / 11f;
                        float sway = (float) Math.sin(t * (1.4f + hover * 2.5f) + ph - u * 3f) * 0.10f * u;
                        float x = side * (0.05f + u * (upper ? 0.80f : 0.88f));
                        float y = 0.62f - (upper ? 1.45f : 0.75f) * (float) Math.sin(u * Math.PI * 0.55f) + sway;
                        pts[i * 2] = x + sway * 0.4f;
                        pts[i * 2 + 1] = y;
                    }
                    p.color(upper ? main : GlassUi.darken(main, 0.78f) | 0xFF000000);
                    p.taper(pts, upper ? 0.30f : 0.24f, 0.03f, 1f, 1f);
                    p.color(light);
                    p.disc(pts[22], pts[23], 0.05f);
                }
                p.color(GlassUi.applyAlpha(light, 0.7f));
                p.disc(0, 0.62f, 0.10f);
            }
            case "trail" -> {
                for (int l = 0; l < 3; l++) {
                    float[] pts = new float[28];
                    for (int i = 0; i < 14; i++) {
                        float u = i / 13f;
                        pts[i * 2] = -0.92f + 1.72f * u;
                        pts[i * 2 + 1] = 0.50f - 0.95f * u * u + (l - 1) * 0.18f
                                + (float) Math.sin(u * 4f - t * (2f + hover * 3f) + l) * 0.05f;
                    }
                    p.color(l == 1 ? light : main);
                    p.taper(pts, 0.02f, l == 1 ? 0.22f : 0.12f, 0.0f, 1f);
                }
                p.color(light);
                for (int i = 0; i < 4; i++) {
                    float u = ((t * 0.35f + i * 0.25f) % 1f);
                    float x = -0.70f + u * 1.3f, y = 0.40f - 0.8f * u * u - 0.25f;
                    p.star(x, y, 0.10f * (1f - u * 0.5f), 0.03f, 4, 0f);
                }
            }
            case "sword" -> {
                float sw = hover * (float) Math.sin(t * 3f) * 0.08f;
                p.color(main);
                p.fan(0.10f + sw, -0.10f, -0.30f, 0.30f, -0.20f, 0.40f, 0.80f + sw, -0.62f, 0.86f + sw, -0.86f, 0.62f + sw, -0.80f);
                p.color(light);
                p.line(-0.20f, 0.30f, 0.76f + sw, -0.76f, 0.05f);
                p.color(GlassUi.darken(main, 0.55f) | 0xFF000000);
                p.line(-0.52f, 0.14f, -0.08f, 0.58f, 0.15f);
                p.color(0xFF3A3F52);
                p.line(-0.36f, 0.36f, -0.66f, 0.66f, 0.14f);
                p.color(light);
                p.disc(-0.74f, 0.74f, 0.11f);
            }
            case "armor" -> {
                float bob = (float) Math.sin(t * 2.0f) * 0.03f * (0.5f + hover);
                p.color(main);
                p.fan(0.0f, 0.05f + bob, -0.62f, -0.55f + bob, -0.22f, -0.62f + bob, 0.0f, -0.42f + bob,
                        0.22f, -0.62f + bob, 0.62f, -0.55f + bob, 0.56f, 0.05f + bob, 0.36f, 0.0f + bob,
                        0.36f, 0.66f + bob, -0.36f, 0.66f + bob, -0.36f, 0.0f + bob, -0.56f, 0.05f + bob, -0.62f, -0.55f + bob);
                p.color(GlassUi.darken(main, 0.55f) | 0xFF000000);
                p.line(0.0f, -0.36f + bob, 0.0f, 0.56f + bob, 0.06f);
                p.color(GlassUi.applyAlpha(0xFFFFFFFF, 0.45f));
                p.line(-0.42f, -0.42f + bob, -0.26f, 0.30f + bob, 0.07f);
            }
            case "apple" -> {
                float bob = (float) Math.sin(t * 2.2f) * 0.03f * (0.5f + hover);
                p.color(main);
                p.disc(-0.20f, 0.12f + bob, 0.52f);
                p.disc(0.20f, 0.12f + bob, 0.52f);
                p.disc(0.0f, 0.30f + bob, 0.48f);
                p.color(GlassUi.applyAlpha(0xFFFFFFFF, 0.45f));
                p.ellipse(-0.30f, -0.04f + bob, 0.10f, 0.18f, 0.4f);
                p.color(0xFF6B4A2E);
                p.line(0.0f, -0.32f + bob, 0.06f, -0.62f + bob, 0.08f);
                p.color(0xFF52D08A);
                p.ellipse(0.24f, -0.56f + bob, 0.22f, 0.10f, -0.5f);
            }
            case "particles" -> {
                for (int i = 0; i < 6; i++) {
                    float ph = i * 1.1f;
                    float x = (float) Math.cos(i * 2.39f) * (0.35f + 0.45f * ((i * 3) % 4) / 3f);
                    float y = (float) Math.sin(i * 2.39f) * 0.62f + (float) Math.sin(t * 1.5f + ph) * 0.06f;
                    float tw = 0.65f + 0.35f * (float) Math.sin(t * (2.5f + hover * 3f) + ph);
                    p.color(GlassUi.applyAlpha(i % 2 == 0 ? light : main, 0.55f + 0.45f * tw));
                    if (i % 3 == 0) p.star(x, y, 0.24f * tw + 0.06f, 0.07f, 4, 0f);
                    else if (i % 3 == 1) p.fan(x, y, x, y - 0.18f, x + 0.11f, y, x, y + 0.18f, x - 0.11f, y);
                    else p.disc(x, y, 0.08f);
                }
            }
            default -> p.disc(0, 0, 0.5f);
        }
        p.end();
    }

    // ===================== Превью троп и частиц (анимированные сценки 2D) =====================

    public static void trailPreview(DrawContext ctx, int mode, int shape, float cx, float cy, float s, int main, int light,
                                    float t, float alpha) {
        if (alpha <= 0.01f) return;
        Pen p = new Pen(ctx, cx, cy, s, main, alpha);
        switch (mode) {
            case 0 -> { // Лента: плавная волна с затуханием к хвосту
                float[] pts = new float[40];
                for (int i = 0; i < 20; i++) {
                    float u = i / 19f;
                    pts[i * 2] = -0.92f + 1.8f * u;
                    pts[i * 2 + 1] = 0.25f - 0.45f * u + (float) Math.sin(u * 5f - t * 3f) * 0.16f;
                }
                p.color(main);
                p.taper(pts, 0.02f, 0.34f, 0.0f, 0.95f);
                p.color(light);
                p.taper(pts, 0.01f, 0.10f, 0.0f, 1f);
                p.disc(pts[38], pts[39], 0.10f);
            }
            case 1 -> { // Голограммы: полупрозрачные силуэты отстают по шагам
                for (int i = 0; i < 3; i++) {
                    float x = -0.62f + i * 0.58f + ((t * 0.25f) % 0.58f) - 0.2f;
                    float al = 0.25f + 0.30f * i;
                    p.color(GlassUi.applyAlpha(i == 2 ? light : main, al));
                    p.rect(x - 0.13f, -0.72f, 0.26f, 0.26f);
                    p.rect(x - 0.15f, -0.42f, 0.30f, 0.52f);
                    p.rect(x - 0.15f, 0.12f, 0.13f, 0.52f);
                    p.rect(x + 0.02f, 0.12f, 0.13f, 0.52f);
                }
            }
            case 2 -> { // Частицы выбранной формы осыпаются вдоль пути
                for (int i = 0; i < 9; i++) {
                    float u = ((t * 0.3f + i / 9f) % 1f);
                    float x = 0.85f - u * 1.75f;
                    float y = -0.30f + u * 0.30f + (float) Math.sin(u * 7f + i) * 0.10f + u * u * 0.45f;
                    float sz = 0.16f * (1f - u * 0.6f);
                    p.color(GlassUi.applyAlpha(i % 2 == 0 ? light : main, 1f - u * 0.8f));
                    trailParticle(p, shape, x, y, sz, t + i);
                }
            }
            default -> { // Ветер: тонкие закрученные струи
                for (int l = 0; l < 4; l++) {
                    float[] pts = new float[32];
                    float off = ((t * 0.5f + l * 0.27f) % 1f);
                    for (int i = 0; i < 16; i++) {
                        float u = i / 15f;
                        float x = -0.95f + 1.9f * u;
                        float y = -0.55f + l * 0.36f + (float) Math.sin(u * 6f + off * 6.28f + l) * 0.08f;
                        if (l == 1 && u > 0.6f) {
                            double a = (u - 0.6f) / 0.4f * Math.PI * 1.6;
                            x = 0.20f + (float) Math.sin(a) * 0.26f;
                            y = -0.19f - (float) (1 - Math.cos(a)) * 0.20f;
                        }
                        pts[i * 2] = x;
                        pts[i * 2 + 1] = y;
                    }
                    p.color(l % 2 == 0 ? main : light);
                    p.taper(pts, 0.02f, 0.07f, 0.0f, 0.85f);
                }
            }
        }
        p.end();
    }

    private static void trailParticle(Pen p, int shape, float x, float y, float sz, float t) {
        if (shape == 1) {
            p.star(x, y, sz, sz * 0.42f, 5, t * 0.6f);
        } else if (shape == 2) {
            for (int k = 0; k < 5; k++) {
                double a = Math.PI * 2 * k / 5 + t * 0.4;
                p.disc(x + (float) Math.cos(a) * sz * 0.5f, y + (float) Math.sin(a) * sz * 0.5f, sz * 0.38f);
            }
        } else {
            for (int k = 0; k < 3; k++) {
                double a = Math.PI * k / 3 + t * 0.3;
                float c = (float) Math.cos(a) * sz, sn = (float) Math.sin(a) * sz;
                p.line(x - c, y - sn, x + c, y + sn, sz * 0.28f);
            }
        }
    }

    public static void particlePreview(DrawContext ctx, int style, float cx, float cy, float s, int main, int light,
                                       float t, float alpha) {
        if (alpha <= 0.01f) return;
        Pen p = new Pen(ctx, cx, cy, s, main, alpha);
        if (style == 0) { // Медузы: купол пульсирует, щупальца колышутся
            float c = (float) Math.pow(0.5 + 0.5 * Math.cos(t * 2.4f), 3);
            float bob = (float) Math.sin(t * 2.4f) * 0.05f;
            float rx = 0.46f * (1f - 0.15f * c), ry = 0.36f * (0.8f + 0.2f * c), jy = -0.18f + bob;
            p.color(GlassUi.applyAlpha(main, 0.22f)); p.ellipse(0f, jy, rx * 1.25f, ry * 1.25f, 0f);
            p.color(GlassUi.applyAlpha(main, 0.55f));
            int seg = 14;
            float[] dome = new float[(seg + 1) * 2];
            for (int i = 0; i <= seg; i++) {
                double a = Math.PI + Math.PI * i / seg;
                dome[i * 2] = (float) Math.cos(a) * rx; dome[i * 2 + 1] = jy + (float) Math.sin(a) * ry;
            }
            p.polyline(0.07f, false, dome);
            p.color(GlassUi.applyAlpha(light, 0.9f)); p.line(-rx, jy, rx, jy, 0.06f);
            for (int k = 0; k < 5; k++) {
                float x0 = -rx * 0.8f + k * rx * 0.4f;
                float[] tl = new float[14];
                for (int j = 0; j < 7; j++) {
                    float s2 = j / 6f;
                    tl[j * 2] = x0 + (float) Math.sin(t * 2.2f - s2 * 4.5f + k * 1.7f) * 0.09f * s2;
                    tl[j * 2 + 1] = jy + s2 * (0.85f - 0.15f * c);
                }
                p.color(GlassUi.applyAlpha(main, 0.8f)); p.taper(tl, 0.05f, 0.01f, 1f, 0f);
            }
        } else if (style == 1) { // Духи: огонёк по петле со шлейфом
            int n = 18;
            float[] tr = new float[n * 2];
            for (int k = 0; k < n; k++) {
                float tt = t * 1.4f - k * 0.09f;
                tr[k * 2] = (float) (Math.sin(tt) * 0.62f);
                tr[k * 2 + 1] = (float) (Math.sin(tt * 2f) * 0.38f);
            }
            p.color(GlassUi.applyAlpha(main, 0.75f)); p.taper(tr, 0.16f, 0f, 1f, 0f);
            p.color(GlassUi.applyAlpha(light, 0.9f)); p.taper(tr, 0.06f, 0f, 1f, 0f);
            p.color(GlassUi.applyAlpha(main, 0.25f)); p.disc(tr[0], tr[1], 0.26f);
            p.color(GlassUi.applyAlpha(0xFFFFFFFF, 1f)); p.disc(tr[0], tr[1], 0.07f);
        } else if (style == 2) { // Созвездия: линии прочерчиваются между звёздами
            float[][] st = {{-0.62f, 0.35f}, {-0.25f, -0.05f}, {0.12f, 0.12f}, {0.42f, -0.38f}, {0.66f, 0.05f}, {0.05f, 0.58f}};
            int[][] ln = {{0, 1}, {1, 2}, {2, 3}, {3, 4}, {2, 5}};
            float cyc = (t * 0.5f) % 4f;
            for (int k = 0; k < ln.length; k++) {
                float pr = Math.max(0f, Math.min(1f, (cyc - 0.4f * k) / 0.5f));
                if (pr <= 0f) continue;
                float[] a = st[ln[k][0]], b2 = st[ln[k][1]];
                float ex = a[0] + (b2[0] - a[0]) * pr, ey = a[1] + (b2[1] - a[1]) * pr;
                p.color(GlassUi.applyAlpha(main, 0.6f)); p.line(a[0], a[1], ex, ey, 0.03f);
            }
            for (int i = 0; i < st.length; i++) {
                float tw = 0.6f + 0.4f * (float) Math.sin(t * 3.1f + i * 2.3f);
                float r = 0.13f * tw;
                p.color(GlassUi.applyAlpha(light, 0.9f));
                p.tri(st[i][0] - r, st[i][1], st[i][0], st[i][1] - 0.025f, st[i][0] + r, st[i][1]);
                p.tri(st[i][0] - r, st[i][1], st[i][0], st[i][1] + 0.025f, st[i][0] + r, st[i][1]);
                p.tri(st[i][0], st[i][1] - r, st[i][0] - 0.025f, st[i][1], st[i][0], st[i][1] + r);
                p.tri(st[i][0], st[i][1] - r, st[i][0] + 0.025f, st[i][1], st[i][0], st[i][1] + r);
                p.color(GlassUi.applyAlpha(0xFFFFFFFF, 1f)); p.disc(st[i][0], st[i][1], 0.035f);
            }
        } else { // Пух: зонтик одуванчика плывёт и вращается
            for (int q = 0; q < 2; q++) {
                float ox = q == 0 ? -0.22f : 0.42f, oy = q == 0 ? 0.05f : -0.45f, sc = q == 0 ? 1f : 0.55f;
                ox += (float) Math.sin(t * 0.8f + q * 2f) * 0.08f;
                oy += (float) Math.sin(t * 1.1f + q) * 0.06f;
                float tilt = (float) Math.sin(t * 0.9f + q) * 0.25f;
                float tx = ox + (float) Math.sin(tilt) * 0.42f * sc, ty = oy - (float) Math.cos(tilt) * 0.42f * sc;
                p.color(GlassUi.applyAlpha(0xFFB49A78, 0.9f)); p.line(ox, oy + 0.18f * sc, ox, oy, 0.05f * sc);
                p.color(GlassUi.applyAlpha(0xFFFFFFFF, 0.7f)); p.line(ox, oy, tx, ty, 0.02f * sc);
                for (int k = 0; k < 9; k++) {
                    double a = tilt - Math.PI / 2 + (k - 4) * 0.36 + Math.sin(t * 1.3 + k) * 0.03;
                    float hx = tx + (float) Math.cos(a) * 0.36f * sc, hy = ty + (float) Math.sin(a) * 0.36f * sc;
                    p.color(GlassUi.applyAlpha(light, 0.75f)); p.line(tx, ty, hx, hy, 0.022f * sc);
                    p.color(GlassUi.applyAlpha(0xFFFFFFFF, 0.8f)); p.disc(hx, hy, 0.03f * sc);
                }
            }
        }
        p.end();
    }
}
