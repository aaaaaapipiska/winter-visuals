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
import java.util.Random;
import java.util.regex.Pattern;

/**
 * ImpactModeController — Living-Hand Aim Assist + Reliable Auto-Crit & Recrit.
 * Tuned for FunTime (GrimAC + Polar/ML): critically damped exponential tracking (zero overshoot/spin),
 * organic body roaming, strafe-reversal reaction lag, exact vanilla GCD, and 1-tick legal W-tap crits.
 */
public final class ImpactModeController {
    private enum Phase { IDLE, TRACKING, DECAYING }

    private static final Pattern VALID_MC_NAME = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");
    private static final Random RANDOM = new Random();

    // Безопасные лимиты дистанции: FunTime (2.94) vs Офлайн (3.00)
    private static final double FUNTIME_BASE_REACH = 2.94;
    private static final double OFFLINE_MAX_REACH = 3.00;
    private static final long TELEPORT_GRACE_MS = 200L;

    // Реалистичные зоны наведения по модельке (грудь, ключицы, центр торса, верх плеч)
    private static final double[][] AIM_ZONES = {
            {  0.00, 0.66 },
            { -0.24, 0.64 },
            {  0.24, 0.64 },
            { -0.17, 0.52 },
            {  0.17, 0.52 },
            {  0.04, 0.74 },
            { -0.08, 0.59 }
    };

    private static boolean enabled = false;
    private static Phase phase = Phase.IDLE;
    private static LivingEntity activeTarget = null;
    private static LivingEntity preferredTarget = null;
    private static LivingEntity ignoredTarget = null;
    private static long ignoreUntilMs = 0L;
    private static long lastManualAttackMs = 0L;
    private static long teleportGraceUntilMs = 0L;

    // Защита от рекурсии в EntityMixin.changeLookDirection
    private static boolean applyingRotation = false;

    // Последнее подтверждённое сервером состояние (из ClientPlayerEntityMixin TAIL)
    private static float lastSentYaw = 0.0f;
    private static float lastSentPitch = 0.0f;
    private static boolean lastSentSprinting = false;
    private static boolean hasLastSent = false;

    // Состояние «живой руки» (без инерционного маятника)
    private static float lastAppliedYawRate = 0.0f;
    private static float lastAppliedPitchRate = 0.0f;
    private static double remCountsX = 0.0;
    private static double remCountsY = 0.0;
    private static float tickYawApplied = 0.0f;
    private static float tickPitchApplied = 0.0f;
    private static long lastFrameNanos = System.nanoTime();
    private static long lockStartMs = 0L;
    private static long lastVisibleMs = 0L;
    private static float wristArcSign = 1.0f;

    // Органическая задержка реакции на резкий реверс стрейфа врага (A <-> D)
    private static int trackedTargetId = -1;
    private static double prevTargetVx = 0.0;
    private static double prevTargetVz = 0.0;
    private static int strafeLagTicks = 0;
    private static double lagVx = 0.0;
    private static double lagVz = 0.0;

    // Отслеживание ручного движения мыши (уступка и срыв захвата)
    private static double userMoveAccum = 0.0;
    private static double lastUserDx = 0.0;
    private static double lastUserDy = 0.0;
    private static long lastUserMoveMs = 0L;
    private static long overrideCooldownUntilMs = 0L;

    // Плавный дрейф точки по модельке
    private static int zoneIdx = 0;
    private static double curZoneSide = 0.0;
    private static double curZoneHeight = 0.65;
    private static double dstZoneSide = 0.0;
    private static double dstZoneHeight = 0.65;
    private static long nextZoneShiftMs = 0L;

    // Боевой тайминг, автокрит и перекрит
    private static boolean dropSprintForCrit = false;
    private static boolean managingCritThisTick = false;
    private static long lastAttackMs = 0L;
    private static float jitteredCdBonus = 0.0f;

    private static int prevHurtTime = 0;
    private static double prevVelY = 0.0;
    private static boolean wasOnGround = true;
    private static long lastDamageMs = 0L;

    private static boolean selfJumpArmed = false;
    private static boolean recritArmed = false;
    private static long recritArmedMs = 0L;

    private ImpactModeController() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static boolean isTracking() {
        return enabled && phase == Phase.TRACKING && activeTarget != null;
    }

    public static boolean isApplyingRotation() {
        return applyingRotation;
    }

    public static boolean shouldDropSprint() {
        return enabled && dropSprintForCrit;
    }

    public static boolean shouldBlockAutoSprint(ClientPlayerEntity player) {
        return enabled && dropSprintForCrit;
    }

    public static boolean isManagingCrit() {
        return enabled && managingCritThisTick;
    }

    public static String getStatusTag() {
        if (!enabled) return "OFF";
        if (recritArmed) return "RECRIT";
        if (selfJumpArmed) return "CRIT";
        if (phase == Phase.TRACKING && activeTarget != null) return "LOCK";
        return "WAIT";
    }

    public static void toggle(MinecraftClient client) {
        enabled = !enabled;
        if (enabled) {
            if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.flexAura) {
                SnowlessClient.CONFIG.flexAura = false;
                SnowlessClient.CONFIG.save();
                FlexAuraController.reset();
            }
            if (CrushAuraController.isEnabled()) {
                CrushAuraController.reset();
            }
            randomizeCdJitter();
        } else {
            resetInternal();
        }

        if (client != null && client.player != null) {
            String st = enabled ? "§aON" : "§7OFF";
            String preset = SnowlessClient.CONFIG != null ? (" §8[" + SnowlessClient.CONFIG.getImpactPresetName() + "]") : "";
            client.player.sendMessage(Text.literal("§bSnowless §7• §fImpact Mode " + st + preset), true);
        }
    }

    public static void releaseToDecay(ClientPlayerEntity player, boolean setOverrideCooldown, LivingEntity nextIgnore) {
        if (phase == Phase.TRACKING) {
            phase = Phase.DECAYING;
        }
        activeTarget = null;
        trackedTargetId = -1;
        dropSprintForCrit = false;
        managingCritThisTick = false;
        if (setOverrideCooldown) {
            overrideCooldownUntilMs = System.currentTimeMillis() + 340L;
        }
        if (nextIgnore != null) {
            ignoredTarget = nextIgnore;
            ignoreUntilMs = System.currentTimeMillis() + 600L;
        }
    }

    public static void onServerTeleport(ClientPlayerEntity player) {
        resetInternal();
        teleportGraceUntilMs = System.currentTimeMillis() + TELEPORT_GRACE_MS;
        if (player != null) {
            lastSentYaw = player.getYaw();
            lastSentPitch = player.getPitch();
            lastSentSprinting = player.isSprinting();
            hasLastSent = true;
            prevVelY = player.getVelocity().y;
            wasOnGround = player.isOnGround();
        } else {
            hasLastSent = false;
        }
    }

    public static void onMovementPacketSent(float sentYaw, float sentPitch) {
        MinecraftClient mc = MinecraftClient.getInstance();
        boolean sprinting = mc != null && mc.player != null && mc.player.isSprinting();
        onMovementPacketSent(sentYaw, sentPitch, sprinting);
    }

    public static void onMovementPacketSent(float sentYaw, float sentPitch, boolean sentSprinting) {
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        lastSentSprinting = sentSprinting;
        hasLastSent = true;
        tickYawApplied = 0.0f;
        tickPitchApplied = 0.0f;
    }

    public static void onAttack(LivingEntity target) {
        long now = System.currentTimeMillis();
        lastAttackMs = now;
        if (target != null) {
            preferredTarget = target;
            lastManualAttackMs = now;
        }
        dropSprintForCrit = false;
        recritArmed = false;
        selfJumpArmed = false;
        pickNextZone(now, false);
        randomizeCdJitter();
    }

    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!enabled || SnowlessClient.CONFIG == null) return false;
        long now = System.currentTimeMillis();
        if (cursorDeltaX == 0 && cursorDeltaY == 0) return false;
        if (SnowlessClient.CONFIG.impactManualPriority) {
            // Отдаём управление до применения ванильной дельты. Не добавляем инерцию поверх мыши.
            if (phase != Phase.IDLE) releaseToDecay(player, true, null);
            phase = Phase.IDLE;
            lastAppliedYawRate = lastAppliedPitchRate = 0f;
            remCountsX = remCountsY = userMoveAccum = 0;
            overrideCooldownUntilMs = now + 340L;
            return false;
        }
        if (!isTracking()) return false;
        if (now - lastUserMoveMs > 140L) {
            userMoveAccum = 0.0;
        }
        lastUserMoveMs = now;
        lastUserDx = cursorDeltaX;
        lastUserDy = cursorDeltaY;

        double mouseMult = Math.max(0.05, getVanillaMouseMult(MinecraftClient.getInstance()));
        double pixelDelta = Math.hypot(cursorDeltaX, cursorDeltaY) / mouseMult;
        userMoveAccum += pixelDelta;

        if (userMoveAccum >= SnowlessClient.CONFIG.getImpactOverrideThreshold()) {
            userMoveAccum = 0.0;
            releaseToDecay(player, true, activeTarget);
        }
        return false;
    }

    // ==================== START_CLIENT_TICK (боевая логика и тайминг критов) ====================

    public static void onStartTick(MinecraftClient client) {
        dropSprintForCrit = false;
        managingCritThisTick = false;

        if (!enabled || SnowlessClient.CONFIG == null) {
            return;
        }
        if (client == null || client.player == null || client.world == null) {
            resetInternal();
            hasLastSent = false;
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        long now = System.currentTimeMillis();

        if (!hasLastSent) {
            lastSentYaw = player.getYaw();
            lastSentPitch = player.getPitch();
            lastSentSprinting = player.isSprinting();
            hasLastSent = true;
        }

        updateAirborneAndRecritState(player, now);

        boolean breakingBlock = client.interactionManager != null && client.interactionManager.isBreakingBlock();
        boolean paused = now < teleportGraceUntilMs
                || client.currentScreen != null
                || breakingBlock
                || isUnsafeState(player)
                || player.isBlocking()
                || (cfg.impactPauseOnUse && (player.isUsingItem() || client.options.useKey.isPressed()));

        if (paused) {
            if (phase == Phase.TRACKING) {
                releaseToDecay(player, false, null);
            }
            return;
        }

        if (now < overrideCooldownUntilMs) {
            return;
        }

        updateTarget(client, player, cfg, now);
        if (activeTarget == null) {
            return;
        }

        // Отслеживаем реверс стрейфа цели для живой инерции руки
        double tvx = activeTarget.getX() - activeTarget.prevX;
        double tvz = activeTarget.getZ() - activeTarget.prevZ;
        if (activeTarget.getId() != trackedTargetId) {
            trackedTargetId = activeTarget.getId();
            prevTargetVx = tvx;
            prevTargetVz = tvz;
            strafeLagTicks = 0;
        } else {
            double dot = prevTargetVx * tvx + prevTargetVz * tvz;
            double prevSpdSq = prevTargetVx * prevTargetVx + prevTargetVz * prevTargetVz;
            if (prevSpdSq > 0.014 && dot < -0.002 && strafeLagTicks <= 0) {
                strafeLagTicks = 1 + RANDOM.nextInt(2); // 1-2 тика человеческой реакции
                lagVx = prevTargetVx;
                lagVz = prevTargetVz;
            } else if (strafeLagTicks > 0) {
                strafeLagTicks--;
            }
            prevTargetVx = tvx;
            prevTargetVz = tvz;
        }

        TargetTracker.setTarget(activeTarget);
        tryPerformCombatAction(client, player, activeTarget, cfg, now);
    }

    public static void tick(MinecraftClient client) {
        if (!enabled) return;
        if (client == null || client.player == null || client.world == null) {
            resetInternal();
            return;
        }
        long now = System.currentTimeMillis();
        if (now >= nextZoneShiftMs) {
            pickNextZone(now, false);
        }
        if (ignoredTarget != null && now >= ignoreUntilMs) {
            ignoredTarget = null;
        }
    }

    // ==================== ПОКАДРОВАЯ ДОВОДКА «ЖИВАЯ РУКА» (ZERO OVERSHOOT / SPIN) ====================

    public static void onRenderFrame(float tickDelta) {
        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.0005f, (nowNanos - lastFrameNanos) / 1_000_000_000.0f));
        lastFrameNanos = nowNanos;

        if (!enabled || SnowlessClient.CONFIG == null) {
            lastAppliedYawRate = 0.0f;
            lastAppliedPitchRate = 0.0f;
            return;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null || client.world == null || client.currentScreen != null) {
            lastAppliedYawRate = 0.0f;
            lastAppliedPitchRate = 0.0f;
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        long now = System.currentTimeMillis();
        if (now < teleportGraceUntilMs) {
            lastAppliedYawRate = 0.0f;
            lastAppliedPitchRate = 0.0f;
            return;
        }

        boolean offline = cfg.isImpactOfflinePreset();
        boolean funtime = cfg.isImpactFuntimePreset();

        if (phase == Phase.DECAYING) {
            float decay = (float) Math.exp(-22.0 * dt);
            lastAppliedYawRate *= decay;
            lastAppliedPitchRate *= decay;
            if (Math.abs(lastAppliedYawRate) < 3.0f && Math.abs(lastAppliedPitchRate) < 3.0f) {
                lastAppliedYawRate = 0.0f;
                lastAppliedPitchRate = 0.0f;
                phase = Phase.IDLE;
                return;
            }
            float stepY = MathHelper.clamp(lastAppliedYawRate * dt, -2.5f, 2.5f);
            float stepP = MathHelper.clamp(lastAppliedPitchRate * dt, -1.8f, 1.8f);
            applyVanillaGcdDelta(client, player, stepY, stepP, offline, funtime);
            return;
        }

        if (phase != Phase.TRACKING || activeTarget == null || !activeTarget.isAlive() || activeTarget.isRemoved()) {
            lastAppliedYawRate = 0.0f;
            lastAppliedPitchRate = 0.0f;
            phase = Phase.IDLE;
            return;
        }

        int reactionMs = offline ? 0 : cfg.getImpactReactionMs();
        if (now - lockStartMs < reactionMs) {
            return;
        }

        Vec3d eye = player.getCameraPosVec(tickDelta);
        double lx = MathHelper.lerp(tickDelta, activeTarget.prevX, activeTarget.getX()) - activeTarget.getX();
        double ly = MathHelper.lerp(tickDelta, activeTarget.prevY, activeTarget.getY()) - activeTarget.getY();
        double lz = MathHelper.lerp(tickDelta, activeTarget.prevZ, activeTarget.getZ()) - activeTarget.getZ();
        Box targetBox = activeTarget.getBoundingBox().offset(lx, ly, lz);

        double centerDx = ((targetBox.minX + targetBox.maxX) * 0.5) - eye.x;
        double centerDz = ((targetBox.minZ + targetBox.maxZ) * 0.5) - eye.z;
        double horizDist = Math.hypot(centerDx, centerDz);

        // Анти-вертолёт вплотную: если хитбоксы почти пересекаются, не крутим голову на 180°
        if (horizDist < 0.28) {
            lastAppliedYawRate = 0.0f;
            lastAppliedPitchRate = 0.0f;
            return;
        }

        float cd = player.getAttackCooldownProgress(0.5f);
        boolean strikeImminent = cd >= 0.78f || recritArmed || selfJumpArmed;

        Vec3d aim = computeAimPoint(eye, activeTarget, targetBox, horizDist, cfg, now, offline, funtime, strikeImminent);

        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.max(0.05, Math.sqrt(dx * dx + dz * dz));

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float desiredPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -88.5f, 88.5f);

        // Мягкий непрерывный микро-дрейф живой кисти ДО квантования в GCD
        double tSec = (now % 600000L) / 1000.0;
        if (!offline && cfg.impactOrganicNoise) {
            double yawDrift = funtime ? 0.42 : 0.50;
            double pitchDrift = funtime ? 0.52 : 0.60;
            desiredYaw += (float) (fbm1D(tSec * 1.55 + 4.3) * yawDrift);
            desiredPitch = MathHelper.clamp(desiredPitch + (float) (fbm1D(tSec * 1.35 + 19.8) * pitchDrift), -88.5f, 88.5f);
        }

        float errYaw = MathHelper.wrapDegrees(desiredYaw - player.getYaw());
        float errPitch = desiredPitch - player.getPitch();

        // Определяем, находится ли прицел уже на модельке противника
        double halfW = Math.max(0.20, (targetBox.maxX - targetBox.minX) * 0.5);
        float halfAngleW = (float) Math.toDegrees(Math.atan2(halfW * 0.82, horiz));
        boolean yawOnModel = Math.abs(errYaw) <= Math.max(3.0f, halfAngleW);

        double marginY = Math.min(0.16, (targetBox.maxY - targetBox.minY) * 0.16);
        float pTop = MathHelper.clamp((float) -Math.toDegrees(Math.atan2((targetBox.maxY - marginY) - eye.y, horiz)), -88.5f, 88.5f);
        float pBot = MathHelper.clamp((float) -Math.toDegrees(Math.atan2((targetBox.minY + marginY) - eye.y, horiz)), -88.5f, 88.5f);
        boolean pitchOnModel = player.getPitch() >= Math.min(pTop, pBot) && player.getPitch() <= Math.max(pTop, pBot);

        // Уступка ручной мыши игрока: никогда не боремся с движением твоей руки
        float yawYield = 1.0f;
        float pitchYield = 1.0f;
        if (!offline && (now - lastUserMoveMs) < 70L) {
            boolean opposingYaw = lastUserDx != 0.0 && Math.signum(lastUserDx) != Math.signum(errYaw);
            boolean opposingPitch = lastUserDy != 0.0 && Math.signum(lastUserDy) != Math.signum(errPitch);
            yawYield = opposingYaw ? 0.0f : 0.35f;
            pitchYield = opposingPitch ? 0.0f : 0.35f;
        }

        // Плавное анти-вертолётное гашение при сближении ближе 0.85 блока
        float closeYawDamp = 1.0f;
        if (horizDist < 0.85) {
            closeYawDamp = MathHelper.clamp((float) ((horizDist - 0.28) / 0.57), 0.14f, 1.0f);
        }

        float smooth = cfg.getImpactSmooth();
        float sens = cfg.getImpactSens();
        float rampDuration = funtime ? 75.0f : 95.0f;
        float lockRamp = offline ? 1.0f : MathHelper.clamp((now - lockStartMs - reactionMs) / rampDuration, 0.38f, 1.0f);
        float critBoost = strikeImminent ? 1.16f : 1.0f;
        float noiseMod = (!offline && cfg.impactOrganicNoise)
                ? (float) (1.0 + fbm1D(tSec * 1.95 + 11.7) * 0.11)
                : 1.0f;

        // Критически демпфированный коэффициент доводки (быстрый флик до модельки -> мягкое ведение по модельке)
        float yawStiff;
        float pitchStiff;
        if (offline) {
            yawStiff = 38.0f * sens;
            pitchStiff = 30.0f * sens;
        } else if (funtime) {
            // Пресет FunTime: быстро садится на модельку, внутри хитбокса ведёт живо как рука
            yawStiff = (yawOnModel ? (8.2f + smooth * 7.2f) : (14.5f + smooth * 13.5f)) * sens;
            pitchStiff = (pitchOnModel ? (4.8f + smooth * 4.4f) : (10.5f + smooth * 9.5f)) * sens;
        } else {
            yawStiff = (yawOnModel ? (6.2f + smooth * 6.8f) : (10.5f + smooth * 12.5f)) * sens;
            pitchStiff = (pitchOnModel ? (3.8f + smooth * 4.0f) : (8.0f + smooth * 9.0f)) * sens;
        }

        float effYawStiff = yawStiff * lockRamp * critBoost * noiseMod * yawYield * closeYawDamp;
        float effPitchStiff = pitchStiff * lockRamp * critBoost * noiseMod * pitchYield;

        // Экспоненциальное приближение: step строго <= err, поэтому перелёты и раскрутка исключены физически
        float factorYaw = 1.0f - (float) Math.exp(-effYawStiff * dt);
        float factorPitch = 1.0f - (float) Math.exp(-effPitchStiff * dt);

        float stepYaw = errYaw * MathHelper.clamp(factorYaw, 0.0f, 0.90f);
        float stepPitch = errPitch * MathHelper.clamp(factorPitch, 0.0f, 0.85f);

        // Потолок угловой скорости в градусах/сек для естественного профиля кисти
        float maxYawDegPerSec = (offline ? 900.0f : (funtime ? (290.0f + smooth * 290.0f) : (230.0f + smooth * 250.0f))) * sens * critBoost;
        float maxPitchDegPerSec = (offline ? 620.0f : (funtime ? (170.0f + smooth * 180.0f) : (135.0f + smooth * 155.0f))) * sens * critBoost;

        stepYaw = MathHelper.clamp(stepYaw, -maxYawDegPerSec * dt, maxYawDegPerSec * dt);
        stepPitch = MathHelper.clamp(stepPitch, -maxPitchDegPerSec * dt, maxPitchDegPerSec * dt);

        // Мягкая естественная дуга по вертикали при быстром горизонтальном флике (защита от AimPitchZero)
        if (!offline && cfg.impactOrganicNoise && Math.abs(stepYaw) > 0.35f && Math.abs(stepPitch) < 0.08f) {
            float arc = Math.abs(stepYaw) * 0.042f * wristArcSign;
            if (player.getPitch() > 80.0f) arc = -Math.abs(arc);
            else if (player.getPitch() < -80.0f) arc = Math.abs(arc);
            stepPitch += arc;
        }

        lastAppliedYawRate = stepYaw / dt;
        lastAppliedPitchRate = stepPitch / dt;

        applyVanillaGcdDelta(client, player, stepYaw, stepPitch, offline, funtime);
    }

    // ==================== ТРЕКИНГ ПАДЕНИЯ, АВТОКРИТА И ПЕРЕКРИТА ====================

    private static void updateAirborneAndRecritState(ClientPlayerEntity player, long now) {
        double velY = player.getVelocity().y;
        boolean onGround = player.isOnGround();

        // Фиксируем получение урона (учитываем рассинхрон пакетов урона и нокбэка при пинге)
        boolean freshHurt = player.hurtTime > prevHurtTime && player.hurtTime >= 5;
        if (freshHurt) {
            lastDamageMs = now;
            if (!onGround || velY > 0.04) {
                armRecrit(now);
            }
        }

        // Если пакет нокбэка (velocity) пришёл на 1-6 тиков позже пакета урона
        boolean knockbackLift = (now - lastDamageMs <= 340L) && (!onGround || velY > 0.05) && (velY > 0.04 || (velY - prevVelY) > 0.12);
        boolean midAirKnockRefresh = player.hurtTime > 0 && !onGround && (velY - prevVelY) > 0.14;
        if (knockbackLift || midAirKnockRefresh) {
            armRecrit(now);
        }

        if (!onGround && wasOnGround && velY > 0.15 && (now - lastDamageMs > 240L) && !recritArmed) {
            selfJumpArmed = true;
        }

        if (!canCritEnvironment(player)) {
            selfJumpArmed = false;
            recritArmed = false;
        } else if (onGround) {
            selfJumpArmed = false;
            if (now - lastDamageMs > 220L) {
                recritArmed = false;
            }
        } else if (recritArmed && (now - recritArmedMs > 1800L)) {
            recritArmed = false;
        }

        prevHurtTime = player.hurtTime;
        prevVelY = velY;
        wasOnGround = onGround;
    }

    private static void armRecrit(long now) {
        recritArmed = true;
        recritArmedMs = now;
        selfJumpArmed = false;
    }

    private static void tryPerformCombatAction(MinecraftClient client, ClientPlayerEntity player,
                                               LivingEntity target, SnowlessConfig cfg, long now) {
        if (client.interactionManager == null || target == null) return;
        if (player.isUsingItem() || player.isBlocking() || client.interactionManager.isBreakingBlock()) return;

        boolean offline = cfg.isImpactOfflinePreset();
        boolean canCritEnv = canCritEnvironment(player);
        boolean airborne = !player.isOnGround() && canCritEnv;
        double velY = player.getVelocity().y;
        boolean falling = airborne && player.fallDistance > 0.035f && velY < -0.02;
        boolean enteringFall = airborne && velY <= 0.08 && velY > -0.75;

        boolean wantRecrit = cfg.impactRecrit && recritArmed && airborne;
        boolean wantJumpCrit = cfg.impactAutoCrit && !wantRecrit && airborne;

        if (wantRecrit || wantJumpCrit) {
            managingCritThisTick = true;
        }

        double maxReach = computeSafeReach(player, target, offline, wantRecrit);
        double distToBox = Math.sqrt(eyeToBoxDistSq(player.getEyePos(), target.getBoundingBox()));

        // Кулдаун оружия: на сервере крит требует > 90% КД
        float cd = player.getAttackCooldownProgress(0.5f);
        float nextTickCd = player.getAttackCooldownProgress(1.5f);
        float baseCritCd = Math.max(0.905f, cfg.getImpactCritMinCd());
        float reqCritCd = offline ? baseCritCd : MathHelper.clamp(baseCritCd + jitteredCdBonus, 0.905f, 0.975f);

        // 1. Точечный 1-тиковый W-tap: сбрасываем спринт строго на входе в падение перед готовым КД
        //    (на следующем тике W уже не блокируется, держится только sprint=false до самого крита)
        if (cfg.impactSprintReset && (wantRecrit || wantJumpCrit) && distToBox <= maxReach + 0.85) {
            boolean readyNextTick = nextTickCd >= reqCritCd - 0.02f;
            if ((falling || enteringFall) && readyNextTick && target.hurtTime <= 3) {
                dropSprintForCrit = true;
            }
        }

        if (distToBox > maxReach) {
            return;
        }

        if (cd < reqCritCd) {
            return;
        }

        if (now - lastAttackMs < (offline ? 70L : 105L)) {
            return;
        }

        int maxHurtTime = (wantRecrit || (wantJumpCrit && falling)) ? 2 : 1;
        if (target.hurtTime > maxHurtTime) {
            return;
        }

        // Защита только от сильного телепорт-десинка (не режет быстрый флик)
        if (!offline) {
            float camDesync = (float) Math.hypot(
                    MathHelper.wrapDegrees(player.getYaw() - lastSentYaw),
                    player.getPitch() - lastSentPitch
            );
            if (camDesync > 28.0f) {
                return;
            }
        }

        // 2. Серверный рейкаст по реально отправленным на прошлом тике углам (без пережатия хитбокса)
        boolean rayHits = exactRayHitsOnlyTarget(
                client, player, target, lastSentYaw, lastSentPitch, maxReach + 0.06, cfg.impactWallCheck, offline
        );
        if (!rayHits) {
            return;
        }

        // ==================== ВЕТКА А: ПЕРЕКРИТ (широкое чистое окно падения) ====================
        if (wantRecrit) {
            if (!falling) {
                return;
            }
            if (cfg.impactSprintReset && (lastSentSprinting || player.isSprinting())) {
                dropSprintForCrit = true;
                return;
            }
            executeAttack(client, player, target, now);
            return;
        }

        // ==================== ВЕТКА Б: АВТОКРИТ В ПРЫЖКЕ (любой чистый тик падения) ====================
        if (wantJumpCrit) {
            if (!falling) {
                return;
            }
            if (cfg.impactSprintReset && (lastSentSprinting || player.isSprinting())) {
                dropSprintForCrit = true;
                return;
            }
            executeAttack(client, player, target, now);
            return;
        }

        // ==================== ВЕТКА В: АВТОКОМБО С ЗЕМЛИ ====================
        if (!cfg.impactAutoAttack) {
            return;
        }

        if (!offline && cfg.impactKnockbackPause && (now - lastDamageMs < 150L)) {
            return;
        }

        // Если игрок на земле и держит Пробел с чистым потолком — ждём прыжок ради крита
        if (cfg.impactAutoCrit && canCritEnv && player.isOnGround() && client.options.jumpKey.isPressed()) {
            boolean hasHeadroom = client.world.isSpaceEmpty(player, player.getBoundingBox().offset(0.0, 0.55, 0.0));
            if (hasHeadroom && !target.isTouchingWater()) {
                return;
            }
        }

        executeAttack(client, player, target, now);
    }

    private static void executeAttack(MinecraftClient client, ClientPlayerEntity player,
                                      LivingEntity target, long now) {
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        lastAttackMs = now;
        dropSprintForCrit = false;
        recritArmed = false;
        selfJumpArmed = false;
        wristArcSign = RANDOM.nextBoolean() ? 1.0f : -1.0f;
        pickNextZone(now, false);
        randomizeCdJitter();
    }

    // Безопасный рич под FunTime (не душит дистанцию на перекрите)
    private static double computeSafeReach(ClientPlayerEntity player, LivingEntity target, boolean offline, boolean isRecrit) {
        if (offline) return OFFLINE_MAX_REACH;
        if (isRecrit) return FUNTIME_BASE_REACH;

        Vec3d toTarget = target.getBoundingBox().getCenter().subtract(player.getEyePos());
        double len = toTarget.horizontalLength();
        if (len < 1.0E-4) return FUNTIME_BASE_REACH;

        double dirX = toTarget.x / len;
        double dirZ = toTarget.z / len;
        double tvx = target.getX() - target.prevX;
        double tvz = target.getZ() - target.prevZ;
        double radialAway = tvx * dirX + tvz * dirZ;

        double penalty = radialAway > 0.05 ? MathHelper.clamp((radialAway - 0.05) * 0.40, 0.0, 0.07) : 0.0;
        return FUNTIME_BASE_REACH - penalty;
    }

    private static void updateTarget(MinecraftClient client, ClientPlayerEntity player,
                                     SnowlessConfig cfg, long now) {
        double scanRange = cfg.getImpactRange();
        float maxFov = cfg.getImpactFov();

        if (activeTarget != null) {
            boolean keep = isValidTarget(player, activeTarget, cfg)
                    && eyeToBoxDistSq(player.getEyePos(), activeTarget.getBoundingBox()) <= (scanRange + 0.55) * (scanRange + 0.55)
                    && isWithinFov(player, activeTarget, maxFov + 22.0f);

            if (keep && cfg.impactWallCheck) {
                if (hasLineOfSight(client, player, activeTarget)) {
                    lastVisibleMs = now;
                } else if (now - lastVisibleMs > 240L) {
                    keep = false;
                }
            }
            if (!keep) {
                releaseToDecay(player, false, null);
            }
        }

        if (activeTarget == null) {
            LivingEntity best = findBestTarget(client, player, cfg, now);
            if (best != null) {
                activeTarget = best;
                phase = Phase.TRACKING;
                lockStartMs = now;
                lastVisibleMs = now;
                wristArcSign = RANDOM.nextBoolean() ? 1.0f : -1.0f;
                pickNextZone(now, true);
            }
        }
    }

    private static LivingEntity findBestTarget(MinecraftClient client, ClientPlayerEntity player,
                                               SnowlessConfig cfg, long now) {
        double scanRange = cfg.getImpactRange();
        double scanRangeSq = scanRange * scanRange;
        float maxFov = cfg.getImpactFov();
        Vec3d eye = player.getEyePos();

        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;

        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == ignoredTarget && now < ignoreUntilMs) continue;
            if (!isValidTarget(player, living, cfg)) continue;

            double distSq = eyeToBoxDistSq(eye, living.getBoundingBox());
            if (distSq > scanRangeSq) continue;

            float ang = angleToEntity(player, living);
            if (ang > maxFov) continue;

            if (cfg.impactWallCheck && !hasLineOfSight(client, player, living)) continue;

            double score = Math.sqrt(distSq) * 15.0 + ang * 0.55;
            if (living == preferredTarget && (now - lastManualAttackMs) < 4000L) {
                score -= 14.0;
            }
            if (score < bestScore) {
                bestScore = score;
                best = living;
            }
        }
        return best;
    }

    private static Vec3d computeAimPoint(Vec3d eye, LivingEntity target, Box curBox, double horizDist,
                                         SnowlessConfig cfg, long now, boolean offline, boolean funtime, boolean strikeImminent) {
        double halfW = Math.max(0.18, (curBox.maxX - curBox.minX) * 0.5);
        double h = Math.max(0.5, curBox.maxY - curBox.minY);
        double cx = (curBox.minX + curBox.maxX) * 0.5;
        double cz = (curBox.minZ + curBox.maxZ) * 0.5;

        double marginX = Math.min(0.10, halfW * 0.34);
        double marginY = Math.min(0.15, h * 0.15);

        // В упор (< 0.90 блока) целимся в ближайшую точку корпуса, чтобы исключить переворот на 180°
        if (horizDist < 0.90) {
            return new Vec3d(
                    MathHelper.clamp(eye.x, curBox.minX + marginX, curBox.maxX - marginX),
                    MathHelper.clamp(eye.y - 0.12, curBox.minY + marginY, curBox.maxY - marginY),
                    MathHelper.clamp(eye.z, curBox.minZ + marginX, curBox.maxZ - marginX)
            );
        }

        double leadScale = funtime ? 0.28 : 0.25;
        double leadX = MathHelper.clamp((target.getX() - target.prevX) * leadScale, -halfW * 0.35, halfW * 0.35);
        double leadZ = MathHelper.clamp((target.getZ() - target.prevZ) * leadScale, -halfW * 0.35, halfW * 0.35);

        // Естественный микро-пролёт по старому направлению стрейфа на 1-2 тика (отключается в момент удара)
        if (!offline && !strikeImminent && strafeLagTicks > 0) {
            leadX += MathHelper.clamp(lagVx * 0.45 * strafeLagTicks, -0.14, 0.14);
            leadZ += MathHelper.clamp(lagVz * 0.45 * strafeLagTicks, -0.14, 0.14);
        }

        curZoneSide += (dstZoneSide - curZoneSide) * 0.15;
        curZoneHeight += (dstZoneHeight - curZoneHeight) * 0.15;

        double dxC = cx - eye.x;
        double dzC = cz - eye.z;
        double horizC = Math.max(0.001, Math.hypot(dxC, dzC));
        double rightX = -dzC / horizC;
        double rightZ = dxC / horizC;

        double tSec = (now % 600000L) / 1000.0;
        double noiseSide = (!offline && cfg.impactOrganicNoise) ? fbm1D(tSec * 1.35 + 5.1) * halfW * 0.14 : 0.0;
        double noiseVert = (!offline && cfg.impactOrganicNoise) ? fbm1D(tSec * 1.10 + 23.7) * h * 0.045 : 0.0;

        double closestX = MathHelper.clamp(eye.x, curBox.minX + marginX, curBox.maxX - marginX);
        double closestZ = MathHelper.clamp(eye.z, curBox.minZ + marginX, curBox.maxZ - marginX);

        double driftX = MathHelper.clamp(cx + leadX + rightX * (halfW * curZoneSide + noiseSide),
                curBox.minX + marginX, curBox.maxX - marginX);
        double driftZ = MathHelper.clamp(cz + leadZ + rightZ * (halfW * curZoneSide + noiseSide),
                curBox.minZ + marginX, curBox.maxZ - marginX);

        double centerWeight = offline ? 1.0 : (funtime ? 0.68 : 0.58);
        double ax = MathHelper.lerp(centerWeight, closestX, driftX);
        double az = MathHelper.lerp(centerWeight, closestZ, driftZ);

        double clampedEyeY = MathHelper.clamp(eye.y, curBox.minY + marginY, curBox.maxY - marginY);
        double targetY = curBox.minY + h * (offline ? 0.62 : curZoneHeight);
        double ay = MathHelper.clamp(
                MathHelper.lerp(offline ? 0.72 : (funtime ? 0.54 : 0.45), clampedEyeY, targetY) + noiseVert,
                curBox.minY + marginY, curBox.maxY - marginY
        );

        return new Vec3d(ax, ay, az);
    }

    // Точный ванильный GCD (0.6F / 0.2F / 0.15F) + потиковый лимит скорости под FunTime
    private static void applyVanillaGcdDelta(MinecraftClient client, ClientPlayerEntity player,
                                             float dYawDeg, float dPitchDeg, boolean offline, boolean funtime) {
        if (!Float.isFinite(dYawDeg) || !Float.isFinite(dPitchDeg)) return;

        SnowlessConfig cfg = SnowlessClient.CONFIG;
        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.82f;

        float maxTickYaw = offline ? 65.0f : (funtime ? (20.0f + smooth * 12.0f) : (16.0f + smooth * 12.0f));
        float maxTickPitch = offline ? 42.0f : (funtime ? (11.0f + smooth * 7.0f) : (9.0f + smooth * 6.0f));

        float remainYawBudget = Math.max(0.0f, maxTickYaw - Math.abs(tickYawApplied));
        float remainPitchBudget = Math.max(0.0f, maxTickPitch - Math.abs(tickPitchApplied));

        dYawDeg = MathHelper.clamp(dYawDeg, -remainYawBudget, remainYawBudget);
        dPitchDeg = MathHelper.clamp(dPitchDeg, -remainPitchBudget, remainPitchBudget);

        double mouseMult = getVanillaMouseMult(client);
        double gcdDeg = Math.max(1.0E-4, mouseMult * (double) 0.15F);

        remCountsX += dYawDeg / gcdDeg;
        remCountsY += dPitchDeg / gcdDeg;

        long countsX = Math.round(remCountsX);
        long countsY = Math.round(remCountsY);

        remCountsX = MathHelper.clamp(remCountsX - countsX, -1.0, 1.0);
        remCountsY = MathHelper.clamp(remCountsY - countsY, -1.0, 1.0);

        if (countsX == 0L && countsY == 0L) return;

        double cursorDx = countsX * mouseMult;
        double cursorDy = countsY * mouseMult;

        tickYawApplied += (float) cursorDx * 0.15F;
        tickPitchApplied += (float) cursorDy * 0.15F;

        applyingRotation = true;
        try {
            player.changeLookDirection(cursorDx, cursorDy);
        } finally {
            applyingRotation = false;
        }
    }

    private static double getVanillaMouseMult(MinecraftClient client) {
        double sens = (client != null && client.options != null)
                ? client.options.getMouseSensitivity().getValue() : 0.5;
        double f = sens * (double) 0.6F + (double) 0.2F;
        return f * f * f * 8.0;
    }

    private static boolean exactRayHitsOnlyTarget(MinecraftClient client, ClientPlayerEntity player, LivingEntity target,
                                                  float yaw, float pitch, double maxRange,
                                                  boolean checkBlocks, boolean offline) {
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

        if (target.getBoundingBox().contains(eye)) {
            return true;
        }

        double margin = offline ? 0.02 : -0.012;
        Box targetBox = target.getBoundingBox().expand(margin, margin, margin);
        Optional<Vec3d> hit = targetBox.raycast(eye, end);
        if (hit.isEmpty()) return false;

        double targetDistSq = eye.squaredDistanceTo(hit.get());
        if (targetDistSq > maxDistSq) return false;

        Box search = new Box(eye, hit.get()).expand(0.35);
        for (Entity other : client.world.getOtherEntities(player, search, e -> !e.isSpectator() && e.canHit())) {
            if (other == target || other instanceof ArmorStandEntity) continue;
            Optional<Vec3d> otherHit = other.getBoundingBox().expand(other.getTargetingMargin()).raycast(eye, hit.get());
            if (otherHit.isPresent() && eye.squaredDistanceTo(otherHit.get()) < targetDistSq - 0.01) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasLineOfSight(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
        Vec3d eye = player.getEyePos();
        Box box = target.getBoundingBox();
        double cx = (box.minX + box.maxX) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;
        double h = box.maxY - box.minY;

        double[] heights = {0.82, 0.52, 0.24};
        for (double r : heights) {
            Vec3d pt = new Vec3d(cx, box.minY + h * r, cz);
            BlockHitResult hit = client.world.raycast(new RaycastContext(
                    eye, pt, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
            ));
            if (hit.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    private static boolean canCritEnvironment(ClientPlayerEntity player) {
        return !player.isClimbing()
                && !player.isTouchingWater()
                && !player.isInLava()
                && !player.hasVehicle()
                && !player.getAbilities().flying
                && !player.hasStatusEffect(StatusEffects.BLINDNESS);
    }

    private static boolean isUnsafeState(ClientPlayerEntity player) {
        return !player.isAlive()
                || player.isSpectator()
                || player.isGliding()
                || player.isSwimming()
                || player.isClimbing()
                || player.hasVehicle();
    }

    private static boolean isValidTarget(ClientPlayerEntity player, LivingEntity entity, SnowlessConfig cfg) {
        if (player == null || entity == null || entity == player) return false;
        if (!entity.isAlive() || entity.isRemoved() || entity instanceof ArmorStandEntity) return false;

        if (entity instanceof MobEntity) {
            return cfg != null && cfg.impactTargetMobs;
        }
        if (!(entity instanceof PlayerEntity p)) return false;
        if (p.isCreative() || p.isSpectator() || p.isInvulnerable()) return false;

        if (cfg != null && (!cfg.impactAntiBot || cfg.isImpactOfflinePreset())) {
            return true;
        }

        if (p.getUuid().version() == 2) return false;
        String rawName = p.getGameProfile() != null ? p.getGameProfile().getName() : "";
        if (rawName == null || rawName.isEmpty() || !VALID_MC_NAME.matcher(rawName).matches()) return false;
        if (rawName.startsWith("CIT-") || rawName.startsWith("[NPC]")) return false;
        if (player.getGameProfile() != null && rawName.equalsIgnoreCase(player.getGameProfile().getName())) return false;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && !mc.isInSingleplayer()) {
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
                boolean hasEquip = !p.getMainHandStack().isEmpty() || !p.getOffHandStack().isEmpty();
                if (!hasEquip) {
                    for (ItemStack armor : p.getArmorItems()) {
                        if (!armor.isEmpty()) { hasEquip = true; break; }
                    }
                }
                if (!hasEquip && (!p.isOnGround() || p.age < 60)) return false;
            }

            if (mc.getNetworkHandler() != null) {
                PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(p.getUuid());
                // Не выкидываем реальных игроков на аренах со скрытым Tab, режем только свежих парящих ботов над головой
                if (entry == null && p.age < 20 && p.getY() > player.getY() + 1.6 && !p.isOnGround()) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isWithinFov(ClientPlayerEntity player, LivingEntity target, float maxFov) {
        return maxFov >= 179.0f || angleToEntity(player, target) <= maxFov;
    }

    private static float angleToEntity(ClientPlayerEntity player, LivingEntity target) {
        Vec3d eye = player.getEyePos();
        Vec3d c = target.getBoundingBox().getCenter();
        double dx = c.x - eye.x;
        double dy = c.y - eye.y;
        double dz = c.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1.0E-4) return 0.0f;

        float ty = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float tp = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        float dyaw = Math.abs(MathHelper.wrapDegrees(ty - player.getYaw()));
        float dpitch = Math.abs(tp - player.getPitch());
        return (float) Math.hypot(dyaw, dpitch);
    }

    private static double eyeToBoxDistSq(Vec3d eye, Box box) {
        double cx = MathHelper.clamp(eye.x, box.minX, box.maxX);
        double cy = MathHelper.clamp(eye.y, box.minY, box.maxY);
        double cz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
        return eye.squaredDistanceTo(cx, cy, cz);
    }

    private static void pickNextZone(long now, boolean init) {
        int next = init ? 0 : RANDOM.nextInt(AIM_ZONES.length);
        if (!init && next == zoneIdx) {
            next = (next + 1 + RANDOM.nextInt(AIM_ZONES.length - 1)) % AIM_ZONES.length;
        }
        zoneIdx = next;
        dstZoneSide = MathHelper.clamp(AIM_ZONES[next][0] + RANDOM.nextGaussian() * 0.05, -0.32, 0.32);
        dstZoneHeight = MathHelper.clamp(AIM_ZONES[next][1] + RANDOM.nextGaussian() * 0.04, 0.44, 0.78);
        if (init) {
            curZoneSide = dstZoneSide;
            curZoneHeight = dstZoneHeight;
        }
        nextZoneShiftMs = now + 290L + RANDOM.nextInt(260);
    }

    private static void randomizeCdJitter() {
        jitteredCdBonus = (float) MathHelper.clamp(RANDOM.nextGaussian() * 0.012, -0.010, 0.025);
    }

    private static void resetInternal() {
        phase = Phase.IDLE;
        activeTarget = null;
        ignoredTarget = null;
        trackedTargetId = -1;
        strafeLagTicks = 0;
        lastAppliedYawRate = 0.0f;
        lastAppliedPitchRate = 0.0f;
        remCountsX = 0.0;
        remCountsY = 0.0;
        tickYawApplied = 0.0f;
        tickPitchApplied = 0.0f;
        userMoveAccum = 0.0;
        dropSprintForCrit = false;
        managingCritThisTick = false;
        selfJumpArmed = false;
        recritArmed = false;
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
}