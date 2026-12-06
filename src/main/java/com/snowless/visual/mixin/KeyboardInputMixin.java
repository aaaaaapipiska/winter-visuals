package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.FlexAuraController;
import com.snowless.visual.util.ImpactModeController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends Input {

    @Inject(method = "tick", at = @At("TAIL"))
    private void snowless$syncDirectionalInput(CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null) return;

        // 1. Легальный 1-тиковый W-tap для 1.21.4 (синхронный PlayerInputC2SPacket + STOP_SPRINTING)
        boolean dropSprint = FlexAuraController.shouldDropSprint() || ImpactModeController.shouldDropSprint();
        boolean wTapActive = false;
        if (dropSprint) {
            PlayerInput cur = this.playerInput;
            if (client.player.isSprinting()) {
                this.playerInput = new PlayerInput(
                        false, cur.backward(), cur.left(), cur.right(),
                        cur.jump(), cur.sneak(), false
                );
                this.movementForward = cur.backward() ? -1.0f : 0.0f;
                wTapActive = true;
            } else if (cur.sprint()) {
                this.playerInput = new PlayerInput(
                        cur.forward(), cur.backward(), cur.left(), cur.right(),
                        cur.jump(), cur.sneak(), false
                );
            }
        }

        // На тике W-tap не перезаписываем forward обратно через MoveFix
        if (wTapActive) return;

        // 2. Синхронизация WASD под серверный угол поворота (для FlexAura / CrushAura)
        boolean useFlex = FlexAuraController.isMotionSyncActive();
        boolean useCrush = !useFlex
                && SnowlessClient.CONFIG != null
                && SnowlessClient.CONFIG.crushAuraMoveFix
                && CrushAuraController.hasActiveSilentYaw();
        if (!useFlex && !useCrush) return;

        float rawFwd = this.movementForward;
        float rawSide = this.movementSideways;
        if (rawFwd == 0.0f && rawSide == 0.0f) return;

        float realYaw = client.player.getYaw();
        float targetYaw = useFlex ? FlexAuraController.getFocusYaw() : CrushAuraController.getSilentYaw();
        if (Math.abs(MathHelper.wrapDegrees(targetYaw - realYaw)) < 0.75f) return;

        float rSin = MathHelper.sin(realYaw * 0.017453292f);
        float rCos = MathHelper.cos(realYaw * 0.017453292f);
        double wantX = rawSide * rCos - rawFwd * rSin;
        double wantZ = rawFwd * rCos + rawSide * rSin;

        float sSin = MathHelper.sin(targetYaw * 0.017453292f);
        float sCos = MathHelper.cos(targetYaw * 0.017453292f);

        double bestDot = -Double.MAX_VALUE;
        int bestSide = 0;
        int bestFwd = 0;

        for (int s = -1; s <= 1; s++) {
            for (int f = -1; f <= 1; f++) {
                if (s == 0 && f == 0) continue;
                double len = Math.hypot(s, f);
                double nx = s / len;
                double nz = f / len;
                double wx = nx * sCos - nz * sSin;
                double wz = nz * sCos + nx * sSin;
                double dot = wx * wantX + wz * wantZ;
                if (dot > bestDot) {
                    bestDot = dot;
                    bestSide = s;
                    bestFwd = f;
                }
            }
        }

        PlayerInput cur = this.playerInput;
        boolean allowSprint = !dropSprint && cur.sprint() && bestFwd > 0;
        this.playerInput = new PlayerInput(
                bestFwd > 0,
                bestFwd < 0,
                bestSide > 0,
                bestSide < 0,
                cur.jump(),
                cur.sneak(),
                allowSprint
        );
        this.movementForward = bestFwd;
        this.movementSideways = bestSide;
    }
}