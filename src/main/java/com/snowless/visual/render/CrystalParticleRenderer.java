package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public final class CrystalParticleRenderer {
    private static final Random RANDOM = new Random();
    private static final List<Crystal> CRYSTALS = new ArrayList<>();
    private static final int MAX_AMBIENT = 46;

    private static class Crystal {
        double x, y, z;
        double vx, vy, vz;
        float size;
        float rotY, rotSpeed;
        float tiltX, tiltZ;
        int age, maxAge;
        boolean burst;
    }

    private CrystalParticleRenderer() {}

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.whiteCrystals || client.player == null || client.world == null) {
            CRYSTALS.clear();
            return;
        }

        int ambientCount = 0;
        Iterator<Crystal> it = CRYSTALS.iterator();
        while (it.hasNext()) {
            Crystal c = it.next();
            c.age++;
            c.x += c.vx;
            c.y += c.vy;
            c.z += c.vz;
            c.rotY += c.rotSpeed;

            if (c.burst) {
                c.vx *= 0.91;
                c.vy = c.vy * 0.91 - 0.003;
                c.vz *= 0.91;
            } else {
                c.vy = Math.sin(c.age * 0.07f + c.tiltX) * 0.008;
                ambientCount++;
            }

            if (c.age >= c.maxAge) {
                it.remove();
            }
        }

        while (ambientCount < MAX_AMBIENT) {
            Crystal c = new Crystal();
            double angle = RANDOM.nextDouble() * Math.PI * 2.0;
            double dist = 1.8 + RANDOM.nextDouble() * 8.5;
            c.x = client.player.getX() + Math.cos(angle) * dist;
            c.y = client.player.getY() - 0.5 + RANDOM.nextDouble() * 4.8;
            c.z = client.player.getZ() + Math.sin(angle) * dist;
            c.vx = (RANDOM.nextDouble() - 0.5) * 0.012;
            c.vy = (RANDOM.nextDouble() - 0.5) * 0.008;
            c.vz = (RANDOM.nextDouble() - 0.5) * 0.012;
            c.size = 0.065f + RANDOM.nextFloat() * 0.065f;
            c.rotY = RANDOM.nextFloat() * 6.283f;
            c.rotSpeed = (RANDOM.nextBoolean() ? 1f : -1f) * (0.04f + RANDOM.nextFloat() * 0.05f);
            c.tiltX = (RANDOM.nextFloat() - 0.5f) * 0.55f;
            c.tiltZ = (RANDOM.nextFloat() - 0.5f) * 0.55f;
            c.maxAge = 70 + RANDOM.nextInt(90);
            c.burst = false;
            CRYSTALS.add(c);
            ambientCount++;
        }
    }

public static void spawnHitBurst(LivingEntity target) {
        int count = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getHitCrystalCount() : 5;
        if (count <= 0) return;

        for (int i = 0; i < count; i++) {
            Crystal c = new Crystal();
            c.x = target.getX() + (RANDOM.nextDouble() - 0.5) * 0.45;
            c.y = target.getY() + target.getHeight() * (0.35 + RANDOM.nextDouble() * 0.45);
            c.z = target.getZ() + (RANDOM.nextDouble() - 0.5) * 0.45;
            double angle = RANDOM.nextDouble() * Math.PI * 2.0;
            double speed = 0.055 + RANDOM.nextDouble() * 0.095;
            c.vx = Math.cos(angle) * speed;
            c.vy = 0.025 + RANDOM.nextDouble() * 0.075;
            c.vz = Math.sin(angle) * speed;
            c.size = 0.055f + RANDOM.nextFloat() * 0.045f;
            c.rotY = RANDOM.nextFloat() * 6.283f;
            c.rotSpeed = (RANDOM.nextBoolean() ? 1f : -1f) * 0.14f;
            c.tiltX = (RANDOM.nextFloat() - 0.5f) * 0.8f;
            c.tiltZ = (RANDOM.nextFloat() - 0.5f) * 0.8f;
            c.maxAge = 18 + RANDOM.nextInt(12);
            c.burst = true;
            CRYSTALS.add(c);
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.whiteCrystals || CRYSTALS.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        for (Crystal c : CRYSTALS) {
            float life = (c.age + tickDelta) / (float) c.maxAge;
            if (life >= 1f) continue;

            float fade = life < 0.18f ? (life / 0.18f) : (life > 0.72f ? (1f - (life - 0.72f) / 0.28f) : 1f);
            float scale = c.size * (c.burst ? (1.15f - life * 0.55f) : (0.75f + 0.25f * fade));

            matrices.push();
            matrices.translate(
                    c.x + c.vx * tickDelta - cam.x,
                    c.y + c.vy * tickDelta - cam.y,
                    c.z + c.vz * tickDelta - cam.z
            );
            matrices.multiply(RotationAxis.POSITIVE_Y.rotation(c.rotY + c.rotSpeed * tickDelta));
            matrices.multiply(RotationAxis.POSITIVE_X.rotation(c.tiltX));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotation(c.tiltZ));

            Matrix4f m = matrices.peek().getPositionMatrix();

            // Мягкая внешняя оболочка свечения
            drawOctahedron(buf, m, scale * 1.42f, scale * 2.15f, Math.round(52 * fade), true);
            // Основной объёмный 3D-кристалл с разной яркостью граней
            drawOctahedron(buf, m, scale, scale * 1.65f, Math.round(230 * fade), false);

            matrices.pop();
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) {
            BufferRenderer.drawWithGlobalProgram(built);
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void drawOctahedron(BufferBuilder buf, Matrix4f m, float r, float h, int alpha, boolean glow) {
        if (alpha <= 1) return;
        float[][] eq = {
                {r, 0f, 0f},
                {0f, 0f, r},
                {-r, 0f, 0f},
                {0f, 0f, -r}
        };

        // Разная яркость 4 граней создаёт чёткий 3D-объём при вращении
        int[][] topCols = glow
                ? new int[][]{{175, 228, 255}, {175, 228, 255}, {175, 228, 255}, {175, 228, 255}}
                : new int[][]{{255, 255, 255}, {222, 242, 255}, {182, 218, 248}, {235, 248, 255}};

        int[][] botCols = glow
                ? new int[][]{{140, 205, 255}, {140, 205, 255}, {140, 205, 255}, {140, 205, 255}}
                : new int[][]{{205, 232, 255}, {165, 204, 242}, {135, 178, 225}, {185, 218, 248}};

        for (int i = 0; i < 4; i++) {
            float[] p1 = eq[i];
            float[] p2 = eq[(i + 1) & 3];

            int[] tc = topCols[i];
            buf.vertex(m, 0f, h, 0f).color(tc[0], tc[1], tc[2], alpha);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(tc[0], tc[1], tc[2], alpha);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(tc[0], tc[1], tc[2], alpha);

            int[] bc = botCols[i];
            buf.vertex(m, 0f, -h, 0f).color(bc[0], bc[1], bc[2], alpha);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(bc[0], bc[1], bc[2], alpha);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(bc[0], bc[1], bc[2], alpha);
        }
    }
}