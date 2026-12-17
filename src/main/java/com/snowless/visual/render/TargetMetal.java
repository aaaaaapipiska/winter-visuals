package com.snowless.visual.render;

import net.minecraft.client.render.BufferBuilder;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Render-thread scratch space. Local X points outward, Z follows the orbit. */
final class TargetMetal {
    private static final float TAU = (float) (Math.PI * 2);
    private static final int LINKS = 20, PATH = 16, SIDES = 6;
    private static final Vector3f[] mesh = new Vector3f[PATH * SIDES];
    private static final Vector3f[] normals = new Vector3f[mesh.length];
    private static final Vector3f[] points = new Vector3f[mesh.length];
    private static final int[] colors = new int[mesh.length];
    private static final Matrix4f ring = new Matrix4f(), link = new Matrix4f();
    private static final Vector3f view = new Vector3f(), normal = new Vector3f();
    private static final Vector3f a = new Vector3f(), b = new Vector3f(), c = new Vector3f(), d = new Vector3f();
    private static final int[] steel = new int[256];

    static {
        // Two semicircles joined by straight rails, dimensions in link pitches.
        for (int i = 0; i < PATH; i++) {
            double angle = Math.PI * ((i % 8) / 7.0 + i / 8);
            float y = (float) Math.cos(angle), z = (float) Math.sin(angle);
            for (int j = 0; j < SIDES; j++) {
                int k = i * SIDES + j;
                float r = (float) Math.cos(TAU * j / SIDES);
                normals[k] = new Vector3f((float) Math.sin(TAU * j / SIDES), r * y, r * z);
                mesh[k] = new Vector3f(0, y * 0.235f, z * 0.235f + (i < 8 ? 0.405f : -0.405f))
                        .fma(0.074f, normals[k]);
                points[k] = new Vector3f();
            }
        }
    }

    static void render(BufferBuilder buf, Matrix4f m, boolean chains, float x, float y, float z,
                       float radius, float time, int red, int green, int blue, float alpha, float glow, float hit) {
        float gain = 0.8f + glow * 0.33f + hit * 0.26f;
        int opacity = Math.round(alpha * 255) << 24;
        for (int i = 0; i < steel.length; i++) {
            float light = Math.min(255, gain * i);
            float tint = light * (255 - light) * (0.65f / (255 * 255));
            steel[i] = opacity | (int) (light - tint * (255 - red)) << 16
                    | (int) (light - tint * (255 - green)) << 8 | (int) (light - tint * (255 - blue));
        }
        for (int band = 0; band < 2; band++) {
            float sign = band == 0 ? 1 : -1;
            float lift = sign * 0.085f + 0.065f * (float) Math.sin(time * 1.65f + band);
            float tilt = sign * (0.36f + 0.13f * (float) Math.sin(time * 1.1f));
            ring.translation(x, y + lift, z).rotateY(time * 0.53f).rotateZ(tilt)
                    .rotateY(sign * time * (chains ? 1.15f : 2.45f) + band);
            float r = radius * (1 + sign * 0.064f);
            if (chains) chain(buf, m, r);
            else dust(buf, m, r, time, band);
        }
    }

    private static void chain(BufferBuilder buf, Matrix4f m, float radius) {
        float pitch = radius * TAU / LINKS;
        for (int i = 0; i < LINKS; i++) {
            link.set(ring).rotateY(TAU * i / LINKS).translate(radius, 0, 0)
                    .rotateZ((i & 1) == 0 ? 0.7853982f : -0.7853982f);
            link.getTranslation(view).negate();
            if (view.lengthSquared() < 1e-8f) continue;
            view.normalize();
            for (int k = 0; k < mesh.length; k++) {
                link.transformPosition(points[k].set(mesh[k]).mul(pitch));
                link.transformDirection(normals[k], normal);
                float reflection = 2 * normal.dot(view) * normal.y - view.y;
                float shine = Math.max(0, 1 - Math.abs(reflection - 0.46f) * 3.2f);
                int shade = (int) (111 + 71 * normal.y + 142 * shine * shine + 45 * reflection * reflection);
                colors[k] = steel[Math.min(255, shade)];
            }
            for (int k = 0; k < mesh.length; k++) {
                int next = k % SIDES == SIDES - 1 ? k + 1 - SIDES : k + 1;
                int u = (k + SIDES) % mesh.length, v = (next + SIDES) % mesh.length;
                // Skip the hidden side of the wire, depth writes are disabled for ESP.
                if (link.transformDirection(normal.set(normals[k]).add(normals[v])).dot(view) <= 0) continue;
                vertex(buf, m, k); vertex(buf, m, next); vertex(buf, m, v);
                vertex(buf, m, k); vertex(buf, m, v); vertex(buf, m, u);
            }
        }
    }

    private static void vertex(BufferBuilder buf, Matrix4f m, int k) {
        Vector3f p = points[k];
        buf.vertex(m, p.x, p.y, p.z).color(colors[k]);
    }

    private static void dust(BufferBuilder buf, Matrix4f m, float radius, float time, int band) {
        for (int i = 0; i < 128; i++) {
            int seed = (i + 137 * band) * 0x9e3779b9;
            float phase = (seed >>> 16) * (TAU / 65536);
            float spin = time * (2 + (seed & 7) * 0.24f) + phase;
            float angle = TAU * i / 128 + 0.034f * (float) Math.cos(spin);
            float wave = (float) Math.sin(angle * 3 + time);
            float scatter = 0.018f + 0.048f * (1 - wave * wave);
            float r = radius + scatter * (float) Math.cos(spin);
            float h = wave * 0.052f + scatter * (float) Math.sin(spin);
            float size = 0.006f + ((seed >>> 8) & 15) * 0.0007f;
            float len = size * (1.5f + ((seed >>> 4) & 3));
            float glint = (float) Math.cos(spin * 2);
            int tone = (int) (125 + 55 * wave + 65 * glint);
            link.set(ring).rotateY(angle).translate(r, h, 0).rotateZ(spin);
            link.transformPosition(a.set(0, 0, -len));
            link.transformPosition(b.set(0, size, 0));
            link.transformPosition(c.set(0, 0, len));
            link.transformPosition(d.set(size, -size, 0));
            buf.vertex(m, a.x, a.y, a.z).color(steel[tone / 2]);
            buf.vertex(m, b.x, b.y, b.z).color(steel[Math.min(255, tone + 90)]);
            buf.vertex(m, c.x, c.y, c.z).color(steel[tone]);
            buf.vertex(m, a.x, a.y, a.z).color(steel[tone]);
            buf.vertex(m, d.x, d.y, d.z).color(steel[255 - tone]);
            buf.vertex(m, c.x, c.y, c.z).color(steel[tone / 2]);
        }
    }
}
