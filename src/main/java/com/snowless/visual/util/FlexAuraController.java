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

public final class FlexAuraController {
    private enum Phase { IDLE, TRACKING, RETURNING }

    private static final Pattern VALID_NAME = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");
    private static final Random RANDOM = new Random();

    private static final double HARD_ACTION_LIMIT = 2.92;
    private static final float MAX_YAW_PER_TICK = 27.0f;
    private static final float MAX_PITCH_PER_TICK = 12.5f;
    private static final int HARD_RETURN_LIMIT_TICKS = 26;

    private static final double[][] FOCUS_ZONES = {
            {  0.06, 0.75 },
            { -0.34, 0.65 },
            {  0.34, 0.65 },
            { -0.26, 0.51 },
            {  0.26, 0.51 },
            {  0.00, 0.59 }
    };

    private static Phase phase = Phase.IDLE;
    private static LivingEntity activeTarget = null;

    private static float focusYaw = 0.0f;
    private static float focusPitch = 0.0f;
    private static float lastSentYaw = 0.0f;
    private static float lastSentPitch = 0.0f;
    private static boolean lastSentSprinting = false;
    private static boolean hasLastSent = false;
    private static boolean needExitAlign = false;

    private static float curYawVel = 0.0f;
    private static float curPitchVel = 0.0f;
    private static int returnTicks = 0;
    private static long lockStartMs = 0L;
    private static long lastVisibleMs = 0L;
    private static long pitchArcSign = 1L;

    // Система рекрита при подкидывании от удара противника
    private static int lastSelfHurtTime = 0;
    private static boolean knockedAirborne = false;
    private static boolean knockApexReached = false;
    private static long knockedMs = 0L;

    private static int zoneIdx = 0;
    private static double curZoneSide = 0.0;
    private static double curZoneHeight = 0.63;
    private static double dstZoneSide = 0.0;
    private static double dstZoneHeight = 0.65;
    private static long nextZoneShiftMs = 0L;

    // Управление сбросом спринта за 1 тик до крита (синхронно с сервером)
    private static boolean dropSprintForCrit = false;
    private static long lastActionMs = 0L;
    private static float nextCritCd = 0.915f;
    private static float nextGroundCd = 0.905f;
    private static float nextCritFallDist = 0.07f;

    private FlexAuraController() {}

    public static boolean isEnabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.flexAura;
    }

    public static void toggle(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null) return;
        SnowlessClient.CONFIG.flexAura = !SnowlessClient.CONFIG.flexAura;
        SnowlessClient.CONFIG.save();

        if (SnowlessClient.CONFIG.flexAura) {
            if (ImpactModeController.isEnabled() && client != null && client.player != null) {
                ImpactModeController.releaseToDecay(client.player, false, null);
            }
            if (CrushAuraController.isEnabled()) {
                CrushAuraController.reset();
            }
            randomizeTimings();
        } else {
            beginSmoothReturn(client != null ? client.player : null);
        }

        if (client != null && client.player != null) {
            String st = SnowlessClient.CONFIG.flexAura ? "§aON" : "§7OFF";
            client.player.sendMessage(Text.literal("§bSnowless §7• §fFlexAura " + st), true);
        }
    }

    public static void reset() {
        phase = Phase.IDLE;
        activeTarget = null;
        curYawVel = 0.0f;
        curPitchVel = 0.0f;
        returnTicks = 0;
        dropSprintForCrit = false;
        knockedAirborne = false;
        knockApexReached = false;
        needExitAlign = false;
    }

    public static void onServerTeleport(ClientPlayerEntity player) {
        reset();
        if (player != null) {
            lastSentYaw = player.getYaw();
            lastSentPitch = player.getPitch();
            lastSentSprinting = player.isSprinting();
            hasLastSent = true;
        } else {
            hasLastSent = false;
        }
    }

    public static boolean hasActiveFocus() {
        return (phase == Phase.TRACKING || phase == Phase.RETURNING)
                && Float.isFinite(focusYaw) && Float.isFinite(focusPitch);
    }

    public static boolean isMotionSyncActive() {
        return hasActiveFocus() && SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.flexMotionSync;
    }

    public static boolean shouldDropSprint() {
        return dropSprintForCrit && isEnabled();
    }

    public static float getFocusYaw() {
        return focusYaw;
    }

    public static float getFocusPitch() {
        return MathHelper.clamp(focusPitch, -89.9f, 89.9f);
    }

    public static boolean shouldBlockAutoSprint(ClientPlayerEntity player) {
        if (dropSprintForCrit) return true;
        if (!hasActiveFocus() || player == null) return false;
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.flexMotionSync) {
            float diff = Math.abs(MathHelper.wrapDegrees(focusYaw - player.getYaw()));
            return diff > 44.0f;
        }
        return false;
    }

    public static void onMovementPacketSent(float sentYaw, float sentPitch, boolean sentSprinting) {
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        lastSentSprinting = sentSprinting;
        hasLastSent = true;
    }

    public static void alignCameraOnExitIfNeeded(ClientPlayerEntity player) {
        if (!needExitAlign || player == null || !hasLastSent) {
            needExitAlign = false;
            return;
        }
        needExitAlign = false;

        double mouseMult = getMouseMult(MinecraftClient.getInstance());
        double gcd = Math.max(1.0E-4, mouseMult * 0.15);

        float dYaw = MathHelper.wrapDegrees(player.getYaw() - lastSentYaw);
        float dPitch = MathHelper.clamp(player.getPitch(), -89.9f, 89.9f) - lastSentPitch;

        long stepsYaw = Math.round(dYaw / gcd);
        long stepsPitch = Math.round(dPitch / gcd);

        float snappedYaw = lastSentYaw + (float) (stepsYaw * mouseMult) * 0.15f;
        float snappedPitch = MathHelper.clamp(lastSentPitch + (float) (stepsPitch * mouseMult) * 0.15f, -89.9f, 89.9f);

        float diffYaw = snappedYaw - player.getYaw();
        float diffPitch = snappedPitch - player.getPitch();
        if (Float.isFinite(diffYaw) && Float.isFinite(diffPitch)
                && Math.abs(diffYaw) <= (float) gcd && Math.abs(diffPitch) <= (float) gcd) {
            player.setYaw(snappedYaw);
            player.prevYaw += diffYaw;
            player.setPitch(snappedPitch);
            player.prevPitch = MathHelper.clamp(player.prevPitch + diffPitch, -89.9f, 89.9f);
        }
    }

    public static void onStartTick(MinecraftClient client) {
        dropSprintForCrit = false;
        if (client == null || client.player == null || client.world == null) {
            reset();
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

        // Обновление фазы рекрита: ловим подкидывание от удара и момент перелома дуги
        updateRecritState(player, now);

        boolean breakingBlock = client.interactionManager != null && client.interactionManager.isBreakingBlock();
        boolean pausedByState = cfg == null
                || !cfg.flexAura
                || client.currentScreen != null
                || breakingBlock
                || isUnsafeMovementState(player)
                || (cfg.flexPauseOnUse && (player.isUsingItem() || client.options.useKey.isPressed()));

        if (pausedByState) {
            activeTarget = null;
            if (phase == Phase.TRACKING) {
                beginSmoothReturn(player);
            }
            if (phase == Phase.RETURNING) {
                stepReturn(client, player);
            }
            return;
        }

        double scanRange = cfg.getFlexScanRange();
        if (activeTarget != null) {
            boolean keep = isValidTarget(player, activeTarget, cfg)
                    && eyeToBoxDistSq(player.getEyePos(), activeTarget.getBoundingBox()) <= (scanRange + 0.50) * (scanRange + 0.50)
                    && isWithinSector(player, activeTarget, cfg.getFlexFov() + 18.0f);

            if (keep && cfg.flexLineCheck) {
                if (hasVisibility(client, player, activeTarget)) {
                    lastVisibleMs = now;
                } else if (now - lastVisibleMs > 260L) {
                    keep = false;
                }
            }
            if (!keep) {
                activeTarget = null;
            }
        }

        if (activeTarget == null) {
            LivingEntity found = findBestTarget(client, player, cfg);
            if (found != null) {
                activeTarget = found;
                lockStartMs = now;
                lastVisibleMs = now;
                pitchArcSign = RANDOM.nextBoolean() ? 1L : -1L;
                pickNextZone(now, true);
                if (phase == Phase.IDLE) {
                    focusYaw = lastSentYaw;
                    focusPitch = lastSentPitch;
                    curYawVel = 0.0f;
                    curPitchVel = 0.0f;
                }
                phase = Phase.TRACKING;
            }
        }

        if (activeTarget == null) {
            if (phase == Phase.TRACKING) {
                beginSmoothReturn(player);
            }
            if (phase == Phase.RETURNING) {
                stepReturn(client, player);
            }
            return;
        }

        TargetTracker.setTarget(activeTarget);

        // 1. Действие по точному серверному лучу (lastSentYaw/Pitch)
        tryPerformAction(client, player, activeTarget, cfg, now);

        // 2. Плавная наводка с 1-тиковым предиктом и естественной динамикой для спека
        if (now >= nextZoneShiftMs) {
            pickNextZone(now, false);
        }
        stepTracking(client, player, activeTarget, cfg, now);
    }

    private static void updateRecritState(ClientPlayerEntity player, long now) {
        double velY = player.getVelocity().y;
        if (player.hurtTime > lastSelfHurtTime && player.hurtTime > 0) {
            knockedMs = now;
            if (!player.isOnGround() || velY > 0.05) {
                knockedAirborne = true;
                knockApexReached = velY <= 0.0;
            }
        }
        lastSelfHurtTime = player.hurtTime;

        if (now - knockedMs < 260L && !player.isOnGround() && velY > 0.04) {
            knockedAirborne = true;
        }
        if (knockedAirborne && velY <= 0.02) {
            knockApexReached = true;
        }
        if ((player.isOnGround() && now - knockedMs > 180L) || now - knockedMs > 1500L) {
            knockedAirborne = false;
            knockApexReached = false;
        }
    }

    private static void tryPerformAction(MinecraftClient client, ClientPlayerEntity player,
                                         LivingEntity target, SnowlessConfig cfg, long now) {
        if (client.interactionManager == null || target == null) return;
        if (player.isUsingItem() || client.interactionManager.isBreakingBlock()) return;

        double reach = Math.min(cfg.getFlexRange(), HARD_ACTION_LIMIT);
        float cd = player.getAttackCooldownProgress(0.5f);

        boolean canCritEnv = !player.isClimbing()
                && !player.isTouchingWater()
                && !player.isInLava()
                && !player.hasVehicle()
                && !player.getAbilities().flying
                && !player.hasStatusEffect(StatusEffects.BLINDNESS);

        boolean airborne = !player.isOnGround() && canCritEnv;
        double velY = player.getVelocity().y;
        double distToBox = Math.sqrt(eyeToBoxDistSq(player.getEyePos(), target.getBoundingBox()));

        // Заранее отпускаем спринт через KeyboardInputMixin на подходе к пику (и особенно при рекрите)
        if (cfg.flexSmartTiming && airborne && distToBox <= reach + 1.05) {
            boolean nearPeak = velY <= (knockedAirborne ? 0.22 : 0.16);
            boolean cdReadySoon = cd >= (knockedAirborne ? 0.62f : 0.72f);
            if (nearPeak && cdReadySoon) {
                dropSprintForCrit = true;
            }
        }

        // Проверка точного попадания серверного луча в хитбокс цели
        boolean rayHits = exactRayHitsOnlyTarget(
                client, player, target, lastSentYaw, lastSentPitch, reach, cfg.flexLineCheck
        );
        if (!rayHits) return;

        if (target.hurtTime > 2) return;
        if (now - lastActionMs < 115L) return;

        if (cfg.flexSmartTiming && airborne) {
            boolean falling = player.fallDistance > 0.015f && velY < -0.02;
            if (!falling) {
                // В фазе подлёта/пика терпеливо ждём начала падения (не тратим удар в пустой обычный хит)
                return;
            }

            // Проверка: коснёмся ли земли уже на следующем тике (последний шанс всадить крит)
            boolean aboutToLand = !client.world.isSpaceEmpty(player, player.getBoundingBox().offset(0.0, velY - 0.08, 0.0));

            // Если сервер ещё видит спринт — пропускаем ровно 1 тик на чистый сброс (если не приземляемся прямо сейчас)
            if (lastSentSprinting && !aboutToLand) {
                dropSprintForCrit = true;
                return;
            }

            // При рекрите окно срабатывания максимально чёткое: сразу после пика или прямо перед землёй
            float reqFall = (knockedAirborne || aboutToLand) ? 0.022f : nextCritFallDist;
            float reqCd = knockedAirborne ? (aboutToLand ? 0.84f : 0.88f) : nextCritCd;

            if (player.fallDistance >= reqFall && cd >= reqCd) {
                executeSwing(client, player, target, now);
                knockedAirborne = false;
                knockApexReached = false;
            }
            return;
        }

        // Если на земле зажат Пробел и над головой свободно — ждём отрыв, чтобы сделать крит
        if (cfg.flexSmartTiming && canCritEnv && player.isOnGround() && client.options.jumpKey.isPressed()) {
            boolean hasHeadroom = client.world.isSpaceEmpty(player, player.getBoundingBox().offset(0.0, 0.6, 0.0));
            if (hasHeadroom && !target.isTouchingWater()) {
                return;
            }
        }

        // Чистый удар с земли
        if (cd >= nextGroundCd) {
            executeSwing(client, player, target, now);
        }
    }

    private static void executeSwing(MinecraftClient client, ClientPlayerEntity player,
                                     LivingEntity target, long now) {
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        lastActionMs = now;
        pickNextZone(now, false);
        if (RANDOM.nextFloat() < 0.48f) {
            pitchArcSign = -pitchArcSign;
        }
        randomizeTimings();
    }

    private static void stepTracking(MinecraftClient client, ClientPlayerEntity player,
                                     LivingEntity target, SnowlessConfig cfg, long now) {
        Vec3d eye = player.getEyePos();

        // Предикт на 1 тик вперёд (синхронизирует угол тика T с позицией тика T+1 без перелётов)
        double tvx = MathHelper.clamp(target.getX() - target.prevX, -0.50, 0.50);
        double tvy = MathHelper.clamp(target.getY() - target.prevY, -0.50, 0.50);
        double tvz = MathHelper.clamp(target.getZ() - target.prevZ, -0.50, 0.50);

        double pvx = MathHelper.clamp(player.getX() - player.prevX, -0.50, 0.50);
        double pvy = MathHelper.clamp(player.getY() - player.prevY, -0.50, 0.50);
        double pvz = MathHelper.clamp(player.getZ() - player.prevZ, -0.50, 0.50);

        Vec3d predEye = eye.add(pvx * 0.80, pvy * 0.68, pvz * 0.80);
        Box predBox = target.getBoundingBox().offset(tvx * 0.85, tvy * 0.55, tvz * 0.85);

        double halfW = Math.max(0.18, (predBox.maxX - predBox.minX) * 0.5);
        double h = Math.max(0.5, predBox.maxY - predBox.minY);
        double boxCenterX = (predBox.minX + predBox.maxX) * 0.5;
        double boxCenterZ = (predBox.minZ + predBox.maxZ) * 0.5;

        curZoneSide += (dstZoneSide - curZoneSide) * 0.22;
        curZoneHeight += (dstZoneHeight - curZoneHeight) * 0.20;

        double dxC = boxCenterX - predEye.x;
        double dzC = boxCenterZ - predEye.z;
        double horizC = Math.max(0.001, Math.hypot(dxC, dzC));
        double rightX = -dzC / horizC;
        double rightZ = dxC / horizC;

        // Живое дыхание прицела внутри торса (убирает «приклеенность» на спеке)
        double tSec = (now % 600000L) / 1000.0;
        double noiseSide = fbm1D(tSec * 1.45 + 7.3) * halfW * 0.14;
        double noiseVert = fbm1D(tSec * 1.15 + 31.1) * h * 0.04;

        double marginX = Math.min(0.11, halfW * 0.36);
        double marginY = Math.min(0.14, h * 0.14);

        double closestX = MathHelper.clamp(predEye.x, predBox.minX + marginX, predBox.maxX - marginX);
        double closestZ = MathHelper.clamp(predEye.z, predBox.minZ + marginX, predBox.maxZ - marginX);

        double driftX = MathHelper.clamp(boxCenterX + rightX * (halfW * curZoneSide + noiseSide),
                predBox.minX + marginX, predBox.maxX - marginX);
        double driftZ = MathHelper.clamp(boxCenterZ + rightZ * (halfW * curZoneSide + noiseSide),
                predBox.minZ + marginX, predBox.maxZ - marginX);

        double aimX = MathHelper.lerp(0.60, closestX, driftX);
        double aimZ = MathHelper.lerp(0.60, closestZ, driftZ);

        double eyeClampedY = MathHelper.clamp(predEye.y, predBox.minY + marginY, predBox.maxY - marginY);
        double aimY = MathHelper.clamp(
                MathHelper.lerp(0.36, eyeClampedY, predBox.minY + h * curZoneHeight) + noiseVert,
                predBox.minY + marginY, predBox.maxY - marginY
        );

        double dx = aimX - predEye.x;
        double dy = aimY - predEye.y;
        double dz = aimZ - predEye.z;
        double horiz = Math.max(1.0E-4, Math.sqrt(dx * dx + dz * dz));

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float desiredPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -89.5f, 89.5f);

        float fromYaw = hasLastSent ? lastSentYaw : focusYaw;
        float fromPitch = hasLastSent ? lastSentPitch : focusPitch;

        float errYaw = MathHelper.wrapDegrees(desiredYaw - fromYaw);
        float errPitch = desiredPitch - fromPitch;

        // Проверяем, лежит ли Pitch внутри вертикальных границ цели
        float pitchTop = MathHelper.clamp((float) -Math.toDegrees(Math.atan2((predBox.maxY - marginY) - predEye.y, horiz)), -89.5f, 89.5f);
        float pitchBot = MathHelper.clamp((float) -Math.toDegrees(Math.atan2((predBox.minY + marginY) - predEye.y, horiz)), -89.5f, 89.5f);
        float minP = Math.min(pitchTop, pitchBot);
        float maxP = Math.max(pitchTop, pitchBot);
        boolean pitchInsideBox = fromPitch >= minP && fromPitch <= maxP;

        if (pitchInsideBox) {
            float dzPitch = (knockedAirborne && knockApexReached) ? 2.0f : (player.isOnGround() ? 2.6f : 4.5f);
            if (Math.abs(errPitch) < dzPitch) {
                errPitch = 0.0f;
            } else {
                errPitch -= Math.copySign(dzPitch, errPitch);
            }
        }

        // Спокойное торможение, когда луч уже уверенно лежит на внутреннем хитбоксе цели
        boolean onInnerBox = exactRayHitsOnlyTarget(
                client, player, target, fromYaw, fromPitch, cfg.getFlexScanRange() + 0.4, cfg.flexLineCheck
        );
        float insideSoft = (onInnerBox && Math.abs(errYaw) < 3.0f) ? 0.42f : 1.0f;

        // Плавный разгон после захвата (без резкого щелчка на первом тике) и мягкое ослабление вдалеке
        float lockRamp = MathHelper.clamp((now - lockStartMs) / 115.0f, 0.42f, 1.0f);
        float distGrip = horizC > 3.25
                ? (float) MathHelper.clamp(1.0 - (horizC - 3.25) * 0.32, 0.55, 1.0)
                : 1.0f;
        if (knockedAirborne) {
            distGrip = 1.0f;
        }

        // Компенсация стрейфа цели
        Vec3d curCenter = target.getBoundingBox().getCenter();
        float curCenterYaw = (float) Math.toDegrees(Math.atan2(curCenter.z - eye.z, curCenter.x - eye.x)) - 90.0f;
        float predCenterYaw = (float) Math.toDegrees(Math.atan2(boxCenterZ - predEye.z, boxCenterX - predEye.x)) - 90.0f;
        float strafeAngVel = MathHelper.clamp(MathHelper.wrapDegrees(predCenterYaw - curCenterYaw), -16.0f, 16.0f);

        float smooth = cfg.getFlexSmooth();
        float humanMod = (float) (1.0 + fbm1D(tSec * 2.0 + 19.4) * 0.14);

        float yawGain = MathHelper.clamp((0.54f + smooth * 0.28f) * lockRamp * distGrip * insideSoft * humanMod, 0.22f, 0.86f);
        float pitchGain = (pitchInsideBox
                ? (0.22f + smooth * 0.18f)
                : (0.52f + smooth * 0.26f)) * lockRamp * humanMod;

        float maxYawStep = Math.min(MAX_YAW_PER_TICK, (14.0f + smooth * 13.0f) * (0.90f + RANDOM.nextFloat() * 0.20f));
        float maxPitchStep = Math.min(MAX_PITCH_PER_TICK, (6.5f + smooth * 6.0f) * (0.90f + RANDOM.nextFloat() * 0.20f));

        float wantYawDelta = MathHelper.clamp(errYaw * yawGain + strafeAngVel * 0.18f * distGrip, -maxYawStep, maxYawStep);
        float wantPitchDelta = MathHelper.clamp(errPitch * pitchGain, -maxPitchStep, maxPitchStep);

        // Ограничение углового ускорения за тик -> гладкая человеческая S-кривая без V-разворотов
        float maxYawAccel = 11.5f + smooth * 10.5f;
        float maxPitchAccel = 6.5f + smooth * 5.0f;
        curYawVel += MathHelper.clamp(wantYawDelta - curYawVel, -maxYawAccel, maxYawAccel);
        curPitchVel += MathHelper.clamp(wantPitchDelta - curPitchVel, -maxPitchAccel, maxPitchAccel);

        // Естественная микро-дуга кисти при горизонтальном повороте
        if (Math.abs(curYawVel) > 2.5f && Math.abs(curPitchVel) < 0.7f) {
            curPitchVel += Math.abs(curYawVel) * 0.028f * (float) fbm1D(tSec * 1.9 + zoneIdx * 3.1);
        }

        float[] next = applyMouseQuantizedStep(client, fromYaw, fromPitch, curYawVel, curPitchVel, true);
        focusYaw = next[0];
        focusPitch = next[1];
    }

    private static void beginSmoothReturn(ClientPlayerEntity player) {
        if (phase == Phase.IDLE) return;
        phase = Phase.RETURNING;
        returnTicks = 0;
        if (player != null && hasLastSent) {
            focusYaw = lastSentYaw;
            focusPitch = lastSentPitch;
        }
    }

    private static void stepReturn(MinecraftClient client, ClientPlayerEntity player) {
        returnTicks++;
        float fromYaw = hasLastSent ? lastSentYaw : focusYaw;
        float fromPitch = hasLastSent ? lastSentPitch : focusPitch;

        float remYaw = MathHelper.wrapDegrees(player.getYaw() - fromYaw);
        float remPitch = player.getPitch() - fromPitch;

        if ((Math.abs(remYaw) <= 1.8f && Math.abs(remPitch) <= 1.8f) || returnTicks > HARD_RETURN_LIMIT_TICKS) {
            phase = Phase.IDLE;
            curYawVel = 0.0f;
            curPitchVel = 0.0f;
            needExitAlign = true;
            return;
        }

        float ease = 0.38f + RANDOM.nextFloat() * 0.14f;
        float wantY = MathHelper.clamp(remYaw * ease, -14.5f, 14.5f);
        float wantP = MathHelper.clamp(remPitch * ease, -9.0f, 9.0f);

        curYawVel += MathHelper.clamp(wantY - curYawVel, -11.0f, 11.0f);
        curPitchVel += MathHelper.clamp(wantP - curPitchVel, -6.5f, 6.5f);

        float[] next = applyMouseQuantizedStep(client, fromYaw, fromPitch, curYawVel, curPitchVel, false);
        focusYaw = next[0];
        focusPitch = next[1];
    }

    private static double getMouseMult(MinecraftClient client) {
        double sens = (client != null && client.options != null)
                ? client.options.getMouseSensitivity().getValue() : 0.5;
        double f = sens * 0.6 + 0.2;
        return f * f * f * 8.0;
    }

    private static float[] applyMouseQuantizedStep(MinecraftClient client,
                                                   float fromYaw, float fromPitch,
                                                   float rawDYaw, float rawDPitch,
                                                   boolean guardPitchZero) {
        double mouseMult = getMouseMult(client);
        double gcd = Math.max(1.0E-4, mouseMult * 0.15);

        long stepsYaw = Math.round(rawDYaw / gcd);
        long stepsPitch = Math.round(rawDPitch / gcd);

        if (guardPitchZero && Math.abs(stepsYaw) >= 9L && stepsPitch == 0L) {
            long drift = pitchArcSign;
            if (fromPitch > 84.0f) drift = -1L;
            else if (fromPitch < -84.0f) drift = 1L;
            stepsPitch = drift;
        }

        float deltaYaw = (float) (stepsYaw * mouseMult) * 0.15f;
        float deltaPitch = (float) (stepsPitch * mouseMult) * 0.15f;

        float outYaw = fromYaw + deltaYaw;
        float outPitch = MathHelper.clamp(fromPitch + deltaPitch, -89.5f, 89.5f);
        return new float[]{outYaw, outPitch};
    }

    private static LivingEntity findBestTarget(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg) {
        double scanRange = cfg.getFlexScanRange();
        double scanRangeSq = scanRange * scanRange;
        float maxFov = cfg.getFlexFov();
        Vec3d eye = player.getEyePos();

        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;

        for (Entity e : client.world.getEntities()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (!isValidTarget(player, living, cfg)) continue;

            double distSq = eyeToBoxDistSq(eye, living.getBoundingBox());
            if (distSq > scanRangeSq) continue;

            float ang = angleToEntity(player, living);
            if (ang > maxFov) continue;

            if (cfg.flexLineCheck && !hasVisibility(client, player, living)) continue;

            double score = Math.sqrt(distSq) * 18.0 + ang * 0.55;
            if (score < bestScore) {
                bestScore = score;
                best = living;
            }
        }
        return best;
    }

    private static boolean exactRayHitsOnlyTarget(MinecraftClient client, ClientPlayerEntity player, LivingEntity target,
                                                  float yaw, float pitch, double maxRange, boolean checkBlocks) {
        if (client == null || client.world == null || player == null || target == null) return false;

        Vec3d eye = player.getEyePos();
        Vec3d dir = Vec3d.fromPolar(pitch, yaw);
        Vec3d end = eye.add(dir.multiply(maxRange));
        double maxDistSq = maxRange * maxRange;

        if (checkBlocks) {
            BlockHitResult bhr = client.world.raycast(new RaycastContext(
                    eye, end, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
            ));
            if (bhr.getType() == HitResult.Type.BLOCK) {
                double bDistSq = eye.squaredDistanceTo(bhr.getPos());
                if (bDistSq < maxDistSq) {
                    maxDistSq = bDistSq;
                    end = bhr.getPos();
                }
            }
        }

        Box shrunk = target.getBoundingBox().expand(-0.02, -0.02, -0.02);
        Optional<Vec3d> hit = shrunk.raycast(eye, end);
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

    private static boolean hasVisibility(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
        Vec3d eye = player.getEyePos();
        Box box = target.getBoundingBox();
        double cx = (box.minX + box.maxX) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;
        double h = box.maxY - box.minY;

        double[] ratios = {0.82, 0.52, 0.24};
        for (double r : ratios) {
            Vec3d pt = new Vec3d(cx, box.minY + h * r, cz);
            BlockHitResult hit = client.world.raycast(new RaycastContext(
                    eye, pt, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
            ));
            if (hit.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    private static boolean isWithinSector(ClientPlayerEntity player, LivingEntity target, float maxFov) {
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

    private static boolean isUnsafeMovementState(ClientPlayerEntity player) {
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
            return cfg != null && cfg.flexTargetMobs;
        }
        if (!(entity instanceof PlayerEntity p)) return false;
        if (p.isCreative() || p.isSpectator() || p.isInvulnerable()) return false;

        if (cfg != null && !cfg.flexEntityFilter) return true;

        if (p.getUuid().version() == 2) return false;
        String rawName = p.getGameProfile() != null ? p.getGameProfile().getName() : "";
        if (rawName == null || rawName.isEmpty() || !VALID_NAME.matcher(rawName).matches()) return false;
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

    private static void pickNextZone(long now, boolean init) {
        int next = init ? 0 : RANDOM.nextInt(FOCUS_ZONES.length);
        if (!init && next == zoneIdx) {
            next = (next + 1 + RANDOM.nextInt(FOCUS_ZONES.length - 1)) % FOCUS_ZONES.length;
        }
        zoneIdx = next;
        double s = FOCUS_ZONES[next][0];
        double h = FOCUS_ZONES[next][1];
        dstZoneSide = MathHelper.clamp(s + RANDOM.nextGaussian() * 0.07, -0.40, 0.40);
        dstZoneHeight = MathHelper.clamp(h + RANDOM.nextGaussian() * 0.04, 0.42, 0.80);
        if (init) {
            curZoneSide = dstZoneSide;
            curZoneHeight = dstZoneHeight;
        }
        nextZoneShiftMs = now + 380L + RANDOM.nextInt(440);
    }

    private static void randomizeTimings() {
        nextCritCd = (float) MathHelper.clamp(0.922 + RANDOM.nextGaussian() * 0.018, 0.895, 0.960);
        nextGroundCd = (float) MathHelper.clamp(0.905 + RANDOM.nextGaussian() * 0.022, 0.865, 0.955);
        nextCritFallDist = (float) MathHelper.clamp(0.08 + RANDOM.nextGaussian() * 0.028, 0.04, 0.16);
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