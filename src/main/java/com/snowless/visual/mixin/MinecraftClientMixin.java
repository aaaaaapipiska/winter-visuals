package com.snowless.visual.mixin;

import com.snowless.visual.util.CrushAuraController;
import net.minecraft.client.MinecraftClient;
import com.snowless.visual.SnowlessClient;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftClient.class)
public class MinecraftClientMixin {
    @Shadow private int itemUseCooldown;

    @Inject(method = "hasOutline", at = @At("HEAD"), cancellable = true)
    private void snowless$playerOutline(net.minecraft.entity.Entity entity, CallbackInfoReturnable<Boolean> cir) {
        var cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.playerEsp || !(entity instanceof net.minecraft.entity.player.PlayerEntity other)) return;
        var self = ((MinecraftClient)(Object)this).player;
        if (self == null || other == self || other.isSpectator() || !other.isAlive() || other.isRemoved()) return;
        int radius = Math.clamp(cfg.playerEspRadius, 4, 128);
        if (self.squaredDistanceTo(other) <= radius * radius) cir.setReturnValue(true);
    }

    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void snowless$throwExperience(CallbackInfo ci) {
        MinecraftClient mc = (MinecraftClient) (Object) this;
        var p = mc.player;
        var cfg = SnowlessClient.CONFIG;
        if (cfg == null || !cfg.ftXp || p == null || !p.isAlive() || p.isSpectator()
                || mc.currentScreen != null || mc.interactionManager == null || p.isUsingItem()
                || !mc.options.useKey.isPressed() || p.getPitch() < 70f
                || !p.getMainHandStack().isOf(Items.EXPERIENCE_BOTTLE)
                || mc.interactionManager.isBreakingBlock() || p.currentScreenHandler != p.playerScreenHandler) return;

        ci.cancel();
        itemUseCooldown = 1;
        if (p.getItemCooldownManager().isCoolingDown(p.getMainHandStack())) return;
        var hand = net.minecraft.util.Hand.MAIN_HAND;
        if (!mc.interactionManager.interactItem(p, hand).isAccepted()) return;
        p.swingHand(hand);
        if (!cfg.ftRefill || !p.getMainHandStack().isEmpty() || !p.playerScreenHandler.getCursorStack().isEmpty()) return;
        var inventory = p.getInventory();
        for (int i = 9; i < 45; i++) {
            int slot = i % 36;
            if (inventory.getStack(slot).isOf(Items.EXPERIENCE_BOTTLE)) {
                mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, i, inventory.selectedSlot, SlotActionType.SWAP, p);
                break;
            }
        }
    }


    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void snowless$crushAuraIntercept(CallbackInfoReturnable<Boolean> cir) {
        MinecraftClient self = (MinecraftClient) (Object) this;
        if (self.player == null || self.world == null) return;

        // Если прицел уже попал в сущность — работает обычный ванильный удар
        if (self.crosshairTarget != null && self.crosshairTarget.getType() == HitResult.Type.ENTITY) {
            return;
        }

        if (CrushAuraController.tryInterceptMiss(self)) {
            cir.setReturnValue(false);
        }
    }
}
