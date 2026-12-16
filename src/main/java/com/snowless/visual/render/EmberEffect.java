package com.snowless.visual.render;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.render.BufferBuilder;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;

import static com.snowless.visual.render.DeathMotion.*;

final class EmberEffect {
    private static final int[] FACES = {
            0,1,3,2, 4,6,7,5, 0,4,5,1, 2,3,7,6, 0,2,6,4, 1,5,7,3
    };
    private static final int[] TRIANGLES = {0,1,2,0,2,3};

    private record Coal(float x, float y, float z, float birth, float size, float speed,
                        float vx, float vz, float spin, float phase) {}

    private final DeathModel model;
    private final Coal[] coals;
    private final int flames;

    EmberEffect(DeathModel model) {
        this.model = model;
        int budget = SnowlessClient.CONFIG.getQualitySegments(120);
        float perf = SnowlessClient.perfScale();
        coals = new Coal[Math.max(24, Math.round(budget * perf))];
        flames = Math.min(20, coals.length / 3);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector3f point = new Vector3f();
        float scale = Math.clamp(model.height() / 1.85f, 0.4f, 1.6f);
        for (int i = 0; i < coals.length; i++) {
            model.sample(random.nextInt(model.vertexCount() / 4), random.nextFloat(), random.nextFloat(), point);
            float h = (point.y - model.bottom) / model.height();
            float birth = ashAt(h, point.x / model.height());
            float phase = random.nextFloat() * 6.283185f;
            coals[i] = new Coal(point.x, point.y, point.z, birth,
                    scale * (0.014f + random.nextFloat() * 0.029f), scale * (0.95f + random.nextFloat() * 1.8f),
                    random.nextFloat() * 1.6f - 0.80f, random.nextFloat() * 1.5f - 0.75f,
                    random.nextFloat() * 14f - 7f, phase);
        }
    }

    void drawModel(Matrix4f transform, float age) {
        if (age > ASH_START + ASH_SWEEP + 0.015f) return;
        if (!DeathMaterial.draw(model, transform, false, age, 1f)) {
            int color = age < BURN_END * 0.6f ? 0xFFE0BA : 0x453A34;
            model.draw(transform, color, 1f - smooth(ASH_START, ASH_START + ASH_SWEEP, age), null, 0);
        }
    }

    void drawParticles(BufferBuilder out, Matrix4f body, Matrix4f temp, float age) {
        for (int i = 0; i < coals.length; i++) {
            Coal c = coals[i];
            if (i < flames && age < c.birth) {
                float onset = (c.y - model.bottom) / model.height() * BURN_END;
                float strength = smooth(onset - 0.055f, onset + 0.04f, age)
                        * (1f - smooth(c.birth - 0.13f, c.birth, age));
                if (strength > 0) {
                    float wave = (float) Math.sin(age * 20f + c.phase);
                    float radius = (c.size * 2.4f + 0.036f) * strength;
                    temp.set(body).translate(c.x * 1.10f, c.y, c.z * 1.13f).rotateY(c.phase)
                            .scale(radius, radius * (2.65f + wave * 0.73f), radius);
                    flame(out, temp, wave, strength);
                    temp.rotateY(1.5707964f);
                    flame(out, temp, -wave, strength * 0.82f);
                }
            }
            float t = age - c.birth;
            if (t <= 0 || t >= 0.60f) continue;
            float fade = 1f - smooth(0.18f, 0.60f, t);
            float size = c.size * fade;
            temp.set(body).translate(c.x + c.vx * t - 0.60f * t * t, c.y + c.speed * t,
                            c.z + c.vz * t).rotateXYZ(c.spin * t, c.phase + t * 5, c.phase).scale(size);
            float heat = 1 - smooth(0.025f, 0.22f + 0.042f * (i % 5), t);
            int alpha = Math.round(215f * fade);
            int r = 30 + Math.round(225f * heat), g = 27 + Math.round(184f * heat * heat);
            int b = 24 + Math.round(68f * heat * heat);
            for (int face = 0; face < 6; face++) {
                float shade = 0.67f + face * 0.064f;
                int color = alpha << 24 | (int) (r * shade) << 16 | (int) (g * shade) << 8 | (int) (b * shade);
                for (int index : TRIANGLES) {
                    int k = FACES[face * 4 + index];
                    out.vertex(temp, (k & 1) * 2 - 1, (k & 2) - 1, ((k >> 1) & 2) - 1).color(color);
                }
            }
        }
    }

    private static void flame(BufferBuilder out, Matrix4f m, float wave, float strength) {
        int hot = Math.round(243 * strength) << 24 | 0xFFE99C;
        int rim = Math.round(112 * strength) << 24 | 0xF47929;
        int tip = 0x00F05B1D;
        out.vertex(m, -1, 0, 0).color(rim);
        out.vertex(m, 1, 0, 0).color(rim);
        out.vertex(m, 0, 0.36f, 0).color(hot);
        for (int side = -1; side <= 1; side += 2) {
            out.vertex(m, side, 0, 0).color(rim);
            out.vertex(m, 0, 0.36f, 0).color(hot);
            out.vertex(m, wave * 0.67f, 1, 0).color(tip);
        }
    }
}
