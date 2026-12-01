package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.CrystalParticleRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.UUID;

public final class BestAura {
    private static UUID lockedUuid = null;
    private static String lockedName = "";

    private static LivingEntity currentTarget = null;
    private static boolean silentRotating = false;
    private static float serverYaw = 0.0f;
    private static float serverPitch = 0.0f;
    private static boolean rotInitialized = false;

    private static long lastAttackMs = 0L;
    private static long lastJumpMs = 0L;
    private static int suppressSprintTicks = 0;

    private BestAura() {}

    // Бинд фиксации цели (клавиша G): фиксирует игрока из Target HUD или под прицелом
    public static void toggleLockTarget(MinecraftClient client) {
        if (client == null || client.player == null) return;

        LivingEntity candidate = null;
        if (client.targetedEntity instanceof LivingEntity direct
                && direct != client.player
                && direct.isAlive()
                && !(direct instanceof ArmorStandEntity)) {
            candidate = direct;
        } else {
            LivingEntity hudTarget = TargetTracker.getTarget();
            if (hudTarget != null && hudTarget != client.player && hudTarget.isAlive()) {
                candidate = hudTarget;
            }
        }

        if (candidate != null) {
            if (lockedUuid != null && lockedUuid.equals(candidate.getUuid())) {
                clearLock(client.player, true);
            } else {
                lockedUuid = candidate.getUuid();
                lockedName = candidate.getName().getString();
                TargetTracker.setTarget(candidate);
                client.player.sendMessage(Text.literal("§bBestAura §7• §fФокус: §c" + lockedName), true);
            }
        } else if (lockedUuid != null) {
            clearLock(client.player, true);
        } else {
            client.player.sendMessage(Text.literal("§bBestAura §7• §7Наведись на игрока для фокуса"), true);
        }
    }

    public static void clearLock(ClientPlayerEntity player, boolean notify) {
        lockedUuid = null;
        lockedName = "";
        if (notify && player != null) {
            player.sendMessage(Text.literal("§bBestAura §7• §7Фокус снят (ближайший враг)"), true);
        }
    }

    public static boolean isLocked(LivingEntity entity) {
        return lockedUuid != null && entity != null && lockedUuid.equals(entity.getUuid());
    }

    public static boolean hasLockedTarget() {
        return lockedUuid != null;
    }

    public static String getLockedName() {
        return lockedName;
    }

    public static LivingEntity getCurrentTarget() {
        return currentTarget;
    }

    public static boolean isSilentRotating() {
        return silentRotating;
    }

    public static float getServerYaw() {
        return serverYaw;
    }

    public static float getServerPitch() {
        return serverPitch;
    }

    public static boolean shouldSuppressSprint() {
        return suppressSprintTicks > 0;
    }

    // Вызывается в ClientPlayerEntityMixin прямо перед sendMovementPackets()
    public static void preparePacketRotation(ClientPlayerEntity player) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.bestAura || !SnowlessClient.CONFIG.auraSilentRotate) {
            silentRotating = false;
            rotInitialized = false;
            return;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.world == null || client.currentScreen != null) {
            smoothReturnToCamera(player);
            return;
        }

        LivingEntity target = findTarget(client, player, SnowlessClient.CONFIG.getAuraRange() + 0.65);
        if (target == null) {
            smoothReturnToCamera(player);
            return;
        }

        if (!rotInitialized) {
            serverYaw = player.getYaw();
            serverPitch = player.getPitch();
            rotInitialized = true;
        }

        float[] aim = computeAimAngles(player, target);
        float maxStep = SnowlessClient.CONFIG.getAuraRotateSpeed();
        float yawDiff = MathHelper.wrapDegrees(aim[0] - serverYaw);
        float pitchDiff = aim[1] - serverPitch;

        serverYaw = MathHelper.wrapDegrees(serverYaw + MathHelper.clamp(yawDiff, -maxStep, maxStep));
        serverPitch = MathHelper.clamp(serverPitch + MathHelper.clamp(pitchDiff, -maxStep * 0.85f, maxStep * 0.85f), -89.5f, 89.5f);
        silentRotating = true;

        // Внешне (для 3-го лица и камеры осмотра) голова и корпус смотрят на цель
        player.headYaw = serverYaw;
        float bodyDiff = MathHelper.wrapDegrees(serverYaw - player.bodyYaw);
        player.bodyYaw += bodyDiff * 0.35f;
    }

    private static void smoothReturnToCamera(ClientPlayerEntity player) {
        if (!silentRotating) return;
        float yawDiff = MathHelper.wrapDegrees(player.getYaw() - serverYaw);
        float pitchDiff = player.getPitch() - serverPitch;
        if (Math.abs(yawDiff) < 3.0f && Math.abs(pitchDiff) < 3.0f) {
            silentRotating = false;
            rotInitialized = false;
            return;
        }
        float step = Math.max(30.0f, SnowlessClient.CONFIG.getAuraRotateSpeed() * 0.65f);
        serverYaw = MathHelper.wrapDegrees(serverYaw + MathHelper.clamp(yawDiff, -step, step));
        serverPitch = MathHelper.clamp(serverPitch + MathHelper.clamp(pitchDiff, -step, step), -89.5f, 89.5f);
        player.headYaw = serverYaw;
    }

    public static void tick(MinecraftClient client) {
        if (suppressSprintTicks > 0) suppressSprintTicks--;

        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.bestAura
                || client == null || client.player == null || client.world == null || client.interactionManager == null) {
            currentTarget = null;
            if (client == null || client.player == null) {
                silentRotating = false;
                rotInitialized = false;
            }
            return;
        }

        ClientPlayerEntity player = client.player;
        if (client.currentScreen != null || player.isSpectator() || !player.isAlive()) {
            currentTarget = null;
            return;
        }

        // Проверяем, жива ли зафиксированная цель
        if (lockedUuid != null) {
            LivingEntity lockedEnt = findEntityByUuid(client, lockedUuid);
            if (lockedEnt != null && (!lockedEnt.isAlive() || lockedEnt.isRemoved())) {
                clearLock(player, true);
            }
        }

        // Пауза при еде / использовании предмета / щите
        if (SnowlessClient.CONFIG.auraPauseOnUse && player.isUsingItem()) {
            currentTarget = null;
            return;
        }

        double range = SnowlessClient.CONFIG.getAuraRange();
        LivingEntity target = findTarget(client, player, range);
        currentTarget = target;

        if (target == null) return;

        // Синхронизируем Target HUD и Target ESP с текущей целью ауры
        TargetTracker.setTarget(target);

        boolean canCritEnv = canLandCritInCurrentEnv(player);
        float cooldown = player.getAttackCooldownProgress(0.5f);
        float minCd = SnowlessClient.CONFIG.getAuraCooldownPct();

        // Умный автопрыжок: прыгаем заранее, когда меч почти готов, чтобы удар пришёлся на фазу падения
        if (SnowlessClient.CONFIG.auraAutoJump && canCritEnv && player.isOnGround() && !player.isSneaking()) {
            long now = System.currentTimeMillis();
            long jumpDelayMs = Math.round(SnowlessClient.CONFIG.getAuraJumpInterval() * 1000.0f);
            if (cooldown >= Math.max(0.65f, minCd - 0.25f) && (now - lastJumpMs >= jumpDelayMs)) {
                player.jump();
                lastJumpMs = now;
            }
        }

        // Ждём заполнения полоски отката удара
        if (cooldown < minCd) return;

        // Проверка условий крита
        if (SnowlessClient.CONFIG.auraOnlyCrits && canCritEnv) {
            boolean falling = !player.isOnGround() && player.fallDistance > 0.0f && player.getVelocity().y < -0.02;
            if (!falling) {
                return;
            }
        }

        // Если включён скрытый поворот — дожидаемся, пока поворот успеет довернуться до хитбокса
        if (SnowlessClient.CONFIG.auraSilentRotate) {
            float[] aim = computeAimAngles(player, target);
            float yawErr = Math.abs(MathHelper.wrapDegrees(aim[0] - serverYaw));
            if (yawErr > 32.0f) {
                return;
            }
        }

        long now = System.currentTimeMillis();
        if (now - lastAttackMs < 90L) return;
        lastAttackMs = now;

        // Сброс спринта перед ударом для 100% ванильного крита (спринт в воздухе отменяет крит!)
        boolean droppedSprint = false;
        if (SnowlessClient.CONFIG.auraSprintReset && player.isSprinting() && canCritEnv && !player.isOnGround()) {
            player.setSprinting(false);
            if (player.networkHandler != null) {
                player.networkHandler.sendPacket(new ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.STOP_SPRINTING));
            }
            suppressSprintTicks = 2;
            droppedSprint = true;
        }

        // Наносим удар
        client.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);

        // Запускаем визуальные эффекты удара и трекер убийств
        KillEffectRenderer.onAttack(target);
        if (SnowlessClient.CONFIG.hitColor) {
            HitColorTracker.markHit(target);
        }
        if (SnowlessClient.CONFIG.whiteCrystals) {
            CrystalParticleRenderer.spawnHitBurst(target);
        }

        if (droppedSprint) {
            suppressSprintTicks = 2;
        }
    }

    private static boolean canLandCritInCurrentEnv(ClientPlayerEntity player) {
        return !player.isTouchingWater()
                && !player.isInLava()
                && !player.isClimbing()
                && !player.hasVehicle()
                && !player.getAbilities().flying
                && !player.hasStatusEffect(StatusEffects.BLINDNESS);
    }

    private static LivingEntity findTarget(MinecraftClient client, ClientPlayerEntity player, double maxRange) {
        if (client.world == null) return null;
        Vec3d eye = player.getEyePos();
        double maxRangeSq = maxRange * maxRange;

        // 1. Если цель зафиксирована по бинду — бьём ТОЛЬКО её
        if (lockedUuid != null) {
            LivingEntity locked = findEntityByUuid(client, lockedUuid);
            if (locked == null || !isBasicValid(player, locked)) return null;
            Vec3d nearest = nearestPointOnBox(eye, locked.getBoundingBox());
            if (eye.squaredDistanceTo(nearest) > maxRangeSq) return null;
            if (!SnowlessClient.CONFIG.auraThroughWalls && !hasLineOfSight(client, player, eye, nearest)) return null;
            return locked;
        }

        // 2. Иначе ищем ближайшего подходящего противника в радиусе
        LivingEntity best = null;
        double bestDistSq = maxRangeSq;

        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (!isTargetEligible(player, living)) continue;

            Vec3d nearest = nearestPointOnBox(eye, living.getBoundingBox());
            double dSq = eye.squaredDistanceTo(nearest);
            if (dSq > bestDistSq) continue;

            if (!SnowlessClient.CONFIG.auraThroughWalls && !hasLineOfSight(client, player, eye, nearest)) {
                continue;
            }
            bestDistSq = dSq;
            best = living;
        }
        return best;
    }

    private static LivingEntity findEntityByUuid(MinecraftClient client, UUID uuid) {
        if (client.world == null || uuid == null) return null;
        for (Entity e : client.world.getEntities()) {
            if (e instanceof LivingEntity le && uuid.equals(e.getUuid())) {
                return le;
            }
        }
        return null;
    }

    private static boolean isBasicValid(ClientPlayerEntity player, LivingEntity living) {
        if (living == player || !living.isAlive() || living.isRemoved() || living instanceof ArmorStandEntity) {
            return false;
        }
        if (living instanceof PlayerEntity other && (other.isCreative() || other.isSpectator())) {
            return false;
        }
        return true;
    }

    private static boolean isTargetEligible(ClientPlayerEntity player, LivingEntity living) {
        if (!isBasicValid(player, living)) return false;
        if (SnowlessClient.CONFIG.auraIgnoreInvis && living.isInvisible()) return false;

        boolean isPlayer = living instanceof PlayerEntity;
        if (isPlayer) {
            return SnowlessClient.CONFIG.auraTargetPlayers;
        }
        return SnowlessClient.CONFIG.auraTargetMobs;
    }

    private static Vec3d nearestPointOnBox(Vec3d point, Box box) {
        double x = MathHelper.clamp(point.x, box.minX, box.maxX);
        double y = MathHelper.clamp(point.y, box.minY, box.maxY);
        double z = MathHelper.clamp(point.z, box.minZ, box.maxZ);
        return new Vec3d(x, y, z);
    }

    private static float[] computeAimAngles(ClientPlayerEntity player, LivingEntity target) {
        Vec3d eye = player.getEyePos();
        Box box = target.getBoundingBox();
        // Целимся в ближайшую точку внутри груди/головы хитбокса с микро-отступом от краёв
        double padX = Math.min(0.12, (box.maxX - box.minX) * 0.25);
        double padZ = Math.min(0.12, (box.maxZ - box.minZ) * 0.25);
        double tx = MathHelper.clamp(eye.x, box.minX + padX, box.maxX - padX);
        double tz = MathHelper.clamp(eye.z, box.minZ + padZ, box.maxZ - padZ);
        double ty = MathHelper.clamp(eye.y, box.minY + target.getHeight() * 0.35, box.maxY - target.getHeight() * 0.12);

        double dx = tx - eye.x;
        double dy = ty - eye.y;
        double dz = tz - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);

        float yaw = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float pitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horiz)), -89.5f, 89.5f);
        return new float[]{yaw, pitch};
    }

    private static boolean hasLineOfSight(MinecraftClient client, ClientPlayerEntity player, Vec3d eye, Vec3d targetPoint) {
        BlockHitResult hit = client.world.raycast(new RaycastContext(
                eye, targetPoint,
                RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE,
                player
        ));
        return hit.getType() == HitResult.Type.MISS;
    }
}