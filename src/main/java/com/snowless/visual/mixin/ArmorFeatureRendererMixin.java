package com.snowless.visual.mixin;

import com.snowless.visual.util.ArmorSkins;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.ArmorFeatureRenderer;
import net.minecraft.client.render.entity.state.BipedEntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.equipment.EquipmentAsset;
import net.minecraft.registry.RegistryKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Скин брони из косметики: подменяет ассет алмазной/незеритовой брони только на своём игроке. */
@Mixin(ArmorFeatureRenderer.class)
public abstract class ArmorFeatureRendererMixin {
    /** Толпа: дальним чужим игрокам броню не рисуем (по 4 модели на человека). */
    @Inject(method = "render(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;ILnet/minecraft/client/render/entity/state/BipedEntityRenderState;FF)V",
            at = @At("HEAD"), cancellable = true)
    private void snowless$liteFar(MatrixStack matrices, VertexConsumerProvider vcp, int light, BipedEntityRenderState state,
                                  float limbAngle, float limbDistance, CallbackInfo ci) {
        if (state instanceof PlayerEntityRenderState ps && com.snowless.visual.util.CrowdCulling.isLiteFar(ps.id, state.squaredDistanceToCamera)) {
            ci.cancel();
        }
    }

    @Inject(method = "render(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;ILnet/minecraft/client/render/entity/state/BipedEntityRenderState;FF)V",
            at = @At("HEAD"))
    private void snowless$armorOwner(MatrixStack matrices, VertexConsumerProvider vcp, int light, BipedEntityRenderState state,
                                     float limbAngle, float limbDistance, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ArmorSkins.renderingSelf = mc.player != null && state instanceof PlayerEntityRenderState ps && ps.id == mc.player.getId();
    }

    @Inject(method = "render(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;ILnet/minecraft/client/render/entity/state/BipedEntityRenderState;FF)V",
            at = @At("RETURN"))
    private void snowless$armorOwnerEnd(MatrixStack matrices, VertexConsumerProvider vcp, int light, BipedEntityRenderState state,
                                        float limbAngle, float limbDistance, CallbackInfo ci) {
        ArmorSkins.renderingSelf = false;
    }

    @ModifyArg(method = "renderArmor",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/entity/equipment/EquipmentRenderer;render(Lnet/minecraft/client/render/entity/equipment/EquipmentModel$LayerType;Lnet/minecraft/registry/RegistryKey;Lnet/minecraft/client/model/Model;Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V"),
            index = 1)
    private RegistryKey<EquipmentAsset> snowless$armorSkin(RegistryKey<EquipmentAsset> key) {
        return ArmorSkins.override(key);
    }
}
