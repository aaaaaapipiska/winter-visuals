package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.mixin.LivingEntityRendererInvoker;
import com.snowless.visual.mixin.ModelPartAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.render.entity.model.EntityModel;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.BipedEntityRenderState;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Снимок вершин в локальных координатах тела. Общие модели рендерера не нужны после захвата. */
final class DeathModel implements VertexConsumer {
    static final int STRIDE = 6; // xyz, uv, освещённость грани
    final Identifier texture;
    private final boolean player;
    private float[] data = new float[STRIDE * 288];
    private int size;
    final List<Part> parts = new ArrayList<>();
    float bottom = Float.MAX_VALUE, top = -Float.MAX_VALUE, back, front;
    float headX, headZ;

    record Part(int start, int end, float x, float y, float z, float radius) {}

    private DeathModel(Identifier texture, boolean player) {
        this.texture = texture;
        this.player = player;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static DeathModel capture(LivingEntity entity, int style) {
        var dispatcher = MinecraftClient.getInstance().getEntityRenderDispatcher();
        if (!(dispatcher.getRenderer(entity) instanceof LivingEntityRenderer renderer)) return null;
        LivingEntityRenderState state = (LivingEntityRenderState) renderer.createRenderState();
        renderer.updateRenderState(entity, state, 1f);
        EntityModel model = renderer.getModel();
        Identifier texture = renderer.getTexture(state);
        if (model == null || texture == null) return null;
        boolean soul = style == SnowlessConfig.KILL_SOUL;
        state.deathTime = 0;
        if (soul) {
            state.pitch = -12f;
            state.yawDegrees = 0;
            state.limbAmplitudeMultiplier = 0;
            if (state instanceof BipedEntityRenderState biped) {
                biped.handSwingProgress = 0;
                biped.isInSneakingPose = biped.isGliding = biped.isSwimming = biped.isUsingItem = false;
                biped.leaningPitch = 0;
            }
        }
        model.setAngles(state);
        if (soul && model instanceof BipedEntityModel<?> biped) {
            biped.rightArm.setAngles(-0.09f, 0f, 0.26f);
            biped.leftArm.setAngles(-0.09f, 0f, -0.26f);
        }

        DeathModel mesh = new DeathModel(texture, model instanceof PlayerEntityModel);
        MatrixStack stack = new MatrixStack();
        float s = state.baseScale > 0 ? state.baseScale : 1f;
        stack.scale(-s, -s, s);
        ((LivingEntityRendererInvoker) renderer).snowless$invokeScale(state, stack);
        stack.translate(0, -1.501f, 0);
        ModelPart root = model.getRootPart();
        var children = ((ModelPartAccessor) (Object) root).snowless$getChildren();
        if (children.isEmpty()) mesh.capturePart(root, stack, false);
        else {
            root.rotate(stack);
            children.forEach((name, part) -> mesh.capturePart(part, stack, name.equals("head")));
        }
        return mesh.parts.isEmpty() ? null : mesh;
    }

    private void capturePart(ModelPart part, MatrixStack stack, boolean head) {
        int start = size;
        part.render(stack, this, 0, 0);
        if (size == start) return;
        float lx = Float.MAX_VALUE, ly = lx, lz = lx, hx = -lx, hy = -lx, hz = -lx;
        for (int i = start; i < size; i += STRIDE) {
            lx = Math.min(lx, data[i]); hx = Math.max(hx, data[i]);
            ly = Math.min(ly, data[i+1]); hy = Math.max(hy, data[i+1]);
            lz = Math.min(lz, data[i+2]); hz = Math.max(hz, data[i+2]);
        }
        bottom = Math.min(bottom, ly);
        top = Math.max(top, hy);
        back = Math.max(back, hz);
        front = Math.max(front, -lz);
        float x = (lx + hx) * 0.5f, z = (lz + hz) * 0.5f;
        if (head) { headX = x; headZ = z; }
        float radius = Math.max(0.03f, Math.min(hx - lx, Math.min(hy - ly, hz - lz)) * 0.5f);
        parts.add(new Part(start, size, x, (ly + hy) * 0.5f, z, radius));
    }

    float height() { return Math.max(0.1f, top - bottom); }

    int vertexCount() { return size / STRIDE; }

    void uploadVertices() {
        org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, data,
                org.lwjgl.opengl.GL15.GL_DYNAMIC_DRAW);
    }

    // Точка на одной из внешних граней снимка для вылетающего пепла.
    void sample(int face, float u, float v, org.joml.Vector3f result) {
        int start = face * 4 * STRIDE;
        for (int axis = 0; axis < 3; axis++) {
            int k = start + axis;
            result.setComponent(axis, data[k] + u * (data[k + STRIDE] - data[k])
                    + v * (data[k + 3 * STRIDE] - data[k]));
        }
    }

    BufferBuilder begin(Sprite ice) {
        RenderSystem.setShaderTexture(0, ice == null ? texture : ice.getAtlasId());
        return Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
    }

    static void finish(BufferBuilder buffer) {
        BuiltBuffer built = buffer.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    void draw(Matrix4f transform, int rgb, float alpha, Sprite ice, float freeze) {
        if (alpha < 0.005f) return;
        BufferBuilder buffer = begin(ice);
        for (int i = 0; i < parts.size(); i++) {
            drawPart(buffer, parts.get(i), transform, rgb, alpha, ice, freeze);
        }
        finish(buffer);
    }

    void drawPart(BufferBuilder out, Part part, Matrix4f m, int rgb, float alpha, Sprite ice, float freeze) {
        // У игрока после основного кубоида идут шапка, куртка или рукав. Лёд покрывает тело один раз.
        int end = ice != null && player ? Math.min(part.end, part.start + 24 * STRIDE) : part.end;
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        float invHeight = 1f / height();
        for (int i = part.start; i < end; i += STRIDE) {
            float x = data[i], y = data[i+1], z = data[i+2];
            float u = data[i+3], v = data[i+4], shade = data[i+5];
            float opacity = alpha;
            if (freeze > 0f) {
                float front = DeathMotion.smooth(0f, 0.24f, freeze * 1.24f - (y - bottom) * invHeight);
                opacity *= ice != null ? front : 1f - front;
            }
            if (ice != null) {
                int corner = (i / STRIDE) & 3;
                u = corner == 0 || corner == 3 ? ice.getMinU() : ice.getMaxU();
                v = corner < 2 ? ice.getMinV() : ice.getMaxV();
            }
            out.vertex(m, x, y, z).texture(u, v)
                    .color((int) (r * shade), (int) (g * shade), (int) (b * shade), Math.round(opacity * 255f));
        }
    }

    @Override public VertexConsumer vertex(float x, float y, float z) {
        if (size >= STRIDE * 16384) throw new IllegalArgumentException("Death model is too large");
        if (size == data.length) data = Arrays.copyOf(data, size * 2);
        data[size++] = x; data[size++] = y; data[size++] = z;
        data[size++] = 0; data[size++] = 0; data[size++] = 1;
        return this;
    }
    @Override public VertexConsumer texture(float u, float v) {
        data[size-3] = u; data[size-2] = v;
        return this;
    }
    @Override public VertexConsumer normal(float x, float y, float z) {
        data[size-1] = Math.clamp(0.82f + y * 0.16f - x * 0.10f - z * 0.05f, 0.58f, 1f);
        return this;
    }
    @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
    @Override public VertexConsumer overlay(int u, int v) { return this; }
    @Override public VertexConsumer light(int u, int v) { return this; }
}
