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
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.RaycastContext;

import java.util.Optional;
import java.util.Random;
import java.util.regex.Pattern;

public final class CrushAuraController {
    private enum Phase { IDLE, AIMING, READY_TO_ATTACK, FOLLOW_THROUGH, RETURNING }

    private static final Pattern VALID_MC_NAME = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");
    private static final Random RANDOM = new Random();

    // Консервативные лимиты под FunTime (GrimAC + Polar/ML)
    private static final double FUNTIME_MAX_REACH = 2.90;
    private static final float FUNTIME_MAX_FOV = 38.0f;
    private static final float FUNTIME_SPRINT_MAX_FOV = 32.0f;
    private static final int MAX_AIM_TICKS = 6;
    private static final int MAX_RETURN_TICKS = 8;

    private static Phase phase = Phase.IDLE;
    private static LivingEntity queuedTarget = null;
    private static int lockedSlot = -1;
    private static int aimTicks = 0;
    private static int followTicksLeft = 0;
    private static int returnTicks = 0;

    // Параметры текущего замаха (динамическая точка + знак естественной дуги кисти)
    private static double swingOffX = 0.0;
    private static double swingOffY = 0.0;
    private static double swingOffZ = 0.0;
    private static double swingHeightRatio = 0.56;
    private static long pitchArcSign = 1L;

    // Последняя угловая скорость для естественной фазы инерции (FOLLOW_THROUGH)
    private static float lastStepYaw = 0.0f;
    private static float lastStepPitch = 0.0f;

    private static float silentYaw = 0.0f;
    private static float silentPitch = 0.0f;
    private static float lastSentYaw = 0.0f;
    private static float lastSentPitch = 0.0f;
    private static boolean hasLastSent = false;
    private static boolean needExitGcdAlign = false;

    private static long lastRedirectMs = 0L;
    private static long nextRedirectDelayMs = 170L;

    private CrushAuraController() {}

    public static boolean isEnabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.crushAura;
    }

    public static void toggle(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null) return;
        SnowlessClient.CONFIG.crushAura = !SnowlessClient.CONFIG.crushAura;
        SnowlessClient.CONFIG.save();
        if (!SnowlessClient.CONFIG.crushAura) {
            reset();
        }
        if (client != null && client.player != null) {
            String st = SnowlessClient.CONFIG.crushAura ? "§aвключена" : "§7выключена";
            client.player.sendMessage(Text.literal("§bSnowless §7• §fCrush Aura " + st), true);
        }
    }

    public static void reset() {
        phase = Phase.IDLE;
        queuedTarget = null;
        lockedSlot = -1;
        aimTicks = 0;
        followTicksLeft = 0;
        returnTicks = 0;
        lastStepYaw = 0.0f;
        lastStepPitch = 0.0f;
        needExitGcdAlign = false;
    }

    public static void onServerTeleport(ClientPlayerEntity player) {
        reset();
        if (player != null) {
            lastSentYaw = player.getYaw();
            lastSentPitch = player.getPitch();
            hasLastSent = true;
        } else {
            hasLastSent = false;
        }
    }

    public static boolean hasActiveSilentYaw() {
        return (phase == Phase.AIMING || phase == Phase.FOLLOW_THROUGH || phase == Phase.RETURNING)
                && Float.isFinite(silentYaw) && Float.isFinite(silentPitch);
    }

    public static boolean shouldApplySilentRotation() {
        return hasActiveSilentYaw();
    }

    public static float getSilentYaw() {
        return silentYaw;
    }

    public static float getSilentPitch() {
        return MathHelper.clamp(silentPitch, -89.9f, 89.9f);
    }

    // Выравнивает камеру на < 0.08° в точную сетку GCD при возврате управления игроку (нулевой остаток GCD)
    public static void alignCameraOnExitIfNeeded(ClientPlayerEntity player) {
        if (!needExitGcdAlign || player == null || !hasLastSent) {
            needExitGcdAlign = false;
            return;
        }
        needExitGcdAlign = false;

        MinecraftClient client = MinecraftClient.getInstance();
        double mouseMult = getMouseMult(client);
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

    private static boolean isUnsafeMovementState(ClientPlayerEntity player) {
        return !player.isAlive()
                || player.isSpectator()
                || player.isUsingItem()
                || player.isGliding()
                || player.isSwimming()
                || player.isClimbing()
                || player.hasVehicle();
    }

    // Вызывается из MinecraftClientMixin при нажатии ЛКМ мимо цели
    public static boolean tryInterceptMiss(MinecraftClient client) {
        if (!isEnabled() || client == null || client.player == null || client.world == null) return false;
        if (client.currentScreen != null) return false;
        if (ImpactModeController.isTracking()) return false;

        if (phase == Phase.AIMING || phase == Phase.READY_TO_ATTACK) {
            return true;
        }
        if (phase == Phase.FOLLOW_THROUGH || phase == Phase.RETURNING) {
            return false;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (isUnsafeMovementState(player)) return false;

        // Гауссов разброс порога КД, чтобы интервалы ударов не ложились в одну точку
        float minCd = MathHelper.clamp(cfg.getCrushAuraMinCd() + (float) (RANDOM.nextGaussian() * 0.025), 0.0f, 0.99f);
        if (player.getAttackCooldownProgress(0.5f) < minCd) return false;
        if (cfg.crushAuraSmartCrit && isRisingForJumpCrit(player)) return false;

        long now = System.currentTimeMillis();
        if (now - lastRedirectMs < nextRedirectDelayMs) return false;

        LivingEntity target = resolveTarget(player, cfg);
        if (target == null) return false;

        if (client.crosshairTarget instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            double blockDistSq = player.getEyePos().squaredDistanceTo(bhr.getPos());
            double targetDistSq = eyeToBoxDistanceSq(player.getEyePos(), target.getBoundingBox());
            if (blockDistSq < targetDistSq - 0.15) return false;
        }

        // Индивидуальная мультипоинт-точка для этого замаха (грудь / плечи / верх торса)
        swingOffX = MathHelper.clamp(RANDOM.nextGaussian() * 0.045, -0.09, 0.09);
        swingOffY = MathHelper.clamp(RANDOM.nextGaussian() * 0.055, -0.10, 0.10);
        swingOffZ = MathHelper.clamp(RANDOM.nextGaussian() * 0.045, -0.09, 0.09);
        swingHeightRatio = MathHelper.clamp(0.58 + RANDOM.nextGaussian() * 0.12, 0.34, 0.80);
        pitchArcSign = RANDOM.nextBoolean() ? 1L : -1L;

        Vec3d aimPoint = computeAimPoint(player.getEyePos(), target);
        if (cfg.crushAuraWallCheck && isBlockedByWall(client, player, player.getEyePos(), aimPoint)) {
            return false;
        }

        queuedTarget = target;
        lockedSlot = player.getInventory().selectedSlot;
        phase = Phase.AIMING;
        aimTicks = 0;
        followTicksLeft = 0;
        returnTicks = 0;
        lastStepYaw = 0.0f;
        lastStepPitch = 0.0f;
        needExitGcdAlign = false;
        lastRedirectMs = now;
        nextRedirectDelayMs = nextHumanDelayMs();

        if (!advanceAimStep(client, player, target)) {
            reset();
            return false;
        }

        TargetTracker.setTarget(target);
        return true;
    }

    // Вызывается в START_CLIENT_TICK (строго ДО sendMovementPackets -> без Post-флага Grim)
    public static void onStartTick(MinecraftClient client) {
        if (client == null || client.player == null || client.world == null) {
            reset();
            hasLastSent = false;
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;

        if (phase == Phase.IDLE) return;

        boolean slotChanged = (lockedSlot >= 0 && player.getInventory().selectedSlot != lockedSlot);
        if (cfg == null || !cfg.crushAura || client.currentScreen != null || isUnsafeMovementState(player) || slotChanged) {
            queuedTarget = null;
            lockedSlot = -1;
            if (phase == Phase.RETURNING) {
                advanceReturnStep(client, player);
            } else {
                beginSmoothReturn(client, player);
            }
            return;
        }

        if (phase == Phase.READY_TO_ATTACK) {
            double maxRange = getEffectiveRange(cfg);
            boolean valid = client.interactionManager != null
                    && isValidTarget(player, queuedTarget)
                    && eyeToBoxDistanceSq(player.getEyePos(), queuedTarget.getBoundingBox()) <= maxRange * maxRange;

            if (valid) {
                boolean clearExactRay = exactRayHitsOnlyTarget(
                        client, player, queuedTarget, lastSentYaw, lastSentPitch, maxRange, cfg.crushAuraWallCheck
                );

                if (clearExactRay) {
                    client.interactionManager.attackEntity(player, queuedTarget);
                    player.swingHand(Hand.MAIN_HAND);
                    lastRedirectMs = System.currentTimeMillis();
                    nextRedirectDelayMs = nextHumanDelayMs();
                    queuedTarget = null;
                    lockedSlot = -1;
                    // Не разворачиваемся на тике удара: переходим в фазу естественной инерции
                    beginFollowThrough(client, player);
                    return;
                }

                // Враг сместился с луча — доводим ещё тик, если он видим
                Vec3d aimPoint = computeAimPoint(player.getEyePos(), queuedTarget);
                boolean pointVisible = !cfg.crushAuraWallCheck || !isBlockedByWall(client, player, player.getEyePos(), aimPoint);
                if (pointVisible && aimTicks < MAX_AIM_TICKS && matchesCrushFilters(player, queuedTarget, cfg)) {
                    phase = Phase.AIMING;
                    aimTicks++;
                    if (advanceAimStep(client, player, queuedTarget)) {
                        return;
                    }
                }
            }

            queuedTarget = null;
            lockedSlot = -1;
            beginSmoothReturn(client, player);
            return;
        }

        if (phase == Phase.AIMING) {
            aimTicks++;
            double maxRange = getEffectiveRange(cfg);
            boolean stillValid = aimTicks <= MAX_AIM_TICKS
                    && isValidTarget(player, queuedTarget)
                    && eyeToBoxDistanceSq(player.getEyePos(), queuedTarget.getBoundingBox()) <= maxRange * maxRange
                    && matchesCrushFilters(player, queuedTarget, cfg);

            if (stillValid) {
                Vec3d aimPoint = computeAimPoint(player.getEyePos(), queuedTarget);
                boolean clear = !cfg.crushAuraWallCheck || !isBlockedByWall(client, player, player.getEyePos(), aimPoint);
                if (clear && advanceAimStep(client, player, queuedTarget)) {
                    return;
                }
            }

            queuedTarget = null;
            lockedSlot = -1;
            beginSmoothReturn(client, player);
            return;
        }

        if (phase == Phase.FOLLOW_THROUGH) {
            advanceFollowThroughStep(client, player);
            return;
        }

        if (phase == Phase.RETURNING) {
            advanceReturnStep(client, player);
        }
    }

    // Вызывается в ClientPlayerEntityMixin в @At("TAIL") sendMovementPackets()
    public static void onMovementPacketSent(float sentYaw, float sentPitch) {
        if (hasLastSent) {
            lastStepYaw = sentYaw - lastSentYaw;
            lastStepPitch = sentPitch - lastSentPitch;
        }
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        hasLastSent = true;

        if (phase == Phase.AIMING) {
            MinecraftClient mc = MinecraftClient.getInstance();
            SnowlessConfig cfg = SnowlessClient.CONFIG;
            if (mc != null && mc.player != null && mc.world != null && queuedTarget != null && cfg != null) {
                double maxRange = getEffectiveRange(cfg);
                if (exactRayHitsOnlyTarget(mc, mc.player, queuedTarget, sentYaw, sentPitch, maxRange, cfg.crushAuraWallCheck)) {
                    phase = Phase.READY_TO_ATTACK;
                }
            }
        }
    }

    // S-кривая наведения: мягкий старт на 1-м тике -> пик на 2-м -> плавная посадка в хитбокс
    private static boolean advanceAimStep(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
        Vec3d eye = player.getEyePos();
        Vec3d aim = computeAimPoint(eye, target);
        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1.0E-4) return false;

        float rawYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float rawPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -89.9f, 89.9f);
        if (!Float.isFinite(rawYaw) || !Float.isFinite(rawPitch)) return false;

        float fromYaw = hasLastSent ? lastSentYaw : player.getYaw();
        float fromPitch = hasLastSent ? lastSentPitch : player.getPitch();

        float ease;
        float maxYawStep;
        float maxPitchStep;
        if (aimTicks == 0) {
            // Первый тик: плавный старт разгона (убирает резкий скачок 0 -> 20° на 1-м тике)
            ease = 0.40f + RANDOM.nextFloat() * 0.14f;
            maxYawStep = 9.5f + RANDOM.nextFloat() * 3.5f;
            maxPitchStep = 6.5f + RANDOM.nextFloat() * 2.8f;
        } else if (aimTicks == 1) {
            // Второй тик: пик человеческого флика
            ease = 0.70f + RANDOM.nextFloat() * 0.14f;
            maxYawStep = 14.0f + RANDOM.nextFloat() * 4.5f;
            maxPitchStep = 9.5f + RANDOM.nextFloat() * 3.5f;
        } else {
            // Дожим / посадка в хитбокс
            ease = 0.62f + RANDOM.nextFloat() * 0.18f;
            maxYawStep = 11.5f + RANDOM.nextFloat() * 3.5f;
            maxPitchStep = 8.0f + RANDOM.nextFloat() * 3.0f;
        }

        float[] next = stepAnglesOrganicGcd(client, fromYaw, fromPitch, rawYaw, rawPitch, ease, maxYawStep, maxPitchStep, true);
        silentYaw = next[0];
        silentPitch = next[1];
        return true;
    }

    // Фаза естественной инерции после удара (1-2 тика продолжения/затухания вместо V-отскока)
    private static void beginFollowThrough(MinecraftClient client, ClientPlayerEntity player) {
        phase = Phase.FOLLOW_THROUGH;
        followTicksLeft = 1 + RANDOM.nextInt(2); // 1 или 2 тика
        advanceFollowThroughStep(client, player);
    }

    private static void advanceFollowThroughStep(MinecraftClient client, ClientPlayerEntity player) {
        if (followTicksLeft <= 0) {
            beginSmoothReturn(client, player);
            return;
        }
        followTicksLeft--;

        float fromYaw = hasLastSent ? lastSentYaw : silentYaw;
        float fromPitch = hasLastSent ? lastSentPitch : silentPitch;

        // Затухающий выбег в ту же сторону (18..30% прошлой скорости, не более 3.5°)
        float decay = 0.18f + RANDOM.nextFloat() * 0.14f;
        float carryYaw = MathHelper.clamp(lastStepYaw * decay, -3.5f, 3.5f);
        float carryPitch = MathHelper.clamp(lastStepPitch * decay, -2.2f, 2.2f);

        // Если скорость была почти нулевой — микро-дрейф к реальной камере
        if (Math.abs(carryYaw) < 0.35f) {
            carryYaw = MathHelper.clamp(MathHelper.wrapDegrees(player.getYaw() - fromYaw) * 0.15f, -1.8f, 1.8f);
        }

        float targetYaw = fromYaw + carryYaw;
        float targetPitch = MathHelper.clamp(fromPitch + carryPitch, -89.9f, 89.9f);
        float[] next = stepAnglesOrganicGcd(client, fromYaw, fromPitch, targetYaw, targetPitch, 1.0f, 3.8f, 2.5f, false);
        silentYaw = next[0];
        silentPitch = next[1];
    }

    private static void beginSmoothReturn(MinecraftClient client, ClientPlayerEntity player) {
        phase = Phase.RETURNING;
        returnTicks = 0;
        advanceReturnStep(client, player);
    }

    // Медленный, асимметричный возврат к реальной камере игрока
    private static void advanceReturnStep(MinecraftClient client, ClientPlayerEntity player) {
        returnTicks++;
        float fromYaw = hasLastSent ? lastSentYaw : silentYaw;
        float fromPitch = hasLastSent ? lastSentPitch : silentPitch;

        float remYaw = Math.abs(MathHelper.wrapDegrees(player.getYaw() - fromYaw));
        float remPitch = Math.abs(player.getPitch() - fromPitch);

        if (returnTicks > MAX_RETURN_TICKS || (remYaw <= 1.8f && remPitch <= 1.8f)) {
            phase = Phase.IDLE;
            needExitGcdAlign = true;
            return;
        }

        float ease = 0.36f + RANDOM.nextFloat() * 0.14f;
        float maxYawStep = 7.5f + RANDOM.nextFloat() * 3.5f;
        float maxPitchStep = 5.5f + RANDOM.nextFloat() * 2.8f;

        float[] next = stepAnglesOrganicGcd(client, fromYaw, fromPitch, player.getYaw(), player.getPitch(), ease, maxYawStep, maxPitchStep, false);
        silentYaw = next[0];
        silentPitch = next[1];
    }

    private static double getMouseMult(MinecraftClient client) {
        double sens = (client != null && client.options != null)
                ? client.options.getMouseSensitivity().getValue() : 0.5;
        double f = sens * 0.6 + 0.2;
        return f * f * f * 8.0;
    }

    private static float[] stepAnglesOrganicGcd(
            MinecraftClient client,
            float fromYaw, float fromPitch,
            float targetYaw, float targetPitch,
            float easeFactor,
            float maxYawStep, float maxPitchStep,
            boolean ensureNonZeroIfOff
    ) {
        double mouseMult = getMouseMult(client);
        double gcd = Math.max(1.0E-4, mouseMult * 0.15);

        float rawDYaw = MathHelper.wrapDegrees(targetYaw - fromYaw);
        float rawDPitch = MathHelper.clamp(targetPitch, -89.9f, 89.9f) - fromPitch;

        float stepYaw = Math.abs(rawDYaw) < 2.2f ? rawDYaw : rawDYaw * easeFactor;
        float stepPitch = Math.abs(rawDPitch) < 1.8f ? rawDPitch : rawDPitch * easeFactor;

        stepYaw = MathHelper.clamp(stepYaw, -maxYawStep, maxYawStep);
        stepPitch = MathHelper.clamp(stepPitch, -maxPitchStep, maxPitchStep);

        long stepsYaw = Math.round(stepYaw / gcd);
        long stepsPitch = Math.round(stepPitch / gcd);

        // Защита от AimPitchZero: при выраженном движении по Yaw добавляем микродрейф по Pitch (1-2 GCD)
        if (Math.abs(stepsYaw) >= 4L && stepsPitch == 0L) {
            long drift = (1L + RANDOM.nextInt(2)) * pitchArcSign;
            if (fromPitch > 84.0f) drift = -Math.abs(drift);
            else if (fromPitch < -84.0f) drift = Math.abs(drift);
            stepsPitch = drift;
        }

        if (ensureNonZeroIfOff && stepsYaw == 0L && stepsPitch == 0L
                && (Math.abs(rawDYaw) > gcd * 0.5 || Math.abs(rawDPitch) > gcd * 0.5)) {
            if (Math.abs(rawDYaw) >= Math.abs(rawDPitch)) {
                stepsYaw = rawDYaw >= 0.0f ? 1L : -1L;
            } else {
                stepsPitch = rawDPitch >= 0.0f ? 1L : -1L;
            }
        }

        float deltaYaw = (float) (stepsYaw * mouseMult) * 0.15f;
        float deltaPitch = (float) (stepsPitch * mouseMult) * 0.15f;

        float outYaw = fromYaw + deltaYaw;
        float outPitch = MathHelper.clamp(fromPitch + deltaPitch, -89.9f, 89.9f);
        return new float[]{outYaw, outPitch};
    }

    private static long nextHumanDelayMs() {
        double g = 175.0 + RANDOM.nextGaussian() * 32.0;
        return Math.round(MathHelper.clamp(g, 125.0, 265.0));
    }

    // Точный рейкаст по отправленному (yaw, pitch): режет луч об блоки и запрещает бить сквозь чужие хитбоксы/ботов
    private static boolean exactRayHitsOnlyTarget(
            MinecraftClient client, ClientPlayerEntity player, LivingEntity target,
            float yaw, float pitch, double maxRange, boolean checkBlocks
    ) {
        if (client == null || client.world == null || player == null || target == null) return false;

        Vec3d eye = player.getEyePos();
        Vec3d dir = Vec3d.fromPolar(pitch, yaw);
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

        Box targetBox = target.getBoundingBox().expand(-0.025, -0.025, -0.025);
        Optional<Vec3d> targetHit = targetBox.raycast(eye, end);
        if (targetHit.isEmpty()) return false;

        double targetDistSq = eye.squaredDistanceTo(targetHit.get());
        if (targetDistSq > maxDistSq) return false;

        Box searchBox = new Box(eye, targetHit.get()).expand(0.35);
        for (Entity other : client.world.getOtherEntities(player, searchBox, e -> !e.isSpectator() && e.canHit())) {
            if (other == target || other instanceof ArmorStandEntity) continue;
            Box otherBox = other.getBoundingBox().expand(other.getTargetingMargin());
            Optional<Vec3d> otherHit = otherBox.raycast(eye, targetHit.get());
            if (otherHit.isPresent()) {
                double otherDistSq = eye.squaredDistanceTo(otherHit.get());
                if (otherDistSq < targetDistSq - 0.01) {
                    return false;
                }
            }
        }
        return true;
    }

    private static double getEffectiveRange(SnowlessConfig cfg) {
        return Math.min(cfg.getCrushAuraRange(), FUNTIME_MAX_REACH);
    }

    private static LivingEntity resolveTarget(ClientPlayerEntity player, SnowlessConfig cfg) {
        LivingEntity primary = TargetTracker.getEspTarget();
        if (matchesCrushFilters(player, primary, cfg)) return primary;

        LivingEntity secondary = TargetTracker.getTarget();
        if (secondary != primary && matchesCrushFilters(player, secondary, cfg)) return secondary;

        return null;
    }

    private static boolean matchesCrushFilters(ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        if (!isValidTarget(player, target)) return false;

        Vec3d eye = player.getEyePos();
        double maxRange = getEffectiveRange(cfg);
        if (eyeToBoxDistanceSq(eye, target.getBoundingBox()) > maxRange * maxRange) return false;

        Vec3d center = target.getBoundingBox().getCenter();
        double dx = center.x - eye.x;
        double dy = center.y - eye.y;
        double dz = center.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1.0E-4) return true;

        float targetYaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        float yawDiff = Math.abs(MathHelper.wrapDegrees(targetYaw - player.getYaw()));
        float pitchDiff = Math.abs(targetPitch - player.getPitch());

        // На спринте держим более узкий сектор, чтобы MoveFix не срывал бег вперёд
        float capFov = player.isSprinting() ? FUNTIME_SPRINT_MAX_FOV : FUNTIME_MAX_FOV;
        float maxFov = Math.min(cfg.getCrushAuraFov(), capFov);
        return Math.hypot(yawDiff, pitchDiff) <= maxFov;
    }

    private static Vec3d computeAimPoint(Vec3d eye, LivingEntity target) {
        Box box = target.getBoundingBox();
        double marginX = Math.min(0.11, (box.maxX - box.minX) * 0.22);
        double marginY = Math.min(0.14, (box.maxY - box.minY) * 0.14);
        double marginZ = Math.min(0.11, (box.maxZ - box.minZ) * 0.22);

        // Лёгкая поправка на движение цели (0.4 тика), чтобы при пинге луч не отставал от хитбокса
        double leadX = (target.getX() - target.prevX) * 0.4;
        double leadZ = (target.getZ() - target.prevZ) * 0.4;

        double cx = MathHelper.clamp(eye.x, box.minX + marginX, box.maxX - marginX);
        double cy = box.minY + (box.maxY - box.minY) * swingHeightRatio;
        double cz = MathHelper.clamp(eye.z, box.minZ + marginZ, box.maxZ - marginZ);

        Vec3d center = box.getCenter();
        double ax = MathHelper.lerp(0.48, cx, center.x) + leadX + swingOffX;
        double ay = cy + swingOffY;
        double az = MathHelper.lerp(0.48, cz, center.z) + leadZ + swingOffZ;

        return new Vec3d(
                MathHelper.clamp(ax, box.minX + marginX, box.maxX - marginX),
                MathHelper.clamp(ay, box.minY + marginY, box.maxY - marginY),
                MathHelper.clamp(az, box.minZ + marginZ, box.maxZ - marginZ)
        );
    }

    private static double eyeToBoxDistanceSq(Vec3d eye, Box box) {
        double cx = MathHelper.clamp(eye.x, box.minX, box.maxX);
        double cy = MathHelper.clamp(eye.y, box.minY, box.maxY);
        double cz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
        return eye.squaredDistanceTo(cx, cy, cz);
    }

    private static boolean isBlockedByWall(MinecraftClient client, ClientPlayerEntity player, Vec3d eye, Vec3d point) {
        BlockHitResult hit = client.world.raycast(new RaycastContext(
                eye, point, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player
        ));
        return hit.getType() == HitResult.Type.BLOCK;
    }

    private static boolean isRisingForJumpCrit(ClientPlayerEntity player) {
        if (player.isOnGround() || player.isTouchingWater() || player.isInLava()
                || player.isClimbing() || player.hasVehicle() || player.getAbilities().flying
                || player.hasStatusEffect(StatusEffects.BLINDNESS)) {
            return false;
        }
        return player.fallDistance <= 0.04f || player.getVelocity().y >= -0.02;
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
}