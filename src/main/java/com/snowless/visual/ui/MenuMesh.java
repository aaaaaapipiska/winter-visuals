package com.snowless.visual.ui;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Static UVs for the intact panel followed by a Voronoi partition of the same rectangle. */
final class MenuMesh {
    static final int STRIDE = 5;
    static final int WHOLE = 6;
    static final int COUNT = 24;
    private static final float ASPECT = 1.5f;
    private record Point(float x, float y) {}

    static final float[] VERTICES = build();

    private static float[] build() {
        var random = new Random(621);
        var sites = new Point[COUNT];
        for (int i = 0; i < COUNT; i++) {
            sites[i] = new Point((i % 6 + .14f + .72f * random.nextFloat()) * ASPECT / 6f,
                    (i / 6 + .11f + .78f * random.nextFloat()) / 4f);
        }
        var box = List.of(new Point(0,0), new Point(ASPECT,0), new Point(ASPECT,1), new Point(0,1));
        var vertices = FloatBuffer.allocate(STRIDE * 3 * (2 + COUNT * (COUNT + 2)));
        emit(vertices, box, new Point(0,0), 0);
        for (Point site : sites) {
            List<Point> cell = box;
            for (Point other : sites) if (site != other) cell = clip(cell, site, other);
            emit(vertices, cell, site, random.nextFloat() * 2f - 1f);
        }
        return Arrays.copyOf(vertices.array(), vertices.position());
    }

    private static List<Point> clip(List<Point> cell, Point a, Point b) {
        float nx = b.x - a.x, ny = b.y - a.y;
        float offset = ((a.x + b.x) * nx + (a.y + b.y) * ny) * .5f;
        var result = new ArrayList<Point>();
        Point p = cell.getLast();
        float dp = nx * p.x + ny * p.y - offset;
        for (Point q : cell) {
            float dq = nx * q.x + ny * q.y - offset;
            if ((dp > 0) != (dq > 0)) {
                float t = dp / (dp - dq);
                result.add(new Point(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t));
            }
            if (dq <= 0) result.add(q);
            p = q;
            dp = dq;
        }
        return result;
    }

    private static void emit(FloatBuffer data, List<Point> polygon, Point origin, float spin) {
        for (int i = 2; i < polygon.size(); i++) {
            vertex(data, polygon.getFirst(), origin, spin);
            vertex(data, polygon.get(i - 1), origin, spin);
            vertex(data, polygon.get(i), origin, spin);
        }
    }

    private static void vertex(FloatBuffer data, Point point, Point origin, float spin) {
        data.put(point.x / ASPECT).put(point.y).put(origin.x / ASPECT).put(origin.y).put(spin);
    }
}
