package com.snowless.visual.mixin;

import com.snowless.visual.util.XRayController;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Block.class)
public class BlockMixin {

    @Inject(method = "shouldDrawSide", at = @At("HEAD"), cancellable = true)
    private static void snowless$xrayShouldDrawSide(BlockState state, BlockState otherState, Direction side,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (!XRayController.isEnabled()) return;
        if (!XRayController.isVisible(state)) {
            cir.setReturnValue(false);
        } else if (!XRayController.isVisible(otherState)) {
            cir.setReturnValue(true);
        }
    }
}