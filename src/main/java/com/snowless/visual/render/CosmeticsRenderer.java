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
import net.minecraft.util.hit.HitResult;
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

        // Поворот модели мышью в меню — косметика крутится вместе с телом
        float spin = InspectCamera.getModelSpin();
        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw) + spin;
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevHeadYaw, player.headYaw) + spin;
        float headPitch = MathHelper.lerp(tickDelta, player.prevPitch, player.getPitch());
        float timeSec = com.snowless.visual.util.AnimTime.sec();

        boolean sneak = player.isInSneakingPose();
        updateBodyRates(bodyYaw, headYaw, headPitch, dt);
        updateWingMotion(player, dt);
        updateHatPhysics(player, dt);

        // Лёжа, в плавании и в полёте на элитрах модель не вертикальна — шляпы, плащ и крылья не рисуем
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
                if (APPEAR_HAT.visible()) renderHat(matrices, body, APPEAR_HAT.shown, timeSec, hatGrow);
                boolean capeOn = APPEAR_CAPE.visible();
                if (capeOn) {
                    updateCape(player, body, tickDelta, dt, capeGrow);
                    renderCapeWorld(matrices, body, APPEAR_CAPE.shown, timeSec);
                } else {
                    capeInit = false;
                }
                if (APPEAR_WINGS.visible()) {
                    float capeLift = capeOn ? capeBackLift + CAPE_THICK + 0.03f : -1.0f;
                    renderWings(matrices, body, APPEAR_WINGS.shown, capeLift, timeSec, wingsGrow);
                }
            }
            if (!upright) capeInit = false;
            // Кагуне держатся за спину и в плавании/ползании: их система корпуса повторяет наклон модели
            if ((upright || pose == EntityPose.SWIMMING) && APPEAR_KAGUNE.visible()) {
                renderKaguneWorld(matrices, player, body, APPEAR_KAGUNE.shown, kagGrow, dt, timeSec, tickDelta);
                kagDrawn = true;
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
    // Плащ — настоящая ткань: сетка частиц, верхний ряд пришит к плечам, остальное считает PBD
    // (позиционная динамика): гравитация, сопротивление воздуха по нормали ткани (на бегу плащ
    // поднимается и полощется), связи растяжения/сдвига/изгиба, столкновения с корпусом, головой,
    // руками и ногами, которые качаются при ходьбе, и с землёй. Частицы живут в мире, поэтому
    // ткань отстаёт от движения и повороты корпуса расходятся по ней волной.
    private static final int CAPE_COLS = 9, CAPE_ROWS = 15, CAPE_N = CAPE_COLS * CAPE_ROWS;
    private static final float CAPE_HALF_W = 0.27f;
    private static final float CAPE_GRAV = 15.0f;          // блоков/с²: ткань легче «игровой» гравитации
    private static final float CAPE_CN = 0.62f;            // сопротивление по нормали (квадратичное)
    private static final float CAPE_CT = 0.30f;            // трение воздуха вдоль ткани
    private static final int CAPE_ITERS = 8;
    // Ткань живёт в системе, которая следует за игроком не полностью: по горизонтали отстаёт на 40%
    // движения, по вертикали на 35%. Так плащ мягко колышется по инерции, но прыжок и падение
    // больше не швыряют его через голову (в чистом мировом пространстве отставание было полным).
    private static final float CAPE_INERTIA_H = 0.40f, CAPE_INERTIA_V = 0.35f;
    /** «Память формы»: мягкое притяжение к свободно висящей позе (у плеч сильнее, у подола слабее). */
    private static final float CAPE_SHAPE = 8.0f;
    private static final float CAPE_DAMP = 2.2f;
    private static final float CAPE_VCAP = 14.0f;
    private static final float LEG_Y = 0.703125f;          // тазобедренный шарнир над ногами (12px × 0.9375)
    private static final float[] CAPE_X = new float[CAPE_N], CAPE_Y = new float[CAPE_N], CAPE_Z = new float[CAPE_N];
    private static final float[] CAPE_VX = new float[CAPE_N], CAPE_VY = new float[CAPE_N], CAPE_VZ = new float[CAPE_N];
    private static final float[] CAPE_PX = new float[CAPE_N], CAPE_PY = new float[CAPE_N], CAPE_PZ = new float[CAPE_N];
    private static final float[] CAPE_NX = new float[CAPE_N], CAPE_NY = new float[CAPE_N], CAPE_NZ = new float[CAPE_N];
    private static final float[][] CAPE_ATTACH_PREV = new float[CAPE_COLS][3];
    private static final int[] CAPE_LA, CAPE_LB;
    private static final byte[] CAPE_LT;
    private static final float[] CAPE_STIFF = {1.0f, 1.0f, 0.55f, 0.12f, 0.12f};
    private static final float[] CAPE_RX = new float[CAPE_N], CAPE_RY = new float[CAPE_N], CAPE_RZ = new float[CAPE_N];
    private static float capeAirX = 0.0f, capeAirZ = 0.0f;
    private static boolean capeInit = false;
    private static double capeLastX, capeLastY, capeLastZ;
    private static float capeClock = 0.0f, capeRun = 0.0f, capeBackLift = 0.0f;
    /** Свет для плаща в мире: сверху-сбоку, как солнце в полдень. */
    private static final float[] CAPE_LIGHT_WORLD = normalized(0.35f, 1.0f, 0.42f);
    private static final float[] CAPE_LIGHT_PREVIEW = normalized(0.35f, 0.75f, 0.65f);

    static {
        // Связи: 0 — по ширине, 1 — по длине, 2 — диагонали (сдвиг), 3/4 — через узел (изгиб)
        java.util.List<int[]> links = new java.util.ArrayList<>();
        for (int r = 0; r < CAPE_ROWS; r++) {
            for (int c = 0; c < CAPE_COLS; c++) {
                int i = r * CAPE_COLS + c;
                if (c + 1 < CAPE_COLS) links.add(new int[]{i, i + 1, 0});
                if (r + 1 < CAPE_ROWS) links.add(new int[]{i, i + CAPE_COLS, 1});
                if (c + 1 < CAPE_COLS && r + 1 < CAPE_ROWS) {
                    links.add(new int[]{i, i + CAPE_COLS + 1, 2});
                    links.add(new int[]{i + 1, i + CAPE_COLS, 2});
                }
                if (c + 2 < CAPE_COLS) links.add(new int[]{i, i + 2, 3});
                if (r + 2 < CAPE_ROWS) links.add(new int[]{i, i + 2 * CAPE_COLS, 4});
            }
        }
        CAPE_LA = new int[links.size()];
        CAPE_LB = new int[links.size()];
        CAPE_LT = new byte[links.size()];
        for (int k = 0; k < links.size(); k++) {
            CAPE_LA[k] = links.get(k)[0];
            CAPE_LB[k] = links.get(k)[1];
            CAPE_LT[k] = (byte) links.get(k)[2];
        }
    }

    private static float[] normalized(float x, float y, float z) {
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[]{x / l, y / l, z / l};
    }

    /** Шаг ткани плаща за кадр. grow — появление: плащ разворачивается вниз и раскрывается в ширину. */
    private static void updateCape(ClientPlayerEntity p, Body body, float tickDelta, float dt, float grow) {
        float unroll = grow < 0.999f ? Math.max(0.02f, easeOutCubic(grow)) : 1.0f;
        float wide = grow < 0.999f ? 0.30f + 0.70f * easeOutBack(Math.min(1.0f, grow * 1.3f)) : 1.0f;
        float dx = 2.0f * CAPE_HALF_W * wide / (CAPE_COLS - 1);
        float dy = CAPE_LEN * unroll / (CAPE_ROWS - 1);
        float[] rest = {dx, dy, (float) Math.sqrt(dx * dx + dy * dy), 2.0f * dx, 2.0f * dy};
        float backZ = BACK_Z + (body.chest() ? ARMOR_LIFT : 0.0f);
        float sc = body.scale();
        boolean sneak = body.sneak();

        // Системы координат: корпус (с наклоном в присяде), таз, руки и ноги качаются как у модели игрока
        Matrix4f bodyM = kaguneFrame(p, body, tickDelta);
        Matrix4f bodyInv = new Matrix4f(bodyM).invert();
        Matrix4f hipM = new Matrix4f().scale(sc)
                .rotateY((180.0f - body.bodyYaw()) * MathHelper.RADIANS_PER_DEGREE)
                .translate(0.0f, sneak ? LEG_Y - SNEAK_DROP - 0.012f : LEG_Y, sneak ? 0.234f : 0.0f);
        Matrix4f hipInv = new Matrix4f(hipM).invert();
        float limbPos = p.limbAnimator.getPos(tickDelta);
        float limbAmp = Math.min(1.0f, p.limbAnimator.getSpeed(tickDelta));
        float legSwing = MathHelper.cos(limbPos * 0.6662f) * 1.4f * limbAmp;
        float armSwing = MathHelper.cos(limbPos * 0.6662f) * limbAmp;

        // Верхний ряд пришит к задней грани корпуса у шеи
        float[][] attach = new float[CAPE_COLS][3];
        Vector3f v = new Vector3f();
        for (int c = 0; c < CAPE_COLS; c++) {
            v.set(-CAPE_HALF_W * wide + c * dx, 0.0f, backZ + 0.004f);
            bodyM.transformPosition(v);
            attach[c][0] = v.x; attach[c][1] = v.y; attach[c][2] = v.z;
        }

        double wx = MathHelper.lerp(tickDelta, p.prevX, p.getX());
        double wy = MathHelper.lerp(tickDelta, p.prevY, p.getY());
        double wz = MathHelper.lerp(tickDelta, p.prevZ, p.getZ());
        boolean reset = !capeInit;
        if (!reset) {
            float sx = (float) (wx - capeLastX), sy = (float) (wy - capeLastY), sz = (float) (wz - capeLastZ);
            if (sx * sx + sy * sy + sz * sz > 16.0f) {
                reset = true;
            } else {
                // Встречный воздух — от сглаженной скорости игрока (та часть, что не ушла в инерцию ткани)
                float inv = 1.0f / Math.max(0.004f, dt), ka = 1.0f - (float) Math.exp(-10.0f * dt);
                capeAirX += (sx * inv * (1.0f - CAPE_INERTIA_H) - capeAirX) * ka;
                capeAirZ += (sz * inv * (1.0f - CAPE_INERTIA_H) - capeAirZ) * ka;
                // Игрок сдвинулся — ткань отстаёт лишь на долю этого сдвига, верхний ряд тянет её за собой
                sx *= CAPE_INERTIA_H; sy *= CAPE_INERTIA_V; sz *= CAPE_INERTIA_H;
                for (int i = 0; i < CAPE_N; i++) {
                    CAPE_X[i] -= sx; CAPE_Y[i] -= sy; CAPE_Z[i] -= sz;
                }
                for (int c = 0; c < CAPE_COLS; c++) {
                    CAPE_ATTACH_PREV[c][0] -= sx; CAPE_ATTACH_PREV[c][1] -= sy; CAPE_ATTACH_PREV[c][2] -= sz;
                }
            }
        }
        capeLastX = wx; capeLastY = wy; capeLastZ = wz;

        if (reset) {
            // Старт: ткань свободно висит вдоль спины с лёгким отходом книзу
            for (int r = 0; r < CAPE_ROWS; r++) {
                for (int c = 0; c < CAPE_COLS; c++) {
                    int i = r * CAPE_COLS + c;
                    v.set(-CAPE_HALF_W * wide + c * dx, -r * dy, backZ + 0.004f + r * dy * 0.07f);
                    bodyM.transformPosition(v);
                    CAPE_X[i] = v.x; CAPE_Y[i] = v.y; CAPE_Z[i] = v.z;
                    CAPE_VX[i] = CAPE_VY[i] = CAPE_VZ[i] = 0.0f;
                }
            }
            for (int c = 0; c < CAPE_COLS; c++) System.arraycopy(attach[c], 0, CAPE_ATTACH_PREV[c], 0, 3);
            capeInit = true;
            capeAirX = capeAirZ = 0.0f;
        }

        // Поза свободного вида (к ней ткань мягко возвращается)
        for (int r = 0; r < CAPE_ROWS; r++) {
            for (int c = 0; c < CAPE_COLS; c++) {
                int i = r * CAPE_COLS + c;
                v.set(-CAPE_HALF_W * wide + c * dx, -r * dy, backZ + 0.004f + r * dy * 0.07f);
                bodyM.transformPosition(v);
                CAPE_RX[i] = v.x; CAPE_RY[i] = v.y; CAPE_RZ[i] = v.z;
            }
        }

        // Ветер: на бегу ткань полощется чаще и сильнее, в покое едва «дышит»
        Vec3d vel = p.getVelocity();
        float speed = (float) Math.sqrt(vel.x * vel.x + vel.z * vel.z) * 20.0f;
        capeRun = approachExp(capeRun, MathHelper.clamp(speed / 5.6f, 0.0f, 1.0f), 4.0f, dt);
        capeClock = (capeClock + dt * (1.3f + 7.0f * capeRun)) % 6283.0f;
        float turb = 0.45f + 7.5f * capeRun;
        capeNormals();

        int steps = Math.max(1, Math.min(12, (int) Math.ceil(dt * 240.0f)));
        float h = dt / steps, invH = 1.0f / h;
        float damp = (float) Math.exp(-CAPE_DAMP * h);
        float floor = p.isOnGround() ? 0.02f : -64.0f;
        for (int s = 0; s < steps; s++) {
            float f = (s + 1) / (float) steps;
            for (int c = 0; c < CAPE_COLS; c++) {
                CAPE_PX[c] = MathHelper.lerp(f, CAPE_ATTACH_PREV[c][0], attach[c][0]);
                CAPE_PY[c] = MathHelper.lerp(f, CAPE_ATTACH_PREV[c][1], attach[c][1]);
                CAPE_PZ[c] = MathHelper.lerp(f, CAPE_ATTACH_PREV[c][2], attach[c][2]);
            }
            for (int i = CAPE_COLS; i < CAPE_N; i++) {
                int r = i / CAPE_COLS, c = i % CAPE_COLS;
                float t = r / (float) (CAPE_ROWS - 1);
                float vx = CAPE_VX[i], vy = CAPE_VY[i], vz = CAPE_VZ[i];
                float nx = CAPE_NX[i], ny = CAPE_NY[i], nz = CAPE_NZ[i];
                // Воздух давит на ткань по нормали (квадратично), вдоль неё — лишь слегка тормозит
                float avx = vx + capeAirX, avz = vz + capeAirZ;
                float vn = avx * nx + vy * ny + avz * nz;
                float fn = -CAPE_CN * vn * Math.abs(vn)
                        + turb * t * MathHelper.sin(capeClock * 2.6f - r * 0.75f + c * 0.45f);
                float shape = CAPE_SHAPE * (1.0f - 0.6f * t);
                float ax = fn * nx - CAPE_CT * avx + (CAPE_RX[i] - CAPE_X[i]) * shape;
                float ay = fn * ny - CAPE_CT * vy - CAPE_GRAV + (CAPE_RY[i] - CAPE_Y[i]) * shape;
                float az = fn * nz - CAPE_CT * avz + (CAPE_RZ[i] - CAPE_Z[i]) * shape;
                vx = (vx + ax * h) * damp;
                vy = (vy + ay * h) * damp;
                vz = (vz + az * h) * damp;
                float sp2 = vx * vx + vy * vy + vz * vz;
                if (sp2 > CAPE_VCAP * CAPE_VCAP) {
                    float k = CAPE_VCAP / (float) Math.sqrt(sp2);
                    vx *= k; vy *= k; vz *= k;
                }
                CAPE_VX[i] = vx; CAPE_VY[i] = vy; CAPE_VZ[i] = vz;
                CAPE_PX[i] = CAPE_X[i] + vx * h;
                CAPE_PY[i] = CAPE_Y[i] + vy * h;
                CAPE_PZ[i] = CAPE_Z[i] + vz * h;
            }

            for (int it = 0; it < CAPE_ITERS; it++) {
                for (int k = 0; k < CAPE_LA.length; k++) {
                    int a = CAPE_LA[k], b = CAPE_LB[k];
                    float wa = a < CAPE_COLS ? 0.0f : 1.0f, wb = b < CAPE_COLS ? 0.0f : 1.0f;
                    float wsum = wa + wb;
                    if (wsum <= 0.0f) continue;
                    float ex = CAPE_PX[b] - CAPE_PX[a], ey = CAPE_PY[b] - CAPE_PY[a], ez = CAPE_PZ[b] - CAPE_PZ[a];
                    float len = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
                    if (len < 1.0e-6f) continue;
                    int type = CAPE_LT[k];
                    float rl = rest[type];
                    // Изгибные связи только не дают сложиться пополам: на сжатие они мягче
                    float stiff = CAPE_STIFF[type] * (type >= 3 && len < rl ? 0.35f : 1.0f);
                    float corr = (len - rl) / (len * wsum) * stiff;
                    CAPE_PX[a] += ex * corr * wa; CAPE_PY[a] += ey * corr * wa; CAPE_PZ[a] += ez * corr * wa;
                    CAPE_PX[b] -= ex * corr * wb; CAPE_PY[b] -= ey * corr * wb; CAPE_PZ[b] -= ez * corr * wb;
                }
            }

            // Столкновения: корпус и голова (система корпуса), руки, ноги и земля
            for (int i = CAPE_COLS; i < CAPE_N; i++) {
                v.set(CAPE_PX[i], CAPE_PY[i], CAPE_PZ[i]);
                bodyInv.transformPosition(v);
                boolean hit = pushBack(v, -0.29f, 0.29f, -0.72f, 0.06f, -0.16f, backZ);
                hit |= pushOutOfBox(v, -0.26f, 0.26f, 0.0f, 0.50f, -0.26f, 0.26f);
                hit |= pushOutOfLimb(v, 0.293f, -0.117f, -armSwing, -0.059f, 0.176f, 0.70f, 0.13f);
                hit |= pushOutOfLimb(v, -0.293f, -0.117f, armSwing, -0.176f, 0.059f, 0.70f, 0.13f);
                if (hit) bodyM.transformPosition(v);
                else v.set(CAPE_PX[i], CAPE_PY[i], CAPE_PZ[i]);

                hipInv.transformPosition(v);
                boolean legHit = pushOutOfLimb(v, 0.0f, 0.0f, legSwing, 0.0f, 0.26f, 0.72f, 0.135f);
                legHit |= pushOutOfLimb(v, 0.0f, 0.0f, -legSwing, -0.26f, 0.0f, 0.72f, 0.135f);
                hipM.transformPosition(v);
                if (hit || legHit) {
                    CAPE_PX[i] = v.x; CAPE_PY[i] = v.y; CAPE_PZ[i] = v.z;
                }
                if (CAPE_PY[i] < floor) CAPE_PY[i] = floor;
            }

            for (int i = 0; i < CAPE_N; i++) {
                if (i >= CAPE_COLS) {
                    CAPE_VX[i] = (CAPE_PX[i] - CAPE_X[i]) * invH;
                    CAPE_VY[i] = (CAPE_PY[i] - CAPE_Y[i]) * invH;
                    CAPE_VZ[i] = (CAPE_PZ[i] - CAPE_Z[i]) * invH;
                }
                CAPE_X[i] = CAPE_PX[i]; CAPE_Y[i] = CAPE_PY[i]; CAPE_Z[i] = CAPE_PZ[i];
            }
        }
        for (int c = 0; c < CAPE_COLS; c++) System.arraycopy(attach[c], 0, CAPE_ATTACH_PREV[c], 0, 3);

        // Насколько ткань отошла от лопаток — крылья садятся поверх неё
        int row = MathHelper.clamp(Math.round(0.17f / Math.max(1.0e-3f, dy)), 1, CAPE_ROWS - 1);
        int mid = row * CAPE_COLS + CAPE_COLS / 2;
        v.set(CAPE_X[mid], CAPE_Y[mid], CAPE_Z[mid]);
        bodyInv.transformPosition(v);
        capeBackLift = MathHelper.clamp(v.z - backZ, 0.0f, 0.6f);
    }

    /** Нормали ткани наружу (от спины) по соседям — для воздуха и освещения. */
    private static void capeNormals() {
        for (int r = 0; r < CAPE_ROWS; r++) {
            int r0 = Math.max(0, r - 1), r1 = Math.min(CAPE_ROWS - 1, r + 1);
            for (int c = 0; c < CAPE_COLS; c++) {
                int c0 = Math.max(0, c - 1), c1 = Math.min(CAPE_COLS - 1, c + 1);
                int iu0 = r * CAPE_COLS + c0, iu1 = r * CAPE_COLS + c1, iv0 = r0 * CAPE_COLS + c, iv1 = r1 * CAPE_COLS + c;
                float ux = CAPE_X[iu1] - CAPE_X[iu0], uy = CAPE_Y[iu1] - CAPE_Y[iu0], uz = CAPE_Z[iu1] - CAPE_Z[iu0];
                float wx = CAPE_X[iv1] - CAPE_X[iv0], wy = CAPE_Y[iv1] - CAPE_Y[iv0], wz = CAPE_Z[iv1] - CAPE_Z[iv0];
                float nx = wy * uz - wz * uy, ny = wz * ux - wx * uz, nz = wx * uy - wy * ux;
                float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                int i = r * CAPE_COLS + c;
                if (l < 1.0e-7f) {
                    CAPE_NX[i] = 0.0f; CAPE_NY[i] = 0.0f; CAPE_NZ[i] = 0.0f;
                } else {
                    CAPE_NX[i] = nx / l; CAPE_NY[i] = ny / l; CAPE_NZ[i] = nz / l;
                }
            }
        }
    }

    /** Корпус: ткань всегда выталкивается назад, за спину (плащ не может пройти сквозь тело). */
    private static boolean pushBack(Vector3f p, float x0, float x1, float y0, float y1, float z0, float z1) {
        if (p.x <= x0 || p.x >= x1 || p.y <= y0 || p.y >= y1 || p.z <= z0 || p.z >= z1) return false;
        p.z = z1;
        return true;
    }

    /**
     * Рука или нога: коробка, качнувшаяся на угол pitch вокруг шарнира (px, py) по оси X.
     * Точку переводим в систему конечности, выталкиваем и возвращаем обратно.
     */
    private static boolean pushOutOfLimb(Vector3f p, float px, float py, float pitch,
                                         float x0, float x1, float len, float halfZ) {
        float lx = p.x - px, ly = p.y - py, lz = p.z;
        if (lx <= x0 || lx >= x1) return false;
        float c = MathHelper.cos(pitch), s = MathHelper.sin(pitch);
        // В систему конечности: поворот на +pitch (конечность повёрнута на −pitch, нога назад при pitch > 0)
        float ly2 = c * ly - s * lz, lz2 = s * ly + c * lz;
        if (ly2 <= -len || ly2 >= 0.02f || lz2 <= -halfZ || lz2 >= halfZ) return false;
        float back = (halfZ - lz2) * 0.7f, front = lz2 + halfZ;
        if (back <= front) lz2 = halfZ;
        else lz2 = -halfZ;
        // Обратно: поворот на −pitch
        p.y = c * ly2 + s * lz2 + py;
        p.z = -s * ly2 + c * lz2;
        return true;
    }

    /** Плащ в мире: сетка частиц уже в координатах от ног игрока. */
    private static void renderCapeWorld(MatrixStack matrices, Body body, int style, float timeSec) {
        float[][][] grid = new float[CAPE_ROWS][CAPE_COLS][3];
        for (int r = 0; r < CAPE_ROWS; r++) {
            for (int c = 0; c < CAPE_COLS; c++) {
                int i = r * CAPE_COLS + c;
                grid[r][c][0] = CAPE_X[i]; grid[r][c][1] = CAPE_Y[i]; grid[r][c][2] = CAPE_Z[i];
            }
        }
        matrices.push();
        matrices.translate(body.x(), body.y(), body.z());
        drawCapeMesh(matrices, grid, style, timeSec, CAPE_LIGHT_WORLD, body.scale());
        matrices.pop();
    }

    /** Сетка плаща для превью в меню: спокойно висит и колышется, в системе корпуса. */
    private static float[][][] previewCapeGrid(float timeSec) {
        float[][][] g = new float[CAPE_ROWS][CAPE_COLS][3];
        float dy = CAPE_LEN / (CAPE_ROWS - 1);
        for (int c = 0; c < CAPE_COLS; c++) {
            float u = c / (float) (CAPE_COLS - 1);
            float su = 2.0f * u - 1.0f;
            float y = 0.0f, z = BACK_Z + 0.004f;
            for (int r = 0; r < CAPE_ROWS; r++) {
                float t = r / (float) (CAPE_ROWS - 1);
                g[r][c][0] = su * CAPE_HALF_W * (1.0f + 0.06f * t);
                g[r][c][1] = y;
                g[r][c][2] = z + 0.022f * (1.0f - su * su) * t
                        + 0.016f * t * MathHelper.sin(timeSec * 2.1f + su * 2.4f - t * 3.0f);
                float a = (7.0f + 8.0f * t + MathHelper.sin(timeSec * 1.6f - t * 2.2f) * (1.5f + 4.0f * t))
                        * MathHelper.RADIANS_PER_DEGREE;
                y -= MathHelper.cos(a) * dy;
                z += MathHelper.sin(a) * dy;
            }
        }
        return g;
    }

    /**
     * Рисует ткань: сетка сглаживается сплайном Катмулла-Рома, у каждой вершины своя нормаль —
     * складки получают светотень. Лицевая сторона и тёмная подкладка разнесены на толщину ткани,
     * края закрыты кантом. Поверх — детали стиля: эмблема, неоновая рамка, звёзды.
     */
    private static void drawCapeMesh(MatrixStack matrices, float[][][] grid, int style, float timeSec,
                                     float[] light, float scale) {
        int col = SnowlessClient.CONFIG.getCapeColor();
        int cr = (col >> 16) & 0xFF, cg = (col >> 8) & 0xFF, cb = col & 0xFF;
        float[][][] g = refineCapeGrid(grid, 3);
        int rows = g.length, cols = g[0].length;
        float thick = CAPE_THICK * scale;

        // Нормали наружу и касательные по ширине/длине для каждой вершины сглаженной сетки
        float[][][] n = new float[rows][cols][3];
        float[][][] tu = new float[rows][cols][3];
        float[][][] tv = new float[rows][cols][3];
        for (int r = 0; r < rows; r++) {
            int r0 = Math.max(0, r - 1), r1 = Math.min(rows - 1, r + 1);
            for (int c = 0; c < cols; c++) {
                int c0 = Math.max(0, c - 1), c1 = Math.min(cols - 1, c + 1);
                float[] u = {g[r][c1][0] - g[r][c0][0], g[r][c1][1] - g[r][c0][1], g[r][c1][2] - g[r][c0][2]};
                float[] w = {g[r1][c][0] - g[r0][c][0], g[r1][c][1] - g[r0][c][1], g[r1][c][2] - g[r0][c][2]};
                float[] nn = cross(w, u);
                if (!normalize(nn)) nn = new float[]{0.0f, 0.0f, 1.0f};
                normalize(u);
                normalize(w);
                n[r][c] = nn;
                tu[r][c] = u;
                tv[r][c] = w;
            }
        }

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        float[][][] outer = new float[rows][cols][3], inner = new float[rows][cols][3];
        int[][][] colOut = new int[rows][cols][], colIn = new int[rows][cols][];
        for (int r = 0; r < rows; r++) {
            float t = r / (float) (rows - 1);
            int[] base = capeRowColor(style, cr, cg, cb, t);
            for (int c = 0; c < cols; c++) {
                float[] nn = n[r][c];
                for (int a = 0; a < 3; a++) {
                    outer[r][c][a] = g[r][c][a] + nn[a] * thick * 0.5f;
                    inner[r][c][a] = g[r][c][a] - nn[a] * thick * 0.5f;
                }
                float d = nn[0] * light[0] + nn[1] * light[1] + nn[2] * light[2];
                // Полу-Ламберт: складки читаются, но тень не проваливается в черноту
                float lo = 0.5f + 0.5f * d, li = 0.5f - 0.5f * d;
                float edge = 1.0f - 0.10f * Math.abs(2.0f * c / (float) (cols - 1) - 1.0f);
                float so = (0.58f + 0.52f * lo * lo) * edge;
                float si = (0.34f + 0.30f * li * li) * edge;
                colOut[r][c] = new int[]{shade(base[0], so), shade(base[1], so), shade(base[2], so), base[3]};
                colIn[r][c] = new int[]{shade(base[0], si), shade(base[1], si), shade(base[2], si), base[3]};
            }
        }

        for (int r = 0; r + 1 < rows; r++) {
            for (int c = 0; c + 1 < cols; c++) {
                // Лицевая сторона (наружу) и подкладка (к спине)
                ctri(buf, m, outer[r][c], colOut[r][c], outer[r][c + 1], colOut[r][c + 1], outer[r + 1][c + 1], colOut[r + 1][c + 1]);
                ctri(buf, m, outer[r][c], colOut[r][c], outer[r + 1][c + 1], colOut[r + 1][c + 1], outer[r + 1][c], colOut[r + 1][c]);
                ctri(buf, m, inner[r][c], colIn[r][c], inner[r + 1][c + 1], colIn[r + 1][c + 1], inner[r][c + 1], colIn[r][c + 1]);
                ctri(buf, m, inner[r][c], colIn[r][c], inner[r + 1][c], colIn[r + 1][c], inner[r + 1][c + 1], colIn[r + 1][c + 1]);
            }
        }

        // Кант по бокам и по низу: ткань с толщиной, а не лист бумаги
        int er = (style == 3) ? brighten(cr, 0.55f) : -1, eg = (style == 3) ? brighten(cg, 0.55f) : -1,
                eb = (style == 3) ? brighten(cb, 0.55f) : -1;
        for (int r = 0; r + 1 < rows; r++) {
            for (int side = 0; side < 2; side++) {
                int c = side == 0 ? 0 : cols - 1;
                int[] k0 = er >= 0 ? new int[]{er, eg, eb, 245} : edgeColor(colOut[r][c]);
                int[] k1 = er >= 0 ? new int[]{er, eg, eb, 245} : edgeColor(colOut[r + 1][c]);
                ctri(buf, m, inner[r][c], k0, outer[r][c], k0, outer[r + 1][c], k1);
                ctri(buf, m, inner[r][c], k0, outer[r + 1][c], k1, inner[r + 1][c], k1);
            }
        }
        for (int c = 0; c + 1 < cols; c++) {
            int r = rows - 1;
            int[] k0 = er >= 0 ? new int[]{er, eg, eb, 245} : edgeColor(colOut[r][c]);
            int[] k1 = er >= 0 ? new int[]{er, eg, eb, 245} : edgeColor(colOut[r][c + 1]);
            ctri(buf, m, inner[r][c], k0, outer[r][c], k0, outer[r][c + 1], k1);
            ctri(buf, m, inner[r][c], k0, outer[r][c + 1], k1, inner[r][c + 1], k1);
        }

        // Неон: светящаяся рамка по краям лицевой стороны, повторяет каждую складку
        if (style == 3) {
            float fw = 0.026f * scale, lift = 0.004f * scale;
            int[] glow = {brighten(cr, 0.25f), brighten(cg, 0.25f), brighten(cb, 0.25f), 250};
            for (int r = 0; r + 1 < rows; r++) {
                capeStrip(buf, m, outer, n, tu, r, 0, r + 1, 0, fw, lift, glow, false);
                capeStrip(buf, m, outer, n, tu, r, cols - 1, r + 1, cols - 1, -fw, lift, glow, false);
            }
            for (int c = 0; c + 1 < cols; c++) {
                capeStrip(buf, m, outer, n, tv, rows - 1, c, rows - 1, c + 1, -fw, lift, glow, true);
            }
        }

        // Звёздный: мерцающие искры, вшитые в ткань
        if (style == 2) {
            for (int s = 0; s < 18; s++) {
                float su = 0.08f + 0.84f * fract(s * 0.6180339f + 0.13f);
                float sv = 0.10f + 0.85f * fract(s * 0.7548777f + 0.41f);
                float tw = 0.5f + 0.5f * MathHelper.sin(timeSec * (1.7f + (s % 5) * 0.37f) + s * 2.3f);
                float size = (0.010f + 0.011f * fract(s * 0.38196f)) * (0.55f + 0.45f * tw) * scale;
                int a = Math.round(140 + 115 * tw);
                capeSparkle(buf, m, outer, n, tu, tv, su, sv, size, 0.006f * scale,
                        new int[]{brighten(cr, 0.7f), brighten(cg, 0.7f), brighten(cb, 0.8f), a});
            }
        }

        // Эмблема-ромб: лежит на ткани и гнётся вместе с ней
        float[] ec = sampleGrid(outer, 0.5f, 0.40f), en = sampleGrid(n, 0.5f, 0.40f);
        float[] eu = sampleGrid(tu, 0.5f, 0.40f), ev = sampleGrid(tv, 0.5f, 0.40f);
        normalize(en);
        normalize(eu);
        normalize(ev);
        float[] e0 = offset(ec, en, 0.006f * scale, null, 0.0f);
        float[] e1 = offset(ec, en, 0.009f * scale, null, 0.0f);
        int[] white = {255, 255, 255, 235};
        int[] tint = {cr, cg, cb, 245};
        diamond(buf, m, e0, eu, ev, 0.10f * scale, 0.13f * scale, white);
        diamond(buf, m, e1, eu, ev, 0.055f * scale, 0.07f * scale, tint);

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    private static void ctri(BufferBuilder buf, Matrix4f m, float[] a, int[] ca, float[] b, int[] cb, float[] c, int[] cc) {
        buf.vertex(m, a[0], a[1], a[2]).color(ca[0], ca[1], ca[2], ca[3]);
        buf.vertex(m, b[0], b[1], b[2]).color(cb[0], cb[1], cb[2], cb[3]);
        buf.vertex(m, c[0], c[1], c[2]).color(cc[0], cc[1], cc[2], cc[3]);
    }

    private static int shade(int c, float k) {
        return MathHelper.clamp(Math.round(c * k), 0, 255);
    }

    private static int[] edgeColor(int[] c) {
        return new int[]{brighten(c[0], 0.18f), brighten(c[1], 0.18f), brighten(c[2], 0.18f), c[3]};
    }

    private static float fract(float x) {
        return x - (float) Math.floor(x);
    }

    private static float[] offset(float[] p, float[] d, float k, float[] d2, float k2) {
        float[] o = {p[0] + d[0] * k, p[1] + d[1] * k, p[2] + d[2] * k};
        if (d2 != null) {
            o[0] += d2[0] * k2; o[1] += d2[1] * k2; o[2] += d2[2] * k2;
        }
        return o;
    }

    /** Ромб в плоскости (u, v): ширина hw по u, высота hh по v («вверх по ткани» — против v). */
    private static void diamond(BufferBuilder buf, Matrix4f m, float[] c, float[] u, float[] v, float hw, float hh, int[] col) {
        float[] top = offset(c, v, -hh, null, 0.0f), bot = offset(c, v, hh, null, 0.0f);
        float[] lf = offset(c, u, -hw, null, 0.0f), rt = offset(c, u, hw, null, 0.0f);
        ctri(buf, m, top, col, rt, col, bot, col);
        ctri(buf, m, top, col, bot, col, lf, col);
    }

    /** Полоска вдоль края ткани между двумя узлами; dir — касательная внутрь (знак ширины задаёт сторону). */
    private static void capeStrip(BufferBuilder buf, Matrix4f m, float[][][] p, float[][][] n, float[][][] dir,
                                  int r0, int c0, int r1, int c1, float w, float lift, int[] col, boolean up) {
        float[] a = offset(p[r0][c0], n[r0][c0], lift, null, 0.0f);
        float[] b = offset(p[r1][c1], n[r1][c1], lift, null, 0.0f);
        float[] a2 = offset(a, dir[r0][c0], w, null, 0.0f);
        float[] b2 = offset(b, dir[r1][c1], w, null, 0.0f);
        ctri(buf, m, a, col, b, col, b2, col);
        ctri(buf, m, a, col, b2, col, a2, col);
    }

    /** Четырёхлучевая искра на ткани в точке (su, sv) сетки. */
    private static void capeSparkle(BufferBuilder buf, Matrix4f m, float[][][] p, float[][][] n, float[][][] tu,
                                    float[][][] tv, float su, float sv, float size, float lift, int[] col) {
        float[] c = sampleGrid(p, su, sv), nn = sampleGrid(n, su, sv), u = sampleGrid(tu, su, sv), v = sampleGrid(tv, su, sv);
        normalize(nn);
        normalize(u);
        normalize(v);
        float[] cc = offset(c, nn, lift, null, 0.0f);
        diamond(buf, m, cc, u, v, size * 0.32f, size, col);
        diamond(buf, m, cc, u, v, size, size * 0.32f, col);
    }

    /** Билинейная выборка из сетки по долям ширины (u) и длины (v). */
    private static float[] sampleGrid(float[][][] g, float u, float v) {
        int rows = g.length, cols = g[0].length;
        float fr = MathHelper.clamp(v, 0.0f, 1.0f) * (rows - 1), fc = MathHelper.clamp(u, 0.0f, 1.0f) * (cols - 1);
        int r0 = Math.min(rows - 2, (int) fr), c0 = Math.min(cols - 2, (int) fc);
        float tr = fr - r0, tc = fc - c0;
        float[] o = new float[3];
        for (int a = 0; a < 3; a++) {
            float top = MathHelper.lerp(tc, g[r0][c0][a], g[r0][c0 + 1][a]);
            float bot = MathHelper.lerp(tc, g[r0 + 1][c0][a], g[r0 + 1][c0 + 1][a]);
            o[a] = MathHelper.lerp(tr, top, bot);
        }
        return o;
    }

    /** Сглаживание сетки: сплайн Катмулла-Рома сначала по ширине, потом по длине (sub вставок на ячейку). */
    private static float[][][] refineCapeGrid(float[][][] g, int sub) {
        int rows = g.length, cols = g[0].length;
        int cols2 = (cols - 1) * sub + 1, rows2 = (rows - 1) * sub + 1;
        float[][][] a = new float[rows][cols2][3];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c + 1 < cols; c++) {
                for (int k = 0; k < sub; k++) {
                    catmull(g[r][Math.max(0, c - 1)], g[r][c], g[r][c + 1], g[r][Math.min(cols - 1, c + 2)], k / (float) sub, a[r][c * sub + k]);
                }
            }
            System.arraycopy(g[r][cols - 1], 0, a[r][cols2 - 1], 0, 3);
        }
        float[][][] b = new float[rows2][cols2][3];
        for (int c = 0; c < cols2; c++) {
            for (int r = 0; r + 1 < rows; r++) {
                for (int k = 0; k < sub; k++) {
                    catmull(a[Math.max(0, r - 1)][c], a[r][c], a[r + 1][c], a[Math.min(rows - 1, r + 2)][c], k / (float) sub, b[r * sub + k][c]);
                }
            }
            System.arraycopy(a[rows - 1][c], 0, b[rows2 - 1][c], 0, 3);
        }
        return b;
    }

    private static void catmull(float[] p0, float[] p1, float[] p2, float[] p3, float t, float[] out) {
        float t2 = t * t, t3 = t2 * t;
        for (int a = 0; a < 3; a++) {
            out[a] = 0.5f * (2.0f * p1[a] + (-p0[a] + p2[a]) * t
                    + (2.0f * p0[a] - 5.0f * p1[a] + 4.0f * p2[a] - p3[a]) * t2
                    + (-p0[a] + 3.0f * p1[a] - 3.0f * p2[a] + p3[a]) * t3);
        }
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

    // ==================== 6. КАГУНЕ: живые отростки «как в аниме» с физикой цепочки ====================
    private static final int KAG_PTS = 20;
    // Как у плаща: точки отстают лишь от части движения игрока — инерция видна, но прыжки и рывки
    // не раскидывают отростки во все стороны
    private static final float KAG_INERTIA_H = 0.45f, KAG_INERTIA_V = 0.30f;
    // Точки цепочек хранятся относительно ног игрока по осям мира: инерция настоящая, точность float не теряется
    private static float[][][] kagPos = new float[0][][];
    private static float[][][] kagVel = new float[0][][];
    private static int kagSimStyle = -1;
    private static double kagLastX, kagLastY, kagLastZ;
    private static float kagBodyVX, kagBodyVY, kagBodyVZ;
    private static boolean kagHasLast = false;
    // Извивание: фаза бегущей волны (double — без скачков за долгую игру) и плавные коэффициенты
    // бега, воды и горизонтальной позы (плавание/ползание)
    private static double kagPhase = 0.0;
    private static float kagMotion = 0.0f, kagWater = 0.0f, kagSwim = 0.0f, kagCrouch = 0.0f;
    // Удар отростком: при атаке сущности или взмахе в воздух один из отростков хлещет вперёд через плечо
    private static final float KAG_STRIKE_TIME = 0.62f;
    private static float kagStrikeAge = 10.0f;
    private static int kagStrikeSide = 1;
    private static boolean kagLastSwing = false;
    private static int kagLastSwingTicks = 0;

    /**
     * Один отросток в системе корпуса (начало — шея, +Y к голове, +Z назад от спины, ±X — стороны).
     * Форма задана не точками, а углами направления вдоль длины: разворот в сторону (yaw) и подъём (pitch)
     * плавно меняются от корня к кончику, кончик загибается крюком (curl). Волна, бегущая по этим углам,
     * даёт змеиное извивание без растяжения — длина звеньев всегда одна и та же.
     */
    private record Tendril(float rx, float ry, float rz, float yaw0, float yaw1, float pitch0, float pitch1,
                           float curl, float length, float thick, float phase) {}

    private static Tendril[] kaguneSpec(int style) {
        return switch (style) {
            case 2 -> new Tendril[]{ // Двойные: два мощных хвоста скорпионом загибаются над плечами
                    new Tendril( 0.11f, -0.56f, 0.12f,  20f,  56f, -14f, 66f, 70f, 2.60f, 0.150f, 0.0f),
                    new Tendril(-0.11f, -0.56f, 0.12f, -20f, -56f, -14f, 66f, 70f, 2.60f, 0.150f, 2.4f)
            };
            case 3 -> new Tendril[]{ // Осколки: четыре кристаллических луча широким веером
                    new Tendril( 0.11f, -0.34f, 0.12f,  34f,  72f,   6f, 34f,  0f, 1.70f, 0.062f, 0.0f),
                    new Tendril(-0.11f, -0.34f, 0.12f, -34f, -72f,   6f, 34f,  0f, 1.70f, 0.062f, 1.6f),
                    new Tendril( 0.09f, -0.50f, 0.12f,  28f,  64f, -24f, -6f,  0f, 1.55f, 0.056f, 3.1f),
                    new Tendril(-0.09f, -0.50f, 0.12f, -28f, -64f, -24f, -6f,  0f, 1.55f, 0.056f, 4.4f)
            };
            case 4 -> new Tendril[]{ // Хвост: один тяжёлый позвоночный хвост с лезвием
                    new Tendril( 0.00f, -0.68f, 0.12f,   0f,   0f, -34f, 42f, 58f, 2.40f, 0.170f, 0.0f)
            };
            default -> new Tendril[]{ // Ринкаку: четыре широких отростка — верхняя пара дугой вверх, нижняя веером в стороны
                    new Tendril( 0.13f, -0.50f, 0.12f,  22f,  64f,  -8f, 62f, 46f, 2.45f, 0.112f, 0.0f),
                    new Tendril(-0.13f, -0.50f, 0.12f, -22f, -64f,  -8f, 62f, 46f, 2.45f, 0.112f, 1.9f),
                    new Tendril( 0.10f, -0.63f, 0.12f,  26f,  78f, -22f, 12f, 32f, 2.20f, 0.096f, 3.3f),
                    new Tendril(-0.10f, -0.63f, 0.12f, -26f, -78f, -22f, 12f, 32f, 2.20f, 0.096f, 4.6f)
            };
        };
    }

    /**
     * Поза-цель: углы направления меняются вдоль длины, по ним бежит волна от корня к кончику.
     * motion — бег (волна чаще, отростки чуть прижаты назад), water — вода (волна шире и медленнее,
     * как у угря), swim — горизонтальная поза плавания и ползания (отростки вытягиваются вдоль тела назад).
     * При появлении отросток «выстреливает» из спины: длина звеньев растёт с пружинкой.
     */
    private static void kaguneRestPose(Tendril td, double phase, float grow, float motion, float water, float swim,
                                       float crouch, float strike, float aimPitch, float[][] out) {
        float calm = (1.0f - 0.30f * crouch) * (1.0f - 0.75f * strike);
        float ampP = MathHelper.lerp(water, MathHelper.lerp(motion, 22.0f, 17.0f), MathHelper.lerp(motion, 34.0f, 28.0f)) * calm;
        float ampY = MathHelper.lerp(water, MathHelper.lerp(motion, 26.0f, 19.0f), MathHelper.lerp(motion, 38.0f, 30.0f)) * calm;
        float k = (float) (Math.PI * 2.0) * MathHelper.lerp(water, 0.75f, 1.05f);
        float spread = 1.0f - 0.14f * crouch;
        float yaw0 = td.yaw0() * MathHelper.lerp(swim, 1.0f, 0.75f) * spread;
        float yaw1 = td.yaw1() * MathHelper.lerp(swim, 1.0f - 0.10f * motion, 0.50f) * spread;
        float breathe = 6.0f * (float) Math.sin(phase * 0.31 + td.phase() * 0.5f);
        float pitch0 = MathHelper.lerp(swim, td.pitch0(), -35.0f);
        float pitch1 = MathHelper.lerp(swim, td.pitch1() - 14.0f * motion - 16.0f * crouch + breathe, -86.0f);
        float curl = td.curl() * (1.0f - swim) * (1.0f - 0.35f * motion);
        if (strike > 0.0f) {
            // Выпад: отросток поднимается над плечом и бьёт вперёд, туда, куда смотрит игрок.
            // Конец уводим чуть в сторону от головы — удар идёт мимо неё, а не сквозь
            float side = Math.signum(td.yaw1()) == 0.0f ? 1.0f : Math.signum(td.yaw1());
            float aim = MathHelper.clamp(172.0f + 0.7f * aimPitch, 130.0f, 225.0f);
            // Центральный хвост бьёт со стороны, иначе он прошёл бы сквозь голову
            boolean center = Math.abs(td.rx()) < 0.02f;
            pitch0 = MathHelper.lerp(strike, pitch0, 58.0f);
            pitch1 = MathHelper.lerp(strike, pitch1, aim);
            yaw0 = MathHelper.lerp(strike, yaw0, center ? side * 34.0f : yaw0 * 0.55f);
            yaw1 = MathHelper.lerp(strike, yaw1, side * (center ? 34.0f : 16.0f));
            curl = MathHelper.lerp(strike, curl, 8.0f);
        }
        float g = Math.max(0.02f, easeOutBack(grow));
        float seg = td.length() * g / (KAG_PTS - 1);
        float deg = (float) (Math.PI / 180.0);
        float x = td.rx(), y = td.ry(), z = td.rz();
        out[0][0] = x; out[0][1] = y; out[0][2] = z;
        for (int i = 0; i < KAG_PTS - 1; i++) {
            float t = (i + 0.5f) / (KAG_PTS - 1);
            float e = t * t * (3.0f - 2.0f * t);
            float hook = MathHelper.clamp((t - 0.5f) / 0.5f, 0.0f, 1.0f);
            hook = hook * hook * (3.0f - 2.0f * hook);
            float env = 0.22f + 0.78f * t;
            double tk = t * k;
            float wP = (float) (Math.sin(phase - tk + td.phase())
                    + 0.35 * Math.sin(phase * 1.87 - tk * 1.6 + td.phase() * 2.3));
            float wY = (float) (Math.sin(phase * 0.83 - tk * 0.92 + td.phase() * 1.7 + 1.1)
                    + 0.30 * Math.sin(phase * 1.53 - tk * 1.4 + td.phase() * 0.7));
            float pitch = (pitch0 + (pitch1 - pitch0) * e + curl * hook + ampP * env * wP) * deg;
            float yaw = (yaw0 + (yaw1 - yaw0) * e + ampY * env * wY) * deg;
            float cp = (float) Math.cos(pitch);
            // В выпаде конец перехлёстывает через плечо вперёд, но остаётся на своей стороне от головы
            float cpx = cp + strike * (Math.abs(cp) - cp);
            x += (float) Math.sin(yaw) * cpx * seg;
            y += (float) Math.sin(pitch) * seg;
            z += (float) Math.cos(yaw) * cp * seg;
            out[i + 1][0] = x; out[i + 1][1] = y; out[i + 1][2] = z;
        }
    }

    /** Система корпуса для кагуне — как у модели игрока, вместе с наклоном в плавании и ползании. */
    private static Matrix4f kaguneFrame(ClientPlayerEntity player, Body body, float tickDelta) {
        MatrixStack local = new MatrixStack();
        float lean = player.getLeaningPitch(tickDelta);
        if (lean > 0.0f) {
            // Повтор PlayerEntityRenderer.setupTransforms: поворот корпуса, наклон вперёд, сдвиг позы плавания
            local.scale(body.scale(), body.scale(), body.scale());
            local.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - body.bodyYaw()));
            float target = player.isTouchingWater() ? -90.0f - player.getPitch(tickDelta) : -90.0f;
            local.multiply(RotationAxis.POSITIVE_X.rotationDegrees(MathHelper.lerp(lean, 0.0f, target)));
            if (player.isInSwimmingPose()) local.translate(0.0f, -1.0f, 0.3f);
            local.translate(0.0f, NECK_Y, 0.0f);
        } else {
            anchorBodyTop(local, new Body(0.0, 0.0, 0.0, body.bodyYaw(), body.headYaw(), body.headPitch(),
                    body.sneak(), body.scale(), body.helmet(), body.chest()));
        }
        return new Matrix4f(local.peek().getPositionMatrix());
    }

    private static void renderKaguneWorld(MatrixStack matrices, ClientPlayerEntity player, Body body, int style,
                                          float grow, float dt, float timeSec, float tickDelta) {
        Tendril[] spec = kaguneSpec(style);
        int n = spec.length;

        // Система корпуса (поворот, присяд, плавание, масштаб) → смещение от ног по осям мира
        Matrix4f bodyM = kaguneFrame(player, body, tickDelta);
        Matrix4f bodyInv = new Matrix4f(bodyM).invert();

        double wx = MathHelper.lerp(tickDelta, player.prevX, player.getX());
        double wy = MathHelper.lerp(tickDelta, player.prevY, player.getY());
        double wz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ());
        boolean reset = !kagHasLast || kagSimStyle != style || kagPos.length != n;
        if (!reset) {
            // Игрок сдвинулся — точки остаются на месте в мире, поэтому отростки тянутся следом
            float sx = (float) (wx - kagLastX), sy = (float) (wy - kagLastY), sz = (float) (wz - kagLastZ);
            if (sx * sx + sy * sy + sz * sz > 16.0f) {
                reset = true;
            } else {
                sx *= KAG_INERTIA_H; sy *= KAG_INERTIA_V; sz *= KAG_INERTIA_H;
                for (int k = 0; k < n; k++) {
                    for (int i = 0; i < KAG_PTS; i++) {
                        kagPos[k][i][0] -= sx; kagPos[k][i][1] -= sy; kagPos[k][i][2] -= sz;
                    }
                }
                // Скорость корпуса (сглаженная): внутреннее трение считается относительно неё,
                // а встречный воздух и вода — относительно мира, поэтому на бегу кончики тянутся назад
                float inv = 1.0f / Math.max(0.004f, dt);
                float k = 1.0f - (float) Math.exp(-12.0f * dt);
                kagBodyVX += (sx * inv - kagBodyVX) * k;
                kagBodyVY += (sy * inv - kagBodyVY) * k;
                kagBodyVZ += (sz * inv - kagBodyVZ) * k;
            }
        }
        kagLastX = wx; kagLastY = wy; kagLastZ = wz;
        kagHasLast = true;

        // Состояние: бег, вода, горизонтальная поза — всё плавно, без щелчков при смене
        float lean = MathHelper.clamp(player.getLeaningPitch(tickDelta), 0.0f, 1.0f);
        float waterT = player.isSubmergedInWater() ? 1.0f : (player.isTouchingWater() ? 0.55f : 0.0f);
        // kagBodyV — скорость корпуса относительно точек (доля от настоящей), отсюда настоящая скорость
        float bvx = kagBodyVX / KAG_INERTIA_H, bvz = kagBodyVZ / KAG_INERTIA_H, bvy = kagBodyVY / KAG_INERTIA_V;
        float vy2 = waterT > 0.0f ? bvy * bvy : 0.0f;
        float speed = (float) Math.sqrt(bvx * bvx + bvz * bvz + vy2);
        if (reset) {
            kagSwim = lean;
            kagWater = waterT;
            kagMotion = 0.0f;
        } else {
            float ke = 1.0f - (float) Math.exp(-3.5f * dt);
            kagSwim += (lean - kagSwim) * (1.0f - (float) Math.exp(-7.0f * dt));
            kagWater += (waterT - kagWater) * ke;
            kagMotion += (MathHelper.clamp(speed / 5.6f, 0.0f, 1.0f) - kagMotion) * ke;
        }
        kagCrouch += ((body.sneak() ? 1.0f : 0.0f) - kagCrouch) * (1.0f - (float) Math.exp(-6.0f * dt));

        // Удар: новый взмах рукой по сущности или в воздух (копание блоков отростки не трогает)
        boolean swing = player.handSwinging;
        int swingTicks = player.handSwingTicks;
        if (swing && (!kagLastSwing || swingTicks < kagLastSwingTicks) && kagStrikeAge > 0.30f && kagSwim < 0.3f) {
            HitResult aimed = MinecraftClient.getInstance().crosshairTarget;
            if (aimed == null || aimed.getType() != HitResult.Type.BLOCK) {
                kagStrikeAge = 0.0f;
                kagStrikeSide = -kagStrikeSide;
            }
        }
        kagLastSwing = swing;
        kagLastSwingTicks = swing ? swingTicks : 0;
        kagStrikeAge = Math.min(10.0f, kagStrikeAge + dt);
        float strikeEnv = kaguneStrikeEnvelope(kagStrikeAge / KAG_STRIKE_TIME);
        float[] strikeW = kaguneStrikeWeights(style, n, kagStrikeSide);

        // Частота волны: в покое медленно «дышат», на бегу живее, в воде — широкие плавные гребки
        float freq = MathHelper.lerp(kagWater, MathHelper.lerp(kagMotion, 1.55f, 2.6f), MathHelper.lerp(kagMotion, 1.1f, 3.2f));
        kagPhase += dt * freq;

        float[][][] targets = new float[n][KAG_PTS][3];
        float[][] rest = new float[KAG_PTS][3];
        Vector3f v = new Vector3f();
        for (int k = 0; k < n; k++) {
            kaguneRestPose(spec[k], kagPhase, grow, kagMotion, kagWater, kagSwim, kagCrouch,
                    strikeEnv * strikeW[k], body.headPitch(), rest);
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
            float floor = player.isOnGround() ? 0.04f : -3.0f;
            float[] boost = new float[n];
            for (int k = 0; k < n; k++) boost[k] = strikeEnv * strikeW[k];
            simulateKagune(targets, bodyInv, bodyM, kaguneParams(style), kagWater, dt, floor, boost);
        }

        matrices.push();
        matrices.translate(body.x(), body.y(), body.z());
        float[] eye = {(float) -body.x(), (float) -body.y(), (float) -body.z()};
        drawKagune(matrices, kagPos, spec, style, grow, timeSec, eye);
        matrices.pop();
    }

    /** Огибающая выпада 0..1: резкий вынос (пик на 28%), короткое удержание и плавный возврат. */
    private static float kaguneStrikeEnvelope(float x) {
        if (x <= 0.0f || x >= 1.0f) return 0.0f;
        if (x < 0.28f) {
            float a = x / 0.28f;
            return a * a * (3.0f - 2.0f * a);
        }
        if (x < 0.42f) return 1.0f;
        float b = (x - 0.42f) / 0.58f;
        return 1.0f - b * b * (3.0f - 2.0f * b);
    }

    /** Кто бьёт: верхние отростки по очереди (остальные подтягиваются следом), осколки — веером, хвост — жалом. */
    private static float[] kaguneStrikeWeights(int style, int n, int side) {
        float[] w = new float[n];
        if (style == 4 || n == 1) {
            java.util.Arrays.fill(w, 1.0f);
        } else if (style == 3) {
            for (int k = 0; k < n; k++) w[k] = k < 2 ? 0.75f : 0.35f;
        } else {
            int main = side > 0 ? 0 : 1;
            for (int k = 0; k < n; k++) w[k] = k == main ? 1.0f : (k < 2 ? 0.12f : 0.22f);
        }
        return w;
    }

    /**
     * Параметры физики по стилю: {жёсткость у корня, жёсткость на кончике, демпфирование ζ,
     * притяжение к позе у корня, на кончике, гравитация, сопротивление воздуха}.
     */
    private static float[] kaguneParams(int style) {
        return switch (style) {
            // Демпфирование близко к критическому: отросток плавно догоняет позу, не пружиня и не дрожа
            case 2 -> new float[]{820f, 70f, 0.80f, 0.62f, 0.28f, 1.2f, 1.0f};    // Двойные: мощные
            case 3 -> new float[]{1300f, 260f, 0.85f, 0.72f, 0.45f, 0.5f, 0.8f};  // Осколки: жёсткие кристаллы
            case 4 -> new float[]{700f, 40f, 0.75f, 0.50f, 0.22f, 2.0f, 1.2f};    // Хвост: тяжёлый, плавный
            default -> new float[]{700f, 50f, 0.80f, 0.56f, 0.26f, 1.0f, 1.1f};   // Ринкаку: гибкие, живые
        };
    }

    /**
     * Цепочка на силах + «следование за лидером» с поправкой скорости (DFTL). Каждая точка тянется к форме
     * позы, приложенной к соседу ближе к корню, — изгиб от поворота корпуса бежит к кончику волной, как у
     * хлыста; длина звеньев не меняется, а поправка скорости гасит дрожь от ограничений. Корень и первое
     * звено закреплены в спине. В воде вместо тяжести — лёгкая плавучесть, сильное сопротивление и мягкая
     * упругость. Точки не заходят в корпус, голову и под ноги.
     */
    private static void simulateKagune(float[][][] targets, Matrix4f bodyInv, Matrix4f bodyM, float[] pr,
                                       float water, float dt, float floor, float[] boost) {
        float soft = MathHelper.lerp(water, 1.0f, 0.55f);
        float kRoot = pr[0] * soft, kTip = pr[1] * soft;
        float zeta = MathHelper.lerp(water, pr[2], 0.34f);
        float absRoot = pr[3], absTip = MathHelper.lerp(water, pr[4], pr[4] * 0.6f);
        float grav = MathHelper.lerp(water, pr[5], -0.45f);
        float drag = MathHelper.lerp(water, pr[6], 5.0f);
        int steps = Math.max(1, Math.min(10, (int) Math.ceil(dt * 200.0f)));
        float h = dt / steps, invH = 1.0f / h;
        float[] bodyV = {kagBodyVX, kagBodyVY, kagBodyVZ};
        float[][] next = new float[KAG_PTS][3];
        float[][] corr = new float[KAG_PTS][3];
        float[] restLen = new float[KAG_PTS];
        float[] kk = new float[KAG_PTS], cc = new float[KAG_PTS], aw = new float[KAG_PTS];
        for (int i = 2; i < KAG_PTS; i++) {
            float t = i / (float) (KAG_PTS - 1);
            kk[i] = MathHelper.lerp((float) Math.pow(t, 0.7), kRoot, kTip);
            cc[i] = 2.0f * zeta * (float) Math.sqrt(kk[i]);
            aw[i] = MathHelper.lerp(t, absRoot, absTip);
        }
        Vector3f tmp = new Vector3f();

        for (int k = 0; k < targets.length; k++) {
            float[][] tg = targets[k], p = kagPos[k], vel = kagVel[k];
            // Выпад: отросток на время удара становится упругим, как хлыст, и догоняет позу быстрее
            float bst = boost == null ? 0.0f : boost[k];
            float kMul = 1.0f + 2.6f * bst;
            float cMul = (float) Math.sqrt(kMul);
            for (int i = 1; i < KAG_PTS; i++) {
                float rx = tg[i][0] - tg[i - 1][0], ry = tg[i][1] - tg[i - 1][1], rz = tg[i][2] - tg[i - 1][2];
                restLen[i] = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
            }
            for (int s = 0; s < steps; s++) {
                for (int i = 0; i < 2; i++) {
                    System.arraycopy(tg[i], 0, p[i], 0, 3);
                    System.arraycopy(tg[i], 0, next[i], 0, 3);
                    System.arraycopy(bodyV, 0, vel[i], 0, 3);
                }
                for (int i = 2; i < KAG_PTS; i++) {
                    for (int a = 0; a < 3; a++) {
                        float shape = p[i - 1][a] + (tg[i][a] - tg[i - 1][a]);
                        float goal = shape + (tg[i][a] - shape) * MathHelper.lerp(bst, aw[i], 0.85f);
                        float acc = kk[i] * kMul * (goal - p[i][a]) - cc[i] * cMul * (vel[i][a] - bodyV[a]) - drag * vel[i][a];
                        if (a == 1) acc -= grav;
                        vel[i][a] += acc * h;
                        next[i][a] = p[i][a] + vel[i][a] * h;
                    }
                }

                // Длина звеньев как у позы: отросток гнётся, но не тянется; поправки запоминаем для DFTL
                for (int i = 2; i < KAG_PTS; i++) {
                    float dx = next[i][0] - next[i - 1][0], dy = next[i][1] - next[i - 1][1], dz = next[i][2] - next[i - 1][2];
                    float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (len < 1e-5f) { corr[i][0] = corr[i][1] = corr[i][2] = 0.0f; continue; }
                    float f = restLen[i] / len;
                    float nx = next[i - 1][0] + dx * f, ny = next[i - 1][1] + dy * f, nz = next[i - 1][2] + dz * f;
                    corr[i][0] = nx - next[i][0]; corr[i][1] = ny - next[i][1]; corr[i][2] = nz - next[i][2];
                    next[i][0] = nx; next[i][1] = ny; next[i][2] = nz;
                }

                // Столкновения: корпус с руками и ногами, голова (в системе тела) и земля под ногами
                for (int i = 2; i < KAG_PTS; i++) {
                    tmp.set(next[i][0], next[i][1], next[i][2]);
                    bodyInv.transformPosition(tmp);
                    boolean hit = pushOutOfBox(tmp, -0.40f, 0.40f, -1.45f, 0.02f, -0.19f, 0.15f);
                    hit |= pushOutOfBox(tmp, -0.27f, 0.27f, 0.0f, 0.52f, -0.27f, 0.27f);
                    if (hit) {
                        bodyM.transformPosition(tmp);
                        next[i][0] = tmp.x; next[i][1] = tmp.y; next[i][2] = tmp.z;
                    }
                    if (next[i][1] < floor) next[i][1] = floor;
                    // Не дальше разумного от своей позы: у корня почти вплотную, к кончику — свободнее
                    float t = i / (float) (KAG_PTS - 1);
                    float maxd = 0.10f + 0.55f * t;
                    float ddx = next[i][0] - tg[i][0], ddy = next[i][1] - tg[i][1], ddz = next[i][2] - tg[i][2];
                    float dd = ddx * ddx + ddy * ddy + ddz * ddz;
                    if (dd > maxd * maxd) {
                        float f = maxd / (float) Math.sqrt(dd);
                        next[i][0] = tg[i][0] + ddx * f; next[i][1] = tg[i][1] + ddy * f; next[i][2] = tg[i][2] + ddz * f;
                    }
                }

                // Скорость по фактическому сдвигу минус поправка следующего звена: цепочка не дрожит
                for (int i = 2; i < KAG_PTS; i++) {
                    for (int a = 0; a < 3; a++) {
                        float vv = (next[i][a] - p[i][a]) * invH;
                        if (i < KAG_PTS - 1) vv -= 0.9f * corr[i + 1][a] * invH;
                        vel[i][a] = vv;
                        p[i][a] = next[i][a];
                    }
                }
            }
        }
    }

    /** Выталкивание точки из коробки по кратчайшей оси; наружу через спину — с приоритетом. */
    private static boolean pushOutOfBox(Vector3f p, float x0, float x1, float y0, float y1, float z0, float z1) {
        if (p.x <= x0 || p.x >= x1 || p.y <= y0 || p.y >= y1 || p.z <= z0 || p.z >= z1) return false;
        float back = (z1 - p.z) * 0.7f, front = p.z - z0;
        float right = x1 - p.x, left = p.x - x0, up = y1 - p.y, down = p.y - y0;
        float m = Math.min(Math.min(back, front), Math.min(Math.min(right, left), Math.min(up, down)));
        if (m == back) p.z = z1;
        else if (m == right) p.x = x1;
        else if (m == left) p.x = x0;
        else if (m == front) p.z = z0;
        else if (m == up) p.y = y1;
        else p.y = y0;
        return true;
    }

    /** Частота «чешуек» вдоль отростка; 0 — гладкий (кристаллы). */
    private static float kaguneBands(int style) {
        return switch (style) {
            case 2 -> 17.0f;
            case 3 -> 0.0f;
            case 4 -> 13.0f;
            default -> 15.0f;
        };
    }

    /** Толщина: наплыв у корня, долгое сужение и чешуйки внахлёст (у переднего края каждая чуть толще). */
    private static float kaguneRadius(int style, float thick, float t, float grow) {
        float g = 0.35f + 0.65f * MathHelper.clamp(grow, 0.0f, 1.0f);
        float bands = kaguneBands(style);
        float bulge = 1.0f;
        if (bands > 0.0f) {
            float sp = t * bands - (float) Math.floor(t * bands);
            bulge = 1.0f + 0.11f * (1.0f - sp) * (1.0f - sp);
        }
        float base = switch (style) {
            case 2 -> (1.0f - 0.80f * (float) Math.pow(t, 1.1)) * (1.0f + 0.32f * (float) Math.exp(-t * 9.0));
            case 3 -> 0.42f * (1.0f - 0.75f * t);
            case 4 -> (1.0f - 0.70f * t) * (1.0f + 0.26f * (float) Math.exp(-t * 8.0));
            default -> (1.0f - 0.84f * (float) Math.pow(t, 0.95)) * (1.0f + 0.36f * (float) Math.exp(-t * 10.0));
        };
        return thick * base * bulge * g + 0.008f;
    }

    /**
     * eye — положение камеры в координатах цепочек (для мягкого контурного света), null — без него (превью).
     */
    private static void drawKagune(MatrixStack matrices, float[][][] chains, Tendril[] spec, int style, float grow,
                                   float timeSec, float[] eye) {
        int col = SnowlessClient.CONFIG.getKaguneColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int sides = Math.max(8, SnowlessClient.CONFIG.getQualitySegments(12));
        Matrix4f m = matrices.peek().getPositionMatrix();
        float bands = kaguneBands(style);

        int n = chains.length;
        float[][][] smooth = new float[n][][];
        float[][] radii = new float[n][];
        for (int k = 0; k < n; k++) {
            smooth[k] = smoothChain(chains[k], 4);
            radii[k] = new float[smooth[k].length];
            for (int j = 0; j < smooth[k].length; j++) {
                float t = j / (float) (smooth[k].length - 1);
                // Живая пульсация: по отростку от корня к кончику бегут мягкие утолщения
                float pulseR = style == 3 ? 1.0f
                        : 1.0f + 0.07f * (float) Math.sin(t * 11.0f - timeSec * 2.6f + spec[k].phase()) * (0.4f + 0.6f * t);
                radii[k][j] = kaguneRadius(style, spec[k].thick(), t, grow) * pulseR;
            }
        }

        // Основной проход: чешуйчатые глянцевые трубки
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        for (int k = 0; k < n; k++) {
            drawKaguneTube(buf, m, smooth[k], radii[k], sides, r, g, b, bands, eye, style != 3);
            if (style == 2 || style == 4) drawKaguneSpines(buf, m, smooth[k], radii[k], r, g, b, bands);
            if (style == 3) drawKaguneShards(buf, m, smooth[k], radii[k], r, g, b, timeSec, k);
            if (style == 4) drawTailBlade(buf, m, smooth[k], radii[k], r, g, b);
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);

        // Аддитивное свечение: оболочка с бегущими от корня импульсами, искры на остриях, «какухо» у корня
        RenderSystem.depthMask(false);
        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BufferBuilder glow = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        float pulse = 0.75f + 0.25f * (float) Math.sin(timeSec * 3.2f);
        for (int k = 0; k < n; k++) {
            float[][] pts = smooth[k];
            drawKaguneGlow(glow, m, pts, radii[k], sides, hiR, hiG, hiB, timeSec, spec[k].phase());
            float[] tipP = pts[pts.length - 1];
            drawOctahedron(glow, m, tipP[0], tipP[1], tipP[2], 0.032f, 0.046f, hiR, hiG, hiB, Math.round(200 * pulse));
            float[] root = pts[0];
            float rr = radii[k][0];
            drawOctahedron(glow, m, root[0], root[1], root[2], rr * 1.25f, rr * 1.4f, hiR, hiG, hiB, Math.round(70 * pulse));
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

    /**
     * Трубка отростка: тёмный корень → насыщенная середина → светлый кончик, чешуйки внахлёст (светлый
     * передний край, тёмный задний), четыре продольных «жилы», мягкий диффуз, узкий блик и контурный свет.
     */
    private static void drawKaguneTube(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii, int sides,
                                       int r, int g, int b, float bands, float[] eye, boolean pointedTip) {
        int count = pts.length;
        float[][][] fr = tubeFrames(pts);
        float[][] tan = fr[0], nor = fr[1], bin = fr[2];
        float lx = 0.30f, ly = 0.86f, lz = 0.41f;
        int dkR = darken(r, 0.28f), dkG = darken(g, 0.28f), dkB = darken(b, 0.28f);
        int hiR = brighten(r, 0.40f), hiG = brighten(g, 0.40f), hiB = brighten(b, 0.40f);
        float[] cosA = new float[sides], sinA = new float[sides], groove = new float[sides];
        for (int s = 0; s < sides; s++) {
            double ang = Math.PI * 2.0 * s / sides;
            cosA[s] = (float) Math.cos(ang);
            sinA[s] = (float) Math.sin(ang);
            groove[s] = 1.0f - 0.20f * (float) Math.pow(Math.abs(Math.cos(ang * 2.0)), 6.0);
        }

        float[][][] ring = new float[count][sides][3];
        int[][][] rc = new int[count][sides][3];
        for (int j = 0; j < count; j++) {
            float t = j / (float) (count - 1);
            float band = 1.0f;
            if (bands > 0.0f) {
                float sp = t * bands - (float) Math.floor(t * bands);
                band = 0.74f + 0.38f * (1.0f - sp);
            }
            float cr = t < 0.55f ? MathHelper.lerp(t / 0.55f, dkR, r) : MathHelper.lerp((t - 0.55f) / 0.45f, r, hiR);
            float cg = t < 0.55f ? MathHelper.lerp(t / 0.55f, dkG, g) : MathHelper.lerp((t - 0.55f) / 0.45f, g, hiG);
            float cb = t < 0.55f ? MathHelper.lerp(t / 0.55f, dkB, b) : MathHelper.lerp((t - 0.55f) / 0.45f, b, hiB);
            for (int s = 0; s < sides; s++) {
                float dx = nor[j][0] * cosA[s] + bin[j][0] * sinA[s];
                float dy = nor[j][1] * cosA[s] + bin[j][1] * sinA[s];
                float dz = nor[j][2] * cosA[s] + bin[j][2] * sinA[s];
                float px = pts[j][0] + dx * radii[j], py = pts[j][1] + dy * radii[j], pz = pts[j][2] + dz * radii[j];
                ring[j][s][0] = px; ring[j][s][1] = py; ring[j][s][2] = pz;
                float dot = dx * lx + dy * ly + dz * lz;
                float shade = (0.30f + 0.70f * Math.max(0.0f, dot * 0.5f + 0.5f)) * band * groove[s];
                float spec = (float) Math.pow(Math.max(0.0f, dot), 16.0) * 0.55f;
                float rim = 0.0f;
                if (eye != null) {
                    float vx = eye[0] - px, vy = eye[1] - py, vz = eye[2] - pz;
                    float vl = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
                    if (vl > 1e-4f) {
                        float ndv = Math.abs(dx * vx + dy * vy + dz * vz) / vl;
                        float f = 1.0f - ndv;
                        rim = f * f * f * 0.75f;
                    }
                }
                rc[j][s][0] = Math.min(255, Math.round(cr * shade + 255 * spec + hiR * rim));
                rc[j][s][1] = Math.min(255, Math.round(cg * shade + 255 * spec + hiG * rim));
                rc[j][s][2] = Math.min(255, Math.round(cb * shade + 255 * spec + hiB * rim));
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
        float len = pointedTip ? radii[last] * 5.0f : radii[last] * 1.3f;
        float[] apex = {pts[last][0] + tan[last][0] * len, pts[last][1] + tan[last][1] * len, pts[last][2] + tan[last][2] * len};
        int[] ac = {brighten(hiR, 0.4f), brighten(hiG, 0.4f), brighten(hiB, 0.4f)};
        for (int s = 0; s < sides; s++) {
            int s1 = (s + 1) % sides;
            tri(buf, m, ring[last][s], rc[last][s], ring[last][s1], rc[last][s1], apex, ac, 250);
        }
    }

    /** Свечение: полупрозрачная оболочка, ярче к кончику, по ней бегут от корня импульсы света. */
    private static void drawKaguneGlow(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii, int sides,
                                       int r, int g, int b, float timeSec, float phase) {
        int count = pts.length;
        float[][][] fr = tubeFrames(pts);
        float[][] nor = fr[1], bin = fr[2];
        float[][] prev = null;
        int prevA = 0;
        for (int j = 0; j < count; j++) {
            float t = j / (float) (count - 1);
            float wave = 0.5f + 0.5f * (float) Math.sin(t * 16.0f - timeSec * 4.2f + phase);
            int a = Math.round(62.0f * (0.12f + 0.88f * t * t) * (0.40f + 0.60f * wave * wave));
            float rad = radii[j] * (1.55f + 0.25f * wave);
            float[][] cur = new float[sides][3];
            for (int s = 0; s < sides; s++) {
                double ang = Math.PI * 2.0 * s / sides;
                float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
                for (int c = 0; c < 3; c++) cur[s][c] = pts[j][c] + (nor[j][c] * cs + bin[j][c] * sn) * rad;
            }
            if (prev != null && (a > 1 || prevA > 1)) {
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

    /** Шипы по хребту: по одному у переднего края каждой чешуйки, наклонены к кончику. */
    private static void drawKaguneSpines(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii,
                                         int r, int g, int b, float bands) {
        int count = pts.length;
        float[][][] fr = tubeFrames(pts);
        int sr = brighten(r, 0.30f), sg = brighten(g, 0.30f), sb = brighten(b, 0.30f);
        for (int j = 3; j < count - 4; j++) {
            float t0 = j / (float) (count - 1) * bands, t1 = (j + 1) / (float) (count - 1) * bands;
            if ((int) Math.floor(t0) == (int) Math.floor(t1)) continue;
            float t = j / (float) (count - 1);
            float rad = radii[j];
            float[] tn = fr[0][j], nn = fr[1][j], bn = fr[2][j];
            float[] axis = {nn[0] * 0.82f + tn[0] * 0.57f, nn[1] * 0.82f + tn[1] * 0.57f, nn[2] * 0.82f + tn[2] * 0.57f};
            if (!normalize(axis)) continue;
            float[] c = {pts[j][0] + nn[0] * rad * 0.8f, pts[j][1] + nn[1] * rad * 0.8f, pts[j][2] + nn[2] * rad * 0.8f};
            drawSpindle(buf, m, c, axis, bn, cross(axis, bn), rad * 0.15f, rad * (1.1f + 0.6f * (1.0f - t)),
                    rad * 0.30f, rad * 0.12f, 0.0f, sr, sg, sb, 250);
        }
    }

    /** Кристаллы-осколки нанизаны на тонкий стержень и медленно поворачиваются вокруг него. */
    private static void drawKaguneShards(BufferBuilder buf, Matrix4f m, float[][] pts, float[] radii,
                                         int r, int g, int b, float timeSec, int seed) {
        float[][][] fr = tubeFrames(pts);
        for (int j = 4; j < pts.length - 1; j += 4) {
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
            PREVIEW_SWORD = 4, PREVIEW_APPLE = 5, PREVIEW_ARMOR = 6;

    private static Body previewBody(float y, float yaw) {
        return new Body(0.0, y, 0.0, yaw, yaw, 0.0f, false, 1.0f, false, false);
    }

    /**
     * Живое 3D-превью варианта в ячейке меню. Матрица уже переведена в центр ячейки,
     * ось Y смотрит вверх, единичный квадрат [-1..1] заполняет ячейку.
     */
    public static void renderGuiPreview(MatrixStack matrices, int slot, int style, float yawDeg) {
        if (SnowlessClient.CONFIG == null) return;
        float timeSec = com.snowless.visual.util.AnimTime.sec();

        // Слоты мечей и яблок пока пустые — новые модели встанут сюда
        if (slot == PREVIEW_SWORD || slot == PREVIEW_APPLE || slot == PREVIEW_ARMOR) return;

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
                        matrices.push();
                        anchorBodyTop(matrices, b);
                        drawCapeMesh(matrices, previewCapeGrid(timeSec), style, timeSec, CAPE_LIGHT_PREVIEW, 1.0f);
                        matrices.pop();
                    }
                }
                case PREVIEW_KAGUNE -> {
                    // Отростки длинные и широкие — сцена мельче, чтобы веер целиком влезал в карточку
                    matrices.scale(0.42f, 0.42f, 0.42f);
                    Body b = previewBody(0.05f - NECK_Y, 180.0f + yawDeg);
                    drawMannequin(matrices, b, true, true, true);
                    if (style > 0) {
                        Tendril[] spec = kaguneSpec(style);
                        float[][][] chains = new float[spec.length][KAG_PTS][3];
                        for (int k = 0; k < spec.length; k++) {
                            kaguneRestPose(spec[k], timeSec * 1.55, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, chains[k]);
                        }
                        matrices.push();
                        anchorBodyTop(matrices, b);
                        drawKagune(matrices, chains, spec, style, 1.0f, timeSec, null);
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