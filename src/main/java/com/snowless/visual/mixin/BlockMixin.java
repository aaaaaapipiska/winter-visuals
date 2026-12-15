package com.snowless.visual.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.snowless.visual.util.XRayController;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Block.class)
public class BlockMixin {

    @ModifyReturnValue(method = "shouldDrawSide", at = @At("RETURN"))
    private static boolean snowless$xrayShouldDrawSide(boolean original, BlockState state, BlockState otherState, Direction side) {
        if (!XRayController.isEnabled()) return original;
        if (!XRayController.isVisible(state)) return false;
        if (!XRayController.isVisible(otherState)) return true;
        return original;
    }
}
