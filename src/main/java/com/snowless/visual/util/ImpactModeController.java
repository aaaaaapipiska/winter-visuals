package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.RaycastContext;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Pattern;

public final class ImpactModeController {
    public enum State { IDLE, TRACKING, DECAYING }

    private static class TargetSnapshot {
        final long timeMs;
        final double x, y, z;
        final float width, height;

        TargetSnapshot(long timeMs, double x, double y, double z, float width, float height) {
            this.timeMs = timeMs;
            this.x = x;
            this.y = y;
            this.z = z;
            this.width = width;
            this.height = height;
        }
    }

    private static class DelayedSample {
        final double x, y, z;
        final double vx, vy, vz;
        final float width, height;

        DelayedSample(double x, double y, double z, double vx, double vy, double vz, float width, float height) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.width = width;
            this.height = height;
        }
    }

    private static final Pattern VALID_MC_NAME = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");

    // Лимиты под FunTime (GrimAC + ML + спек модератора)
    private static final double FUNTIME_MAX_ATTACK_REACH = 2.91;
    private static final float MAX_HUMAN_YAW_DEG_PER_SEC = 415.0f;
    private static final float MAX_HUMAN_PITCH_DEG_PER_SEC = 108.0f;
    private static final float MAX_YAW_DEG_PER_TICK = 18.5f;
    private static final float MAX_PITCH_DEG_PER_TICK = 6.5f;

    // Точки внутри хитбокса (без принудительного вылета за край)
    private static final double[][] FOCUS_ZONES = {
            {  0.06, 0.78 },
            { -0.46, 0.66 },
            {  0.46, 0.66 },
            { -0.38, 0.50 },
            {  0.38, 0.50 },
            { -0.18, 0.60 }
    };

    private static final Random RANDOM = new Random();
    private static final Deque<TargetSnapshot> HISTORY = new ArrayDeque<>(40);

    private static boolean enabled = false;
    private static State state = State.IDLE;
    private static LivingEntity lockedTarget = null;
    private static boolean applyingRotation = false;

    // Последние углы, РЕАЛЬНО отправленные серверу в sendMovementPackets()
    private static float lastSentYaw = 0.0f;
    private static float lastSentPitch = 0.0f;
    private static boolean hasLastSent = false;

    // Контроль угловой дельты и GCD-шагов строго в рамках одного сетевого тика
    private static float tickDeltaYawAccum = 0.0f;
    private static float tickDeltaPitchAccum = 0.0f;
    private static long packetStepsX = 0L;
    private static long packetStepsY = 0L;
    private static long pitchArcSign = 1L;

    private static float yawVel = 0.0f;
    private static float pitchVel = 0.0f;
    private static float smoothRelYawVel = 0.0f;
    private static float smoothRelPitchVel = 0.0f;
    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    private static long lastFrameNanos = System.nanoTime();
    private static long lastSnapshotMs = 0L;
    private static long lastVisibleMs = 0L;
    private static long lockStartMs = 0L;

    private static long reactionJitterMs = 0L;
    private static long nextReactionShiftMs = 0L;

    // Естественная инерция при резкой смене стрейфа врага (без долгой задержки)
    private static double prevTargetVx = 0.0;
    private static double prevTargetVz = 0.0;
    private static long strafeFlipUntilMs = 0L;
    private static long strafeFlipStartMs = 0L;

    private static int currentZoneIdx = 0;
    private static double curFocusSide = 0.0;
    private static double curFocusHeight = 0.66;
    private static double targetFocusSide = 0.0;
    private static double targetFocusHeight = 0.70;
    private static long nextZoneShiftMs = 0L;

    // Естественная микро-пауза при входе луча в хитбокс (убирает 0ms TriggerBot без промахов)
    private static boolean prevRayOnTarget = false;
    private static long rayEnteredMs = 0L;
    private static long nextEntryDwellMs = 30L;

    // Вариативные параметры крита (каждый прыжок чуть разная высота падения)
    private static float nextCritFallDist = 0.16f;
    private static double nextCritMinVelY = -0.09;

    private static int lastHurtTime = 0;
    private static long knockbackUntilMs = 0L;
    private static long knockbackRecoverEndMs = 0L;
    private static boolean knockedAirborne = false;
    private static long knockedTimeMs = 0L;

    private static long nextAttackEarliestMs = 0L;
    private static float nextCritCooldown = 0.945f;
    private static float nextComboCooldown = 0.875f;

    private ImpactModeController() {}

    public static void toggle(MinecraftClient client) {
        if (client == null || client.player == null) return;

        if (enabled) {
            releaseToDecay(client.player, true, "Impact Mode выключен");
            return;
        }

        enabled = true;
        HISTORY.clear();
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        smoothRelYawVel = 0.0f;
        smoothRelPitchVel = 0.0f;
        tickDeltaYawAccum = 0.0f;
        tickDeltaPitchAccum = 0.0f;
        packetStepsX = 0L;
        packetStepsY = 0L;
        prevRayOnTarget = false;
        pitchArcSign = RANDOM.nextBoolean() ? 1L : -1L;
        lastFrameNanos = System.nanoTime();
        long now = System.currentTimeMillis();
        randomizeTimers(now);
        pickNextFocusZone(now, true);

        LivingEntity candidate = findInitialTarget(client);
        if (candidate != null) {
            lockOn(client.player, candidate, now);
        } else {
            lockedTarget = null;
            state = State.IDLE;
            client.player.sendMessage(Text.literal("§bSnowless §7• §fImpact Mode: ожидание цели"), true);
        }
    }

    // Вызывается в ClientPlayerEntityMixin в @At("TAIL") sendMovementPackets()
    public static void onMovementPacketSent(float sentYaw, float sentPitch) {
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        hasLastSent = true;
        tickDeltaYawAccum = 0.0f;
        tickDeltaPitchAccum = 0.0f;
        packetStepsX = 0L;
        packetStepsY = 0L;
    }

    public static void onServerTeleport(ClientPlayerEntity player) {
        HISTORY.clear();
        yawVel = 0.0f;
        pitchVel = 0.0f;
        smoothRelYawVel = 0.0f;
        smoothRelPitchVel = 0.0f;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        tickDeltaYawAccum = 0.0f;
        tickDeltaPitchAccum = 0.0f;
        packetStepsX = 0L;
        packetStepsY = 0L;
        prevRayOnTarget = false;
        knockedAirborne = false;
        if (player != null) {
            lastSentYaw = player.getYaw();
            lastSentPitch = player.getPitch();
            hasLastSent = true;
        } else {
            hasLastSent = false;
        }
        if (enabled) {
            lockedTarget = null;
            state = State.IDLE;
        }
    }

    private static void lockOn(ClientPlayerEntity player, LivingEntity target, long nowMs) {
        lockedTarget = target;
        state = State.TRACKING;
        lockStartMs = nowMs;
        lastVisibleMs = nowMs;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        smoothRelYawVel = 0.0f;
        smoothRelPitchVel = 0.0f;
        prevTargetVx = 0.0;
        prevTargetVz = 0.0;
        strafeFlipUntilMs = 0L;
        prevRayOnTarget = false;
        pitchArcSign = RANDOM.nextBoolean() ? 1L : -1L;
        pickNextFocusZone(nowMs, true);

        HISTORY.clear();
        HISTORY.addLast(new TargetSnapshot(nowMs, target.getX(), target.getY(), target.getZ(), target.getWidth(), target.getHeight()));
        TargetTracker.setTarget(target);
        if (player != null) {
            player.sendMessage(Text.literal("§bSnowless §7• §fImpact Mode: §c" + target.getName().getString()), true);
        }
    }

    public static void releaseToDecay(ClientPlayerEntity player, boolean notify, String msg) {
        boolean wasActive = enabled || lockedTarget != null;
        enabled = false;
        lockedTarget = null;
        HISTORY.clear();
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        prevRayOnTarget = false;
        if (Math.hypot(yawVel, pitchVel) > 4.0) {
            state = State.DECAYING;
        } else {
            state = State.IDLE;
            yawVel = 0.0f;
            pitchVel = 0.0f;
        }
        if (notify && wasActive && player != null && msg != null) {
            player.sendMessage(Text.literal("§bSnowless §7• §7" + msg), true);
        }
    }

    public static void onAttack(LivingEntity target) {
        if (!enabled || target == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || !isValidTarget(mc.player, target)) return;

        long now = System.currentTimeMillis();
        if (lockedTarget == null) {
            double maxDist = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactRange() : 4.5;
            if (mc.player.distanceTo(target) <= maxDist + 1.0) {
                lockOn(mc.player, target, now);
            }
            return;
        }

        if (lockedTarget.getId() == target.getId()) {
            onHitConfirmed(now);
        }
    }

    private static void onHitConfirmed(long nowMs) {
        pickNextFocusZone(nowMs, false);
        if (RANDOM.nextFloat() < 0.45f) {
            pitchArcSign = -pitchArcSign;
        }
    }

    private static void pickNextFocusZone(long nowMs, boolean startOnUpper) {
        int nextIdx;
        if (startOnUpper) {
            nextIdx = 0;
        } else {
            nextIdx = RANDOM.nextInt(FOCUS_ZONES.length);
            if (nextIdx == currentZoneIdx) {
                nextIdx = (nextIdx + 1 + RANDOM.nextInt(FOCUS_ZONES.length - 1)) % FOCUS_ZONES.length;
            }
        }
        currentZoneIdx = nextIdx;
        double baseSide = FOCUS_ZONES[nextIdx][0];
        double baseHeight = FOCUS_ZONES[nextIdx][1];

        if (nextIdx == 0 || nextIdx == 5) {
            baseSide = (RANDOM.nextBoolean() ? 1.0 : -1.0) * Math.abs(baseSide);
        }
        targetFocusSide = MathHelper.clamp(baseSide + RANDOM.nextGaussian() * 0.10, -0.58, 0.58);
        targetFocusHeight = MathHelper.clamp(baseHeight + RANDOM.nextGaussian() * 0.04, 0.38, 0.83);

        if (startOnUpper) {
            curFocusSide = targetFocusSide;
            curFocusHeight = targetFocusHeight;
        }
        nextZoneShiftMs = nowMs + 420L + RANDOM.nextInt(480);
    }

    public static boolean isEnabled() { return enabled; }
    public static boolean isTracking() { return enabled && state == State.TRACKING && lockedTarget != null; }
    public static boolean isApplyingRotation() { return applyingRotation; }
    public static State getState() { return state; }

    public static String getStatusLabel() {
        if (state == State.TRACKING && lockedTarget != null) {
            return knockedAirborne ? "RECRIT" : "TRACK";
        }
        if (enabled && lockedTarget == null) return "WAIT";
        if (state == State.DECAYING) return "DECAY";
        return "OFF";
    }

    public static String getLockedTargetName() {
        return (lockedTarget != null && lockedTarget.isAlive()) ? lockedTarget.getName().getString() : "";
    }

    // Естественное смешивание живой мыши игрока с трекингом строго в сетке GCD
    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!isTracking() || player == null) return false;
        float threshold = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactOverrideThreshold() : 50.0f;
        double impulse = Math.hypot(cursorDeltaX, cursorDeltaY);

        if (impulse >= threshold) {
            releaseToDecay(player, true, "Impact Mode снят рукой");
            return false;
        }

        // Определяем, ведёт ли игрок мышь в сторону цели или от неё — не «душим» живую руку
        float weight = 0.46f;
        if (lockedTarget != null) {
            Vec3d eye = player.getEyePos();
            Vec3d c = lockedTarget.getBoundingBox().getCenter();
            float aimYaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(c.z - eye.z, c.x - eye.x)) - 90.0f);
            float yawErr = MathHelper.wrapDegrees(aimYaw - player.getYaw());
            if ((yawErr > 0f && cursorDeltaX > 0.0) || (yawErr < 0f && cursorDeltaX < 0.0)) {
                weight = 0.62f;
            }
        }

        MinecraftClient client = MinecraftClient.getInstance();
        float degX = (float) (cursorDeltaX * weight * 0.15);
        float degY = (float) (cursorDeltaY * weight * 0.15);
        applyQuantizedDelta(client, player, degX, degY, false);
        return true;
    }

    // Вызывается в START_CLIENT_TICK (строго ДО sendMovementPackets -> без Post-флага GrimAC)
    public static void onStartTick(MinecraftClient client) {
        if (!enabled || lockedTarget == null) return;
        if (client == null || client.player == null || client.world == null || client.currentScreen != null) return;
        if (!client.player.isAlive() || !isValidTarget(client.player, lockedTarget)) return;

        tickCombatActions(client, client.player, SnowlessClient.CONFIG, System.currentTimeMillis());
    }

    public static void tick(MinecraftClient client) {
        if (client == null || client.player == null || client.world == null) {
            enabled = false;
            lockedTarget = null;
            state = State.IDLE;
            knockedAirborne = false;
            hasLastSent = false;
            HISTORY.clear();
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        long now = System.currentTimeMillis();

        if (!hasLastSent) {
            lastSentYaw = player.getYaw();
            lastSentPitch = player.getPitch();
            hasLastSent = true;
        }

        if (player.hurtTime > lastHurtTime && player.hurtTime > 0) {
            knockedTimeMs = now;
            if (!player.isOnGround() || player.getVelocity().y > 0.08) {
                knockedAirborne = true;
            }
            if (cfg != null && cfg.impactKnockbackPause) {
                long pause = Math.round(MathHelper.clamp(115.0 + RANDOM.nextGaussian() * 22.0, 80.0, 165.0));
                knockbackUntilMs = now + pause;
                knockbackRecoverEndMs = knockbackUntilMs + 75L;
            }
        }
        lastHurtTime = player.hurtTime;

        if (now - knockedTimeMs < 260L && !player.isOnGround() && player.getVelocity().y > 0.05) {
            knockedAirborne = true;
        }
        if (player.isOnGround() && now - knockedTimeMs > 280L) {
            knockedAirborne = false;
        } else if (now - knockedTimeMs > 1600L) {
            knockedAirborne = false;
        }

        if (!enabled) return;

        if (!player.isAlive()) {
            releaseToDecay(player, false, null);
            return;
        }

        if (client.currentScreen != null || isUnsafeState(player)) {
            yawVel = 0.0f;
            pitchVel = 0.0f;
            return;
        }

        double maxDist = cfg != null ? cfg.getImpactRange() : 4.5;

        if (lockedTarget != null) {
            if (!isValidTarget(player, lockedTarget) || player.distanceTo(lockedTarget) > maxDist + 0.8) {
                releaseToDecay(player, true, "Impact Mode: цель потеряна");
                return;
            }
            TargetTracker.setTarget(lockedTarget);

            // Детект резкой смены стрейфа врага -> короткая живая инерция (65..115 мс)
            double tvx = (lockedTarget.getX() - lockedTarget.prevX) * 20.0;
            double tvz = (lockedTarget.getZ() - lockedTarget.prevZ) * 20.0;
            double prevSpdSq = prevTargetVx * prevTargetVx + prevTargetVz * prevTargetVz;
            double curSpdSq = tvx * tvx + tvz * tvz;
            if (prevSpdSq > 3.2 && curSpdSq > 3.2) {
                double dot = prevTargetVx * tvx + prevTargetVz * tvz;
                if (dot < -1.5 && now > strafeFlipUntilMs + 140L) {
                    strafeFlipStartMs = now;
                    strafeFlipUntilMs = now + 65L + RANDOM.nextInt(50);
                }
            }
            prevTargetVx = tvx;
            prevTargetVz = tvz;

            if (now - lastSnapshotMs >= 16L) {
                lastSnapshotMs = now;
                HISTORY.addLast(new TargetSnapshot(
                        now, lockedTarget.getX(), lockedTarget.getY(), lockedTarget.getZ(),
                        lockedTarget.getWidth(), lockedTarget.getHeight()
                ));
                while (HISTORY.size() > 36) HISTORY.removeFirst();
            }

            if (now >= nextReactionShiftMs) {
                // Короткая живая реакция 35..65 мс (не тупит в бою, но убирает 0ms-зеркало)
                int baseMs = Math.max(35, cfg != null ? cfg.getImpactReactionMs() : 45);
                int spread = Math.max(8, Math.round(baseMs * 0.24f));
                reactionJitterMs = Math.round(MathHelper.clamp(RANDOM.nextGaussian() * (spread * 0.55), -spread, spread));
                nextReactionShiftMs = now + 640L + RANDOM.nextInt(560);
            }

            if (now >= nextZoneShiftMs) {
                pickNextFocusZone(now, false);
            }
        } else {
            LivingEntity candidate = findInitialTarget(client);
            if (candidate != null) {
                lockOn(player, candidate, now);
            }
        }
    }

    private static boolean isUnsafeState(ClientPlayerEntity player) {
        return player.isSpectator()
                || player.isGliding()
                || player.isSwimming()
                || player.isClimbing()
                || player.hasVehicle();
    }

    private static void tickCombatActions(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg, long now) {
        if (cfg == null || lockedTarget == null || client.interactionManager == null) return;
        if (!cfg.impactAutoAttack && !cfg.impactRecrit) return;
        if (player.isUsingItem() || isUnsafeState(player)) return;

        // FIX #1 (GrimAC Hitbox/Reach): проверяем луч по РЕАЛЬНО ОТПРАВЛЕННЫМ серверу углам (lastSentYaw/Pitch)!
        float serverYaw = hasLastSent ? lastSentYaw : player.getYaw();
        float serverPitch = hasLastSent ? lastSentPitch : player.getPitch();

        boolean serverRayHits = exactRayHitsOnlyTarget(
                client, player, lockedTarget, serverYaw, serverPitch, FUNTIME_MAX_ATTACK_REACH, cfg.impactWallCheck
        );
        if (!serverRayHits) {
            prevRayOnTarget = false;
            return;
        }

        // Проверяем также текущий угол камеры, чтобы не бить на расхождении со спеком
        boolean clientRayHits = exactRayHitsOnlyTarget(
                client, player, lockedTarget, player.getYaw(), player.getPitch(), FUNTIME_MAX_ATTACK_REACH + 0.04, cfg.impactWallCheck
        );
        if (!clientRayHits) {
            prevRayOnTarget = false;
            return;
        }

        // Микро-подтверждение входа луча в хитбокс (20..55 мс -> убирает 0ms TriggerBot, но не заставляет промахиваться)
        if (!prevRayOnTarget) {
            prevRayOnTarget = true;
            rayEnteredMs = now;
            nextEntryDwellMs = Math.round(MathHelper.clamp(34.0 + RANDOM.nextGaussian() * 14.0, 15.0, 62.0));
        }
        if (now - rayEnteredMs < nextEntryDwellMs) {
            return;
        }

        if (lockedTarget.hurtTime > 1) return;

        boolean canCritEnvironment = !player.isClimbing()
                && !player.isTouchingWater()
                && !player.hasVehicle()
                && !player.hasStatusEffect(StatusEffects.BLINDNESS);

        boolean airborne = !player.isOnGround() && canCritEnvironment;
        // Вариативная высота падения для крита (каждый прыжок чуть по-разному -> ультра-легит на спеке)
        boolean fallingForCrit = airborne
                && player.fallDistance >= nextCritFallDist
                && player.getVelocity().y <= nextCritMinVelY;
        float cd = player.getAttackCooldownProgress(0.5f);

        if (cfg.impactRecrit && knockedAirborne && canCritEnvironment) {
            if (fallingForCrit && cd >= Math.max(0.91f, nextCritCooldown) && now >= nextAttackEarliestMs) {
                executeHit(client, player, lockedTarget, true, now);
                knockedAirborne = false;
                return;
            }
            if (airborne && player.getVelocity().y > -0.02) {
                return;
            }
        }

        if (!cfg.impactAutoAttack) return;

        if (airborne && cfg.impactAutoCrit) {
            if (fallingForCrit && cd >= nextCritCooldown && now >= nextAttackEarliestMs) {
                executeHit(client, player, lockedTarget, true, now);
            }
            return;
        }

        if (cd >= nextComboCooldown && now >= nextAttackEarliestMs) {
            executeHit(client, player, lockedTarget, false, now);
        }
    }

    private static void executeHit(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, boolean isCrit, long now) {
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        onHitConfirmed(now);

        nextCritCooldown = (float) MathHelper.clamp(0.945 + RANDOM.nextGaussian() * 0.024, 0.90, 0.995);
        nextComboCooldown = (float) MathHelper.clamp(0.885 + RANDOM.nextGaussian() * 0.036, 0.81, 0.97);
        nextCritFallDist = (float) MathHelper.clamp(0.20 + RANDOM.nextGaussian() * 0.065, 0.10, 0.36);
        nextCritMinVelY = MathHelper.clamp(-0.105 + RANDOM.nextGaussian() * 0.025, -0.17, -0.055);
        long delay = Math.round(MathHelper.clamp((isCrit ? 325.0 : 305.0) + RANDOM.nextGaussian() * 36.0, 255.0, 425.0));
        nextAttackEarliestMs = now + delay;
    }

    private static boolean exactRayHitsOnlyTarget(
            MinecraftClient client, ClientPlayerEntity player, LivingEntity target,
            float yaw, float pitch, double maxRange, boolean checkBlocks
    ) {
        if (client == null || client.world == null || player == null || target == null) return false;

        Vec3d eye = player.getEyePos();
        Vec3d dir = Vec3d.fromPolar(pitch, yaw);
        Vec3d end = eye.add(dir.multiply(maxRange));
        double maxDistSq = maxRange * maxRange;

        if (checkBlocks) {
            BlockHitResult blockHit = client.world.raycast(new RaycastContext(
                    eye, end, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
            ));
            if (blockHit.getType() == HitResult.Type.BLOCK) {
                double bDistSq = eye.squaredDistanceTo(blockHit.getPos());
                if (bDistSq < maxDistSq) {
                    maxDistSq = bDistSq;
                    end = blockHit.getPos();
                }
            }
        }

        Box targetBox = target.getBoundingBox().expand(-0.025, -0.025, -0.025);
        Optional<Vec3d> targetHit = targetBox.raycast(eye, end);
        if (targetHit.isEmpty()) return false;

        double targetDistSq = eye.squaredDistanceTo(targetHit.get());
        if (targetDistSq > maxDistSq) return false;

        Box search = new Box(eye, targetHit.get()).expand(0.35);
        for (Entity other : client.world.getOtherEntities(player, search, e -> !e.isSpectator() && e.canHit())) {
            if (other == target || other instanceof ArmorStandEntity) continue;
            Optional<Vec3d> otherHit = other.getBoundingBox().expand(other.getTargetingMargin()).raycast(eye, targetHit.get());
            if (otherHit.isPresent() && eye.squaredDistanceTo(otherHit.get()) < targetDistSq - 0.01) {
                return false;
            }
        }
        return true;
    }

    public static void onRenderFrame(float tickDelta) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null || client.world == null || client.currentScreen != null) {
            lastFrameNanos = System.nanoTime();
            return;
        }
        if (CrushAuraController.hasActiveSilentYaw()) {
            lastFrameNanos = System.nanoTime();
            return;
        }

        if (state == State.IDLE) {
            lastFrameNanos = System.nanoTime();
            return;
        }

        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.0005f, (nowNanos - lastFrameNanos) / 1_000_000_000f));
        lastFrameNanos = nowNanos;
        long nowMs = System.currentTimeMillis();

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;

        if (state == State.DECAYING || !enabled || lockedTarget == null) {
            float decay = (float) Math.exp(-15.5 * dt);
            yawVel *= decay;
            pitchVel *= decay;
            if (Math.hypot(yawVel, pitchVel) < 2.2) {
                yawVel = 0.0f;
                pitchVel = 0.0f;
                state = State.IDLE;
                return;
            }
            applyQuantizedDelta(client, player, yawVel * dt, pitchVel * dt, true);
            return;
        }

        if (isUnsafeState(player) || (cfg != null && cfg.impactPauseOnUse && player.isUsingItem())) {
            dampVelocities(client, player, dt);
            return;
        }

        Vec3d eye = player.getCameraPosVec(tickDelta);
        if (cfg != null && cfg.impactWallCheck) {
            if (hasThreePointVisibility(client, player, lockedTarget, eye, tickDelta)) {
                lastVisibleMs = nowMs;
            } else {
                if (nowMs - lastVisibleMs > 220L) {
                    releaseToDecay(player, true, "Impact Mode: цель за стеной");
                } else {
                    dampVelocities(client, player, dt);
                }
                return;
            }
        }

        int reactionMs = Math.max(35, cfg != null ? cfg.getImpactReactionMs() : 45);
        DelayedSample sample = sampleDelayedTarget(lockedTarget, tickDelta, nowMs, reactionMs);

        double dxCenter = sample.x - eye.x;
        double dzCenter = sample.z - eye.z;
        double horizDist = Math.max(0.001, Math.hypot(dxCenter, dzCenter));

        // Мягкое ослабление хватки вплотную (<0.75) и вдалеке (>3.35 бл) — на спеке не выглядит как турель
        float distFactor;
        if (horizDist < 0.36) {
            distFactor = 0.12f;
        } else if (horizDist < 0.78) {
            distFactor = 0.12f + 0.88f * (float) ((horizDist - 0.36) / 0.42);
        } else if (horizDist > 3.35) {
            distFactor = (float) MathHelper.clamp(1.0 - (horizDist - 3.35) * 0.38, 0.42, 1.0);
        } else {
            distFactor = 1.0f;
        }

        // Плавный разгон в первые 130 мс после захвата цели (убирает резкий старт-снап)
        float lockRamp = MathHelper.clamp((nowMs - lockStartMs) / 130.0f, 0.25f, 1.0f);

        // Короткая живая инерция на резкой смене стрейфа врага
        float flipFactor = 1.0f;
        if (nowMs < strafeFlipUntilMs) {
            float span = Math.max(1.0f, (float) (strafeFlipUntilMs - strafeFlipStartMs));
            float p = MathHelper.clamp((nowMs - strafeFlipStartMs) / span, 0.0f, 1.0f);
            flipFactor = 0.38f + 0.62f * p;
        }

        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.74f;
        float sens = Math.min(1.75f, cfg != null ? cfg.getImpactSens() : 1.15f);

        double glide = 1.0 - Math.exp(-5.4 * dt);
        curFocusSide += (targetFocusSide - curFocusSide) * glide;
        curFocusHeight += (targetFocusHeight - curFocusHeight) * glide;

        double rightX = -dzCenter / horizDist;
        double rightZ = dxCenter / horizDist;

        double halfW = sample.width * 0.5;
        double h = sample.height;
        Box box = new Box(sample.x - halfW, sample.y, sample.z - halfW, sample.x + halfW, sample.y + h, sample.z + halfW);

        float centerYaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dzCenter, dxCenter)) - 90.0f);
        float roughYawErr = Math.abs(MathHelper.wrapDegrees(centerYaw - player.getYaw()));
        double strafeTighten = MathHelper.clamp(1.0 - (roughYawErr - 12.0) / 30.0, 0.34, 1.0);

        double aimX = sample.x + rightX * (halfW * curFocusSide * 0.64 * strafeTighten);
        double aimZ = sample.z + rightZ * (halfW * curFocusSide * 0.64 * strafeTighten);

        // Привязка высоты к уровню глаз внутри хитбокса — голова не кивает вверх-вниз в прыжке
        double eyeClampedY = MathHelper.clamp(eye.y, box.minY + h * 0.28, box.maxY - h * 0.14);
        double aimY = MathHelper.lerp(0.30, eyeClampedY, box.minY + h * curFocusHeight);

        double tSec = (nowMs % 600000L) / 1000.0;
        if (cfg == null || cfg.impactOrganicNoise) {
            double sideNoise = fbm1D(tSec * 1.45 + 11.7) * halfW * 0.16;
            double vertNoise = fbm1D(tSec * 1.15 + 47.3) * h * 0.035;
            aimX += rightX * sideNoise;
            aimZ += rightZ * sideNoise;
            aimY += vertNoise;
        }

        double safeMargin = halfW * 0.22;
        aimX = MathHelper.clamp(aimX, box.minX + safeMargin, box.maxX - safeMargin);
        aimZ = MathHelper.clamp(aimZ, box.minZ + safeMargin, box.maxZ - safeMargin);
        aimY = MathHelper.clamp(aimY, box.minY + h * 0.28, box.maxY - h * 0.12);

        double dx = aimX - eye.x;
        double dy = aimY - eye.y;
        double dz = aimZ - eye.z;
        double horiz = Math.max(0.001, Math.sqrt(dx * dx + dz * dz));

        float targetYaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float targetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -89.5f, 89.5f);

        float curYaw = player.getYaw();
        float curPitch = player.getPitch();

        float yawErr = MathHelper.wrapDegrees(targetYaw - curYaw);
        float pitchErr = targetPitch - curPitch;
        float totalErr = (float) Math.hypot(yawErr, pitchErr);

        float maxFov = cfg != null ? cfg.getImpactFov() : 115.0f;
        if (maxFov < 179.0f && totalErr > maxFov) {
            dampVelocities(client, player, dt);
            return;
        }

        // Вертикальная мёртвая зона (в прыжке шире, чтобы голова не кивала)
        boolean playerAirborne = !player.isOnGround();
        float pitchDeadzone = playerAirborne ? 11.0f : 5.5f;
        if (Math.abs(pitchErr) < pitchDeadzone) {
            pitchErr = 0.0f;
            pitchVel *= (float) Math.exp(-16.0 * dt);
        } else {
            pitchErr -= Math.copySign(pitchDeadzone, pitchErr);
        }

        // Реальная мёртвая зона и «отдых кисти» внутри хитбокса — на спеке прицел лежит спокойно, а не дёргается
        Vec3d rayEnd = eye.add(player.getRotationVec(tickDelta).multiply(horizDist + 1.2));
        Box innerHitbox = box.expand(-0.075, -0.08, -0.075);
        boolean onHitboxNow = innerHitbox.raycast(eye, rayEnd).isPresent();

        if (onHitboxNow && Math.abs(yawErr) < 2.4f && Math.abs(pitchErr) < 1.5f) {
            dampVelocities(client, player, dt);
            return;
        }

        float insideRelax = onHitboxNow
                ? MathHelper.clamp((Math.abs(yawErr) - 2.4f) / 8.0f, 0.16f, 0.62f)
                : 1.0f;

        float kbFactor = 1.0f;
        boolean fallingForRecrit = knockedAirborne && player.getVelocity().y <= 0.02;
        if (!fallingForRecrit) {
            if (nowMs < knockbackUntilMs) {
                kbFactor = 0.34f;
            } else if (nowMs < knockbackRecoverEndMs) {
                float t = (float) (nowMs - knockbackUntilMs) / Math.max(1f, (float) (knockbackRecoverEndMs - knockbackUntilMs));
                kbFactor = 0.34f + 0.66f * t;
            }
        }

        float strength = distFactor * lockRamp * flipFactor * kbFactor * insideRelax;

        double pvx = (player.getX() - player.prevX) * 20.0;
        double pvy = (player.getY() - player.prevY) * 20.0;
        double pvz = (player.getZ() - player.prevZ) * 20.0;

        double rvx = sample.vx - pvx;
        double rvy = sample.vy - pvy;
        double rvz = sample.vz - pvz;

        double rSq = Math.max(0.45, dxCenter * dxCenter + dzCenter * dzCenter);
        float rawRelYaw = MathHelper.clamp((float) Math.toDegrees((dxCenter * rvz - dzCenter * rvx) / rSq), -310.0f, 310.0f);
        float rawRelPitch = playerAirborne ? 0.0f
                : MathHelper.clamp((float) Math.toDegrees(-rvy / Math.max(1.15, Math.sqrt(rSq))), -50.0f, 50.0f);

        float velFollow = 1.0f - (float) Math.exp(-(6.0 + smooth * 6.0) * dt);
        smoothRelYawVel += (rawRelYaw - smoothRelYawVel) * velFollow;
        smoothRelPitchVel += (rawRelPitch - smoothRelPitchVel) * velFollow;

        float ffWeight = MathHelper.clamp(smooth * 0.26f * Math.max(0.12f, 1.0f - reactionMs / 190.0f), 0.0f, 0.32f) * strength;

        float humanMod = (cfg == null || cfg.impactOrganicNoise)
                ? (float) (1.0 + fbm1D(tSec * 2.0 + 3.1) * 0.22)
                : 1.0f;

        float absYawErr = Math.abs(yawErr);
        float turnBoost = 1.0f + MathHelper.clamp((absYawErr - 20.0f) / 85.0f, 0.0f, 1.0f) * 0.40f;
        float strafeBoost = 1.0f + MathHelper.clamp(Math.abs(smoothRelYawVel) / 230.0f, 0.0f, 1.0f) * 0.20f;

        float yawStiffness = (52.0f + smooth * 265.0f) * sens * turnBoost * strafeBoost * humanMod * strength;
        float yawDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, yawStiffness)) * 0.94f;

        float pitchAirScale = playerAirborne ? 0.40f : 0.75f;
        float pitchStiffness = (16.0f + smooth * 72.0f) * sens * humanMod * strength * pitchAirScale;
        float pitchDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, pitchStiffness)) * 1.06f;

        float maxYawSpeed = Math.min(MAX_HUMAN_YAW_DEG_PER_SEC, (175.0f + smooth * 215.0f) * Math.max(0.75f, sens) * turnBoost);
        float maxPitchSpeed = Math.min(MAX_HUMAN_PITCH_DEG_PER_SEC, maxYawSpeed * 0.30f) * (playerAirborne ? 0.65f : 1.0f);

        int subSteps = Math.max(1, (int) Math.ceil(dt / 0.004f));
        float hDt = dt / subSteps;
        float remYawErr = yawErr;
        float remPitchErr = pitchErr;
        float totalStepYaw = 0.0f;
        float totalStepPitch = 0.0f;

        for (int s = 0; s < subSteps; s++) {
            float yawAcc = remYawErr * yawStiffness - (yawVel - smoothRelYawVel * ffWeight) * yawDamping;
            float pitchAcc = remPitchErr * pitchStiffness - (pitchVel - smoothRelPitchVel * ffWeight * 0.22f) * pitchDamping;

            // Мягкая естественная дуга кисти при горизонтальном повороте (без 1-GCD пилы)
            if (cfg == null || cfg.impactOrganicNoise) {
                pitchAcc += Math.abs(yawVel) * 0.032f * (float) fbm1D(tSec * 1.85 + currentZoneIdx * 3.7);
            }

            yawVel = MathHelper.clamp(yawVel + yawAcc * hDt, -maxYawSpeed, maxYawSpeed);
            pitchVel = MathHelper.clamp(pitchVel + pitchAcc * hDt, -maxPitchSpeed, maxPitchSpeed);

            float dY = yawVel * hDt;
            float dP = pitchVel * hDt;
            remYawErr -= dY;
            remPitchErr -= dP;
            totalStepYaw += dY;
            totalStepPitch += dP;
        }

        applyQuantizedDelta(client, player, totalStepYaw, totalStepPitch, true);
    }

    private static void dampVelocities(MinecraftClient client, ClientPlayerEntity player, float dt) {
        float decay = (float) Math.exp(-14.0 * dt);
        yawVel *= decay;
        pitchVel *= decay;
        if (Math.hypot(yawVel, pitchVel) > 2.0) {
            applyQuantizedDelta(client, player, yawVel * dt, pitchVel * dt, true);
        }
    }

    // Битово-точное ванильное квантование GCD + жёсткий лимит угла на 1 сетевой пакет
    private static void applyQuantizedDelta(MinecraftClient client, ClientPlayerEntity player,
                                            float rawYaw, float rawPitch, boolean enforceTickCap) {
        if (client == null || client.options == null || player == null) return;
        if (!Float.isFinite(rawYaw) || !Float.isFinite(rawPitch)) return;

        if (enforceTickCap) {
            float remYawBudget = Math.max(0.0f, MAX_YAW_DEG_PER_TICK - Math.abs(tickDeltaYawAccum));
            float remPitchBudget = Math.max(0.0f, MAX_PITCH_DEG_PER_TICK - Math.abs(tickDeltaPitchAccum));
            rawYaw = MathHelper.clamp(rawYaw, -remYawBudget, remYawBudget);
            rawPitch = MathHelper.clamp(rawPitch, -remPitchBudget, remPitchBudget);
        }

        double sens = client.options.getMouseSensitivity().getValue();
        double f = sens * 0.6 + 0.2;
        double mouseMult = f * f * f * 8.0;
        double gcdDeg = mouseMult * 0.15;
        if (gcdDeg <= 1e-6) return;

        yawRemainder += rawYaw;
        pitchRemainder += rawPitch;

        long stepsX = Math.round(yawRemainder / gcdDeg);
        long stepsY = Math.round(pitchRemainder / gcdDeg);

        if (stepsX == 0L && stepsY == 0L) return;

        // Страховка от AimPitchZero только при крупном пакетном повороте (>= 9 шагов) и нуле по Pitch за весь тик
        if (enforceTickCap && stepsY == 0L && packetStepsY == 0L
                && Math.abs(packetStepsX + stepsX) >= 9L) {
            long drift = pitchArcSign;
            if (player.getPitch() > 84.0f) drift = -1L;
            else if (player.getPitch() < -84.0f) drift = 1L;
            stepsY = drift;
            pitchRemainder = 0.0;
        } else {
            pitchRemainder -= stepsY * gcdDeg;
        }

        yawRemainder -= stepsX * gcdDeg;
        packetStepsX += stepsX;
        packetStepsY += stepsY;
        tickDeltaYawAccum += (float) (stepsX * gcdDeg);
        tickDeltaPitchAccum += (float) (stepsY * gcdDeg);

        applyingRotation = true;
        try {
            player.changeLookDirection(stepsX * mouseMult, stepsY * mouseMult);
        } finally {
            applyingRotation = false;
        }
    }

    private static DelayedSample sampleDelayedTarget(LivingEntity target, float tickDelta, long nowMs, int reactionMs) {
        double curX = MathHelper.lerp(tickDelta, target.prevX, target.getX());
        double curY = MathHelper.lerp(tickDelta, target.prevY, target.getY());
        double curZ = MathHelper.lerp(tickDelta, target.prevZ, target.getZ());
        double curVx = (target.getX() - target.prevX) * 20.0;
        double curVy = (target.getY() - target.prevY) * 20.0;
        double curVz = (target.getZ() - target.prevZ) * 20.0;

        long effectiveLag = Math.max(20L, reactionMs + reactionJitterMs);
        if (HISTORY.size() < 2) {
            return new DelayedSample(curX, curY, curZ, curVx * 0.5, curVy * 0.5, curVz * 0.5, target.getWidth(), target.getHeight());
        }

        long queryTime = nowMs - effectiveLag;
        TargetSnapshot prev = null;
        for (TargetSnapshot snap : HISTORY) {
            if (snap.timeMs >= queryTime) {
                if (prev == null) {
                    return new DelayedSample(snap.x, snap.y, snap.z, 0.0, 0.0, 0.0, snap.width, snap.height);
                }
                long spanMs = Math.max(1L, snap.timeMs - prev.timeMs);
                double t = MathHelper.clamp((double) (queryTime - prev.timeMs) / (double) spanMs, 0.0, 1.0);
                double spanSec = Math.max(0.016, spanMs / 1000.0);
                double vx = MathHelper.clamp((snap.x - prev.x) / spanSec, -14.0, 14.0);
                double vy = MathHelper.clamp((snap.y - prev.y) / spanSec, -14.0, 14.0);
                double vz = MathHelper.clamp((snap.z - prev.z) / spanSec, -14.0, 14.0);
                return new DelayedSample(
                        MathHelper.lerp(t, prev.x, snap.x),
                        MathHelper.lerp(t, prev.y, snap.y),
                        MathHelper.lerp(t, prev.z, snap.z),
                        vx, vy, vz,
                        snap.width, snap.height
                );
            }
            prev = snap;
        }
        return new DelayedSample(curX, curY, curZ, curVx * 0.5, curVy * 0.5, curVz * 0.5, target.getWidth(), target.getHeight());
    }

    private static boolean hasThreePointVisibility(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, Vec3d eye, float tickDelta) {
        double tx = MathHelper.lerp(tickDelta, target.prevX, target.getX());
        double ty = MathHelper.lerp(tickDelta, target.prevY, target.getY());
        double tz = MathHelper.lerp(tickDelta, target.prevZ, target.getZ());
        double h = target.getHeight();

        double[] heights = {h * 0.82, h * 0.52, h * 0.24};
        for (double dy : heights) {
            Vec3d pt = new Vec3d(tx, ty + dy, tz);
            BlockHitResult hit = client.world.raycast(new RaycastContext(
                    eye, pt, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
            ));
            if (hit.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    private static double fbm1D(double x) {
        return smoothNoise1D(x) * 0.65 + smoothNoise1D(x * 2.13 + 17.3) * 0.35;
    }

    private static double smoothNoise1D(double x) {
        int i = (int) Math.floor(x);
        double f = x - i;
        double u = f * f * (3.0 - 2.0 * f);
        return MathHelper.lerp(u, hash1D(i), hash1D(i + 1));
    }

    private static double hash1D(int n) {
        n = (n << 13) ^ n;
        return 1.0 - ((n * (n * n * 15731 + 789221) + 1376312589) & 0x7fffffff) / 1073741824.0;
    }

    private static void randomizeTimers(long nowMs) {
        reactionJitterMs = 0L;
        nextReactionShiftMs = nowMs + 650L + RANDOM.nextInt(520);
        nextCritCooldown = (float) MathHelper.clamp(0.945 + RANDOM.nextGaussian() * 0.022, 0.90, 0.995);
        nextComboCooldown = (float) MathHelper.clamp(0.885 + RANDOM.nextGaussian() * 0.035, 0.81, 0.965);
        nextCritFallDist = (float) MathHelper.clamp(0.20 + RANDOM.nextGaussian() * 0.06, 0.10, 0.35);
        nextCritMinVelY = MathHelper.clamp(-0.105 + RANDOM.nextGaussian() * 0.025, -0.17, -0.055);
    }

    private static LivingEntity findInitialTarget(MinecraftClient client) {
        double maxDist = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactRange() : 4.5;

        LivingEntity tracked = TargetTracker.getTarget();
        if (isValidTarget(client.player, tracked) && client.player.distanceTo(tracked) <= maxDist) {
            return tracked;
        }

        if (client.crosshairTarget instanceof EntityHitResult ehr
                && ehr.getEntity() instanceof LivingEntity direct
                && isValidTarget(client.player, direct)
                && client.player.distanceTo(direct) <= maxDist) {
            return direct;
        }

        Vec3d eye = client.player.getEyePos();
        Vec3d look = client.player.getRotationVec(1.0f);
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;

        for (Entity e : client.world.getEntities()) {
            if (!(e instanceof PlayerEntity other)) continue;
            if (!isValidTarget(client.player, other)) continue;
            double d = client.player.distanceTo(other);
            if (d > maxDist || d < 0.1) continue;

            Vec3d toTarget = other.getBoundingBox().getCenter().subtract(eye).normalize();
            double dot = look.dotProduct(toTarget);
            if (dot < 0.74) continue;

            double score = (1.0 - dot) * 20.0 + d * 0.3;
            if (score < bestScore) {
                bestScore = score;
                best = other;
            }
        }
        return best;
    }

    private static boolean isValidTarget(ClientPlayerEntity player, LivingEntity entity) {
        if (player == null || entity == null || entity == player) return false;
        if (!entity.isAlive() || entity.isRemoved() || entity instanceof ArmorStandEntity) return false;
        if (!(entity instanceof PlayerEntity p)) return false;
        if (p.isCreative() || p.isSpectator() || p.isInvulnerable()) return false;

        boolean antiBot = SnowlessClient.CONFIG == null || SnowlessClient.CONFIG.impactAntiBot;
        if (!antiBot) return true;

        if (p.getUuid().version() == 2) return false;
        String rawName = p.getGameProfile() != null ? p.getGameProfile().getName() : "";
        if (rawName == null || rawName.isEmpty() || !VALID_MC_NAME.matcher(rawName).matches()) return false;
        if (rawName.startsWith("CIT-")) return false;
        if (player.getGameProfile() != null && rawName.equalsIgnoreCase(player.getGameProfile().getName())) return false;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && !mc.isInSingleplayer()) {
            if (mc.getNetworkHandler() == null) return false;
            PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(p.getUuid());
            if (entry == null) return false;
            GameMode gm = entry.getGameMode();
            if (gm == null || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return false;

            if (mc.world != null) {
                for (AbstractClientPlayerEntity other : mc.world.getPlayers()) {
                    if (other != p && other.getGameProfile() != null
                            && rawName.equalsIgnoreCase(other.getGameProfile().getName())
                            && other.age > p.age) {
                        return false;
                    }
                }
            }

            if (p.isInvisible()) {
                boolean hasEquipment = !p.getMainHandStack().isEmpty() || !p.getOffHandStack().isEmpty();
                if (!hasEquipment) {
                    for (ItemStack armor : p.getArmorItems()) {
                        if (!armor.isEmpty()) {
                            hasEquipment = true;
                            break;
                        }
                    }
                }
                if (!hasEquipment && (!p.isOnGround() || p.age < 60)) {
                    return false;
                }
            }
        }
        return true;
    }
}