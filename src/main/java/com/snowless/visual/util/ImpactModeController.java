package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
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
    private static float yawRemainder = 0.0f;
    private static float pitchRemainder = 0.0f;

    private static long lastFrameNanos = System.nanoTime();
    private static long lastSnapshotMs = 0L;
    private static long lastVisibleMs = 0L;

    // Плавающая задержка реакции (155–235 мс)
    private static long reactionDelayMs = 185L;
    private static long nextReactionShiftMs = 0L;

    // Смена целевой области (левое/правое плечо, грудь)
    private static double zoneOffsetX = 0.0;
    private static double zoneOffsetY = 0.62;
    private static long nextZoneShiftMs = 0L;

    // Пауза на перехват мыши после длинной дуги (72–86°)
    private static float continuousYawAccum = 0.0f;
    private static int lastYawSign = 0;
    private static float nextSwipeThreshold = 78.0f;
    private static long swipePauseUntilMs = 0L;

    // Окно дестабилизации после получения нокбэка
    private static int lastHurtTime = 0;
    private static long knockbackUntilMs = 0L;
    private static long knockbackRecoverEndMs = 0L;

    private ImpactModeController() {}

    public static void toggle(MinecraftClient client) {
        if (client == null || client.player == null) return;

        if (enabled) {
            releaseToDecay(client.player, true, "Impact Mode выключен");
            return;
        }

        enabled = true;
        HISTORY.clear();
        yawRemainder = 0.0f;
        pitchRemainder = 0.0f;
        continuousYawAccum = 0.0f;
        lastYawSign = 0;
        lastFrameNanos = System.nanoTime();
        long now = System.currentTimeMillis();
        randomizeReactionAndZone(now);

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
        continuousYawAccum = 0.0f;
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

        // Если были в ожидании — фиксируемся на цели, которую ударили
        if (lockedTarget == null) {
            double maxDist = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactRange() : 4.2;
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
        if (state == State.TRACKING && lockedTarget != null) return "TRACK";
        if (enabled && lockedTarget == null) return "WAIT";
        if (state == State.DECAYING) return "DECAY";
        return "OFF";
    }

    public static String getLockedTargetName() {
        return (lockedTarget != null && lockedTarget.isAlive()) ? lockedTarget.getName().getString() : "";
    }

    // Порог перехвата мышью: мелкий тремор глушится, резкий рывок рукой сразу отдаёт контроль
    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!isTracking() || player == null) return false;
        float threshold = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactOverrideThreshold() : 45.0f;
        double impulse = Math.hypot(cursorDeltaX, cursorDeltaY);

        if (impulse >= threshold) {
            releaseToDecay(player, true, "Impact Mode снят рукой");
            return false; // Пропускаем оригинальный резкий поворот на 100%
        }

        // Мелкие движения руки ослабляем до 25%, чтобы не сбивать наводку, но сохранять живую картину
        applyingRotation = true;
        try {
            player.changeLookDirection(cursorDeltaX * 0.25, cursorDeltaY * 0.25);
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
            HISTORY.clear();
            return;
        }

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        long now = System.currentTimeMillis();

        // Детект получения нокбэка
        if (cfg != null && cfg.impactKnockbackPause) {
            if (player.hurtTime > lastHurtTime && player.hurtTime > 0) {
                long pause = 140L + RANDOM.nextInt(75);
                knockbackUntilMs = now + pause;
                knockbackRecoverEndMs = knockbackUntilMs + 90L;
            }
        }
        lastHurtTime = player.hurtTime;

        if (!enabled) return;

        if (!player.isAlive()) {
            releaseToDecay(player, false, null);
            return;
        }

        // Если открыто меню/инвентарь — не крутим камеру, но сам режим не ломаем (кроме снятия трекинга)
        if (client.currentScreen != null) {
            yawVel = 0.0f;
            pitchVel = 0.0f;
            return;
        }

        double maxDist = cfg != null ? cfg.getImpactRange() : 4.2;

        if (lockedTarget != null) {
            // Цель умерла или вышла из радиуса -> DECAYING без авто-переброса на следующего игрока
            if (!isValidTarget(player, lockedTarget) || player.distanceTo(lockedTarget) > maxDist + 0.6) {
                releaseToDecay(player, true, "Impact Mode: цель потеряна");
                return;
            }
            TargetTracker.setTarget(lockedTarget);

            // Запись истории координат для буфера задержки реакции
            if (now - lastSnapshotMs >= 20L) {
                lastSnapshotMs = now;
                HISTORY.addLast(new TargetSnapshot(
                        now, lockedTarget.getX(), lockedTarget.getY(), lockedTarget.getZ(),
                        lockedTarget.getWidth(), lockedTarget.getHeight()
                ));
                while (HISTORY.size() > 24) HISTORY.removeFirst();
            }

            if (now >= nextReactionShiftMs) {
                reactionDelayMs = 155L + RANDOM.nextInt(80);
                nextReactionShiftMs = now + 900L + RANDOM.nextInt(700);
            }
            if (now >= nextZoneShiftMs) {
                zoneOffsetX = (RANDOM.nextDouble() - 0.5) * 0.34;
                zoneOffsetY = 0.52 + RANDOM.nextDouble() * 0.22;
                nextZoneShiftMs = now + 1100L + RANDOM.nextInt(1200);
            }
        } else {
            LivingEntity candidate = findInitialTarget(client);
            if (candidate != null) {
                lockOn(player, candidate, now);
            }
        }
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

        // Фаза плавного затухания инерции DECAYING (120–180 мс)
        if (state == State.DECAYING || !enabled || lockedTarget == null) {
            float decay = (float) Math.exp(-15.5 * dt);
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

        // Пауза при еде, питье зелий, щите или луке
        if (cfg != null && cfg.impactPauseOnUse && player.isUsingItem()) {
            dampVelocities(client, player, dt);
            return;
        }

        // Проверка видимости по 3 контрольным точкам + Grace Period (220 мс)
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

        // Получаем координаты цели (из буфера задержки реакции или текущие интерполированные)
        TargetSnapshot sample = sampleTargetPosition(lockedTarget, tickDelta, nowMs, cfg != null && cfg.impactReactionLag);

        double dxCenter = sample.x - eye.x;
        double dzCenter = sample.z - eye.z;
        double horizDist = Math.hypot(dxCenter, dzCenter);

        // Ближняя мёртвая зона (0.55–1.10 блока), чтобы не было разворота на 180° при проходе сквозь врага
        float distFactor;
        if (horizDist < 0.55) {
            distFactor = 0.0f;
        } else if (horizDist < 1.10) {
            distFactor = (float) ((horizDist - 0.55) / 0.55);
        } else {
            distFactor = 1.0f;
        }

        if (distFactor <= 0.01f) {
            dampVelocities(client, player, dt);
            return;
        }

        // Строим хитбокс и внутреннюю зону (отступ 22% от краёв)
        double halfW = sample.width * 0.5;
        double h = sample.height;
        Box box = new Box(sample.x - halfW, sample.y, sample.z - halfW, sample.x + halfW, sample.y + h, sample.z + halfW);

        double marginX = halfW * 0.44;
        double marginZ = halfW * 0.44;
        double minY = box.minY + h * 0.28;
        double maxY = box.maxY - h * 0.14;

        double dist3D = eye.distanceTo(new Vec3d(sample.x, sample.y + h * 0.55, sample.z));
        Vec3d lookRayPoint = eye.add(player.getRotationVec(tickDelta).multiply(dist3D));

        // Мёртвая зона внутри хитбокса: если взгляд уже внутри, не тянем жёстко в центр
        boolean insideBoxHoriz = lookRayPoint.x >= box.minX + marginX * 0.5 && lookRayPoint.x <= box.maxX - marginX * 0.5
                && lookRayPoint.z >= box.minZ + marginZ * 0.5 && lookRayPoint.z <= box.maxZ - marginZ * 0.5;

        double aimX = MathHelper.clamp(lookRayPoint.x, box.minX + marginX, box.maxX - marginX);
        double aimZ = MathHelper.clamp(lookRayPoint.z, box.minZ + marginZ, box.maxZ - marginZ);
        double preferredY = box.minY + h * zoneOffsetY;
        double aimY = MathHelper.clamp(MathHelper.lerp(0.35, lookRayPoint.y, preferredY), minY, maxY);

        // Апериодический плавный шум (1D Value Noise) вместо повторяющихся синусоид
        if (cfg == null || cfg.impactOrganicNoise) {
            double t = (nowMs % 600000L) / 1000.0;
            double nx = fbm1D(t * 1.35 + 11.7) * halfW * 0.24 + zoneOffsetX * halfW;
            double ny = fbm1D(t * 1.05 + 47.3) * h * 0.07;
            double nz = fbm1D(t * 1.25 + 89.1) * halfW * 0.24;

            aimX = MathHelper.clamp(aimX + nx, box.minX + marginX, box.maxX - marginX);
            aimY = MathHelper.clamp(aimY + ny, minY, maxY);
            aimZ = MathHelper.clamp(aimZ + nz, box.minZ + marginZ, box.maxZ - marginZ);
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

        // Лимит сектора обзора (FOV)
        float maxFov = cfg != null ? cfg.getImpactFov() : 70.0f;
        if (Math.hypot(yawErr, pitchErr) > maxFov) {
            dampVelocities(client, player, dt);
            return;
        }

        // Широкая вертикальная мёртвая зона (от пояса до макушки) — не киваем за прыжками врага
        float pitchTop = (float) -Math.toDegrees(Math.atan2((box.maxY - h * 0.08) - eye.y, horiz));
        float pitchBot = (float) -Math.toDegrees(Math.atan2((box.minY + h * 0.30) - eye.y, horiz));
        if (curPitch >= pitchTop && curPitch <= pitchBot) {
            pitchErr *= 0.12f;
        }
        if (insideBoxHoriz && Math.abs(yawErr) < 2.2f) {
            yawErr *= 0.15f;
        }

        // Пауза на «перехват мыши» после длинной дуги в одну сторону
        if (nowMs < swipePauseUntilMs) {
            dampVelocities(client, player, dt);
            return;
        }

        // Множитель окна нокбэка (15–25% жёсткости на 140–215 мс после удара)
        float kbFactor = 1.0f;
        if (nowMs < knockbackUntilMs) {
            kbFactor = 0.20f;
        } else if (nowMs < knockbackRecoverEndMs) {
            float t = (float) (nowMs - knockbackUntilMs) / Math.max(1f, (float) (knockbackRecoverEndMs - knockbackUntilMs));
            kbFactor = 0.20f + 0.80f * t;
        }

        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.58f;
        float strength = distFactor * kbFactor;

        // Разделение осей: Yaw быстрее, Pitch в ~1.7 раза ленивее + лёгкий инерционный выбег (damping ratio < 1)
        float yawStiffness = (36.0f + smooth * 135.0f) * strength;
        float yawDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, yawStiffness)) * 0.84f;

        float pitchStiffness = yawStiffness * 0.56f;
        float pitchDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, pitchStiffness)) * 0.90f;

        yawVel += (yawErr * yawStiffness - yawVel * yawDamping) * dt;
        pitchVel += (pitchErr * pitchStiffness - pitchVel * pitchDamping) * dt;

        // Естественная дуга запястья (лёгкая связность Yaw -> Pitch при быстром горизонтальном повороте)
        pitchVel += Math.abs(yawVel) * 0.012f * (float) Math.sin(nowMs * 0.004) * dt * 20.0f;

        // Потолок угловой скорости (град/сек)
        float maxYawSpeed = 165.0f + smooth * 260.0f;
        float maxPitchSpeed = maxYawSpeed * 0.58f;
        yawVel = MathHelper.clamp(yawVel, -maxYawSpeed, maxYawSpeed);
        pitchVel = MathHelper.clamp(pitchVel, -maxPitchSpeed, maxPitchSpeed);

        float stepYaw = yawVel * dt;
        float stepPitch = pitchVel * dt;

        // Учёт накопленного угла для имитации перехвата мыши на коврике
        int sign = stepYaw > 0.04f ? 1 : (stepYaw < -0.04f ? -1 : 0);
        if (sign != 0) {
            if (sign == lastYawSign) {
                continuousYawAccum += Math.abs(stepYaw);
            } else {
                continuousYawAccum = Math.abs(stepYaw);
                lastYawSign = sign;
            }
            if (continuousYawAccum >= nextSwipeThreshold) {
                swipePauseUntilMs = nowMs + 85L + RANDOM.nextInt(55);
                continuousYawAccum = 0.0f;
                nextSwipeThreshold = 72.0f + RANDOM.nextFloat() * 16.0f;
            }
        } else {
            continuousYawAccum = Math.max(0.0f, continuousYawAccum - 60.0f * dt);
        }

        applyQuantizedDelta(client, player, stepYaw, stepPitch);
    }

    private static void dampVelocities(MinecraftClient client, ClientPlayerEntity player, float dt) {
        float decay = (float) Math.exp(-14.0 * dt);
        yawVel *= decay;
        pitchVel *= decay;
        if (Math.hypot(yawVel, pitchVel) > 2.0) {
            applyQuantizedDelta(client, player, yawVel * dt, pitchVel * dt);
        }
    }

    // Привязка к шагу чувствительности мыши (GCD) + применение через ванильный changeLookDirection
    private static void applyQuantizedDelta(MinecraftClient client, ClientPlayerEntity player, float rawYaw, float rawPitch) {
        float gcd = getMouseGcdStep(client);
        float outYaw = rawYaw;
        float outPitch = rawPitch;

        if (gcd > 1e-5f) {
            yawRemainder += rawYaw;
            pitchRemainder += rawPitch;
            outYaw = Math.round(yawRemainder / gcd) * gcd;
            outPitch = Math.round(pitchRemainder / gcd) * gcd;
            yawRemainder -= outYaw;
            pitchRemainder -= outPitch;
        }

        if (Math.abs(outYaw) < 1e-5f && Math.abs(outPitch) < 1e-5f) return;

        applyingRotation = true;
        try {
            // Ванильный changeLookDirection умножает вход на 0.15 и корректно обновляет yaw/pitch И prevYaw/prevPitch
            player.changeLookDirection(outYaw / 0.15, outPitch / 0.15);
        } finally {
            applyingRotation = false;
        }
    }

    private static TargetSnapshot sampleTargetPosition(LivingEntity target, float tickDelta, long nowMs, boolean useLag) {
        double curX = MathHelper.lerp(tickDelta, target.prevX, target.getX());
        double curY = MathHelper.lerp(tickDelta, target.prevY, target.getY());
        double curZ = MathHelper.lerp(tickDelta, target.prevZ, target.getZ());

        if (!useLag || HISTORY.size() < 2) {
            return new TargetSnapshot(nowMs, curX, curY, curZ, target.getWidth(), target.getHeight());
        }

        long queryTime = nowMs - reactionDelayMs;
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

    private static float getMouseGcdStep(MinecraftClient client) {
        if (client == null || client.options == null) return 0.0f;
        float sens = client.options.getMouseSensitivity().getValue().floatValue();
        float f = sens * 0.6f + 0.2f;
        return f * f * f * 1.2f;
    }

    private static void randomizeReactionAndZone(long nowMs) {
        reactionDelayMs = 155L + RANDOM.nextInt(80);
        nextReactionShiftMs = nowMs + 900L + RANDOM.nextInt(600);
        zoneOffsetX = (RANDOM.nextDouble() - 0.5) * 0.26;
        zoneOffsetY = 0.55 + RANDOM.nextDouble() * 0.18;
        nextZoneShiftMs = nowMs + 1100L + RANDOM.nextInt(900);
        nextSwipeThreshold = 72.0f + RANDOM.nextFloat() * 14.0f;
    }

    private static LivingEntity findInitialTarget(MinecraftClient client) {
        double maxDist = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactRange() : 4.2;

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
            if (dot < 0.86) continue;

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
        if (entity instanceof PlayerEntity p && (p.isCreative() || p.isSpectator())) return false;
        return true;
    }
}