package com.snowless.visual.mixin;

import com.snowless.visual.util.XRayController;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractBlock.AbstractBlockState.class)
public abstract class AbstractBlockStateMixin {

    @Inject(method = "getRenderType", at = @At("HEAD"), cancellable = true)
    private void snowless$xrayRenderType(CallbackInfoReturnable<BlockRenderType> cir) {
        if (XRayController.shouldHide((BlockState) (Object) this)) {
            cir.setReturnValue(BlockRenderType.INVISIBLE);
        }
    }

    @Inject(method = "isOpaque", at = @At("HEAD"), cancellable = true)
    private void snowless$xrayOpaque(CallbackInfoReturnable<Boolean> cir) {
        if (XRayController.shouldHide((BlockState) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isOpaqueFullCube", at = @At("HEAD"), cancellable = true, require = 0)
    private void snowless$xrayOpaqueFullCube(CallbackInfoReturnable<Boolean> cir) {
        if (XRayController.shouldHide((BlockState) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "getAmbientOcclusionLightLevel", at = @At("HEAD"), cancellable = true)
    private void snowless$xrayAoLight(BlockView world, BlockPos pos, CallbackInfoReturnable<Float> cir) {
        if (XRayController.isEnabled()) {
            cir.setReturnValue(1.0f);
        }
    }
}