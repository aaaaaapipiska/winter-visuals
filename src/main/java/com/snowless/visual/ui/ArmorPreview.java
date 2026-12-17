package com.snowless.visual.ui;

import com.snowless.visual.util.ArmorSkins;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.entity.model.ArmorEntityModel;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.model.LoadedEntityModels;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;

/** Render the two armor layers on a private pose, without changing the player or spawning entities. */
final class ArmorPreview {
    private LoadedEntityModels source;
    private ArmorEntityModel<?> outer, inner;

    void draw(DrawContext ctx, int style, String material, float x, float y, float height, float yaw) {
        LoadedEntityModels models = MinecraftClient.getInstance().getLoadedEntityModels();
        if (models != source) {
            outer = new ArmorEntityModel<>(models.getModelPart(EntityModelLayers.PLAYER_OUTER_ARMOR));
            inner = new ArmorEntityModel<>(models.getModelPart(EntityModelLayers.PLAYER_INNER_ARMOR));
            inner.head.visible = inner.leftArm.visible = inner.rightArm.visible = false;
            outer.leftArm.roll = -.12f;
            outer.rightArm.roll = .12f;
            source = models;
        }
        MatrixStack matrices = ctx.getMatrices();
        matrices.push();
        try {
            matrices.translate(x, y, 150);
            float scale = height / 2.4f;
            matrices.scale(scale, scale, -scale);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-9));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
            matrices.translate(0, -.5f, 0);
            var legs = RenderLayer.getArmorCutoutNoCull(ArmorSkins.texture(style, material, true));
            var body = RenderLayer.getArmorCutoutNoCull(ArmorSkins.texture(style, material, false));
            ctx.draw(vertices -> {
                inner.render(matrices, vertices.getBuffer(legs), LightmapTextureManager.MAX_LIGHT_COORDINATE, OverlayTexture.DEFAULT_UV);
                outer.render(matrices, vertices.getBuffer(body), LightmapTextureManager.MAX_LIGHT_COORDINATE, OverlayTexture.DEFAULT_UV);
            });
        } finally {
            matrices.pop();
        }
    }
}
