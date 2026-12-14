package com.snowless.visual.mixin;

import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntityRenderer.class)
public interface LivingEntityRendererInvoker {
    /** Масштаб модели конкретного рендерера (у игрока 0.9375, у гаста 4.5 и т.д.) */
    @Invoker("scale")
    void snowless$invokeScale(LivingEntityRenderState state, MatrixStack matrices);
}
