package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.ui.Lang;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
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
 * FlexAuraController v3 — Full Silent KillAura for Minecraft 1.21.4 (GrimAC / Polar / FunTime / DexLand).
 */
public final class FlexAuraController {

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.FEET,
            EquipmentSlot.LEGS,
            EquipmentSlot.CHEST,
            EquipmentSlot.HEAD
    };

    private static boolean active = false;
    private static boolean returningToCamera = false;
    private static boolean initialized = false;

    private static LivingEntity currentTarget = null;
    private static int lastTargetId = -1;

    // Planned silent server rotation for upcoming sendMovementPackets()
    private static float serverYaw = 0.0F;
    private static float serverPitch = 0.0F;

    // Rotation & sprint state already sent to the server on the previous tick
    private static float lastSentYaw = 0.0F;
    private static float lastSentPitch = 0.0F;
    private static boolean serverSprinting = false;

    // Event-driven aim point inside hitbox
    private static double aimGoalX = 0.0D;
    private static double aimGoalY = 0.58D;
    private static double aimGoalZ = 0.0D;
    private static double aimCurX = 0.0D;
    private static double aimCurY = 0.58D;
    private static double aimCurZ = 0.0D;
    private static long nextAimShiftMs = 0L;

    // Natural reaction lag on abrupt strafe reversals (suppressed right before strike)
    private static double prevTargetVelX = 0.0D;
    private static double prevTargetVelZ = 0.0D;
    private static int strafeLagTicks = 0;
    private static double lagVelX = 0.0D;
    private static double lagVelZ = 0.0D;
    private static int flatPitchTicks = 0;

    // Combat timing, W-tap & ping-resilient recrit tracking
    private static long tickCounter = 0L;
    private static int prevHurtTime = 0;
    private static long lastDamageTick = -100L;
    private static boolean wasOnGround = true;
    private static boolean recritArmed = false;

    // Input flags synchronized with KeyboardInputMixin & SnowlessClient.handleAutoSprint
    private static boolean forceReleaseForward = false;
    private static boolean forceJump = false;
    private static boolean moveFixBlocksSprint = false;
    private static int wtapPendingCritTicks = 0;

    // Randomized attack cooldown thresholds
    private static float nextCritCooldown = 0.92F;
    private static float nextGroundCooldown = 0.94F;

    // Close-range anti-helicopter anchor
    private static float closeRangeHoldYaw = 0.0F;
    private static boolean inCloseDeadZone = false;

    private FlexAuraController() {
    }

    // ==================== PUBLIC API ====================

    public static boolean isEnabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.flexAura;
    }

    public static void toggle(MinecraftClient client) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg == null) {
            return;
        }
        cfg.flexAura = !cfg.flexAura;
        cfg.save();

        if (cfg.flexAura) {
            // Avoid fighting with ImpactMode over rotations/W-tap
            if (ImpactModeController.isEnabled()) {
                ImpactModeController.toggle(client);
            }
        } else {
            forceReleaseForward = false;
            forceJump = false;
            moveFixBlocksSprint = false;
            wtapPendingCritTicks = 0;
            recritArmed = false;
        }

        if (client != null && client.player != null) {
            String st = cfg.flexAura ? "§aON" : "§7OFF";
            client.player.sendMessage(Text.literal("§bSnowless §7• §fFlexAura " + st), true);
        }
    }

    public static boolean shouldBlockAutoSprint(ClientPlayerEntity player) {
        if (player == null || !isEnabled()) {
            return false;
        }
        return forceReleaseForward || wtapPendingCritTicks > 0 || (isMoveFixActive() && moveFixBlocksSprint);
    }

    public static void setMoveFixBlocksSprint(boolean blocked) {
        moveFixBlocksSprint = blocked;
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isSilentRotating() {
        return active || returningToCamera;
    }

    public static boolean isMoveFixActive() {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        return cfg != null && cfg.flexMotionSync && isSilentRotating();
    }

    public static float getServerYaw() {
        return serverYaw;
    }

    public static float getServerPitch() {
        return serverPitch;
    }

    public static float getFocusYaw() {
        return serverYaw;
    }

    public static float getFocusPitch() {
        return serverPitch;
    }

    public static float getMoveFixYaw() {
        return serverYaw;
    }

    public static LivingEntity getCurrentTarget() {
        return currentTarget;
    }

    public static boolean shouldForceReleaseForward() {
        return forceReleaseForward;
    }

    public static boolean shouldForceJump() {
        return forceJump;
    }

    public static void onServerRotationSent(float yaw, float pitch, boolean sprinting) {
        lastSentYaw = yaw;
        lastSentPitch = pitch;
        serverSprinting = sprinting;
    }

    public static void onServerTeleport(ClientPlayerEntity player) {
        active = false;
        returningToCamera = false;
        currentTarget = null;
        lastTargetId = -1;
        forceReleaseForward = false;
        forceJump = false;
        moveFixBlocksSprint = false;
        wtapPendingCritTicks = 0;
        recritArmed = false;
        strafeLagTicks = 0;
        inCloseDeadZone = false;
        flatPitchTicks = 0;
        if (player != null) {
            serverYaw = player.getYaw();
            serverPitch = player.getPitch();
            lastSentYaw = serverYaw;
            lastSentPitch = serverPitch;
            serverSprinting = player.isSprinting();
            initialized = true;
        } else {
            initialized = false;
        }
    }

    public static void reset() {
        active = false;
        returningToCamera = false;
        initialized = false;
        currentTarget = null;
        lastTargetId = -1;
        forceReleaseForward = false;
        forceJump = false;
        moveFixBlocksSprint = false;
        wtapPendingCritTicks = 0;
        recritArmed = false;
        strafeLagTicks = 0;
        inCloseDeadZone = false;
        flatPitchTicks = 0;
    }

    // ==================== MAIN TICK LOOP ====================

    public static void onStartTick(MinecraftClient client) {
        if (client == null || client.player == null || client.world == null) {
            reset();
            return;
        }

        tickCounter++;
        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;

        // Clear single-tick signals
        forceJump = false;
        forceReleaseForward = false;

        if (wtapPendingCritTicks > 0) {
            wtapPendingCritTicks--;
        }

        updateDamageAndRecritState(player);

        if (cfg == null || !cfg.flexAura || client.currentScreen != null) {
            wtapPendingCritTicks = 0;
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
            initialized = true;
        }

        if (shouldPauseForAction(client, player, cfg)) {
            active = false;
            currentTarget = null;
            wtapPendingCritTicks = 0;
            stepReturnToCamera(client, player);
            return;
        }

        LivingEntity target = acquireTarget(client, player, cfg);
        if (target == null) {
            active = false;
            currentTarget = null;
            lastTargetId = -1;
            inCloseDeadZone = false;
            wtapPendingCritTicks = 0;
            stepReturnToCamera(client, player);
            return;
        }

        if (target.getId() != lastTargetId) {
            lastTargetId = target.getId();
            prevTargetVelX = target.getVelocity().x;
            prevTargetVelZ = target.getVelocity().z;
            strafeLagTicks = 0;
            inCloseDeadZone = false;
            pickNewAimOffset(true);
        }

        currentTarget = target;
        active = true;
        returningToCamera = false;

        // 1. Compute silent server rotation for this tick's outgoing movement packet
        updateSilentRotation(client, player, target, cfg);

        // 2. Run unified attack / crit / recrit / W-tap / auto-jump pipeline
        runCombatAlgorithm(client, player, target, cfg);
    }

    // ==================== PAUSE & DAMAGE TRACKING ====================

    private static boolean shouldPauseForAction(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg) {
        if (!cfg.flexPauseOnUse) {
            return false;
        }
        if (player.isUsingItem()) {
            return true;
        }
        return client.interactionManager != null && client.interactionManager.isBreakingBlock();
    }

    private static void updateDamageAndRecritState(ClientPlayerEntity player) {
        int hurt = player.hurtTime;
        if (hurt > prevHurtTime && hurt >= 7) {
            lastDamageTick = tickCounter;
        }
        prevHurtTime = hurt;

        boolean onGround = player.isOnGround();
        Vec3d vel = player.getVelocity();

        // Damage packet and knockback velocity can arrive 1-6 ticks apart under server ping
        long ticksSinceDamage = tickCounter - lastDamageTick;
        if (ticksSinceDamage >= 0 && ticksSinceDamage <= 6) {
            boolean liftedOff = (!onGround && vel.y > 0.04D) || (wasOnGround && !onGround);
            if (liftedOff) {
                recritArmed = true;
            }
        }

        if (onGround && ticksSinceDamage > 3) {
            recritArmed = false;
        }

        wasOnGround = onGround;
    }

    // ==================== TARGETING & ANTI-BOT FILTER ====================

    private static LivingEntity acquireTarget(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg) {
        double maxReach = cfg.getFlexRange();
        double scanRange = Math.max(cfg.getFlexScanRange(), maxReach + 0.6D);
        double maxFov = cfg.getFlexFov();
        boolean full360 = maxFov >= 355.0D;

        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        int stickyId = (currentTarget != null && currentTarget.isAlive()) ? currentTarget.getId() : -1;

        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) {
                continue;
            }
            if (!isValidTarget(client, player, living, cfg)) {
                continue;
            }

            double dist = getDistanceToBox(player.getEyePos(), living.getBoundingBox());
            if (dist > scanRange) {
                continue;
            }

            Vec3d boxCenter = getBoxCenter(living.getBoundingBox());
            float[] angles = getAnglesToPoint(player.getEyePos(), boxCenter);

            if (!full360) {
                // Keep locked target decoupled from real camera so player can look around freely
                float refYaw = (living.getId() == stickyId && active) ? serverYaw : player.getYaw();
                float angleDiff = Math.abs(MathHelper.wrapDegrees(angles[0] - refYaw));
                if (angleDiff > (maxFov * 0.5D)) {
                    continue;
                }
            }

            if (cfg.flexLineCheck && !hasLineOfSight(client, player, living)) {
                continue;
            }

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
        if (target.isSpectator()) {
            return false;
        }

        if (target instanceof PlayerEntity other) {
            if (other.isCreative()) {
                return false;
            }
            if (cfg.flexEntityFilter && isLikelyAntiCheatBot(client, player, other)) {
                return false;
            }
            return true;
        }

        return cfg.flexTargetMobs && target instanceof MobEntity;
    }

    private static boolean isLikelyAntiCheatBot(MinecraftClient client, ClientPlayerEntity self, PlayerEntity target) {
        String name = target.getGameProfile().getName();
        if (name == null || name.isEmpty()) {
            return true;
        }
        if (name.startsWith("CIT-") || name.startsWith("[NPC]") || name.contains("§")) {
            return true;
        }

        // Reject invisible naked aura bots
        if (target.isInvisible()) {
            boolean hasArmor = false;
            for (EquipmentSlot slot : ARMOR_SLOTS) {
                if (!target.getEquippedStack(slot).isEmpty()) {
                    hasArmor = true;
                    break;
                }
            }
            boolean hasHeldItem = !target.getMainHandStack().isEmpty() || !target.getOffHandStack().isEmpty();
            if (!hasArmor && !hasHeldItem) {
                return true;
            }
        }

        // Allow real players on DexLand when arena plugins hide Tab/GameMode;
        // only reject freshly spawned hovering bots directly overhead.
        if (client.getNetworkHandler() != null) {
            PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(target.getUuid());
            if (entry != null && entry.getProfile() != null) {
                return false;
            }
            if (target.age < 15 && target.getY() > self.getY() + 1.8D && !target.isOnGround()) {
                return true;
            }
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
                new Vec3d(cx, MathHelper.lerp(0.20D, box.minY, box.maxY), cz)
        };

        for (Vec3d probe : probes) {
            BlockHitResult hit = client.world.raycast(new RaycastContext(
                    eye,
                    probe,
                    RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE,
                    player
            ));
            if (hit.getType() == HitResult.Type.MISS) {
                return true;
            }
        }
        return false;
    }

    // ==================== HUMAN-LIKE GCD ROTATION ENGINE ====================

    private static void updateSilentRotation(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        Vec3d eye = player.getEyePos();
        Vec3d selfVel = player.getVelocity();
        Box box = target.getBoundingBox();
        Vec3d center = getBoxCenter(box);
        double horizDist = Math.hypot(center.x - eye.x, center.z - eye.z);

        // Compensate next-tick vertical eye drop so lastSentPitch stays dead-center during falling crits
        double predictedEyeY = eye.y + (player.isOnGround() ? 0.0D : MathHelper.clamp(selfVel.y * 0.65D, -0.32D, 0.25D));
        Vec3d refEye = new Vec3d(eye.x, predictedEyeY, eye.z);

        // 1. Detect strafe reversals for organic 1-2 tick reaction inertia (never during active strike)
        Vec3d targetVel = target.getVelocity();
        double dot = prevTargetVelX * targetVel.x + prevTargetVelZ * targetVel.z;
        double prevSpeedSq = prevTargetVelX * prevTargetVelX + prevTargetVelZ * prevTargetVelZ;
        if (prevSpeedSq > 0.012D && dot < -0.002D && strafeLagTicks <= 0) {
            strafeLagTicks = ThreadLocalRandom.current().nextInt(1, 3);
            lagVelX = prevTargetVelX;
            lagVelZ = prevTargetVelZ;
        }
        prevTargetVelX = targetVel.x;
        prevTargetVelZ = targetVel.z;

        // 2. Event-driven aim point shifting
        long nowMs = System.currentTimeMillis();
        if (nowMs >= nextAimShiftMs) {
            pickNewAimOffset(false);
        }
        aimCurX = MathHelper.lerp(0.26D, aimCurX, aimGoalX);
        aimCurY = MathHelper.lerp(0.26D, aimCurY, aimGoalY);
        aimCurZ = MathHelper.lerp(0.26D, aimCurZ, aimGoalZ);

        float cooldown = player.getAttackCooldownProgress(0.5F);
        boolean strikeSoon = cooldown >= 0.74F || recritArmed || isFallingForCrit(player) || isEnteringFall(player);

        // 3. Compute desired aim point (with anti-helicopter close-range dead-zone < 0.90 blocks)
        Vec3d aimPoint;
        if (horizDist < 0.90D) {
            if (!inCloseDeadZone) {
                inCloseDeadZone = true;
                closeRangeHoldYaw = serverYaw;
            }
            aimPoint = new Vec3d(
                    MathHelper.clamp(eye.x, box.minX + 0.06D, box.maxX - 0.06D),
                    MathHelper.clamp(predictedEyeY - 0.12D, box.minY + 0.18D, box.maxY - 0.18D),
                    MathHelper.clamp(eye.z, box.minZ + 0.06D, box.maxZ - 0.06D)
            );
        } else {
            inCloseDeadZone = false;
            double halfW = (box.maxX - box.minX) * 0.5D;
            double height = box.maxY - box.minY;

            // Light 0.40-tick relative horizontal velocity lead so next tick's lastSentYaw lands inside box
            double leadX = MathHelper.clamp((targetVel.x - selfVel.x) * 0.40D, -0.20D, 0.20D);
            double leadZ = MathHelper.clamp((targetVel.z - selfVel.z) * 0.40D, -0.20D, 0.20D);
            double leadY = target.isOnGround() ? 0.0D : MathHelper.clamp(targetVel.y * 0.45D, -0.22D, 0.22D);

            double px = center.x + aimCurX * halfW * 0.48D + leadX;
            double py = box.minY + MathHelper.clamp(aimCurY, 0.30D, 0.78D) * height + leadY;
            double pz = center.z + aimCurZ * halfW * 0.48D + leadZ;

            // Apply organic overshoot ONLY while on cooldown, never sabotaging an imminent crit hit
            if (strafeLagTicks > 0) {
                if (!strikeSoon) {
                    px += lagVelX * (0.72D * strafeLagTicks);
                    pz += lagVelZ * (0.72D * strafeLagTicks);
                }
                strafeLagTicks--;
            }

            if (strikeSoon) {
                px = MathHelper.clamp(px, box.minX + 0.08D, box.maxX - 0.08D);
                py = MathHelper.clamp(py, box.minY + 0.22D, box.maxY - 0.20D);
                pz = MathHelper.clamp(pz, box.minZ + 0.08D, box.maxZ - 0.08D);
            }

            aimPoint = new Vec3d(px, py, pz);
        }

        float[] desired = getAnglesToPoint(refEye, aimPoint);
        if (inCloseDeadZone && horizDist < 0.35D) {
            desired[0] = closeRangeHoldYaw;
        }

        float rawYawDiff = MathHelper.wrapDegrees(desired[0] - serverYaw);
        float rawPitchDiff = desired[1] - serverPitch;

        // 4. Dynamic wrist speed profile
        double smoothFactor = cfg.getFlexSmooth();
        double variance = ThreadLocalRandom.current().nextDouble(0.90D, 1.10D);

        float maxYawStep;
        float maxPitchStep;
        if (strikeSoon) {
            maxYawStep = (float) (MathHelper.lerp(smoothFactor, 32.0D, 66.0D) * variance);
            maxPitchStep = (float) (MathHelper.lerp(smoothFactor, 22.0D, 42.0D) * variance);
        } else {
            maxYawStep = (float) (MathHelper.lerp(smoothFactor, 16.0D, 38.0D) * variance);
            maxPitchStep = (float) (MathHelper.lerp(smoothFactor, 11.0D, 25.0D) * variance);
        }

        float yawScale = strikeSoon ? 0.90F : 0.62F;
        float pitchScale = strikeSoon ? 0.85F : 0.56F;

        float stepYaw = MathHelper.clamp(rawYawDiff * yawScale, -maxYawStep, maxYawStep);
        float stepPitch = MathHelper.clamp(rawPitchDiff * pitchScale, -maxPitchStep, maxPitchStep);

        if (strikeSoon && Math.abs(rawYawDiff) <= maxYawStep) {
            stepYaw = rawYawDiff;
        }
        if (strikeSoon && Math.abs(rawPitchDiff) <= maxPitchStep) {
            stepPitch = rawPitchDiff;
        }

        applyQuantizedStep(client, stepYaw, stepPitch, rawPitchDiff);
    }

    private static void stepReturnToCamera(MinecraftClient client, ClientPlayerEntity player) {
        if (!initialized) {
            syncWithRealCamera(player);
            returningToCamera = false;
            return;
        }

        double gcd = getVanillaGcd(client);
        float yawDiff = MathHelper.wrapDegrees(player.getYaw() - serverYaw);
        float pitchDiff = player.getPitch() - serverPitch;

        if (Math.abs(yawDiff) <= gcd * 1.5D && Math.abs(pitchDiff) <= gcd * 1.5D) {
            syncWithRealCamera(player);
            returningToCamera = false;
            return;
        }

        returningToCamera = true;
        float maxYaw = 46.0F * (float) ThreadLocalRandom.current().nextDouble(0.92D, 1.08D);
        float maxPitch = 32.0F * (float) ThreadLocalRandom.current().nextDouble(0.92D, 1.08D);

        float stepYaw = MathHelper.clamp(yawDiff * 0.72F, -maxYaw, maxYaw);
        float stepPitch = MathHelper.clamp(pitchDiff * 0.72F, -maxPitch, maxPitch);

        if (Math.abs(yawDiff) <= maxYaw) {
            stepYaw = yawDiff;
        }
        if (Math.abs(pitchDiff) <= maxPitch) {
            stepPitch = pitchDiff;
        }

        applyQuantizedStep(client, stepYaw, stepPitch, pitchDiff);
    }

    private static void applyQuantizedStep(MinecraftClient client, float deltaYaw, float deltaPitch, float rawPitchError) {
        double gcd = getVanillaGcd(client);

        long yawTicks = Math.round(deltaYaw / gcd);
        long pitchTicks = Math.round(deltaPitch / gcd);

        // Prevent prolonged 0.0 pitch delta while actively turning yaw
        if (Math.abs(deltaYaw) > 2.5F && pitchTicks == 0L) {
            flatPitchTicks++;
            if (flatPitchTicks >= 3) {
                pitchTicks = (rawPitchError >= 0.0F) ? 1L : -1L;
                flatPitchTicks = 0;
            }
        } else {
            flatPitchTicks = 0;
        }

        float qYaw = (float) (yawTicks * gcd);
        float qPitch = (float) (pitchTicks * gcd);

        serverYaw = serverYaw + qYaw;
        serverPitch = MathHelper.clamp(serverPitch + qPitch, -89.8F, 89.8F);
    }

    private static double getVanillaGcd(MinecraftClient client) {
        double sens = client.options.getMouseSensitivity().getValue();
        double f = sens * 0.6D + 0.2D;
        return Math.max(1.0E-4D, f * f * f * 1.2D);
    }

    private static void pickNewAimOffset(boolean immediate) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        aimGoalX = rng.nextDouble(-0.48D, 0.48D);
        aimGoalY = rng.nextDouble(0.45D, 0.74D);
        aimGoalZ = rng.nextDouble(-0.48D, 0.48D);
        if (immediate) {
            aimCurX = aimGoalX;
            aimCurY = aimGoalY;
            aimCurZ = aimGoalZ;
        }
        nextAimShiftMs = System.currentTimeMillis() + rng.nextLong(340L, 520L);
    }

    private static void syncWithRealCamera(ClientPlayerEntity player) {
        serverYaw = player.getYaw();
        serverPitch = player.getPitch();
    }

    // ==================== UNIFIED COMBAT ALGORITHM ====================

    private static void runCombatAlgorithm(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        if (client.interactionManager == null) {
            return;
        }

        double maxReach = cfg.getFlexRange();
        Vec3d eye = player.getEyePos();
        Box targetBox = target.getBoundingBox();
        double dist = getDistanceToBox(eye, targetBox);

        float cooldown = player.getAttackCooldownProgress(0.5F);
        float nextTickCooldown = player.getAttackCooldownProgress(1.5F);

        boolean envAllowsCrit = canEnvironmentCrit(player);
        boolean ceilingClear = isCeilingClear(client, player);

        // 1. Optional Auto-Jump synchronized with cooldown
        if (cfg.flexAutoJump
                && envAllowsCrit
                && ceilingClear
                && player.isOnGround()
                && dist <= maxReach + 0.90D
                && cooldown >= 0.42F
                && !client.options.backKey.isPressed()) {
            forceJump = true;
        }

        if (dist > maxReach + 0.28D) {
            wtapPendingCritTicks = 0;
            return;
        }

        boolean fallingNow = isFallingForCrit(player);
        boolean enteringFallNow = isEnteringFall(player);
        boolean recritActive = cfg.flexRecrit && recritArmed && envAllowsCrit;
        boolean wantCrit = envAllowsCrit && (cfg.flexSmartTiming || recritActive);

        // 2. TICK 1 OF 3-TICK W-TAP CYCLE:
        // Release W legally for 1 tick when entering downward fall, holding sprint off across apex if needed
        if (cfg.flexSprintReset && wantCrit && !player.isOnGround()) {
            boolean readyNextTick = nextTickCooldown >= nextCritCooldown;
            boolean inFallZone = fallingNow || enteringFallNow;

            if (wtapPendingCritTicks > 0 && !fallingNow && enteringFallNow && dist <= maxReach + 0.22D) {
                forceReleaseForward = true;
                return;
            }

            if ((serverSprinting || player.isSprinting()) && readyNextTick && inFallZone && target.hurtTime <= 3) {
                forceReleaseForward = true;
                wtapPendingCritTicks = 2;
                return;
            }
        }

        // 3. Reach, hurtTime & server-ray verification
        if (dist > maxReach) {
            return;
        }

        int maxHurtTime = (wantCrit && fallingNow) ? 2 : 1;
        if (target.hurtTime > maxHurtTime) {
            return;
        }

        // Verify that the rotation ALREADY sent to the server intersects the target hitbox
        if (!doesServerRayHitBox(eye, lastSentYaw, lastSentPitch, targetBox, maxReach + 0.14D)) {
            return;
        }

        // 4. TICK 2 OF 3-TICK CYCLE: Strike
        if (wantCrit) {
            if (fallingNow) {
                if (cooldown < nextCritCooldown) {
                    return;
                }
                if (cfg.flexSprintReset && (serverSprinting || player.isSprinting())) {
                    forceReleaseForward = true;
                    wtapPendingCritTicks = 1;
                    return;
                }
                executeAttack(client, player, target, true);
                recritArmed = false;
                return;
            }

            if (player.isOnGround()) {
                boolean aboutToJump = forceJump || client.options.jumpKey.isPressed();
                if (!aboutToJump || !ceilingClear) {
                    if (cooldown >= nextGroundCooldown) {
                        executeAttack(client, player, target, false);
                        if (cfg.flexSprintReset && player.isSprinting()) {
                            forceReleaseForward = true;
                        }
                    }
                }
            }
            return;
        }

        // Non-crit fallback (smartTiming off or inside water/ladder/blindness)
        if (cooldown >= nextGroundCooldown) {
            executeAttack(client, player, target, false);
        }
    }

    private static void executeAttack(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, boolean wasCrit) {
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);

        pickNewAimOffset(false);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        nextCritCooldown = (float) rng.nextDouble(0.91D, 0.96D);
        nextGroundCooldown = (float) rng.nextDouble(0.92D, 0.975D);

        if (wasCrit) {
            forceReleaseForward = false;
            wtapPendingCritTicks = 0;
        }
    }

    // ==================== PHYSICS & GEOMETRY HELPERS ====================

    private static boolean canEnvironmentCrit(ClientPlayerEntity player) {
        return !player.isTouchingWater()
                && !player.isSubmergedInWater()
                && !player.isInLava()
                && !player.isClimbing()
                && !player.hasStatusEffect(StatusEffects.BLINDNESS)
                && !player.hasVehicle()
                && !player.isGliding();
    }

    private static boolean isFallingForCrit(ClientPlayerEntity player) {
        return !player.isOnGround()
                && player.fallDistance > 0.0F
                && player.getVelocity().y < -0.01D;
    }

    private static boolean isEnteringFall(ClientPlayerEntity player) {
        if (player.isOnGround()) {
            return false;
        }
        double vy = player.getVelocity().y;
        return vy < -0.01D && vy > -0.75D;
    }

    private static boolean isCeilingClear(MinecraftClient client, ClientPlayerEntity player) {
        Box checkBox = player.getBoundingBox().offset(0.0D, 0.55D, 0.0D);
        return client.world.isSpaceEmpty(player, checkBox);
    }

    private static boolean doesServerRayHitBox(Vec3d eye, float yaw, float pitch, Box box, double reach) {
        if (box.contains(eye)) {
            return true;
        }
        Vec3d dir = getRotationVector(yaw, pitch);
        Vec3d end = eye.add(dir.multiply(reach));
        Optional<Vec3d> hit = box.expand(0.05D).raycast(eye, end);
        return hit.isPresent();
    }

    private static Vec3d getRotationVector(float yaw, float pitch) {
        float pitchRad = pitch * ((float) Math.PI / 180.0F);
        float yawRad = -yaw * ((float) Math.PI / 180.0F);
        float cosYaw = MathHelper.cos(yawRad);
        float sinYaw = MathHelper.sin(yawRad);
        float cosPitch = MathHelper.cos(pitchRad);
        float sinPitch = MathHelper.sin(pitchRad);
        return new Vec3d(sinYaw * cosPitch, -sinPitch, cosYaw * cosPitch);
    }

    private static float[] getAnglesToPoint(Vec3d from, Vec3d to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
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