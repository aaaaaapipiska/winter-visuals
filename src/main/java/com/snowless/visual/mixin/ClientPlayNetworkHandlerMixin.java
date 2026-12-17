package com.snowless.visual.mixin;

import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.OffhandSwapManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.HealthUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public class ClientPlayNetworkHandlerMixin {

    @Inject(method = "onHealthUpdate", at = @At("TAIL"))
    private void snowless$onHealthUpdate(HealthUpdateS2CPacket packet, CallbackInfo ci) {
        OffhandSwapManager.onPacketUpdate(MinecraftClient.getInstance(), false);
    }

    @Inject(method = "onEntityStatus", at = @At("TAIL"))
    private void snowless$onEntityStatus(EntityStatusS2CPacket packet, CallbackInfo ci) {
        if (packet.getStatus() == EntityStatuses.USE_TOTEM_OF_UNDYING) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.world != null && mc.player != null && packet.getEntity(mc.world) == mc.player) {
                OffhandSwapManager.onPacketUpdate(mc, true);
            }
        }
    }

    @Inject(method = "onPlayerPositionLook", at = @At("TAIL"))
    private void snowless$onServerTeleport(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        com.snowless.visual.util.AutoWarden.teleported();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.player != null) {
            FlexAuraController.onServerTeleport(mc.player);
            CrushAuraController.onServerTeleport(mc.player);
            ImpactModeController.onServerTeleport(mc.player);
        }
    }
}
