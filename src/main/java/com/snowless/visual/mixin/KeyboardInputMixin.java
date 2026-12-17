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

        FlexAuraController.setMoveFixBlocksSprint(false);

        PlayerInput cur = this.playerInput;
        boolean forward = cur.forward();
        boolean backward = cur.backward();
        boolean left = cur.left();
        boolean right = cur.right();
        boolean jump = cur.jump();
        boolean sneak = cur.sneak();
        boolean sprint = cur.sprint();
        boolean modified = false;
        if (client.currentScreen == null && com.snowless.visual.util.AutoWarden.walking()) {
            forward = true;
            sprint = com.snowless.visual.util.AutoWarden.sprinting();
            jump |= com.snowless.visual.util.AutoWarden.jumping();
            this.movementForward = 1f;
            modified = true;
        }

        // 1. Авто-прыжок под КД (FlexAura)
        if (FlexAuraController.shouldForceJump()) {
            jump = true;
            modified = true;
        }

        // 2. Синхронизация WASD под серверный угол поворота (MoveFix для FlexAura / CrushAura)
        boolean useFlex = FlexAuraController.isMotionSyncActive();
        boolean useCrush = !useFlex
                && SnowlessClient.CONFIG != null
                && SnowlessClient.CONFIG.crushAuraMoveFix
                && CrushAuraController.hasActiveSilentYaw();

        if ((useFlex || useCrush) && (this.movementForward != 0.0f || this.movementSideways != 0.0f)) {
            float realYaw = client.player.getYaw();
            float targetYaw = useFlex ? FlexAuraController.getFocusYaw() : CrushAuraController.getSilentYaw();
            if (Math.abs(MathHelper.wrapDegrees(targetYaw - realYaw)) >= 0.75f) {
                float rawFwd = this.movementForward;
                float rawSide = this.movementSideways;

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

                forward = bestFwd > 0;
                backward = bestFwd < 0;
                left = bestSide > 0;
                right = bestSide < 0;
                this.movementForward = bestFwd;
                this.movementSideways = bestSide;

                if (!forward) {
                    sprint = false;
                    if (useFlex) {
                        FlexAuraController.setMoveFixBlocksSprint(true);
                    }
                }
                modified = true;
            }
        }

        // 3. Легальный 1-тиковый W-tap для 1.21.4 (работает и для FlexAura, и для ImpactMode):
        //    - пока игрок реально бежит -> отпускаем forward ровно на 1 тик (STOP_SPRINTING)
        //    - когда спринт уже сброшен -> держим только sprint=false, не тормозя полёт вперёд
        boolean dropSprint = FlexAuraController.shouldDropSprint() || ImpactModeController.shouldDropSprint();
        if (dropSprint) {
            if (client.player.isSprinting()) {
                forward = false;
                sprint = false;
                this.movementForward = backward ? -1.0f : 0.0f;
                modified = true;
            } else if (sprint) {
                sprint = false;
                modified = true;
            }
        }

        if (modified) {
            this.playerInput = new PlayerInput(forward, backward, left, right, jump, sneak, sprint);
        }
    }
}
