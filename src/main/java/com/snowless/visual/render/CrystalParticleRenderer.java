package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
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
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public class CrystalParticleRenderer {
    private static final int MAX_AMBIENT = 45;
    private static final int MAX_TOTAL = 85;
    private static final List<Crystal> CRYSTALS = new ArrayList<>(MAX_TOTAL);
    private static final Random RND = new Random();

    private static class Crystal {
        double x, y, z;
        double vx, vy, vz;
        float size;
        float spinOffset;
        int age;
        int maxAge;
        boolean hitParticle;
    }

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
            if (c.hitParticle) {
                c.vx *= 0.92;
                c.vy = c.vy * 0.92 - 0.004;
                c.vz *= 0.92;
            }
            if (c.age >= c.maxAge) {
                it.remove();
            } else if (!c.hitParticle) {
                ambientCount++;
            }
        }

        // Плавно поддерживаем ~45 аккуратных белых кристалликов вокруг игрока
        if (ambientCount < MAX_AMBIENT && CRYSTALS.size() < MAX_TOTAL) {
            for (int i = 0; i < 2 && ambientCount < MAX_AMBIENT; i++) {
                Crystal c = new Crystal();
                double angle = RND.nextDouble() * Math.PI * 2.0;
                double dist = 2.0 + RND.nextDouble() * 14.0;
                c.x = client.player.getX() + Math.cos(angle) * dist;
                c.y = client.player.getY() + 0.5 + RND.nextDouble() * 8.0;
                c.z = client.player.getZ() + Math.sin(angle) * dist;
                c.vx = (RND.nextDouble() - 0.5) * 0.014;
                c.vy = -0.012 - RND.nextDouble() * 0.012;
                c.vz = (RND.nextDouble() - 0.5) * 0.014;
                c.size = 0.045f + RND.nextFloat() * 0.035f;
                c.spinOffset = RND.nextFloat() * 6.28f;
                c.maxAge = 80 + RND.nextInt(70);
                c.hitParticle = false;
                CRYSTALS.add(c);
                ambientCount++;
            }
        }
    }

    public static void spawnHitBurst(LivingEntity target) {
        if (CRYSTALS.size() >= MAX_TOTAL) return;
        double cx = target.getX();
        double cy = target.getY() + target.getHeight() * 0.6;
        double cz = target.getZ();

        for (int i = 0; i < 10 && CRYSTALS.size() < MAX_TOTAL; i++) {
            Crystal c = new Crystal();
            c.x = cx + (RND.nextDouble() - 0.5) * 0.4;
            c.y = cy + (RND.nextDouble() - 0.5) * 0.4;
            c.z = cz + (RND.nextDouble() - 0.5) * 0.4;
            double a = RND.nextDouble() * Math.PI * 2.0;
            double speed = 0.06 + RND.nextDouble() * 0.09;
            c.vx = Math.cos(a) * speed;
            c.vy = 0.04 + RND.nextDouble() * 0.08;
            c.vz = Math.sin(a) * speed;
            c.size = 0.06f + RND.nextFloat() * 0.04f;
            c.spinOffset = RND.nextFloat() * 6.28f;
            c.maxAge = 24 + RND.nextInt(14);
            c.hitParticle = true;
            CRYSTALS.add(c);
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.whiteCrystals || CRYSTALS.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        Vec3d cam = context.camera().getPos();
        float tickDelta = context.tickCounter().getTickDelta(false);
        float time = (System.currentTimeMillis() % 100000L) / 1000.0f;

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

        Matrix4f mat = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        for (Crystal c : CRYSTALS) {
            float life = (c.age + tickDelta) / (float) c.maxAge;
            float alpha = life < 0.2f ? (life / 0.2f) : (life > 0.7f ? Math.max(0f, (1f - life) / 0.3f) : 1f);
            alpha *= c.hitParticle ? 0.92f : 0.72f;

            float cx = (float) (c.x + c.vx * tickDelta - cam.x);
            float cy = (float) (c.y + c.vy * tickDelta - cam.y);
            float cz = (float) (c.z + c.vz * tickDelta - cam.z);

            float s = c.size;
            float h = s * 1.65f; // вытянутый аккуратный кристалл-октаэдр
            float rot = time * (c.hitParticle ? 4.5f : 1.6f) + c.spinOffset;
            float cos = (float) Math.cos(rot) * s;
            float sin = (float) Math.sin(rot) * s;

            // 4 вершины пояса кристалла
            float x0 = cx + cos, z0 = cz + sin;
            float x1 = cx - sin, z1 = cz + cos;
            float x2 = cx - cos, z2 = cz - sin;
            float x3 = cx + sin, z3 = cz - cos;

            float topY = cy + h;
            float botY = cy - h;

            // Верхняя пирамида (чистый белый -> ледяной)
            addTri(buf, mat, cx, topY, cz, x0, cy, z0, x1, cy, z1, alpha);
            addTri(buf, mat, cx, topY, cz, x1, cy, z1, x2, cy, z2, alpha);
            addTri(buf, mat, cx, topY, cz, x2, cy, z2, x3, cy, z3, alpha);
            addTri(buf, mat, cx, topY, cz, x3, cy, z3, x0, cy, z0, alpha);

            // Нижняя пирамида
            addTri(buf, mat, cx, botY, cz, x1, cy, z1, x0, cy, z0, alpha * 0.85f);
            addTri(buf, mat, cx, botY, cz, x2, cy, z2, x1, cy, z1, alpha * 0.85f);
            addTri(buf, mat, cx, botY, cz, x3, cy, z3, x2, cy, z2, alpha * 0.85f);
            addTri(buf, mat, cx, botY, cz, x0, cy, z0, x3, cy, z3, alpha * 0.85f);
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) {
            BufferRenderer.drawWithGlobalProgram(built);
        }

        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void addTri(BufferBuilder buf, Matrix4f mat,
                               float ax, float ay, float az,
                               float bx, float by, float bz,
                               float cx, float cy, float cz, float alpha) {
        buf.vertex(mat, ax, ay, az).color(1.0f, 1.0f, 1.0f, alpha);
        buf.vertex(mat, bx, by, bz).color(0.78f, 0.93f, 1.0f, alpha * 0.75f);
        buf.vertex(mat, cx, cy, cz).color(0.78f, 0.93f, 1.0f, alpha * 0.75f);
    }
}