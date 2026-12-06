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
import net.minecraft.world.GameMode;
import net.minecraft.world.RaycastContext;

import java.util.Optional;
import java.util.Random;
import java.util.regex.Pattern;

public final class ImpactModeController {
    private enum Phase { IDLE, TRACKING, DECAYING }

    private static final Pattern VALID_MC_NAME = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");
    private static final Random RANDOM = new Random();

    // Базовые лимиты дистанции: FunTime (с учётом лаг-компенсации GrimAC) vs Офлайн
    private static final double FUNTIME_BASE_REACH = 2.86;
    private static final double OFFLINE_MAX_REACH = 3.00;
    private static final long TELEPORT_GRACE_MS = 220L;

    // Смещения зон внутри торса для живого мультипоинта
    private static final double[][] AIM_ZONES = {
            {  0.00, 0.65 },
            { -0.26, 0.62 },
            {  0.26, 0.62 },
            { -0.19, 0.51 },
            {  0.19, 0.51 },
            {  0.04, 0.73 }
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

    // Последнее подтверждённое сервером состояние (из sendMovementPackets TAIL)
    private static float lastSentYaw = 0.0f;
    private static float lastSentPitch = 0.0f;
    private static boolean lastSentSprinting = false;
    private static boolean hasLastSent = false;

    // Плавное наведение с потиковым бюджетом и точным ванильным GCD
    private static float curYawRate = 0.0f;
    private static float curPitchRate = 0.0f;
    private static double remCountsX = 0.0;
    private static double remCountsY = 0.0;
    private static float tickYawApplied = 0.0f;
    private static float tickPitchApplied = 0.0f;
    private static long lastFrameNanos = System.nanoTime();
    private static long lockStartMs = 0L;
    private static long lastVisibleMs = 0L;

    // Отслеживание ручного движения мыши игрока (уступка + срыв)
    private static double userMoveAccum = 0.0;
    private static double lastUserDx = 0.0;
    private static double lastUserDy = 0.0;
    private static long lastUserMoveMs = 0L;
    private static long overrideCooldownUntilMs = 0L;

    // Мультипоинт дрейф
    private static int zoneIdx = 0;
    private static double curZoneSide = 0.0;
    private static double curZoneHeight = 0.64;
    private static double dstZoneSide = 0.0;
    private static double dstZoneHeight = 0.64;
    private static long nextZoneShiftMs = 0L;

    // Боевой тайминг, автокрит и перекрит (откидывание)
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
    private static boolean recritApexPassed = false;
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
        dropSprintForCrit = false;
        managingCritThisTick = false;
        if (setOverrideCooldown) {
            overrideCooldownUntilMs = System.currentTimeMillis() + 360L;
        }
        if (nextIgnore != null) {
            ignoredTarget = nextIgnore;
            ignoreUntilMs = System.currentTimeMillis() + 650L;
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
        recritArmed = false;
        recritApexPassed = false;
        selfJumpArmed = false;
        randomizeCdJitter();
    }

    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!enabled || SnowlessClient.CONFIG == null) return false;
        long now = System.currentTimeMillis();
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

    // Вызывается в START_CLIENT_TICK (до handleInputEvents и sendMovementPackets -> без Post-флага GrimAC)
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

    // Плавная доводка с потиковым бюджетом, уступкой ручной мыши и точным ванильным GCD
    public static void onRenderFrame(float tickDelta) {
        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.0005f, (nowNanos - lastFrameNanos) / 1_000_000_000.0f));
        lastFrameNanos = nowNanos;

        if (!enabled || SnowlessClient.CONFIG == null) {
            curYawRate = 0.0f;
            curPitchRate = 0.0f;
            return;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null || client.world == null || client.currentScreen != null) {
            curYawRate = 0.0f;
            curPitchRate = 0.0f;
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        long now = System.currentTimeMillis();
        if (now < teleportGraceUntilMs) {
            curYawRate = 0.0f;
            curPitchRate = 0.0f;
            return;
        }

        boolean offline = cfg.isImpactOfflinePreset();

        if (phase == Phase.DECAYING) {
            float decay = (float) Math.exp(-15.0 * dt);
            curYawRate *= decay;
            curPitchRate *= decay;
            if (Math.abs(curYawRate) < 1.0f && Math.abs(curPitchRate) < 1.0f) {
                curYawRate = 0.0f;
                curPitchRate = 0.0f;
                phase = Phase.IDLE;
                return;
            }
            applyVanillaGcdDelta(client, player, curYawRate * dt, curPitchRate * dt, offline);
            return;
        }

        if (phase != Phase.TRACKING || activeTarget == null || !activeTarget.isAlive() || activeTarget.isRemoved()) {
            curYawRate = 0.0f;
            curPitchRate = 0.0f;
            phase = Phase.IDLE;
            return;
        }

        int reactionMs = offline ? 0 : cfg.getImpactReactionMs();
        if (now - lockStartMs < reactionMs) {
            return;
        }

        Vec3d eye = player.getCameraPosVec(tickDelta);
        Vec3d aim = computeAimPoint(eye, activeTarget, tickDelta, cfg, now, offline);

        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.max(1.0E-4, Math.sqrt(dx * dx + dz * dz));

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float desiredPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -89.2f, 89.2f);

        // Органический микро-дрейф в градусах ДО квантования (исключает плоский 0 по Pitch и синтетику ±1 GCD)
        double tSec = (now % 600000L) / 1000.0;
        if (!offline && cfg.impactOrganicNoise) {
            desiredYaw += (float) (fbm1D(tSec * 1.65 + 4.3) * 0.55);
            desiredPitch = MathHelper.clamp(desiredPitch + (float) (fbm1D(tSec * 1.40 + 19.8) * 0.65), -89.2f, 89.2f);
        }

        float errYaw = MathHelper.wrapDegrees(desiredYaw - player.getYaw());
        float errPitch = desiredPitch - player.getPitch();

        // Мягкое снижение гейна по вертикали внутри торса (без жёсткого обнуления errPitch)
        Box targetBox = activeTarget.getBoundingBox();
        float marginY = (float) Math.min(0.16, (targetBox.maxY - targetBox.minY) * 0.16);
        float pTop = MathHelper.clamp((float) -Math.toDegrees(Math.atan2((targetBox.maxY - marginY) - eye.y, horiz)), -89.2f, 89.2f);
        float pBot = MathHelper.clamp((float) -Math.toDegrees(Math.atan2((targetBox.minY + marginY) - eye.y, horiz)), -89.2f, 89.2f);
        boolean pitchInside = player.getPitch() >= Math.min(pTop, pBot) && player.getPitch() <= Math.max(pTop, pBot);

        // Уступка ручной мыши игрока: не боремся с рукой и не рисуем пилу в графике углов
        float yawYield = 1.0f;
        float pitchYield = 1.0f;
        if (!offline && (now - lastUserMoveMs) < 75L) {
            boolean opposingYaw = lastUserDx != 0.0 && Math.signum(lastUserDx) != Math.signum(errYaw);
            boolean opposingPitch = lastUserDy != 0.0 && Math.signum(lastUserDy) != Math.signum(errPitch);
            yawYield = opposingYaw ? 0.0f : 0.30f;
            pitchYield = opposingPitch ? 0.0f : 0.30f;
        }

        float smooth = cfg.getImpactSmooth();
        float sens = cfg.getImpactSens();
        float lockRamp = offline ? 1.0f : MathHelper.clamp((now - lockStartMs - reactionMs) / 105.0f, 0.32f, 1.0f);
        float critBoost = (recritArmed || selfJumpArmed) ? 1.14f : 1.0f;
        float noiseMod = (!offline && cfg.impactOrganicNoise)
                ? (float) (1.0 + fbm1D(tSec * 2.05 + 11.7) * 0.13)
                : 1.0f;

        // Плавное торможение около цели (убирает искусственный клифф-стоп на краю хитбокса)
        float closeBrakeYaw = offline ? 1.0f : MathHelper.clamp(Math.abs(errYaw) / 4.2f, 0.32f, 1.0f);
        float closeBrakePitch = offline ? 1.0f : MathHelper.clamp(Math.abs(errPitch) / 3.6f, 0.28f, 1.0f);

        float maxYawSpeed = (offline ? 720.0f : (210.0f + smooth * 260.0f)) * sens * critBoost;
        float maxPitchSpeed = (offline ? 500.0f : (125.0f + smooth * 165.0f)) * sens * critBoost;

        float yawGain = (offline ? 24.0f : (6.8f + smooth * 12.2f)) * sens * lockRamp * critBoost * noiseMod * closeBrakeYaw * yawYield;
        float basePitchGain = pitchInside ? (2.6f + smooth * 4.2f) : (6.0f + smooth * 9.5f);
        float pitchGain = (offline ? 20.0f : basePitchGain) * sens * lockRamp * critBoost * noiseMod * closeBrakePitch * pitchYield;

        float wantYawRate = MathHelper.clamp(errYaw * yawGain, -maxYawSpeed, maxYawSpeed);
        float wantPitchRate = MathHelper.clamp(errPitch * pitchGain, -maxPitchSpeed, maxPitchSpeed);

        // Ограничение углового ускорения (плавная S-кривая)
        float maxYawAccel = offline ? 6000.0f : (1300.0f + smooth * 1950.0f) * sens;
        float maxPitchAccel = offline ? 4400.0f : (920.0f + smooth * 1400.0f) * sens;

        curYawRate += MathHelper.clamp(wantYawRate - curYawRate, -maxYawAccel * dt, maxYawAccel * dt);
        curPitchRate += MathHelper.clamp(wantPitchRate - curPitchRate, -maxPitchAccel * dt, maxPitchAccel * dt);

        // Лёгкая естественная дуга кисти при быстром развороте по горизонтали
        if (!offline && cfg.impactOrganicNoise && Math.abs(curYawRate) > 38.0f) {
            curPitchRate += Math.abs(curYawRate) * 0.036f * (float) fbm1D(tSec * 1.75 + zoneIdx * 2.9);
        }

        applyVanillaGcdDelta(client, player, curYawRate * dt, curPitchRate * dt, offline);
    }

    private static void updateAirborneAndRecritState(ClientPlayerEntity player, long now) {
        double velY = player.getVelocity().y;
        boolean onGround = player.isOnGround();

        boolean freshHurt = player.hurtTime > prevHurtTime && player.hurtTime >= 5;
        if (freshHurt) {
            lastDamageMs = now;
            if (!onGround || velY > 0.04) {
                armRecrit(velY, now);
            }
        }

        boolean velocitySpikeAfterHit = (now - lastDamageMs <= 260L) && !onGround && (velY > 0.04 || (velY - prevVelY) > 0.16);
        boolean midAirKnockRefresh = player.hurtTime > 0 && !onGround && (velY - prevVelY) > 0.18;
        if (velocitySpikeAfterHit || midAirKnockRefresh) {
            if (!recritArmed || (velY - prevVelY) > 0.18) {
                armRecrit(velY, now);
            }
        }

        if (recritArmed && velY <= 0.02) {
            recritApexPassed = true;
        }

        if (!onGround && wasOnGround && velY > 0.18 && (now - lastDamageMs > 220L) && !recritArmed) {
            selfJumpArmed = true;
        }

        if (!canCritEnvironment(player)) {
            selfJumpArmed = false;
            recritArmed = false;
            recritApexPassed = false;
        } else if (onGround) {
            selfJumpArmed = false;
            if (now - lastDamageMs > 160L) {
                recritArmed = false;
                recritApexPassed = false;
            }
        } else if (recritArmed && (now - recritArmedMs > 1650L)) {
            recritArmed = false;
            recritApexPassed = false;
        }

        prevHurtTime = player.hurtTime;
        prevVelY = velY;
        wasOnGround = onGround;
    }

    private static void armRecrit(double velY, long now) {
        recritArmed = true;
        recritApexPassed = velY <= 0.0;
        recritArmedMs = now;
        selfJumpArmed = false;
    }

    private static void tryPerformCombatAction(MinecraftClient client, ClientPlayerEntity player,
                                               LivingEntity target, SnowlessConfig cfg, long now) {
        if (client.interactionManager == null || target == null) return;
        if (player.isUsingItem() || player.isBlocking() || client.interactionManager.isBreakingBlock()) return;

        boolean offline = cfg.isImpactOfflinePreset();
        double maxReach = computeSafeReach(player, target, offline);
        double distToBox = Math.sqrt(eyeToBoxDistSq(player.getEyePos(), target.getBoundingBox()));

        // Строгий кулдаун (baseTime = 0.0f — без опережения серверного тика)
        float cd = player.getAttackCooldownProgress(0.0f);
        float baseCritCd = Math.max(0.905f, cfg.getImpactCritMinCd());
        float reqCritCd = offline ? baseCritCd : MathHelper.clamp(baseCritCd + jitteredCdBonus, 0.905f, 0.995f);

        boolean canCritEnv = canCritEnvironment(player);
        boolean airborne = !player.isOnGround() && canCritEnv;
        double velY = player.getVelocity().y;
        boolean falling = player.fallDistance > 0.025f && velY < -0.025;

        boolean wantRecrit = cfg.impactRecrit && recritArmed && airborne;
        boolean wantJumpCrit = cfg.impactAutoCrit && !wantRecrit && airborne;

        if (wantRecrit || wantJumpCrit) {
            managingCritThisTick = true;
        }

        // 1. Заблаговременный 1-тиковый W-tap перед посадкой (завершается за 1-3 тика до удара)
        if (cfg.impactSprintReset && (wantRecrit || wantJumpCrit) && distToBox <= maxReach + 1.65) {
            boolean readyToDrop = velY <= (wantRecrit ? 0.30 : 0.26);
            boolean cdWillBeReady = cd >= (wantRecrit ? 0.45f : 0.52f);
            if (readyToDrop && cdWillBeReady) {
                dropSprintForCrit = true;
            }
        }

        // 2. Жёсткая проверка КД: пока кулдаун не восстановился, удар запрещён
        if (cd < reqCritCd) {
            return;
        }

        if (now - lastAttackMs < (offline ? 80L : 118L)) {
            return;
        }

        if (target.hurtTime > (offline ? 1 : 2)) {
            return;
        }

        // Проверка синхронности клиентской камеры и последнего отправленного пакета (против десинк-ударов)
        if (!offline) {
            float camDesync = (float) Math.hypot(
                    MathHelper.wrapDegrees(player.getYaw() - lastSentYaw),
                    player.getPitch() - lastSentPitch
            );
            if (camDesync > 14.0f) {
                return;
            }
        }

        // 3. Строгий серверный рейкаст по последним отправленным углам (lastSentYaw/Pitch)
        boolean rayHits = exactRayHitsOnlyTarget(
                client, player, target, lastSentYaw, lastSentPitch, maxReach, cfg.impactWallCheck, offline
        );
        if (!rayHits) {
            return;
        }

        // ==================== ВЕТКА А: ПЕРЕКРИТ (после откидывания, при приземлении) ====================
        if (wantRecrit) {
            if (!recritApexPassed || !falling) {
                return;
            }

            int ticksToGround = predictTicksToGround(client, player, 4);
            boolean landingTiming = (ticksToGround <= 1)
                    || (ticksToGround == 2 && distToBox >= maxReach - 0.34)
                    || (ticksToGround > 4 && player.fallDistance >= 0.42f);

            if (!landingTiming) {
                return;
            }

            // Не тратим КД на некритовый спринт-удар, если сервер ещё видит спринт
            if (cfg.impactSprintReset && (lastSentSprinting || player.isSprinting())) {
                dropSprintForCrit = true;
                return;
            }

            executeAttack(client, player, target, now);
            return;
        }

        // ==================== ВЕТКА Б: АВТОКРИТ (свой прыжок, в тайминг приземления) ====================
        if (wantJumpCrit) {
            if (!falling) {
                return;
            }

            int ticksToGround = predictTicksToGround(client, player, 4);
            boolean landingTiming = (ticksToGround <= 1)
                    || (ticksToGround == 2 && distToBox >= maxReach - 0.32)
                    || (ticksToGround > 4 && player.fallDistance >= 0.48f);

            if (!landingTiming) {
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

        if (!offline && cfg.impactKnockbackPause && (now - lastDamageMs < 175L)) {
            return;
        }

        if (cfg.impactAutoCrit && canCritEnv && player.isOnGround() && client.options.jumpKey.isPressed()) {
            boolean hasHeadroom = client.world.isSpaceEmpty(player, player.getBoundingBox().offset(0.0, 0.6, 0.0));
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
        recritArmed = false;
        recritApexPassed = false;
        selfJumpArmed = false;
        pickNextZone(now, false);
        randomizeCdJitter();
    }

    // Динамический reach под FunTime: сужаем на отбегающей цели, чтобы пинг не давал GrimAC Reach
    private static double computeSafeReach(ClientPlayerEntity player, LivingEntity target, boolean offline) {
        if (offline) return OFFLINE_MAX_REACH;

        Vec3d toTarget = target.getBoundingBox().getCenter().subtract(player.getEyePos());
        double len = toTarget.horizontalLength();
        if (len < 1.0E-4) return FUNTIME_BASE_REACH;

        double dirX = toTarget.x / len;
        double dirZ = toTarget.z / len;
        double tvx = target.getX() - target.prevX;
        double tvz = target.getZ() - target.prevZ;
        double radialAway = tvx * dirX + tvz * dirZ;

        double penalty = radialAway > 0.02 ? MathHelper.clamp(radialAway * 0.55, 0.0, 0.14) : 0.0;
        return FUNTIME_BASE_REACH - penalty;
    }

    private static void updateTarget(MinecraftClient client, ClientPlayerEntity player,
                                     SnowlessConfig cfg, long now) {
        double scanRange = cfg.getImpactRange();
        float maxFov = cfg.getImpactFov();

        if (activeTarget != null) {
            boolean keep = isValidTarget(player, activeTarget, cfg)
                    && eyeToBoxDistSq(player.getEyePos(), activeTarget.getBoundingBox()) <= (scanRange + 0.55) * (scanRange + 0.55)
                    && isWithinFov(player, activeTarget, maxFov + 18.0f);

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

            double score = Math.sqrt(distSq) * 16.0 + ang * 0.55;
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

    private static Vec3d computeAimPoint(Vec3d eye, LivingEntity target, float tickDelta,
                                         SnowlessConfig cfg, long now, boolean offline) {
        double lx = MathHelper.lerp(tickDelta, target.prevX, target.getX()) - target.getX();
        double ly = MathHelper.lerp(tickDelta, target.prevY, target.getY()) - target.getY();
        double lz = MathHelper.lerp(tickDelta, target.prevZ, target.getZ()) - target.getZ();

        Box curBox = target.getBoundingBox().offset(lx, ly, lz);
        double halfW = Math.max(0.18, (curBox.maxX - curBox.minX) * 0.5);
        double h = Math.max(0.5, curBox.maxY - curBox.minY);
        double cx = (curBox.minX + curBox.maxX) * 0.5;
        double cz = (curBox.minZ + curBox.maxZ) * 0.5;

        // Аккуратное упреждение (0.30 тика), жёстко зажатое внутри текущего хитбокса против A-D спама
        double leadX = MathHelper.clamp((target.getX() - target.prevX) * 0.30, -halfW * 0.35, halfW * 0.35);
        double leadZ = MathHelper.clamp((target.getZ() - target.prevZ) * 0.30, -halfW * 0.35, halfW * 0.35);

        curZoneSide += (dstZoneSide - curZoneSide) * 0.14;
        curZoneHeight += (dstZoneHeight - curZoneHeight) * 0.14;

        double dxC = cx - eye.x;
        double dzC = cz - eye.z;
        double horizC = Math.max(0.001, Math.hypot(dxC, dzC));
        double rightX = -dzC / horizC;
        double rightZ = dxC / horizC;

        double tSec = (now % 600000L) / 1000.0;
        double noiseSide = (!offline && cfg.impactOrganicNoise) ? fbm1D(tSec * 1.30 + 5.1) * halfW * 0.12 : 0.0;
        double noiseVert = (!offline && cfg.impactOrganicNoise) ? fbm1D(tSec * 1.05 + 23.7) * h * 0.04 : 0.0;

        double marginX = Math.min(0.12, halfW * 0.38);
        double marginY = Math.min(0.15, h * 0.15);

        double closestX = MathHelper.clamp(eye.x, curBox.minX + marginX, curBox.maxX - marginX);
        double closestZ = MathHelper.clamp(eye.z, curBox.minZ + marginX, curBox.maxZ - marginX);

        double driftX = MathHelper.clamp(cx + leadX + rightX * (halfW * curZoneSide + noiseSide),
                curBox.minX + marginX, curBox.maxX - marginX);
        double driftZ = MathHelper.clamp(cz + leadZ + rightZ * (halfW * curZoneSide + noiseSide),
                curBox.minZ + marginX, curBox.maxZ - marginX);

        double ax = offline ? MathHelper.clamp(cx + leadX, curBox.minX + marginX, curBox.maxX - marginX)
                : MathHelper.lerp(0.56, closestX, driftX);
        double az = offline ? MathHelper.clamp(cz + leadZ, curBox.minZ + marginX, curBox.maxZ - marginX)
                : MathHelper.lerp(0.56, closestZ, driftZ);

        double clampedEyeY = MathHelper.clamp(eye.y, curBox.minY + marginY, curBox.maxY - marginY);
        double targetY = curBox.minY + h * (offline ? 0.62 : curZoneHeight);
        double ay = MathHelper.clamp(
                MathHelper.lerp(offline ? 0.70 : 0.42, clampedEyeY, targetY) + noiseVert,
                curBox.minY + marginY, curBox.maxY - marginY
        );

        return new Vec3d(ax, ay, az);
    }

    // Точный ванильный GCD (0.6F / 0.2F / 0.15F) + потиковый потолок угловой скорости
    private static void applyVanillaGcdDelta(MinecraftClient client, ClientPlayerEntity player,
                                             float dYawDeg, float dPitchDeg, boolean offline) {
        if (!Float.isFinite(dYawDeg) || !Float.isFinite(dPitchDeg)) return;

        SnowlessConfig cfg = SnowlessClient.CONFIG;
        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.74f;

        float maxTickYaw = offline ? 60.0f : (16.0f + smooth * 12.0f);
        float maxTickPitch = offline ? 40.0f : (8.0f + smooth * 6.0f);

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

        remCountsX = MathHelper.clamp(remCountsX - countsX, -1.25, 1.25);
        remCountsY = MathHelper.clamp(remCountsY - countsY, -1.25, 1.25);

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

    // Точное повторение формулы net.minecraft.client.Mouse.updateMouse() в 1.21.4
    private static double getVanillaMouseMult(MinecraftClient client) {
        double sens = (client != null && client.options != null)
                ? client.options.getMouseSensitivity().getValue() : 0.5;
        double f = sens * (double) 0.6F + (double) 0.2F;
        return f * f * f * 8.0;
    }

    private static int predictTicksToGround(MinecraftClient client, ClientPlayerEntity player, int maxTicks) {
        if (player.isOnGround()) return 0;
        double vy = player.getVelocity().y;
        double dy = 0.0;
        boolean slowFall = player.hasStatusEffect(StatusEffects.SLOW_FALLING);
        Box baseBox = player.getBoundingBox();
        for (int t = 1; t <= maxTicks; t++) {
            dy += vy;
            if (!client.world.isSpaceEmpty(player, baseBox.offset(0.0, dy - 0.02, 0.0))) {
                return t;
            }
            double grav = (vy <= 0.0 && slowFall) ? 0.01 : 0.08;
            vy = (vy - grav) * 0.98;
        }
        return maxTicks + 1;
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

        double shrink = offline ? -0.01 : -0.045;
        Box targetBox = target.getBoundingBox().expand(shrink, shrink, shrink);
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
                boolean hasEquip = !p.getMainHandStack().isEmpty() || !p.getOffHandStack().isEmpty();
                if (!hasEquip) {
                    for (ItemStack armor : p.getArmorItems()) {
                        if (!armor.isEmpty()) { hasEquip = true; break; }
                    }
                }
                if (!hasEquip && (!p.isOnGround() || p.age < 60)) return false;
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
        dstZoneSide = MathHelper.clamp(AIM_ZONES[next][0] + RANDOM.nextGaussian() * 0.055, -0.34, 0.34);
        dstZoneHeight = MathHelper.clamp(AIM_ZONES[next][1] + RANDOM.nextGaussian() * 0.04, 0.42, 0.78);
        if (init) {
            curZoneSide = dstZoneSide;
            curZoneHeight = dstZoneHeight;
        }
        nextZoneShiftMs = now + 440L + RANDOM.nextInt(460);
    }

    private static void randomizeCdJitter() {
        jitteredCdBonus = (float) MathHelper.clamp(RANDOM.nextGaussian() * 0.014, -0.015, 0.030);
    }

    private static void resetInternal() {
        phase = Phase.IDLE;
        activeTarget = null;
        ignoredTarget = null;
        curYawRate = 0.0f;
        curPitchRate = 0.0f;
        remCountsX = 0.0;
        remCountsY = 0.0;
        tickYawApplied = 0.0f;
        tickPitchApplied = 0.0f;
        userMoveAccum = 0.0;
        dropSprintForCrit = false;
        managingCritThisTick = false;
        selfJumpArmed = false;
        recritArmed = false;
        recritApexPassed = false;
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