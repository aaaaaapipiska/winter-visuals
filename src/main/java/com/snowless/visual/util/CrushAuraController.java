package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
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

import java.util.Random;
import java.util.regex.Pattern;

public final class CrushAuraController {
    private enum Phase { IDLE, PRIMING, READY_TO_ATTACK, RETURNING }

    private static final Pattern VALID_MC_NAME = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");
    private static final Random RANDOM = new Random();

    private static Phase phase = Phase.IDLE;
    private static LivingEntity queuedTarget = null;
    private static float silentYaw = 0.0f;
    private static float silentPitch = 0.0f;
    private static float lastSentYaw = 0.0f;
    private static float lastSentPitch = 0.0f;
    private static boolean hasLastSent = false;
    private static long lastRedirectMs = 0L;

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
    }

    public static boolean hasActiveSilentYaw() {
        return phase == Phase.PRIMING || phase == Phase.RETURNING;
    }

    public static boolean shouldApplySilentRotation() {
        return (phase == Phase.PRIMING || phase == Phase.RETURNING)
                && Float.isFinite(silentYaw) && Float.isFinite(silentPitch);
    }

    public static float getSilentYaw() {
        return silentYaw;
    }

    public static float getSilentPitch() {
        return MathHelper.clamp(silentPitch, -89.9f, 89.9f);
    }

    // Вызывается из MinecraftClientMixin при нажатии ЛКМ мимо цели
    public static boolean tryInterceptMiss(MinecraftClient client) {
        if (!isEnabled() || client == null || client.player == null || client.world == null) return false;
        if (client.currentScreen != null) return false;
        if (ImpactModeController.isTracking()) return false; // не конфликтуем с Impact Mode
        if (phase != Phase.IDLE) return true; // уже готовим удар в этом/следующем тике

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (!player.isAlive() || player.isSpectator() || player.isUsingItem()) return false;

        // Анти-спам кликами и сохранение крита
        if (player.getAttackCooldownProgress(0.5f) < cfg.getCrushAuraMinCd()) return false;
        if (cfg.crushAuraSmartCrit && isRisingForJumpCrit(player)) return false;

        long now = System.currentTimeMillis();
        if (now - lastRedirectMs < 130L) return false;

        LivingEntity target = resolveTarget(client, player, cfg);
        if (target == null) return false;

        // Если игрок смотрит в блок ближе самой цели — даём спокойно копать
        if (client.crosshairTarget instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            double blockDistSq = player.getEyePos().squaredDistanceTo(bhr.getPos());
            double targetDistSq = eyeToBoxDistanceSq(player.getEyePos(), target.getBoundingBox());
            if (blockDistSq < targetDistSq - 0.15) return false;
        }

        Vec3d aimPoint = computeAimPoint(player.getEyePos(), target.getBoundingBox());
        if (cfg.crushAuraWallCheck && isBlockedByWall(client, player, player.getEyePos(), aimPoint)) {
            return false;
        }

        float[] angles = computeQuantizedAngles(client, player, player.getEyePos(), aimPoint);
        if (angles == null) return false;

        queuedTarget = target;
        silentYaw = angles[0];
        silentPitch = angles[1];
        phase = Phase.PRIMING;
        lastRedirectMs = now;
        TargetTracker.setTarget(target);
        return true;
    }

    // Вызывается в START_CLIENT_TICK (строго ДО sendMovementPackets -> без Post-флага)
    public static void onStartTick(MinecraftClient client) {
        if (client == null || client.player == null || client.world == null) {
            reset();
            hasLastSent = false;
            return;
        }

        if (phase != Phase.READY_TO_ATTACK) return;

        ClientPlayerEntity player = client.player;
        SnowlessConfig cfg = SnowlessClient.CONFIG;

        boolean canHit = cfg != null && cfg.crushAura
                && client.interactionManager != null
                && client.currentScreen == null
                && player.isAlive()
                && !player.isSpectator()
                && !player.isUsingItem()
                && isValidTarget(player, queuedTarget);

        if (canHit) {
            Vec3d eye = player.getEyePos();
            double distSq = eyeToBoxDistanceSq(eye, queuedTarget.getBoundingBox());
            double maxRange = cfg.getCrushAuraRange();
            Vec3d checkPoint = computeAimPoint(eye, queuedTarget.getBoundingBox());

            boolean inReach = distSq <= maxRange * maxRange;
            boolean visible = !cfg.crushAuraWallCheck || !isBlockedByWall(client, player, eye, checkPoint);

            if (inReach && visible) {
                if (cfg.crushAuraSmartCrit && !player.isOnGround() && player.fallDistance > 0.05f && player.isSprinting()) {
                    player.setSprinting(false);
                }
                client.interactionManager.attackEntity(player, queuedTarget);
                player.swingHand(Hand.MAIN_HAND);
            }
        }

        // Плавно начинаем возврат серверного угла к реальной камере (без резкого снапа)
        float[] halfBack = quantizeStepTowards(client,
                hasLastSent ? lastSentYaw : silentYaw,
                hasLastSent ? lastSentPitch : silentPitch,
                player.getYaw(),
                player.getPitch(),
                0.55f);
        silentYaw = halfBack[0];
        silentPitch = halfBack[1];
        queuedTarget = null;
        phase = Phase.RETURNING;
    }

    // Вызывается в ClientPlayerEntityMixin после sendMovementPackets()
    public static void onMovementPacketSent(float sentYaw, float sentPitch) {
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        hasLastSent = true;

        if (phase == Phase.PRIMING) {
            phase = Phase.READY_TO_ATTACK;
        } else if (phase == Phase.RETURNING) {
            phase = Phase.IDLE;
        }
    }

    private static LivingEntity resolveTarget(MinecraftClient client, ClientPlayerEntity player, SnowlessConfig cfg) {
        LivingEntity primary = TargetTracker.getEspTarget();
        if (matchesCrushFilters(player, primary, cfg)) return primary;

        LivingEntity secondary = TargetTracker.getTarget();
        if (secondary != primary && matchesCrushFilters(player, secondary, cfg)) return secondary;

        return null;
    }

    private static boolean matchesCrushFilters(ClientPlayerEntity player, LivingEntity target, SnowlessConfig cfg) {
        if (!isValidTarget(player, target)) return false;

        Vec3d eye = player.getEyePos();
        double maxRange = cfg.getCrushAuraRange();
        if (eyeToBoxDistanceSq(eye, target.getBoundingBox()) > maxRange * maxRange) return false;

        Vec3d center = target.getBoundingBox().getCenter();
        double dx = center.x - eye.x;
        double dy = center.y - eye.y;
        double dz = center.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1e-4) return true;

        float targetYaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        float yawDiff = Math.abs(MathHelper.wrapDegrees(targetYaw - player.getYaw()));
        float pitchDiff = Math.abs(targetPitch - player.getPitch());

        return Math.hypot(yawDiff, pitchDiff) <= cfg.getCrushAuraFov();
    }

    private static Vec3d computeAimPoint(Vec3d eye, Box box) {
        // Ближайшая точка на хитбоксе, смещённая на 42% к центру для надёжного попадания при пинге
        double marginX = Math.min(0.11, (box.maxX - box.minX) * 0.22);
        double marginY = Math.min(0.14, (box.maxY - box.minY) * 0.14);
        double marginZ = Math.min(0.11, (box.maxZ - box.minZ) * 0.22);

        double cx = MathHelper.clamp(eye.x, box.minX + marginX, box.maxX - marginX);
        double cy = MathHelper.clamp(eye.y, box.minY + marginY, box.maxY - marginY);
        double cz = MathHelper.clamp(eye.z, box.minZ + marginZ, box.maxZ - marginZ);

        Vec3d center = box.getCenter();
        double ax = MathHelper.lerp(0.42, cx, center.x) + (RANDOM.nextDouble() - 0.5) * 0.04;
        double ay = MathHelper.lerp(0.35, cy, center.y) + (RANDOM.nextDouble() - 0.5) * 0.04;
        double az = MathHelper.lerp(0.42, cz, center.z) + (RANDOM.nextDouble() - 0.5) * 0.04;

        return new Vec3d(
                MathHelper.clamp(ax, box.minX + marginX, box.maxX - marginX),
                MathHelper.clamp(ay, box.minY + marginY, box.maxY - marginY),
                MathHelper.clamp(az, box.minZ + marginZ, box.maxZ - marginZ)
        );
    }

    private static float[] computeQuantizedAngles(MinecraftClient client, ClientPlayerEntity player, Vec3d eye, Vec3d aim) {
        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1e-4) return null;

        float rawYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float rawPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -89.9f, 89.9f);
        if (!Float.isFinite(rawYaw) || !Float.isFinite(rawPitch)) return null;

        float refYaw = hasLastSent ? lastSentYaw : player.getYaw();
        float refPitch = hasLastSent ? lastSentPitch : player.getPitch();
        return quantizeStepTowards(client, refYaw, refPitch, rawYaw, rawPitch, 1.0f);
    }

    private static float[] quantizeStepTowards(MinecraftClient client, float fromYaw, float fromPitch,
                                               float toYaw, float toPitch, float factor) {
        double sens = (client != null && client.options != null)
                ? client.options.getMouseSensitivity().getValue() : 0.5;
        double f = sens * 0.6 + 0.2;
        double gcd = Math.max(1e-4, f * f * f * 8.0 * 0.15);

        float dYaw = MathHelper.wrapDegrees(toYaw - fromYaw) * factor;
        float dPitch = (toPitch - fromPitch) * factor;

        long stepsYaw = Math.round(dYaw / gcd);
        long stepsPitch = Math.round(dPitch / gcd);

        // Защита от нулевого дубликата на шаге прицеливания
        if (stepsYaw == 0L && stepsPitch == 0L && factor >= 0.99f) {
            stepsYaw = RANDOM.nextBoolean() ? 1L : -1L;
        }

        float outYaw = fromYaw + (float) (stepsYaw * gcd);
        float outPitch = MathHelper.clamp(fromPitch + (float) (stepsPitch * gcd), -89.9f, 89.9f);
        return new float[]{outYaw, outPitch};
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
                if (!hasEquip && !p.isOnGround() && p.age < 40) return false;
            }
        }
        return true;
    }
}