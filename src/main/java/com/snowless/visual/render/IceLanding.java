package com.snowless.visual.render;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** Снимаем профиль земли один раз для всех фрагментов, от ступней до головы. */
final class IceLanding {
    private static final int SAMPLES = 5;
    private final float[] floors = new float[SAMPLES];
    final float direction, depth, drop, impact;
    final boolean grounded;

    IceLanding(LivingEntity entity, Vec3d origin, float yaw, DeathModel model) {
        double dx = Math.sin(yaw) * model.height(), dz = Math.cos(yaw) * model.height();
        float ground = scan(entity, origin, dx, dz);
        // Если за спиной стена или обрыв, пробуем падение вперёд.
        boolean reverse = !Float.isFinite(ground) || ground > 0.15f;
        if (reverse) ground = scan(entity, origin, -dx, -dz);
        direction = reverse ? -1f : 1f;
        depth = reverse ? model.front : model.back;
        grounded = Float.isFinite(ground);
        drop = grounded ? -ground : 0f;
        impact = DeathMotion.impact(Math.max(0, drop));
    }

    private float scan(LivingEntity entity, Vec3d origin, double dx, double dz) {
        float highest = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < SAMPLES; i++) {
            double t = (i + 0.5) / SAMPLES;
            Vec3d p = origin.add(dx * t, 0, dz * t);
            var hit = entity.getWorld().raycast(new RaycastContext(p.add(0, 0.55, 0), p.add(0, -32, 0),
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, entity));
            floors[i] = hit.getType() == HitResult.Type.BLOCK ? (float) (hit.getPos().y - origin.y)
                    : Float.NEGATIVE_INFINITY;
            if (i > 0) highest = Math.max(highest, floors[i]);
        }
        return highest;
    }

    float floor(float fraction) {
        float y = floors[Math.clamp((int) (fraction * SAMPLES), 0, SAMPLES - 1)];
        return Float.isFinite(y) ? y : -drop - 12f;
    }
}
