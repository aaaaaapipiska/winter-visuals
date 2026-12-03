package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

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

    private static final Random RANDOM = new Random();
    private static final Deque<TargetSnapshot> HISTORY = new ArrayDeque<>(32);

    private static boolean enabled = false;
    private static State state = State.IDLE;
    private static LivingEntity lockedTarget = null;
    private static boolean applyingRotation = false;

    private static float yawVel = 0.0f;
    private static float pitchVel = 0.0f;
    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    private static long lastFrameNanos = System.nanoTime();
    private static long lastSnapshotMs = 0L;
    private static long lastVisibleMs = 0L;

    // Живой разброс времени реакции
    private static long reactionJitterMs = 0L;
    private static long nextReactionShiftMs = 0L;

    // Небольшое плавание точки строго вокруг центра хитбокса
    private static double zoneOffsetX = 0.0;
    private static double zoneOffsetY = 0.60;
    private static long nextZoneShiftMs = 0L;

    // Нокбэк и трекинг перекрита (подбросило от удара -> при падении даём крит)
    private static int lastHurtTime = 0;
    private static long knockbackUntilMs = 0L;
    private static long knockbackRecoverEndMs = 0L;
    private static boolean knockedAirborne = false;
    private static long knockedTimeMs = 0L;

    // Автоудар / Автокрит / Перекрит с переменной периодичностью
    private static long nextAttackEarliestMs = 0L;
    private static float nextCritCooldown = 0.94f;
    private static float nextComboCooldown = 0.84f;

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
        lastFrameNanos = System.nanoTime();
        long now = System.currentTimeMillis();
        randomizeTimers(now);

        LivingEntity candidate = findInitialTarget(client);
        if (candidate != null) {
            lockOn(client.player, candidate, now);
        } else {
            lockedTarget = null;
            state = State.IDLE;
            client.player.sendMessage(Text.literal("§bSnowless §7• §fImpact Mode: ожидание цели"), true);
        }
    }

    private static void lockOn(ClientPlayerEntity player, LivingEntity target, long nowMs) {
        lockedTarget = target;
        state = State.TRACKING;
        lastVisibleMs = nowMs;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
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

        if (lockedTarget == null) {
            double maxDist = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactRange() : 4.5;
            if (mc.player.distanceTo(target) <= maxDist + 1.0) {
                lockOn(mc.player, target, System.currentTimeMillis());
            }
        }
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

    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!isTracking() || player == null) return false;
        float threshold = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactOverrideThreshold() : 60.0f;
        double impulse = Math.hypot(cursorDeltaX, cursorDeltaY);

        if (impulse >= threshold) {
            releaseToDecay(player, true, "Impact Mode снят рукой");
            return false;
        }

        applyingRotation = true;
        try {
            player.changeLookDirection(cursorDeltaX * 0.22, cursorDeltaY * 0.22);
        } finally {
            applyingRotation = false;
        }
        return true;
    }

    public static void tick(MinecraftClient client) {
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

        // Детект получения нокбэка (и постановка флага для перекрита)
        if (player.hurtTime > lastHurtTime && player.hurtTime > 0) {
            knockedTimeMs = now;
            if (!player.isOnGround() || player.getVelocity().y > 0.08) {
                knockedAirborne = true;
            }
            if (cfg != null && cfg.impactKnockbackPause) {
                long pause = 85L + RANDOM.nextInt(55);
                knockbackUntilMs = now + pause;
                knockbackRecoverEndMs = knockbackUntilMs + 65L;
            }
        }
        lastHurtTime = player.hurtTime;

        // Если получили хит на земле и подлетели на следующем тике
        if (now - knockedTimeMs < 260L && !player.isOnGround() && player.getVelocity().y > 0.05) {
            knockedAirborne = true;
        }
        // Сброс флага перекрита после приземления или таймаута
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

        if (client.currentScreen != null) {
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
                while (HISTORY.size() > 28) HISTORY.removeFirst();
            }

            if (now >= nextReactionShiftMs) {
                int baseMs = cfg != null ? cfg.getImpactReactionMs() : 25;
                int spread = Math.max(0, Math.round(baseMs * 0.16f));
                reactionJitterMs = spread > 0 ? (RANDOM.nextInt(spread * 2 + 1) - spread) : 0L;
                nextReactionShiftMs = now + 800L + RANDOM.nextInt(600);
            }
            if (now >= nextZoneShiftMs) {
                // Плавание очень близко к центру хитбокса
                zoneOffsetX = (RANDOM.nextDouble() - 0.5) * 0.18;
                zoneOffsetY = 0.54 + RANDOM.nextDouble() * 0.14;
                nextZoneShiftMs = now + 900L + RANDOM.nextInt(900);
            }

            // Автоудар + Автокрит + Перекрит
            tickCombatActions(client, player, cfg, now);
        } else {
            LivingEntity candidate = findInitialTarget(client);
            if (candidate != null) {
                lockOn(player, candidate, now);
            }
        }
    }

    private static void tickCombatActions(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg, long now) {
        if (cfg == null || lockedTarget == null || client.interactionManager == null) return;
        if (!cfg.impactAutoAttack && !cfg.impactRecrit) return;
        if (player.isUsingItem() || player.isSpectator()) return;

        // Строгая проверка ванильным лучом: бьём ТОЛЬКО если прицел реально на хитбоксе цели (не сквозь стены)
        if (!(client.crosshairTarget instanceof EntityHitResult ehr)
                || ehr.getEntity().getId() != lockedTarget.getId()) {
            return;
        }

        boolean canCritEnvironment = !player.isClimbing()
                && !player.isTouchingWater()
                && !player.hasVehicle()
                && !player.hasStatusEffect(StatusEffects.BLINDNESS);

        boolean airborne = !player.isOnGround() && canCritEnvironment;
        boolean fallingNow = airborne && player.fallDistance > 0.06f && player.getVelocity().y < -0.04;
        boolean aboutToFall = airborne && player.getVelocity().y < 0.04;
        float cd = player.getAttackCooldownProgress(0.5f);

        // 1. Приоритет: ПЕРЕКРИТ (подбросило от удара врага -> даём крит на падении перед приземлением)
        if (cfg.impactRecrit && knockedAirborne && canCritEnvironment) {
            // За тик до крита мягко сбрасываем спринт, чтобы сервер засчитал крит, а не обычный хит
            if (aboutToFall && cd >= 0.78f && player.isSprinting()) {
                player.setSprinting(false);
            }
            if (fallingNow && cd >= 0.89f && now >= nextAttackEarliestMs) {
                executeHit(client, player, lockedTarget, true, now);
                knockedAirborne = false;
                return;
            }
            // Пока летим вверх после удара — ждём начала падения для перекрита
            if (airborne && player.getVelocity().y > -0.02) {
                return;
            }
        }

        if (!cfg.impactAutoAttack) return;

        // 2. В прыжке: АВТОКРИТ (бьём ровно в фазе падения с полным крит-кд)
        if (airborne && cfg.impactAutoCrit) {
            if (aboutToFall && cd >= 0.80f && player.isSprinting()) {
                player.setSprinting(false);
            }
            if (fallingNow && cd >= nextCritCooldown && now >= nextAttackEarliestMs) {
                executeHit(client, player, lockedTarget, true, now);
            }
            return;
        }

        // 3. На земле: КОМБО-УДАРЫ (кд чуть ниже и разная живая периодичность)
        if (cd >= nextComboCooldown && now >= nextAttackEarliestMs) {
            executeHit(client, player, lockedTarget, false, now);
        }
    }

    private static void executeHit(MinecraftClient client, ClientPlayerEntity player, LivingEntity target, boolean isCrit, long now) {
        if (isCrit && player.isSprinting()) {
            player.setSprinting(false);
        }
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);

        // Переменная периодичность для следующего удара (без фиксированного интервала)
        nextCritCooldown = 0.91f + RANDOM.nextFloat() * 0.08f;   // 0.91 .. 0.99
        nextComboCooldown = 0.78f + RANDOM.nextFloat() * 0.13f;  // 0.78 .. 0.91
        long jitterMs = isCrit ? (25L + RANDOM.nextInt(45)) : (18L + RANDOM.nextInt(52));
        nextAttackEarliestMs = now + 260L + jitterMs;
    }

    public static void onRenderFrame(float tickDelta) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null || client.world == null || client.currentScreen != null) {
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
            float decay = (float) Math.exp(-16.0 * dt);
            yawVel *= decay;
            pitchVel *= decay;
            if (Math.hypot(yawVel, pitchVel) < 2.5) {
                yawVel = 0.0f;
                pitchVel = 0.0f;
                state = State.IDLE;
                return;
            }
            applyQuantizedDelta(client, player, yawVel * dt, pitchVel * dt);
            return;
        }

        if (cfg != null && cfg.impactPauseOnUse && player.isUsingItem()) {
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

        int reactionMs = cfg != null ? cfg.getImpactReactionMs() : 25;
        TargetSnapshot sample = sampleTargetPosition(lockedTarget, tickDelta, nowMs, reactionMs);

        double dxCenter = sample.x - eye.x;
        double dzCenter = sample.z - eye.z;
        double horizDist = Math.hypot(dxCenter, dzCenter);

        // Ближняя защита только при полном проходе сквозь модель (< 0.35 бл)
        float distFactor;
        if (horizDist < 0.32) {
            distFactor = 0.15f;
        } else if (horizDist < 0.72) {
            distFactor = 0.15f + 0.85f * (float) ((horizDist - 0.32) / 0.40);
        } else {
            distFactor = 1.0f;
        }

        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.84f;
        float sens = cfg != null ? cfg.getImpactSens() : 1.45f;

        double halfW = sample.width * 0.5;
        double h = sample.height;
        Box box = new Box(sample.x - halfW, sample.y, sample.z - halfW, sample.x + halfW, sample.y + h, sample.z + halfW);

        // Центр хитбокса с плотным органическим плаванием (без отставания на краях при стрейфе)
        double centerX = sample.x;
        double centerZ = sample.z;
        double centerY = box.minY + h * zoneOffsetY;

        double aimX = centerX;
        double aimY = centerY;
        double aimZ = centerZ;

        if (cfg == null || cfg.impactOrganicNoise) {
            double t = (nowMs % 600000L) / 1000.0;
            double driftR = halfW * 0.22; // очень близко к центру, но никогда не 1 мёртвый пиксель
            double driftY = h * 0.055;
            aimX += fbm1D(t * 1.55 + 11.7) * driftR + zoneOffsetX * halfW * 0.65;
            aimY += fbm1D(t * 1.25 + 47.3) * driftY;
            aimZ += fbm1D(t * 1.45 + 89.1) * driftR;
        }

        // Жёстко удерживаем точку внутри безопасного ядра хитбокса
        double innerMargin = halfW * 0.55;
        aimX = MathHelper.clamp(aimX, box.minX + innerMargin, box.maxX - innerMargin);
        aimZ = MathHelper.clamp(aimZ, box.minZ + innerMargin, box.maxZ - innerMargin);
        aimY = MathHelper.clamp(aimY, box.minY + h * 0.34, box.maxY - h * 0.16);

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

        // Поддержка разворотов 90°+ вплоть до 180°
        float maxFov = cfg != null ? cfg.getImpactFov() : 145.0f;
        if (maxFov < 179.0f && Math.hypot(yawErr, pitchErr) > maxFov) {
            dampVelocities(client, player, dt);
            return;
        }

        // Окно нокбэка ослабляет наводку только на подлёте вверх, на падении (перекрит) даёт полную силу
        float kbFactor = 1.0f;
        boolean fallingForRecrit = knockedAirborne && player.getVelocity().y <= 0.02;
        if (!fallingForRecrit) {
            if (nowMs < knockbackUntilMs) {
                kbFactor = 0.40f;
            } else if (nowMs < knockbackRecoverEndMs) {
                float t = (float) (nowMs - knockbackUntilMs) / Math.max(1f, (float) (knockbackRecoverEndMs - knockbackUntilMs));
                kbFactor = 0.40f + 0.60f * t;
            }
        }

        float strength = distFactor * kbFactor;

        // Относительная скорость цели (враг - игрок) для мгновенной реакции на стрейфы влево/вправо
        double tvx = (lockedTarget.getX() - lockedTarget.prevX) * 20.0;
        double tvy = (lockedTarget.getY() - lockedTarget.prevY) * 20.0;
        double tvz = (lockedTarget.getZ() - lockedTarget.prevZ) * 20.0;
        double pvx = (player.getX() - player.prevX) * 20.0;
        double pvy = (player.getY() - player.prevY) * 20.0;
        double pvz = (player.getZ() - player.prevZ) * 20.0;

        double rvx = tvx - pvx;
        double rvy = tvy - pvy;
        double rvz = tvz - pvz;

        double rSq = Math.max(0.35, dxCenter * dxCenter + dzCenter * dzCenter);
        float relAngVelYaw = (float) Math.toDegrees((dxCenter * rvz - dzCenter * rvx) / rSq);
        float relAngVelPitch = (float) Math.toDegrees(-rvy / Math.max(0.75, Math.sqrt(rSq)));
        relAngVelYaw = MathHelper.clamp(relAngVelYaw, -650.0f, 650.0f);
        relAngVelPitch = MathHelper.clamp(relAngVelPitch, -320.0f, 320.0f);

        float ffWeight = MathHelper.clamp(smooth * (0.70f + sens * 0.20f) * Math.max(0.15f, 1.0f - reactionMs / 180.0f), 0.0f, 1.05f) * strength;

        // Ускорение для разворотов 90°+ и резких стрейфов
        float absYawErr = Math.abs(yawErr);
        float turnBoost = 1.0f + MathHelper.clamp((absYawErr - 25.0f) / 85.0f, 0.0f, 1.0f) * 0.65f;
        float strafeBoost = 1.0f + MathHelper.clamp(Math.abs(relAngVelYaw) / 220.0f, 0.0f, 1.0f) * 0.45f;

        float yawStiffness = (110.0f + smooth * 780.0f) * sens * turnBoost * strafeBoost * strength;
        float yawDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, yawStiffness)) * 0.90f;

        float pitchStiffness = (85.0f + smooth * 560.0f) * sens * strength;
        float pitchDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, pitchStiffness)) * 0.92f;

        float maxYawSpeed = (340.0f + smooth * 960.0f) * Math.max(0.75f, sens) * turnBoost;
        float maxPitchSpeed = maxYawSpeed * 0.72f;

        // Подшаговое интегрирование (sub-stepping <= 4 мс) — 100% стабильно на 60-80 FPS без раскачки
        int subSteps = Math.max(1, (int) Math.ceil(dt / 0.004f));
        float hDt = dt / subSteps;
        float remYawErr = yawErr;
        float remPitchErr = pitchErr;
        float totalStepYaw = 0.0f;
        float totalStepPitch = 0.0f;

        for (int s = 0; s < subSteps; s++) {
            float yawAcc = remYawErr * yawStiffness - (yawVel - relAngVelYaw * ffWeight) * yawDamping;
            float pitchAcc = remPitchErr * pitchStiffness - (pitchVel - relAngVelPitch * ffWeight * 0.65f) * pitchDamping;

            yawVel = MathHelper.clamp(yawVel + yawAcc * hDt, -maxYawSpeed, maxYawSpeed);
            pitchVel = MathHelper.clamp(pitchVel + pitchAcc * hDt, -maxPitchSpeed, maxPitchSpeed);

            float dY = yawVel * hDt;
            float dP = pitchVel * hDt;
            remYawErr -= dY;
            remPitchErr -= dP;
            totalStepYaw += dY;
            totalStepPitch += dP;
        }

        applyQuantizedDelta(client, player, totalStepYaw, totalStepPitch);
    }

    private static void dampVelocities(MinecraftClient client, ClientPlayerEntity player, float dt) {
        float decay = (float) Math.exp(-15.0 * dt);
        yawVel *= decay;
        pitchVel *= decay;
        if (Math.hypot(yawVel, pitchVel) > 2.0) {
            applyQuantizedDelta(client, player, yawVel * dt, pitchVel * dt);
        }
    }

    // Битово-точное ванильное квантование GCD (передаёт целое число шагов мыши без float-дрейфа)
    private static void applyQuantizedDelta(MinecraftClient client, ClientPlayerEntity player, float rawYaw, float rawPitch) {
        if (client == null || client.options == null) return;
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

        yawRemainder -= stepsX * gcdDeg;
        pitchRemainder -= stepsY * gcdDeg;

        applyingRotation = true;
        try {
            player.changeLookDirection(stepsX * mouseMult, stepsY * mouseMult);
        } finally {
            applyingRotation = false;
        }
    }

    private static TargetSnapshot sampleTargetPosition(LivingEntity target, float tickDelta, long nowMs, int reactionMs) {
        double curX = MathHelper.lerp(tickDelta, target.prevX, target.getX());
        double curY = MathHelper.lerp(tickDelta, target.prevY, target.getY());
        double curZ = MathHelper.lerp(tickDelta, target.prevZ, target.getZ());

        long effectiveLag = Math.max(0L, reactionMs + reactionJitterMs);
        if (effectiveLag <= 2L || HISTORY.size() < 2) {
            return new TargetSnapshot(nowMs, curX, curY, curZ, target.getWidth(), target.getHeight());
        }

        long queryTime = nowMs - effectiveLag;
        TargetSnapshot prev = null;
        for (TargetSnapshot snap : HISTORY) {
            if (snap.timeMs >= queryTime) {
                if (prev == null) return snap;
                long span = Math.max(1L, snap.timeMs - prev.timeMs);
                double t = MathHelper.clamp((double) (queryTime - prev.timeMs) / (double) span, 0.0, 1.0);
                return new TargetSnapshot(
                        queryTime,
                        MathHelper.lerp(t, prev.x, snap.x),
                        MathHelper.lerp(t, prev.y, snap.y),
                        MathHelper.lerp(t, prev.z, snap.z),
                        snap.width,
                        snap.height
                );
            }
            prev = snap;
        }
        return new TargetSnapshot(nowMs, curX, curY, curZ, target.getWidth(), target.getHeight());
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
        nextReactionShiftMs = nowMs + 800L + RANDOM.nextInt(500);
        zoneOffsetX = (RANDOM.nextDouble() - 0.5) * 0.16;
        zoneOffsetY = 0.56 + RANDOM.nextDouble() * 0.12;
        nextZoneShiftMs = nowMs + 900L + RANDOM.nextInt(800);
        nextCritCooldown = 0.92f + RANDOM.nextFloat() * 0.07f;
        nextComboCooldown = 0.80f + RANDOM.nextFloat() * 0.11f;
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

    // Фикс уязвимости: Анти-бот (проверка Tab-листа на сервере + отсечение невидимых фейк-игроков)
    private static boolean isValidTarget(ClientPlayerEntity player, LivingEntity entity) {
        if (player == null || entity == null || entity == player) return false;
        if (!entity.isAlive() || entity.isRemoved() || entity instanceof ArmorStandEntity) return false;
        if (entity instanceof PlayerEntity p) {
            if (p.isCreative() || p.isSpectator()) return false;
            boolean antiBot = SnowlessClient.CONFIG == null || SnowlessClient.CONFIG.impactAntiBot;
            if (antiBot) {
                if (p.isInvisible()) return false;
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null && !mc.isInSingleplayer() && mc.getNetworkHandler() != null) {
                    if (mc.getNetworkHandler().getPlayerListEntry(p.getUuid()) == null) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}