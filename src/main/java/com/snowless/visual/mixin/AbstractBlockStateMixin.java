package com.snowless.visual.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.snowless.visual.util.XRayController;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * X-Ray. Эти методы зовутся миллионы раз при сборке чанков; @Inject с cancellable создавал
 * объект на каждый вызов даже с выключенным X-Ray. @ModifyReturnValue — без выделений.
 */
@Mixin(AbstractBlock.AbstractBlockState.class)
public abstract class AbstractBlockStateMixin {

    @ModifyReturnValue(method = "getRenderType", at = @At("RETURN"))
    private BlockRenderType snowless$xrayRenderType(BlockRenderType original) {
        if (XRayController.isEnabled() && XRayController.shouldHide((BlockState) (Object) this)) return BlockRenderType.INVISIBLE;
        return original;
    }

    @ModifyReturnValue(method = "isOpaque", at = @At("RETURN"))
    private boolean snowless$xrayOpaque(boolean original) {
        if (original && XRayController.isEnabled() && XRayController.shouldHide((BlockState) (Object) this)) return false;
        return original;
    }

    @ModifyReturnValue(method = "isOpaqueFullCube", at = @At("RETURN"), require = 0)
    private boolean snowless$xrayOpaqueFullCube(boolean original) {
        if (original && XRayController.isEnabled() && XRayController.shouldHide((BlockState) (Object) this)) return false;
        return original;
    }

    @ModifyReturnValue(method = "getAmbientOcclusionLightLevel", at = @At("RETURN"))
    private float snowless$xrayAoLight(float original) {
        return XRayController.isEnabled() ? 1.0f : original;
    }
}
