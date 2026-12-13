package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * FlexAuraController v4 — Full Silent KillAura for 1.21.4 (GrimAC / Polar / FunTime / DexLand / Aternos).
 * Fully bridged with ClientPlayerEntityMixin, EntityMixin, LivingEntityMixin, and KeyboardInputMixin.
 */
public final class FlexAuraController {

    private static boolean active = false;
    private static boolean returningToCamera = false;
    private static boolean initialized = false;
    private static boolean needExitGcdAlign = false;

    private static LivingEntity currentTarget = null;
    private static int lastTargetId = -1;

    // Silent server rotation planned for this tick's sendMovementPackets()
    private static float serverYaw = 0.0F;
    private static float serverPitch = 0.0F;

    // Confirmed server state from ClientPlayerEntityMixin TAIL
    private static float lastSentYaw = 0.0F;
    private static float lastSentPitch = 0.0F;
    private static boolean serverSprinting = false;
    private static boolean hasLastSent = false;

    // Event-driven aim point inside hitbox
    private static double aimGoalX = 0.0D;
    private static double aimGoalY = 0.58D;
    private static double aimGoalZ = 0.0D;
    private static double aimCurX = 0.0D;
    private static double aimCurY = 0.58D;
    private static double aimCurZ = 0.0D;
    private static long nextAimShiftMs = 0L;

    // Organic strafe-reversal reaction lag (suppressed before strike)
    private static double prevTargetVelX = 0.0D;
    private static double prevTargetVelZ = 0.0D;
    private static int strafeLagTicks = 0;
    private static double lagVelX = 0.0D;
    private static double lagVelZ = 0.0D;
    private static int flatPitchTicks = 0;

    // Combat timing, W-tap & ping-resilient recrit tracking
    private static long tickCounter = 0L;
    private static int prevHurtTime = 0;
    private static double prevVelY = 0.0D;
    private static long lastDamageTick = -100L;
    private static boolean wasOnGround = true;
    private static boolean recritArmed = false;
    private static long recritArmedMs = 0L;
    private static long recritLandedMs = 0L;
    // Анти-дедлок W-tap: максимум 2 последовательных тика сброса спринта
    private static int wTapStreak = 0;
    // Человеческая задержка удара (0-35 мс), чтобы хиты не ложились на метроном
    private static long strikeReadyMs = 0L;

    // Signals consumed by KeyboardInputMixin & SnowlessClient.handleAutoSprint
    private static boolean dropSprintForCrit = false;
    private static boolean forceJump = false;
    private static boolean moveFixBlocksSprint = false;

    // Randomized attack cooldown thresholds
    private static float nextCritCooldown = 0.915F;
    private static float nextGroundCooldown = 0.935F;

    // Close-range anti-helicopter anchor
    private static float closeRangeHoldYaw = 0.0F;
    private static boolean inCloseDeadZone = false;

    private FlexAuraController() {
    }

    // ==================== PUBLIC API FOR MIXINS & MODULES ====================

    public static boolean isEnabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.flexAura;
    }

    public static void toggle(MinecraftClient client) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null) return;
        cfg.flexAura = !cfg.flexAura;
        cfg.save();

        if (cfg.flexAura) {
            if (ImpactModeController.isEnabled()) {
                ImpactModeController.toggle(client);
            }
        } else {
            dropSprintForCrit = false;
            forceJump = false;
            moveFixBlocksSprint = false;
            recritArmed = false;
            wTapStreak = 0;
            strikeReadyMs = 0L;
        }

        if (client != null && client.player != null) {
            String st = cfg.flexAura ? "§aON" : "§7OFF";
            client.player.sendMessage(Text.literal("§bSnowless §7• §fFlexAura " + st), true);
        }
    }

    public static boolean hasActiveFocus() {
        return (active || returningToCamera) && Float.isFinite(serverYaw) && Float.isFinite(serverPitch);
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isSilentRotating() {
        return hasActiveFocus();
    }

    public static boolean isMotionSyncActive() {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        return cfg != null && cfg.flexMotionSync && hasActiveFocus();
    }

    public static boolean isMoveFixActive() {
        return isMotionSyncActive();
    }

    public static float getFocusYaw() {
        return serverYaw;
    }

    public static float getFocusPitch() {
        float base = MathHelper.clamp(serverPitch, -89.8F, 89.8F);
        // Органический микно-шум питча для GrimAC/FunTime: отправляемый питч никогда не стоит ровно
        float noise = (float) Math.sin(System.currentTimeMillis() * 0.0021) * 0.40F
                + (float) Math.sin(System.currentTimeMillis() * 0.00093 + 2.1) * 0.22F;
        return MathHelper.clamp(base + noise, -89.8F, 89.8F);
    }

    public static float getServerYaw() {
        return serverYaw;
    }

    public static float getServerPitch() {
        return getFocusPitch();
    }

    public static float getMoveFixYaw() {
        return serverYaw;
    }

    public static LivingEntity getCurrentTarget() {
        return currentTarget;
    }

    public static boolean shouldDropSprint() {
        return isEnabled() && dropSprintForCrit;
    }

    public static boolean shouldForceReleaseForward() {
        return shouldDropSprint();
    }

    public static boolean shouldForceJump() {
        return isEnabled() && forceJump;
    }

    public static boolean shouldBlockAutoSprint(ClientPlayerEntity player) {
        if (player == null || !isEnabled()) return false;
        return dropSprintForCrit || (isMotionSyncActive() && moveFixBlocksSprint);
    }

    public static void setMoveFixBlocksSprint(boolean blocked) {
        moveFixBlocksSprint = blocked;
    }

    public static void onMovementPacketSent(float yaw, float pitch, boolean sprinting) {
        lastSentYaw = yaw;
        lastSentPitch = pitch;
        serverSprinting = sprinting;
        hasLastSent = true;
    }

    public static void onServerRotationSent(float yaw, float pitch, boolean sprinting) {
        onMovementPacketSent(yaw, pitch, sprinting);
    }

    public static void alignCameraOnExitIfNeeded(ClientPlayerEntity player) {
        if (!needExitGcdAlign || player == null || !hasLastSent) {
            needExitGcdAlign = false;
            return;
        }
        needExitGcdAlign = false;

        MinecraftClient client = MinecraftClient.getInstance();
        double mouseMult = getVanillaMouseMult(client);
        double gcd = Math.max(1.0E-4D, mouseMult * (double) 0.15F);

        float dYaw = MathHelper.wrapDegrees(player.getYaw() - lastSentYaw);
        float dPitch = MathHelper.clamp(player.getPitch(), -89.8F, 89.8F) - lastSentPitch;

        long stepsYaw = Math.round(dYaw / gcd);
        long stepsPitch = Math.round(dPitch / gcd);

        float snappedYaw = lastSentYaw + (float) (stepsYaw * mouseMult) * 0.15F;
        float snappedPitch = MathHelper.clamp(lastSentPitch + (float) (stepsPitch * mouseMult) * 0.15F, -89.8F, 89.8F);

        float diffYaw = snappedYaw - player.getYaw();
        float diffPitch = snappedPitch - player.getPitch();
        if (Float.isFinite(diffYaw) && Float.isFinite(diffPitch)
                && Math.abs(diffYaw) <= (float) gcd && Math.abs(diffPitch) <= (float) gcd) {
            player.setYaw(snappedYaw);
            player.prevYaw += diffYaw;
            player.setPitch(snappedPitch);
            player.prevPitch = MathHelper.clamp(player.prevPitch + diffPitch, -89.8F, 89.8F);
        }
    }

    public static void onServerTeleport(ClientPlayerEntity player) {
        reset();
        if (player != null) {
            serverYaw = player.getYaw();
            serverPitch = player.getPitch();
            lastSentYaw = serverYaw;
            lastSentPitch = serverPitch;
            serverSprinting = player.isSprinting();
            hasLastSent = true;
            initialized = true;
        } else {
            hasLastSent = false;
        }
    }

    public static void reset() {
        active = false;
        returningToCamera = false;
        initialized = false;
        needExitGcdAlign = false;
        currentTarget = null;
        lastTargetId = -1;
        dropSprintForCrit = false;
        forceJump = false;
        moveFixBlocksSprint = false;
        recritArmed = false;
        recritArmedMs = 0L;
        recritLandedMs = 0L;
        wTapStreak = 0;
        strikeReadyMs = 0L;
        strafeLagTicks = 0;
        inCloseDeadZone = false;
        flatPitchTicks = 0;
    }

    // ==================== MAIN TICK LOOP ====================

    public static void onStartTick(MinecraftClient client) {
        if (client == null || client.player == null || client.world == null) {
            reset();
            hasLastSent = false;
            return;
        }

        tickCounter++;
        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;

        forceJump = false;
        dropSprintForCrit = false;

        updateDamageAndRecritState(player);

        if (cfg == null || !cfg.flexAura || client.currentScreen != null) {
            moveFixBlocksSprint = false;
            if (active || returningToCamera) {
                stepReturnToCamera(client, player);
            } else {
                syncWithRealCamera(player);
            }
            currentTarget = null;
            return;
        }

        if (!initialized) {
            syncWithRealCamera(player);
            if (!hasLastSent) {
                lastSentYaw = player.getYaw();
                lastSentPitch = player.getPitch();
                serverSprinting = player.isSprinting();
                hasLastSent = true;
            }
            initialized = true;
        }

        if (shouldPauseForAction(client, player, cfg)) {
            active = false;
            currentTarget = null;
            stepReturnToCamera(client, player);
            return;
        }

        LivingEntity target = acquireTarget(client, player, cfg);
        if (target == null) {
            active = false;
            currentTarget = null;
            lastTargetId = -1;
            inCloseDeadZone = false;
            stepReturnToCamera(client, player);
            return;
        }

        if (target.getId() != lastTargetId) {
            lastTargetId = target.getId();
            prevTargetVelX = target.getX() - target.prevX;
            prevTargetVelZ = target.getZ() - target.prevZ;
            strafeLagTicks = 0;
            inCloseDeadZone = false;
            pickNewAimOffset(true);
        }

        currentTarget = target;
        TargetTracker.setTarget(target);
        active = true;
        returningToCamera = false;

        // 1. Update silent server rotation for this tick's movement packet
        updateSilentRotation(client, player, target, cfg);

        // 2. Unified attack / auto-crit / recrit / 1-tick W-tap / auto-jump
        runCombatAlgorithm(client, player, target, cfg);
    }

    private static boolean shouldPauseForAction(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg) {
        if (!cfg.flexPauseOnUse) return false;
        if (player.isUsingItem() || player.isBlocking()) return true;
        return client.interactionManager != null && client.interactionManager.isBreakingBlock();
    }

    private static void updateDamageAndRecritState(ClientPlayerEntity player) {
        int hurt = player.hurtTime;
        double velY = player.getVelocity().y;
        boolean onGround = player.isOnGround();

        if (hurt > prevHurtTime && hurt >= 5) {
            lastDamageTick = tickCounter;
        }

        long ticksSinceDamage = tickCounter - lastDamageTick;
        if (ticksSinceDamage >= 0 && ticksSinceDamage <= 7) {
            boolean liftedOff = (!onGround && (velY > 0.04D || (velY - prevVelY) > 0.12D)) || (wasOnGround && !onGround);
            if (liftedOff) {
                recritArmed = true;
            }
        }

        if (!canEnvironmentCrit(player)) {
            recritArmed = false;
        } else if (onGround && ticksSinceDamage > 4) {
            recritArmed = false;
        }

        prevHurtTime = hurt;
        prevVelY = velY;
        wasOnGround = onGround;
    }

    // ==================== TARGETING & ANTI-BOT ====================

    private static LivingEntity acquireTarget(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg) {
        double maxReach = cfg.getFlexRange();
        double scanRange = Math.max(cfg.getFlexScanRange(), maxReach + 0.6D);
        double maxFov = cfg.getFlexFov();
        boolean full360 = maxFov >= 355.0D;

        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        int stickyId = (currentTarget != null && currentTarget.isAlive()) ? currentTarget.getId() : -1;

        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (!isValidTarget(client, player, living, cfg)) continue;

            double dist = getDistanceToBox(player.getEyePos(), living.getBoundingBox());
            if (dist > scanRange) continue;

            Vec3d boxCenter = getBoxCenter(living.getBoundingBox());
            float[] angles = getAnglesToPoint(player.getEyePos(), boxCenter);

            if (!full360) {
                float refYaw = (living.getId() == stickyId && active) ? serverYaw : player.getYaw();
                float angleDiff = Math.abs(MathHelper.wrapDegrees(angles[0] - refYaw));
                if (angleDiff > (maxFov * 0.5D)) continue;
            }

            if (cfg.flexLineCheck && !hasLineOfSight(client, player, living)) continue;

            double yawCost = Math.abs(MathHelper.wrapDegrees(angles[0] - serverYaw)) * 0.014D;
            double score = dist + yawCost;
            if (living.getId() == stickyId) {
                score -= 0.45D;
            }

            if (score < bestScore) {
                bestScore = score;
                best = living;
            }
        }

        return best;
    }

    private static boolean isValidTarget(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        if (target == player || !target.isAlive() || target.isRemoved() || target.getHealth() <= 0.0F) {
            return false;
        }
        if (target.isSpectator()) return false;

        if (target instanceof PlayerEntity other) {
            if (other.isCreative()) return false;
            if (cfg.flexEntityFilter && isLikelyAntiCheatBot(client, player, other)) return false;
            return true;
        }

        return cfg.flexTargetMobs && target instanceof MobEntity;
    }

    private static boolean isLikelyAntiCheatBot(MinecraftClient client, ClientPlayerEntity self, PlayerEntity target) {
        String name = target.getGameProfile() != null ? target.getGameProfile().getName() : "";
        if (name == null || name.isEmpty()) return true;
        if (name.startsWith("CIT-") || name.startsWith("[NPC]") || name.contains("§")) return true;

        if (target.isInvisible()) {
            boolean hasEquip = !target.getMainHandStack().isEmpty() || !target.getOffHandStack().isEmpty();
            if (!hasEquip) {
                for (ItemStack armor : target.getArmorItems()) {
                    if (!armor.isEmpty()) { hasEquip = true; break; }
                }
            }
            if (!hasEquip) return true;
        }

        if (client.getNetworkHandler() != null && !client.isInSingleplayer()) {
            PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(target.getUuid());
            if (entry != null && entry.getProfile() != null) return false;
            if (target.age < 20 && target.getY() > self.getY() + 1.6D && !target.isOnGround()) return true;
        }

        return false;
    }

    private static boolean hasLineOfSight(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
        Vec3d eye = player.getEyePos();
        Box box = target.getBoundingBox();
        double cx = (box.minX + box.maxX) * 0.5D;
        double cz = (box.minZ + box.maxZ) * 0.5D;

        Vec3d[] probes = {
                new Vec3d(cx, MathHelper.lerp(0.78D, box.minY, box.maxY), cz),
                new Vec3d(cx, MathHelper.lerp(0.50D, box.minY, box.maxY), cz),
                new Vec3d(cx, MathHelper.lerp(0.22D, box.minY, box.maxY), cz)
        };

        for (Vec3d probe : probes) {
            BlockHitResult hit = client.world.raycast(new RaycastContext(
                    eye, probe, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
            ));
            if (hit.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    // ==================== HUMAN-LIKE GCD ROTATION ENGINE ====================

    private static void updateSilentRotation(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        Vec3d eye = player.getEyePos();
        Box box = target.getBoundingBox();
        Vec3d center = getBoxCenter(box);
        double horizDist = Math.hypot(center.x - eye.x, center.z - eye.z);

        double tvx = target.getX() - target.prevX;
        double tvz = target.getZ() - target.prevZ;
        double dot = prevTargetVelX * tvx + prevTargetVelZ * tvz;
        double prevSpeedSq = prevTargetVelX * prevTargetVelX + prevTargetVelZ * prevTargetVelZ;
        if (prevSpeedSq > 0.012D && dot < -0.002D && strafeLagTicks <= 0) {
            strafeLagTicks = ThreadLocalRandom.current().nextInt(1, 3);
            lagVelX = prevTargetVelX;
            lagVelZ = prevTargetVelZ;
        }
        prevTargetVelX = tvx;
        prevTargetVelZ = tvz;

        long nowMs = System.currentTimeMillis();
        if (nowMs >= nextAimShiftMs) {
            pickNewAimOffset(false);
        }
        aimCurX = MathHelper.lerp(0.28D, aimCurX, aimGoalX);
        aimCurY = MathHelper.lerp(0.28D, aimCurY, aimGoalY);
        aimCurZ = MathHelper.lerp(0.28D, aimCurZ, aimGoalZ);

        float cooldown = player.getAttackCooldownProgress(0.5F);
        boolean strikeSoon = cooldown >= 0.72F || recritArmed || isFallingForCrit(player) || isEnteringFall(player);

        Vec3d aimPoint;
        if (horizDist < 0.88D) {
            if (!inCloseDeadZone) {
                inCloseDeadZone = true;
                closeRangeHoldYaw = serverYaw;
            }
            aimPoint = new Vec3d(
                    MathHelper.clamp(eye.x, box.minX + 0.08D, box.maxX - 0.08D),
                    MathHelper.clamp(eye.y - 0.14D, box.minY + 0.20D, box.maxY - 0.20D),
                    MathHelper.clamp(eye.z, box.minZ + 0.08D, box.maxZ - 0.08D)
            );
        } else {
            inCloseDeadZone = false;
            double halfW = (box.maxX - box.minX) * 0.5D;
            double height = box.maxY - box.minY;

            // Аккуратное горизонтальное упреждение (0.25 тика) без вертикального перелёта
            double leadX = MathHelper.clamp(tvx * 0.25D, -0.14D, 0.14D);
            double leadZ = MathHelper.clamp(tvz * 0.25D, -0.14D, 0.14D);

            double px = center.x + aimCurX * halfW * 0.45D + leadX;
            double py = box.minY + MathHelper.clamp(aimCurY, 0.34D, 0.74D) * height;
            double pz = center.z + aimCurZ * halfW * 0.45D + leadZ;

            if (strafeLagTicks > 0) {
                if (!strikeSoon) {
                    px += lagVelX * (0.55D * strafeLagTicks);
                    pz += lagVelZ * (0.55D * strafeLagTicks);
                }
                strafeLagTicks--;
            }

            // Жёстко держим точку внутри хитбокса перед ударом
            px = MathHelper.clamp(px, box.minX + 0.08D, box.maxX - 0.08D);
            py = MathHelper.clamp(py, box.minY + 0.22D, box.maxY - 0.20D);
            pz = MathHelper.clamp(pz, box.minZ + 0.08D, box.maxZ - 0.08D);

            aimPoint = new Vec3d(px, py, pz);
        }

        float[] desired = getAnglesToPoint(eye, aimPoint);
        if (inCloseDeadZone && horizDist < 0.36D) {
            desired[0] = closeRangeHoldYaw;
        }

        float rawYawDiff = MathHelper.wrapDegrees(desired[0] - serverYaw);
        float rawPitchDiff = desired[1] - serverPitch;

        double smoothFactor = cfg.getFlexSmooth();
        double variance = ThreadLocalRandom.current().nextDouble(0.92D, 1.08D);

        float maxYawStep = (float) ((strikeSoon ? MathHelper.lerp(smoothFactor, 32.0D, 66.0D) : MathHelper.lerp(smoothFactor, 18.0D, 40.0D)) * variance);
        float maxPitchStep = (float) ((strikeSoon ? MathHelper.lerp(smoothFactor, 22.0D, 42.0D) : MathHelper.lerp(smoothFactor, 12.0D, 26.0D)) * variance);

        float yawScale = strikeSoon ? 0.92F : 0.65F;
        float pitchScale = strikeSoon ? 0.88F : 0.60F;

        float stepYaw = MathHelper.clamp(rawYawDiff * yawScale, -maxYawStep, maxYawStep);
        float stepPitch = MathHelper.clamp(rawPitchDiff * pitchScale, -maxPitchStep, maxPitchStep);

        if (strikeSoon && Math.abs(rawYawDiff) <= maxYawStep) stepYaw = rawYawDiff;
        if (strikeSoon && Math.abs(rawPitchDiff) <= maxPitchStep) stepPitch = rawPitchDiff;

        applyQuantizedStep(client, stepYaw, stepPitch, rawPitchDiff);
    }

    private static void stepReturnToCamera(MinecraftClient client, ClientPlayerEntity player) {
        if (!initialized) {
            syncWithRealCamera(player);
            returningToCamera = false;
            return;
        }

        float yawDiff = MathHelper.wrapDegrees(player.getYaw() - serverYaw);
        float pitchDiff = player.getPitch() - serverPitch;

        if (Math.abs(yawDiff) <= 1.6F && Math.abs(pitchDiff) <= 1.6F) {
            syncWithRealCamera(player);
            returningToCamera = false;
            needExitGcdAlign = true;
            return;
        }

        returningToCamera = true;
        float maxYaw = 46.0F * (float) ThreadLocalRandom.current().nextDouble(0.92D, 1.08D);
        float maxPitch = 32.0F * (float) ThreadLocalRandom.current().nextDouble(0.92D, 1.08D);

        float stepYaw = MathHelper.clamp(yawDiff * 0.72F, -maxYaw, maxYaw);
        float stepPitch = MathHelper.clamp(pitchDiff * 0.72F, -maxPitch, maxPitch);

        if (Math.abs(yawDiff) <= maxYaw) stepYaw = yawDiff;
        if (Math.abs(pitchDiff) <= maxPitch) stepPitch = pitchDiff;

        applyQuantizedStep(client, stepYaw, stepPitch, pitchDiff);
    }

    private static void applyQuantizedStep(MinecraftClient client, float deltaYaw, float deltaPitch, float rawPitchError) {
        double mouseMult = getVanillaMouseMult(client);
        double gcd = Math.max(1.0E-4D, mouseMult * (double) 0.15F);

        long yawTicks = Math.round(deltaYaw / gcd);
        long pitchTicks = Math.round(deltaPitch / gcd);

        if (Math.abs(deltaYaw) > 2.5F && pitchTicks == 0L) {
            flatPitchTicks++;
            if (flatPitchTicks >= 3) {
                pitchTicks = (rawPitchError >= 0.0F) ? 1L : -1L;
                flatPitchTicks = 0;
            }
        } else {
            flatPitchTicks = 0;
        }

        float qYaw = (float) (yawTicks * mouseMult) * 0.15F;
        float qPitch = (float) (pitchTicks * mouseMult) * 0.15F;

        serverYaw = serverYaw + qYaw;
        serverPitch = MathHelper.clamp(serverPitch + qPitch, -89.8F, 89.8F);
    }

    private static double getVanillaMouseMult(MinecraftClient client) {
        double sens = (client != null && client.options != null)
                ? client.options.getMouseSensitivity().getValue() : 0.5D;
        double f = sens * (double) 0.6F + (double) 0.2F;
        return f * f * f * 8.0D;
    }

    private static void pickNewAimOffset(boolean immediate) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        aimGoalX = rng.nextDouble(-0.44D, 0.44D);
        aimGoalY = rng.nextDouble(0.45D, 0.72D);
        aimGoalZ = rng.nextDouble(-0.44D, 0.44D);
        if (immediate) {
            aimCurX = aimGoalX;
            aimCurY = aimGoalY;
            aimCurZ = aimGoalZ;
        }
        nextAimShiftMs = System.currentTimeMillis() + rng.nextLong(320L, 500L);
    }

    private static void syncWithRealCamera(ClientPlayerEntity player) {
        serverYaw = player.getYaw();
        serverPitch = player.getPitch();
    }

    // ==================== UNIFIED COMBAT ALGORITHM ====================

    private static void runCombatAlgorithm(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        if (client.interactionManager == null) return;

        double maxReach = cfg.getFlexRange();
        Vec3d eye = player.getEyePos();
        Box targetBox = target.getBoundingBox();
        double dist = getDistanceToBox(eye, targetBox);

        float cooldown = player.getAttackCooldownProgress(0.5F);
        float nextTickCooldown = player.getAttackCooldownProgress(1.5F);

        boolean envAllowsCrit = canEnvironmentCrit(player);
        boolean ceilingClear = isCeilingClear(client, player);

        // 1. Авто-прыжок под КД (отдельный тумблер)
        if (cfg.flexAutoJump
                && envAllowsCrit
                && ceilingClear
                && player.isOnGround()
                && dist <= maxReach + 0.90D
                && cooldown >= 0.42F
                && !client.options.backKey.isPressed()) {
            forceJump = true;
        }

        if (dist > maxReach + 0.65D) {
            return;
        }

        boolean fallingNow = isFallingForCrit(player);
        boolean enteringFallNow = isEnteringFall(player);
        boolean recritActive = cfg.flexRecrit && recritArmed && envAllowsCrit;
        boolean wantCrit = envAllowsCrit && (cfg.flexSmartTiming || recritActive);

        // 2. 1-тиковый легальный W-tap перед входом в падение (не тормозит полёт на следующих тиках)
        if (cfg.flexSprintReset && wantCrit && !player.isOnGround()) {
            boolean readyNextTick = nextTickCooldown >= nextCritCooldown - 0.02F;
            if ((fallingNow || enteringFallNow) && readyNextTick && target.hurtTime <= 3) {
                dropSprintForCrit = true;
            }
        }

        if (dist > maxReach) return;

        int maxHurtTime = (wantCrit && fallingNow) ? 2 : 1;
        if (target.hurtTime > maxHurtTime) return;

        // Проверка пересечения реального серверного луча (lastSentYaw/Pitch) с хитбоксом цели
        if (!doesServerRayHitBox(eye, lastSentYaw, lastSentPitch, targetBox, maxReach + 0.14D)) {
            return;
        }

        // 3. Выполнение крита / перекрита / комбо
        if (wantCrit) {
            if (fallingNow) {
                if (cooldown < nextCritCooldown) return;
                if (cfg.flexSprintReset && (serverSprinting || player.isSprinting())) {
                    dropSprintForCrit = true;
                    return;
                }
                executeAttack(client, player, target);
                recritArmed = false;
                return;
            }

            if (player.isOnGround()) {
                boolean aboutToJump = forceJump || client.options.jumpKey.isPressed();
                if (!aboutToJump || !ceilingClear) {
                    if (cooldown >= nextGroundCooldown) {
                        executeAttack(client, player, target);
                        if (cfg.flexSprintReset && player.isSprinting()) {
                            dropSprintForCrit = true;
                        }
                    }
                }
            }
            return;
        }

        if (cooldown >= nextGroundCooldown) {
            executeAttack(client, player, target);
        }
    }

    private static void executeAttack(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        dropSprintForCrit = false;

        pickNewAimOffset(false);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        nextCritCooldown = (float) rng.nextDouble(0.91D, 0.955D);
        nextGroundCooldown = (float) rng.nextDouble(0.92D, 0.97D);
    }

    // ==================== PHYSICS & GEOMETRY HELPERS ====================

    private static boolean canEnvironmentCrit(ClientPlayerEntity player) {
        return !player.isTouchingWater()
                && !player.isSubmergedInWater()
                && !player.isInLava()
                && !player.isClimbing()
                && !player.hasStatusEffect(StatusEffects.BLINDNESS)
                && !player.hasVehicle()
                && !player.getAbilities().flying
                && !player.isGliding();
    }

    private static boolean isFallingForCrit(ClientPlayerEntity player) {
        return !player.isOnGround()
                && player.fallDistance > 0.035F
                && player.getVelocity().y < -0.02D;
    }

    private static boolean isEnteringFall(ClientPlayerEntity player) {
        if (player.isOnGround()) return false;
        double vy = player.getVelocity().y;
        return vy <= 0.08D && vy > -0.75D;
    }

    private static boolean isCeilingClear(MinecraftClient client, ClientPlayerEntity player) {
        Box checkBox = player.getBoundingBox().offset(0.0D, 0.55D, 0.0D);
        return client.world.isSpaceEmpty(player, checkBox);
    }

    private static boolean doesServerRayHitBox(Vec3d eye, float yaw, float pitch, Box box, double reach) {
        if (box.contains(eye)) return true;
        Vec3d dir = Vec3d.fromPolar(pitch, yaw);
        Vec3d end = eye.add(dir.multiply(reach));
        Optional<Vec3d> hit = box.expand(0.08D).raycast(eye, end);
        return hit.isPresent();
    }

    private static float[] getAnglesToPoint(Vec3d from, Vec3d to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double horiz = Math.max(1.0E-4D, Math.sqrt(dx * dx + dz * dz));
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));
        return new float[] { yaw, MathHelper.clamp(pitch, -89.8F, 89.8F) };
    }

    private static Vec3d getBoxCenter(Box box) {
        return new Vec3d(
                (box.minX + box.maxX) * 0.5D,
                (box.minY + box.maxY) * 0.5D,
                (box.minZ + box.maxZ) * 0.5D
        );
    }

    private static double getDistanceToBox(Vec3d point, Box box) {
        double clampedX = MathHelper.clamp(point.x, box.minX, box.maxX);
        double clampedY = MathHelper.clamp(point.y, box.minY, box.maxY);
        double clampedZ = MathHelper.clamp(point.z, box.minZ, box.maxZ);
        return point.distanceTo(new Vec3d(clampedX, clampedY, clampedZ));
    }
}