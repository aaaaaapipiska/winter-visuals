package com.snowless.visual.mixin;

import com.snowless.visual.util.AppleSkins;
import com.snowless.visual.util.SwordSkins;
import com.snowless.visual.util.PvpSkins;
import net.minecraft.client.item.ItemModelManager;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.component.ComponentType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ModelTransformationMode;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Подмена модели меча на выбранный в косметике скин. */
@Mixin(ItemModelManager.class)
public abstract class ItemModelManagerMixin {
    @Redirect(method = "update(Lnet/minecraft/client/render/item/ItemRenderState;Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ModelTransformationMode;Lnet/minecraft/world/World;Lnet/minecraft/entity/LivingEntity;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/item/ItemStack;get(Lnet/minecraft/component/ComponentType;)Ljava/lang/Object;"))
    private Object snowless$swordSkin(ItemStack stack, ComponentType<?> type, ItemRenderState state, ItemStack stack2,
                                      ModelTransformationMode mode, World world, LivingEntity entity, int seed) {
        Object value = stack.get(type);
        if (value instanceof Identifier id) {
            Identifier themed = PvpSkins.item(id, entity);
            return AppleSkins.override(stack, entity, SwordSkins.override(stack, entity, themed));
        }
        return value;
    }
}
