package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.InspectCamera;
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
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class CosmeticsRenderer {
    // Анатомия ванильной модели игрока в блоках (масштаб 1.0) — по ней садятся все аксессуары
    private static final float NECK_Y = 1.40625f;           // шея и верх корпуса (24px × 0.9375)
    private static final float SNEAK_DROP = 0.125f;         // сдвиг всей модели вниз в присяде
    private static final float SNEAK_HEAD_DROP = 0.246f;    // голова в присяде ниже на 4.2px
    private static final float SNEAK_BODY_DROP = 0.1875f;   // корпус в присяде ниже на 3.2px
    private static final float SNEAK_BODY_TILT = 28.65f;    // наклон корпуса вперёд (0.5 рад)
    private static final float HEAD_TOP = 0.48f;            // макушка над шеей с учётом слоя шапки скина
    private static final float BACK_Z = 0.125f;             // задняя грань корпуса со слоем куртки
    private static final float ARMOR_LIFT = 0.06f;          // толщина брони поверх модели
    private static final float CAPE_LEN = 0.94f;
    private static final float CAPE_THICK = 0.022f;
    private static final float CAPE_MIN_REL = 4.0f;         // минимальный угол плаща от спины, градусы

    private record Body(double x, double y, double z, float bodyYaw, float headYaw, float headPitch,
                        boolean sneak, float scale, boolean helmet, boolean chest) {}

    // ---------- Физика аксессуаров: пружины второго порядка в реальном времени, от FPS не зависят ----------
    private static long lastNanos = System.nanoTime();
    private static long previewUntilMs = 0L;

    /** Пружина-демпфер: x'' = ω²·(цель − x) − 2ζω·x'. Шаги по 1/240 с — устойчиво при любом FPS. */
    private static final class Spring {
        float x, v;

        void step(float target, float w, float zeta, float dt) {
            int n = Math.max(1, Math.min(10, (int) Math.ceil(dt * 240.0f)));
            float h = dt / n;
            for (int i = 0; i < n; i++) {
                v += (w * w * (target - x) - 2.0f * zeta * w * v) * h;
                x += v * h;
            }
        }

        void snap(float target) {
            x = target;
            v = 0.0f;
        }
    }

    // Плащ — гибкая цепочка: у каждого сегмента свой угол от вертикали (градусы, «+» — от спины назад).
    // Верх следует за корпусом, низ отстаёт и догоняет с запаздыванием — ткань гнётся, а не поворачивается доской.
    private static final int CAPE_SEGS = 12;
    private static final Spring[] CAPE_SEG = new Spring[CAPE_SEGS];
    private static final float[] CAPE_ANG = new float[CAPE_SEGS];
    private static final Spring CAPE_ROLL = new Spring(), CAPE_SWAY = new Spring();
    private static float capeWalk = 0.0f, capeFlutter = 0.0f, capeFlutterAmp = 0.0f, capeBillow = 0.0f;
    private static boolean capeInit = false;

    static {
        for (int i = 0; i < CAPE_SEGS; i++) CAPE_SEG[i] = new Spring();
    }

    // Скорости поворота корпуса и головы (град/с) — от них инерция крыльев, плаща и шляп
    private static float lastBodyYaw = Float.NaN, lastHeadYaw = 0.0f, lastHeadPitch = 0.0f;
    private static float bodyYawRate = 0.0f, headYawRate = 0.0f, headPitchRate = 0.0f;

    // Крылья: накопленная фаза взмаха + инерция на поворотах и в прыжке
    private static float wingPhase = 0f, wingFreq = 2.1f, wingAmp = 7.0f, wingSpread = 0f;
    private static final Spring WING_LIFT = new Spring(), WING_LAG = new Spring();

    // Шляпы: покачивание от резких поворотов головы, нимб отстаёт при прыжке
    private static final Spring HAT_PITCH = new Spring(), HAT_ROLL = new Spring(), HALO_LAG = new Spring();

    /** Плавная смена аксессуара: старый стиль втягивается, новый вырастает (prog 0..1). */
    private static final class Appear {
        int shown = -1;
        float prog = 0.0f;

        float update(int target, float dt, float inSpeed, float outSpeed) {
            if (shown < 0) {
                shown = target;
                prog = target > 0 ? 1.0f : 0.0f;
                return prog;
            }
            if (target != shown) {
                if (shown == 0 || prog <= 0.0f) {
                    shown = target;
                    prog = 0.0f;
                } else {
                    prog = Math.max(0.0f, prog - dt * outSpeed);
                }
            } else if (shown > 0) {
                prog = Math.min(1.0f, prog + dt * inSpeed);
            }
            return prog;
        }

        boolean visible() { return shown > 0 && prog > 0.001f; }
    }

    private static final Appear APPEAR_WINGS = new Appear();
    private static final Appear APPEAR_HAT = new Appear();
    private static final Appear APPEAR_CAPE = new Appear();
    private static final Appear APPEAR_KAGUNE = new Appear();

    private static float approachExp(float cur, float target, float speed, float dt) {
        return cur + (target - cur) * (1.0f - (float) Math.exp(-speed * dt));
    }

    private static float previewPulse() {
        long nowMs = System.currentTimeMillis();
        if (nowMs >= previewUntilMs) return 1.0f;
        float pp = (previewUntilMs - nowMs) / 1000.0f;
        return 1.0f + 0.15f * (float) Math.sin(pp * 13.0f) * MathHelper.clamp(pp, 0.0f, 1.0f);
    }

    /** Производные углов по кадрам с лёгким сглаживанием: кадры не совпадают с тиками, сырая разность шумит. */
    private static void updateBodyRates(float bodyYaw, float headYaw, float headPitch, float dt) {
        if (Float.isNaN(lastBodyYaw)) {
            lastBodyYaw = bodyYaw;
            lastHeadYaw = headYaw;
            lastHeadPitch = headPitch;
        }
        float inv = 1.0f / Math.max(0.004f, dt);
        float by = MathHelper.clamp(MathHelper.wrapDegrees(bodyYaw - lastBodyYaw) * inv, -720.0f, 720.0f);
        float hy = MathHelper.clamp(MathHelper.wrapDegrees(headYaw - lastHeadYaw) * inv, -720.0f, 720.0f);
        float hp = MathHelper.clamp((headPitch - lastHeadPitch) * inv, -720.0f, 720.0f);
        float k = 1.0f - (float) Math.exp(-16.0f * dt);
        bodyYawRate += (by - bodyYawRate) * k;
        headYawRate += (hy - headYawRate) * k;
        headPitchRate += (hp - headPitchRate) * k;
        lastBodyYaw = bodyYaw;
        lastHeadYaw = headYaw;
        lastHeadPitch = headPitch;
    }

    /**
     * Плащ: цели берутся из ванильного «отставания» плаща (capeX/Y/Z), а сегменты догоняют их пружинами
     * сверху вниз. Низ получает дополнительный выгиб на бегу и бегущую волну ткани.
     */
    private static void updateCapePhysics(ClientPlayerEntity p, float td, float bodyYaw, boolean sneak, float dt) {
        double dx = MathHelper.lerp(td, p.prevCapeX, p.capeX) - MathHelper.lerp(td, p.prevX, p.getX());
        double dy = MathHelper.lerp(td, p.prevCapeY, p.capeY) - MathHelper.lerp(td, p.prevY, p.getY());
        double dz = MathHelper.lerp(td, p.prevCapeZ, p.capeZ) - MathHelper.lerp(td, p.prevZ, p.getZ());
        float yawRad = bodyYaw * MathHelper.RADIANS_PER_DEGREE;
        double backX = MathHelper.sin(yawRad), backZ = -MathHelper.cos(yawRad);

        float lift = MathHelper.clamp((float) dy * 10.0f, -6.0f, 32.0f);
        float back = MathHelper.clamp((float) (dx * backX + dz * backZ) * 100.0f, 0.0f, 150.0f);
        float side = MathHelper.clamp((float) (dx * backZ - dz * backX) * 100.0f, -20.0f, 20.0f);

        float speed = (float) p.getVelocity().horizontalLength();
        float run = MathHelper.clamp(speed / 0.28f, 0.0f, 1.0f);
        capeWalk = (capeWalk + speed * dt * 38.0f) % (float) (Math.PI * 2000.0);
        lift += MathHelper.sin(capeWalk) * Math.min(1.0f, speed * 6.0f) * 4.0f;
        capeFlutter = (capeFlutter + dt * (2.4f + 8.5f * run)) % (float) (Math.PI * 2000.0);
        capeFlutterAmp = approachExp(capeFlutterAmp, 1.4f + 6.0f * run, 4.0f, dt);
        capeBillow = approachExp(capeBillow, 0.035f * run, 5.0f, dt);

        float top = 6.0f + back * 0.5f + lift + (sneak ? SNEAK_BODY_TILT * 0.9f : 0.0f);
        float minAbs = CAPE_MIN_REL + (sneak ? SNEAK_BODY_TILT : 0.0f);
        float prevTarget = 0.0f;
        for (int i = 0; i < CAPE_SEGS; i++) {
            float t = i / (float) (CAPE_SEGS - 1);
            float target = top + t * (back * 0.16f + run * 9.0f)
                    + MathHelper.sin(capeFlutter - t * 3.4f) * capeFlutterAmp * t;
            Spring s = CAPE_SEG[i];
            if (!capeInit) {
                s.snap(Math.max(minAbs, target));
            } else if (i == 0) {
                s.step(target, 14.0f, 0.55f, dt);
            } else {
                // Изгиб относительно уже посчитанного верхнего сегмента: волна идёт сверху вниз с запаздыванием
                float follow = CAPE_SEG[i - 1].x + (target - prevTarget);
                s.step(MathHelper.lerp(0.18f, follow, target), 13.0f - 6.0f * t, 0.42f, dt);
            }
            if (s.x < minAbs) {
                s.x = minAbs;
                if (s.v < 0.0f) s.v = 0.0f;
            } else if (s.x > minAbs + 95.0f) {
                s.x = minAbs + 95.0f;
                if (s.v > 0.0f) s.v = 0.0f;
            }
            prevTarget = target;
        }
        capeInit = true;

        CAPE_ROLL.step(MathHelper.clamp(side * 0.5f - bodyYawRate * 0.012f, -16.0f, 16.0f), 9.0f, 0.5f, dt);
        CAPE_SWAY.step(MathHelper.clamp(bodyYawRate * 0.0011f, -0.15f, 0.15f), 7.5f, 0.38f, dt);
    }

    /** Углы сегментов плаща относительно спины (с учётом наклона в присяде), не меньше CAPE_MIN_REL. */
    private static float[] capeRelAngles(boolean sneak) {
        float tilt = sneak ? SNEAK_BODY_TILT : 0.0f;
        for (int i = 0; i < CAPE_SEGS; i++) CAPE_ANG[i] = Math.max(CAPE_MIN_REL, CAPE_SEG[i].x - tilt);
        return CAPE_ANG;
    }

    /** Насколько плащ отходит от спины на глубине depth (для посадки крыльев поверх него). */
    private static float capeOffsetAt(float[] ang, float depth) {
        float seg = CAPE_LEN / CAPE_SEGS, y = 0.0f, z = 0.0f;
        for (int i = 0; i < ang.length && y < depth; i++) {
            float a = ang[i] * MathHelper.RADIANS_PER_DEGREE;
            float step = Math.min(seg, depth - y);
            z += MathHelper.sin(a) * step;
            y += step;
        }
        return z;
    }

    // Фаза взмаха накапливается, поэтому смена темпа (земля ↔ воздух) идёт плавно, без скачков
    private static void updateWingMotion(ClientPlayerEntity p, float dt) {
        boolean active = p.getVelocity().horizontalLengthSquared() > 0.015 || !p.isOnGround();
        wingFreq = approachExp(wingFreq, active ? 4.8f : 2.1f, 4.0f, dt);
        wingAmp = approachExp(wingAmp, active ? 16.0f : 7.0f, 4.0f, dt);
        wingSpread = approachExp(wingSpread, active ? 1.0f : 0.0f, 3.0f, dt);
        wingPhase = (wingPhase + wingFreq * dt) % (float) (Math.PI * 2.0);
        // В падении крылья задираются, в прыжке прижимаются; на поворотах отстают от корпуса
        float vy = p.isOnGround() ? 0.0f : (float) p.getVelocity().y;
        WING_LIFT.step(MathHelper.clamp(-vy * 55.0f, -12.0f, 22.0f), 7.0f, 0.45f, dt);
        WING_LAG.step(MathHelper.clamp(bodyYawRate * 0.035f, -14.0f, 14.0f), 8.0f, 0.5f, dt);
    }

    private static void updateHatPhysics(ClientPlayerEntity p, float dt) {
        HAT_ROLL.step(MathHelper.clamp(-headYawRate * 0.011f, -9.0f, 9.0f), 13.0f, 0.30f, dt);
        HAT_PITCH.step(MathHelper.clamp(-headPitchRate * 0.013f, -9.0f, 9.0f), 13.0f, 0.30f, dt);
        float vy = p.isOnGround() ? 0.0f : (float) p.getVelocity().y;
        HALO_LAG.step(MathHelper.clamp(-vy * 0.35f, -0.08f, 0.10f), 9.0f, 0.35f, dt);
    }

    /** Верх корпуса: поворот тела и наклон в присяде, как у модели игрока. */
    private static void anchorBodyTop(MatrixStack matrices, Body body) {
        matrices.translate(body.x(), body.y(), body.z());
        matrices.scale(body.scale(), body.scale(), body.scale());
        matrices.translate(0.0f, body.sneak() ? NECK_Y - SNEAK_DROP - SNEAK_BODY_DROP : NECK_Y, 0.0f);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - body.bodyYaw()));
        if (body.sneak()) matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-SNEAK_BODY_TILT));
    }

    /** Шея: голова вращается вокруг неё по повороту и наклону. */
    private static void anchorHead(MatrixStack matrices, Body body) {
        matrices.translate(body.x(), body.y(), body.z());
        matrices.scale(body.scale(), body.scale(), body.scale());
        matrices.translate(0.0f, body.sneak() ? NECK_Y - SNEAK_DROP - SNEAK_HEAD_DROP : NECK_Y, 0.0f);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - body.headYaw()));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-body.headPitch()));
    }

    private CosmeticsRenderer() {}

    /** Примерка: все аксессуары импульсно пульсируют масштабом несколько секунд */
    public static void previewAll(long ms) {
        previewUntilMs = System.currentTimeMillis() + ms;
    }

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || matrices == null) return;

        if (client.options.getPerspective().isFirstPerson() && !InspectCamera.isRendering()) {
            resetPhysics();
            return;
        }

        int wingsStyle = SnowlessClient.CONFIG.getWingsStyle();
        int hatStyle = SnowlessClient.CONFIG.getHatStyle();
        int capeStyle = SnowlessClient.CONFIG.getCapeStyle();
        int kaguneStyle = SnowlessClient.CONFIG.getKaguneStyle();

        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (nowNanos - lastNanos) / 1_000_000_000f));
        lastNanos = nowNanos;

        ItemStack chestStack = player.getEquippedStack(EquipmentSlot.CHEST);
        int capeTarget = chestStack.isOf(Items.ELYTRA) ? 0 : capeStyle;
        // Новый стиль вырастает из спины, прежний перед этим плавно втягивается
        float wingsGrow = APPEAR_WINGS.update(wingsStyle, dt, 1.05f, 3.2f);
        float hatGrow = APPEAR_HAT.update(hatStyle, dt, 1.6f, 3.6f);
        float capeGrow = APPEAR_CAPE.update(capeTarget, dt, 1.35f, 3.6f);
        float kagGrow = APPEAR_KAGUNE.update(kaguneStyle, dt, 0.85f, 2.6f);

        boolean anyBody = APPEAR_WINGS.visible() || APPEAR_HAT.visible() || APPEAR_CAPE.visible() || APPEAR_KAGUNE.visible();
        if (!anyBody || player.isInvisible()) {
            resetPhysics();
            return;
        }

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y;
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevHeadYaw, player.headYaw);
        float headPitch = MathHelper.lerp(tickDelta, player.prevPitch, player.getPitch());
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        boolean sneak = player.isInSneakingPose();
        updateBodyRates(bodyYaw, headYaw, headPitch, dt);
        updateCapePhysics(player, tickDelta, bodyYaw, sneak, dt);
        updateWingMotion(player, dt);
        updateHatPhysics(player, dt);

        // Лёжа, в плавании и в полёте на элитрах модель не вертикальна — аксессуары корпуса не рисуем
        EntityPose pose = player.getPose();
        boolean upright = pose == EntityPose.STANDING || pose == EntityPose.CROUCHING;
        // Пульсация примерки масштабирует аксессуары вокруг игрока, а не вокруг камеры
        Body body = new Body(px, py, pz, bodyYaw, headYaw, headPitch, sneak,
                player.getScale() * previewPulse(),
                !player.getEquippedStack(EquipmentSlot.HEAD).isEmpty(), !chestStack.isEmpty());

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            boolean kagDrawn = false;
            if (upright) {
                float[] capeAng = capeRelAngles(sneak);
                if (APPEAR_HAT.visible()) renderHat(matrices, body, APPEAR_HAT.shown, timeSec, hatGrow);
                boolean capeOn = APPEAR_CAPE.visible();
                if (capeOn) {
                    renderCape(matrices, body, APPEAR_CAPE.shown, capeGrow, capeAng, CAPE_ROLL.x, CAPE_SWAY.x,
                            capeBillow, timeSec);
                }
                if (APPEAR_WINGS.visible()) {
                    float capeLift = capeOn ? capeOffsetAt(capeAng, 0.17f) + CAPE_THICK + 0.03f : -1.0f;
                    renderWings(matrices, body, APPEAR_WINGS.shown, capeLift, timeSec, wingsGrow);
                }
                if (APPEAR_KAGUNE.visible()) {
                    renderKaguneWorld(matrices, player, body, APPEAR_KAGUNE.shown, kagGrow, dt, timeSec, tickDelta);
                    kagDrawn = true;
                }
            }
            if (!kagDrawn) kagHasLast = false;
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /** Аксессуары не рисовались — при следующем показе физика стартует из позы, без «прилёта» издалека. */
    private static void resetPhysics() {
        kagHasLast = false;
        capeInit = false;
        lastBodyYaw = Float.NaN;
        bodyYawRate = headYawRate = headPitchRate = 0.0f;
        WING_LIFT.snap(0.0f);
        WING_LAG.snap(0.0f);
        HAT_PITCH.snap(0.0f);
        HAT_ROLL.snap(0.0f);
        HALO_LAG.snap(0.0f);
        CAPE_ROLL.snap(0.0f);
        CAPE_SWAY.snap(0.0f);
    }

    // ==================== 1. ШЛЯПЫ (1=China Hat, 2=Нимб, 3=Корона, 4=Рога) ====================
    private static void renderHat(MatrixStack matrices, Body body, int style, float timeSec, float grow) {
        int col = SnowlessClient.CONFIG.getHatColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        float op = SnowlessClient.CONFIG.getHatOpacity();
        int segs = SnowlessClient.CONFIG.getQualitySegments(36);
        float lift = body.helmet() ? ARMOR_LIFT : 0.0f;

        matrices.push();
        // Все стили крепятся к шее и вращаются вместе с головой (поворот и наклон, присяд, масштаб)
        anchorHead(matrices, body);

        if (grow < 0.999f) {
            // Появление: шляпа опускается на голову с пружинистым масштабом и полуоборотом
            float fall = 1.0f - easeOutCubic(grow);
            float pivot = HEAD_TOP + lift;
            float sc = Math.max(0.001f, easeOutBack(grow));
            matrices.translate(0.0f, pivot + fall * 0.32f, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(fall * 200.0f));
            matrices.scale(sc, sc, sc);
            matrices.translate(0.0f, -pivot, 0.0f);
            op *= Math.min(1.0f, grow * 2.5f);
        }

        // Инерция: при резком повороте или кивке головы убор чуть отстаёт и покачивается на макушке.
        // Нимб парит над головой, поэтому отклоняется заметнее и отстаёт по высоте в прыжке.
        float wobble = style == 2 ? 1.8f : 1.0f;
        float pivotY = HEAD_TOP + lift;
        matrices.translate(0.0f, pivotY, 0.0f);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(HAT_PITCH.x * wobble));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(HAT_ROLL.x * wobble));
        matrices.translate(0.0f, -pivotY, 0.0f);

        if (style == 2) {
            // 2: Объёмный 3D-нимб (круглое сечение + ореол + 4 орбитальных огонька)
            float hover = (float) Math.sin(timeSec * 2.6f) * 0.028f + HALO_LAG.x;
            matrices.translate(0.0f, HEAD_TOP + lift + 0.17f + hover, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 1.1f));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(4.5f * (float) Math.sin(timeSec * 1.4f)));

            Matrix4f m = matrices.peek().getPositionMatrix();
            // Плотное яркое ядро
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            BufferBuilder core = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            drawSmoothTorus(core, m, 0.31f, 0.022f, r, g, b, Math.round(235 * op), segs, 6);
            BuiltBuffer coreBuilt = core.endNullable();
            if (coreBuilt != null) BufferRenderer.drawWithGlobalProgram(coreBuilt);

            // Внешнее мягкое аддитивное свечение + 4 парящих кристаллика вокруг нимба
            RenderSystem.depthMask(false);
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            BufferBuilder glow = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            drawSmoothTorus(glow, m, 0.31f, 0.052f, r, g, b, Math.round(72 * op), segs, 5);
            drawSmoothTorus(glow, m, 0.31f, 0.011f, 255, 255, 255, Math.round(210 * op), segs, 4);
            for (int i = 0; i < 4; i++) {
                float a = timeSec * 2.0f + (float) (i * Math.PI * 0.5);
                float mx = (float) Math.cos(a) * 0.40f;
                float my = (float) Math.sin(timeSec * 3.5f + i * 1.5f) * 0.04f;
                float mz = (float) Math.sin(a) * 0.40f;
                drawOctahedron(glow, m, mx, my, mz, 0.022f, 0.038f, 255, 255, 255, Math.round(215 * op));
            }
            BuiltBuffer glowBuilt = glow.endNullable();
            if (glowBuilt != null) BufferRenderer.drawWithGlobalProgram(glowBuilt);

        } else {
            // Для China Hat, Короны и Рогов — чёткое следование за поворотом и наклоном головы
            // Посадка по макушке: поля шляпы и обод короны чуть утоплены, чтобы не было зазора,
            // но углы головы (и шлема) не пробивают модель
            float sitY = switch (style) {
                case 1 -> HEAD_TOP - 0.09f;
                case 3 -> HEAD_TOP - 0.05f;
                default -> HEAD_TOP - 0.03f;
            };
            matrices.translate(0.0f, sitY + lift, 0.0f);
            if (style == 3) {
                // Обод короны охватывает голову по диагонали квадрата, а не врезается в её углы
                float cs = body.helmet() ? 1.45f : 1.2f;
                matrices.scale(cs, cs, cs);
            }

            Matrix4f m = matrices.peek().getPositionMatrix();
            RenderSystem.depthMask(op > 0.72f);
            RenderSystem.defaultBlendFunc();

            if (style == 1) {
                // 1: Гранёная 3D China Hat с тёмной подкладкой, светлым верхом и ободком
                float rad = 0.58f;
                float h = 0.30f;
                int aMain = Math.round(235 * op);
                int topR = brighten(r, 0.52f), topG = brighten(g, 0.52f), topB = brighten(b, 0.52f);
                int darkR = darken(r, 0.42f), darkG = darken(g, 0.42f), darkB = darken(b, 0.42f);

                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (int i = 0; i < segs; i++) {
                    float a0 = (float) (2.0 * Math.PI * i / segs);
                    float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
                    float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                    float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

                    // Мягкое гранёное затенение по кругу для объёма
                    float facet = 0.80f + 0.20f * (float) Math.sin(a0 + 0.6f);
                    int fr = Math.round(r * facet), fg = Math.round(g * facet), fb = Math.round(b * facet);

                    // Верхняя грань конуса
                    buf.vertex(m, 0f, h, 0f).color(topR, topG, topB, aMain);
                    buf.vertex(m, c0 * rad, 0f, s0 * rad).color(fr, fg, fb, aMain);
                    buf.vertex(m, c1 * rad, 0f, s1 * rad).color(fr, fg, fb, aMain);

                    // Тёмная внутренняя подкладка снизу
                    buf.vertex(m, 0f, h - 0.03f, 0f).color(darkR, darkG, darkB, aMain);
                    buf.vertex(m, c1 * (rad - 0.02f), -0.008f, s1 * (rad - 0.02f)).color(darkR, darkG, darkB, aMain);
                    buf.vertex(m, c0 * (rad - 0.02f), -0.008f, s0 * (rad - 0.02f)).color(darkR, darkG, darkB, aMain);

                    // Светлый чёткий кант по краю
                    quad(buf, m,
                            c0 * (rad - 0.022f), 0.004f, s0 * (rad - 0.022f),
                            c0 * (rad + 0.012f), -0.005f, s0 * (rad + 0.012f),
                            c1 * (rad + 0.012f), -0.005f, s1 * (rad + 0.012f),
                            c1 * (rad - 0.022f), 0.004f, s1 * (rad - 0.022f),
                            255, 255, 255, Math.round(240 * op));
                }
                // Верхушка-навершие
                drawOctahedron(buf, m, 0f, h + 0.035f, 0f, 0.035f, 0.045f, 255, 255, 255, aMain);

                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            } else if (style == 3) {
                // 3: Объёмная корона с толстым ободом, чередующимися зубцами и камнями
                int aMain = Math.round(245 * op);
                int hiR = brighten(r, 0.45f), hiG = brighten(g, 0.45f), hiB = brighten(b, 0.45f);
                int shR = darken(r, 0.55f), shG = darken(g, 0.55f), shB = darken(b, 0.55f);

                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                int pts = 12;
                float rOut = 0.285f, rIn = 0.255f;
                float bandH = 0.075f;

                for (int i = 0; i < pts; i++) {
                    float a0 = (float) (2.0 * Math.PI * i / pts);
                    float a1 = (float) (2.0 * Math.PI * (i + 1) / pts);
                    float am = (a0 + a1) * 0.5f;
                    float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                    float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                    float cm = (float) Math.cos(am), sm = (float) Math.sin(am);

                    // Внешняя и внутренняя стенка обода
                    quad(buf, m, c0 * rOut, 0f, s0 * rOut, c1 * rOut, 0f, s1 * rOut, c1 * rOut, bandH, s1 * rOut, c0 * rOut, bandH, s0 * rOut, r, g, b, aMain);
                    quad(buf, m, c0 * rIn, 0f, s0 * rIn, c0 * rIn, bandH, s0 * rIn, c1 * rIn, bandH, s1 * rIn, c1 * rIn, 0f, s1 * rIn, shR, shG, shB, aMain);
                    quad(buf, m, c0 * rIn, bandH, s0 * rIn, c0 * rOut, bandH, s0 * rOut, c1 * rOut, bandH, s1 * rOut, c1 * rIn, bandH, s1 * rIn, hiR, hiG, hiB, aMain);

                    // Чередующиеся высокие и малые острые зубцы
                    float spireH = (i % 2 == 0) ? 0.21f : 0.145f;
                    float rTip = rOut + 0.024f;
                    buf.vertex(m, c0 * rOut, bandH, s0 * rOut).color(r, g, b, aMain);
                    buf.vertex(m, c1 * rOut, bandH, s1 * rOut).color(r, g, b, aMain);
                    buf.vertex(m, cm * rTip, spireH, sm * rTip).color(hiR, hiG, hiB, aMain);

                    buf.vertex(m, c1 * rIn, bandH, s1 * rIn).color(shR, shG, shB, aMain);
                    buf.vertex(m, c0 * rIn, bandH, s0 * rIn).color(shR, shG, shB, aMain);
                    buf.vertex(m, cm * (rTip - 0.015f), spireH, sm * (rTip - 0.015f)).color(r, g, b, aMain);

                    // Светящиеся кристаллы-камни на каждом втором зубце
                    if (i % 2 == 0) {
                        drawOctahedron(buf, m, cm * (rOut + 0.014f), bandH * 0.52f, sm * (rOut + 0.014f), 0.022f, 0.026f, 255, 255, 255, aMain);
                        drawOctahedron(buf, m, cm * rTip, spireH + 0.018f, sm * rTip, 0.016f, 0.022f, 255, 255, 255, aMain);
                    }
                }
                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            } else {
                // 4: Объёмные 6-гранные изогнутые рога (правильно загнуты назад +Z и вверх +Y)
                int aMain = Math.round(245 * op);
                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (int side : new int[]{-1, 1}) {
                    float[][] pts = {
                            {side * 0.19f, -0.02f, -0.15f, 0.056f},
                            {side * 0.29f,  0.07f, -0.08f, 0.046f},
                            {side * 0.36f,  0.19f,  0.04f, 0.034f},
                            {side * 0.33f,  0.33f,  0.14f, 0.020f},
                            {side * 0.25f,  0.42f,  0.19f, 0.004f}
                    };
                    for (int s = 0; s < pts.length - 1; s++) {
                        float t0 = (float) s / (pts.length - 1);
                        float t1 = (float) (s + 1) / (pts.length - 1);
                        int r0 = Math.round(darken(r, 0.55f) + (brighten(r, 0.45f) - darken(r, 0.55f)) * t0);
                        int g0 = Math.round(darken(g, 0.55f) + (brighten(g, 0.45f) - darken(g, 0.55f)) * t0);
                        int b0 = Math.round(darken(b, 0.55f) + (brighten(b, 0.45f) - darken(b, 0.55f)) * t0);
                        int r1 = Math.round(darken(r, 0.55f) + (brighten(r, 0.45f) - darken(r, 0.55f)) * t1);
                        int g1 = Math.round(darken(g, 0.55f) + (brighten(g, 0.45f) - darken(g, 0.55f)) * t1);
                        int b1 = Math.round(darken(b, 0.55f) + (brighten(b, 0.45f) - darken(b, 0.55f)) * t1);
                        drawTaperedTubeSegment(buf, m, pts[s], pts[s + 1], 6, r0, g0, b0, r1, g1, b1, aMain);
                    }
                }
                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);
            }
        }
        matrices.pop();
    }

    // ==================== 2. ПЛАЩИ (1=Зимний, 2=Звёздный, 3=Неон, 4=Градиент) ====================
    /**
     * Плащ из гибкой цепочки: ang — угол каждого сегмента от спины (градусы), roll — крен от бокового
     * движения, sway — боковое отставание низа на поворотах, billow — выгиб от встречного воздуха.
     */
    private static void renderCape(MatrixStack matrices, Body body, int style, float grow, float[] ang,
                                   float roll, float sway, float billow, float timeSec) {
        int col = SnowlessClient.CONFIG.getCapeColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        matrices.push();
        // Петля плаща — на задней грани корпуса у шеи (поверх нагрудника, если он надет)
        anchorBodyTop(matrices, body);
        matrices.translate(0.0f, 0.0f, BACK_Z + (body.chest() ? ARMOR_LIFT : 0.0f));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(roll));

        // Появление: плащ разворачивается от петли вниз и раскрывается в ширину
        float unroll = grow < 0.999f ? Math.max(0.02f, easeOutCubic(grow)) : 1.0f;
        float wide = grow < 0.999f ? 0.30f + 0.70f * easeOutBack(Math.min(1.0f, grow * 1.3f)) : 1.0f;

        int n = ang.length;
        float segLen = CAPE_LEN / n * unroll;
        float halfW = 0.27f * wide;
        float thick = CAPE_THICK;

        // Узлы цепочки: позиция, нормаль наружу от спины, смещение волны ткани и бокового качания
        float[] ny = new float[n + 1], nz = new float[n + 1], oy = new float[n + 1], oz = new float[n + 1], sx = new float[n + 1];
        float y = 0.0f, z = 0.0f;
        for (int j = 0; j <= n; j++) {
            float a0 = ang[Math.max(0, j - 1)] * MathHelper.RADIANS_PER_DEGREE;
            float a1 = ang[Math.min(n - 1, j)] * MathHelper.RADIANS_PER_DEGREE;
            float a = (a0 + a1) * 0.5f;
            float t = j / (float) n;
            // Мелкая рябь по ткани и выгиб от скорости — только наружу, подкладка не заходит в корпус
            float ripple = (0.5f + 0.5f * MathHelper.sin(timeSec * 4.4f - t * 3.2f)) * 0.018f * t + billow * t;
            ny[j] = y + MathHelper.sin(a) * ripple;
            nz[j] = z + MathHelper.cos(a) * ripple;
            oy[j] = MathHelper.sin(a);
            oz[j] = MathHelper.cos(a);
            sx[j] = sway * t * t;
            if (j < n) {
                float s = ang[j] * MathHelper.RADIANS_PER_DEGREE;
                y -= MathHelper.cos(s) * segLen;
                z += MathHelper.sin(s) * segLen;
            }
        }

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        for (int i = 0; i < n; i++) {
            int j = i + 1;
            float t0 = i / (float) n, t1 = j / (float) n;
            int[] c0 = capeRowColor(style, r, g, b, t0);
            int[] c1 = capeRowColor(style, r, g, b, t1);

            float iy0 = ny[i], iz0 = nz[i], iy1 = ny[j], iz1 = nz[j];
            float oy0 = iy0 + oy[i] * thick, oz0 = iz0 + oz[i] * thick;
            float oy1 = iy1 + oy[j] * thick, oz1 = iz1 + oz[j] * thick;
            float l0 = -halfW + sx[i], r0 = halfW + sx[i], l1 = -halfW + sx[j], r1 = halfW + sx[j];

            // Внешняя (задняя) поверхность
            buf.vertex(m, l0, oy0, oz0).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, r0, oy0, oz0).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, r1, oy1, oz1).color(c1[0], c1[1], c1[2], c1[3]);
            buf.vertex(m, l0, oy0, oz0).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, r1, oy1, oz1).color(c1[0], c1[1], c1[2], c1[3]);
            buf.vertex(m, l1, oy1, oz1).color(c1[0], c1[1], c1[2], c1[3]);

            // Внутренняя тёмная подкладка
            int ir0 = darken(c0[0], 0.45f), ig0 = darken(c0[1], 0.45f), ib0 = darken(c0[2], 0.45f);
            int ir1 = darken(c1[0], 0.45f), ig1 = darken(c1[1], 0.45f), ib1 = darken(c1[2], 0.45f);
            buf.vertex(m, l0, iy0, iz0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, r1, iy1, iz1).color(ir1, ig1, ib1, c1[3]);
            buf.vertex(m, r0, iy0, iz0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, l0, iy0, iz0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, l1, iy1, iz1).color(ir1, ig1, ib1, c1[3]);
            buf.vertex(m, r1, iy1, iz1).color(ir1, ig1, ib1, c1[3]);

            // Боковые канты
            int br = (style == 3) ? brighten(r, 0.55f) : brighten(c0[0], 0.25f);
            int bg = (style == 3) ? brighten(g, 0.55f) : brighten(c0[1], 0.25f);
            int bb = (style == 3) ? brighten(b, 0.55f) : brighten(c0[2], 0.25f);
            quad(buf, m, l0, iy0, iz0, l0, oy0, oz0, l1, oy1, oz1, l1, iy1, iz1, br, bg, bb, 245);
            quad(buf, m, r0, oy0, oz0, r0, iy0, iz0, r1, iy1, iz1, r1, oy1, oz1, br, bg, bb, 245);

            // Неон: светлая рамка по краям повторяет изгиб ткани
            if (style == 3) {
                float fw = 0.024f, lift = thick + 0.008f;
                float fy0 = iy0 + oy[i] * lift, fz0 = iz0 + oz[i] * lift, fy1 = iy1 + oy[j] * lift, fz1 = iz1 + oz[j] * lift;
                quad(buf, m, l0, fy0, fz0, l0 + fw, fy0, fz0, l1 + fw, fy1, fz1, l1, fy1, fz1, r, g, b, 245);
                quad(buf, m, r0 - fw, fy0, fz0, r0, fy0, fz0, r1, fy1, fz1, r1 - fw, fy1, fz1, r, g, b, 245);
                if (j == n) {
                    float uy = -oz[j] * fw, uz = oy[j] * fw;
                    quad(buf, m, l1, fy1 - uy, fz1 - uz, r1, fy1 - uy, fz1 - uz, r1, fy1, fz1, l1, fy1, fz1, r, g, b, 245);
                }
            }
        }

        // Эмблема-ромб в центре ткани: лежит на поверхности и гнётся вместе с ней
        float em = 0.42f * n;
        int ei = Math.min(n - 1, (int) em);
        float ef = em - ei;
        float cy = MathHelper.lerp(ef, ny[ei], ny[ei + 1]), cz = MathHelper.lerp(ef, nz[ei], nz[ei + 1]);
        float ey = MathHelper.lerp(ef, oy[ei], oy[ei + 1]), ez = MathHelper.lerp(ef, oz[ei], oz[ei + 1]);
        float cx = MathHelper.lerp(ef, sx[ei], sx[ei + 1]);
        // «Вверх по ткани» — перпендикуляр к нормали в плоскости YZ
        float uy = ez, uz = -ey;
        float lift0 = thick + 0.010f, lift1 = thick + 0.013f;
        float by0 = cy + ey * lift0, bz0 = cz + ez * lift0, by1 = cy + ey * lift1, bz1 = cz + ez * lift1;
        float hs = MathHelper.clamp(unroll, 0.0f, 1.0f);
        quad(buf, m, cx, by0 + uy * 0.13f * hs, bz0 + uz * 0.13f * hs, cx + 0.10f * wide, by0, bz0,
                cx, by0 - uy * 0.13f * hs, bz0 - uz * 0.13f * hs, cx - 0.10f * wide, by0, bz0, 255, 255, 255, 230);
        quad(buf, m, cx, by1 + uy * 0.07f * hs, bz1 + uz * 0.07f * hs, cx + 0.055f * wide, by1, bz1,
                cx, by1 - uy * 0.07f * hs, bz1 - uz * 0.07f * hs, cx - 0.055f * wide, by1, bz1, r, g, b, 245);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        matrices.pop();
    }

    private static int[] capeRowColor(int style, int r, int g, int b, float t) {
        if (style == 1) { // Зимний: глубокий верх -> морозно-белый низ
            return new int[]{
                    Math.round(r * 0.55f + (235 - r * 0.55f) * t * 0.8f),
                    Math.round(g * 0.65f + (246 - g * 0.65f) * t * 0.8f),
                    Math.round(b * 0.80f + (255 - b * 0.80f) * t * 0.8f),
                    245
            };
        } else if (style == 2) { // Звёздный: тёмный космос с лёгким сиянием книзу
            return new int[]{
                    Math.round(14 + r * 0.45f * t),
                    Math.round(16 + g * 0.45f * t),
                    Math.round(28 + b * 0.55f * t),
                    245
            };
        } else if (style == 3) { // Неон: матовый обсидиан с цветным низом
            return new int[]{
                    Math.round(16 + r * 0.18f * t),
                    Math.round(18 + g * 0.18f * t),
                    Math.round(24 + b * 0.18f * t),
                    245
            };
        }
        // Градиент
        return new int[]{
                Math.round(brighten(r, 0.35f) * (1f - t) + darken(r, 0.35f) * t),
                Math.round(brighten(g, 0.35f) * (1f - t) + darken(g, 0.35f) * t),
                Math.round(brighten(b, 0.35f) * (1f - t) + darken(b, 0.35f) * t),
                Math.round(245 - t * 65)
        };
    }

    // ==================== 3. КРЫЛЬЯ (1=Ангел, 2=Демон, 3=Кристалл, 4=Феникс) ====================
    /** capeLift — насколько плащ отходит от спины у лопаток (меньше нуля — плаща нет). */
    private static void renderWings(MatrixStack matrices, Body body, int style, float capeLift, float timeSec, float grow) {
        int col = SnowlessClient.CONFIG.getWingsColor();
        float scale = SnowlessClient.CONFIG.getWingsScale();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        // Рост из лопаток: крыло появляется сложенным вдоль спины и раскрывается с лёгким перехлёстом
        float unfold = easeOutBack(MathHelper.clamp((grow - 0.12f) / 0.88f, 0.0f, 1.0f));
        float emerge = easeOutCubic(Math.min(1.0f, grow * 1.7f));
        float flapDeg = (float) Math.sin(wingPhase) * wingAmp * MathHelper.clamp(unfold, 0.0f, 1.0f);
        float openDeg = MathHelper.lerp(unfold, -86.0f, -26.0f - wingSpread * 8.0f);
        float foldDroop = 38.0f * (1.0f - unfold);

        // Крылья растут из лопаток; с плащом — сидят поверх него с учётом его текущего отклонения
        float back = BACK_Z + (body.chest() ? ARMOR_LIFT : 0.0f) + (capeLift >= 0.0f ? capeLift : 0.01f);
        // Инерция: на поворотах крылья отстают от корпуса, в падении задираются, в прыжке прижимаются
        float lag = WING_LAG.x * MathHelper.clamp(unfold, 0.0f, 1.0f);
        float liftDeg = WING_LIFT.x * MathHelper.clamp(unfold, 0.0f, 1.0f);

        matrices.push();
        anchorBodyTop(matrices, body);
        matrices.translate(0.0f, -0.17f, back);
        matrices.scale(scale, scale, scale);

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();

        for (int side : new int[]{-1, 1}) {
            matrices.push();
            matrices.translate(side * 0.16f * emerge, 0.0f, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (openDeg - flapDeg) + lag));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (flapDeg * 0.16f - foldDroop + liftDeg)));
            if (emerge < 0.999f) {
                float es = Math.max(0.001f, emerge);
                matrices.scale(es, es, es);
            }

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 1) drawAngelWing(buf, m, side, r, g, b);
            else if (style == 2) drawDemonWing(buf, m, side, r, g, b);
            else if (style == 3) drawCrystalWing(buf, m, side, r, g, b, timeSec);
            else drawPhoenixWing(buf, m, side, r, g, b, timeSec);

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            // Светящийся слой: искры у кристальных крыльев, поднимающиеся угольки у Феникса
            if (style == 3 || style == 4) {
                RenderSystem.depthMask(false);
                RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
                BufferBuilder glow = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                drawWingSparks(glow, m, side, style, r, g, b, timeSec);
                BuiltBuffer glowBuilt = glow.endNullable();
                if (glowBuilt != null) BufferRenderer.drawWithGlobalProgram(glowBuilt);
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(true);
            }
            matrices.pop();
        }
        if (grow < 0.999f) drawAppearBurst(matrices, r, g, b, grow, 0.95f);
        matrices.pop();
    }

    /** Искры, разлетающиеся от спины в момент появления аксессуара. */
    private static void drawAppearBurst(MatrixStack matrices, int r, int g, int b, float grow, float radius) {
        float fade = 1.0f - grow;
        if (fade <= 0.01f) return;
        Matrix4f m = matrices.peek().getPositionMatrix();
        RenderSystem.depthMask(false);
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        int hiR = brighten(r, 0.6f), hiG = brighten(g, 0.6f), hiB = brighten(b, 0.6f);
        float spread = easeOutCubic(grow) * radius;
        for (int i = 0; i < 12; i++) {
            float a = (float) (i * Math.PI * 2.0 / 12.0) + i * 0.37f;
            float rr = spread * (0.55f + 0.45f * ((i * 7) % 5) / 4.0f);
            float sz = 0.035f * fade + 0.008f;
            drawOctahedron(buf, m, (float) Math.cos(a) * rr, (float) Math.sin(a) * rr * 0.8f, 0.06f,
                    sz, sz * 1.5f, hiR, hiG, hiB, Math.round(230 * fade));
        }
        drawOctahedron(buf, m, 0.0f, 0.0f, 0.05f, 0.09f * fade + 0.01f, 0.12f * fade + 0.01f, 255, 255, 255, Math.round(160 * fade));
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
    }

    private static void drawWingSparks(BufferBuilder buf, Matrix4f m, int side, int style,
                                       int r, int g, int b, float timeSec) {
        int hiR = brighten(r, 0.6f), hiG = brighten(g, 0.6f), hiB = brighten(b, 0.6f);
        for (int i = 0; i < 6; i++) {
            float u = i / 5.0f;
            float x = 0.22f + u * 0.92f;
            if (style == 4) {
                float t = (timeSec * 0.45f + i * 0.37f) % 1.0f;
                float y = 0.42f - u * 0.55f + t * 0.40f;
                x += (float) Math.sin(timeSec * 2.0f + i) * 0.04f;
                float size = 0.022f * (1.0f - t * 0.5f);
                drawOctahedron(buf, m, side * x, y, 0.12f, size, size * 1.4f, 255, 200, 90, Math.round(220 * (1.0f - t)));
            } else {
                float tw = 0.5f + 0.5f * (float) Math.sin(timeSec * 4.0f + i * 1.7f);
                float y = 0.30f - u * 0.62f;
                drawOctahedron(buf, m, side * x, y, 0.08f, 0.016f + 0.006f * tw, 0.026f, hiR, hiG, hiB, Math.round(230 * tw));
            }
        }
    }

    // Стиль 1: Объёмные двухслойные ангельские крылья
    private static void drawAngelWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b) {
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        int shR = darken(r, 0.65f), shG = darken(g, 0.65f), shB = darken(b, 0.65f);

        float[][] spine = {
                {0.00f,  0.02f, 0.00f},
                {0.24f,  0.34f, 0.04f},
                {0.58f,  0.48f, 0.09f},
                {0.92f,  0.38f, 0.15f},
                {1.15f,  0.14f, 0.21f}
        };

        // 1. Нижний веер из 8 длинных маховых перьев (с лёгким объёмом по Z)
        int primaries = SnowlessClient.CONFIG.visualQuality == 0 ? 6 : 8;
        for (int i = 0; i < primaries; i++) {
            float t = (float) i / (primaries - 1);
            float[] root = samplePolyline(spine, t);
            float len = 0.50f + (float) Math.sin(t * Math.PI * 0.92f) * 0.48f;
            float tipX = root[0] + 0.14f + t * 0.26f;
            float tipY = root[1] - len;
            float tipZ = root[2] + 0.07f + t * 0.04f;
            draw3DFeather(buf, m, side, root[0], root[1], root[2], tipX, tipY, tipZ,
                    0.088f - t * 0.015f, 0.022f, r, g, b, shR, shG, shB, 238);
        }

        // 2. Верхний слой коротких светлых покровных перьев (перекрывают стыки)
        int coverts = primaries - 2;
        for (int i = 0; i < coverts; i++) {
            float t = (float) i / Math.max(1, coverts - 1) * 0.82f;
            float[] root = samplePolyline(spine, t);
            float len = 0.30f + (float) Math.sin(t * Math.PI) * 0.20f;
            float tipX = root[0] + 0.10f + t * 0.15f;
            float tipY = root[1] - len;
            float tipZ = root[2] + 0.055f;
            draw3DFeather(buf, m, side, root[0], root[1] + 0.02f, root[2] + 0.015f, tipX, tipY, tipZ,
                    0.075f, 0.020f, hiR, hiG, hiB, r, g, b, 245);
        }

        // 3. Объемная верхняя дуга-плечо крыла
        for (int i = 0; i < spine.length - 1; i++) {
            float[] a = spine[i], c = spine[i + 1];
            draw3DRib(buf, m, side, a, c, 0.032f, 0.028f, hiR, hiG, hiB, r, g, b, 250);
        }
    }

    // Стиль 2: Скульптурные крылья демона (3D-кости + тёмная перепонка)
    private static void drawDemonWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b) {
        int boneR = darken(r, 0.38f), boneG = darken(g, 0.38f), boneB = darken(b, 0.38f);
        int boneHiR = brighten(r, 0.25f), boneHiG = brighten(g, 0.25f), boneHiB = brighten(b, 0.25f);
        int memR = r, memG = g, memB = b;

        float[] shoulder = {0.00f,  0.00f, 0.00f};
        float[] elbow    = {0.38f,  0.48f, 0.07f};
        float[] clawTip  = {0.42f,  0.66f, 0.09f};
        float[] finger1  = {1.16f,  0.58f, 0.22f};
        float[] finger2  = {1.02f,  0.02f, 0.19f};
        float[] finger3  = {0.66f, -0.34f, 0.13f};
        float[] finger4  = {0.26f, -0.44f, 0.06f};

        // 3D-каркас из костей + верхний шип-коготь
        draw3DRib(buf, m, side, shoulder, elbow, 0.036f, 0.030f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, elbow, clawTip, 0.028f, 0.024f, 240, 240, 245, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, elbow, finger1, 0.030f, 0.024f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, elbow, finger2, 0.022f, 0.018f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, shoulder, finger3, 0.020f, 0.016f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);
        draw3DRib(buf, m, side, shoulder, finger4, 0.018f, 0.014f, boneHiR, boneHiG, boneHiB, boneR, boneG, boneB, 250);

        // Натянутые полупрозрачные перепонки между пальцами с вырезанными арками снизу
        drawMembraneArc(buf, m, side, elbow, finger1, finger2, memR, memG, memB, 175);
        drawMembraneArc(buf, m, side, elbow, finger2, finger3, memR, memG, memB, 175);
        drawMembraneArc(buf, m, side, shoulder, elbow, finger3, darken(memR, 0.8f), darken(memG, 0.8f), darken(memB, 0.8f), 185);
        drawMembraneArc(buf, m, side, shoulder, finger3, finger4, memR, memG, memB, 175);
    }

    // Стиль 3: Парящие 3D-кристальные крылья (веер из 6 гранёных лезвий)
    private static void drawCrystalWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, float timeSec) {
        int hiR = brighten(r, 0.60f), hiG = brighten(g, 0.60f), hiB = brighten(b, 0.60f);
        int shR = darken(r, 0.55f), shG = darken(g, 0.55f), shB = darken(b, 0.55f);

        float[][] blades = {
                {0.18f,  0.30f,  38f, 0.82f, 0.085f},
                {0.23f,  0.16f,  20f, 0.96f, 0.092f},
                {0.24f,  0.02f,   2f, 0.86f, 0.084f},
                {0.20f, -0.10f, -18f, 0.72f, 0.076f},
                {0.16f, -0.22f, -38f, 0.58f, 0.068f},
                {0.12f, -0.32f, -56f, 0.44f, 0.058f}
        };

        for (int i = 0; i < blades.length; i++) {
            float bob = (float) Math.sin(timeSec * 3.2f + i * 0.7f) * 0.025f;
            float bx = blades[i][0];
            float by = blades[i][1] + bob;
            float ang = (float) Math.toRadians(blades[i][2]);
            float len = blades[i][3];
            float w = blades[i][4];

            float dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            float tx = bx + dx * len;
            float ty = by + dy * len;
            draw3DFeather(buf, m, side, bx, by, 0.02f, tx, ty, 0.06f + i * 0.008f,
                    w, 0.036f, hiR, hiG, hiB, shR, shG, shB, 232);
        }
    }

    // Стиль 4: Огненные крылья Феникса (цвет основы -> яркое золото/огонь на концах)
    private static void drawPhoenixWing(BufferBuilder buf, Matrix4f m, int side, int r, int g, int b, float timeSec) {
        int flameR = 255, flameG = 195, flameB = 72;
        int hotR = 255, hotG = 248, hotB = 200;

        float[][] spine = {
                {0.00f,  0.04f, 0.00f},
                {0.28f,  0.38f, 0.05f},
                {0.66f,  0.54f, 0.11f},
                {1.02f,  0.42f, 0.17f},
                {1.26f,  0.16f, 0.24f}
        };

        int count = 8;
        for (int i = 0; i < count; i++) {
            float t = (float) i / (count - 1);
            float[] root = samplePolyline(spine, t);
            float wag = (float) Math.sin(timeSec * 5.5f - t * 3.0f) * 0.045f;
            float len = 0.56f + (float) Math.sin(t * Math.PI * 0.9f) * 0.50f;
            float tipX = root[0] + 0.18f + t * 0.28f;
            float tipY = root[1] - len + wag;
            float tipZ = root[2] + 0.09f;

            // Внешнее огненное перо
            draw3DFeather(buf, m, side, root[0], root[1], root[2], tipX, tipY, tipZ,
                    0.095f - t * 0.015f, 0.024f, r, g, b, flameR, flameG, flameB, 235);
            // Светящееся золотое ядро пера
            draw3DFeather(buf, m, side, root[0], root[1], root[2] + 0.01f,
                    (root[0] + tipX) * 0.5f + (tipX - root[0]) * 0.2f,
                    (root[1] + tipY) * 0.5f + (tipY - root[1]) * 0.2f,
                    tipZ + 0.01f, 0.048f, 0.016f, hotR, hotG, hotB, flameR, flameG, flameB, 245);
        }
        for (int i = 0; i < spine.length - 1; i++) {
            draw3DRib(buf, m, side, spine[i], spine[i + 1], 0.030f, 0.025f, hotR, hotG, hotB, r, g, b, 250);
        }
    }

    // ==================== 4–5. 3D-ПРЕДМЕТЫ В РУКЕ (МЕЧИ, ЯБЛОКИ) ====================
    // Старые модели удалены. Сюда встанут новые: hasHeldModel решает, заменять ли ванильный предмет
    // в первом лице, renderHeldModel рисует модель в системе руки (side: 1 — правая, -1 — левая).

    /** Есть ли своя 3D-модель для предмета в руке. Пока моделей нет — всегда false. */
    public static boolean hasHeldModel(ItemStack item) {
        return false;
    }

    /** Отрисовка своей модели предмета в первом лице. Пока пусто — место под новые модели. */
    public static void renderHeldModel(MatrixStack matrices, ItemStack item, int side) {
    }

    // ==================== 6. КАГУНЕ: живые щупальца из спины с физикой цепочки ====================
    private static final int KAG_PTS = 14;
    // Точки цепочек хранятся относительно ног игрока по осям мира: инерция настоящая, точность float не теряется
    private static float[][][] kagPos = new float[0][][];
    private static float[][][] kagVel = new float[0][][];
    private static int kagSimStyle = -1;
    private static double kagLastX, kagLastY, kagLastZ;
    private static float kagBodyVX, kagBodyVY, kagBodyVZ;
    private static boolean kagHasLast = false;

    /**
     * Форма щупалец в системе корпуса (начало — шея, +Y вверх, +Z назад от спины):
     * {корень xyz, контрольная 1 xyz, контрольная 2 xyz, кончик xyz, фаза, толщина}.
     */
    private static float[][] kaguneSpec(int style) {
        return switch (style) {
            case 2 -> new float[][]{ // Двойные: два мощных хвоста загибаются над плечами
                    { 0.06f, -0.52f, 0.13f,   0.30f, -0.72f, 0.65f,   0.66f,  0.25f, 1.00f,   0.48f,  1.05f, 0.45f, 0.0f, 0.105f},
                    {-0.06f, -0.52f, 0.13f,  -0.30f, -0.72f, 0.65f,  -0.66f,  0.25f, 1.00f,  -0.48f,  1.05f, 0.45f, 2.3f, 0.105f}
            };
            case 3 -> new float[][]{ // Осколки: четыре кристаллических луча веером
                    { 0.08f, -0.28f, 0.13f,   0.40f, -0.10f, 0.35f,   0.85f,  0.22f, 0.50f,   1.30f,  0.48f, 0.50f, 0.0f, 0.060f},
                    {-0.08f, -0.28f, 0.13f,  -0.40f, -0.10f, 0.35f,  -0.85f,  0.22f, 0.50f,  -1.30f,  0.48f, 0.50f, 1.6f, 0.060f},
                    { 0.07f, -0.46f, 0.13f,   0.35f, -0.52f, 0.40f,   0.75f, -0.52f, 0.62f,   1.15f, -0.38f, 0.72f, 3.1f, 0.055f},
                    {-0.07f, -0.46f, 0.13f,  -0.35f, -0.52f, 0.40f,  -0.75f, -0.52f, 0.62f,  -1.15f, -0.38f, 0.72f, 4.4f, 0.055f}
            };
            case 4 -> new float[][]{ // Хвост: один тяжёлый позвоночный хвост с лезвием
                    { 0.00f, -0.66f, 0.12f,   0.00f, -1.05f, 0.70f,   0.28f, -0.55f, 1.45f,   0.10f,  0.35f, 1.75f, 0.0f, 0.130f}
            };
            default -> new float[][]{ // Щупальца: четыре гибких отростка из поясницы
                    { 0.07f, -0.46f, 0.13f,   0.30f, -0.40f, 0.50f,   0.80f,  0.05f, 0.80f,   1.05f,  0.70f, 0.55f, 0.0f, 0.078f},
                    {-0.07f, -0.46f, 0.13f,  -0.30f, -0.40f, 0.50f,  -0.80f,  0.05f, 0.80f,  -1.05f,  0.70f, 0.55f, 1.7f, 0.078f},
                    { 0.05f, -0.56f, 0.13f,   0.22f, -0.75f, 0.55f,   0.75f, -0.70f, 0.95f,   1.15f, -0.30f, 0.85f, 3.1f, 0.066f},
                    {-0.05f, -0.56f, 0.13f,  -0.22f, -0.75f, 0.55f,  -0.75f, -0.70f, 0.95f,  -1.15f, -0.30f, 0.85f, 4.4f, 0.066f}
            };
        };
    }

    /** Поза покоя: «дыхание», бегущая волна; при росте щупальце выстреливает из корня с пружинкой. */
    private static void kaguneRestPose(float[] tn, int style, float timeSec, float grow, float[][] out) {
        float ph = tn[12];
        float sway = style == 4 ? 2.6f : 1.0f;
        float[] root = {tn[0], tn[1], tn[2]};
        float[] c1 = {tn[3] + (float) Math.sin(timeSec * 0.8f + ph) * 0.03f, tn[4], tn[5]};
        float[] c2 = {
                tn[6] + (float) Math.sin(timeSec * 1.2f + ph) * 0.10f * sway,
                tn[7] + (float) Math.cos(timeSec * 0.9f + ph) * 0.08f,
                tn[8] + (float) Math.sin(timeSec * 0.7f + ph) * 0.06f};
        float[] tip = {
                tn[9] + (float) Math.sin(timeSec * 0.95f + ph * 1.3f) * 0.16f * sway,
                tn[10] + (float) Math.sin(timeSec * 1.35f + ph) * 0.14f,
                tn[11] + (float) Math.cos(timeSec * 0.8f + ph) * 0.10f};
        float g = Math.max(0.0f, easeOutBack(grow));
        for (int i = 0; i < KAG_PTS; i++) {
            float t = i / (float) (KAG_PTS - 1);
            float[] p = cubicBezier(root, c1, c2, tip, t);
            float wave = (float) Math.sin(timeSec * 3.1f - t * 5.0f + ph) * 0.045f * t;
            out[i][0] = root[0] + (p[0] + wave - root[0]) * g;
            out[i][1] = root[1] + (p[1] + wave * 0.6f - root[1]) * g;
            out[i][2] = root[2] + (p[2] - root[2]) * g;
        }
    }

    private static void renderKaguneWorld(MatrixStack matrices, ClientPlayerEntity player, Body body, int style,
                                          float grow, float dt, float timeSec, float tickDelta) {
        float[][] spec = kaguneSpec(style);
        int n = spec.length;

        // Система корпуса (поворот, присяд, масштаб) → смещение от ног по осям мира
        MatrixStack local = new MatrixStack();
        anchorBodyTop(local, new Body(0.0, 0.0, 0.0, body.bodyYaw(), body.headYaw(), body.headPitch(),
                body.sneak(), body.scale(), body.helmet(), body.chest()));
        Matrix4f bodyM = local.peek().getPositionMatrix();
        Matrix4f bodyInv = new Matrix4f(bodyM).invert();

        double wx = MathHelper.lerp(tickDelta, player.prevX, player.getX());
        double wy = MathHelper.lerp(tickDelta, player.prevY, player.getY());
        double wz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ());
        boolean reset = !kagHasLast || kagSimStyle != style || kagPos.length != n;
        if (!reset) {
            // Игрок сдвинулся — точки остаются на месте в мире, поэтому щупальца тянутся следом
            float sx = (float) (wx - kagLastX), sy = (float) (wy - kagLastY), sz = (float) (wz - kagLastZ);
            if (sx * sx + sy * sy + sz * sz > 16.0f) {
                reset = true;
            } else {
                for (int k = 0; k < n; k++) {
                    for (int i = 0; i < KAG_PTS; i++) {
                        kagPos[k][i][0] -= sx; kagPos[k][i][1] -= sy; kagPos[k][i][2] -= sz;
                    }
                }
                // Скорость корпуса (сглаженная): внутреннее трение считается относительно неё,
                // а встречный воздух — относительно мира, поэтому на бегу кончики плавно тянутся назад
                float inv = 1.0f / Math.max(0.004f, dt);
                float k = 1.0f - (float) Math.exp(-12.0f * dt);
                kagBodyVX += (sx * inv - kagBodyVX) * k;
                kagBodyVY += (sy * inv - kagBodyVY) * k;
                kagBodyVZ += (sz * inv - kagBodyVZ) * k;
            }
        }
        kagLastX = wx; kagLastY = wy; kagLastZ = wz;
        kagHasLast = true;

        float[][][] targets = new float[n][KAG_PTS][3];
        float[][] rest = new float[KAG_PTS][3];
        Vector3f v = new Vector3f();
        for (int k = 0; k < n; k++) {
            kaguneRestPose(spec[k], style, timeSec, grow, rest);
            for (int i = 0; i < KAG_PTS; i++) {
                v.set(rest[i][0], rest[i][1], rest[i][2]);
                bodyM.transformPosition(v);
                targets[k][i][0] = v.x; targets[k][i][1] = v.y; targets[k][i][2] = v.z;
            }
        }

        if (reset) {
            kagPos = new float[n][KAG_PTS][3];
            kagVel = new float[n][KAG_PTS][3];
            for (int k = 0; k < n; k++) {
                for (int i = 0; i < KAG_PTS; i++) System.arraycopy(targets[k][i], 0, kagPos[k][i], 0, 3);
            }
            kagBodyVX = kagBodyVY = kagBodyVZ = 0.0f;
            kagSimStyle = style;
        } else {
            float floor = player.isOnGround() ? 0.05f : -3.0f;
            simulateKagune(targets, bodyInv, bodyM, style, dt, floor);
        }

        matrices.push();
        matrices.translate(body.x(), body.y(), body.z());
        drawKagune(matrices, kagPos, spec, style, grow, timeSec);
        matrices.pop();
    }

    /**
     * Параметры физики по стилю: {жёсткость у корня, жёсткость на кончике, демпфирование ζ,
     * притяжение к позе у корня, на кончике, гравитация, сопротивление воздуха}.
     */
    private static float[] kaguneParams(int style) {
        return switch (style) {
            case 2 -> new float[]{1100f, 110f, 0.50f, 0.60f, 0.20f, 2.6f, 0.9f};   // Двойные: мощные и упругие
            case 3 -> new float[]{1700f, 340f, 0.68f, 0.72f, 0.38f, 0.8f, 0.5f};   // Осколки: жёсткие кристаллы
            case 4 -> new float[]{820f, 48f, 0.38f, 0.50f, 0.09f, 4.2f, 1.3f};     // Хвост: тяжёлый, хлёсткий
            default -> new float[]{900f, 72f, 0.45f, 0.58f, 0.13f, 2.0f, 1.1f};   // Щупальца: гибкие, живые
        };
    }

    /**
     * Цепочка на силах с ограничением длины звеньев. Каждая точка тянется к «форме» — позе, приложенной
     * к уже посчитанному соседу ближе к корню, — поэтому изгиб от поворота корпуса бежит волной к кончику,
     * как у хлыста. Слабое притяжение к абсолютной позе не даёт форме «уплыть». Точки не заходят
     * внутрь корпуса и под ноги.
     */
    private static void simulateKagune(float[][][] targets, Matrix4f bodyInv, Matrix4f bodyM, int style,
                                       float dt, float floor) {
        float[] pr = kaguneParams(style);
        float kRoot = pr[0], kTip = pr[1], zeta = pr[2], absRoot = pr[3], absTip = pr[4], grav = pr[5], air = pr[6];
        int steps = Math.max(1, Math.min(9, (int) Math.ceil(dt * 180.0f)));
        float h = dt / steps;
        float[] bodyV = {kagBodyVX, kagBodyVY, kagBodyVZ};
        float[][] next = new float[KAG_PTS][3];
        float[] restLen = new float[KAG_PTS];
        Vector3f tmp = new Vector3f();

        for (int k = 0; k < targets.length; k++) {
            float[][] tg = targets[k];
            for (int i = 1; i < KAG_PTS; i++) {
                float rx = tg[i][0] - tg[i - 1][0], ry = tg[i][1] - tg[i - 1][1], rz = tg[i][2] - tg[i - 1][2];
                restLen[i] = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
            }
            float[][] p = kagPos[k], vel = kagVel[k];
            for (int s = 0; s < steps; s++) {
                System.arraycopy(tg[0], 0, p[0], 0, 3);
                System.arraycopy(bodyV, 0, vel[0], 0, 3);
                System.arraycopy(tg[0], 0, next[0], 0, 3);

                for (int i = 1; i < KAG_PTS; i++) {
                    float t = i / (float) (KAG_PTS - 1);
                    float kk = MathHelper.lerp((float) Math.pow(t, 0.8), kRoot, kTip);
                    float w = (float) Math.sqrt(kk);
                    float c = 2.0f * zeta * w;
                    float absW = MathHelper.lerp(t, absRoot, absTip);
                    for (int a = 0; a < 3; a++) {
                        float shape = p[i - 1][a] + (tg[i][a] - tg[i - 1][a]);
                        float goal = shape + (tg[i][a] - shape) * absW;
                        float acc = kk * (goal - p[i][a]) - c * (vel[i][a] - bodyV[a]) - air * vel[i][a];
                        if (a == 1) acc -= grav;
                        vel[i][a] += acc * h;
                        next[i][a] = p[i][a] + vel[i][a] * h;
                    }
                }

                // Длина звеньев как у позы: щупальце гнётся, но не растягивается
                for (int i = 1; i < KAG_PTS; i++) {
                    float dx = next[i][0] - next[i - 1][0], dy = next[i][1] - next[i - 1][1], dz = next[i][2] - next[i - 1][2];
                    float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (len < 1e-5f) continue;
                    float f = restLen[i] / len;
                    next[i][0] = next[i - 1][0] + dx * f;
                    next[i][1] = next[i - 1][1] + dy * f;
                    next[i][2] = next[i - 1][2] + dz * f;
                }

                // Столкновения: корпус и ноги (в системе тела — коробка перед спиной) и земля под ногами
                for (int i = 2; i < KAG_PTS; i++) {
                    tmp.set(next[i][0], next[i][1], next[i][2]);
                    bodyInv.transformPosition(tmp);
                    if (tmp.z < 0.15f && tmp.z > -0.20f && Math.abs(tmp.x) < 0.33f && tmp.y < 0.10f && tmp.y > -1.45f) {
                        tmp.z = 0.15f;
                        bodyM.transformPosition(tmp);
                        next[i][0] = tmp.x; next[i][1] = tmp.y; next[i][2] = tmp.z;
                    }
                    if (next[i][1] < floor) next[i][1] = floor;
                }

                // Скорость по фактическому сдвигу (поправки ограничений гасятся, а не разгоняют цепочку)
                float invH = 1.0f / h;
                for (int i = 1; i < KAG_PTS; i++) {
                    for (int a = 0; a < 3; a++) {
                        float moved = (next[i][a] - p[i][a]) * invH;
                        vel[i][a] = vel[i][a] + (moved - vel[i][a]) * 0.85f;
                        p[i][a] = next[i][a];
                    }
                }
            }
        }
    }

    private static float kaguneRadius(int style, float thick, float t, float grow) {
        float g = 0.35f + 0.65f * MathHelper.clamp(grow, 0.0f, 1.0f);
        float base = switch (style) {
            case 2 -> (1.0f - 0.80f * t) * (1.0f + 0.16f * (float) Math.abs(Math.sin(t * Math.PI * 10.0)));
            case 3 -> 0.42f * (1.0f - 0.75f * t);
            case 4 -> (1.0f - 0.68f * t) * (1.0f + 0.20f * (float) Math.abs(Math.sin(t * Math.PI * 12.0)));
            default -> (1.0f - 0.86f * (float) Math.pow(t, 0.9)) * (1.0f + 0.25f * (float) Math.exp(-t * 12.0));
        };
        return thick * base * g + 0.006f;
    }

    private static void drawKagune(MatrixStack matrices, float[][][] chains, float[][] spec, int style, float grow, float timeSec) {
        int col = SnowlessClient.CONFIG.getKaguneColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int sides = Math.max(6, SnowlessClient.CONFIG.getQualitySegments(10));
        Matrix4f m = matrices.peek().getPositionMatrix();

        int n = chains.length;
        float[][][] smooth = new float[n][][];
        float[][] radii = new float[n][];
        for (int k = 0; k < n; k++) {
            smooth[k] = smoothChain(chains[k], 3);
            radii[k] = new float[smooth[k].length];
            for (int j = 0; j < smooth[k].length; j++) {
                radii[k][j] = kaguneRadius(style, spec[k][13], j / (float) (smooth[k].length - 1), grow);
            }
        }

        // Основной проход: глянцевые трубки с затенением по нормали
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        for (int k = 0; k < n; k++) {
            float ridgeFreq = style == 2 ? 10.0f : (style == 4 ? 12.0f : 0.0f);
            drawGlossTube(buf, m, smooth[k], radii[k], sides, r, g, b, ridgeFreq, style != 3);
            if (style == 3) drawKaguneShards(buf, m, smooth[k], radii[k], r, g, b, timeSec, k);
            if (style == 4) drawTailBlade(buf, m, smooth[k], radii[k], r, g, b);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);

        // Аддитивное свечение к кончикам и огоньки на остриях
        RenderSystem.depthMask(false);
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BufferBuilder glow = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        float pulse = 0.75f + 0.25f * (float) Math.sin(timeSec * 3.2f);
        for (int k = 0; k < n; k++) {
            float[][] pts = smooth[k];
            int last = pts.length - 1;
            float[] shell = new float[pts.length];
            for (int j = 0; j < pts.length; j++) shell[j] = radii[k][j] * 1.85f;
            int from = Math.round(last * 0.5f);
            drawGlowShell(glow, m, pts, shell, from, sides, hiR, hiG, hiB, Math.round(62 * pulse));
            float[] tipP = pts[last];
            drawOctahedron(glow, m, tipP[0], tipP[1], tipP[2], 0.030f, 0.042f, hiR, hiG, hiB, Math.round(200 * pulse));
        }
        if (grow < 0.999f) {
            // Вспышка в месте прорыва из спины
            float fade = 1.0f - grow;
            for (int k = 0; k < n; k++) {
                float[] root = chains[k][0];
                drawOctahedron(glow, m, root[0], root[1], root[2], 0.10f * fade + 0.02f, 0.13f * fade + 0.02f,
                        255, 255, 255, Math.round(170 * fade));
            }
        }
        BuiltBuffer glowBuilt = glow.endNullable();
        if (glowBuilt != null) BufferRenderer.drawWithGlobalProgram(glowBuilt);
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
    }

    /** Сглаживание Catmull-Rom: из 14 звеньев получается плавная кривая без изломов. */
    private static float[][] smoothChain(float[][] p, int sub) {
        int n = p.length;
        float[][] out = new float[(n - 1) * sub + 1][3];
        for (int i = 0; i < n - 1; i++) {
            float[] p0 = p[Math.max(0, i - 1)], p1 = p[i], p2 = p[i + 1], p3 = p[Math.min(n - 1, i + 2)];
            for (int s = 0; s < sub; s++) {
                float t = s / (float) sub, t2 = t * t, t3 = t2 * t;
                for (int c = 0; c < 3; c++) {
                    out[i * sub + s][c] = 0.5f * (2.0f * p1[c] + (-p0[c] + p2[c]) * t
                            + (2.0f * p0[c] - 5.0f * p1[c] + 4.0f * p2[c] - p3[c]) * t2
                            + (-p0[c] + 3.0f * p1[c] - 3.0f * p2[c] + p3[c]) * t3);
                }
            }
        }
        System.arraycopy(p[n - 1], 0, out[out.length - 1], 0, 3);
        return out;
    }

    /** Кадры вдоль кривой параллельным переносом: кольца не перекручиваются и не рвутся на стыках. */
    private static float[][][] tubeFrames(float[][] pts) {
        int count = pts.length;
        float[][] tan = new float[count][3], nor = new float[count][3], bin = new float[count][3];
        for (int j = 0; j < count; j++) {
            float[] a = pts[Math.max(0, j - 1)], c = pts[Math.min(count - 1, j + 1)];
            float tx = c[0] - a[0], ty = c[1] - a[1], tz = c[2] - a[2];
            float l = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (l < 1e-6f) { tx = 0; ty = 1; tz = 0; l = 1; }
            tan[j][0] = tx / l; tan[j][1] = ty / l; tan[j][2] = tz / l;
        }
        float[] t0 = tan[0];
        float[] ref = Math.abs(t0[1]) < 0.9f ? new float[]{0, 1, 0} : new float[]{1, 0, 0};
        float[] n0 = cross(cross(t0, ref), t0);
        normalize(n0);
        nor[0] = n0;
        for (int j = 1; j < count; j++) {
            float[] prev = nor[j - 1], t = tan[j];
            float d = prev[0] * t[0] + prev[1] * t[1] + prev[2] * t[2];
            float[] nn = {prev[0] - t[0] * d, prev[1] - t[1] * d, prev[2] - t[2] * d};
            if (!normalize(nn)) nn = prev.clone();
            nor[j] = nn;
        }
        for (int j = 0; j < count; j++) bin[j] = cross(tan[j], nor[j]);
        return new float[][][]{tan, nor, bin};
    }

    private static void drawGlossTube(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii, int sides,
                                      int r, int g, int b, float ridgeFreq, boolean pointedTip) {
        int count = pts.length;
        float[][][] fr = tubeFrames(pts);
        float[][] nor = fr[1], bin = fr[2], tan = fr[0];
        // Свет сверху-сзади: мягкий диффуз + узкий блик даёт «глянец»
        float lx = 0.30f, ly = 0.86f, lz = 0.41f;
        int dkR = darken(r, 0.38f), dkG = darken(g, 0.38f), dkB = darken(b, 0.38f);
        int hiR = brighten(r, 0.42f), hiG = brighten(g, 0.42f), hiB = brighten(b, 0.42f);

        float[][][] ring = new float[count][sides][3];
        int[][][] rc = new int[count][sides][3];
        for (int j = 0; j < count; j++) {
            float t = j / (float) (count - 1);
            float ridge = ridgeFreq > 0.0f ? (float) Math.abs(Math.sin(t * Math.PI * ridgeFreq)) : 0.0f;
            float cr = t < 0.6f ? MathHelper.lerp(t / 0.6f, dkR, r) : MathHelper.lerp((t - 0.6f) / 0.4f, r, hiR);
            float cg = t < 0.6f ? MathHelper.lerp(t / 0.6f, dkG, g) : MathHelper.lerp((t - 0.6f) / 0.4f, g, hiG);
            float cb = t < 0.6f ? MathHelper.lerp(t / 0.6f, dkB, b) : MathHelper.lerp((t - 0.6f) / 0.4f, b, hiB);
            cr += (255 - cr) * ridge * 0.22f; cg += (255 - cg) * ridge * 0.22f; cb += (255 - cb) * ridge * 0.22f;
            for (int s = 0; s < sides; s++) {
                double ang = Math.PI * 2.0 * s / sides;
                float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
                float dx = nor[j][0] * cs + bin[j][0] * sn;
                float dy = nor[j][1] * cs + bin[j][1] * sn;
                float dz = nor[j][2] * cs + bin[j][2] * sn;
                ring[j][s][0] = pts[j][0] + dx * radii[j];
                ring[j][s][1] = pts[j][1] + dy * radii[j];
                ring[j][s][2] = pts[j][2] + dz * radii[j];
                float dot = dx * lx + dy * ly + dz * lz;
                float shade = 0.40f + 0.60f * Math.max(0.0f, dot * 0.5f + 0.5f);
                float spec = (float) Math.pow(Math.max(0.0f, dot), 12.0) * 0.55f;
                rc[j][s][0] = Math.min(255, Math.round(cr * shade + 255 * spec));
                rc[j][s][1] = Math.min(255, Math.round(cg * shade + 255 * spec));
                rc[j][s][2] = Math.min(255, Math.round(cb * shade + 255 * spec));
            }
        }
        for (int j = 0; j < count - 1; j++) {
            for (int s = 0; s < sides; s++) {
                int s1 = (s + 1) % sides;
                tri(buf, m, ring[j][s], rc[j][s], ring[j][s1], rc[j][s1], ring[j + 1][s1], rc[j + 1][s1], 250);
                tri(buf, m, ring[j][s], rc[j][s], ring[j + 1][s1], rc[j + 1][s1], ring[j + 1][s], rc[j + 1][s], 250);
            }
        }
        // Острый кончик-конус
        int last = count - 1;
        float len = pointedTip ? radii[last] * 4.0f : radii[last] * 1.2f;
        float[] apex = {pts[last][0] + tan[last][0] * len, pts[last][1] + tan[last][1] * len, pts[last][2] + tan[last][2] * len};
        int[] ac = {brighten(hiR, 0.4f), brighten(hiG, 0.4f), brighten(hiB, 0.4f)};
        for (int s = 0; s < sides; s++) {
            int s1 = (s + 1) % sides;
            tri(buf, m, ring[last][s], rc[last][s], ring[last][s1], rc[last][s1], apex, ac, 250);
        }
    }

    private static void drawGlowShell(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii, int from, int sides,
                                      int r, int g, int b, int alpha) {
        int count = pts.length;
        if (from >= count - 1 || alpha <= 2) return;
        float[][][] fr = tubeFrames(pts);
        float[][] nor = fr[1], bin = fr[2];
        float[][] prev = null;
        int prevA = 0;
        for (int j = from; j < count; j++) {
            float t = (j - from) / (float) Math.max(1, count - 1 - from);
            int a = Math.round(alpha * (float) Math.sin(t * Math.PI * 0.5));
            float[][] cur = new float[sides][3];
            for (int s = 0; s < sides; s++) {
                double ang = Math.PI * 2.0 * s / sides;
                float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
                for (int c = 0; c < 3; c++) cur[s][c] = pts[j][c] + (nor[j][c] * cs + bin[j][c] * sn) * radii[j];
            }
            if (prev != null) {
                for (int s = 0; s < sides; s++) {
                    int s1 = (s + 1) % sides;
                    buf.vertex(m, prev[s][0], prev[s][1], prev[s][2]).color(r, g, b, prevA);
                    buf.vertex(m, prev[s1][0], prev[s1][1], prev[s1][2]).color(r, g, b, prevA);
                    buf.vertex(m, cur[s1][0], cur[s1][1], cur[s1][2]).color(r, g, b, a);
                    buf.vertex(m, prev[s][0], prev[s][1], prev[s][2]).color(r, g, b, prevA);
                    buf.vertex(m, cur[s1][0], cur[s1][1], cur[s1][2]).color(r, g, b, a);
                    buf.vertex(m, cur[s][0], cur[s][1], cur[s][2]).color(r, g, b, a);
                }
            }
            prev = cur;
            prevA = a;
        }
    }

    /** Кристаллы-осколки нанизаны на тонкий стержень и медленно поворачиваются вокруг него. */
    private static void drawKaguneShards(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii,
                                         int r, int g, int b, float timeSec, int seed) {
        float[][][] fr = tubeFrames(pts);
        for (int j = 3; j < pts.length; j += 3) {
            float t = j / (float) (pts.length - 1);
            float len = 0.17f * (1.0f - 0.55f * t) + 0.04f;
            float wide = 0.060f * (1.0f - 0.65f * t) + 0.014f;
            float rot = j * 0.9f + seed * 1.3f + timeSec * 0.4f;
            drawSpindle(buf, m, pts[j], fr[0][j], fr[1][j], fr[2][j], len * 0.45f, len, wide, wide * 0.55f, rot,
                    brighten(r, 0.25f + 0.3f * t), brighten(g, 0.25f + 0.3f * t), brighten(b, 0.25f + 0.3f * t), 245);
        }
    }

    /** Лезвие на конце хвоста — плоский ромб вдоль последнего звена. */
    private static void drawTailBlade(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii, int r, int g, int b) {
        float[][][] fr = tubeFrames(pts);
        int last = pts.length - 1;
        float[] t = fr[0][last];
        // Плоскость лезвия — горизонтальная, насколько позволяет направление хвоста
        float[] up = {0, 1, 0};
        float d = up[0] * t[0] + up[1] * t[1] + up[2] * t[2];
        float[] side = {up[0] - t[0] * d, up[1] - t[1] * d, up[2] - t[2] * d};
        if (!normalize(side)) side = fr[1][last];
        float[] flat = cross(t, side);
        drawSpindle(buf, m, pts[last], t, flat, side, 0.04f, 0.42f, 0.13f, 0.024f, 0.0f,
                brighten(r, 0.45f), brighten(g, 0.45f), brighten(b, 0.45f), 250);
    }

    private static void drawSpindle(BufferBuilder buf, Matrix4f m, float[] c, float[] t, float[] n, float[] bn,
                                    float back, float front, float wN, float wB, float rot,
                                    int r, int g, int b, int a) {
        float cs = (float) Math.cos(rot), sn = (float) Math.sin(rot);
        float[] e1 = {n[0] * cs + bn[0] * sn, n[1] * cs + bn[1] * sn, n[2] * cs + bn[2] * sn};
        float[] e2 = {-n[0] * sn + bn[0] * cs, -n[1] * sn + bn[1] * cs, -n[2] * sn + bn[2] * cs};
        float[][] eq = {
                {c[0] + e1[0] * wN, c[1] + e1[1] * wN, c[2] + e1[2] * wN},
                {c[0] + e2[0] * wB, c[1] + e2[1] * wB, c[2] + e2[2] * wB},
                {c[0] - e1[0] * wN, c[1] - e1[1] * wN, c[2] - e1[2] * wN},
                {c[0] - e2[0] * wB, c[1] - e2[1] * wB, c[2] - e2[2] * wB}
        };
        float[] fa = {c[0] + t[0] * front, c[1] + t[1] * front, c[2] + t[2] * front};
        float[] ba = {c[0] - t[0] * back, c[1] - t[1] * back, c[2] - t[2] * back};
        float[] facet = {1.0f, 0.78f, 0.58f, 0.86f};
        int[] tipC = {brighten(r, 0.55f), brighten(g, 0.55f), brighten(b, 0.55f)};
        for (int i = 0; i < 4; i++) {
            int i1 = (i + 1) & 3;
            int[] fc = {Math.round(r * facet[i]), Math.round(g * facet[i]), Math.round(b * facet[i])};
            int[] bc = {Math.round(r * facet[i] * 0.6f), Math.round(g * facet[i] * 0.6f), Math.round(b * facet[i] * 0.6f)};
            tri(buf, m, eq[i], fc, eq[i1], fc, fa, tipC, a);
            tri(buf, m, eq[i1], bc, eq[i], bc, ba, bc, a);
        }
    }

    private static void tri(BufferBuilder buf, Matrix4f m, float[] a, int[] ca, float[] b, int[] cb, float[] c, int[] cc, int alpha) {
        buf.vertex(m, a[0], a[1], a[2]).color(ca[0], ca[1], ca[2], alpha);
        buf.vertex(m, b[0], b[1], b[2]).color(cb[0], cb[1], cb[2], alpha);
        buf.vertex(m, c[0], c[1], c[2]).color(cc[0], cc[1], cc[2], alpha);
    }

    private static float[] cross(float[] a, float[] b) {
        return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static boolean normalize(float[] v) {
        float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (l < 1e-6f) return false;
        v[0] /= l; v[1] /= l; v[2] /= l;
        return true;
    }

    // ==================== ПРЕВЬЮ ДЛЯ МЕНЮ ====================
    public static final int PREVIEW_WINGS = 0, PREVIEW_HAT = 1, PREVIEW_CAPE = 2, PREVIEW_KAGUNE = 3,
            PREVIEW_SWORD = 4, PREVIEW_APPLE = 5;

    private static Body previewBody(float y, float yaw) {
        return new Body(0.0, y, 0.0, yaw, yaw, 0.0f, false, 1.0f, false, false);
    }

    /**
     * Живое 3D-превью варианта в ячейке меню. Матрица уже переведена в центр ячейки,
     * ось Y смотрит вверх, единичный квадрат [-1..1] заполняет ячейку.
     */
    public static void renderGuiPreview(MatrixStack matrices, int slot, int style, float yawDeg) {
        if (SnowlessClient.CONFIG == null) return;
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        // Слоты мечей и яблок пока пустые — новые модели встанут сюда
        if (slot == PREVIEW_SWORD || slot == PREVIEW_APPLE) return;

        // Своя анимация для превью, чтобы не сбивать физику крыльев, шляп и плаща игрока
        float sPhase = wingPhase, sAmp = wingAmp, sSpread = wingSpread;
        float sLift = WING_LIFT.x, sLag = WING_LAG.x, sHp = HAT_PITCH.x, sHr = HAT_ROLL.x, sHalo = HALO_LAG.x;
        wingPhase = timeSec * 2.4f;
        wingAmp = 9.0f;
        wingSpread = 0.35f;
        WING_LIFT.x = 0.0f;
        WING_LAG.x = 0.0f;
        HAT_PITCH.x = 0.0f;
        HAT_ROLL.x = 0.0f;
        HALO_LAG.x = 0.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            switch (slot) {
                case PREVIEW_WINGS -> {
                    matrices.scale(0.70f, 0.70f, 0.70f);
                    Body b = previewBody(-NECK_Y + 0.17f, 180.0f + yawDeg);
                    drawMannequin(matrices, b, true, true, false);
                    if (style > 0) renderWings(matrices, b, style, -1.0f, timeSec, 1.0f);
                }
                case PREVIEW_HAT -> {
                    matrices.scale(1.30f, 1.30f, 1.30f);
                    Body b = previewBody(-NECK_Y - 0.30f, yawDeg);
                    drawMannequin(matrices, b, true, false, false);
                    if (style > 0) renderHat(matrices, b, style, timeSec, 1.0f);
                }
                case PREVIEW_CAPE -> {
                    matrices.scale(0.82f, 0.82f, 0.82f);
                    Body b = previewBody(0.58f - NECK_Y, 180.0f + yawDeg);
                    drawMannequin(matrices, b, true, true, true);
                    if (style > 0) {
                        // Лёгкое колыхание: волна бежит от плеч к низу, как у настоящей ткани
                        float[] ang = new float[CAPE_SEGS];
                        for (int i = 0; i < CAPE_SEGS; i++) {
                            float t = i / (float) (CAPE_SEGS - 1);
                            ang[i] = Math.max(CAPE_MIN_REL, 8.0f + t * 7.0f
                                    + (float) Math.sin(timeSec * 1.6f - t * 2.2f) * (1.5f + 4.0f * t));
                        }
                        renderCape(matrices, b, style, 1.0f, ang, 0.0f, (float) Math.sin(timeSec * 1.1f) * 0.05f,
                                0.0f, timeSec);
                    }
                }
                case PREVIEW_KAGUNE -> {
                    matrices.scale(0.54f, 0.54f, 0.54f);
                    Body b = previewBody(0.15f - NECK_Y, 180.0f + yawDeg);
                    drawMannequin(matrices, b, true, true, true);
                    if (style > 0) {
                        float[][] spec = kaguneSpec(style);
                        float[][][] chains = new float[spec.length][KAG_PTS][3];
                        for (int k = 0; k < spec.length; k++) kaguneRestPose(spec[k], style, timeSec, 1.0f, chains[k]);
                        matrices.push();
                        anchorBodyTop(matrices, b);
                        drawKagune(matrices, chains, spec, style, 1.0f, timeSec);
                        matrices.pop();
                    }
                }
                default -> { }
            }
        } finally {
            matrices.pop();
            wingPhase = sPhase; wingAmp = sAmp; wingSpread = sSpread;
            WING_LIFT.x = sLift; WING_LAG.x = sLag;
            HAT_PITCH.x = sHp; HAT_ROLL.x = sHr; HALO_LAG.x = sHalo;
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /** Тёмный глянцевый манекен — чтобы было видно, как аксессуар сидит на теле. */
    private static void drawMannequin(MatrixStack matrices, Body body, boolean head, boolean torso, boolean legs) {
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        int cr = 58, cg = 66, cb = 88;
        if (torso || legs) {
            matrices.push();
            anchorBodyTop(matrices, body);
            Matrix4f m = matrices.peek().getPositionMatrix();
            if (torso) {
                drawBox(buf, m, 0.0f, -0.375f, 0.0f, 0.25f, 0.375f, 0.125f, cr, cg, cb, 255);
                drawBox(buf, m, 0.375f, -0.36f, 0.0f, 0.12f, 0.36f, 0.12f, cr - 8, cg - 8, cb - 8, 255);
                drawBox(buf, m, -0.375f, -0.36f, 0.0f, 0.12f, 0.36f, 0.12f, cr - 8, cg - 8, cb - 8, 255);
            }
            if (legs) {
                drawBox(buf, m, 0.125f, -1.125f, 0.0f, 0.124f, 0.375f, 0.124f, cr - 14, cg - 14, cb - 12, 255);
                drawBox(buf, m, -0.125f, -1.125f, 0.0f, 0.124f, 0.375f, 0.124f, cr - 14, cg - 14, cb - 12, 255);
            }
            matrices.pop();
        } else if (head) {
            // Только плечи под головой — для шляп
            matrices.push();
            anchorBodyTop(matrices, body);
            Matrix4f m = matrices.peek().getPositionMatrix();
            drawBox(buf, m, 0.0f, -0.10f, 0.0f, 0.25f, 0.10f, 0.125f, cr - 6, cg - 6, cb - 6, 255);
            matrices.pop();
        }
        if (head) {
            matrices.push();
            anchorHead(matrices, body);
            Matrix4f m = matrices.peek().getPositionMatrix();
            drawBox(buf, m, 0.0f, 0.25f, 0.0f, 0.25f, 0.25f, 0.25f, cr + 6, cg + 6, cb + 8, 255);
            matrices.pop();
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static float easeOutCubic(float t) {
        float c = MathHelper.clamp(t, 0.0f, 1.0f);
        return 1.0f - (1.0f - c) * (1.0f - c) * (1.0f - c);
    }

    private static float easeOutBack(float t) {
        float c = MathHelper.clamp(t, 0.0f, 1.0f) - 1.0f;
        return 1.0f + 2.70158f * c * c * c + 1.70158f * c * c;
    }

    private static float[] cubicBezier(float[] p0, float[] p1, float[] p2, float[] p3, float t) {
        float u = 1.0f - t;
        float b0 = u * u * u, b1 = 3.0f * u * u * t, b2 = 3.0f * u * t * t, b3 = t * t * t;
        return new float[]{
                p0[0] * b0 + p1[0] * b1 + p2[0] * b2 + p3[0] * b3,
                p0[1] * b0 + p1[1] * b1 + p2[1] * b2 + p3[1] * b3,
                p0[2] * b0 + p1[2] * b1 + p2[2] * b2 + p3[2] * b3
        };
    }

    // ==================== 3D-ПРИМИТИВЫ ====================
    private static void draw3DFeather(BufferBuilder buf, Matrix4f m, int side,
                                      float rx, float ry, float rz,
                                      float tx, float ty, float tz,
                                      float halfW, float depth,
                                      int r1, int g1, int b1, int r2, int g2, int b2, int a) {
        float mx = rx + (tx - rx) * 0.36f;
        float my = ry + (ty - ry) * 0.36f;
        float mz = rz + (tz - rz) * 0.36f;
        float dx = tx - rx, dy = ty - ry;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float px = (-dy / len) * halfW;
        float py = (dx / len) * halfW;

        float sx = side * rx, smx = side * mx, stx = side * tx;
        float ux = side * (mx + px), uy = my + py;
        float lx = side * (mx - px), ly = my - py;

        for (float zSign : new float[]{-1f, 1f}) {
            float zRidge = mz + depth * zSign;
            buf.vertex(m, sx, ry, rz).color(r1, g1, b1, a);
            buf.vertex(m, ux, uy, mz).color(r1, g1, b1, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);

            buf.vertex(m, sx, ry, rz).color(r1, g1, b1, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);
            buf.vertex(m, lx, ly, mz).color(r2, g2, b2, a);

            buf.vertex(m, stx, ty, tz).color(r2, g2, b2, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);
            buf.vertex(m, ux, uy, mz).color(r1, g1, b1, a);

            buf.vertex(m, stx, ty, tz).color(r2, g2, b2, a);
            buf.vertex(m, lx, ly, mz).color(r2, g2, b2, a);
            buf.vertex(m, smx, my, zRidge).color(r1, g1, b1, a);
        }
    }

    private static void draw3DRib(BufferBuilder buf, Matrix4f m, int side, float[] a, float[] b,
                                  float hw, float depth, int r1, int g1, int b1, int r2, int g2, int b2, int alpha) {
        float dx = b[0] - a[0], dy = b[1] - a[1];
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float nx = (-dy / len) * hw, ny = (dx / len) * hw;

        quad(buf, m, side * (a[0] + nx), a[1] + ny, a[2] + depth, side * (a[0] - nx), a[1] - ny, a[2] + depth,
                side * (b[0] - nx * 0.55f), b[1] - ny * 0.55f, b[2] + depth * 0.6f, side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] + depth * 0.6f, r1, g1, b1, alpha);
        quad(buf, m, side * (a[0] - nx), a[1] - ny, a[2] - depth, side * (a[0] + nx), a[1] + ny, a[2] - depth,
                side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] - depth * 0.6f, side * (b[0] - nx * 0.55f), b[1] - ny * 0.55f, b[2] - depth * 0.6f, r2, g2, b2, alpha);
        quad(buf, m, side * (a[0] + nx), a[1] + ny, a[2] - depth, side * (a[0] + nx), a[1] + ny, a[2] + depth,
                side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] + depth * 0.6f, side * (b[0] + nx * 0.55f), b[1] + ny * 0.55f, b[2] - depth * 0.6f, r1, g1, b1, alpha);
    }

    private static void drawMembraneArc(BufferBuilder buf, Matrix4f m, int side,
                                        float[] apex, float[] p1, float[] p2, int r, int g, int b, int a) {
        // Изогнутый вырез снизу перепонки (средняя точка подтянута к вершине)
        float midX = (p1[0] + p2[0]) * 0.44f + apex[0] * 0.12f;
        float midY = (p1[1] + p2[1]) * 0.44f + apex[1] * 0.12f;
        float midZ = (p1[2] + p2[2]) * 0.44f + apex[2] * 0.12f;
        int dr = darken(r, 0.55f), dg = darken(g, 0.55f), db = darken(b, 0.55f);

        buf.vertex(m, side * apex[0], apex[1], apex[2]).color(dr, dg, db, a);
        buf.vertex(m, side * p1[0], p1[1], p1[2]).color(r, g, b, a);
        buf.vertex(m, side * midX, midY, midZ).color(r, g, b, a);

        buf.vertex(m, side * apex[0], apex[1], apex[2]).color(dr, dg, db, a);
        buf.vertex(m, side * midX, midY, midZ).color(r, g, b, a);
        buf.vertex(m, side * p2[0], p2[1], p2[2]).color(r, g, b, a);
    }

    private static float[] samplePolyline(float[][] pts, float t) {
        float scaled = t * (pts.length - 1);
        int idx = Math.min(pts.length - 2, (int) scaled);
        float lt = scaled - idx;
        return new float[]{
                MathHelper.lerp(lt, pts[idx][0], pts[idx + 1][0]),
                MathHelper.lerp(lt, pts[idx][1], pts[idx + 1][1]),
                MathHelper.lerp(lt, pts[idx][2], pts[idx + 1][2])
        };
    }

    private static void drawSmoothTorus(BufferBuilder buf, Matrix4f m, float majorR, float minorR,
                                        int r, int g, int b, int a, int segs, int sides) {
        if (a <= 1) return;
        for (int i = 0; i < segs; i++) {
            float u0 = (float) (2.0 * Math.PI * i / segs);
            float u1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float cu0 = (float) Math.cos(u0), su0 = (float) Math.sin(u0);
            float cu1 = (float) Math.cos(u1), su1 = (float) Math.sin(u1);

            for (int j = 0; j < sides; j++) {
                float v0 = (float) (2.0 * Math.PI * j / sides);
                float v1 = (float) (2.0 * Math.PI * (j + 1) / sides);
                float cv0 = (float) Math.cos(v0), sv0 = (float) Math.sin(v0);
                float cv1 = (float) Math.cos(v1), sv1 = (float) Math.sin(v1);

                float R0 = majorR + minorR * cv0, y0 = minorR * sv0;
                float R1 = majorR + minorR * cv1, y1 = minorR * sv1;

                quad(buf, m,
                        cu0 * R0, y0, su0 * R0,
                        cu1 * R0, y0, su1 * R0,
                        cu1 * R1, y1, su1 * R1,
                        cu0 * R1, y1, su0 * R1,
                        r, g, b, a);
            }
        }
    }

    private static void drawTaperedTubeSegment(BufferBuilder buf, Matrix4f m, float[] a, float[] b, int sides,
                                               int r0, int g0, int b0, int r1, int g1, int b1, int alpha) {
        float dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2];
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) return;
        float tx = dx / len, ty = dy / len, tz = dz / len;
        float refX = Math.abs(ty) > 0.9f ? 1f : 0f, refY = Math.abs(ty) > 0.9f ? 0f : 1f, refZ = 0f;
        float ux = ty * refZ - tz * refY, uy = tz * refX - tx * refZ, uz = tx * refY - ty * refX;
        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen; uy /= uLen; uz /= uLen;
        float vx = ty * uz - tz * uy, vy = tz * ux - tx * uz, vz = tx * uy - ty * ux;

        for (int i = 0; i < sides; i++) {
            float a0 = (float) (2.0 * Math.PI * i / sides);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / sides);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            float p0x = a[0] + (ux * c0 + vx * s0) * a[3], p0y = a[1] + (uy * c0 + vy * s0) * a[3], p0z = a[2] + (uz * c0 + vz * s0) * a[3];
            float p1x = a[0] + (ux * c1 + vx * s1) * a[3], p1y = a[1] + (uy * c1 + vy * s1) * a[3], p1z = a[2] + (uz * c1 + vz * s1) * a[3];
            float q1x = b[0] + (ux * c1 + vx * s1) * b[3], q1y = b[1] + (uy * c1 + vy * s1) * b[3], q1z = b[2] + (uz * c1 + vz * s1) * b[3];
            float q0x = b[0] + (ux * c0 + vx * s0) * b[3], q0y = b[1] + (uy * c0 + vy * s0) * b[3], q0z = b[2] + (uz * c0 + vz * s0) * b[3];

            buf.vertex(m, p0x, p0y, p0z).color(r0, g0, b0, alpha);
            buf.vertex(m, p1x, p1y, p1z).color(r0, g0, b0, alpha);
            buf.vertex(m, q1x, q1y, q1z).color(r1, g1, b1, alpha);

            buf.vertex(m, p0x, p0y, p0z).color(r0, g0, b0, alpha);
            buf.vertex(m, q1x, q1y, q1z).color(r1, g1, b1, alpha);
            buf.vertex(m, q0x, q0y, q0z).color(r1, g1, b1, alpha);
        }
    }

    private static void drawOctahedron(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                       float rad, float h, int r, int g, int b, int a) {
        float[][] eq = {{cx + rad, cy, cz}, {cx, cy, cz + rad}, {cx - rad, cy, cz}, {cx, cy, cz - rad}};
        int dr = darken(r, 0.72f), dg = darken(g, 0.72f), db = darken(b, 0.72f);
        for (int i = 0; i < 4; i++) {
            float[] p1 = eq[i], p2 = eq[(i + 1) & 3];
            buf.vertex(m, cx, cy + h, cz).color(r, g, b, a);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(r, g, b, a);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(r, g, b, a);

            buf.vertex(m, cx, cy - h, cz).color(dr, dg, db, a);
            buf.vertex(m, p2[0], p2[1], p2[2]).color(dr, dg, db, a);
            buf.vertex(m, p1[0], p1[1], p1[2]).color(dr, dg, db, a);
        }
    }

    private static void drawBox(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                float hx, float hy, float hz, int r, int g, int b, int a) {
        float x0 = cx - hx, x1 = cx + hx, y0 = cy - hy, y1 = cy + hy, z0 = cz - hz, z1 = cz + hz;
        int dr = darken(r, 0.72f), dg = darken(g, 0.72f), db = darken(b, 0.72f);
        int hiR = brighten(r, 0.25f), hiG = brighten(g, 0.25f), hiB = brighten(b, 0.25f);
        quad(buf, m, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, hiR, hiG, hiB, a);
        quad(buf, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, dr, dg, db, a);
        quad(buf, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        quad(buf, m, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, a);
        quad(buf, m, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, dr, dg, db, a);
        quad(buf, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, dr, dg, db, a);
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

    private static int brighten(int c, float t) {
        return Math.min(255, Math.round(c + (255 - c) * t));
    }

    private static int darken(int c, float f) {
        return Math.max(0, Math.min(255, Math.round(c * f)));
    }
}