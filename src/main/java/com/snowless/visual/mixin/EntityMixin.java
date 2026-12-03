package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityMixin {

    @Shadow public abstract float getYaw();
    @Shadow public abstract Vec3d getVelocity();
    @Shadow public abstract void setVelocity(Vec3d velocity);

    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void snowless$handleLookDirection(double cursorDeltaX, double cursorDeltaY, CallbackInfo ci) {
        if (ImpactModeController.isApplyingRotation() || ZoomController.isApplyingLook()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || (Object) this != client.player) return;

        if (InspectCamera.isActive()) {
            InspectCamera.addMouseDelta((float) cursorDeltaX, (float) cursorDeltaY);
            ci.cancel();
            return;
        }

        if (ImpactModeController.isTracking()) {
            if (ImpactModeController.onUserMouseMove(client.player, cursorDeltaX, cursorDeltaY)) {
                ci.cancel();
                return;
            }
        }

        if (ZoomController.isZoomed()) {
            double mult = ZoomController.getSensitivityMultiplier();
            ZoomController.setApplyingLook(true);
            try {
                client.player.changeLookDirection(cursorDeltaX * mult, cursorDeltaY * mult);
            } finally {
                ZoomController.setApplyingLook(false);
            }
            ci.cancel();
        }
    }

    // MoveFix: подбирает ближайшую валидную дискретную пару WASD под серверный silentYaw
    @Inject(method = "updateVelocity", at = @At("HEAD"), cancellable = true)
    private void snowless$moveFixVelocity(float speed, Vec3d movementInput, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.crushAuraMoveFix) return;
        if (!CrushAuraController.hasActiveSilentYaw()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || (Object) this != client.player) return;

        double horizSq = movementInput.x * movementInput.x + movementInput.z * movementInput.z;
        if (horizSq < 1.0E-6) return;

        float realYaw = this.getYaw();
        float serverYaw = CrushAuraController.getSilentYaw();
        if (Math.abs(MathHelper.wrapDegrees(serverYaw - realYaw)) < 1.0f) return;

        // Желаемое мировое направление движения от реальной камеры игрока
        float rSin = MathHelper.sin(realYaw * 0.017453292f);
        float rCos = MathHelper.cos(realYaw * 0.017453292f);
        double wantX = movementInput.x * rCos - movementInput.z * rSin;
        double wantZ = movementInput.z * rCos + movementInput.x * rSin;

        float sSin = MathHelper.sin(serverYaw * 0.017453292f);
        float sCos = MathHelper.cos(serverYaw * 0.017453292f);
        double scale = Math.min(1.0, Math.sqrt(horizSq));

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

        Vec3d fixedInput = new Vec3d(bestSide * scale, movementInput.y, bestFwd * scale);
        double d = fixedInput.lengthSquared();
        if (d >= 1.0E-7) {
            Vec3d scaled = (d > 1.0 ? fixedInput.normalize() : fixedInput).multiply(speed);
            Vec3d velAdd = new Vec3d(
                    scaled.x * sCos - scaled.z * sSin,
                    scaled.y,
                    scaled.z * sCos + scaled.x * sSin
            );
            this.setVelocity(this.getVelocity().add(velAdd));
        }
        ci.cancel();
    }
}