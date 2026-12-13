package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.ClickGuiScreen;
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
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Arm;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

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

    // Физика плаща (схема ванильного плаща) и плавная анимация крыльев
    private static long lastNanos = System.nanoTime();
    private static float capePitch = 6.0f, capeRoll = 0.0f, capeWalk = 0.0f;
    private static float capeLagYaw = Float.NaN;
    private static float capeSwayX = 0f;
    private static float wingPhase = 0f, wingFreq = 2.1f, wingAmp = 7.0f, wingSpread = 0f;
    private static long previewUntilMs = 0L;

    private static float approachExp(float cur, float target, float speed, float dt) {
        return cur + (target - cur) * (1.0f - (float) Math.exp(-speed * dt));
    }

    private static float previewPulse() {
        long nowMs = System.currentTimeMillis();
        if (nowMs >= previewUntilMs) return 1.0f;
        float pp = (previewUntilMs - nowMs) / 1000.0f;
        return 1.0f + 0.15f * (float) Math.sin(pp * 13.0f) * MathHelper.clamp(pp, 0.0f, 1.0f);
    }

    // Плащ отстаёт от игрока по capeX/Y/Z, как ванильный; сглаживание убирает дёрганье между тиками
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
        capeWalk = (capeWalk + speed * dt * 38.0f) % (float) (Math.PI * 2000.0);
        lift += MathHelper.sin(capeWalk) * Math.min(1.0f, speed * 6.0f) * 6.0f;

        float target = 6.0f + back * 0.5f + lift + (sneak ? 25.0f : 0.0f);
        capePitch = approachExp(capePitch, target, 16.0f, dt);
        capeRoll = approachExp(capeRoll, side * 0.5f, 12.0f, dt);

        // Инерция поворота: низ плаща слегка отстаёт при развороте, петля остаётся на спине
        if (Float.isNaN(capeLagYaw)) capeLagYaw = bodyYaw;
        capeLagYaw += MathHelper.wrapDegrees(bodyYaw - capeLagYaw) * (1.0f - (float) Math.exp(-6.0f * dt));
        float swayTarget = MathHelper.clamp(MathHelper.wrapDegrees(bodyYaw - capeLagYaw) * 0.006f, -0.14f, 0.14f);
        capeSwayX = approachExp(capeSwayX, swayTarget, 9.0f, dt);
    }

    // Фаза взмаха накапливается, поэтому смена темпа (земля ↔ воздух) идёт плавно, без скачков
    private static void updateWingMotion(ClientPlayerEntity p, float dt) {
        boolean active = p.getVelocity().horizontalLengthSquared() > 0.015 || !p.isOnGround();
        wingFreq = approachExp(wingFreq, active ? 4.8f : 2.1f, 4.0f, dt);
        wingAmp = approachExp(wingAmp, active ? 16.0f : 7.0f, 4.0f, dt);
        wingSpread = approachExp(wingSpread, active ? 1.0f : 0.0f, 3.0f, dt);
        wingPhase = (wingPhase + wingFreq * dt) % (float) (Math.PI * 2.0);
    }

    private static float capeRelPitch(boolean sneak) {
        return Math.max(CAPE_MIN_REL, capePitch - (sneak ? SNEAK_BODY_TILT : 0.0f));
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

        if (client.options.getPerspective().isFirstPerson() && !InspectCamera.isRendering()) return;

        int wingsStyle = SnowlessClient.CONFIG.getWingsStyle();
        int hatStyle = SnowlessClient.CONFIG.getHatStyle();
        int capeStyle = SnowlessClient.CONFIG.getCapeStyle();
        int swordStyle = SnowlessClient.CONFIG.getSwordStyle();
        int appleStyle = SnowlessClient.CONFIG.getAppleStyle();
        boolean kaguneOn = SnowlessClient.CONFIG.kagune;

        boolean inCosmMenu = client.currentScreen instanceof ClickGuiScreen
                && ClickGuiScreen.isCosmeticsTabOpen();
        ItemStack mainHand = player.getMainHandStack();
        boolean showSwordPreview = swordStyle > 0 && (inCosmMenu && ClickGuiScreen.activeCosmeticTab == 3
                || (!inCosmMenu && mainHand.isIn(ItemTags.SWORDS)));
        boolean showApplePreview = appleStyle > 0 && (inCosmMenu && ClickGuiScreen.activeCosmeticTab == 4
                || (!inCosmMenu && (mainHand.isOf(Items.GOLDEN_APPLE) || mainHand.isOf(Items.ENCHANTED_GOLDEN_APPLE))));

        if (wingsStyle == 0 && hatStyle == 0 && capeStyle == 0 && !kaguneOn && !showSwordPreview && !showApplePreview) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY()) - cam.y;
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevBodyYaw, player.bodyYaw);
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, player.prevHeadYaw, player.headYaw);
        float headPitch = MathHelper.lerp(tickDelta, player.prevPitch, player.getPitch());
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        if (player.isInvisible()) return;

        long nowNanos = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (nowNanos - lastNanos) / 1_000_000_000f));
        lastNanos = nowNanos;

        boolean sneak = player.isInSneakingPose();
        updateCapePhysics(player, tickDelta, bodyYaw, sneak, dt);
        updateWingMotion(player, dt);

        // Лёжа, в плавании и в полёте на элитрах модель не вертикальна — аксессуары корпуса не рисуем
        EntityPose pose = player.getPose();
        boolean upright = pose == EntityPose.STANDING || pose == EntityPose.CROUCHING;
        ItemStack chestStack = player.getEquippedStack(EquipmentSlot.CHEST);
        boolean capeOn = capeStyle > 0 && !chestStack.isOf(Items.ELYTRA);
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

            if (upright) {
                if (hatStyle > 0) renderHat(matrices, body, hatStyle, timeSec);
                if (capeOn) renderCape(matrices, player, body, capeStyle, timeSec);
                if (wingsStyle > 0) renderWings(matrices, body, wingsStyle, capeOn, timeSec);
                if (kaguneOn) renderKagune(matrices, player, px, py, pz, bodyYaw, capeSwayX, timeSec);
            }

            if (showSwordPreview || showApplePreview) {
                // Предмет у кисти ведущей руки (с учётом левши, присяда и масштаба игрока)
                int side = player.getMainArm() == Arm.RIGHT ? 1 : -1;
                matrices.push();
                anchorBodyTop(matrices, body);
                matrices.translate(side * 0.32f, -0.62f, -0.16f);
                if (showSwordPreview) {
                    renderCustomSword3D(matrices, true, side);
                } else {
                    renderCustomApple3D(matrices, true, mainHand.isOf(Items.ENCHANTED_GOLDEN_APPLE));
                }
                matrices.pop();
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    // ==================== 1. ШЛЯПЫ (1=China Hat, 2=Нимб, 3=Корона, 4=Рога) ====================
    private static void renderHat(MatrixStack matrices, Body body, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getHatColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        float op = SnowlessClient.CONFIG.getHatOpacity();
        int segs = SnowlessClient.CONFIG.getQualitySegments(36);
        float lift = body.helmet() ? ARMOR_LIFT : 0.0f;

        matrices.push();
        // Все стили крепятся к шее и вращаются вместе с головой (поворот и наклон, присяд, масштаб)
        anchorHead(matrices, body);

        if (style == 2) {
            // 2: Объёмный 3D-нимб (круглое сечение + ореол + 4 орбитальных огонька)
            float hover = (float) Math.sin(timeSec * 2.6f) * 0.028f;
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
    private static void renderCape(MatrixStack matrices, ClientPlayerEntity player, Body body, int style, float timeSec) {
        int col = SnowlessClient.CONFIG.getCapeColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        double speed = player.getVelocity().horizontalLength();
        float waveDeg = (float) Math.sin(timeSec * 3.8f) * (1.5f + (float) speed * 8.0f);
        // Выгиб наружу от спины на скорости: рисунок плаща не проваливается в модель
        float billow = (float) Math.min(0.04, speed * 0.08);
        float swayX = capeSwayX;

        matrices.push();
        // Петля плаща — на задней грани корпуса у шеи (поверх нагрудника, если он надет)
        anchorBodyTop(matrices, body);
        matrices.translate(0.0f, 0.0f, BACK_Z + (body.chest() ? ARMOR_LIFT : 0.0f));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(capeRoll));
        // Угол от спины никогда не меньше CAPE_MIN_REL: плащ не уходит внутрь модели
        // (поворот вокруг X на отрицательный угол отводит низ плаща назад, в +Z)
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-Math.max(CAPE_MIN_REL, capeRelPitch(body.sneak()) + waveDeg)));

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        float halfW = 0.27f;
        float thick = CAPE_THICK;
        float totalLen = CAPE_LEN;
        int rows = 10;

        for (int i = 0; i < rows; i++) {
            float t0 = (float) i / rows;
            float t1 = (float) (i + 1) / rows;
            float y0 = -t0 * totalLen;
            float y1 = -t1 * totalLen;
            // Волна ткани только наружу от спины, чтобы подкладка не заходила в корпус
            float z0 = (0.5f + 0.5f * (float) Math.sin(timeSec * 4.4f - t0 * 3.2f)) * 0.026f * t0;
            float z1 = (0.5f + 0.5f * (float) Math.sin(timeSec * 4.4f - t1 * 3.2f)) * 0.026f * t1;
            // Боковое раскачивание от скорости: низ плаща качается сильнее
            float sx0 = swayX * t0 * t0;
            float sx1 = swayX * t1 * t1;
            // Выгиб внешней поверхности от скорости
            float billow0 = billow * t0;
            float billow1 = billow * t1;

            int[] c0 = capeRowColor(style, r, g, b, t0);
            int[] c1 = capeRowColor(style, r, g, b, t1);

            // Внешняя (задняя) поверхность плаща
            buf.vertex(m, -halfW + sx0, y0, z0 + thick + billow0).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, halfW + sx0, y0, z0 + thick + billow0).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, halfW + sx1, y1, z1 + thick + billow1).color(c1[0], c1[1], c1[2], c1[3]);
            buf.vertex(m, -halfW + sx0, y0, z0 + thick + billow0).color(c0[0], c0[1], c0[2], c0[3]);
            buf.vertex(m, halfW + sx1, y1, z1 + thick + billow1).color(c1[0], c1[1], c1[2], c1[3]);
            buf.vertex(m, -halfW + sx1, y1, z1 + thick + billow1).color(c1[0], c1[1], c1[2], c1[3]);

            // Внутренняя тёмная подкладка (объём со стороны спины)
            int ir0 = darken(c0[0], 0.45f), ig0 = darken(c0[1], 0.45f), ib0 = darken(c0[2], 0.45f);
            int ir1 = darken(c1[0], 0.45f), ig1 = darken(c1[1], 0.45f), ib1 = darken(c1[2], 0.45f);
            buf.vertex(m, -halfW + sx0, y0, z0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, halfW + sx1, y1, z1).color(ir1, ig1, ib1, c1[3]);
            buf.vertex(m, halfW + sx0, y0, z0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, -halfW + sx0, y0, z0).color(ir0, ig0, ib0, c0[3]);
            buf.vertex(m, -halfW + sx1, y1, z1).color(ir1, ig1, ib1, c1[3]);
            buf.vertex(m, halfW + sx1, y1, z1).color(ir1, ig1, ib1, c1[3]);

            // Боковые канты
            int br = (style == 3) ? brighten(r, 0.55f) : brighten(c0[0], 0.25f);
            int bg = (style == 3) ? brighten(g, 0.55f) : brighten(c0[1], 0.25f);
            int bb = (style == 3) ? brighten(b, 0.55f) : brighten(c0[2], 0.25f);
            quad(buf, m, -halfW + sx0, y0, z0, -halfW + sx0, y0, z0 + thick + billow0,
                    -halfW + sx1, y1, z1 + thick + billow1, -halfW + sx1, y1, z1, br, bg, bb, 245);
            quad(buf, m, halfW + sx0, y0, z0 + thick + billow0, halfW + sx0, y0, z0,
                    halfW + sx1, y1, z1, halfW + sx1, y1, z1 + thick + billow1, br, bg, bb, 245);
        }

        // Светлая рамка для Неона + центральная эмблема ромба (выносятся наружу, чтобы не тонули в модели)
        float zMid = thick + billow * 0.42f + 0.010f;
        float midY = -totalLen * 0.42f;
        float midSway = swayX * 0.42f * 0.42f;
        if (style == 3) {
            float fw = 0.024f;
            quad(buf, m, -halfW + midSway, -0.02f, zMid, -halfW + fw + midSway, -0.02f, zMid, -halfW + fw + midSway, -totalLen + 0.02f, zMid, -halfW + midSway, -totalLen + 0.02f, zMid, r, g, b, 245);
            quad(buf, m, halfW - fw + midSway, -0.02f, zMid, halfW + midSway, -0.02f, zMid, halfW + midSway, -totalLen + 0.02f, zMid, halfW - fw + midSway, -totalLen + 0.02f, zMid, r, g, b, 245);
            quad(buf, m, -halfW + midSway, -totalLen + fw, zMid, halfW + midSway, -totalLen + fw, zMid, halfW + midSway, -totalLen, zMid, -halfW + midSway, -totalLen, zMid, r, g, b, 245);
        }
        // Чёткая эмблема в центре плаща
        quad(buf, m, midSway, midY + 0.13f, zMid, 0.10f + midSway, midY, zMid, midSway, midY - 0.13f, zMid, -0.10f + midSway, midY, zMid,
                255, 255, 255, 230);
        quad(buf, m, midSway, midY + 0.07f, zMid + 0.003f, 0.055f + midSway, midY, zMid + 0.003f, midSway, midY - 0.07f, zMid + 0.003f, -0.055f + midSway, midY, zMid + 0.003f,
                r, g, b, 245);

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
    private static void renderWings(MatrixStack matrices, Body body, int style, boolean hasCape, float timeSec) {
        int col = SnowlessClient.CONFIG.getWingsColor();
        float scale = SnowlessClient.CONFIG.getWingsScale();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;

        float flapDeg = (float) Math.sin(wingPhase) * wingAmp;
        float openDeg = -26.0f - wingSpread * 8.0f;

        // Крылья растут из лопаток; с плащом — сидят поверх него с учётом его текущего отклонения
        float back = BACK_Z + (body.chest() ? ARMOR_LIFT : 0.0f);
        if (hasCape) {
            float rel = capeRelPitch(body.sneak()) * MathHelper.RADIANS_PER_DEGREE;
            back += 0.17f * MathHelper.sin(rel) + CAPE_THICK + 0.03f;
        } else {
            back += 0.01f;
        }

        matrices.push();
        anchorBodyTop(matrices, body);
        matrices.translate(0.0f, -0.17f, back);
        matrices.scale(scale, scale, scale);

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();

        for (int side : new int[]{-1, 1}) {
            matrices.push();
            matrices.translate(side * 0.16f, 0.0f, 0.0f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * (openDeg - flapDeg)));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * (flapDeg * 0.16f)));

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
        matrices.pop();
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

    // ==================== 4. КАСТОМНЫЕ 3D-МЕЧИ (ПОЛНАЯ ЗАМЕНА В РУКЕ) ====================
    public static void renderCustomSword3D(MatrixStack matrices, boolean worldMode, int side) {
        if (SnowlessClient.CONFIG == null) return;
        int style = SnowlessClient.CONFIG.getSwordStyle();
        if (style == 0) return;

        int col = SnowlessClient.CONFIG.getSwordColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int hiR = brighten(r, 0.65f), hiG = brighten(g, 0.65f), hiB = brighten(b, 0.65f);
        int steelR = 46, steelG = 52, steelB = 66;
        int gripR = 26, gripG = 28, gripB = 36;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        if (worldMode) {
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-54.0f));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 6.0f));
            matrices.scale(0.88f, 0.88f, 0.88f);
        } else {
            // Естественный PvP-хват в 1-м лице
            matrices.translate(0.0f, -0.05f, -0.04f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * -14.0f));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-24.0f));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 8.0f));
            matrices.scale(0.84f, 0.84f, 0.84f);
        }

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            if (style == 1) {
                // 1: КАТАНА — длинная рукоять, круглая цуба, изогнутый 3D-клинок с цветной режущей кромкой
                drawBox(buf, m, 0f, -0.22f, 0f, 0.022f, 0.14f, 0.026f, gripR, gripG, gripB, 255);
                drawBox(buf, m, 0f, -0.35f, 0f, 0.028f, 0.022f, 0.032f, r, g, b, 255); // навершие
                drawBox(buf, m, 0f, -0.07f, 0f, 0.068f, 0.015f, 0.068f, steelR, steelG, steelB, 255); // цуба

                int segs = 7;
                for (int i = 0; i < segs; i++) {
                    float t0 = (float) i / segs, t1 = (float) (i + 1) / segs;
                    float y0 = -0.055f + t0 * 0.94f, y1 = -0.055f + t1 * 0.94f;
                    float z0 = t0 * t0 * 0.11f, z1 = t1 * t1 * 0.11f;
                    float w0 = 0.044f * (1f - t0 * 0.42f), w1 = 0.044f * (1f - t1 * 0.42f);
                    float th0 = 0.013f * (1f - t0 * 0.5f), th1 = 0.013f * (1f - t1 * 0.5f);

                    // Тёмный обух сзади (+Z), острая цветная кромка спереди (-Z)
                    drawBladeSectionZ(buf, m, y0, y1, z0, z1, w0, w1, th0, th1, steelR, steelG, steelB, hiR, hiG, hiB, r, g, b);
                }

            } else if (style == 2) {
                // 2: КЛЕЙМОР — широкий двуручный меч с крестовиной и кристаллом в центре
                drawBox(buf, m, 0f, -0.20f, 0f, 0.025f, 0.14f, 0.025f, gripR, gripG, gripB, 255);
                drawOctahedron(buf, m, 0f, -0.36f, 0f, 0.042f, 0.048f, r, g, b, 255);
                // Широкая крестовина с загнутыми краями
                drawBox(buf, m, 0f, -0.05f, 0f, 0.032f, 0.026f, 0.175f, steelR, steelG, steelB, 255);
                drawOctahedron(buf, m, 0f, -0.05f, 0f, 0.044f, 0.044f, hiR, hiG, hiB, 255);

                // Широкий 3D-клинок ромбического сечения + остриё
                drawDiamondBlade(buf, m, -0.02f, 0.80f, 0.068f, 0.048f, 0.022f, r, g, b, hiR, hiG, hiB, steelR, steelG, steelB);
                drawDiamondTip(buf, m, 0.80f, 0.98f, 0.048f, 0.016f, hiR, hiG, hiB, r, g, b);

            } else if (style == 3) {
                // 3: КИНЖАЛ — компактный стремительный клинок с двойным лезвием
                drawBox(buf, m, 0f, -0.15f, 0f, 0.022f, 0.10f, 0.022f, gripR, gripG, gripB, 255);
                drawBox(buf, m, 0f, -0.04f, 0f, 0.028f, 0.020f, 0.115f, r, g, b, 255);
                drawDiamondBlade(buf, m, -0.02f, 0.36f, 0.058f, 0.044f, 0.018f, r, g, b, hiR, hiG, hiB, steelR, steelG, steelB);
                drawDiamondTip(buf, m, 0.36f, 0.62f, 0.044f, 0.014f, hiR, hiG, hiB, r, g, b);

            } else {
                // 4: КОСА — длинное древко + изогнутое 3D-лезвие серпа
                drawBox(buf, m, 0f, 0.24f, 0f, 0.020f, 0.58f, 0.020f, gripR, gripG, gripB, 255);
                drawBox(buf, m, 0f, 0.80f, 0f, 0.032f, 0.040f, 0.032f, r, g, b, 255);
                drawBox(buf, m, 0f, -0.32f, 0f, 0.026f, 0.030f, 0.026f, r, g, b, 255);

                // Серповидное 3D-лезвие, направленное вперёд (-Z) и слегка вниз
                float[][] arc = {
                        {0.00f, 0.84f,  0.00f, 0.080f},
                        {0.00f, 0.86f, -0.22f, 0.075f},
                        {0.00f, 0.78f, -0.44f, 0.058f},
                        {0.00f, 0.62f, -0.60f, 0.032f},
                        {0.00f, 0.44f, -0.68f, 0.004f}
                };
                for (int i = 0; i < arc.length - 1; i++) {
                    float[] a = arc[i], c = arc[i + 1];
                    float th = 0.018f * (1f - i * 0.18f);
                    // Верхний обух (сталь) -> нижняя режущая кромка (яркий цвет)
                    quad(buf, m, -th, a[1], a[2], th, a[1], a[2], th, c[1], c[2], -th, c[1], c[2], steelR, steelG, steelB, 255);
                    quad(buf, m, -th, a[1], a[2], 0f, a[1] - a[3], a[2], 0f, c[1] - c[3], c[2], -th, c[1], c[2], r, g, b, 255);
                    quad(buf, m, th, a[1], a[2], th, c[1], c[2], 0f, c[1] - c[3], c[2], 0f, a[1] - a[3], a[2], hiR, hiG, hiB, 255);
                }
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            matrices.pop();
        }
    }

    // ==================== 5. КАСТОМНЫЕ 3D ЗОЛОТЫЕ ЯБЛОКИ (ПОЛНАЯ ЗАМЕНА) ====================
    public static void renderCustomApple3D(MatrixStack matrices, boolean worldMode, boolean enchanted) {
        if (SnowlessClient.CONFIG == null) return;
        int style = SnowlessClient.CONFIG.getAppleStyle();
        if (style == 0) return;

        int col = switch (style) {
            case 2 -> 0xFF2848; // Рубин
            case 3 -> 0x26E88A; // Изумруд
            case 4 -> 0x7A3BFF; // Космос
            default -> SnowlessClient.CONFIG.getAppleColor();
        };
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        int shR = darken(r, 0.52f), shG = darken(g, 0.52f), shB = darken(b, 0.52f);
        float timeSec = (System.currentTimeMillis() % 100000L) / 1000.0f;

        Fog prevFog = RenderSystem.getShaderFog();
        matrices.push();
        if (worldMode) {
            matrices.translate(0.0f, 0.04f, -0.02f);
            matrices.scale(0.85f, 0.85f, 0.85f);
        } else {
            matrices.translate(0.0f, 0.02f, -0.04f);
            matrices.scale(1.08f, 1.08f, 1.08f);
        }
        matrices.multiply(RotationAxis.POSITIVE_Y.rotation(timeSec * 1.4f));

        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            Matrix4f m = matrices.peek().getPositionMatrix();
            BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

            // Профиль настоящего 3D-яблока (впадинки сверху и снизу + пухлые бока)
            float[][] profile = {
                    {0.00f, -0.10f},
                    {0.09f, -0.12f},
                    {0.15f, -0.03f},
                    {0.155f, 0.06f},
                    {0.10f,  0.13f},
                    {0.00f,  0.09f}
            };
            int slices = 10;
            for (int ring = 0; ring < profile.length - 1; ring++) {
                float r0 = profile[ring][0], y0 = profile[ring][1];
                float r1 = profile[ring + 1][0], y1 = profile[ring + 1][1];
                for (int s = 0; s < slices; s++) {
                    float a0 = (float) (2.0 * Math.PI * s / slices);
                    float a1 = (float) (2.0 * Math.PI * (s + 1) / slices);
                    float c0 = (float) Math.cos(a0), sn0 = (float) Math.sin(a0);
                    float c1 = (float) Math.cos(a1), sn1 = (float) Math.sin(a1);

                    float shade = 0.72f + 0.28f * (float) Math.sin(a0 + 0.8f);
                    int cr0 = (ring >= 2) ? Math.round(hiR * shade) : Math.round(shR * shade);
                    int cg0 = (ring >= 2) ? Math.round(hiG * shade) : Math.round(shG * shade);
                    int cb0 = (ring >= 2) ? Math.round(hiB * shade) : Math.round(shB * shade);
                    int cr1 = (ring >= 2) ? Math.round(r * shade) : Math.round(r * shade);
                    int cg1 = (ring >= 2) ? Math.round(g * shade) : Math.round(g * shade);
                    int cb1 = (ring >= 2) ? Math.round(b * shade) : Math.round(b * shade);

                    buf.vertex(m, c0 * r0, y0, sn0 * r0).color(cr0, cg0, cb0, 250);
                    buf.vertex(m, c1 * r0, y0, sn1 * r0).color(cr0, cg0, cb0, 250);
                    buf.vertex(m, c1 * r1, y1, sn1 * r1).color(cr1, cg1, cb1, 250);

                    buf.vertex(m, c0 * r0, y0, sn0 * r0).color(cr0, cg0, cb0, 250);
                    buf.vertex(m, c1 * r1, y1, sn1 * r1).color(cr1, cg1, cb1, 250);
                    buf.vertex(m, c0 * r1, y1, sn0 * r1).color(cr1, cg1, cb1, 250);
                }
            }

            // Веточка и листик сверху
            drawBox(buf, m, 0f, 0.145f, 0f, 0.015f, 0.055f, 0.015f, 92, 62, 38, 255);
            int leafR = (style == 2) ? 255 : 70;
            int leafG = (style == 2) ? 215 : 225;
            int leafB = (style == 2) ? 90 : 120;
            quad(buf, m, 0.01f, 0.16f, 0f, 0.09f, 0.21f, 0.02f, 0.13f, 0.18f, -0.01f, 0.05f, 0.14f, -0.02f, leafR, leafG, leafB, 255);

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);

            // Магический блеск: у зачарованного яблока — бегущий фиолетовый отблеск, кольцо и больше искр
            RenderSystem.depthMask(false);
            RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
            BufferBuilder fx = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            if (enchanted) {
                drawSmoothTorus(fx, m, 0.235f, 0.012f, 200, 120, 255, 210, 20, 4);

                // Отблеск зачарования: светлая полоса бежит снизу вверх по чуть увеличенной оболочке
                float glintY = -0.14f + ((timeSec * 0.55f) % 1.0f) * 0.32f;
                float shell = 1.06f;
                for (int ring = 0; ring < profile.length - 1; ring++) {
                    float r0 = profile[ring][0] * shell, y0 = profile[ring][1] * shell;
                    float r1 = profile[ring + 1][0] * shell, y1 = profile[ring + 1][1] * shell;
                    int a0 = Math.round(150f * (float) Math.exp(-(y0 - glintY) * (y0 - glintY) * 260f));
                    int a1 = Math.round(150f * (float) Math.exp(-(y1 - glintY) * (y1 - glintY) * 260f));
                    if (a0 <= 2 && a1 <= 2) continue;
                    for (int s = 0; s < slices; s++) {
                        float ang0 = (float) (2.0 * Math.PI * s / slices);
                        float ang1 = (float) (2.0 * Math.PI * (s + 1) / slices);
                        float c0 = (float) Math.cos(ang0), sn0 = (float) Math.sin(ang0);
                        float c1 = (float) Math.cos(ang1), sn1 = (float) Math.sin(ang1);

                        fx.vertex(m, c0 * r0, y0, sn0 * r0).color(190, 120, 255, a0);
                        fx.vertex(m, c1 * r0, y0, sn1 * r0).color(190, 120, 255, a0);
                        fx.vertex(m, c1 * r1, y1, sn1 * r1).color(190, 120, 255, a1);

                        fx.vertex(m, c0 * r0, y0, sn0 * r0).color(190, 120, 255, a0);
                        fx.vertex(m, c1 * r1, y1, sn1 * r1).color(190, 120, 255, a1);
                        fx.vertex(m, c0 * r1, y1, sn0 * r1).color(190, 120, 255, a1);
                    }
                }
            } else if (style == 4) {
                drawSmoothTorus(fx, m, 0.22f, 0.012f, hiR, hiG, hiB, 210, 20, 4);
            }
            int sparks = enchanted ? 7 : 4;
            for (int i = 0; i < sparks; i++) {
                float a = timeSec * 2.6f + (float) (i * Math.PI * 2.0 / sparks);
                float sx = (float) Math.cos(a) * 0.21f;
                float sy = (float) Math.sin(timeSec * 3.4f + i * 1.6f) * 0.09f;
                float sz = (float) Math.sin(a) * 0.21f;
                boolean violet = enchanted && (i % 2 == 0);
                drawOctahedron(fx, m, sx, sy, sz, 0.018f, 0.028f, violet ? 210 : 255, violet ? 150 : 255, 255, 220);
            }
            BuiltBuffer fxBuilt = fx.endNullable();
            if (fxBuilt != null) BufferRenderer.drawWithGlobalProgram(fxBuilt);
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            matrices.pop();
        }
    }

    // ==================== 6. КАГУНЁ (Токийский гуль): четыре щупальца из-за спины ====================
    private static void renderKagune(MatrixStack matrices, ClientPlayerEntity player,
                                      double px, double py, double pz,
                                      float capeYaw, float swayX, float timeSec) {
        int col = SnowlessClient.CONFIG.getKaguneColor();
        int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
        int hiR = brighten(r, 0.55f), hiG = brighten(g, 0.55f), hiB = brighten(b, 0.55f);
        int dkR = darken(r, 0.55f), dkG = darken(g, 0.55f), dkB = darken(b, 0.55f);

        float speed = (float) Math.sqrt(player.getVelocity().horizontalLengthSquared());
        float leanF = (float) Math.min(0.30, speed * 0.55); // на бегу щупальца тянутся куда смотрит игрок (-Z)
        float leanL = swayX * 0.9f;                          // боковой наклон от скорости

        matrices.push();
        matrices.translate(px, py + (player.isSneaking() ? 1.02f : 1.26f), pz);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0f - capeYaw));

        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        Matrix4f m = matrices.peek().getPositionMatrix();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        BufferBuilder glowBuf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        // Четыре щупальца: над правым и левым плечами + два из середины спины (не задевают руки)
        float[][] tentacles = {
                { 0.13f,  0.04f, 0.15f,   0.30f,  0.30f, 0.12f,   0.34f,  0.40f, -0.06f,   0.30f,  0.30f, -0.30f, 0.0f, 0.055f },
                {-0.13f,  0.04f, 0.15f,  -0.30f,  0.30f, 0.12f,  -0.34f,  0.40f, -0.06f,  -0.30f,  0.30f, -0.30f, 2.1f, 0.055f },
                { 0.09f, -0.26f, 0.15f,   0.18f, -0.08f, 0.10f,   0.22f,  0.06f, -0.04f,   0.17f,  0.12f, -0.26f, 4.2f, 0.048f },
                {-0.09f, -0.26f, 0.15f,  -0.18f, -0.08f, 0.10f,  -0.22f,  0.06f, -0.04f,  -0.17f,  0.12f, -0.26f, 5.6f, 0.048f }
        };

        int segs = 8;
        float waveAmp = 0.035f + speed * 0.05f;

        for (float[] tn : tentacles) {
            float phase = tn[12];
            float thick = tn[13];
            float[] base = {tn[0], tn[1], tn[2]};
            float[] c1 = {tn[3], tn[4], tn[5]};
            float[] c2 = {tn[6], tn[7], tn[8]};
            float[] tip = {tn[9], tn[10], tn[11]};

            // Кончик следует за направлением взгляда и бега игрока
            tip[2] -= leanF;
            tip[0] += leanL;
            c2[0] += leanL * 0.5f;

            // Толстая база -> тонкий кончик, живая волна вдоль щупальца
            float[] prevPt = null;
            for (int s = 0; s <= segs; s++) {
                float t = (float) s / segs;
                float[] pt = cubicBezier(base, c1, c2, tip, t);
                float wave = (float) Math.sin(timeSec * 3.4f - t * 4.2f + phase) * waveAmp * t;
                float rad = thick * (1.0f - t * 0.86f) + 0.007f;
                float[] curPt = {pt[0] + wave, pt[1] + wave * 0.35f, pt[2] + wave * 0.55f, rad};

                if (prevPt != null) {
                    float t0 = (s - 1) / (float) segs;
                    float t1 = s / (float) segs;
                    drawTaperedTubeSegment(buf, m, prevPt, curPt, 6,
                            Math.round(dkR + (hiR - dkR) * t0),
                            Math.round(dkG + (hiG - dkG) * t0),
                            Math.round(dkB + (hiB - dkB) * t0),
                            Math.round(dkR + (hiR - dkR) * t1),
                            Math.round(dkG + (hiG - dkG) * t1),
                            Math.round(dkB + (hiB - dkB) * t1),
                            250);
                }
                prevPt = curPt;
            }

            // Светящийся кончик щупальца
            drawOctahedron(glowBuf, m, tip[0], tip[1], tip[2], 0.030f, 0.042f, hiR, hiG, hiB, 235);
        }

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);

        RenderSystem.blendFunc(GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE);
        BuiltBuffer glowBuilt = glowBuf.endNullable();
        if (glowBuilt != null) BufferRenderer.drawWithGlobalProgram(glowBuilt);

        matrices.pop();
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
    private static void drawBladeSectionZ(BufferBuilder buf, Matrix4f m, float y0, float y1, float z0, float z1,
                                          float w0, float w1, float th0, float th1,
                                          int backR, int backG, int backB,
                                          int edgeR, int edgeG, int edgeB,
                                          int midR, int midG, int midB) {
        // Левый и правый скос клинка от толстого обуха к острой кромке
        quad(buf, m, -th0, y0, z0 + w0 * 0.5f, 0f, y0, z0 - w0, 0f, y1, z1 - w1, -th1, y1, z1 + w1 * 0.5f, midR, midG, midB, 255);
        quad(buf, m, th0, y0, z0 + w0 * 0.5f, th1, y1, z1 + w1 * 0.5f, 0f, y1, z1 - w1, 0f, y0, z0 - w0, edgeR, edgeG, edgeB, 255);
        quad(buf, m, -th0, y0, z0 + w0 * 0.5f, th0, y0, z0 + w0 * 0.5f, th1, y1, z1 + w1 * 0.5f, -th1, y1, z1 + w1 * 0.5f, backR, backG, backB, 255);
    }

    private static void drawDiamondBlade(BufferBuilder buf, Matrix4f m, float y0, float y1, float w0, float w1, float th,
                                         int r, int g, int b, int hiR, int hiG, int hiB, int shR, int shG, int shB) {
        quad(buf, m, 0f, y0, -w0, th, y0, 0f, th * 0.8f, y1, 0f, 0f, y1, -w1, hiR, hiG, hiB, 255);
        quad(buf, m, th, y0, 0f, 0f, y0, w0, 0f, y1, w1, th * 0.8f, y1, 0f, r, g, b, 255);
        quad(buf, m, 0f, y0, w0, -th, y0, 0f, -th * 0.8f, y1, 0f, 0f, y1, w1, shR, shG, shB, 255);
        quad(buf, m, -th, y0, 0f, 0f, y0, -w0, 0f, y1, -w1, -th * 0.8f, y1, 0f, r, g, b, 255);
    }

    private static void drawDiamondTip(BufferBuilder buf, Matrix4f m, float y0, float y1, float w, float th,
                                       int hiR, int hiG, int hiB, int r, int g, int b) {
        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, 0f, y0, -w).color(hiR, hiG, hiB, 255);
        buf.vertex(m, th, y0, 0f).color(r, g, b, 255);

        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, th, y0, 0f).color(r, g, b, 255);
        buf.vertex(m, 0f, y0, w).color(hiR, hiG, hiB, 255);

        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, 0f, y0, w).color(hiR, hiG, hiB, 255);
        buf.vertex(m, -th, y0, 0f).color(r, g, b, 255);

        buf.vertex(m, 0f, y1, 0f).color(255, 255, 255, 255);
        buf.vertex(m, -th, y0, 0f).color(r, g, b, 255);
        buf.vertex(m, 0f, y0, -w).color(hiR, hiG, hiB, 255);
    }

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