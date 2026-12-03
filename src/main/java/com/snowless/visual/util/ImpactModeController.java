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

    // Небольшой живой разброс вокруг выбранного в ползунке времени реакции
    private static long reactionJitterMs = 0L;
    private static long nextReactionShiftMs = 0L;

    // Смена целевой области (левое/правое плечо, грудь)
    private static double zoneOffsetX = 0.0;
    private static double zoneOffsetY = 0.62;
    private static long nextZoneShiftMs = 0L;

    // Пауза на перехват мыши после длинной дуги (только на низких/средних скоростях)
    private static float continuousYawAccum = 0.0f;
    private static int lastYawSign = 0;
    private static float nextSwipeThreshold = 98.0f;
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

    public static boolean onUserMouseMove(ClientPlayerEntity player, double cursorDeltaX, double cursorDeltaY) {
        if (!isTracking() || player == null) return false;
        float threshold = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getImpactOverrideThreshold() : 55.0f;
        double impulse = Math.hypot(cursorDeltaX, cursorDeltaY);

        if (impulse >= threshold) {
            releaseToDecay(player, true, "Impact Mode снят рукой");
            return false;
        }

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

        if (cfg != null && cfg.impactKnockbackPause) {
            if (player.hurtTime > lastHurtTime && player.hurtTime > 0) {
                long pause = 120L + RANDOM.nextInt(60);
                knockbackUntilMs = now + pause;
                knockbackRecoverEndMs = knockbackUntilMs + 80L;
            }
        }
        lastHurtTime = player.hurtTime;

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

        double maxDist = cfg != null ? cfg.getImpactRange() : 4.2;

        if (lockedTarget != null) {
            if (!isValidTarget(player, lockedTarget) || player.distanceTo(lockedTarget) > maxDist + 0.6) {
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
                int baseMs = cfg != null ? cfg.getImpactReactionMs() : 35;
                int spread = Math.max(0, Math.round(baseMs * 0.18f));
                reactionJitterMs = spread > 0 ? (RANDOM.nextInt(spread * 2 + 1) - spread) : 0L;
                nextReactionShiftMs = now + 850L + RANDOM.nextInt(650);
            }
            if (now >= nextZoneShiftMs) {
                zoneOffsetX = (RANDOM.nextDouble() - 0.5) * 0.30;
                zoneOffsetY = 0.54 + RANDOM.nextDouble() * 0.20;
                nextZoneShiftMs = now + 1100L + RANDOM.nextInt(1100);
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

        int reactionMs = cfg != null ? cfg.getImpactReactionMs() : 35;
        TargetSnapshot sample = sampleTargetPosition(lockedTarget, tickDelta, nowMs, reactionMs);

        double dxCenter = sample.x - eye.x;
        double dzCenter = sample.z - eye.z;
        double horizDist = Math.hypot(dxCenter, dzCenter);

        // Ближняя мёртвая зона (0.45–0.95 блока), чтобы не было разворота на 180° при проходе вплотную
        float distFactor;
        if (horizDist < 0.45) {
            distFactor = 0.0f;
        } else if (horizDist < 0.95) {
            distFactor = (float) ((horizDist - 0.45) / 0.50);
        } else {
            distFactor = 1.0f;
        }

        if (distFactor <= 0.01f) {
            dampVelocities(client, player, dt);
            return;
        }

        float smooth = cfg != null ? cfg.getImpactSmooth() : 0.72f;

        double halfW = sample.width * 0.5;
        double h = sample.height;
        Box box = new Box(sample.x - halfW, sample.y, sample.z - halfW, sample.x + halfW, sample.y + h, sample.z + halfW);

        double marginX = halfW * 0.40;
        double marginZ = halfW * 0.40;
        double minY = box.minY + h * 0.28;
        double maxY = box.maxY - h * 0.14;

        double dist3D = eye.distanceTo(new Vec3d(sample.x, sample.y + h * 0.55, sample.z));
        Vec3d lookRayPoint = eye.add(player.getRotationVec(tickDelta).multiply(dist3D));

        boolean insideBoxHoriz = lookRayPoint.x >= box.minX + marginX * 0.5 && lookRayPoint.x <= box.maxX - marginX * 0.5
                && lookRayPoint.z >= box.minZ + marginZ * 0.5 && lookRayPoint.z <= box.maxZ - marginZ * 0.5;

        double aimX = MathHelper.clamp(lookRayPoint.x, box.minX + marginX, box.maxX - marginX);
        double aimZ = MathHelper.clamp(lookRayPoint.z, box.minZ + marginZ, box.maxZ - marginZ);
        double preferredY = box.minY + h * zoneOffsetY;
        double aimY = MathHelper.clamp(MathHelper.lerp(0.45 + smooth * 0.35, lookRayPoint.y, preferredY), minY, maxY);

        if (cfg == null || cfg.impactOrganicNoise) {
            double t = (nowMs % 600000L) / 1000.0;
            double noiseScale = 1.0 - smooth * 0.45;
            double nx = fbm1D(t * 1.45 + 11.7) * halfW * 0.22 * noiseScale + zoneOffsetX * halfW;
            double ny = fbm1D(t * 1.15 + 47.3) * h * 0.06 * noiseScale;
            double nz = fbm1D(t * 1.35 + 89.1) * halfW * 0.22 * noiseScale;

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

        float maxFov = cfg != null ? cfg.getImpactFov() : 75.0f;
        if (Math.hypot(yawErr, pitchErr) > maxFov) {
            dampVelocities(client, player, dt);
            return;
        }

        // На высокой скорости не душим тягу внутри хитбокса, чтобы не отставать от быстрых стрейфов
        float boxHold = MathHelper.lerp(smooth, 0.30f, 0.90f);
        float pitchTop = (float) -Math.toDegrees(Math.atan2((box.maxY - h * 0.08) - eye.y, horiz));
        float pitchBot = (float) -Math.toDegrees(Math.atan2((box.minY + h * 0.30) - eye.y, horiz));
        if (curPitch >= pitchTop && curPitch <= pitchBot) {
            pitchErr *= boxHold;
        }
        if (insideBoxHoriz && Math.abs(yawErr) < 2.4f) {
            yawErr *= boxHold;
        }

        if (nowMs < swipePauseUntilMs) {
            dampVelocities(client, player, dt);
            return;
        }

        float kbFactor = 1.0f;
        if (nowMs < knockbackUntilMs) {
            kbFactor = 0.25f;
        } else if (nowMs < knockbackRecoverEndMs) {
            float t = (float) (nowMs - knockbackUntilMs) / Math.max(1f, (float) (knockbackRecoverEndMs - knockbackUntilMs));
            kbFactor = 0.25f + 0.75f * t;
        }

        float strength = distFactor * kbFactor;

        // Быстрая пружина с упреждением угловой скорости цели (без отставания при беге/стрейфах)
        float yawStiffness = (60.0f + smooth * 540.0f) * strength;
        float yawDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, yawStiffness)) * 0.88f;

        float pitchStiffness = yawStiffness * 0.78f;
        float pitchDamping = 2.0f * (float) Math.sqrt(Math.max(1.0f, pitchStiffness)) * 0.92f;

        // Компенсация угловой скорости движения противника (убирает хвост отставания при стрейфе)
        double tvx = (lockedTarget.getX() - lockedTarget.prevX) * 20.0;
        double tvz = (lockedTarget.getZ() - lockedTarget.prevZ) * 20.0;
        double rSq = Math.max(0.45, dxCenter * dxCenter + dzCenter * dzCenter);
        float targetAngVelYaw = (float) Math.toDegrees((dxCenter * tvz - dzCenter * tvx) / rSq);
        float ffWeight = smooth * Math.max(0.0f, 1.0f - reactionMs / 160.0f) * 0.72f * strength;

        yawVel += (yawErr * yawStiffness - (yawVel - targetAngVelYaw * ffWeight) * yawDamping) * dt;
        pitchVel += (pitchErr * pitchStiffness - pitchVel * pitchDamping) * dt;

        float maxYawSpeed = 220.0f + smooth * 680.0f;
        float maxPitchSpeed = maxYawSpeed * 0.75f;
        yawVel = MathHelper.clamp(yawVel, -maxYawSpeed, maxYawSpeed);
        pitchVel = MathHelper.clamp(pitchVel, -maxPitchSpeed, maxPitchSpeed);

        float stepYaw = yawVel * dt;
        float stepPitch = pitchVel * dt;

        // Пауза на перехват мыши только при мягкой скорости (< 75%)
        if (smooth < 0.75f) {
            int sign = stepYaw > 0.04f ? 1 : (stepYaw < -0.04f ? -1 : 0);
            if (sign != 0) {
                if (sign == lastYawSign) {
                    continuousYawAccum += Math.abs(stepYaw);
                } else {
                    continuousYawAccum = Math.abs(stepYaw);
                    lastYawSign = sign;
                }
                if (continuousYawAccum >= nextSwipeThreshold) {
                    swipePauseUntilMs = nowMs + 70L + RANDOM.nextInt(45);
                    continuousYawAccum = 0.0f;
                    nextSwipeThreshold = 95.0f + RANDOM.nextFloat() * 18.0f;
                }
            } else {
                continuousYawAccum = Math.max(0.0f, continuousYawAccum - 80.0f * dt);
            }
        }

        applyQuantizedDelta(client, player, stepYaw, stepPitch);
    }

    private static void dampVelocities(MinecraftClient client, ClientPlayerEntity player, float dt) {
        float decay = (float) Math.exp(-15.0 * dt);
        yawVel *= decay;
        pitchVel *= decay;
        if (Math.hypot(yawVel, pitchVel) > 2.0) {
            applyQuantizedDelta(client, player, yawVel * dt, pitchVel * dt);
        }
    }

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
            player.changeLookDirection(outYaw / 0.15, outPitch / 0.15);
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

    private static float getMouseGcdStep(MinecraftClient client) {
        if (client == null || client.options == null) return 0.0f;
        float sens = client.options.getMouseSensitivity().getValue().floatValue();
        float f = sens * 0.6f + 0.2f;
        return f * f * f * 1.2f;
    }

    private static void randomizeReactionAndZone(long nowMs) {
        reactionJitterMs = 0L;
        nextReactionShiftMs = nowMs + 850L + RANDOM.nextInt(550);
        zoneOffsetX = (RANDOM.nextDouble() - 0.5) * 0.24;
        zoneOffsetY = 0.56 + RANDOM.nextDouble() * 0.16;
        nextZoneShiftMs = nowMs + 1100L + RANDOM.nextInt(900);
        nextSwipeThreshold = 95.0f + RANDOM.nextFloat() * 18.0f;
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