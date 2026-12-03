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

    // Лимиты под FunTime (GrimAC + ML)
    private static final double FUNTIME_MAX_ATTACK_REACH = 2.90;
    private static final float MAX_HUMAN_YAW_DEG_PER_SEC = 460.0f;
    private static final float MAX_HUMAN_PITCH_DEG_PER_SEC = 295.0f;

    private static final double[][] FOCUS_ZONES = {
            {  0.08, 0.81 },
            { -0.58, 0.67 },
            {  0.58, 0.67 },
            { -0.48, 0.49 },
            {  0.48, 0.49 },
            { -0.22, 0.59 }
    };

    private static final Random RANDOM = new Random();
    private static final Deque<TargetSnapshot> HISTORY = new ArrayDeque<>(40);

    private static boolean enabled = false;
    private static State state = State.IDLE;
    private static LivingEntity lockedTarget = null;
    private static boolean applyingRotation = false;

    private static float yawVel = 0.0f;
    private static float pitchVel = 0.0f;
    private static float smoothRelYawVel = 0.0f;
    private static float smoothRelPitchVel = 0.0f;
    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    // Учёт применённых GCD-шагов за текущий тик (защита от AimPitchZero и резкого скачка за 1 тик)
    private static long tickAppliedStepsX = 0L;
    private static long tickAppliedStepsY = 0L;
    private static long pitchArcSign = 1L;

    private static long lastFrameNanos = System.nanoTime();
    private static long lastSnapshotMs = 0L;
    private static long lastVisibleMs = 0L;

    private static long reactionJitterMs = 0L;
    private static long nextReactionShiftMs = 0L;

    private static int currentZoneIdx = 0;
    private static double curFocusSide = 0.0;
    private static double curFocusHeight = 0.68;
    private static double targetFocusSide = 0.0;
    private static double targetFocusHeight = 0.72;
    private static long nextZoneShiftMs = 0L;

    private static int hitsSinceSlip = 0;
    private static int nextSlipHitCount = 5;
    private static long microSlipUntilMs = 0L;
    private static double microSlipSign = 1.0;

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
        tickAppliedStepsX = 0L;
        tickAppliedStepsY = 0L;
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

    public static void onServerTeleport(ClientPlayerEntity player) {
        HISTORY.clear();
        yawVel = 0.0f;
        pitchVel = 0.0f;
        smoothRelYawVel = 0.0f;
        smoothRelPitchVel = 0.0f;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        tickAppliedStepsX = 0L;
        tickAppliedStepsY = 0L;
        knockedAirborne = false;
        if (enabled) {
            lockedTarget = null;
            state = State.IDLE;
        }
    }

    private static void lockOn(ClientPlayerEntity player, LivingEntity target, long nowMs) {
        lockedTarget = target;
        state = State.TRACKING;
        lastVisibleMs = nowMs;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        smoothRelYawVel = 0.0f;
        smoothRelPitchVel = 0.0f;
        hitsSinceSlip = 0;
        nextSlipHitCount = 5 + RANDOM.nextInt(3);
        microSlipUntilMs = 0L;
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
        microSlipUntilMs = 0L;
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
        pitchArcSign = RANDOM.nextBoolean() ? 1L : -1L;
        hitsSinceSlip++;
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.impactOrganicNoise && hitsSinceSlip >= nextSlipHitCount) {
            hitsSinceSlip = 0;
            nextSlipHitCount = 5 + RANDOM.nextInt(3);
            microSlipSign = RANDOM.nextBoolean() ? 1.0 : -1.0;
            microSlipUntilMs = nowMs + 135L + RANDOM.nextInt(65);
        }
    }

    private static void pickNextFocusZone(long nowMs, boolean startOnHead) {
        int nextIdx;
        if (startOnHead) {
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
        targetFocusSide = MathHelper.clamp(baseSide + RANDOM.nextGaussian() * 0.11, -0.72, 0.72);
        targetFocusHeight = MathHelper.clamp(baseHeight + RANDOM.nextGaussian() * 0.045, 0.36, 0.85);

        if (startOnHead) {
            curFocusSide = targetFocusSide;
            curFocusHeight = targetFocusHeight;
        }
        nextZoneShiftMs = nowMs + 440L + RANDOM.nextInt(460);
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

    // FIX #1: ослабленный ввод мыши проходит через точную GCD-квантизацию (без слома сетки * 0.28)
    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!isTracking() || player == null) return false;
        float threshold = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactOverrideThreshold() : 60.0f;
        double impulse = Math.hypot(cursorDeltaX, cursorDeltaY);

        if (impulse >= threshold) {
            releaseToDecay(player, true, "Impact Mode снят рукой");
            return false;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        float degX = (float) (cursorDeltaX * 0.28 * 0.15);
        float degY = (float) (cursorDeltaY * 0.28 * 0.15);
        applyQuantizedDelta(client, player, degX, degY, false);
        return true;
    }

    // Вызывается в START_CLIENT_TICK (строго ДО sendMovementPackets — без флага Post)
    public static void onStartTick(MinecraftClient client) {
        if (!enabled || lockedTarget == null) return;
        if (client == null || client.player == null || client.world == null || client.currentScreen != null) return;
        if (!client.player.isAlive() || !isValidTarget(client.player, lockedTarget)) return;

        tickCombatActions(client, client.player, SnowlessClient.CONFIG, System.currentTimeMillis());
    }

    public static void tick(MinecraftClient client) {
        tickAppliedStepsX = 0L;
        tickAppliedStepsY = 0L;

        if (client == null || client.player == null || client.world == null) {
            enabled = false;
            lockedTarget = null;
            state = State.IDLE;
            knockedAirborne = false;
            HISTORY.clear();
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        long now = System.currentTimeMillis();

        if (player.hurtTime > lastHurtTime && player.hurtTime > 0) {
            knockedTimeMs = now;
            if (!player.isOnGround() || player.getVelocity().y > 0.08) {
                knockedAirborne = true;
            }
            if (cfg != null && cfg.impactKnockbackPause) {
                long pause = Math.round(MathHelper.clamp(125.0 + RANDOM.nextGaussian() * 25.0, 85.0, 185.0));
                knockbackUntilMs = now + pause;
                knockbackRecoverEndMs = knockbackUntilMs + 85L;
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

            if (now - lastSnapshotMs >= 16L) {
                lastSnapshotMs = now;
                HISTORY.addLast(new TargetSnapshot(
                        now, lockedTarget.getX(), lockedTarget.getY(), lockedTarget.getZ(),
                        lockedTarget.getWidth(), lockedTarget.getHeight()
                ));
                while (HISTORY.size() > 36) HISTORY.removeFirst();
            }

            if (now >= nextReactionShiftMs) {
                // Минимальная человеческая задержка реакции даже если в слайдере стоит 0
                int baseMs = Math.max(45, cfg != null ? cfg.getImpactReactionMs() : 45);
                int spread = Math.max(8, Math.round(baseMs * 0.25f));
                reactionJitterMs = Math.round(MathHelper.clamp(RANDOM.nextGaussian() * (spread * 0.55), -spread, spread));
                nextReactionShiftMs = now + 680L + RANDOM.nextInt(620);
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
        if (now < microSlipUntilMs) return;

        // Не бьём в активные кадры неуязвимости врага (меньше пустых кликов для ML)
        if (lockedTarget.hurtTime > 1) return;

        // FIX #3: живой точный рейкаст (до 2.90 бл, с обрезкой об стены и проверкой чужих хитбоксов/ботов)
        if (!exactRayHitsOnlyTarget(client, player, lockedTarget, FUNTIME_MAX_ATTACK_REACH, cfg.impactWallCheck)) {
            return;
        }

        boolean canCritEnvironment = !player.isClimbing()
                && !player.isTouchingWater()
                && !player.hasVehicle()
                && !player.hasStatusEffect(StatusEffects.BLINDNESS);

        boolean airborne = !player.isOnGround() && canCritEnvironment;
        boolean fallingNow = airborne && player.fallDistance > 0.07f && player.getVelocity().y < -0.04;
        float cd = player.getAttackCooldownProgress(0.5f);

        if (cfg.impactRecrit && knockedAirborne && canCritEnvironment) {
            if (fallingNow && cd >= Math.max(0.91f, nextCritCooldown) && now >= nextAttackEarliestMs) {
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
            if (fallingNow && cd >= nextCritCooldown && now >= nextAttackEarliestMs) {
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

        // Гауссово распределение интервалов и КД
        nextCritCooldown = (float) MathHelper.clamp(0.95 + RANDOM.nextGaussian() * 0.022, 0.905, 0.995);
        nextComboCooldown = (float) MathHelper.clamp(0.88 + RANDOM.nextGaussian() * 0.036, 0.80, 0.965);
        long delay = Math.round(MathHelper.clamp((isCrit ? 340.0 : 320.0) + RANDOM.nextGaussian() * 38.0, 270.0, 445.0));
        nextAttackEarliestMs = now + delay;
    }

    private static boolean exactRayHitsOnlyTarget(
            MinecraftClient client, ClientPlayerEntity player, LivingEntity target,
            double maxRange, boolean checkBlocks
    ) {
        if (client == null || client.world == null || player == null || target == null) return false;

        Vec3d eye = player.getEyePos();
        Vec3d dir = player.getRotationVec(1.0f);
        Vec3d end = eye.add(dir.multiply(maxRange + 0.01));
        double maxDistSq = (maxRange + 0.01) * (maxRange + 0.01);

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

        Box targetBox = target.getBoundingBox().expand(-0.02, -0.02, -0.02);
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

        // Минимальная человеческая задержка 45 мс для позиции И скорости цели (убирает 0ms-реакцию на стрейфы)
        int reactionMs = Math.max(45, cfg != null ? cfg.getImpactReactionMs() : 45);
        DelayedSample sample = sampleDelayedTarget(lockedTarget, tickDelta, nowMs, reactionMs);

        double dxCenter = sample.x - eye.x;
        double dzCenter = sample.z - eye.z;
        double horizDist = Math.max(0.001, Math.hypot(dxCenter, dzCenter));

        float distFactor;
        if (horizDist < 0.36) {
            distFactor = 0.10f;
        } else if (horizDist < 0.78) {
            distFactor = 0.10f + 0.90f * (float) ((horizDist - 0.36) / 0.42);
        } else {
            distFactor = 1.0f;
        }

        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.76f;
        float sens = Math.min(1.85f, cfg != null ? cfg.getImpactSens() : 1.25f);

        double glide = 1.0 - Math.exp(-5.8 * dt);
        curFocusSide += (targetFocusSide - curFocusSide) * glide;
        curFocusHeight += (targetFocusHeight - curFocusHeight) * glide;

        double rightX = -dzCenter / horizDist;
        double rightZ = dxCenter / horizDist;

        double halfW = sample.width * 0.5;
        double h = sample.height;
        Box box = new Box(sample.x - halfW, sample.y, sample.z - halfW, sample.x + halfW, sample.y + h, sample.z + halfW);

        float centerYaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dzCenter, dxCenter)) - 90.0f);
        float roughYawErr = Math.abs(MathHelper.wrapDegrees(centerYaw - player.getYaw()));
        double strafeTighten = MathHelper.clamp(1.0 - (roughYawErr - 14.0) / 32.0, 0.32, 1.0);

        boolean inMicroSlip = nowMs < microSlipUntilMs;
        double sideFactor = inMicroSlip
                ? microSlipSign * 1.06
                : curFocusSide * 0.68 * strafeTighten;

        double aimX = sample.x + rightX * (halfW * sideFactor);
        double aimZ = sample.z + rightZ * (halfW * sideFactor);
        double aimY = box.minY + h * curFocusHeight;

        double tSec = (nowMs % 600000L) / 1000.0;
        if (cfg == null || cfg.impactOrganicNoise) {
            double sideNoise = fbm1D(tSec * 1.55 + 11.7) * halfW * 0.18;
            double vertNoise = fbm1D(tSec * 1.20 + 47.3) * h * 0.06;
            aimX += rightX * sideNoise;
            aimZ += rightZ * sideNoise;
            aimY += vertNoise;
        }

        if (!inMicroSlip) {
            double safeMargin = halfW * 0.22;
            aimX = MathHelper.clamp(aimX, box.minX + safeMargin, box.maxX - safeMargin);
            aimZ = MathHelper.clamp(aimZ, box.minZ + safeMargin, box.maxZ - safeMargin);
            aimY = MathHelper.clamp(aimY, box.minY + h * 0.28, box.maxY - h * 0.10);
        }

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

        float maxFov = cfg != null ? cfg.getImpactFov() : 120.0f;
        if (maxFov < 179.0f && totalErr > maxFov) {
            dampVelocities(client, player, dt);
            return;
        }

        // FIX #2: реальная человеческая мёртвая зона внутри хитбокса (убирает постоянное микро-прилипание)
        Vec3d rayEnd = eye.add(player.getRotationVec(tickDelta).multiply(horizDist + 1.2));
        Box innerHitbox = box.expand(-0.07, -0.08, -0.07);
        boolean onHitboxNow = innerHitbox.raycast(eye, rayEnd).isPresent();

        if (onHitboxNow && !inMicroSlip && totalErr < 2.1f) {
            dampVelocities(client, player, dt);
            return;
        }

        float insideRelax = (onHitboxNow && !inMicroSlip)
                ? MathHelper.clamp((totalErr - 2.1f) / 7.5f, 0.18f, 0.65f)
                : 1.0f;
        if (inMicroSlip) {
            insideRelax = 0.42f;
        }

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

        float strength = distFactor * kbFactor * insideRelax;

        // Относительная скорость считается из ЗАДЕРЖАННОЙ скорости врага (sample.vx/vy/vz)
        double pvx = (player.getX() - player.prevX) * 20.0;
        double pvy = (player.getY() - player.prevY) * 20.0;
        double pvz = (player.getZ() - player.prevZ) * 20.0;

        double rvx = sample.vx - pvx;
        double rvy = sample.vy - pvy;
        double rvz = sample.vz - pvz;

        double rSq = Math.max(0.45, dxCenter * dxCenter + dzCenter * dzCenter);
        float rawRelYaw = MathHelper.clamp((float) Math.toDegrees((dxCenter * rvz - dzCenter * rvx) / rSq), -340.0f, 340.0f);
        float rawRelPitch = MathHelper.clamp((float) Math.toDegrees(-rvy / Math.max(0.85, Math.sqrt(rSq))), -160.0f, 160.0f);

        float velFollow = 1.0f - (float) Math.exp(-(6.5 + smooth * 6.5) * dt);
        smoothRelYawVel += (rawRelYaw - smoothRelYawVel) * velFollow;
        smoothRelPitchVel += (rawRelPitch - smoothRelPitchVel) * velFollow;

        // Ослабленный вес feedforward, чтобы не было 1:1 корреляции с движением цели
        float ffWeight = MathHelper.clamp(smooth * 0.28f * Math.max(0.10f, 1.0f - reactionMs / 180.0f), 0.0f, 0.34f) * strength;

        float humanMod = (cfg == null || cfg.impactOrganicNoise)
                ? (float) (1.0 + fbm1D(tSec * 2.1 + 3.1) * 0.20)
                : 1.0f;

        float absYawErr = Math.abs(yawErr);
        float turnBoost = 1.0f + MathHelper.clamp((absYawErr - 22.0f) / 90.0f, 0.0f, 1.0f) * 0.42f;
        float strafeBoost = 1.0f + MathHelper.clamp(Math.abs(smoothRelYawVel) / 240.0f, 0.0f, 1.0f) * 0.22f;

        float yawStiffness = (56.0f + smooth * 290.0f) * sens * turnBoost * strafeBoost * humanMod * strength;
        float yawDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, yawStiffness)) * 0.93f;

        float pitchStiffness = (42.0f + smooth * 210.0f) * sens * humanMod * strength;
        float pitchDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, pitchStiffness)) * 0.96f;

        // Человеческий потолок скорости (без снапов по 80-110°/тик)
        float maxYawSpeed = Math.min(MAX_HUMAN_YAW_DEG_PER_SEC, (185.0f + smooth * 235.0f) * Math.max(0.75f, sens) * turnBoost);
        float maxPitchSpeed = Math.min(MAX_HUMAN_PITCH_DEG_PER_SEC, maxYawSpeed * 0.64f);

        int subSteps = Math.max(1, (int) Math.ceil(dt / 0.004f));
        float hDt = dt / subSteps;
        float remYawErr = yawErr;
        float remPitchErr = pitchErr;
        float totalStepYaw = 0.0f;
        float totalStepPitch = 0.0f;

        for (int s = 0; s < subSteps; s++) {
            float yawAcc = remYawErr * yawStiffness - (yawVel - smoothRelYawVel * ffWeight) * yawDamping;
            float pitchAcc = remPitchErr * pitchStiffness - (pitchVel - smoothRelPitchVel * ffWeight * 0.45f) * pitchDamping;

            if (cfg == null || cfg.impactOrganicNoise) {
                pitchAcc += Math.abs(yawVel) * 0.055f * (float) Math.sin(tSec * 2.9 + currentZoneIdx);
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

    // Битово-точное ванильное квантование GCD + защита от AimPitchZero за тик
    private static void applyQuantizedDelta(MinecraftClient client, ClientPlayerEntity player,
                                            float rawYaw, float rawPitch, boolean guardPitchZero) {
        if (client == null || client.options == null || player == null) return;
        if (!Float.isFinite(rawYaw) || !Float.isFinite(rawPitch)) return;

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

        // Если за тик уже накопилось заметное движение по Yaw, а Pitch всё ещё ровно 0 — добавляем 1 GCD-шаг дуги
        if (guardPitchZero && stepsY == 0L && tickAppliedStepsY == 0L
                && Math.abs(tickAppliedStepsX + stepsX) >= 5L) {
            long drift = pitchArcSign;
            if (player.getPitch() > 84.0f) drift = -1L;
            else if (player.getPitch() < -84.0f) drift = 1L;
            stepsY = drift;
            pitchRemainder = 0.0;
        } else {
            pitchRemainder -= stepsY * gcdDeg;
        }

        yawRemainder -= stepsX * gcdDeg;
        tickAppliedStepsX += stepsX;
        tickAppliedStepsY += stepsY;

        applyingRotation = true;
        try {
            player.changeLookDirection(stepsX * mouseMult, stepsY * mouseMult);
        } finally {
            applyingRotation = false;
        }
    }

    // Возвращает задержанную позицию и задержанную скорость цели из буфера HISTORY
    private static DelayedSample sampleDelayedTarget(LivingEntity target, float tickDelta, long nowMs, int reactionMs) {
        double curX = MathHelper.lerp(tickDelta, target.prevX, target.getX());
        double curY = MathHelper.lerp(tickDelta, target.prevY, target.getY());
        double curZ = MathHelper.lerp(tickDelta, target.prevZ, target.getZ());
        double curVx = (target.getX() - target.prevX) * 20.0;
        double curVy = (target.getY() - target.prevY) * 20.0;
        double curVz = (target.getZ() - target.prevZ) * 20.0;

        long effectiveLag = Math.max(25L, reactionMs + reactionJitterMs);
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
        nextReactionShiftMs = nowMs + 700L + RANDOM.nextInt(500);
        nextCritCooldown = (float) MathHelper.clamp(0.95 + RANDOM.nextGaussian() * 0.02, 0.905, 0.995);
        nextComboCooldown = (float) MathHelper.clamp(0.88 + RANDOM.nextGaussian() * 0.035, 0.80, 0.96);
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
            if (dot < 0.72) continue;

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