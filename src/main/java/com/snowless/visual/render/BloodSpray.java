package com.snowless.visual.render;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;

/** Short ballistic spray and longer-lived opaque marks. No world particles or block changes. */
final class BloodSpray {
    private static final Drop[] pool = new Drop[112];
    private static final float[] X = {1.28f, .52f, .12f, -.26f, -.76f, -.93f, -.62f, -.29f, .25f, .56f};
    private static final float[] Y = {0, .39f, .84f, .62f, .70f, .12f, -.46f, -.83f, -.65f, -.29f};
    private static ClientWorld world;
    private static int next, active;

    private static final class Drop {
        Vec3d from, to;
        double vx, vy, vz;
        float size, cos, sin, stretch;
        int ticks, life, shade;
        BlockPos ground;
        double minX, maxX, minZ, maxZ;
    }

    private BloodSpray() {}

    static void clear() {
        if (world == null) return;
        for (Drop d : pool) if (d != null) d.life = 0;
        world = null;
        next = active = 0;
    }

    static boolean visible(ClientWorld current) {
        return world == current && active > 0;
    }

    static void spawn(Vec3d point, float width, int strength) {
        var mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;
        if (world != mc.world) clear();
        world = mc.world;
        var rng = ThreadLocalRandom.current();
        int n = Math.clamp(Math.round((6 + strength * 1.65f) * SnowlessClient.perfScale()), 5, 28);
        double angle = Math.atan2(mc.player.getZ() - point.z, mc.player.getX() - point.x);
        for (int i = 0; i < n; i++) {
            Drop d = pool[next];
            if (d == null) pool[next] = d = new Drop();
            next = (next + 1) % pool.length;
            if (d.life == 0) active++;
            double a = angle + ((i + rng.nextDouble()) / n - .5) * 4.55;
            d.cos = (float)Math.cos(a);
            d.sin = (float)Math.sin(a);
            float offset = Math.min(width * .32f, .17f) * rng.nextFloat();
            d.from = d.to = point.add(d.cos * offset, rng.nextDouble(-.12, .12), d.sin * offset);
            double speed = rng.nextDouble(.045, .182);
            d.vx = d.cos * speed;
            d.vz = d.sin * speed;
            d.vy = rng.nextDouble(-.016, .116);
            d.size = i % 4 == 0 ? rng.nextFloat(.044f,.061f) : rng.nextFloat(.017f,.038f);
            d.stretch = rng.nextFloat(1.05f,1.76f);
            d.shade = rng.nextInt(160,256);
            d.ticks = 0;
            d.life = 30;
            d.ground = null;
        }
    }

    static void tick(MinecraftClient mc) {
        if (mc.world != world || mc.player == null) { clear(); return; }
        if (active == 0 || mc.isPaused()) return;
        for (Drop d : pool) {
            if (d == null || d.life == 0) continue;
            if (++d.ticks >= d.life || (d.ground != null && d.ticks % 10 == 0 && world.isAir(d.ground))) {
                d.life = 0;
                active--;
                continue;
            }
            if (d.ground != null) continue;
            d.from = d.to;
            d.to = d.from.add(d.vx, d.vy, d.vz);
            d.vx *= .965;
            d.vz *= .965;
            d.vy -= .037;
            var hit = world.raycast(new RaycastContext(d.from, d.to, RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.ANY, mc.player));
            if (hit.getType() == HitResult.Type.MISS) continue;
            if (hit.getSide() == Direction.UP && land(d, hit.getBlockPos(), hit.getPos())) continue;
            // Do not let a drop tunnel through a wall or leave a floating mark in water.
            d.life = 0;
            active--;
        }
    }

    private static boolean land(Drop d, BlockPos block, Vec3d point) {
        var state = world.getBlockState(block);
        if (!state.getFluidState().isEmpty()) return false;
        for (var box : state.getCollisionShape(world, block).getBoundingBoxes()) {
            double x = point.x - block.getX(), z = point.z - block.getZ();
            if (Math.abs(point.y - block.getY() - box.maxY) > .001 ||
                    x < box.minX || x > box.maxX || z < box.minZ || z > box.maxZ) continue;
            d.ground = block.toImmutable();
            d.minX = block.getX() + box.minX;
            d.maxX = block.getX() + box.maxX;
            d.minZ = block.getZ() + box.minZ;
            d.maxZ = block.getZ() + box.maxZ;
            d.to = point;
            d.ticks = 0;
            d.life = ThreadLocalRandom.current().nextInt(88, 112);
            return true;
        }
        return false;
    }

    static void draw(BufferBuilder out, Matrix4f m, Vec3d cam, Vector3f right, Vector3f up,
                     float delta, int tint) {
        for (Drop d : pool) {
            if (d == null || d.life == 0 || cam.squaredDistanceTo(d.to) > 1024) continue;
            float age = d.ticks + delta;
            float fade = Math.clamp((d.life - age) / 17f, 0f, 1f);
            int alpha = Math.round((tint >>> 24) * fade);
            if (alpha == 0) continue;
            int shade = d.shade;
            int rgb = ((tint >> 16 & 255) * shade / 255 << 16)
                    | ((tint >> 8 & 255) * shade / 255 << 8) | (tint & 255) * shade / 255;
            float size = d.size * (d.ground == null ? 1f : 1f + Math.min(age * .47f, 1.08f));
            float x = (float)(d.to.x - cam.x), y = (float)(d.to.y - cam.y), z = (float)(d.to.z - cam.z);
            if (d.ground != null) {
                y += .003f;
                int core = alpha << 24 | rgb, rim = (alpha * 3 / 4) << 24 | ((rgb & 0xFEFEFE) >> 1);
                float px = 0, pz = 0;
                for (int i = 0; i <= X.length; i++) {
                    int j = i % X.length;
                    float a = X[j] * size * d.stretch, b = Y[j] * size;
                    float nx = (float)(Math.clamp(d.to.x + a*d.cos - b*d.sin, d.minX, d.maxX) - cam.x);
                    float nz = (float)(Math.clamp(d.to.z + a*d.sin + b*d.cos, d.minZ, d.maxZ) - cam.z);
                    if (i > 0) {
                        out.vertex(m, x,y,z).color(core);
                        out.vertex(m, px,y,pz).color(rim);
                        out.vertex(m, nx,y,nz).color(rim);
                    }
                    px = nx;
                    pz = nz;
                }
            } else {
                x += (float)((d.from.x-d.to.x)*(1-delta));
                y += (float)((d.from.y-d.to.y)*(1-delta));
                z += (float)((d.from.z-d.to.z)*(1-delta));
                float sx = (float)(right.x*d.vx + right.z*d.vz);
                float sy = (float)(up.x*d.vx + up.y*d.vy + up.z*d.vz);
                float inv = 1f/(float)Math.sqrt(sx*sx + sy*sy + 1e-8f);
                float u = sx*inv, v = sy*inv;
                int color = alpha << 24 | rgb;
                float px = 0, py = 0, pz = 0;
                for (int i = 0; i <= X.length; i+=2) {
                    int j = i % X.length;
                    float a = X[j]*size*d.stretch, b = Y[j]*size;
                    float h = a*u-b*v, k = a*v+b*u;
                    float nx = x + right.x*h + up.x*k, ny = y + right.y*h + up.y*k, nz = z + right.z*h + up.z*k;
                    if (i > 0) {
                        out.vertex(m,x,y,z).color(color);
                        out.vertex(m,px,py,pz).color(color);
                        out.vertex(m,nx,ny,nz).color(color);
                    }
                    px = nx;
                    py = ny;
                    pz = nz;
                }
            }
        }
    }
}
