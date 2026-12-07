package com.snowless.visual.mixin;

import com.snowless.visual.util.FlexAuraController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GrimAC-safe 8-way MoveFix + Legal 1-Tick W-Tap + Auto-Jump for Minecraft 1.21.4.
 */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends Input {

    @Inject(method = "tick", at = @At("TAIL"))
    private void snowless$onTickTail(CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        if (player == null) {
            return;
        }

        FlexAuraController.setMoveFixBlocksSprint(false);

        PlayerInput current = this.playerInput;
        boolean forward = current.forward();
        boolean backward = current.backward();
        boolean left = current.left();
        boolean right = current.right();
        boolean jump = current.jump();
        boolean sneak = current.sneak();
        boolean sprint = current.sprint();

        boolean modified = false;

        // 1. Optional Auto-Jump synced to weapon cooldown
        if (FlexAuraController.shouldForceJump()) {
            jump = true;
            modified = true;
        }

        // 2. Exact 8-direction GrimAC MoveFix (zero diagonal distortion on W+A / W+D)
        if (FlexAuraController.isMoveFixActive() && (this.movementForward != 0.0F || this.movementSideways != 0.0F)) {
            float realYaw = player.getYaw();
            float serverYaw = FlexAuraController.getMoveFixYaw();
            float deltaRad = (float) Math.toRadians(MathHelper.wrapDegrees(realYaw - serverYaw));

            float cos = MathHelper.cos(deltaRad);
            float sin = MathHelper.sin(deltaRad);

            float desiredFwd = this.movementForward * cos + this.movementSideways * sin;
            float desiredSide = this.movementSideways * cos - this.movementForward * sin;

            int bestFwd = 0;
            int bestSide = 0;
            float bestDot = -Float.MAX_VALUE;

            for (int f = -1; f <= 1; f++) {
                for (int s = -1; s <= 1; s++) {
                    if (f == 0 && s == 0) {
                        continue;
                    }
                    float len = MathHelper.sqrt((float) (f * f + s * s));
                    float dot = (desiredFwd * (f / len)) + (desiredSide * (s / len));
                    if (dot > bestDot) {
                        bestDot = dot;
                        bestFwd = f;
                        bestSide = s;
                    }
                }
            }

            forward = bestFwd > 0;
            backward = bestFwd < 0;
            left = bestSide > 0;
            right = bestSide < 0;

            this.movementForward = (float) bestFwd;
            this.movementSideways = (float) bestSide;

            if (!forward) {
                sprint = false;
                player.setSprinting(false);
                FlexAuraController.setMoveFixBlocksSprint(true);
            }
            modified = true;
        }

        // 3. Legal 1-Tick W-Tap for guaranteed 1.5x crits
        if (FlexAuraController.shouldForceReleaseForward()) {
            forward = false;
            sprint = false;
            this.movementForward = backward ? -1.0F : 0.0F;
            player.setSprinting(false);
            modified = true;
        }

        if (modified) {
            this.playerInput = new PlayerInput(forward, backward, left, right, jump, sneak, sprint);
        }
    }
}