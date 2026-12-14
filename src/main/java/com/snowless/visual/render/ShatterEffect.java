package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.mixin.LivingEntityRendererInvoker;
import com.snowless.visual.mixin.ModelPartAccessor;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.model.EntityModel;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * «Распад»: настоящая модель убитого (скин игрока или текстура моба) разламывается
 * на свои части — голова, торс, руки, ноги (у мобов — их собственные части),
 * которые разлетаются, кувыркаются, отскакивают от земли и в конце рассыпаются пылью.
 */
public final class ShatterEffect {
    private static final float FLY_TIME = 1.75f;
    private static final float DISSOLVE_TIME = 0.95f;
    private static final float GRAVITY = 17.5f;
    private static final int MAX_ACTIVE = 6;

    private static final Random RNG = new Random();
    private static final List<Shatter> ACTIVE = new ArrayList<>();
    private static final Set<Integer> HIDDEN = new HashSet<>();
    private static BufferAllocator allocator;
    private static VertexConsumerProvider.Immediate immediate;
    private static long lastNanos = System.nanoTime();

    private static final class Piece {
        ModelPart part;
        float c0x, c0y, c0z;     // центр куска в локальных координатах сущности (блоки)
        double x, y, z;          // текущий центр в мире
        float vx, vy, vz;
        float wx, wy, wz;        // угловая скорость, рад/с
        final Quaternionf rot = new Quaternionf();
        float rest;              // полутолщина для касания земли
        float size;              // характерный размер для пыли
        boolean dustSpawned;
    }

    private static final class Dust {
        double x, y, z;
        float vx, vy, vz;
        float age, life, size;
        int rgb;
    }

    private static final class Shatter {
        @SuppressWarnings("rawtypes")
        LivingEntityRenderer renderer;
        @SuppressWarnings("rawtypes")
        EntityModel model;
        LivingEntityRenderState state;
        Identifier texture;
        double ex, ey, ez;
        float bodyYaw;
        float age;
        int color;
        int entityId;
        boolean hides;
        final List<Piece> pieces = new ArrayList<>();
        final List<Dust> dust = new ArrayList<>();
    }

    private ShatterEffect() {}

    public static boolean isHidden(Entity e) {
        return !HIDDEN.isEmpty() && HIDDEN.contains(e.getId());
    }

    public static void clear() {
        ACTIVE.clear();
        HIDDEN.clear();
    }

    /**
     * Запускает распад модели сущности. Возвращает false, если модель снять не удалось
     * (тогда вызывающий код показывает запасной вариант).
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static boolean spawn(LivingEntity entity, int colorRgb, boolean hideEntity) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (entity == null || mc.world == null || entity.isInvisible()) return false;
        try {
            EntityRenderer<?, ?> r = mc.getEntityRenderDispatcher().getRenderer(entity);
            if (!(r instanceof LivingEntityRenderer<?, ?, ?> lr)) return false;
            LivingEntityRenderer raw = lr;

            LivingEntityRenderState state = (LivingEntityRenderState) raw.createRenderState();
            raw.updateRenderState(entity, state, 1.0f);
            EntityModel model = (EntityModel) raw.getModel();
            Identifier texture = raw.getTexture(state);
            if (model == null || texture == null) return false;
            model.setAngles(state);

            Shatter sh = new Shatter();
            sh.renderer = raw;
            sh.model = model;
            sh.state = state;
            sh.texture = texture;
            sh.ex = entity.getX();
            sh.ey = entity.getY();
            sh.ez = entity.getZ();
            sh.bodyYaw = state.bodyYaw;
            sh.color = colorRgb;
            sh.entityId = entity.getId();
            sh.hides = hideEntity;

            // Направление «от убийцы» — куски летят прочь от игрока
            float awayX = 0f, awayZ = 0f;
            if (mc.player != null && mc.player != entity) {
                double dx = entity.getX() - mc.player.getX(), dz = entity.getZ() - mc.player.getZ();
                double dl = Math.sqrt(dx * dx + dz * dz);
                if (dl > 1e-3) { awayX = (float) (dx / dl); awayZ = (float) (dz / dl); }
            }

            MatrixStack base = new MatrixStack();
            applyBaseTransform(sh, base);

            ModelPart root = model.getRootPart();
            Map<String, ModelPart> children = ((ModelPartAccessor) (Object) root).snowless$getChildren();
            List<ModelPart> parts = new ArrayList<>(children.values());
            if (parts.isEmpty()) parts.add(root);

            float entH = Math.max(0.5f, entity.getHeight());
            for (ModelPart part : parts) {
                if (!part.visible) continue;
                float[] box = bounds(part, base);
                if (box == null) continue;

                Piece p = new Piece();
                p.part = part;
                p.c0x = (box[0] + box[3]) * 0.5f;
                p.c0y = (box[1] + box[4]) * 0.5f;
                p.c0z = (box[2] + box[5]) * 0.5f;
                float dx = box[3] - box[0], dy = box[4] - box[1], dz = box[5] - box[2];
                p.rest = Math.max(0.03f, Math.min(dx, Math.min(dy, dz)) * 0.5f);
                p.size = Math.max(dx, Math.max(dy, dz));
                p.x = sh.ex + p.c0x;
                p.y = sh.ey + p.c0y;
                p.z = sh.ez + p.c0z;

                // Разлёт: наружу от центра тела + прочь от убийцы + вверх (верхние части выше)
                float hx = p.c0x, hz = p.c0z;
                float hl = (float) Math.sqrt(hx * hx + hz * hz);
                if (hl < 0.05f) {
                    double a = RNG.nextDouble() * Math.PI * 2.0;
                    hx = (float) Math.cos(a); hz = (float) Math.sin(a);
                } else { hx /= hl; hz /= hl; }
                float push = 1.3f + RNG.nextFloat() * 1.6f;
                float heightK = MathHelper.clamp(p.c0y / entH, 0f, 1.2f);
                p.vx = hx * push + awayX * (1.0f + RNG.nextFloat() * 0.8f) + (RNG.nextFloat() - 0.5f) * 0.6f;
                p.vz = hz * push + awayZ * (1.0f + RNG.nextFloat() * 0.8f) + (RNG.nextFloat() - 0.5f) * 0.6f;
                p.vy = 2.4f + heightK * 2.4f + RNG.nextFloat() * 1.4f;
                p.wx = (RNG.nextFloat() - 0.5f) * 14f;
                p.wy = (RNG.nextFloat() - 0.5f) * 10f;
                p.wz = (RNG.nextFloat() - 0.5f) * 14f;
                sh.pieces.add(p);

                // Вспышка разлома: пыль из стыка
                emitDust(sh, p, 7, 1.2f);
            }
            if (sh.pieces.isEmpty()) return false;

            if (ACTIVE.size() >= MAX_ACTIVE) {
                Shatter old = ACTIVE.remove(0);
                if (old.hides) HIDDEN.remove(old.entityId);
            }
            ACTIVE.add(sh);
            if (hideEntity) HIDDEN.add(sh.entityId);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Модель -> локальные координаты сущности (как в LivingEntityRenderer.render, без анимации смерти) */
    private static void applyBaseTransform(Shatter sh, MatrixStack m) {
        float s = sh.state.baseScale <= 0f ? 1f : sh.state.baseScale;
        m.scale(s, s, s);
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - sh.bodyYaw));
        m.scale(-1.0f, -1.0f, 1.0f);
        ((LivingEntityRendererInvoker) sh.renderer).snowless$invokeScale(sh.state, m);
        m.translate(0.0f, -1.501f, 0.0f);
    }

    /** AABB всех кубоидов части (вместе с дочерними) в локальных координатах сущности: {minX,minY,minZ,maxX,maxY,maxZ} */
    private static float[] bounds(ModelPart part, MatrixStack base) {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        int[] count = {0};
        base.push();
        part.forEachCuboid(base, (entry, path, index, cuboid) -> {
            Matrix4f mat = entry.getPositionMatrix();
            for (int i = 0; i < 8; i++) {
                float x = ((i & 1) == 0 ? cuboid.minX : cuboid.maxX) / 16f;
                float y = ((i & 2) == 0 ? cuboid.minY : cuboid.maxY) / 16f;
                float z = ((i & 4) == 0 ? cuboid.minZ : cuboid.maxZ) / 16f;
                Vector4f v = mat.transform(new Vector4f(x, y, z, 1f));
                b[0] = Math.min(b[0], v.x); b[1] = Math.min(b[1], v.y); b[2] = Math.min(b[2], v.z);
                b[3] = Math.max(b[3], v.x); b[4] = Math.max(b[4], v.y); b[5] = Math.max(b[5], v.z);
            }
            count[0]++;
        });
        base.pop();
        return count[0] > 0 ? b : null;
    }

    private static void emitDust(Shatter sh, Piece p, int n, float speed) {
        for (int i = 0; i < n; i++) {
            Dust d = new Dust();
            float r = p.size * 0.45f;
            d.x = p.x + (RNG.nextFloat() - 0.5f) * r;
            d.y = p.y + (RNG.nextFloat() - 0.5f) * r;
            d.z = p.z + (RNG.nextFloat() - 0.5f) * r;
            double a = RNG.nextDouble() * Math.PI * 2.0;
            float s = (0.3f + RNG.nextFloat() * 0.9f) * speed;
            d.vx = (float) Math.cos(a) * s + p.vx * 0.15f;
            d.vz = (float) Math.sin(a) * s + p.vz * 0.15f;
            d.vy = (0.4f + RNG.nextFloat() * 0.9f) * speed;
            d.life = 0.55f + RNG.nextFloat() * 0.55f;
            d.size = 0.025f + RNG.nextFloat() * 0.035f;
            d.rgb = sh.color;
            sh.dust.add(d);
        }
    }

    public static void tickWorld(ClientWorld world) {
        if (world == null) clear();
    }

    @SuppressWarnings("unchecked")
    public static void render(WorldRenderContext context) {
        long now = System.nanoTime();
        float dt = MathHelper.clamp((now - lastNanos) / 1_000_000_000f, 0f, 0.05f);
        lastNanos = now;
        if (ACTIVE.isEmpty()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        ClientWorld world = mc.world;
        if (world == null) { clear(); return; }

        // ---- Физика ----
        Iterator<Shatter> it = ACTIVE.iterator();
        while (it.hasNext()) {
            Shatter sh = it.next();
            sh.age += dt;
            if (sh.age >= FLY_TIME + DISSOLVE_TIME + 1.1f) {
                if (sh.hides) HIDDEN.remove(sh.entityId);
                it.remove();
                continue;
            }
            for (Piece p : sh.pieces) stepPiece(world, p, dt);
            if (sh.age >= FLY_TIME) {
                for (Piece p : sh.pieces) {
                    if (!p.dustSpawned) { p.dustSpawned = true; emitDust(sh, p, 16, 0.8f); }
                }
            }
            Iterator<Dust> di = sh.dust.iterator();
            while (di.hasNext()) {
                Dust d = di.next();
                d.age += dt;
                if (d.age >= d.life) { di.remove(); continue; }
                float drag = (float) Math.exp(-2.2f * dt);
                d.vx *= drag; d.vz *= drag; d.vy = d.vy * drag - 1.2f * dt;
                d.x += d.vx * dt; d.y += d.vy * dt; d.z += d.vz * dt;
            }
            // Пока сущность ещё в мире, она скрыта; когда исчезла — id больше не нужен
            if (sh.hides && world.getEntityById(sh.entityId) == null) HIDDEN.remove(sh.entityId);
        }
        if (ACTIVE.isEmpty()) return;

        Vec3d cam = context.camera().getPos();
        MatrixStack matrices = new MatrixStack();

        // ---- Куски настоящей модели ----
        if (immediate == null) {
            allocator = new BufferAllocator(262144);
            immediate = VertexConsumerProvider.immediate(allocator);
        }
        for (Shatter sh : ACTIVE) {
            float dissolve = MathHelper.clamp((sh.age - FLY_TIME) / DISSOLVE_TIME, 0f, 1f);
            if (dissolve >= 1f) continue;
            float ease = dissolve * dissolve * (3f - 2f * dissolve);
            float scale = 1f - ease;
            int alpha = Math.round(255f * (1f - ease * ease));
            int argb = (alpha << 24) | 0xFFFFFF;
            // Красная вспышка урона в первые доли секунды
            int overlay = sh.age < 0.18f ? OverlayTexture.getUv(0f, true) : OverlayTexture.DEFAULT_UV;

            sh.model.setAngles(sh.state); // модель общая для всех сущностей — восстанавливаем позу
            VertexConsumer vc = immediate.getBuffer(RenderLayer.getEntityTranslucent(sh.texture));
            for (Piece p : sh.pieces) {
                int light = WorldRenderer.getLightmapCoordinates(world, BlockPos.ofFloored(p.x, p.y, p.z));
                matrices.push();
                matrices.translate((float) (p.x - cam.x), (float) (p.y - cam.y), (float) (p.z - cam.z));
                matrices.multiply(p.rot);
                matrices.scale(scale, scale, scale);
                matrices.translate(-p.c0x, -p.c0y, -p.c0z);
                applyBaseTransform(sh, matrices);
                p.part.render(matrices, vc, light, overlay, argb);
                matrices.pop();
            }
            immediate.draw();
        }

        // ---- Пыль рассыпания (аддитивное свечение цвета эффекта) ----
        Quaternionf camRot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(camRot);
        Matrix4f m = new Matrix4f();
        try {
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE,
                    GlStateManager.SrcFactor.ZERO, GlStateManager.DstFactor.ONE);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            for (Shatter sh : ACTIVE) {
                for (Dust d : sh.dust) {
                    float k = d.age / d.life;
                    float fade = Math.min(1f, d.age / 0.05f) * (float) Math.pow(1f - k, 1.4);
                    float size = d.size * (1f - 0.5f * k);
                    int r = (d.rgb >> 16) & 0xFF, g = (d.rgb >> 8) & 0xFF, b = d.rgb & 0xFF;
                    int hr = r + (255 - r) * 3 / 5, hg = g + (255 - g) * 3 / 5, hb = b + (255 - b) * 3 / 5;
                    float x = (float) (d.x - cam.x), y = (float) (d.y - cam.y), z = (float) (d.z - cam.z);
                    glow(buf, m, right, up, x, y, z, size * 2.6f, r, g, b, Math.round(110f * fade));
                    glow(buf, m, right, up, x, y, z, size, hr, hg, hb, Math.round(220f * fade));
                }
            }
            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void stepPiece(ClientWorld world, Piece p, float dt) {
        p.vy -= GRAVITY * dt;
        p.x += p.vx * dt;
        p.y += p.vy * dt;
        p.z += p.vz * dt;

        float floor = groundY(world, p.x, p.y + 0.3, p.z);
        boolean grounded = false;
        if (p.y - p.rest < floor) {
            p.y = floor + p.rest;
            if (p.vy < 0f) {
                p.vy = -p.vy * 0.30f;
                if (p.vy < 0.7f) p.vy = 0f;
                p.vx *= 0.62f; p.vz *= 0.62f;
                p.wx *= 0.55f; p.wy *= 0.70f; p.wz *= 0.55f;
            }
            grounded = true;
        }
        if (grounded && p.vy == 0f) {
            float fr = (float) Math.exp(-7f * dt);
            p.vx *= fr; p.vz *= fr;
            float af = (float) Math.exp(-6f * dt);
            p.wx *= af; p.wy *= af; p.wz *= af;
        }
        float ang = (float) Math.sqrt(p.wx * p.wx + p.wy * p.wy + p.wz * p.wz) * dt;
        if (ang > 1e-5f) {
            Quaternionf dq = new Quaternionf().fromAxisAngleRad(p.wx * dt / ang, p.wy * dt / ang, p.wz * dt / ang, ang);
            dq.mul(p.rot, p.rot);
        }
    }

    /** Высота верхней грани ближайшего твёрдого блока под точкой (поиск на 6 блоков вниз) */
    private static float groundY(ClientWorld world, double x, double y, double z) {
        BlockPos.Mutable pos = new BlockPos.Mutable(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z));
        for (int i = 0; i < 7; i++) {
            BlockState bs = world.getBlockState(pos);
            VoxelShape shape = bs.getCollisionShape(world, pos);
            if (!shape.isEmpty()) {
                return (float) (pos.getY() + shape.getMax(Direction.Axis.Y));
            }
            pos.move(Direction.DOWN);
        }
        return (float) (y - 7.0);
    }

    private static void glow(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                             float x, float y, float z, float radius, int r, int g, int b, int a) {
        if (a <= 1) return;
        int segs = 10;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
        }
    }
}
