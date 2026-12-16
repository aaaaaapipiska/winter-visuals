package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.render.BufferBuilder;
import org.joml.Matrix4f;

/** A rounded head with the six UV regions of a 64x64 skin. */
final class BalloonEffect {
    private static final float POP = 3.45f;
    static final float END = POP + 1.24f;
    private static final int GRID = 6;
    private record Point(float x, float y, float z, float u, float v, int light) {}
    private record Panel(Point center, Point[] corners) {}
    private static final Panel[] SHELL = buildShell();

    private static Point point(int side, float u, float v) {
        float a = 1 - 2 * u, b = 1 - 2 * v;
        float x = switch (side) { case 0 -> 1; case 2 -> -1; case 3 -> -a; default -> a; };
        float y = side == 4 ? 1 : side == 5 ? -1 : b;
        float z = switch (side) { case 0 -> a; case 1 -> -1; case 2 -> -a; case 3 -> 1; case 4 -> b; default -> -b; };
        float inv = 1f / (float) Math.sqrt(x*x + y*y + z*z);
        x *= inv;
        y *= inv;
        z *= inv;
        float gleam = Math.max(0, 0.49f*x + 0.71f*y - 0.5f*z);
        gleam *= gleam;
        gleam *= gleam;
        int light = Math.min(255, Math.round(204 + 42*y + 53*gleam*gleam));
        return new Point(x, y, z, ((side < 4 ? side : side - 3) + u) / 8f,
                ((side < 4 ? 1 : 0) + v) / 8f, light);
    }

    private static Panel[] buildShell() {
        Panel[] result = new Panel[18];
        for (int face = 0; face < 6; face++) {
            Point[][] grid = new Point[GRID+1][GRID+1];
            for (int i = 0; i <= GRID; i++)
                for (int j = 0; j <= GRID; j++)
                    grid[i][j] = point(face, i / (float) GRID, j / (float) GRID);
            // One large and two medium patches per face, reused intact until the pop.
            for (int part = 0; part < 3; part++) {
                int half = GRID / 2;
                int x0 = part == 2 ? half : 0, x1 = part == 1 ? half : GRID;
                int y0 = (part == 0) == (face % 2 == 0) ? 0 : half;
                Point[] corners = new Point[(x1 - x0) * half * 4];
                int n = 0;
                for (int x = x0; x < x1; x++) for (int y = y0; y < y0 + half; y++) {
                    corners[n++] = grid[x][y];
                    corners[n++] = grid[x][y+1];
                    corners[n++] = grid[x+1][y+1];
                    corners[n++] = grid[x+1][y];
                }
                result[face * 3 + part] = new Panel(point(face, (x0 + x1) / (2f * GRID),
                        (y0 + half * 0.5f) / GRID), corners);
            }
        }
        return result;
    }

    private static void pose(Matrix4f m, Matrix4f base, DeathModel model, float time) {
        float t = Math.min(time, POP);
        float lift = Math.max(0, t - 0.28f);
        float inflate = DeathMotion.smooth(0, 0.48f, t);
        float radius = Math.clamp(model.height() * 0.26f, 0.29f, 0.64f)
                * (0.53f + 0.47f * inflate + 0.07f * DeathMotion.smooth(POP - 0.13f, POP, t));
        m.set(base).translate(model.headX + 0.19f * (float) Math.sin(t * 2.4f),
                        model.height() * 0.87f + lift * (0.49f + 0.32f * lift), model.headZ + 0.12f * lift)
                .rotateY(t * 0.34f).rotateZ(0.095f * (float) Math.sin(t * 3f)).scale(radius);
    }

    static void draw(DeathModel model, Matrix4f base, Matrix4f m, Matrix4f tmp, float age) {
        if (age < 0.26f) {
            float shrink = 1f - DeathMotion.smooth(0, 0.26f, age);
            m.set(base).translate(0, (1 - shrink) * model.height() * 0.84f, 0)
                    .scale(shrink).translate(0, -model.bottom, 0);
            model.draw(m, 0xFFFFFF, shrink, null, 0);
        }
        pose(m, base, model, age);
        float dt = Math.max(0, age - POP);
        float fade = 1 - DeathMotion.smooth(0.57f, END - POP, dt);
        if (dt > 0) RenderSystem.disableCull();
        try {
            BufferBuilder out = model.begin(null);
            for (int i = 0; i < SHELL.length; i++) {
                Panel panel = SHELL[i];
                if (dt > 0) {
                    Point c = panel.center;
                    float travel = 1 + (3.4f + (i * 7 % 5) * 0.68f) * dt / (1 + dt);
                    float spin = dt * (i % 2 == 0 ? 1 : -1) * (4 + i % 6);
                    tmp.set(m).translate(c.x * travel, c.y * travel + dt * (1.3f - 6.2f * dt), c.z * travel)
                            .rotateXYZ(spin, spin * 0.61f, -spin * 0.38f)
                            .scale(fade * (1 - 0.31f * DeathMotion.smooth(0, 0.15f, dt)))
                            .translate(-c.x, -c.y, -c.z);
                }
                int alpha = Math.round(255 * fade);
                for (Point p : panel.corners)
                    out.vertex(dt > 0 ? tmp : m, p.x, p.y, p.z).texture(p.u, p.v)
                            .color(p.light, p.light, p.light, alpha);
            }
            DeathModel.finish(out);
        } finally {
            if (dt > 0) RenderSystem.enableCull();
        }
    }

    static void string(BufferBuilder out, Matrix4f m, float age) {
        float length = 2.55f * DeathMotion.smooth(0.13f, 1.14f, age);
        float dt = Math.max(0, age - POP);
        if (length == 0 || dt > 0.56f) return;
        int color = Math.round(220 * (1 - dt / 0.56f)) << 24 | 0x56434A;
        m.translate(0, -0.98f - dt * dt * 7, 0);
        float x = 0, y = 0;
        for (int i = 1; i <= 7; i++) {
            float t = i / 7f;
            float nx = t * 0.18f * (float) Math.sin(age * 4 - t * 3);
            float ny = -length * t;
            float width = i == 1 ? 0.078f : 0.014f;
            for (int axis = 0; axis < 2; axis++) {
                float dx = axis == 0 ? width : 0, dz = axis == 1 ? width : 0;
                out.vertex(m, x-dx, y, -dz).color(color);
                out.vertex(m, x+dx, y, dz).color(color);
                out.vertex(m, nx+dx, ny, dz).color(color);
                out.vertex(m, x-dx, y, -dz).color(color);
                out.vertex(m, nx+dx, ny, dz).color(color);
                out.vertex(m, nx-dx, ny, -dz).color(color);
            }
            x = nx;
            y = ny;
        }
    }
}
