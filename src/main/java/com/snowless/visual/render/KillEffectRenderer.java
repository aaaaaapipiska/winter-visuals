package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.TargetTracker;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class KillEffectRenderer {
    private static final long TRACK_MS = 4500L;
    private static final long COOLDOWN_MS = 3500L;
    private static final float GRAVITY = 9.6f;
    private static final Random RANDOM = new Random();

    private static class TrackedVictim {
        LivingEntity entity;
        Vec3d lastPos;
        float bodyYaw;
        float width = 0.6f;
        float height = 1.8f;
        boolean humanoid = true;
        int[] armorRgb = {-1, -1, -1, -1}; // HEAD, CHEST, LEGS, FEET
        long lastHitMs;
    }

    private static class SparkParticle {
        float x, y, z;
        float vx, vy, vz;
        float size;
        float maxLife;
        float phase;
    }

    private static class BodyChunk {
        float x0, y0, z0;
        float vx, vy, vz;
        float hx, hy, hz; // полуразмеры куска модельки
        float initYawRad;
        float vRotX, vRotY, vRotZ;
        float maxLife;
        int rgb;
        int innerRgb;
        boolean bleedTrail;
    }

    private static class BloodDrop {
        float x0, y0, z0;
        float vx, vy, vz;
        float radius;
        float splatRadius;
        float maxLife;
        int rgb;
    }

    private static class ActiveKill {
        final double x, y, z;
        final int style; // 0 = Молния, 1 = Sun Strike, 2 = Распад модельки, 3 = Нова
        final long startMs;
        final long durationMs;
        final int colorRgb;
        final long seed;

        final List<SparkParticle> sparks = new ArrayList<>();
        final List<BodyChunk> bodyChunks = new ArrayList<>();
        final List<BloodDrop> bloodDrops = new ArrayList<>();

        ActiveKill(double x, double y, double z, int style, int colorRgb,
                   float bodyYaw, float entW, float entH, boolean humanoid, int[] armorRgb) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.style = style;
            this.startMs = System.currentTimeMillis();
            this.colorRgb = colorRgb;
            this.seed = RANDOM.nextLong();

            if (style == 0) {
                this.durationMs = 1280L;
                initLightningSparks();
            } else if (style == 1) {
                this.durationMs = 1380L;
                initSunStrikeEmbers();
            } else if (style == 3) {
                this.durationMs = 1650L;
                initNovaSparks();
            } else {
                this.durationMs = 1950L;
                initModelDisintegration(bodyYaw, entW, entH, humanoid, armorRgb);
            }
        }

        private void initLightningSparks() {
            for (int i = 0; i < 42; i++) {
                SparkParticle s = new SparkParticle();
                double ang = RANDOM.nextDouble() * Math.PI * 2.0;
                double spd = 1.6 + RANDOM.nextDouble() * 3.8;
                s.x = (RANDOM.nextFloat() - 0.5f) * 0.45f;
                s.y = 0.12f + RANDOM.nextFloat() * 1.45f;
                s.z = (RANDOM.nextFloat() - 0.5f) * 0.45f;
                s.vx = (float) (Math.cos(ang) * spd);
                s.vy = 1.4f + RANDOM.nextFloat() * 3.6f;
                s.vz = (float) (Math.sin(ang) * spd);
                s.size = 0.045f + RANDOM.nextFloat() * 0.055f;
                s.maxLife = 0.45f + RANDOM.nextFloat() * 0.50f;
                s.phase = RANDOM.nextFloat() * 6.283f;
                sparks.add(s);
            }
        }

        private void initSunStrikeEmbers() {
            for (int i = 0; i < 48; i++) {
                SparkParticle s = new SparkParticle();
                double ang = RANDOM.nextDouble() * Math.PI * 2.0;
                double spd = 0.9 + RANDOM.nextDouble() * 3.2;
                float r0 = 0.2f + RANDOM.nextFloat() * 1.15f;
                s.x = (float) (Math.cos(ang) * r0);
                s.y = 0.06f + RANDOM.nextFloat() * 0.45f;
                s.z = (float) (Math.sin(ang) * r0);
                s.vx = (float) (Math.cos(ang) * spd);
                s.vy = 2.0f + RANDOM.nextFloat() * 4.4f;
                s.vz = (float) (Math.sin(ang) * spd);
                s.size = 0.05f + RANDOM.nextFloat() * 0.065f;
                s.maxLife = 0.50f + RANDOM.nextFloat() * 0.48f;
                s.phase = RANDOM.nextFloat() * 6.283f;
                sparks.add(s);
            }
        }

        private void initNovaSparks() {
            for (int i = 0; i < 56; i++) {
                SparkParticle s = new SparkParticle();
                double ang = RANDOM.nextDouble() * Math.PI * 2.0;
                double spd = 2.2 + RANDOM.nextDouble() * 5.4;
                float pitch = 0.15f + RANDOM.nextFloat() * 0.85f;
                s.x = 0.0f;
                s.y = 0.55f + RANDOM.nextFloat() * 0.5f;
                s.z = 0.0f;
                s.vx = (float) (Math.cos(ang) * spd);
                s.vy = (float) (pitch * spd * 0.55);
                s.vz = (float) (Math.sin(ang) * spd);
                s.size = 0.05f + RANDOM.nextFloat() * 0.06f;
                s.maxLife = 0.55f + RANDOM.nextFloat() * 0.55f;
                s.phase = RANDOM.nextFloat() * 6.283f;
                sparks.add(s);
            }
        }

        private void initModelDisintegration(float bodyYaw, float entW, float entH, boolean humanoid, int[] armorRgb) {
            float sx = MathHelper.clamp(entW / 0.6f, 0.55f, 2.2f);
            float sy = MathHelper.clamp(entH / 1.8f, 0.45f, 2.2f);
            float yawRad = (float) Math.toRadians(180.0f - bodyYaw);

            int headRgb = (armorRgb != null && armorRgb[0] >= 0) ? armorRgb[0] : 0xD6A884;
            int chestRgb = (armorRgb != null && armorRgb[1] >= 0) ? armorRgb[1] : mixRgb(0x3A4A66, colorRgb, 0.30f);
            int armRgb = (armorRgb != null && armorRgb[1] >= 0) ? darkenRgb(armorRgb[1], 0.88f) : 0xC99A78;
            int legRgb = (armorRgb != null && armorRgb[2] >= 0) ? armorRgb[2] : 0x2F384A;
            int bootRgb = (armorRgb != null && armorRgb[3] >= 0) ? armorRgb[3] : darkenRgb(legRgb, 0.72f);

            if (humanoid) {
                // Голова (раскалывается на 2 основных фрагмента + верхний скол)
                addBodyPiece(yawRad, -0.09f * sx, 1.66f * sy,  0.03f * sx, 0.14f * sx, 0.17f * sy, 0.16f * sx, headRgb, 0x8F101A, true);
                addBodyPiece(yawRad,  0.11f * sx, 1.56f * sy, -0.05f * sx, 0.13f * sx, 0.14f * sy, 0.15f * sx, headRgb, 0x8F101A, true);
                addBodyPiece(yawRad,  0.02f * sx, 1.77f * sy,  0.06f * sx, 0.12f * sx, 0.08f * sy, 0.12f * sx, darkenRgb(headRgb, 0.84f), 0x7D0C15, false);

                // Торс (разлетается на 4 куска грудной клетки/нагрудника)
                addBodyPiece(yawRad, -0.11f * sx, 1.24f * sy,  0.02f * sx, 0.125f * sx, 0.18f * sy, 0.115f * sx, chestRgb, 0x99111C, true);
                addBodyPiece(yawRad,  0.11f * sx, 1.24f * sy, -0.02f * sx, 0.125f * sx, 0.18f * sy, 0.115f * sx, chestRgb, 0x99111C, true);
                addBodyPiece(yawRad, -0.10f * sx, 0.90f * sy, -0.02f * sx, 0.120f * sx, 0.17f * sy, 0.110f * sx, darkenRgb(chestRgb, 0.88f), 0x8A0E18, true);
                addBodyPiece(yawRad,  0.10f * sx, 0.90f * sy,  0.02f * sx, 0.120f * sx, 0.17f * sy, 0.110f * sx, darkenRgb(chestRgb, 0.88f), 0x8A0E18, true);

                // Левая и правая руки (плечо + предплечье)
                addBodyPiece(yawRad, -0.35f * sx, 1.24f * sy, 0.00f, 0.105f * sx, 0.17f * sy, 0.105f * sx, armRgb, 0x8C0F19, true);
                addBodyPiece(yawRad, -0.36f * sx, 0.92f * sy, 0.02f, 0.095f * sx, 0.16f * sy, 0.095f * sx, darkenRgb(armRgb, 0.92f), 0x7A0B14, false);
                addBodyPiece(yawRad,  0.35f * sx, 1.24f * sy, 0.00f, 0.105f * sx, 0.17f * sy, 0.105f * sx, armRgb, 0x8C0F19, true);
                addBodyPiece(yawRad,  0.36f * sx, 0.92f * sy, -0.02f, 0.095f * sx, 0.16f * sy, 0.095f * sx, darkenRgb(armRgb, 0.92f), 0x7A0B14, false);

                // Левая и правая ноги (бедро + голень/ботинок)
                addBodyPiece(yawRad, -0.12f * sx, 0.56f * sy,  0.01f, 0.110f * sx, 0.19f * sy, 0.110f * sx, legRgb, 0x7D0C15, true);
                addBodyPiece(yawRad, -0.12f * sx, 0.21f * sy, -0.01f, 0.110f * sx, 0.18f * sy, 0.110f * sx, bootRgb, 0x6B0A12, false);
                addBodyPiece(yawRad,  0.12f * sx, 0.56f * sy, -0.01f, 0.110f * sx, 0.19f * sy, 0.110f * sx, legRgb, 0x7D0C15, true);
                addBodyPiece(yawRad,  0.12f * sx, 0.21f * sy,  0.01f, 0.110f * sx, 0.18f * sy, 0.110f * sx, bootRgb, 0x6B0A12, false);
            } else {
                // Универсальный распад для не-гуманоидных мобов по их габаритам
                for (int i = 0; i < 12; i++) {
                    float lx = (RANDOM.nextFloat() - 0.5f) * entW * 0.75f;
                    float ly = 0.15f + RANDOM.nextFloat() * Math.max(0.4f, entH - 0.25f);
                    float lz = (RANDOM.nextFloat() - 0.5f) * entW * 0.75f;
                    float sz = MathHelper.clamp(Math.min(entW, entH) * (0.16f + RANDOM.nextFloat() * 0.10f), 0.07f, 0.22f);
                    addBodyPiece(yawRad, lx, ly, lz, sz, sz * 0.85f, sz, chestRgb, 0x8F101A, i < 8);
                }
            }

            // Аккуратные брызги крови, вылетающие из стыков тела и оседающие на земле
            for (int i = 0; i < 26; i++) {
                BloodDrop bd = new BloodDrop();
                double ang = RANDOM.nextDouble() * Math.PI * 2.0;
                double spd = 0.8 + RANDOM.nextDouble() * 2.5;
                bd.x0 = (RANDOM.nextFloat() - 0.5f) * 0.36f * sx;
                bd.y0 = (0.45f + RANDOM.nextFloat() * 1.15f) * sy;
                bd.z0 = (RANDOM.nextFloat() - 0.5f) * 0.36f * sx;
                bd.vx = (float) (Math.cos(ang) * spd);
                bd.vy = 0.6f + RANDOM.nextFloat() * 2.2f;
                bd.vz = (float) (Math.sin(ang) * spd);
                bd.radius = 0.022f + RANDOM.nextFloat() * 0.020f;
                bd.splatRadius = 0.065f + RANDOM.nextFloat() * 0.095f;
                bd.maxLife = 0.75f + RANDOM.nextFloat() * 0.25f;
                bd.rgb = (i % 3 == 0) ? 0xB80E1B : ((i % 3 == 1) ? 0x8C0812 : 0xD11726);
                bloodDrops.add(bd);
            }
        }

        private void addBodyPiece(float yawRad, float lx, float ly, float lz,
                                  float hx, float hy, float hz, int rgb, int innerRgb, boolean bleedTrail) {
            float c = (float) Math.cos(yawRad);
            float s = (float) Math.sin(yawRad);
            // Поворот локальных координат части тела в мировые согласно bodyYaw жертвы
            float wx = lx * c + lz * s;
            float wz = -lx * s + lz * c;

            float radLen = (float) Math.hypot(wx, wz);
            float dirX, dirZ;
            if (radLen > 0.04f) {
                dirX = wx / radLen;
                dirZ = wz / radLen;
            } else {
                double a = RANDOM.nextDouble() * Math.PI * 2.0;
                dirX = (float) Math.cos(a);
                dirZ = (float) Math.sin(a);
            }

            float push = 1.25f + RANDOM.nextFloat() * 1.95f;
            float jitterAng = (RANDOM.nextFloat() - 0.5f) * 0.75f;
            float jc = (float) Math.cos(jitterAng);
            float js = (float) Math.sin(jitterAng);

            BodyChunk bc = new BodyChunk();
            bc.x0 = wx;
            bc.y0 = ly;
            bc.z0 = wz;
            bc.vx = (dirX * jc - dirZ * js) * push;
            bc.vz = (dirX * js + dirZ * jc) * push;
            bc.vy = 1.35f + (ly * 0.65f) + RANDOM.nextFloat() * 1.45f;
            bc.hx = hx;
            bc.hy = hy;
            bc.hz = hz;
            bc.initYawRad = yawRad;
            bc.vRotX = (RANDOM.nextFloat() - 0.5f) * 11.5f;
            bc.vRotY = (RANDOM.nextFloat() - 0.5f) * 11.5f;
            bc.vRotZ = (RANDOM.nextFloat() - 0.5f) * 9.0f;
            bc.maxLife = 0.78f + RANDOM.nextFloat() * 0.22f;
            bc.rgb = rgb;
            bc.innerRgb = innerRgb;
            bc.bleedTrail = bleedTrail;
            bodyChunks.add(bc);
        }
    }

    private static final Map<Integer, TrackedVictim> TRACKED = new LinkedHashMap<>();
    private static final Map<Integer, Long> TRIGGERED = new LinkedHashMap<>();
    private static final List<ActiveKill> ACTIVE = new ArrayList<>();
    private static Object lastWorldRef = null;
    private static long lastPreviewMs = 0L;

    private KillEffectRenderer() {}

    public static void triggerPreview(boolean force) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastPreviewMs < 1350L) return;
        lastPreviewMs = now;
        ACTIVE.removeIf(k -> now - k.startMs > 220L);

        int style = SnowlessClient.CONFIG.getKillEffectStyle();
        int col = SnowlessClient.CONFIG.getKillEffectColor();
        if (style == 2 && ShatterEffect.spawn(mc.player, col, false)) return;
        ACTIVE.add(new ActiveKill(
                mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                style, col,
                mc.player.bodyYaw, mc.player.getWidth(), mc.player.getHeight(), true,
                extractArmorColors(mc.player)
        ));
    }

    public static void onAttack(LivingEntity target) {
        if (target == null) return;
        captureVictim(target, System.currentTimeMillis());
    }

    private static void captureVictim(LivingEntity target, long now) {
        TrackedVictim tv = TRACKED.computeIfAbsent(target.getId(), k -> new TrackedVictim());
        tv.entity = target;
        tv.lastPos = target.getPos();
        tv.bodyYaw = target.bodyYaw;
        tv.width = Math.max(0.35f, target.getWidth());
        tv.height = Math.max(0.6f, target.getHeight());
        tv.humanoid = target instanceof PlayerEntity || (tv.height >= 1.4f && tv.width <= 0.95f);
        tv.armorRgb = extractArmorColors(target);
        tv.lastHitMs = now;
    }

    public static void tick(MinecraftClient client) {
        if (client.world == null || client.player == null) {
            TRACKED.clear();
            TRIGGERED.clear();
            ACTIVE.clear();
            ShatterEffect.clear();
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            TRACKED.clear();
            TRIGGERED.clear();
            ACTIVE.clear();
            ShatterEffect.clear();
        }

        long now = System.currentTimeMillis();
        LivingEntity curTarget = TargetTracker.getTarget();
        if (curTarget != null && curTarget != client.player) {
            captureVictim(curTarget, now);
        }

        TRIGGERED.entrySet().removeIf(e -> now - e.getValue() > COOLDOWN_MS);
        ACTIVE.removeIf(k -> now - k.startMs >= k.durationMs);

        List<Integer> toRemove = new ArrayList<>();
        for (Map.Entry<Integer, TrackedVictim> entry : TRACKED.entrySet()) {
            int id = entry.getKey();
            TrackedVictim tv = entry.getValue();

            if (now - tv.lastHitMs > TRACK_MS) {
                toRemove.add(id);
                continue;
            }

            Entity worldEnt = client.world.getEntityById(id);
            LivingEntity live = (worldEnt instanceof LivingEntity le) ? le : tv.entity;
            if (live != null && !live.isRemoved()) {
                tv.lastPos = live.getPos();
                tv.bodyYaw = live.bodyYaw;
                tv.armorRgb = extractArmorColors(live);
            }

            boolean died = (live != null) && (live.isDead() || live.getHealth() <= 0.0f || live.deathTime > 0);
            if (died && !TRIGGERED.containsKey(id)) {
                TRIGGERED.put(id, now);
                toRemove.add(id);
                if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.killEffect) {
                    int style = SnowlessClient.CONFIG.getKillEffectStyle();
                    int col = SnowlessClient.CONFIG.getKillEffectColor();
                    // «Распад»: настоящая модель жертвы разлетается на части; запасной вариант — кубы
                    if (style == 2 && live != null && ShatterEffect.spawn(live, col, true)) continue;
                    ACTIVE.add(new ActiveKill(
                            tv.lastPos.x, tv.lastPos.y, tv.lastPos.z,
                            style, col,
                            tv.bodyYaw, tv.width, tv.height, tv.humanoid, tv.armorRgb
                    ));
                }
            }
        }
        for (Integer id : toRemove) TRACKED.remove(id);
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.killEffect) {
            ShatterEffect.clear();
            return;
        }
        ShatterEffect.render(context);
        if (ACTIVE.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null) return;

        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);
        long now = System.currentTimeMillis();

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            for (ActiveKill kill : ACTIVE) {
                float elapsedSec = (now - kill.startMs) / 1000.0f;
                float t = MathHelper.clamp((float) (now - kill.startMs) / (float) kill.durationMs, 0.0f, 1.0f);
                if (t >= 1.0f) continue;

                float bx = (float) (kill.x - cam.x);
                float by = (float) (kill.y - cam.y);
                float bz = (float) (kill.z - cam.z);

                if (kill.style == 0) {
                    RenderSystem.depthMask(false);
                    RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                    Matrix4f m = matrices.peek().getPositionMatrix();
                    BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                    renderRiftLightningImpulse(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                    BuiltBuffer built = buf.endNullable();
                    if (built != null) BufferRenderer.drawWithGlobalProgram(built);
                } else if (kill.style == 1) {
                    RenderSystem.depthMask(false);
                    RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                    Matrix4f m = matrices.peek().getPositionMatrix();
                    BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                    renderSunStrikeFlash(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                    BuiltBuffer built = buf.endNullable();
                    if (built != null) BufferRenderer.drawWithGlobalProgram(built);
                } else if (kill.style == 3) {
                    RenderSystem.depthMask(false);
                    RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                    Matrix4f m = matrices.peek().getPositionMatrix();
                    BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                    renderNovaBurst(buf, m, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                    BuiltBuffer built = buf.endNullable();
                    if (built != null) BufferRenderer.drawWithGlobalProgram(built);
                } else {
                    RenderSystem.defaultBlendFunc();
                    renderModelDisintegration(matrices, camRight, camUp, kill, bx, by, bz, t, elapsedSec);
                }
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== 0. РЕЗКИЙ НЕОДНОРОДНЫЙ ИМПУЛЬС МОЛНИИ ИЗ РАЗЛОМА СВЕРХУ ====================
    private static void renderRiftLightningImpulse(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                                   ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        int cr = (kill.colorRgb >> 16) & 0xFF;
        int cg = (kill.colorRgb >> 8) & 0xFF;
        int cb = kill.colorRgb & 0xFF;
        int hiR = Math.min(255, cr + (255 - cr) * 2 / 3);
        int hiG = Math.min(255, cg + (255 - cg) * 2 / 3);
        int hiB = Math.min(255, cb + (255 - cb) * 2 / 3);

        // Двойной энергетический импульс: мощный первый удар + резкий вторичный пробой
        float pulse1 = t < 0.30f ? (float) Math.pow(1.0f - t / 0.30f, 0.75) : 0.0f;
        float pulse2 = (t >= 0.24f && t < 0.62f)
                ? (float) Math.sin(((t - 0.24f) / 0.38f) * Math.PI) * 0.88f
                : 0.0f;
        float afterCrack = t < 0.84f ? (float) Math.pow(1.0f - t / 0.84f, 1.8) * 0.45f : 0.0f;
        float energy = MathHelper.clamp(Math.max(Math.max(pulse1, pulse2), afterCrack), 0.0f, 1.0f);

        float riftHeight = 14.5f;
        float riftY = by + riftHeight;

        // 1. «Нечто сверху» — рваный энергетический разлом/вихрь в небе, откуда бьёт разряд
        if (t < 0.82f) {
            float rt = t / 0.82f;
            float riftOpen = rt < 0.12f ? (rt / 0.12f) : (float) Math.pow(1.0f - (rt - 0.12f) / 0.88f, 1.3);
            float riftR = (1.65f + energy * 0.95f) * (0.55f + 0.45f * riftOpen);
            float spin = sec * 5.2f;

            // Внешнее энергетическое гало разлома и скрученная воронка
            drawFlatRing(buf, m, bx, riftY, bz, riftR * 0.22f, riftR * 1.15f, cr, cg, cb, Math.round(135f * riftOpen), 28);
            drawFlatRing(buf, m, bx, riftY - 0.04f, bz, riftR * 0.55f, riftR * 0.72f, hiR, hiG, hiB, Math.round(215f * riftOpen), 28);
            drawGlowDisc(buf, m, right, up, bx, riftY, bz, riftR * 1.1f, cr, cg, cb, Math.round(160f * riftOpen));
            drawGlowDisc(buf, m, right, up, bx, riftY, bz, riftR * 0.42f, 255, 255, 255, Math.round(245f * riftOpen));

            // 6 рваных зубчатых лучей-трещин вокруг небесного разлома
            Random riftRnd = new Random(kill.seed ^ ((System.currentTimeMillis() / 36L) * 7919L));
            for (int k = 0; k < 6; k++) {
                float a = spin + (float) (k * Math.PI * 2.0 / 6.0) + (riftRnd.nextFloat() - 0.5f) * 0.25f;
                float len = riftR * (1.05f + riftRnd.nextFloat() * 0.95f);
                Vector3f p0 = new Vector3f(bx, riftY, bz);
                Vector3f p1 = new Vector3f(
                        bx + (float) Math.cos(a + 0.18f) * len * 0.52f,
                        riftY + (riftRnd.nextFloat() - 0.5f) * 0.45f,
                        bz + (float) Math.sin(a + 0.18f) * len * 0.52f
                );
                Vector3f p2 = new Vector3f(
                        bx + (float) Math.cos(a) * len,
                        riftY - 0.25f + (riftRnd.nextFloat() - 0.5f) * 0.6f,
                        bz + (float) Math.sin(a) * len
                );
                drawCameraBeam(buf, m, p0, p1, 0.14f * riftOpen, cr, cg, cb, Math.round(180f * riftOpen));
                drawCameraBeam(buf, m, p0, p1, 0.05f * riftOpen, 255, 255, 255, Math.round(245f * riftOpen));
                drawCameraBeam(buf, m, p1, p2, 0.08f * riftOpen, cr, cg, cb, Math.round(140f * riftOpen));
                drawCameraBeam(buf, m, p1, p2, 0.025f * riftOpen, 255, 255, 255, Math.round(215f * riftOpen));
            }
        }

        // 2. Главный неоднородный рваный импульс (обновляется каждые 28 мс -> живой треск)
        if (energy > 0.03f) {
            long frameBucket = System.currentTimeMillis() / 28L;
            Random rnd = new Random(kill.seed + frameBucket * 31337L);

            int segs = 18;
            float wavePos = (sec * 5.8f) % 1.0f; // бегущий вниз энергетический сгусток
            Vector3f prev = new Vector3f(bx, riftY, bz);

            for (int s = 1; s <= segs; s++) {
                float frac = (float) s / segs;
                float envelope = (float) Math.sin(frac * Math.PI); // шире в середине, сходится у разлома и земли
                float kink = (s == segs) ? 0.0f : (0.35f + 1.05f * envelope);

                Vector3f cur = new Vector3f(
                        bx + (rnd.nextFloat() - 0.5f) * 2.0f * kink,
                        by + 0.05f + riftHeight * (1.0f - frac),
                        bz + (rnd.nextFloat() - 0.5f) * 2.0f * kink
                );

                // Неоднородная толщина: случайные перетяжки + бегущий вниз узел плазмы
                float distToSurge = Math.abs(frac - wavePos);
                float surgeBoost = (distToSurge < 0.16f) ? (1.0f + (1.0f - distToSurge / 0.16f) * 1.25f) : 1.0f;
                float pinch = 0.45f + rnd.nextFloat() * 1.15f;
                float coreW = (0.045f + 0.085f * energy) * pinch * surgeBoost;
                float glowW = coreW * (2.6f + rnd.nextFloat() * 0.9f);

                drawCameraBeam(buf, m, prev, cur, glowW, cr, cg, cb, Math.round(165f * energy));
                drawCameraBeam(buf, m, prev, cur, coreW * 1.35f, hiR, hiG, hiB, Math.round(220f * energy));
                drawCameraBeam(buf, m, prev, cur, coreW * 0.62f, 255, 255, 255, Math.round(255f * energy));

                // Острые энергетические ветки в стороны от главного ствола
                if (s >= 3 && s <= segs - 2 && rnd.nextFloat() < 0.42f) {
                    Vector3f bStart = cur;
                    int bSteps = 3;
                    float bxDir = (rnd.nextFloat() - 0.5f) * 2.4f;
                    float bzDir = (rnd.nextFloat() - 0.5f) * 2.4f;
                    for (int k = 1; k <= bSteps; k++) {
                        float bf = (float) k / bSteps;
                        Vector3f bNext = new Vector3f(
                                bStart.x + bxDir * 0.42f + (rnd.nextFloat() - 0.5f) * 0.35f,
                                bStart.y - (0.55f + rnd.nextFloat() * 0.65f),
                                bStart.z + bzDir * 0.42f + (rnd.nextFloat() - 0.5f) * 0.35f
                        );
                        float bw = (1.0f - bf * 0.65f) * energy;
                        drawCameraBeam(buf, m, bStart, bNext, 0.065f * bw, cr, cg, cb, Math.round(145f * bw));
                        drawCameraBeam(buf, m, bStart, bNext, 0.022f * bw, 255, 255, 255, Math.round(235f * bw));
                        bStart = bNext;
                    }
                }
                prev = cur;
            }

            // 2 тонких обвивающих высокочастотных жгута-дуги
            for (int wIdx = 0; wIdx < 2; wIdx++) {
                Vector3f wPrev = new Vector3f(bx, riftY, bz);
                float baseAng = sec * (wIdx == 0 ? 9.0f : -11.0f) + wIdx * 3.14f;
                int wSegs = 12;
                for (int s = 1; s <= wSegs; s++) {
                    float f = (float) s / wSegs;
                    float rad = (float) Math.sin(f * Math.PI) * (0.65f + rnd.nextFloat() * 0.55f);
                    float a = baseAng + f * 7.5f * (wIdx == 0 ? 1f : -1f);
                    Vector3f wCur = new Vector3f(
                            bx + (float) Math.cos(a) * rad,
                            by + 0.08f + riftHeight * (1.0f - f),
                            bz + (float) Math.sin(a) * rad
                    );
                    drawCameraBeam(buf, m, wPrev, wCur, 0.042f * energy, cr, cg, cb, Math.round(140f * energy));
                    drawCameraBeam(buf, m, wPrev, wCur, 0.015f * energy, 255, 255, 255, Math.round(235f * energy));
                    wPrev = wCur;
                }
            }

            // Ползущие по земле дуги в месте удара + резкая вспышка
            for (int gArc = 0; gArc < 5; gArc++) {
                float ga = (float) (gArc * Math.PI * 2.0 / 5.0) + rnd.nextFloat() * 0.7f;
                Vector3f gPrev = new Vector3f(bx, by + 0.10f, bz);
                float reach = 1.4f + rnd.nextFloat() * 1.4f;
                for (int step = 1; step <= 4; step++) {
                    float sf = (float) step / 4.0f;
                    float jag = (rnd.nextFloat() - 0.5f) * 0.45f;
                    Vector3f gCur = new Vector3f(
                            bx + (float) Math.cos(ga) * reach * sf - (float) Math.sin(ga) * jag,
                            by + 0.06f + rnd.nextFloat() * 0.16f * (1.0f - sf),
                            bz + (float) Math.sin(ga) * reach * sf + (float) Math.cos(ga) * jag
                    );
                    drawCameraBeam(buf, m, gPrev, gCur, 0.055f * energy * (1f - sf * 0.5f), cr, cg, cb, Math.round(160f * energy));
                    drawCameraBeam(buf, m, gPrev, gCur, 0.018f * energy * (1f - sf * 0.5f), 255, 255, 255, Math.round(240f * energy));
                    gPrev = gCur;
                }
            }

            drawGlowDisc(buf, m, right, up, bx, by + 0.65f, bz, 2.4f * energy, cr, cg, cb, Math.round(165f * energy));
            drawGlowDisc(buf, m, right, up, bx, by + 0.65f, bz, 1.15f * energy, 255, 255, 255, Math.round(245f * energy));
        }

        // Ударная волна на земле
        if (t < 0.65f) {
            float wt = t / 0.65f;
            float ease = 1.0f - (float) Math.pow(1.0f - wt, 2.4);
            float fade = (float) Math.pow(1.0f - wt, 1.4);
            float ringR = 0.25f + ease * 3.1f;
            drawFlatRing(buf, m, bx, by + 0.05f, bz, Math.max(0.05f, ringR - 0.22f), ringR + 0.12f, cr, cg, cb, Math.round(185f * fade), 32);
            drawFlatRing(buf, m, bx, by + 0.06f, bz, Math.max(0.05f, ringR - 0.04f), ringR + 0.04f, 255, 255, 255, Math.round(240f * fade), 32);
        }

        // Энергичные искры от удара
        for (SparkParticle s : kill.sparks) {
            float st = t / s.maxLife;
            if (st >= 1.0f) continue;
            float fade = (float) Math.pow(1.0f - st, 1.25);
            float drag = 1.0f - 0.35f * st;
            float px = bx + s.x + s.vx * sec * drag;
            float py = Math.max(by + 0.04f, by + s.y + s.vy * sec * drag - 2.6f * sec * sec);
            float pz = bz + s.z + s.vz * sec * drag;

            drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 2.5f * fade, cr, cg, cb, Math.round(150f * fade));
            drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 0.95f * fade, 255, 255, 255, Math.round(245f * fade));
        }
    }

    // ==================== 1. САНСТРАЙК ИЗ DOTA 2 (ЗАРЯД + ОГНЕННАЯ ВСПЫШКА) ====================
    private static void renderSunStrikeFlash(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                             ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        // Палитра строится из цвета эффекта: основной -> «огонь» (сдвиг оттенка, насыщеннее)
        // -> «глубина» (ещё темнее) -> почти белое ядро. Для золотого цвета даёт классический санстрайк.
        int[] gold = rgb3(kill.colorRgb);
        int[] fire = rgb3(shiftHsv(kill.colorRgb, -0.058f, 0.30f, 1.00f));
        int[] deep = rgb3(shiftHsv(kill.colorRgb, -0.105f, 0.40f, 0.84f));
        int[] core = rgb3(mixRgb(kill.colorRgb, 0xFFFFFF, 0.86f));
        int coreR = core[0], coreG = core[1], coreB = core[2];
        int goldR = gold[0], goldG = gold[1], goldB = gold[2];
        int fireR = fire[0], fireG = fire[1], fireB = fire[2];
        int deepR = deep[0], deepG = deep[1], deepB = deep[2];

        float blastT = 0.18f; // момент детонации Санстрайка

        // ФАЗА 1 (0.00..0.18): Быстрая руна на земле + сходящееся огненное кольцо как перед ударом Invoker Sun Strike
        if (t < blastT + 0.08f) {
            float ct = MathHelper.clamp(t / blastT, 0.0f, 1.0f);
            float fadeOut = t <= blastT ? 1.0f : MathHelper.clamp(1.0f - (t - blastT) / 0.08f, 0.0f, 1.0f);
            float runeR = 1.65f;
            float rot = sec * 6.5f;

            // Внешнее огненное кольцо-метка
            drawFlatRing(buf, m, bx, by + 0.04f, bz, runeR - 0.14f, runeR + 0.10f, fireR, fireG, fireB, Math.round(185f * ct * fadeOut), 36);
            drawFlatRing(buf, m, bx, by + 0.05f, bz, runeR - 0.03f, runeR + 0.03f, coreR, coreG, coreB, Math.round(235f * ct * fadeOut), 36);

            // Стягивающееся внутрь кольцо-таймер (схлопывается прямо в момент взрыва!)
            float shrinkR = Math.max(0.12f, runeR * (1.0f - ct * 0.90f));
            drawFlatRing(buf, m, bx, by + 0.06f, bz, shrinkR - 0.08f, shrinkR + 0.08f, goldR, goldG, goldB, Math.round(220f * fadeOut), 28);

            // Внутренние солнечные лучи-руны на земле
            for (int i = 0; i < 6; i++) {
                float a = rot + (float) (i * Math.PI / 3.0);
                Vector3f p0 = new Vector3f(bx + (float) Math.cos(a) * 0.18f, by + 0.055f, bz + (float) Math.sin(a) * 0.18f);
                Vector3f p1 = new Vector3f(bx + (float) Math.cos(a) * (runeR - 0.08f), by + 0.055f, bz + (float) Math.sin(a) * (runeR - 0.08f));
                drawFlatRibbonLine(buf, m, p0, p1, 0.045f, goldR, goldG, goldB, Math.round(170f * ct * fadeOut));
            }

            // Разогревающееся ядро в центре перед самой вспышкой
            drawGlowDisc(buf, m, right, up, bx, by + 0.35f, bz, 0.65f + ct * 1.15f, goldR, goldG, goldB, Math.round(210f * ct * fadeOut));
        }

        // ФАЗА 2 (0.18..1.00): Ослепляющая солнечная вспышка-детонация!
        if (t >= blastT) {
            float bt = (t - blastT) / (1.0f - blastT);
            // Мгновенный пик вспышки и экспоненциальное выгорание
            float flashPop = bt < 0.10f ? (bt / 0.10f) : (float) Math.pow(1.0f - (bt - 0.10f) / 0.90f, 1.85);
            float columnFade = (float) Math.pow(1.0f - bt, 1.35);

            // 1. Взрывная сфера-вспышка у земли (яркое бело-золотое ядро + огненный купол)
            float domeR = 0.75f + (1.0f - (float) Math.pow(1.0f - Math.min(1f, bt * 2.2f), 2.5)) * 2.15f;
            if (flashPop > 0.02f) {
                drawHalfDome(buf, m, bx, by + 0.02f, bz, domeR * 1.05f, fireR, fireG, fireB, Math.round(115f * flashPop), 20, 7);
                drawHalfDome(buf, m, bx, by + 0.02f, bz, domeR * 0.68f, goldR, goldG, goldB, Math.round(175f * flashPop), 18, 6);
                drawGlowDisc(buf, m, right, up, bx, by + 0.95f, bz, 3.6f * flashPop, fireR, fireG, fireB, Math.round(165f * flashPop));
                drawGlowDisc(buf, m, right, up, bx, by + 0.95f, bz, 2.3f * flashPop, goldR, goldG, goldB, Math.round(220f * flashPop));
                drawGlowDisc(buf, m, right, up, bx, by + 0.95f, bz, 1.35f * flashPop, coreR, coreG, coreB, Math.round(255f * flashPop));
            }

            // 2. Резкие солнечные лучи-всполохи, разлетающиеся из точки вспышки
            if (bt < 0.45f) {
                float flareFade = (float) Math.pow(1.0f - bt / 0.45f, 1.3);
                float flareLen = 1.2f + (bt / 0.45f) * 3.4f;
                for (int i = 0; i < 8; i++) {
                    float ang = (float) (i * Math.PI * 2.0 / 8.0) + 0.25f;
                    float pitch = (i % 2 == 0) ? 0.35f : 0.72f;
                    Vector3f origin = new Vector3f(bx, by + 0.65f, bz);
                    Vector3f tip = new Vector3f(
                            bx + (float) (Math.cos(ang) * Math.cos(pitch)) * flareLen,
                            by + 0.65f + (float) Math.sin(pitch) * flareLen,
                            bz + (float) (Math.sin(ang) * Math.cos(pitch)) * flareLen
                    );
                    drawCameraBeam(buf, m, origin, tip, 0.16f * flareFade, goldR, goldG, goldB, Math.round(180f * flareFade));
                    drawCameraBeam(buf, m, origin, tip, 0.055f * flareFade, coreR, coreG, coreB, Math.round(245f * flareFade));
                }
            }

            // 3. Огненный столб Санстрайка с небес (резко расширяется при вспышке, затем сжимается)
            float beamHeight = 32.0f;
            float beamScale = (bt < 0.12f) ? (0.4f + (bt / 0.12f) * 0.95f) : (1.35f * (1.0f - (bt - 0.12f) * 0.75f));
            drawVerticalColumn(buf, m, bx, by, bz, beamHeight, 1.35f * beamScale, 0.85f * beamScale, deepR, deepG, deepB, Math.round(75f * columnFade));
            drawVerticalColumn(buf, m, bx, by, bz, beamHeight, 0.88f * beamScale, 0.56f * beamScale, fireR, fireG, fireB, Math.round(145f * columnFade));
            drawVerticalColumn(buf, m, bx, by, bz, beamHeight, 0.48f * beamScale, 0.32f * beamScale, goldR, goldG, goldB, Math.round(205f * columnFade));
            drawVerticalColumn(buf, m, bx, by, bz, beamHeight, 0.20f * beamScale, 0.14f * beamScale, coreR, coreG, coreB, Math.round(255f * flashPop));

            // 4. Две огненные спирали, взмывающие вокруг столба
            if (columnFade > 0.05f) {
                for (int sp = 0; sp < 2; sp++) {
                    Vector3f prev = null;
                    int segs = 14;
                    float baseA = sec * 8.5f + sp * (float) Math.PI;
                    for (int s = 0; s <= segs; s++) {
                        float f = (float) s / segs;
                        float r = (1.15f - f * 0.55f) * beamScale;
                        float a = baseA + f * 7.2f;
                        Vector3f cur = new Vector3f(
                                bx + (float) Math.cos(a) * r,
                                by + 0.15f + f * 10.5f,
                                bz + (float) Math.sin(a) * r
                        );
                        if (prev != null) {
                            float segFade = columnFade * (1.0f - f * 0.6f);
                            drawCameraBeam(buf, m, prev, cur, 0.12f * segFade, fireR, fireG, fireB, Math.round(165f * segFade));
                            drawCameraBeam(buf, m, prev, cur, 0.04f * segFade, coreR, coreG, coreB, Math.round(235f * segFade));
                        }
                        prev = cur;
                    }
                }
            }

            // 5. Раскалённая ударная волна и выжженный круг на земле
            float waveEase = 1.0f - (float) Math.pow(1.0f - bt, 2.3);
            float waveR = 0.45f + waveEase * 3.45f;
            drawFlatRing(buf, m, bx, by + 0.04f, bz, Math.max(0.06f, waveR - 0.38f), waveR + 0.14f, fireR, fireG, fireB, Math.round(170f * columnFade), 36);
            drawFlatRing(buf, m, bx, by + 0.055f, bz, Math.max(0.06f, waveR - 0.07f), waveR + 0.07f, coreR, coreG, coreB, Math.round(235f * flashPop), 36);

            // 6. Горячие угольки и искры, разлетающиеся и поднимающиеся вверх после взрыва
            float blastSec = (t - blastT) * (kill.durationMs / 1000.0f);
            for (SparkParticle s : kill.sparks) {
                float st = bt / s.maxLife;
                if (st >= 1.0f) continue;
                float fade = (float) Math.pow(1.0f - st, 1.35);
                float drag = 1.0f - 0.35f * st;
                float swirl = (float) Math.sin(blastSec * 5.0f + s.phase) * 0.22f * st;
                float px = bx + s.x + s.vx * blastSec * drag + swirl;
                float py = by + s.y + s.vy * blastSec * (0.7f + 0.3f * drag);
                float pz = bz + s.z + s.vz * blastSec * drag - swirl;

                drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 2.5f * fade, fireR, fireG, fireB, Math.round(155f * fade));
                drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 1.0f * fade, coreR, coreG, coreB, Math.round(240f * fade));
            }
        }
    }

    // ==================== 3. НОВА (имплозия -> взрыв + взлетающие души) ====================
    private static void renderNovaBurst(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                         ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        int cr = (kill.colorRgb >> 16) & 0xFF;
        int cg = (kill.colorRgb >> 8) & 0xFF;
        int cb = kill.colorRgb & 0xFF;
        int wr = Math.min(255, cr + (255 - cr) * 3 / 4);
        int wg = Math.min(255, cg + (255 - cg) * 3 / 4);
        int wb = Math.min(255, cb + (255 - cb) * 3 / 4);

        final float blastT = 0.24f;

        if (t < blastT) {
            // ФАЗА 1: имплозия — кольцо сходится к центру, ядро заряжается
            float it = t / blastT;
            float ease = (float) Math.pow(it, 1.6);
            float ringR = 3.2f * (1.0f - ease) + 0.22f;
            float chargeA = (float) Math.pow(it, 1.4);

            drawFlatRing(buf, m, bx, by + 0.05f, bz, Math.max(0.05f, ringR - 0.16f), ringR + 0.10f,
                    cr, cg, cb, Math.round(190f * chargeA), 36);
            drawFlatRing(buf, m, bx, by + 0.06f, bz, Math.max(0.04f, ringR - 0.04f), ringR + 0.04f,
                    255, 255, 255, Math.round(235f * chargeA), 36);

            // Энергетическая спираль, засасываемая внутрь
            for (int i = 0; i < 14; i++) {
                float seed = i * 1.6180339f;
                float p = (it + seed) % 1.0f;
                float ang = seed * 6.283f + p * 5.5f;
                float r = 3.0f * (1.0f - p);
                float px = bx + (float) Math.cos(ang) * r;
                float pz = bz + (float) Math.sin(ang) * r;
                float py = by + 0.3f + p * 0.5f;
                drawGlowDisc(buf, m, right, up, px, py, pz, 0.09f * (1.0f - p * 0.5f), cr, cg, cb, Math.round(150f * p));
                drawGlowDisc(buf, m, right, up, px, py, pz, 0.035f, 255, 255, 255, Math.round(230f * p));
            }

            float coreR = 0.25f + chargeA * 1.05f;
            drawGlowDisc(buf, m, right, up, bx, by + 0.65f, bz, coreR * 2.0f, cr, cg, cb, Math.round(140f * chargeA));
            drawGlowDisc(buf, m, right, up, bx, by + 0.65f, bz, coreR, wr, wg, wb, Math.round(230f * chargeA));
        } else {
            // ФАЗА 2: детонация новы
            float bt = (t - blastT) / (1.0f - blastT);
            float flashPop = bt < 0.08f ? (bt / 0.08f) : (float) Math.pow(1.0f - (bt - 0.08f) / 0.92f, 1.7);
            float fade = (float) Math.pow(1.0f - bt, 1.25);

            // 1. Вспышка-ядро
            if (flashPop > 0.02f) {
                drawGlowDisc(buf, m, right, up, bx, by + 0.7f, bz, 4.6f * flashPop, cr, cg, cb, Math.round(150f * flashPop));
                drawGlowDisc(buf, m, right, up, bx, by + 0.7f, bz, 2.8f * flashPop, wr, wg, wb, Math.round(225f * flashPop));
                drawGlowDisc(buf, m, right, up, bx, by + 0.7f, bz, 1.5f * flashPop, 255, 255, 255, Math.round(255f * flashPop));
            }

            // 2. Расходящаяся ударная волна (двойное кольцо)
            float waveEase = 1.0f - (float) Math.pow(1.0f - bt, 2.6);
            float waveR = 0.4f + waveEase * 4.3f;
            drawFlatRing(buf, m, bx, by + 0.045f, bz, Math.max(0.06f, waveR - 0.42f), waveR + 0.16f,
                    cr, cg, cb, Math.round(175f * fade), 40);
            drawFlatRing(buf, m, bx, by + 0.055f, bz, Math.max(0.05f, waveR - 0.08f), waveR + 0.08f,
                    255, 255, 255, Math.min(255, Math.round(240f * flashPop + 60f * fade)), 40);

            // 3. Расходящийся полусферический купол
            float domeR = 0.6f + waveEase * 2.6f;
            drawHalfDome(buf, m, bx, by + 0.02f, bz, domeR, cr, cg, cb, Math.round(105f * fade), 20, 7);
            drawHalfDome(buf, m, bx, by + 0.02f, bz, domeR * 0.62f, wr, wg, wb, Math.round(165f * fade), 18, 6);

            // 4. Короткий столб света
            float colFade = (float) Math.pow(1.0f - bt, 2.0);
            drawVerticalColumn(buf, m, bx, by, bz, 16.0f, 0.55f + bt * 0.5f, 0.2f, wr, wg, wb, Math.round(120f * colFade));
            drawVerticalColumn(buf, m, bx, by, bz, 16.0f, 0.22f, 0.08f, 255, 255, 255, Math.round(200f * colFade));

            // 5. Взлетающие души-огни
            for (int i = 0; i < 7; i++) {
                float seed = i * 1.6180339f;
                float rise = MathHelper.clamp(bt * 1.25f - seed * 0.06f, 0.0f, 1.0f);
                if (rise <= 0.01f) continue;
                float wob = (float) Math.sin(sec * 3.2f + seed * 6.0f) * 0.22f * rise;
                float px = bx + (float) Math.cos(seed * 6.283f) * (0.5f + seed * 0.12f) + wob;
                float pz = bz + (float) Math.sin(seed * 6.283f) * (0.5f + seed * 0.12f) - wob * 0.6f;
                float py = by + 0.35f + rise * 3.1f;
                float soulA = (rise < 0.15f ? rise / 0.15f : 1.0f - rise * 0.75f) * fade;
                float soulR = 0.16f - rise * 0.05f;
                drawGlowDisc(buf, m, right, up, px, py, pz, soulR * 2.4f, cr, cg, cb, Math.round(140f * soulA));
                drawGlowDisc(buf, m, right, up, px, py, pz, soulR, wr, wg, wb, Math.round(235f * soulA));
                drawGlowDisc(buf, m, right, up, px, py, pz, soulR * 0.45f, 255, 255, 255, Math.round(250f * soulA));
            }

            // 6. Разлетающиеся искры
            float blastSec = bt * (kill.durationMs / 1000.0f);
            for (SparkParticle s : kill.sparks) {
                float st = bt / s.maxLife;
                if (st >= 1.0f) continue;
                float sparkFade = (float) Math.pow(1.0f - st, 1.3);
                float drag = 1.0f - 0.30f * st;
                float px = bx + s.x + s.vx * blastSec * drag;
                float py = by + s.y + s.vy * blastSec * drag - 2.2f * blastSec * blastSec;
                float pz = bz + s.z + s.vz * blastSec * drag;
                if (py < by + 0.03f) py = by + 0.03f;
                drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 2.4f * sparkFade, cr, cg, cb, Math.round(150f * sparkFade));
                drawGlowDisc(buf, m, right, up, px, py, pz, s.size * 0.9f * sparkFade, 255, 255, 255, Math.round(240f * sparkFade));
            }

            // 7. Тлеющее кольцо на земле
            if (bt > 0.25f) {
                float emberT = (bt - 0.25f) / 0.75f;
                float emberR = 1.6f + emberT * 1.2f;
                drawFlatRing(buf, m, bx, by + 0.035f, bz, Math.max(0.05f, emberR - 0.1f), emberR + 0.1f,
                        cr, cg, cb, Math.round(90f * (1.0f - emberT)), 32);
            }
        }
    }

    // ==================== 2. РАСПАД МОДЕЛЬКИ ПРОТИВНИКА + СЛЕДЫ КРОВИ ====================
    private static void renderModelDisintegration(MatrixStack matrices, Vector3f right, Vector3f up,
                                                  ActiveKill kill, float bx, float by, float bz, float t, float sec) {
        // ПРОХОД 1: Небольшие пятна крови на земле (под кусками модельки)
        RenderSystem.depthMask(false);
        Matrix4f worldMat = matrices.peek().getPositionMatrix();
        BufferBuilder splatBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        boolean anySplat = false;

        for (BloodDrop bd : kill.bloodDrops) {
            float st = t / bd.maxLife;
            if (st >= 1.0f) continue;
            float fade = st < 0.72f ? 1.0f : (1.0f - (st - 0.72f) / 0.28f);

            float tHit = solveGroundHitTime(bd.y0, bd.vy, 0.015f);
            if (sec >= tHit) {
                float sx = bx + bd.x0 + bd.vx * tHit;
                float sz = bz + bd.z0 + bd.vz * tHit;
                float spread = MathHelper.clamp((sec - tHit) / 0.14f, 0.25f, 1.0f);
                float rad = bd.splatRadius * spread;
                int br = (bd.rgb >> 16) & 0xFF;
                int bg = (bd.rgb >> 8) & 0xFF;
                int bb = bd.rgb & 0xFF;
                drawFlatDisc(splatBuf, worldMat, sx, by + 0.014f, sz, rad, br, bg, bb, Math.round(165f * fade), 10);
                anySplat = true;
            }
        }
        BuiltBuffer splatBuilt = splatBuf.endNullable();
        if (splatBuilt != null) {
            if (anySplat) BufferRenderer.drawWithGlobalProgram(splatBuilt);
            else splatBuilt.close();
        }

        // ПРОХОД 2: Объёмные фрагменты тела/брони с физикой отскока и вращением (с записью в depth-buffer)
        RenderSystem.depthMask(true);
        BufferBuilder chunkBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        boolean anyChunk = false;

        for (BodyChunk bc : kill.bodyChunks) {
            float st = t / bc.maxLife;
            if (st >= 1.0f) continue;
            float fade = st < 0.68f ? 1.0f : (1.0f - (st - 0.68f) / 0.32f);
            float scale = 0.30f + 0.70f * (float) Math.pow(fade, 0.65);

            float floorY = Math.min(bc.hx, Math.min(bc.hy, bc.hz)) * scale + 0.01f;
            float[] state = sampleBounceState(bc.x0, bc.y0, bc.z0, bc.vx, bc.vy, bc.vz, floorY, sec);
            float px = bx + state[0];
            float py = by + state[1];
            float pz = bz + state[2];
            float spinT = state[3];

            matrices.push();
            matrices.translate(px, py, pz);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotation(bc.initYawRad + bc.vRotY * spinT));
            matrices.multiply(RotationAxis.POSITIVE_X.rotation(bc.vRotX * spinT));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotation(bc.vRotZ * spinT));

            Matrix4f m = matrices.peek().getPositionMatrix();
            drawBodyChunkBox(chunkBuf, m, bc.hx * scale, bc.hy * scale, bc.hz * scale,
                    bc.rgb, bc.innerRgb, Math.round(250f * fade));
            matrices.pop();
            anyChunk = true;
        }

        BuiltBuffer chunkBuilt = chunkBuf.endNullable();
        if (chunkBuilt != null) {
            if (anyChunk) BufferRenderer.drawWithGlobalProgram(chunkBuilt);
            else chunkBuilt.close();
        }

        // ПРОХОД 3: Летящие капли крови и короткие кровавые шлейфы за кусками тела
        RenderSystem.depthMask(false);
        BufferBuilder bloodBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        boolean anyBlood = false;

        // Капли-брызги в полёте
        for (BloodDrop bd : kill.bloodDrops) {
            float st = t / bd.maxLife;
            if (st >= 1.0f) continue;
            float tHit = solveGroundHitTime(bd.y0, bd.vy, 0.015f);
            if (sec >= tHit) continue;

            float fade = 1.0f - st * 0.4f;
            float px = bx + bd.x0 + bd.vx * sec;
            float py = by + bd.y0 + bd.vy * sec - 0.5f * GRAVITY * sec * sec;
            float pz = bz + bd.z0 + bd.vz * sec;

            int br = (bd.rgb >> 16) & 0xFF;
            int bg = (bd.rgb >> 8) & 0xFF;
            int bb = bd.rgb & 0xFF;
            drawGlowDisc(bloodBuf, worldMat, right, up, px, py, pz, bd.radius * 1.9f, br, bg, bb, Math.round(215f * fade));
            anyBlood = true;
        }

        // Короткие шлейфы мелких капель за летящими кусками модельки
        for (BodyChunk bc : kill.bodyChunks) {
            if (!bc.bleedTrail) continue;
            float st = t / bc.maxLife;
            if (st >= 0.75f) continue;
            float floorY = Math.min(bc.hx, Math.min(bc.hy, bc.hz)) + 0.01f;
            float tHit = solveGroundHitTime(bc.y0, bc.vy, floorY);
            if (sec > tHit + 0.14f) continue;

            for (int k = 1; k <= 3; k++) {
                float pastSec = sec - k * 0.032f;
                if (pastSec <= 0.01f || pastSec >= tHit) continue;
                float tx = bx + bc.x0 + bc.vx * pastSec;
                float ty = by + bc.y0 + bc.vy * pastSec - 0.5f * GRAVITY * pastSec * pastSec;
                float tz = bz + bc.z0 + bc.vz * pastSec;
                float tr = (0.044f - k * 0.008f) * (1.0f - st);
                int ta = Math.round((175f - k * 36f) * (1.0f - st));
                if (ta > 8 && tr > 0.006f) {
                    drawGlowDisc(bloodBuf, worldMat, right, up, tx, ty, tz, tr, 155, 12, 22, ta);
                    anyBlood = true;
                }
            }
        }

        BuiltBuffer bloodBuilt = bloodBuf.endNullable();
        if (bloodBuilt != null) {
            if (anyBlood) BufferRenderer.drawWithGlobalProgram(bloodBuilt);
            else bloodBuilt.close();
        }
    }

    // ==================== ФИЗИКА ОТСКОКА И ЦВЕТА БРОНИ ====================
    private static float solveGroundHitTime(float y0, float vy, float floorY) {
        float h = Math.max(0.0f, y0 - floorY);
        float disc = vy * vy + 2.0f * GRAVITY * h;
        return (vy + (float) Math.sqrt(Math.max(0.0f, disc))) / GRAVITY;
    }

    // Возвращает {dx, dy, dz, effectiveSpinTime} с одним реалистичным отскоком и скольжением
    private static float[] sampleBounceState(float x0, float y0, float z0,
                                             float vx, float vy, float vz,
                                             float floorY, float sec) {
        float tHit = solveGroundHitTime(y0, vy, floorY);
        if (sec <= tHit) {
            return new float[]{
                    x0 + vx * sec,
                    Math.max(floorY, y0 + vy * sec - 0.5f * GRAVITY * sec * sec),
                    z0 + vz * sec,
                    sec
            };
        }

        float hx = x0 + vx * tHit;
        float hz = z0 + vz * tHit;
        float vyImpact = vy - GRAVITY * tHit; // отрицательная
        float vyBounce = Math.abs(vyImpact) * 0.30f;
        float vx2 = vx * 0.44f;
        float vz2 = vz * 0.44f;

        float dt2 = sec - tHit;
        float tBounceDur = (2.0f * vyBounce) / GRAVITY;
        if (vyBounce > 0.25f && dt2 < tBounceDur) {
            return new float[]{
                    hx + vx2 * dt2,
                    Math.max(floorY, floorY + vyBounce * dt2 - 0.5f * GRAVITY * dt2 * dt2),
                    hz + vz2 * dt2,
                    tHit + dt2 * 0.42f
            };
        }

        float dt3 = Math.max(0.0f, dt2 - tBounceDur);
        float slideFactor = (float) ((1.0 - Math.exp(-8.5 * dt3)) / 8.5);
        return new float[]{
                hx + vx2 * tBounceDur + vx2 * 0.35f * slideFactor,
                floorY,
                hz + vz2 * tBounceDur + vz2 * 0.35f * slideFactor,
                tHit + tBounceDur * 0.42f
        };
    }

    private static int[] extractArmorColors(LivingEntity entity) {
        if (entity == null) return new int[]{-1, -1, -1, -1};
        return new int[]{
                armorStackToRgb(entity.getEquippedStack(EquipmentSlot.HEAD)),
                armorStackToRgb(entity.getEquippedStack(EquipmentSlot.CHEST)),
                armorStackToRgb(entity.getEquippedStack(EquipmentSlot.LEGS)),
                armorStackToRgb(entity.getEquippedStack(EquipmentSlot.FEET))
        };
    }

    private static int armorStackToRgb(ItemStack st) {
        if (st == null || st.isEmpty()) return -1;
        Item it = st.getItem();
        if (it == Items.NETHERITE_HELMET || it == Items.NETHERITE_CHESTPLATE
                || it == Items.NETHERITE_LEGGINGS || it == Items.NETHERITE_BOOTS) {
            return 0x3B343D;
        }
        if (it == Items.DIAMOND_HELMET || it == Items.DIAMOND_CHESTPLATE
                || it == Items.DIAMOND_LEGGINGS || it == Items.DIAMOND_BOOTS) {
            return 0x45DFD0;
        }
        if (it == Items.IRON_HELMET || it == Items.IRON_CHESTPLATE
                || it == Items.IRON_LEGGINGS || it == Items.IRON_BOOTS) {
            return 0xCED5DE;
        }
        if (it == Items.GOLDEN_HELMET || it == Items.GOLDEN_CHESTPLATE
                || it == Items.GOLDEN_LEGGINGS || it == Items.GOLDEN_BOOTS) {
            return 0xF2C84B;
        }
        if (it == Items.CHAINMAIL_HELMET || it == Items.CHAINMAIL_CHESTPLATE
                || it == Items.CHAINMAIL_LEGGINGS || it == Items.CHAINMAIL_BOOTS) {
            return 0x8A93A0;
        }
        if (it == Items.LEATHER_HELMET || it == Items.LEATHER_CHESTPLATE
                || it == Items.LEATHER_LEGGINGS || it == Items.LEATHER_BOOTS) {
            return 0x8C583A;
        }
        if (it == Items.TURTLE_HELMET) return 0x43A84E;
        if (it == Items.ELYTRA) return 0x6F7382;
        return -1;
    }

    // ==================== 3D-ПРИМИТИВЫ ====================
    private static void drawBodyChunkBox(BufferBuilder buf, Matrix4f m, float hx, float hy, float hz,
                                         int outerRgb, int innerRgb, int a) {
        if (a <= 1 || hx <= 0.002f || hy <= 0.002f || hz <= 0.002f) return;
        int r = (outerRgb >> 16) & 0xFF, g = (outerRgb >> 8) & 0xFF, b = outerRgb & 0xFF;
        int ir = (innerRgb >> 16) & 0xFF, ig = (innerRgb >> 8) & 0xFF, ib = innerRgb & 0xFF;

        int tr = Math.min(255, Math.round(r * 1.18f)), tg = Math.min(255, Math.round(g * 1.18f)), tb = Math.min(255, Math.round(b * 1.18f));
        int sr = Math.round(r * 0.78f), sg = Math.round(g * 0.78f), sb = Math.round(b * 0.78f);

        // Верх, перед, зад и один бок — броня/скин; низ и внутренний срез — тёмно-красный скол
        quad(buf, m, -hx,  hy, -hz, -hx,  hy,  hz,  hx,  hy,  hz,  hx,  hy, -hz, tr, tg, tb, a);
        quad(buf, m, -hx, -hy, -hz,  hx, -hy, -hz,  hx, -hy,  hz, -hx, -hy,  hz, ir, ig, ib, a);
        quad(buf, m, -hx, -hy,  hz,  hx, -hy,  hz,  hx,  hy,  hz, -hx,  hy,  hz, r,  g,  b,  a);
        quad(buf, m, -hx, -hy, -hz, -hx,  hy, -hz,  hx,  hy, -hz,  hx, -hy, -hz, sr, sg, sb, a);
        quad(buf, m,  hx, -hy, -hz,  hx,  hy, -hz,  hx,  hy,  hz,  hx, -hy,  hz, sr, sg, sb, a);
        quad(buf, m, -hx, -hy, -hz, -hx, -hy,  hz, -hx,  hy,  hz, -hx,  hy, -hz, ir, ig, ib, a);
    }

    private static void drawHalfDome(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz, float rad,
                                     int r, int g, int b, int a, int slices, int stacks) {
        if (a <= 1 || rad <= 0.02f) return;
        for (int st = 0; st < stacks; st++) {
            float phi0 = (float) (Math.PI * 0.5 * st / stacks);
            float phi1 = (float) (Math.PI * 0.5 * (st + 1) / stacks);
            float y0 = cy + (float) Math.sin(phi0) * rad;
            float y1 = cy + (float) Math.sin(phi1) * rad;
            float r0 = (float) Math.cos(phi0) * rad;
            float r1 = (float) Math.cos(phi1) * rad;
            int a0 = Math.round(a * (1.0f - (float) st / stacks * 0.55f));
            int a1 = Math.round(a * (1.0f - (float) (st + 1) / stacks * 0.55f));

            for (int sl = 0; sl < slices; sl++) {
                float th0 = (float) (2.0 * Math.PI * sl / slices);
                float th1 = (float) (2.0 * Math.PI * (sl + 1) / slices);
                float c0 = (float) Math.cos(th0), s0 = (float) Math.sin(th0);
                float c1 = (float) Math.cos(th1), s1 = (float) Math.sin(th1);

                buf.vertex(m, cx + c0 * r0, y0, cz + s0 * r0).color(r, g, b, a0);
                buf.vertex(m, cx + c1 * r0, y0, cz + s1 * r0).color(r, g, b, a0);
                buf.vertex(m, cx + c1 * r1, y1, cz + s1 * r1).color(r, g, b, a1);

                buf.vertex(m, cx + c0 * r0, y0, cz + s0 * r0).color(r, g, b, a0);
                buf.vertex(m, cx + c1 * r1, y1, cz + s1 * r1).color(r, g, b, a1);
                buf.vertex(m, cx + c0 * r1, y1, cz + s0 * r1).color(r, g, b, a1);
            }
        }
    }

    private static void drawFlatDisc(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz, float rad,
                                     int r, int g, int b, int a, int segs) {
        if (a <= 1 || rad <= 0.005f) return;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            buf.vertex(m, cx, cy, cz).color(r, g, b, a);
            buf.vertex(m, cx + (float) Math.cos(a0) * rad, cy, cz + (float) Math.sin(a0) * rad).color(r, g, b, a / 3);
            buf.vertex(m, cx + (float) Math.cos(a1) * rad, cy, cz + (float) Math.sin(a1) * rad).color(r, g, b, a / 3);
        }
    }

    private static void drawFlatRibbonLine(BufferBuilder buf, Matrix4f m, Vector3f a, Vector3f b,
                                           float halfW, int r, int g, int bl, int alpha) {
        if (alpha <= 1) return;
        float dx = b.x - a.x;
        float dz = b.z - a.z;
        float len = (float) Math.hypot(dx, dz);
        if (len < 1e-5f) return;
        float nx = -dz / len * halfW;
        float nz = dx / len * halfW;

        buf.vertex(m, a.x + nx, a.y, a.z + nz).color(r, g, bl, alpha);
        buf.vertex(m, a.x - nx, a.y, a.z - nz).color(r, g, bl, alpha);
        buf.vertex(m, b.x - nx, b.y, b.z - nz).color(r, g, bl, alpha);

        buf.vertex(m, a.x + nx, a.y, a.z + nz).color(r, g, bl, alpha);
        buf.vertex(m, b.x - nx, b.y, b.z - nz).color(r, g, bl, alpha);
        buf.vertex(m, b.x + nx, b.y, b.z + nz).color(r, g, bl, alpha);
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

    private static void drawVerticalColumn(BufferBuilder buf, Matrix4f m, float bx, float by, float bz,
                                           float height, float botR, float topR, int r, int g, int b, int alpha) {
        if (alpha <= 1 || botR <= 0.005f) return;
        int segs = 16;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.vertex(m, bx + c0 * botR, by, bz + s0 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * botR, by, bz + s1 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * topR, by + height, bz + s1 * topR).color(r, g, b, alpha / 5);
            buf.vertex(m, bx + c0 * botR, by, bz + s0 * botR).color(r, g, b, alpha);
            buf.vertex(m, bx + c1 * topR, by + height, bz + s1 * topR).color(r, g, b, alpha / 5);
            buf.vertex(m, bx + c0 * topR, by + height, bz + s0 * topR).color(r, g, b, alpha / 5);
        }
    }

    private static void drawCameraBeam(BufferBuilder buf, Matrix4f m, Vector3f p1, Vector3f p2,
                                       float halfW, int r, int g, int b, int a) {
        if (a <= 1 || halfW <= 0.001f) return;
        Vector3f tangent = new Vector3f(p2).sub(p1);
        if (tangent.lengthSquared() < 1e-6f) return;
        tangent.normalize();
        Vector3f mid = new Vector3f(p1).add(p2).mul(0.5f);
        Vector3f view = new Vector3f(-mid.x, -mid.y, -mid.z);
        if (view.lengthSquared() < 1e-6f) view.set(0f, 0f, 1f);
        else view.normalize();
        Vector3f side = new Vector3f(tangent).cross(view);
        if (side.lengthSquared() < 1e-6f) side.set(1f, 0f, 0f);
        else side.normalize();
        side.mul(halfW);

        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p1.x - side.x, p1.y - side.y, p1.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p1.x + side.x, p1.y + side.y, p1.z + side.z).color(r, g, b, a);
        buf.vertex(m, p2.x - side.x, p2.y - side.y, p2.z - side.z).color(r, g, b, a);
        buf.vertex(m, p2.x + side.x, p2.y + side.y, p2.z + side.z).color(r, g, b, a);
    }

    private static void drawFlatRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                     float rIn, float rOut, int r, int g, int b, int a, int segs) {
        if (a <= 1 || rOut <= 0.01f) return;
        rIn = Math.max(0.01f, rIn);
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rOut, cy, cz + s0 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c0 * rIn, cy, cz + s0 * rIn).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rOut, cy, cz + s1 * rOut).color(r, g, b, a);
            buf.vertex(m, cx + c1 * rIn, cy, cz + s1 * rIn).color(r, g, b, a);
        }
    }

    private static void drawGlowDisc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                     float x, float y, float z, float radius,
                                     int r, int g, int b, int centerAlpha) {
        if (centerAlpha <= 1 || radius <= 0.005f) return;
        int segs = 10;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;
            buf.vertex(m, x, y, z).color(r, g, b, centerAlpha);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
        }
    }

    private static int darkenRgb(int rgb, float f) {
        int r = Math.max(0, Math.min(255, Math.round(((rgb >> 16) & 0xFF) * f)));
        int g = Math.max(0, Math.min(255, Math.round(((rgb >> 8) & 0xFF) * f)));
        int b = Math.max(0, Math.min(255, Math.round((rgb & 0xFF) * f)));
        return (r << 16) | (g << 8) | b;
    }

    private static int mixRgb(int c1, int c2, float t) {
        int r = Math.round(((c1 >> 16) & 0xFF) * (1f - t) + ((c2 >> 16) & 0xFF) * t);
        int g = Math.round(((c1 >> 8) & 0xFF) * (1f - t) + ((c2 >> 8) & 0xFF) * t);
        int b = Math.round((c1 & 0xFF) * (1f - t) + (c2 & 0xFF) * t);
        return (MathHelper.clamp(r, 0, 255) << 16) | (MathHelper.clamp(g, 0, 255) << 8) | MathHelper.clamp(b, 0, 255);
    }

    private static int[] rgb3(int rgb) {
        return new int[]{(rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF};
    }

    /** Сдвиг оттенка (доля круга), прибавка насыщенности и множитель яркости в HSV */
    private static int shiftHsv(int rgb, float dHue, float dSat, float valMul) {
        float r = ((rgb >> 16) & 0xFF) / 255f, g = ((rgb >> 8) & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float h = 0f;
        if (d > 1e-5f) {
            if (max == r) h = ((g - b) / d) / 6f;
            else if (max == g) h = ((b - r) / d + 2f) / 6f;
            else h = ((r - g) / d + 4f) / 6f;
        }
        float sat = max > 1e-5f ? d / max : 0f;
        // Для почти серых цветов сдвиг оттенка бессмыслен — только затемняем
        if (sat > 0.08f) sat = MathHelper.clamp(sat + dSat, 0f, 1f);
        h = h + dHue;
        h -= (float) Math.floor(h);
        float v = MathHelper.clamp(max * valMul, 0f, 1f);
        float hh = h * 6f;
        int i = (int) Math.floor(hh) % 6;
        float f = hh - (float) Math.floor(hh);
        float p = v * (1f - sat), q = v * (1f - f * sat), t = v * (1f - (1f - f) * sat);
        float rr, gg, bb;
        switch (i) {
            case 0 -> { rr = v; gg = t; bb = p; }
            case 1 -> { rr = q; gg = v; bb = p; }
            case 2 -> { rr = p; gg = v; bb = t; }
            case 3 -> { rr = p; gg = q; bb = v; }
            case 4 -> { rr = t; gg = p; bb = v; }
            default -> { rr = v; gg = p; bb = q; }
        }
        return (Math.round(rr * 255f) << 16) | (Math.round(gg * 255f) << 8) | Math.round(bb * 255f);
    }
}