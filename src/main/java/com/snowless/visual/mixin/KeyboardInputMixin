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

    // Полноценный 1.21.4 MoveFix: вращает movementForward/Sideways и PlayerInput (для PlayerInputC2SPacket)
    @Inject(method = "tick", at = @At("TAIL"))
    private void snowless$moveFixInput(CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.crushAuraMoveFix) return;
        if (!CrushAuraController.hasActiveSilentYaw()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null) return;

        float rawFwd = this.movementForward;
        float rawSide = this.movementSideways;
        if (rawFwd == 0.0f && rawSide == 0.0f) return;

        float realYaw = client.player.getYaw();
        float serverYaw = CrushAuraController.getSilentYaw();
        if (Math.abs(MathHelper.wrapDegrees(serverYaw - realYaw)) < 0.75f) return;

        // Желаемое мировое направление движения от реальной камеры игрока
        float rSin = MathHelper.sin(realYaw * 0.017453292f);
        float rCos = MathHelper.cos(realYaw * 0.017453292f);
        double wantX = rawSide * rCos - rawFwd * rSin;
        double wantZ = rawFwd * rCos + rawSide * rSin;

        float sSin = MathHelper.sin(serverYaw * 0.017453292f);
        float sCos = MathHelper.cos(serverYaw * 0.017453292f);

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
        this.playerInput = new PlayerInput(
                bestFwd > 0,
                bestFwd < 0,
                bestSide > 0,
                bestSide < 0,
                cur.jump(),
                cur.sneak(),
                cur.sprint()
        );
        this.movementForward = bestFwd;
        this.movementSideways = bestSide;
    }
}