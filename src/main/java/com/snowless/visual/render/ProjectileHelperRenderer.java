package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

public final class ProjectileHelperRenderer {
    private static final Random RANDOM = new Random();

    private static class SmokePuff {
        double x, y, z;
        double vx, vy, vz;
        float baseSize;
        int age, maxAge;
        int colorRgb;
    }

    private static class SimResult {
        final List<Vec3d> points = new ArrayList<>(64);
        Vec3d impactPos = null;
        boolean hitEntity = false;
    }

    private static final List<SmokePuff> SMOKE_PUFFS = new ArrayList<>();
    private static final Map<Integer, Vec3d> LAST_ARROW_POS = new LinkedHashMap<>();
    private static Object lastWorldRef = null;

    private ProjectileHelperRenderer() {}

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || client.world == null || client.player == null) {
            SMOKE_PUFFS.clear();
            LAST_ARROW_POS.clear();
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            SMOKE_PUFFS.clear();
            LAST_ARROW_POS.clear();
        }

        Iterator<SmokePuff> it = SMOKE_PUFFS.iterator();
        while (it.hasNext()) {
            SmokePuff p = it.next();
            p.age++;
            if (p.age >= p.maxAge) {
                it.remove();
                continue;
            }
            p.x += p.vx;
            p.y += p.vy;
            p.z += p.vz;
            p.vx *= 0.92;
            p.vz *= 0.92;
        }

        if (!SnowlessClient.CONFIG.arrowSmokeTrail) {
            LAST_ARROW_POS.clear();
            return;
        }

        int col = SnowlessClient.CONFIG.getArrowSmokeColor();
        Map<Integer, Vec3d> seen = new LinkedHashMap<>();

        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof PersistentProjectileEntity proj)) continue;
            Vec3d cur = proj.getPos();
            Vec3d prev = LAST_ARROW_POS.get(proj.getId());
            seen.put(proj.getId(), cur);

            boolean moving = proj.getVelocity().lengthSquared() > 0.0025
                    && (prev == null || prev.squaredDistanceTo(cur) > 0.0004);
            if (!moving) continue;

            int steps = (prev != null) ? 2 : 1;
            for (int s = 0; s < steps; s++) {
                double frac = (s + 0.5) / steps;
                double px = (prev != null) ? MathHelper.lerp(frac, prev.x, cur.x) : cur.x;
                double py = (prev != null) ? MathHelper.lerp(frac, prev.y, cur.y) : cur.y;
                double pz = (prev != null) ? MathHelper.lerp(frac, prev.z, cur.z) : cur.z;

                SmokePuff puff = new SmokePuff();
                puff.x = px + (RANDOM.nextDouble() - 0.5) * 0.04;
                puff.y = py + (RANDOM.nextDouble() - 0.5) * 0.04;
                puff.z = pz + (RANDOM.nextDouble() - 0.5) * 0.04;
                puff.vx = (RANDOM.nextDouble() - 0.5) * 0.009;
                puff.vy = 0.003 + RANDOM.nextDouble() * 0.006;
                puff.vz = (RANDOM.nextDouble() - 0.5) * 0.009;
                puff.baseSize = 0.065f + RANDOM.nextFloat() * 0.045f;
                puff.maxAge = 16 + RANDOM.nextInt(10);
                puff.colorRgb = col;
                SMOKE_PUFFS.add(puff);
            }
        }

        LAST_ARROW_POS.clear();
        LAST_ARROW_POS.putAll(seen);

        while (SMOKE_PUFFS.size() > 260) {
            SMOKE_PUFFS.remove(0);
        }
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || client.world == null || matrices == null) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);
        Matrix4f m = matrices.peek().getPositionMatrix();

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (SnowlessClient.CONFIG.arrowSmokeTrail && !SMOKE_PUFFS.isEmpty()) {
                renderArrowSmoke(m, context, cam, camRight, camUp, tickDelta);
            }

            ItemStack main = player.getMainHandStack();
            ItemStack off = player.getOffHandStack();

            if (SnowlessClient.CONFIG.bowTrajectory) {
                renderBowOrCrossbow(client, player, m, cam, tickDelta, main, true);
                if (!isBowOrCrossbow(main)) {
                    renderBowOrCrossbow(client, player, m, cam, tickDelta, off, false);
                }
            }

            if (SnowlessClient.CONFIG.potionTrajectory) {
                if (isThrowablePotion(main)) {
                    renderPotionPrediction(client, player, m, cam, tickDelta, main, true);
                } else if (isThrowablePotion(off)) {
                    renderPotionPrediction(client, player, m, cam, tickDelta, off, false);
                }
            }

            if (SnowlessClient.CONFIG.funtimeHelpers) {
                if (!renderFunTimeItem(client, player, m, cam, tickDelta, main, true)) {
                    renderFunTimeItem(client, player, m, cam, tickDelta, off, false);
                }
            }
        } finally {
            RenderSystem.lineWidth(1.0f);
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void renderArrowSmoke(Matrix4f m, WorldRenderContext context, Vec3d cam,
                                         Vector3f right, Vector3f up, float tickDelta) {
        Vec3d camLook = Vec3d.fromPolar(context.camera().getPitch(), context.camera().getYaw());
        boolean cullBehind = SnowlessClient.CONFIG.frustumCulling;
        boolean cullFog = SnowlessClient.CONFIG.fogCulling && SnowlessClient.CONFIG.customFog;
        double fogCutSq = SnowlessClient.CONFIG.getFogCutoffDistance();
        fogCutSq *= fogCutSq;

        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        boolean any = false;

        for (SmokePuff p : SMOKE_PUFFS) {
            float life = (p.age + tickDelta) / (float) p.maxAge;
            if (life >= 1.0f) continue;

            double rx = p.x + p.vx * tickDelta - cam.x;
            double ry = p.y + p.vy * tickDelta - cam.y;
            double rz = p.z + p.vz * tickDelta - cam.z;

            if (cullBehind && (rx * camLook.x + ry * camLook.y + rz * camLook.z) < -0.5) continue;
            if (cullFog && (rx * rx + ry * ry + rz * rz) > fogCutSq) continue;

            float fade = (life < 0.14f) ? (life / 0.14f) : (float) Math.pow(1.0f - (life - 0.14f) / 0.86f, 1.35);
            float radius = p.baseSize * (0.75f + 1.85f * life);
            int r = (p.colorRgb >> 16) & 0xFF;
            int g = (p.colorRgb >> 8) & 0xFF;
            int b = p.colorRgb & 0xFF;

            drawSmokeDisc(buf, m, right, up, (float) rx, (float) ry, (float) rz, radius, r, g, b, Math.round(135f * fade));
            any = true;
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) {
            if (any) BufferRenderer.drawWithGlobalProgram(built);
            else built.close();
        }
    }

    private static boolean isBowOrCrossbow(ItemStack stack) {
        return stack.isOf(Items.BOW) || stack.isOf(Items.CROSSBOW);
    }

    private static void renderBowOrCrossbow(MinecraftClient client, ClientPlayerEntity player, Matrix4f m,
                                            Vec3d cam, float tickDelta, ItemStack stack, boolean mainHand) {
        if (stack.isEmpty()) return;

        float speed;
        float alphaMult = 1.0f;

        if (stack.isOf(Items.BOW)) {
            boolean pulling = player.isUsingItem() && player.getActiveItem() == stack;
            if (pulling) {
                int used = stack.getMaxUseTime(player) - player.getItemUseTimeLeft();
                float pull = BowItem.getPullProgress(used);
                if (pull < 0.1f) return;
                speed = pull * 3.0f;
            } else {
                speed = 3.0f;
                alphaMult = 0.52f;
            }
        } else if (stack.isOf(Items.CROSSBOW)) {
            if (!CrossbowItem.isCharged(stack)) return;
            speed = 3.15f;
        } else {
            return;
        }

        SimResult sim = simulateProjectile(client, player, tickDelta, mainHand, 0.0f, speed, 0.05, 0.99, 0.60, 140);
        if (sim.points.size() < 2) return;

        int baseCol = sim.hitEntity ? 0xFF3352 : SnowlessClient.CONFIG.getArrowSmokeColor();
        drawTrajectoryPath(m, cam, sim, baseCol, alphaMult, sim.hitEntity ? 0.42f : 0.28f);
    }

    private static boolean isThrowablePotion(ItemStack stack) {
        return stack.isOf(Items.SPLASH_POTION) || stack.isOf(Items.LINGERING_POTION);
    }

    private static void renderPotionPrediction(MinecraftClient client, ClientPlayerEntity player, Matrix4f m,
                                               Vec3d cam, float tickDelta, ItemStack stack, boolean mainHand) {
        SimResult sim = simulateProjectile(client, player, tickDelta, mainHand, -20.0f, 0.5f, 0.05, 0.99, 0.80, 110);
        if (sim.points.size() < 2) return;

        int potionColor = 0xB466FF;
        PotionContentsComponent contents = stack.get(DataComponentTypes.POTION_CONTENTS);
        if (contents != null) {
            potionColor = contents.getColor() & 0x00FFFFFF;
        }

        float radius = stack.isOf(Items.LINGERING_POTION) ? 3.0f : 4.0f;
        drawTrajectoryPath(m, cam, sim, potionColor, 0.95f, 0.24f);

        if (sim.impactPos != null) {
            float ix = (float) (sim.impactPos.x - cam.x);
            float iy = (float) (sim.impactPos.y - cam.y + 0.04);
            float iz = (float) (sim.impactPos.z - cam.z);
            drawAreaZone(m, ix, iy, iz, radius, potionColor, 0.95f, true);
        }
    }

    private static boolean renderFunTimeItem(MinecraftClient client, ClientPlayerEntity player, Matrix4f m,
                                             Vec3d cam, float tickDelta, ItemStack stack, boolean mainHand) {
        if (stack.isEmpty()) return false;
        String name = stack.getName().getString().toLowerCase(Locale.ROOT);

        if (stack.isOf(Items.SNOWBALL) || name.contains("снежок") || name.contains("замороз")) {
            SimResult sim = simulateProjectile(client, player, tickDelta, mainHand, 0.0f, 1.5f, 0.03, 0.99, 0.80, 120);
            int iceCol = 0x5CE0FF;
            if (sim.points.size() >= 2) {
                drawTrajectoryPath(m, cam, sim, iceCol, 0.95f, 0.26f);
            }
            if (sim.impactPos != null) {
                float ix = (float) (sim.impactPos.x - cam.x);
                float iy = (float) (sim.impactPos.y - cam.y + 0.04);
                float iz = (float) (sim.impactPos.z - cam.z);
                drawAreaZone(m, ix, iy, iz, 5.0f, iceCol, 0.90f, true);
            }
            return true;
        }

        if (stack.isOf(Items.NETHERITE_SCRAP) || name.contains("трапк")) {
            BlockPos bp = player.getBlockPos();
            double minX = bp.getX() - 2.0 - cam.x;
            double minY = bp.getY() - 1.0 - cam.y;
            double minZ = bp.getZ() - 2.0 - cam.z;
            double maxX = bp.getX() + 3.0 - cam.x;
            double maxY = bp.getY() + 3.0 - cam.y;
            double maxZ = bp.getZ() + 3.0 - cam.z;
            drawTrapkaCage(m, (float) minX, (float) minY, (float) minZ, (float) maxX, (float) maxY, (float) maxZ, 0xA855FF);
            return true;
        }

        if (stack.isOf(Items.ENDER_EYE) || name.contains("дезориент")) {
            float px = (float) (MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x);
            float py = (float) (MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y + 0.05);
            float pz = (float) (MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z);
            drawAreaZone(m, px, py, pz, 10.0f, 0xFF3878, 0.92f, true);
            return true;
        }

        if (stack.isOf(Items.SUGAR) || name.contains("явная") || name.contains("пыль")) {
            float px = (float) (MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x);
            float py = (float) (MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y + 0.05);
            float pz = (float) (MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z);
            drawAreaZone(m, px, py, pz, 10.0f, 0xFFE266, 0.92f, true);
            return true;
        }

        if (stack.isOf(Items.FIRE_CHARGE) || name.contains("смерч")) {
            float px = (float) (MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x);
            float py = (float) (MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y + 0.05);
            float pz = (float) (MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z);
            drawAreaZone(m, px, py, pz, 10.0f, 0xFF6B2B, 0.92f, true);
            return true;
        }

        if (stack.isOf(Items.DRIED_KELP) || name.contains("пласт")) {
            BlockPos bp = player.getBlockPos();
            float pitch = player.getPitch(tickDelta);
            if (pitch > 42.0f) {
                drawBoxOutlineAndFill(m,
                        (float) (bp.getX() - 2.0 - cam.x), (float) (bp.getY() - 2.0 - cam.y), (float) (bp.getZ() - 2.0 - cam.z),
                        (float) (bp.getX() + 3.0 - cam.x), (float) (bp.getY() - cam.y), (float) (bp.getZ() + 3.0 - cam.z),
                        0x38FFBE);
            } else {
                Vec3d flat = Vec3d.fromPolar(0f, player.getYaw(tickDelta));
                boolean alongX = Math.abs(flat.x) > Math.abs(flat.z);
                int sign = alongX ? (flat.x > 0 ? 1 : -1) : (flat.z > 0 ? 1 : -1);
                if (alongX) {
                    double wx = bp.getX() + sign * 2.0;
                    drawBoxOutlineAndFill(m,
                            (float) (Math.min(wx, wx + sign * 2.0) - cam.x), (float) (bp.getY() - cam.y), (float) (bp.getZ() - 2.0 - cam.z),
                            (float) (Math.max(wx, wx + sign * 2.0) - cam.x), (float) (bp.getY() + 5.0 - cam.y), (float) (bp.getZ() + 3.0 - cam.z),
                            0x38FFBE);
                } else {
                    double wz = bp.getZ() + sign * 2.0;
                    drawBoxOutlineAndFill(m,
                            (float) (bp.getX() - 2.0 - cam.x), (float) (bp.getY() - cam.y), (float) (Math.min(wz, wz + sign * 2.0) - cam.z),
                            (float) (bp.getX() + 3.0 - cam.x), (float) (bp.getY() + 5.0 - cam.y), (float) (Math.max(wz, wz + sign * 2.0) - cam.z),
                            0x38FFBE);
                }
            }
            return true;
        }

        return false;
    }

    private static SimResult simulateProjectile(MinecraftClient client, ClientPlayerEntity player, float tickDelta,
                                                boolean mainHand, float pitchOffset, float speed,
                                                double gravity, double airDrag, double waterDrag, int maxSteps) {
        SimResult res = new SimResult();
        Vec3d eye = player.getCameraPosVec(tickDelta);
        float pitch = MathHelper.clamp(player.getPitch(tickDelta) + pitchOffset, -90.0f, 90.0f);
        float yaw = player.getYaw(tickDelta);
        Vec3d dir = Vec3d.fromPolar(pitch, yaw);

        Vec3d right = Vec3d.fromPolar(0.0f, yaw + 90.0f);
        double side = mainHand ? 0.16 : -0.16;
        Vec3d pos = eye.add(right.multiply(side)).add(0.0, -0.10, 0.0);

        Vec3d pVel = player.getVelocity();
        Vec3d vel = dir.multiply(speed).add(pVel.x, player.isOnGround() ? 0.0 : pVel.y, pVel.z);

        res.points.add(pos);

        for (int step = 0; step < maxSteps; step++) {
            Vec3d next = pos.add(vel);

            BlockHitResult blockHit = client.world.raycast(new RaycastContext(
                    pos, next,
                    RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE,
                    player
            ));

            Vec3d segEnd = (blockHit.getType() != HitResult.Type.MISS) ? blockHit.getPos() : next;
            double bestDistSq = pos.squaredDistanceTo(segEnd);
            Vec3d entityHitPos = null;

            Box searchBox = new Box(pos, segEnd).expand(0.35);
            for (Entity ent : client.world.getOtherEntities(player, searchBox)) {
                if (!(ent instanceof LivingEntity living) || !living.isAlive() || living instanceof ArmorStandEntity) continue;
                Optional<Vec3d> hit = ent.getBoundingBox().expand(0.25).raycast(pos, segEnd);
                if (hit.isPresent()) {
                    double dSq = pos.squaredDistanceTo(hit.get());
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq;
                        entityHitPos = hit.get();
                    }
                }
            }

            if (entityHitPos != null) {
                res.points.add(entityHitPos);
                res.impactPos = entityHitPos;
                res.hitEntity = true;
                break;
            }
            if (blockHit.getType() != HitResult.Type.MISS) {
                res.points.add(blockHit.getPos());
                res.impactPos = blockHit.getPos();
                break;
            }

            pos = next;
            res.points.add(pos);

            boolean inWater = client.world.getFluidState(BlockPos.ofFloored(pos)).isIn(FluidTags.WATER);
            double drag = inWater ? waterDrag : airDrag;
            vel = vel.multiply(drag).add(0.0, -gravity, 0.0);
        }
        return res;
    }

    private static void drawTrajectoryPath(Matrix4f m, Vec3d cam, SimResult sim, int rgb, float alphaMult, float ringR) {
        int cr = (rgb >> 16) & 0xFF, cg = (rgb >> 8) & 0xFF, cb = rgb & 0xFF;
        int wr = Math.min(255, cr + (255 - cr) * 2 / 3);
        int wg = Math.min(255, cg + (255 - cg) * 2 / 3);
        int wb = Math.min(255, cb + (255 - cb) * 2 / 3);

        RenderSystem.lineWidth(1.8f);
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
        int n = sim.points.size();
        for (int i = 0; i < n - 1; i++) {
            Vec3d p1 = sim.points.get(i);
            Vec3d p2 = sim.points.get(i + 1);
            float t1 = (float) i / (n - 1);
            float t2 = (float) (i + 1) / (n - 1);

            int r1 = Math.round(wr + (cr - wr) * t1), g1 = Math.round(wg + (cg - wg) * t1), b1 = Math.round(wb + (cb - wb) * t1);
            int r2 = Math.round(wr + (cr - wr) * t2), g2 = Math.round(wg + (cg - wg) * t2), b2 = Math.round(wb + (cb - wb) * t2);
            int a1 = Math.round((110 + 130 * t1) * alphaMult);
            int a2 = Math.round((110 + 130 * t2) * alphaMult);

            buf.vertex(m, (float) (p1.x - cam.x), (float) (p1.y - cam.y), (float) (p1.z - cam.z)).color(r1, g1, b1, a1);
            buf.vertex(m, (float) (p2.x - cam.x), (float) (p2.y - cam.y), (float) (p2.z - cam.z)).color(r2, g2, b2, a2);
        }

        if (sim.impactPos != null) {
            float ix = (float) (sim.impactPos.x - cam.x);
            float iy = (float) (sim.impactPos.y - cam.y + 0.04);
            float iz = (float) (sim.impactPos.z - cam.z);
            drawCircleLines(buf, m, ix, iy, iz, ringR, wr, wg, wb, Math.round(235 * alphaMult), 24);
            drawCircleLines(buf, m, ix, iy, iz, ringR * 0.45f, cr, cg, cb, Math.round(215 * alphaMult), 16);
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void drawAreaZone(Matrix4f m, float cx, float cy, float cz, float radius,
                                     int rgb, float alphaMult, boolean pulsing) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int wr = Math.min(255, r + (255 - r) * 2 / 3);
        int wg = Math.min(255, g + (255 - g) * 2 / 3);
        int wb = Math.min(255, b + (255 - b) * 2 / 3);
        int segs = SnowlessClient.CONFIG.getQualitySegments(48);

        BufferBuilder tri = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        float pulse = pulsing ? ((System.currentTimeMillis() % 1400L) / 1400.0f) : 0f;

        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            tri.vertex(m, cx, cy, cz).color(r, g, b, Math.round(14f * alphaMult));
            tri.vertex(m, cx + c0 * radius, cy, cz + s0 * radius).color(r, g, b, Math.round(52f * alphaMult));
            tri.vertex(m, cx + c1 * radius, cy, cz + s1 * radius).color(r, g, b, Math.round(52f * alphaMult));

            float rIn = Math.max(0.05f, radius - 0.12f);
            tri.vertex(m, cx + c0 * rIn, cy + 0.01f, cz + s0 * rIn).color(r, g, b, Math.round(115f * alphaMult));
            tri.vertex(m, cx + c0 * radius, cy + 0.01f, cz + s0 * radius).color(wr, wg, wb, Math.round(220f * alphaMult));
            tri.vertex(m, cx + c1 * radius, cy + 0.01f, cz + s1 * radius).color(wr, wg, wb, Math.round(220f * alphaMult));

            tri.vertex(m, cx + c0 * rIn, cy + 0.01f, cz + s0 * rIn).color(r, g, b, Math.round(115f * alphaMult));
            tri.vertex(m, cx + c1 * radius, cy + 0.01f, cz + s1 * radius).color(wr, wg, wb, Math.round(220f * alphaMult));
            tri.vertex(m, cx + c1 * rIn, cy + 0.01f, cz + s1 * rIn).color(r, g, b, Math.round(115f * alphaMult));
        }

        BuiltBuffer triBuilt = tri.endNullable();
        if (triBuilt != null) BufferRenderer.drawWithGlobalProgram(triBuilt);

        RenderSystem.lineWidth(2.0f);
        BufferBuilder lines = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
        drawCircleLines(lines, m, cx, cy + 0.02f, cz, radius, wr, wg, wb, Math.round(245f * alphaMult), segs);
        if (pulsing) {
            float pr = radius * pulse;
            int pa = Math.round(165f * (1.0f - pulse) * alphaMult);
            if (pa > 4) {
                drawCircleLines(lines, m, cx, cy + 0.025f, cz, pr, r, g, b, pa, Math.max(20, segs / 2));
            }
        }
        BuiltBuffer lineBuilt = lines.endNullable();
        if (lineBuilt != null) BufferRenderer.drawWithGlobalProgram(lineBuilt);
    }

    private static void drawTrapkaCage(Matrix4f m, float x0, float y0, float z0, float x1, float y1, float z1, int rgb) {
        drawBoxOutlineAndFill(m, x0, y0, z0, x1, y1, z1, rgb);

        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        RenderSystem.lineWidth(1.5f);
        BufferBuilder lines = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
        float ix0 = x0 + 1.0f, iz0 = z0 + 1.0f, ix1 = x1 - 1.0f, iz1 = z1 - 1.0f;
        float floorY = y0 + 1.03f;
        line(lines, m, ix0, floorY, iz0, ix1, floorY, iz0, 255, 255, 255, 195);
        line(lines, m, ix1, floorY, iz0, ix1, floorY, iz1, 255, 255, 255, 195);
        line(lines, m, ix1, floorY, iz1, ix0, floorY, iz1, 255, 255, 255, 195);
        line(lines, m, ix0, floorY, iz1, ix0, floorY, iz0, 255, 255, 255, 195);

        for (int k = 1; k < 5; k++) {
            float gx = x0 + k;
            float gz = z0 + k;
            line(lines, m, gx, y0, z0, gx, y1, z0, r, g, b, 90);
            line(lines, m, gx, y0, z1, gx, y1, z1, r, g, b, 90);
            line(lines, m, x0, y0, gz, x0, y1, gz, r, g, b, 90);
            line(lines, m, x1, y0, gz, x1, y1, gz, r, g, b, 90);
        }
        BuiltBuffer built = lines.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void drawBoxOutlineAndFill(Matrix4f m, float x0, float y0, float z0, float x1, float y1, float z1, int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int wr = Math.min(255, r + (255 - r) * 2 / 3);
        int wg = Math.min(255, g + (255 - g) * 2 / 3);
        int wb = Math.min(255, b + (255 - b) * 2 / 3);

        BufferBuilder tri = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        int fillA = 34;
        quad(tri, m, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, fillA);
        quad(tri, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, fillA);
        quad(tri, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, fillA);
        quad(tri, m, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, fillA);
        quad(tri, m, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, fillA);
        quad(tri, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, fillA);
        BuiltBuffer triBuilt = tri.endNullable();
        if (triBuilt != null) BufferRenderer.drawWithGlobalProgram(triBuilt);

        RenderSystem.lineWidth(2.1f);
        BufferBuilder lines = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
        line(lines, m, x0, y0, z0, x1, y0, z0, wr, wg, wb, 235);
        line(lines, m, x1, y0, z0, x1, y0, z1, wr, wg, wb, 235);
        line(lines, m, x1, y0, z1, x0, y0, z1, wr, wg, wb, 235);
        line(lines, m, x0, y0, z1, x0, y0, z0, wr, wg, wb, 235);

        line(lines, m, x0, y1, z0, x1, y1, z0, wr, wg, wb, 235);
        line(lines, m, x1, y1, z0, x1, y1, z1, wr, wg, wb, 235);
        line(lines, m, x1, y1, z1, x0, y1, z1, wr, wg, wb, 235);
        line(lines, m, x0, y1, z1, x0, y1, z0, wr, wg, wb, 235);

        line(lines, m, x0, y0, z0, x0, y1, z0, wr, wg, wb, 235);
        line(lines, m, x1, y0, z0, x1, y1, z0, wr, wg, wb, 235);
        line(lines, m, x1, y0, z1, x1, y1, z1, wr, wg, wb, 235);
        line(lines, m, x0, y0, z1, x0, y1, z1, wr, wg, wb, 235);

        BuiltBuffer lineBuilt = lines.endNullable();
        if (lineBuilt != null) BufferRenderer.drawWithGlobalProgram(lineBuilt);
    }

    private static void drawCircleLines(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                        float radius, int r, int g, int b, int a, int segs) {
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            buf.vertex(m, cx + (float) Math.cos(a0) * radius, cy, cz + (float) Math.sin(a0) * radius).color(r, g, b, a);
            buf.vertex(m, cx + (float) Math.cos(a1) * radius, cy, cz + (float) Math.sin(a1) * radius).color(r, g, b, a);
        }
    }

    private static void drawSmokeDisc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                      float x, float y, float z, float radius, int r, int g, int b, int centerAlpha) {
        if (centerAlpha <= 1 || radius <= 0.005f) return;
        int segs = 10;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;

            buf.vertex(m, x, y, z).color(r, g, b, centerAlpha);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
        }
    }

    private static void quad(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }

    private static void line(BufferBuilder buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
    }
}