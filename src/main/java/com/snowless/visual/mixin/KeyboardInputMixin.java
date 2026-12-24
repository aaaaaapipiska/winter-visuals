package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.CrushAuraController;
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

        PlayerInput cur = this.playerInput;
        boolean forward = cur.forward();
        boolean backward = cur.backward();
        boolean left = cur.left();
        boolean right = cur.right();
        boolean jump = cur.jump();
        boolean sneak = cur.sneak();
        boolean sprint = cur.sprint();
        boolean modified = false;
        if (client.currentScreen == null && com.snowless.visual.util.AutoBrewer.walking()) {
            forward = true;
            jump |= com.snowless.visual.util.AutoBrewer.jumping();
            this.movementForward = 1f;
            modified = true;
        }
        if (client.currentScreen == null && com.snowless.visual.util.AutoWarden.walking()) {
            forward = true;
            sprint = com.snowless.visual.util.AutoWarden.sprinting();
            jump |= com.snowless.visual.util.AutoWarden.jumping();
            this.movementForward = 1f;
            modified = true;
        }

        boolean useCrush = SnowlessClient.CONFIG != null
                && SnowlessClient.CONFIG.crushAuraMoveFix
                && CrushAuraController.hasActiveSilentYaw();

        if (useCrush && (this.movementForward != 0.0f || this.movementSideways != 0.0f)) {
            float realYaw = client.player.getYaw();
            float targetYaw = CrushAuraController.getSilentYaw();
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
                }
                modified = true;
            }
        }

        if (modified) {
            this.playerInput = new PlayerInput(forward, backward, left, right, jump, sneak, sprint);
        }
    }
}
