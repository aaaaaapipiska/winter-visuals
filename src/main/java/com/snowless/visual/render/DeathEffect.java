package com.snowless.visual.render;

import com.snowless.visual.SnowlessClient;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;

import java.util.concurrent.ThreadLocalRandom;

import static com.snowless.visual.config.SnowlessConfig.KILL_ICE;
import static com.snowless.visual.config.SnowlessConfig.KILL_SHATTER;
import static com.snowless.visual.config.SnowlessConfig.KILL_SOUL;

final class DeathEffect {
    private static final float HALF_PI = (float) Math.PI * 0.5f;
    private static final int RING_SEGMENTS = 32;
    private static final float[] RING = new float[RING_SEGMENTS * 2];
    static {
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a = Math.PI * 2 * i / RING_SEGMENTS;
            RING[i * 2] = (float) Math.cos(a);
            RING[i * 2 + 1] = (float) Math.sin(a);
        }
    }

    final LivingEntity victim; // null для предпросмотра
    private final DeathModel model;
    private final int style, accent;
    private final Vec3d origin;
    private final float yaw, drop, impact, duration;
    private final boolean hasGround;
    private final Matrix4f base = new Matrix4f(), transform = new Matrix4f();
    private final Fragment[] fragments;
    private long lastFrame;
    private double elapsed;
    private float age;

    private record Fragment(float x, float z, float vx, float vz, float spin, float size,
                            DeathMotion.Flight flight) {}

    DeathEffect(LivingEntity entity, boolean preview, DeathModel model, int style, int color, long now) {
        this.model = model;
        this.style = style;
        this.victim = preview ? null : entity;
        this.lastFrame = now;
        float heading = preview ? entity.getYaw() : entity.bodyYaw;
        yaw = (float) Math.toRadians((preview ? 0f : 180f) - heading);
        Vec3d pos = entity.getPos();
        if (preview) {
            double a = Math.toRadians(heading);
            pos = pos.add(-Math.sin(a) * 3.2, 0, Math.cos(a) * 3.2);
        }
        // Одно измерение поверхности под фигурой, в том числе для ступеней и полублоков.
        double ground = pos.y;
        boolean found = false;
        if (style != KILL_SOUL) {
            var hit = entity.getWorld().raycast(new RaycastContext(pos.add(0, 0.45, 0), pos.add(0, -16, 0),
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, entity));
            found = hit.getType() == HitResult.Type.BLOCK;
            if (found) ground = hit.getPos().y;
        }
        origin = preview || ground > pos.y ? new Vec3d(pos.x, ground, pos.z) : pos;
        hasGround = found;
        drop = found ? (float) (origin.y - ground) : 0f;
        impact = DeathMotion.impact(drop);
        duration = switch (style) {
            case KILL_SOUL -> DeathMotion.SOUL_END;
            case KILL_ICE -> impact + (found ? DeathMotion.SHARDS_END : 0f);
            default -> DeathMotion.SHATTER_END;
        };
        accent = tint(style == KILL_SOUL ? 0xFFE5AD : 0xC0D9EA, color, 0.14f);
        int count = switch (style) {
            case KILL_ICE -> found ? Math.max(8, Math.round(
                    SnowlessClient.CONFIG.getQualitySegments(36) * SnowlessClient.perfScale())) : 0;
            case KILL_SHATTER -> model.parts.size();
            default -> 0;
        };
        fragments = new Fragment[count];
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            float a = rng.nextFloat() * 6.283185f;
            float dx = (float) Math.cos(a), dz = (float) Math.sin(a);
            float spin = (rng.nextBoolean() ? 1f : -1f) * (4f + rng.nextFloat() * 6f);
            if (style == KILL_ICE) {
                float size = 0.026f + rng.nextFloat() * 0.048f;
                float speed = 0.45f + rng.nextFloat() * 1.6f;
                float z = model.height() * ((i + rng.nextFloat()) / count);
                fragments[i] = new Fragment((rng.nextFloat() - 0.5f) * 0.45f, z,
                        dx * speed, dz * speed, spin, size,
                        new DeathMotion.Flight(rng.nextFloat() * 0.21f, 0.7f + rng.nextFloat() * 2.15f));
            } else {
                DeathModel.Part p = model.parts.get(i);
                float speed = 0.52f + rng.nextFloat() * 0.61f;
                fragments[i] = new Fragment(p.x(), p.z(), p.x() * 1.35f + speed * dx,
                        0.38f + speed * dz, spin * 0.62f, p.radius(),
                        new DeathMotion.Flight(drop + p.y() - model.bottom - p.radius(), 1.4f + rng.nextFloat()));
            }
        }
    }

    boolean update(long now, boolean paused, Matrix4f view, Vec3d camera) {
        if (!paused || victim == null) elapsed += Math.max(0, now - lastFrame) * 1e-9;
        lastFrame = now;
        age = (float) elapsed;
        if (age >= duration) return false;
        base.set(view).translate((float) (origin.x - camera.x), (float) (origin.y - camera.y),
                (float) (origin.z - camera.z)).rotateY(yaw);
        return true;
    }

    void drawModel() {
        switch (style) {
            case KILL_SOUL -> drawSoul();
            case KILL_ICE -> { if (age < impact) drawIce(); }
            case KILL_SHATTER -> drawPieces();
        }
    }

    private float soulOpacity() {
        return 1f - DeathMotion.smooth(1.05f, duration, age);
    }

    private void drawSoul() {
        float t = age / duration;
        float scale = 1f - 0.26f * DeathMotion.smooth(0.18f, duration, age);
        transform.set(base).translate(0.085f * (float) Math.sin(t * 4.8f), DeathMotion.soulLift(age), 0)
                .rotateY(t * 0.36f).scale(scale).translate(0, -model.bottom, 0);
        model.draw(transform, 0xDFEAF4, 0.54f * soulOpacity(), null, 0f);
    }

    private void drawIce() {
        float freeze = DeathMotion.smooth(0, DeathMotion.FREEZE_END, age);
        float fall = DeathMotion.fall(age, impact);
        float angle = HALF_PI * fall;
        float y = (float) Math.sin(angle) * model.back - (hasGround ? drop : 2f) * fall;
        transform.set(base).translate(0, y, 0).rotateX(angle).translate(0, -model.bottom, 0);
        float opacity = hasGround ? 1f : 1f - DeathMotion.smooth(0.35f, 1f, fall);
        if (freeze < 1f) model.draw(transform, 0xF5F7FA, opacity, null, freeze);
        if (freeze > 0f) {
            var ice = MinecraftClient.getInstance().getBlockRenderManager().getModels()
                    .getModelParticleSprite(Blocks.PACKED_ICE.getDefaultState());
            model.draw(transform, tint(0xE2EEF9, accent, 0.28f), opacity * 0.94f, ice, freeze);
        }
    }

    private void drawPieces() {
        float fade = 1f - DeathMotion.smooth(0.90f, duration, age);
        if (fade < 0.005f) return;
        int color = tint(0xF6F6F6, accent, 0.18f);
        BufferBuilder buffer = model.begin(null);
        for (int i = 0; i < fragments.length; i++) {
            Fragment f = fragments[i];
            DeathModel.Part part = model.parts.get(i);
            float t = f.flight.travel(age);
            float y = f.flight.y(age) + f.size * fade - drop;
            float spin = t * f.spin;
            transform.set(base).translate(f.x + f.vx * t, y, f.z + f.vz * t)
                    .rotateXYZ(spin, spin * 0.45f, spin * 0.32f).scale(fade)
                    .translate(-f.x, -part.y(), -f.z);
            model.drawPart(buffer, part, transform, color, fade, null, 0f);
        }
        DeathModel.finish(buffer);
    }

    boolean hasAccents() {
        return style == KILL_SOUL || (style == KILL_ICE && age >= impact);
    }

    void drawAccents(BufferBuilder out) {
        if (style == KILL_SOUL) drawHalo(out);
        else if (style == KILL_ICE && age >= impact) drawShards(out);
    }

    private void drawHalo(BufferBuilder out) {
        // Та же матрица, что у души. Небольшой наклон сохраняет толщину нимба на уровне глаз.
        transform.translate(model.headX, model.top + 0.14f, model.headZ).rotateX(-0.15f);
        float alpha = soulOpacity() * DeathMotion.smooth(0, 0.14f, age);
        int rim = (Math.round(198f * alpha) << 24) | accent;
        int edge = (Math.round(122f * alpha) << 24) | tint(accent, 0xB99770, 0.42f);
        for (int i = 0; i < RING.length; i += 2) {
            int j = (i + 2) % RING.length;
            float x = RING[i], z = RING[i+1], nx = RING[j], nz = RING[j+1];
            out.vertex(transform, x * 0.252f, 0, z * 0.252f).color(rim);
            out.vertex(transform, nx * 0.252f, 0, nz * 0.252f).color(rim);
            out.vertex(transform, nx * 0.226f, 0.014f, nz * 0.226f).color(edge);
            out.vertex(transform, x * 0.252f, 0, z * 0.252f).color(rim);
            out.vertex(transform, nx * 0.226f, 0.014f, nz * 0.226f).color(edge);
            out.vertex(transform, x * 0.226f, 0.014f, z * 0.226f).color(edge);
        }
    }

    private void drawShards(BufferBuilder out) {
        float time = age - impact;
        int pale = tint(accent, 0xE5F4F9, 0.55f);
        int deep = tint(accent, 0x44658B, 0.68f);
        for (int i = 0; i < fragments.length; i++) {
            Fragment f = fragments[i];
            float fade = 1f - DeathMotion.smooth(0.36f + (i % 5) * 0.05f, DeathMotion.SHARDS_END, time);
            if (fade < 0.01f) continue;
            float t = f.flight.travel(time);
            float s = f.size * fade;
            transform.set(base).translate(f.x + f.vx * t, f.flight.y(time) + s - drop, f.z + f.vz * t)
                    .rotateXYZ(f.spin * t, i * 2.4f, t * 5f).scale(s);
            int a = Math.round(fade * 172f) << 24;
            int light = a | pale, mid = a | accent, dark = a | deep;
            // Четыре грани на осколок, без отдельных моделей, частиц и буферов.
            out.vertex(transform, 0, 1.48f, 0).color(light);
            out.vertex(transform, -0.8f, -0.52f, 0.42f).color(mid);
            out.vertex(transform, 0.66f, -0.66f, 0.31f).color(dark);
            out.vertex(transform, 0, 1.48f, 0).color(mid);
            out.vertex(transform, 0.66f, -0.66f, 0.31f).color(dark);
            out.vertex(transform, 0.12f, -0.28f, -0.8f).color(mid);
            out.vertex(transform, 0, 1.48f, 0).color(light);
            out.vertex(transform, 0.12f, -0.28f, -0.8f).color(mid);
            out.vertex(transform, -0.8f, -0.52f, 0.42f).color(light);
            out.vertex(transform, -0.8f, -0.52f, 0.42f).color(dark);
            out.vertex(transform, 0.66f, -0.66f, 0.31f).color(mid);
            out.vertex(transform, 0.12f, -0.28f, -0.8f).color(dark);
        }
    }

    private static int tint(int from, int to, float t) {
        int r = Math.round((from >> 16 & 255) * (1f - t) + (to >> 16 & 255) * t);
        int g = Math.round((from >> 8 & 255) * (1f - t) + (to >> 8 & 255) * t);
        int b = Math.round((from & 255) * (1f - t) + (to & 255) * t);
        return r << 16 | g << 8 | b;
    }
}
