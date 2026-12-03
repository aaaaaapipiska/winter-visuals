package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityStepSoundMixin {
    @Shadow public abstract void playSound(SoundEvent sound, float volume, float pitch);
    @Shadow public abstract World getWorld();

    @Inject(method = "playStepSound", at = @At("HEAD"), cancellable = true)
    private void snowless$snowStep(BlockPos pos, BlockState state, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.snowSteps) return;
        World world = this.getWorld();
        if (world != null && world.isClient) {
            Entity self = (Entity) (Object) this;
            if (self == MinecraftClient.getInstance().player) {
                float pitch = 0.88F + (float) (Math.random() * 0.24F);
                this.playSound(SoundEvents.BLOCK_SNOW_STEP, SnowlessClient.CONFIG.getSnowStepVolume(), pitch);
                ci.cancel();
            }
        }
    }
}