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
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Target ESP.
 * <p>
 * Обновление состояния и объёмные стили рисуются в {@link #render} (AFTER_ENTITIES, с depth-тестом).
 * «Уголки» рисуются отдельно в {@link #renderOverlay} (LAST) — после воды, стекла и частиц,
 * поэтому больше не перекрываются чужими полупрозрачными текстурами.
 */
public final class TargetEspRenderer {
    public static final int STYLE_SPHERES = 0;
    public static final int STYLE_LIGHTNING = 1;
    public static final int STYLE_CRYSTALS = 2;
    public static final int STYLE_STAR = 3;
    public static final int STYLE_CORNERS = 4;
    public static final int STYLE_VORTEX = 5;
    public static final int STYLE_SCANNER = 6;

    private static final int GL_LEQUAL = 0x0203;
    private static final int GL_GREATER = 0x0204;

    private static LivingEntity fadeTarget = null;
    private static float alphaAnim = 0f;
    private static long lastNanos = System.nanoTime();
    private static long previewUntilMs = 0L;

    /** Накопленное время анимации: без скачков (раньше было currentTimeMillis % 100000 -> рывок раз в 100 с) */
    private static double animTime = 0.0;

    /** Плавный перелёт ESP при смене цели: смещение от старой позиции, затухающее к нулю */
    private static float switchOffX, switchOffY, switchOffZ;
    private static float lastDispX, lastDispY, lastDispZ;
    private static boolean hasLastDisp = false;

    /** Сглаженные размеры (при смене цели на моба другого роста не прыгают) */
    private static float smoothH = -1f, smoothR = -1f;

    /** Плавная вспышка урона (hurtTime тиковый -> рывки; здесь непрерывная кривая) */
    private static float hurtFlash = 0f;

    // Кадр, подготовленный в render() для renderOverlay()
    private static boolean overlayReady = false;
    private static float ovCx, ovCy, ovCz, ovRadius, ovH, ovAlpha, ovTime;
    private static int ovR, ovG, ovB;

    // Яркий «белый» оттенок, подкрашенный цветом ESP (чистый белый на снегу выжигал глаза)
    private static int hiR = 255, hiG = 255, hiB = 255;

    // Частицы следа «Сканера» (мировые координаты)
    private static final List<Spark> SPARKS = new ArrayList<>();
    private static final int MAX_SPARKS = 320;
    private static final Random RNG = new Random();
    private static float sparkSpawnAcc = 0f;

    private static final class Spark {
        double x, y, z;
        float vx, vy, vz;
        float age, life, size, seed;
    }

    private TargetEspRenderer() {}

    /** Предпросмотр из меню: показать текущий стиль ESP на своём игроке */
    public static void previewCurrent(long ms) {
        previewUntilMs = System.currentTimeMillis() + ms;
    }

    private static float expK(float rate, float dt) {
        return 1f - (float) Math.exp(-rate * dt);
    }

    private static float smootherStep(float x) {
        x = MathHelper.clamp(x, 0f, 1f);
        return x * x * x * (x * (x * 6f - 15f) + 10f);
    }

    public static void render(WorldRenderContext context) {
        overlayReady = false;
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.targetEsp) {
            alphaAnim = 0f;
            fadeTarget = null;
            hasLastDisp = false;
            SPARKS.clear();
            return;
        }

        long nowNanos = System.nanoTime();
        float dt = MathHelper.clamp((nowNanos - lastNanos) / 1_000_000_000f, 0f, 0.05f);
        lastNanos = nowNanos;
        animTime += dt;
        if (animTime > 7200.0) animTime -= 7200.0; // сброс раз в 2 часа, чтобы float не терял точность

        LivingEntity active = TargetTracker.getEspTarget();
        // Предпросмотр: ESP показывается на самом игроке, пока не истечёт таймер
        if (System.currentTimeMillis() < previewUntilMs) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null && mc.player != null && !mc.player.isRemoved()) active = mc.player;
        }

        boolean switched = false;
        if (active != null && active.isAlive() && !active.isRemoved()) {
            if (fadeTarget != null && fadeTarget != active && alphaAnim > 0.05f) switched = true;
            if (fadeTarget != active) hurtFlash = 0f;
            fadeTarget = active;
            alphaAnim = Math.min(1f, alphaAnim + dt * 4.5f);
        } else {
            alphaAnim = Math.max(0f, alphaAnim - dt * 3.2f);
            if (alphaAnim <= 0.002f) {
                fadeTarget = null;
                hasLastDisp = false;
            }
        }

        MatrixStack matrices = context.matrixStack();
        Matrix4f m = matrices != null ? new Matrix4f(matrices.peek().getPositionMatrix()) : new Matrix4f();
        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);
        int style = SnowlessClient.CONFIG.getTargetEspStyle();
        float glow = SnowlessClient.CONFIG.getTargetEspGlow();

        if (fadeTarget == null || fadeTarget.isRemoved()) {
            // Цели нет, но след сканера должен дорассыпаться
            if (!SPARKS.isEmpty()) {
                updateSparks(dt);
                drawSparksOnly(m, camRight, camUp, cam, glow);
            }
            return;
        }

        float tickDelta = context.tickCounter().getTickDelta(false);
        float feetX = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevX, fadeTarget.getX()) - cam.x);
        float feetY = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevY, fadeTarget.getY()) - cam.y);
        float feetZ = (float) (MathHelper.lerp(tickDelta, fadeTarget.prevZ, fadeTarget.getZ()) - cam.z);

        boolean fresh = !hasLastDisp;
        // Плавный перелёт на новую цель вместо телепорта
        if (switched && hasLastDisp) {
            switchOffX = lastDispX - feetX;
            switchOffY = lastDispY - feetY;
            switchOffZ = lastDispZ - feetZ;
        }
        float decay = 1f - expK(11f, dt);
        switchOffX *= decay;
        switchOffY *= decay;
        switchOffZ *= decay;
        if (!hasLastDisp) { switchOffX = switchOffY = switchOffZ = 0f; }
        feetX += switchOffX;
        feetY += switchOffY;
        feetZ += switchOffZ;
        lastDispX = feetX;
        lastDispY = feetY;
        lastDispZ = feetZ;
        hasLastDisp = true;

        float targetH = Math.max(1.2f, fadeTarget.getHeight());
        float targetR = Math.max(0.62f, fadeTarget.getWidth() * 0.94f);
        if (fresh || smoothH < 0f) { smoothH = targetH; smoothR = targetR; }
        smoothH += (targetH - smoothH) * expK(9f, dt);
        smoothR += (targetR - smoothR) * expK(9f, dt);
        float entH = smoothH;
        float radius = smoothR;

        // Вспышка урона: непрерывная, без тиковой ступеньки
        float hurtNow = fadeTarget.hurtTime > 0
                ? MathHelper.clamp((fadeTarget.hurtTime - tickDelta) / Math.max(1f, fadeTarget.maxHurtTime), 0f, 1f)
                : 0f;
        if (hurtNow > hurtFlash) hurtFlash += (hurtNow - hurtFlash) * expK(30f, dt);
        else hurtFlash += (hurtNow - hurtFlash) * expK(7f, dt);

        float cx = feetX;
        float cy = feetY + entH * 0.52f;
        float cz = feetZ;

        float timeSec = (float) animTime;
        int col = SnowlessClient.CONFIG.getTargetEspColor();
        int cr = (col >> 16) & 0xFF;
        int cg = (col >> 8) & 0xFF;
        int cb = col & 0xFF;
        // Прозрачность ESP из редактора цвета в меню + мягкая кривая появления
        float eased = smootherStep(alphaAnim);
        float effAlpha = eased * (((SnowlessClient.CONFIG.targetEspColor >>> 24) & 0xFF) / 255f);

        // Подсветка: на малом «свечении» почти цвет ESP, на большом — почти белый
        float whiteMix = 0.42f + 0.45f * glow;
        hiR = Math.round(cr + (255 - cr) * whiteMix);
        hiG = Math.round(cg + (255 - cg) * whiteMix);
        hiB = Math.round(cb + (255 - cb) * whiteMix);

        if (style == STYLE_CORNERS) {
            // Рисуется позже, в LAST (renderOverlay)
            overlayReady = true;
            ovCx = cx; ovCy = cy; ovCz = cz;
            ovRadius = radius; ovH = entH; ovAlpha = effAlpha; ovTime = timeSec;
            ovR = cr; ovG = cg; ovB = cb;
            if (!SPARKS.isEmpty()) {
                updateSparks(dt);
                drawSparksOnly(m, camRight, camUp, cam, glow);
            }
            return;
        }

        // Аддитивные стили на ярком фоне (снег, небо) выгорают — приглушаем по «свечению»
        float addAlpha = effAlpha * (0.55f + 0.45f * glow);

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.enableDepthTest();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (style == STYLE_SCANNER) {
                renderScanner(m, camRight, camUp, cam, feetX, feetY, feetZ, entH, radius, timeSec, dt,
                        cr, cg, cb, effAlpha, glow);
            } else {
                additiveBlend();
                BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                if (style == STYLE_SPHERES) {
                    renderDualSpheres(buf, m, camRight, camUp, cx, cy, cz, radius, timeSec, cr, cg, cb, addAlpha);
                } else if (style == STYLE_LIGHTNING) {
                    renderLightningAura(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, addAlpha);
                } else if (style == STYLE_CRYSTALS) {
                    renderPointingCrystals(buf, m, cx, cy, cz, radius, timeSec, cr, cg, cb, addAlpha);
                } else if (style == STYLE_STAR) {
                    renderStarAndAsh(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, addAlpha);
                } else {
                    renderVoidVortex(buf, m, camRight, camUp, feetX, feetY, feetZ, entH, radius, timeSec, cr, cg, cb, addAlpha);
                }
                BuiltBuffer built = buf.endNullable();
                if (built != null) BufferRenderer.drawWithGlobalProgram(built);

                // Если переключили стиль со сканера — дорисовываем рассыпающийся след
                if (!SPARKS.isEmpty()) {
                    updateSparks(dt);
                    renderSparks(m, camRight, camUp, cam, glow, 1f);
                }
            }
        } finally {
            restoreState(prevFog);
        }
    }

    /** Вызывается в WorldRenderEvents.LAST — после воды, стекла, частиц. */
    public static void renderOverlay(WorldRenderContext context) {
        if (!overlayReady) return;
        overlayReady = false;
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.targetEsp) return;

        MatrixStack matrices = context.matrixStack();
        Matrix4f m = matrices != null ? new Matrix4f(matrices.peek().getPositionMatrix()) : new Matrix4f();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f camRight = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0f, 1f, 0f).rotate(camRot);

        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            renderCorners(m, camRight, camUp, ovCx, ovCy, ovCz, ovRadius, ovH, ovTime,
                    ovR, ovG, ovB, ovAlpha, SnowlessClient.CONFIG.getTargetEspGlow());
        } finally {
            RenderSystem.depthFunc(GL_LEQUAL);
            restoreState(prevFog);
        }
    }

    private static void restoreState(Fog prevFog) {
        RenderSystem.enableDepthTest();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderFog(prevFog);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    /** Обычный alpha-blend, не портящий альфу кадра (важно для Fabulous/шейдеров) */
    private static void normalBlend() {
        RenderSystem.blendFuncSeparate(
                GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SrcFactor.ZERO, GlStateManager.DstFactor.ONE);
    }

    /** Аддитивное свечение, альфа кадра не трогается */
    private static void additiveBlend() {
        RenderSystem.blendFuncSeparate(
                GlStateManager.SrcFactor.SRC_ALPHA, GlStateManager.DstFactor.ONE,
                GlStateManager.SrcFactor.ZERO, GlStateManager.DstFactor.ONE);
    }

    // ==================== 0. ДВЕ СФЕРЫ ====================
    private static void renderDualSpheres(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                          float cx, float cy, float cz, float radius, float timeSec,
                                          int cr, int cg, int cb, float alpha) {
        float theta = timeSec * 4.2f;
        float precess = timeSec * 0.85f;
        float tiltA = (float) Math.toRadians(44.0);
        float tiltB = (float) Math.toRadians(-44.0);
        float rollA = (float) Math.toRadians(18.0);
        float rollB = (float) Math.toRadians(-18.0);

        drawGhostComet(buf, m, right, up, cx, cy, cz, radius, theta, tiltA, rollA, precess, cr, cg, cb, alpha);
        drawGhostComet(buf, m, right, up, cx, cy, cz, radius, theta + (float) Math.PI, tiltB, rollB, precess + 0.6f, cr, cg, cb, alpha);
    }

    private static void drawGhostComet(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                       float cx, float cy, float cz, float orbitR,
                                       float headAngle, float tiltX, float tiltZ, float precess,
                                       int cr, int cg, int cb, float alphaMult) {
        int samples = 24;
        float step = 0.095f;
        for (int i = samples - 1; i >= 0; i--) {
            float progress = 1.0f - (float) i / (float) (samples - 1);
            float a = headAngle - i * step;
            Vector3f p = orbitPoint(cx, cy, cz, orbitR, a, tiltX, tiltZ, precess);

            float glowR = (0.07f + 0.25f * progress) * (0.85f + 0.15f * alphaMult);
            int glowA = Math.round(92f * progress * progress * alphaMult);
            drawGlowDisc(buf, m, right, up, p.x, p.y, p.z, glowR, cr, cg, cb, glowA);

            if (progress > 0.2f) {
                float coreT = (progress - 0.2f) / 0.8f;
                float coreR = 0.03f + 0.12f * coreT;
                int coreA = Math.round(145f * coreT * coreT * alphaMult);
                int wr = Math.min(255, cr + (255 - cr) * 3 / 4);
                int wg = Math.min(255, cg + (255 - cg) * 3 / 4);
                int wb = Math.min(255, cb + (255 - cb) * 3 / 4);
                drawGlowDisc(buf, m, right, up, p.x, p.y, p.z, coreR, wr, wg, wb, coreA);
            }
        }
        Vector3f head = orbitPoint(cx, cy, cz, orbitR, headAngle, tiltX, tiltZ, precess);
        drawGlowDisc(buf, m, right, up, head.x, head.y, head.z, 0.34f, cr, cg, cb, Math.round(135f * alphaMult));
        drawGlowDisc(buf, m, right, up, head.x, head.y, head.z, 0.16f, hiR, hiG, hiB, Math.round(235f * alphaMult));
    }

    // ==================== 1. МЯГКИЕ МОЛНИИ (плавные текучие дуги вместо рваных зигзагов) ====================
    private static void renderLightningAura(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                            float fx, float fy, float fz, float h, float radius, float timeSec,
                                            int cr, int cg, int cb, float alpha) {
        int boltCount = 4;
        int steps = 16;
        float wrapR = radius * 0.92f;

        for (int b = 0; b < boltCount; b++) {
            float baseAngle = timeSec * 1.4f + (float) (b * Math.PI * 2.0 / boltCount);
            float dir = (b % 2 == 0) ? 1f : -1f;
            float phase = b * 1.7f;
            float twist = (float) Math.PI * (0.9f + 0.25f * (float) Math.sin(phase));
            float yStart = fy + 0.10f;
            float yEnd = fy + h - 0.06f;

            // Мягкая двойная волна вместо резкого рандома: дуги плавные и текучие
            Vector3f prev = null;
            Vector3f wispPrev = null;
            for (int s = 0; s <= steps; s++) {
                float t = (float) s / steps;
                float a = baseAngle + t * dir * twist;
                float envelope = (float) Math.sin(t * Math.PI); // сходится к концам дуги
                float smoothJitter = (float) Math.sin(t * 5.5f + timeSec * 2.2f + phase) * 0.10f
                        + (float) Math.sin(t * 11.0f - timeSec * 1.4f + phase * 2.0f) * 0.045f;
                float curR = wrapR + smoothJitter * envelope;

                Vector3f cur = new Vector3f(
                        fx + (float) Math.cos(a) * curR,
                        yStart + (yEnd - yStart) * t,
                        fz + (float) Math.sin(a) * curR
                );

                if (prev != null) {
                    // Трёхслойный мягкий луч: широкий ореол -> тело -> тонкое яркое ядро
                    drawBeamSegment(buf, m, prev, cur, 0.075f, cr, cg, cb, Math.round(55f * alpha));
                    drawBeamSegment(buf, m, prev, cur, 0.036f, cr, cg, cb, Math.round(115f * alpha));
                    drawBeamSegment(buf, m, prev, cur, 0.013f, hiR, hiG, hiB, Math.round(195f * alpha));
                }
                prev = cur;

                // Тонкая дуга-искрытка, плавно обвивающая основную
                if (s >= 2 && s <= steps - 2) {
                    float wa = a + dir * 0.5f + (float) Math.sin(t * 7.0f + timeSec * 3.0f + phase) * 0.35f;
                    float wr = wrapR * (0.82f + 0.10f * (float) Math.sin(t * 9.0f - timeSec * 2.4f));
                    Vector3f wCur = new Vector3f(
                            fx + (float) Math.cos(wa) * wr,
                            yStart + (yEnd - yStart) * t + envelope * 0.10f,
                            fz + (float) Math.sin(wa) * wr
                    );
                    if (wispPrev != null) {
                        int wA = Math.round(70f * alpha * envelope);
                        drawBeamSegment(buf, m, wispPrev, wCur, 0.020f, cr, cg, cb, wA);
                        drawBeamSegment(buf, m, wispPrev, wCur, 0.007f, hiR, hiG, hiB, Math.round(140f * alpha * envelope));
                    }
                    wispPrev = wCur;
                }
            }
        }

        // Мягкие светлые искры с плавным мерцанием вместо резких точек
        for (int i = 0; i < 6; i++) {
            float a = timeSec * 1.8f + (float) (i * Math.PI * 2.0 / 6.0);
            float sy = fy + 0.2f + (float) (0.5 + 0.5 * Math.sin(timeSec * 2.6f + i * 2.1f)) * (h - 0.4f);
            float sr = wrapR * (0.88f + 0.10f * (float) Math.sin(timeSec * 3.1f + i));
            float sx = fx + (float) Math.cos(a) * sr;
            float sz = fz + (float) Math.sin(a) * sr;
            float tw = 0.6f + 0.4f * (float) Math.sin(timeSec * 4.0f + i * 1.7f);
            drawGlowDisc(buf, m, right, up, sx, sy, sz, 0.15f, cr, cg, cb, Math.round(105f * tw * alpha));
            drawGlowDisc(buf, m, right, up, sx, sy, sz, 0.055f, hiR, hiG, hiB, Math.round(200f * tw * alpha));
        }
    }

    // ==================== 2. КРИСТАЛЛЫ ОСТРЫМ КОНЦОМ К ИГРОКУ ====================
    private static void renderPointingCrystals(BufferBuilder buf, Matrix4f m,
                                               float cx, float cy, float cz, float radius, float timeSec,
                                               int cr, int cg, int cb, float alpha) {
        float orbitR = radius + 0.34f;
        Vector3f center = new Vector3f(cx, cy, cz);

        int horizCount = 4;
        float horizAngle = timeSec * 2.2f;
        for (int i = 0; i < horizCount; i++) {
            float a = horizAngle + (float) (i * Math.PI * 2.0 / horizCount);
            float bob = (float) Math.sin(timeSec * 3.5f + i * 1.57f) * 0.09f;
            Vector3f pos = new Vector3f(
                    cx + (float) Math.cos(a) * orbitR,
                    cy + bob,
                    cz + (float) Math.sin(a) * orbitR
            );
            drawPointedCrystal(buf, m, pos, center, 0.24f, 0.11f, 0.075f, cr, cg, cb, alpha);
        }

        int diagCount = 4;
        float diagAngle = -timeSec * 2.65f;
        float tilt = (float) Math.toRadians(42.0);
        float precess = timeSec * 0.7f;
        for (int i = 0; i < diagCount; i++) {
            float a = diagAngle + (float) (i * Math.PI * 2.0 / diagCount);
            Vector3f pos = orbitPoint(cx, cy, cz, orbitR + 0.06f, a, tilt, 0f, precess);
            drawPointedCrystal(buf, m, pos, center, 0.22f, 0.10f, 0.068f, cr, cg, cb, alpha);
        }
    }

    private static void drawPointedCrystal(BufferBuilder buf, Matrix4f m, Vector3f pos, Vector3f targetCenter,
                                           float tipLen, float tailLen, float halfWidth,
                                           int cr, int cg, int cb, float alpha) {
        Vector3f dir = new Vector3f(targetCenter).sub(pos);
        if (dir.lengthSquared() < 1e-6f) return;
        dir.normalize();

        Vector3f refUp = Math.abs(dir.y) > 0.92f ? new Vector3f(1f, 0f, 0f) : new Vector3f(0f, 1f, 0f);
        Vector3f u = new Vector3f(dir).cross(refUp).normalize();
        Vector3f v = new Vector3f(dir).cross(u).normalize();

        drawCrystalMesh(buf, m, pos, dir, u, v, tipLen * 1.28f, tailLen * 1.25f, halfWidth * 1.45f,
                cr, cg, cb, Math.round(78f * alpha));
        drawCrystalMesh(buf, m, pos, dir, u, v, tipLen, tailLen, halfWidth,
                cr, cg, cb, Math.round(215f * alpha));
        drawCrystalMesh(buf, m, pos, dir, u, v, tipLen * 0.72f, tailLen * 0.65f, halfWidth * 0.55f,
                hiR, hiG, hiB, Math.round(235f * alpha));
    }

    private static void drawCrystalMesh(BufferBuilder buf, Matrix4f m, Vector3f pos,
                                        Vector3f dir, Vector3f u, Vector3f v,
                                        float tipLen, float tailLen, float w,
                                        int r, int g, int b, int a) {
        if (a <= 1) return;
        Vector3f tip = new Vector3f(pos).fma(tipLen, dir);
        Vector3f tail = new Vector3f(pos).fma(-tailLen, dir);

        Vector3f[] ring = {
                new Vector3f(pos).fma(w, u),
                new Vector3f(pos).fma(w, v),
                new Vector3f(pos).fma(-w, u),
                new Vector3f(pos).fma(-w, v)
        };

        for (int i = 0; i < 4; i++) {
            Vector3f p1 = ring[i];
            Vector3f p2 = ring[(i + 1) & 3];
            float shade = (i % 2 == 0) ? 1.0f : 0.76f;
            int sr = Math.round(r * shade);
            int sg = Math.round(g * shade);
            int sb = Math.round(b * shade);

            buf.vertex(m, tip.x, tip.y, tip.z).color(hiR, hiG, hiB, a);
            buf.vertex(m, p1.x, p1.y, p1.z).color(sr, sg, sb, a);
            buf.vertex(m, p2.x, p2.y, p2.z).color(sr, sg, sb, a);

            buf.vertex(m, tail.x, tail.y, tail.z).color(sr / 2, sg / 2, sb / 2, a / 2);
            buf.vertex(m, p2.x, p2.y, p2.z).color(sr, sg, sb, a);
            buf.vertex(m, p1.x, p1.y, p1.z).color(sr, sg, sb, a);
        }
    }

    // ==================== 3. КРУГ СО ЗВЕЗДОЙ + СПИРАЛЬ ПЕПЛА ====================
    private static void renderStarAndAsh(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                         float fx, float fy, float fz, float h, float radius, float timeSec,
                                         int cr, int cg, int cb, float alpha) {
        float y = fy + 0.04f;
        float ringR = radius + 0.28f;
        float rot = timeSec * 1.15f;

        drawFlatRing(buf, m, fx, y, fz, ringR - 0.055f, ringR + 0.055f, cr, cg, cb, Math.round(145f * alpha), 40);
        drawFlatRing(buf, m, fx, y + 0.004f, fz, ringR - 0.016f, ringR + 0.016f, hiR, hiG, hiB, Math.round(225f * alpha), 40);
        drawFlatRing(buf, m, fx, y, fz, ringR * 0.84f, ringR * 0.88f, cr, cg, cb, Math.round(95f * alpha), 32);

        Vector3f[] starPts = new Vector3f[5];
        float starR = ringR * 0.94f;
        for (int i = 0; i < 5; i++) {
            float a = rot + (float) (i * 2.0 * Math.PI / 5.0);
            starPts[i] = new Vector3f(fx + (float) Math.cos(a) * starR, y + 0.008f, fz + (float) Math.sin(a) * starR);
        }
        for (int i = 0; i < 5; i++) {
            Vector3f a = starPts[i];
            Vector3f b = starPts[(i + 2) % 5];
            drawFlatRibbonLine(buf, m, a, b, 0.048f, cr, cg, cb, Math.round(145f * alpha));
            drawFlatRibbonLine(buf, m, a, b, 0.015f, hiR, hiG, hiB, Math.round(230f * alpha));
        }

        int ashCount = 34;
        for (int i = 0; i < ashCount; i++) {
            float seed = i * 1.6180339f;
            float speed = 0.38f + (i % 5) * 0.07f;
            float progress = (timeSec * speed + seed) % 1.0f;

            float spiralAngle = rot * 1.4f + progress * 6.8f + (float) (i * Math.PI * 2.0 / 6.0);
            float curR = ringR * (0.94f - 0.28f * progress) + (float) Math.sin(progress * 9.0f + seed) * 0.06f;
            float px = fx + (float) Math.cos(spiralAngle) * curR;
            float py = y + progress * (h + 0.35f);
            float pz = fz + (float) Math.sin(spiralAngle) * curR;

            float fade = progress < 0.16f
                    ? (progress / 0.16f)
                    : (progress > 0.70f ? (1.0f - (progress - 0.70f) / 0.30f) : 1.0f);
            float ashSize = (0.045f + (i % 3) * 0.018f) * (1.0f - 0.35f * progress);

            drawGlowDisc(buf, m, right, up, px, py, pz, ashSize * 2.2f, cr, cg, cb, Math.round(115f * fade * alpha));
            drawGlowDisc(buf, m, right, up, px, py, pz, ashSize * 0.85f, hiR, hiG, hiB, Math.round(195f * fade * alpha));
        }
    }


    // ==================== 4. УГОЛКИ (переписаны) ====================
    // Каждый уголок — ОДНА цельная сетка с профилем яркости поперёк линии
    // (прозрачный край -> ореол -> ободок -> ядро -> ободок -> ореол -> край).
    // Слои больше не накладываются друг на друга, поэтому нет ярких швов на стыках
    // и «грязи» при смешивании с водой/стеклом/частицами. Рисуется в LAST:
    // видимая часть — полной яркостью, часть за стенами — полупрозрачным призраком.
    private static void renderCorners(Matrix4f m, Vector3f right, Vector3f up,
                                      float cx, float cy, float cz, float radius, float h, float t,
                                      int cr, int cg, int cb, float alpha, float glow) {
        if (alpha <= 0.003f) return;
        float hurt = hurtFlash;

        // Основной оттенок + мягкий сдвиг в красный при уроне
        int rA = lerpI(cr, 255, hurt * 0.80f);
        int gA = lerpI(cg, 60, hurt * 0.70f);
        int bA = lerpI(cb, 76, hurt * 0.70f);
        // Второй оттенок для чередования уголков — слегка светлее, без кислотности
        int rB = lerpI(rA, 255, 0.22f);
        int gB = lerpI(gA, 255, 0.14f);
        int bB = lerpI(bA, 255, 0.26f);
        int hr = lerpI(hiR, 255, hurt * 0.3f), hg = lerpI(hiG, 235, hurt * 0.3f), hb = lerpI(hiB, 235, hurt * 0.3f);

        // Плоскость уголков выносится к камере на радиус цели: модель (руки, меч, броня)
        // больше не перекрывает их при depth-тесте, а стены — перекрывают.
        float dist = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
        float shift = dist > 0.05f ? Math.min(radius * 1.05f, dist * 0.45f) : 0f;
        float k = dist > 0.05f ? 1f - shift / dist : 1f;
        float pcx = cx * k, pcy = cy * k, pcz = cz * k;
        float planeDist = Math.max(0.05f, dist - shift);

        float appear = 0.78f + 0.22f * smootherStep(alpha);
        float spin = t * 1.55f + (float) Math.sin(t * 0.9f) * 0.32f;
        float breathe = 1.0f + 0.035f * (float) Math.sin(t * 3.1f) + 0.11f * hurt;
        // Рамка компактная (~на четверть меньше прежней), чтобы не закрывала обзор вблизи
        float half = Math.max(0.37f, Math.max(radius * 0.62f, h * 0.22f)) * breathe * appear * k;
        float cornerR = half * 0.30f;
        float armLen = half * 0.40f;

        // Ширины линий привязаны к размеру пикселя на экране -> чёткость на любой дистанции
        float pix = planeDist * 0.00135f;
        float coreW = Math.max(half * 0.050f, pix * 1.4f);
        float aaW = coreW + pix * 1.3f;
        float rimW = Math.max(half * 0.115f, aaW + pix);
        float haloW = Math.max(rimW + pix, Math.min(half * 0.25f, cornerR * 0.92f));
        float bloomW = cornerR * 0.95f;

        // Опорная кривая уголка (квадрант +X +Y): плечо -> дуга -> плечо
        int arcSegs = 10;
        int n = arcSegs + 3;
        float[] px = new float[n], py = new float[n], nx = new float[n], ny = new float[n];
        px[0] = half - cornerR - armLen; py[0] = half; nx[0] = 0f; ny[0] = 1f;
        float arcC = half - cornerR;
        for (int j = 0; j <= arcSegs; j++) {
            float ang = (float) (Math.PI * 0.5 * (1.0 - (double) j / arcSegs));
            float c = (float) Math.cos(ang), s = (float) Math.sin(ang);
            px[1 + j] = arcC + c * cornerR;
            py[1 + j] = arcC + s * cornerR;
            nx[1 + j] = c;
            ny[1 + j] = s;
        }
        px[n - 1] = half; py[n - 1] = half - cornerR - armLen; nx[n - 1] = 1f; ny[n - 1] = 0f;

        float[] radii = {0f, coreW, aaW, rimW, haloW};
        float[] bloomRadii = {0f, coreW, bloomW};

        // Проход 1: видимое. Проход 2: за стенами — призрак 35%.
        for (int pass = 0; pass < 2; pass++) {
            float pa = alpha * (pass == 0 ? 1f : 0.35f);
            if (pass == 0) {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL_LEQUAL);
            } else {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL_GREATER);
            }

            normalBlend();
            BufferBuilder solid = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            for (int q = 0; q < 4; q++) {
                float rot = spin + (float) (q * Math.PI * 0.5);
                Vector3f u = rotatedAxisU(right, up, rot);
                Vector3f v = rotatedAxisV(right, up, rot);
                int r = (q % 2 == 0) ? rA : rB, g = (q % 2 == 0) ? gA : gB, b = (q % 2 == 0) ? bA : bB;
                int[] rr = {hr, hr, r, r, r};
                int[] gg = {hg, hg, g, g, g};
                int[] bb = {hb, hb, b, b, b};
                int[] aa = {
                        Math.round(245f * pa),
                        Math.round(238f * pa),
                        Math.round(200f * pa),
                        Math.round((70f + 60f * glow) * pa),
                        0
                };
                strokeBracket(solid, m, u, v, pcx, pcy, pcz, px, py, nx, ny, n, radii, rr, gg, bb, aa);
            }
            BuiltBuffer sb = solid.endNullable();
            if (sb != null) BufferRenderer.drawWithGlobalProgram(sb);

            // Мягкое неоновое свечение (аддитивно, дозируется ползунком «Свечение»)
            if (glow > 0.02f) {
                additiveBlend();
                BufferBuilder bloom = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
                for (int q = 0; q < 4; q++) {
                    float rot = spin + (float) (q * Math.PI * 0.5);
                    Vector3f u = rotatedAxisU(right, up, rot);
                    Vector3f v = rotatedAxisV(right, up, rot);
                    int r = (q % 2 == 0) ? rA : rB, g = (q % 2 == 0) ? gA : gB, b = (q % 2 == 0) ? bA : bB;
                    int ba = Math.round((40f + 50f * hurt) * glow * pa);
                    strokeBracket(bloom, m, u, v, pcx, pcy, pcz, px, py, nx, ny, n, bloomRadii,
                            new int[]{r, r, r}, new int[]{g, g, g}, new int[]{b, b, b}, new int[]{ba, ba, 0});
                }
                BuiltBuffer bb = bloom.endNullable();
                if (bb != null) BufferRenderer.drawWithGlobalProgram(bb);
            }
        }
        RenderSystem.depthFunc(GL_LEQUAL);
    }

    private static int lerpI(int a, int b, float t) {
        return MathHelper.clamp(Math.round(a + (b - a) * t), 0, 255);
    }

    /**
     * Обводка ломаной в плоскости (u, v) симметричным профилем.
     * radii[0] = 0 — центральная линия, далее растущие полуширины; цвета/альфы заданы на каждой.
     * Края — полукруглые торцы с тем же профилем. Никаких перекрытий внутри одной обводки.
     */
    private static void strokeBracket(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                      float cx, float cy, float cz,
                                      float[] px, float[] py, float[] nx, float[] ny, int n,
                                      float[] radii, int[] rr, int[] gg, int[] bb, int[] aa) {
        int k = radii.length;
        if (aa[0] <= 1 && aa[1] <= 1) return;
        int lines = 2 * k - 1;

        for (int i = 0; i < n - 1; i++) {
            for (int L = 0; L < lines - 1; L++) {
                int j0 = Math.abs(L - (k - 1));
                int j1 = Math.abs(L + 1 - (k - 1));
                float o0 = (L - (k - 1) < 0 ? -1f : 1f) * radii[j0];
                float o1 = (L + 1 - (k - 1) < 0 ? -1f : 1f) * radii[j1];

                float ax = px[i] + nx[i] * o0, ay = py[i] + ny[i] * o0;
                float bx = px[i + 1] + nx[i + 1] * o0, by = py[i + 1] + ny[i + 1] * o0;
                float qx = px[i + 1] + nx[i + 1] * o1, qy = py[i + 1] + ny[i + 1] * o1;
                float dx = px[i] + nx[i] * o1, dy = py[i] + ny[i] * o1;

                putBillboardVert(buf, m, u, v, cx, cy, cz, ax, ay, rr[j0], gg[j0], bb[j0], aa[j0]);
                putBillboardVert(buf, m, u, v, cx, cy, cz, bx, by, rr[j0], gg[j0], bb[j0], aa[j0]);
                putBillboardVert(buf, m, u, v, cx, cy, cz, qx, qy, rr[j1], gg[j1], bb[j1], aa[j1]);

                putBillboardVert(buf, m, u, v, cx, cy, cz, ax, ay, rr[j0], gg[j0], bb[j0], aa[j0]);
                putBillboardVert(buf, m, u, v, cx, cy, cz, qx, qy, rr[j1], gg[j1], bb[j1], aa[j1]);
                putBillboardVert(buf, m, u, v, cx, cy, cz, dx, dy, rr[j1], gg[j1], bb[j1], aa[j1]);
            }
        }

        strokeCap(buf, m, u, v, cx, cy, cz, px[0], py[0], nx[0], ny[0], px[0] - px[1], py[0] - py[1], radii, rr, gg, bb, aa);
        strokeCap(buf, m, u, v, cx, cy, cz, px[n - 1], py[n - 1], nx[n - 1], ny[n - 1],
                px[n - 1] - px[n - 2], py[n - 1] - py[n - 2], radii, rr, gg, bb, aa);
    }

    private static void strokeCap(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                  float cx, float cy, float cz, float ex, float ey, float enx, float eny,
                                  float tx, float ty, float[] radii, int[] rr, int[] gg, int[] bb, int[] aa) {
        float tl = (float) Math.sqrt(tx * tx + ty * ty);
        if (tl < 1e-6f) return;
        tx /= tl; ty /= tl;
        int segs = 10;
        int k = radii.length;
        for (int s = 0; s < segs; s++) {
            float t0 = (float) (Math.PI * s / segs), t1 = (float) (Math.PI * (s + 1) / segs);
            float d0x = enx * (float) Math.cos(t0) + tx * (float) Math.sin(t0);
            float d0y = eny * (float) Math.cos(t0) + ty * (float) Math.sin(t0);
            float d1x = enx * (float) Math.cos(t1) + tx * (float) Math.sin(t1);
            float d1y = eny * (float) Math.cos(t1) + ty * (float) Math.sin(t1);
            for (int j = 0; j < k - 1; j++) {
                float r0 = radii[j], r1 = radii[j + 1];
                if (j == 0) {
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex, ey, rr[0], gg[0], bb[0], aa[0]);
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d0x * r1, ey + d0y * r1, rr[1], gg[1], bb[1], aa[1]);
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d1x * r1, ey + d1y * r1, rr[1], gg[1], bb[1], aa[1]);
                } else {
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d0x * r0, ey + d0y * r0, rr[j], gg[j], bb[j], aa[j]);
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d0x * r1, ey + d0y * r1, rr[j + 1], gg[j + 1], bb[j + 1], aa[j + 1]);
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d1x * r1, ey + d1y * r1, rr[j + 1], gg[j + 1], bb[j + 1], aa[j + 1]);

                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d0x * r0, ey + d0y * r0, rr[j], gg[j], bb[j], aa[j]);
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d1x * r1, ey + d1y * r1, rr[j + 1], gg[j + 1], bb[j + 1], aa[j + 1]);
                    putBillboardVert(buf, m, u, v, cx, cy, cz, ex + d1x * r0, ey + d1y * r0, rr[j], gg[j], bb[j], aa[j]);
                }
            }
        }
    }

    private static Vector3f rotatedAxisU(Vector3f right, Vector3f up, float ang) {
        float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
        return new Vector3f(right.x * cs + up.x * sn, right.y * cs + up.y * sn, right.z * cs + up.z * sn);
    }

    private static Vector3f rotatedAxisV(Vector3f right, Vector3f up, float ang) {
        float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
        return new Vector3f(-right.x * sn + up.x * cs, -right.y * sn + up.y * cs, -right.z * sn + up.z * cs);
    }

    private static void putBillboardVert(BufferBuilder buf, Matrix4f m, Vector3f u, Vector3f v,
                                         float cx, float cy, float cz, float lx, float ly,
                                         int r, int g, int b, int a) {
        buf.vertex(m,
                cx + u.x * lx + v.x * ly,
                cy + u.y * lx + v.y * ly,
                cz + u.z * lx + v.z * ly
        ).color(r, g, b, a);
    }

    // ==================== 6. СКАНЕР ====================
    // Кольцо плавно ходит по оси Y от ног до головы и обратно (косинусная кривая —
    // нулевая скорость в точках разворота), за ним тянется мягкая градиентная вуаль
    // и затухающие «призрачные» кольца, а с кольца осыпаются крошечные искры.
    // Глубина: depth-тест (задняя половина скрыта телом) + затемнение дальней стороны.
    private static final float SCAN_PERIOD = 2.8f;

    private static float scanPhase(float t) {
        return 0.5f - 0.5f * (float) Math.cos(t * (Math.PI * 2.0) / SCAN_PERIOD);
    }

    private static void renderScanner(Matrix4f m, Vector3f right, Vector3f up, Vec3d cam,
                                      float fx, float fy, float fz, float h, float radius,
                                      float t, float dt, int cr, int cg, int cb, float alpha, float glow) {
        float bottom = fy + 0.05f;
        float top = fy + h + 0.05f;
        float span = top - bottom;

        float y = bottom + span * scanPhase(t);
        float vel = span * (float) (Math.PI / SCAN_PERIOD) * (float) Math.sin(t * (Math.PI * 2.0) / SCAN_PERIOD);
        float maxVel = span * (float) (Math.PI / SCAN_PERIOD);
        float speedK = Math.abs(vel) / Math.max(1e-4f, maxVel);
        float dirY = Math.signum(vel);

        float hurt = hurtFlash;
        int r = lerpI(cr, 255, hurt * 0.75f), g = lerpI(cg, 64, hurt * 0.65f), b = lerpI(cb, 80, hurt * 0.65f);

        // Горизонтальное направление на камеру (для затемнения дальней стороны кольца)
        float vxh = -fx, vzh = -fz;
        float vl = (float) Math.sqrt(vxh * vxh + vzh * vzh);
        if (vl < 1e-4f) { vxh = 0f; vzh = 1f; } else { vxh /= vl; vzh /= vl; }

        // ---- Искры: рождаются на кольце в мировых координатах и рассыпаются ----
        if (alpha > 0.05f && fadeTarget != null) {
            sparkSpawnAcc += dt * (28f + 110f * speedK) * (0.55f + 0.45f * glow) * alpha;
            while (sparkSpawnAcc >= 1f && SPARKS.size() < MAX_SPARKS) {
                sparkSpawnAcc -= 1f;
                Spark s = new Spark();
                float ang = RNG.nextFloat() * (float) (Math.PI * 2.0);
                float rr = scanRadius(radius, (y - bottom) / span) * (0.97f + RNG.nextFloat() * 0.06f);
                float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
                s.x = cam.x + fx + cs * rr;
                s.y = cam.y + y + (RNG.nextFloat() - 0.5f) * 0.03f;
                s.z = cam.z + fz + sn * rr;
                float out = 0.04f + RNG.nextFloat() * 0.16f;
                float swirl = (RNG.nextFloat() - 0.5f) * 0.18f;
                s.vx = cs * out - sn * swirl;
                s.vz = sn * out + cs * swirl;
                // след остаётся позади движения кольца
                s.vy = -dirY * (0.05f + RNG.nextFloat() * 0.14f) * (0.4f + speedK) + (RNG.nextFloat() - 0.5f) * 0.04f;
                s.life = 0.45f + RNG.nextFloat() * 0.60f;
                s.size = 0.012f + RNG.nextFloat() * 0.022f;
                s.seed = RNG.nextFloat() * 100f;
                SPARKS.add(s);
            }
            if (sparkSpawnAcc > 1f) sparkSpawnAcc = 1f;
        }
        updateSparks(dt);

        int segs = 56;

        // ---- Проход 1: обычный blend — вуаль, призраки, само кольцо ----
        normalBlend();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);

        // Вуаль: вертикальный градиент от кольца назад по траектории (смуф/motion blur)
        float trailT = 0.11f + 0.07f * speedK;
        float yTrail = bottom + span * scanPhase(t - trailT);
        float veilA = 95f * alpha * (0.35f + 0.65f * speedK);
        if (Math.abs(y - yTrail) > 0.004f && veilA > 1f) {
            float rTop = scanRadius(radius, (y - bottom) / span);
            float rBot = scanRadius(radius, (yTrail - bottom) / span);
            for (int i = 0; i < segs; i++) {
                float a0 = (float) (Math.PI * 2.0 * i / segs), a1 = (float) (Math.PI * 2.0 * (i + 1) / segs);
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                int va0 = Math.round(veilA * depthShade(c0, s0, vxh, vzh));
                int va1 = Math.round(veilA * depthShade(c1, s1, vxh, vzh));
                buf.vertex(m, fx + c0 * rTop, y, fz + s0 * rTop).color(r, g, b, va0);
                buf.vertex(m, fx + c1 * rTop, y, fz + s1 * rTop).color(r, g, b, va1);
                buf.vertex(m, fx + c1 * rBot, yTrail, fz + s1 * rBot).color(r, g, b, 0);

                buf.vertex(m, fx + c0 * rTop, y, fz + s0 * rTop).color(r, g, b, va0);
                buf.vertex(m, fx + c1 * rBot, yTrail, fz + s1 * rBot).color(r, g, b, 0);
                buf.vertex(m, fx + c0 * rBot, yTrail, fz + s0 * rBot).color(r, g, b, 0);
            }
        }

        // Призрачные кольца — эхо прошлых позиций, тоньше и прозрачнее
        for (int gi = 3; gi >= 1; gi--) {
            float gt = t - gi * 0.05f;
            float gy = bottom + span * scanPhase(gt);
            if (Math.abs(gy - y) < 0.01f) continue;
            float ga = alpha * (0.42f - gi * 0.11f) * (0.3f + 0.7f * speedK);
            drawRing(buf, m, fx, gy, fz, scanRadius(radius, (gy - bottom) / span), segs, vxh, vzh,
                    0.018f, r, g, b, r, g, b, Math.round(150f * ga), Math.round(120f * ga));
        }

        // Основное кольцо: мягкий профиль цвет -> светлое ядро -> цвет
        float ringR = scanRadius(radius, (y - bottom) / span);
        drawRing(buf, m, fx, y, fz, ringR, segs, vxh, vzh,
                0.032f, r, g, b, hiR, hiG, hiB, Math.round(215f * alpha), Math.round(245f * alpha));

        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);

        // ---- Проход 2: аддитив — свечение кольца ----
        if (glow > 0.02f) {
            additiveBlend();
            BufferBuilder gb = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
            int ga = Math.round((50f + 40f * hurt) * glow * alpha);
            drawRing(gb, m, fx, y, fz, ringR, segs, vxh, vzh, 0.10f, r, g, b, r, g, b, 0, ga);
            BuiltBuffer gbb = gb.endNullable();
            if (gbb != null) BufferRenderer.drawWithGlobalProgram(gbb);
        }

        // ---- Проход 3: искры ----
        renderSparks(m, right, up, cam, glow, 1f);
    }

    /** Радиус кольца по высоте: чуть шире в середине тела, уже у ног и над головой */
    private static float scanRadius(float radius, float h01) {
        h01 = MathHelper.clamp(h01, 0f, 1f);
        return radius * (0.84f + 0.14f * (float) Math.sin(h01 * Math.PI));
    }

    /** 1.0 на ближней к камере стороне, ~0.4 на дальней — даёт ощущение объёма */
    private static float depthShade(float c, float s, float vxh, float vzh) {
        float front = 0.5f + 0.5f * (c * vxh + s * vzh);
        return 0.40f + 0.60f * front;
    }

    /**
     * Непрерывное кольцо-лента, повёрнутая к камере (без стыков между сегментами).
     * Профиль поперёк: 0 -> edge-цвет (edgeA) -> центр-цвет (centerA) -> edge (edgeA) -> 0.
     */
    private static void drawRing(BufferBuilder buf, Matrix4f m, float cx, float y, float cz, float R, int segs,
                                 float vxh, float vzh, float halfW,
                                 int er, int eg, int eb, int mr, int mg, int mb, int edgeA, int centerA) {
        if (edgeA <= 1 && centerA <= 1) return;
        float[] sx = new float[segs + 1], sy = new float[segs + 1], sz = new float[segs + 1];
        float[] px = new float[segs + 1], pz = new float[segs + 1];
        float[] shade = new float[segs + 1];
        for (int i = 0; i <= segs; i++) {
            float a = (float) (Math.PI * 2.0 * i / segs);
            float c = (float) Math.cos(a), s = (float) Math.sin(a);
            px[i] = cx + c * R;
            pz[i] = cz + s * R;
            shade[i] = depthShade(c, s, vxh, vzh);
            // касательная (-s, 0, c), направление на камеру -p
            float tx = -s, tz = c;
            float vx = -px[i], vy = -y, vz = -pz[i];
            // side = tangent x view
            float ox = 0f * vz - tz * vy;
            float oy = tz * vx - tx * vz;
            float oz = tx * vy - 0f * vx;
            float ol = (float) Math.sqrt(ox * ox + oy * oy + oz * oz);
            if (ol < 1e-5f) { ox = 0f; oy = 1f; oz = 0f; ol = 1f; }
            sx[i] = ox / ol; sy[i] = oy / ol; sz[i] = oz / ol;
        }
        float inner = halfW * 0.38f;
        for (int i = 0; i < segs; i++) {
            int i1 = i + 1;
            float s0 = shade[i], s1 = shade[i1];
            // Полосы: [-W..-inner], [-inner..0], [0..inner], [inner..W]
            float[] offs = {-halfW, -inner, 0f, inner, halfW};
            int[] ar = {er, er, mr, er, er}, ag = {eg, eg, mg, eg, eg}, ab = {eb, eb, mb, eb, eb};
            float[] aa = {0f, edgeA, centerA, edgeA, 0f};
            for (int L = 0; L < 4; L++) {
                float o0 = offs[L], o1 = offs[L + 1];
                int a00 = Math.round(aa[L] * s0), a01 = Math.round(aa[L] * s1);
                int a10 = Math.round(aa[L + 1] * s0), a11 = Math.round(aa[L + 1] * s1);
                buf.vertex(m, px[i] + sx[i] * o0, y + sy[i] * o0, pz[i] + sz[i] * o0).color(ar[L], ag[L], ab[L], a00);
                buf.vertex(m, px[i1] + sx[i1] * o0, y + sy[i1] * o0, pz[i1] + sz[i1] * o0).color(ar[L], ag[L], ab[L], a01);
                buf.vertex(m, px[i1] + sx[i1] * o1, y + sy[i1] * o1, pz[i1] + sz[i1] * o1).color(ar[L + 1], ag[L + 1], ab[L + 1], a11);

                buf.vertex(m, px[i] + sx[i] * o0, y + sy[i] * o0, pz[i] + sz[i] * o0).color(ar[L], ag[L], ab[L], a00);
                buf.vertex(m, px[i1] + sx[i1] * o1, y + sy[i1] * o1, pz[i1] + sz[i1] * o1).color(ar[L + 1], ag[L + 1], ab[L + 1], a11);
                buf.vertex(m, px[i] + sx[i] * o1, y + sy[i] * o1, pz[i] + sz[i] * o1).color(ar[L + 1], ag[L + 1], ab[L + 1], a10);
            }
        }
    }

    private static void updateSparks(float dt) {
        if (SPARKS.isEmpty()) return;
        float drag = (float) Math.exp(-2.4f * dt);
        Iterator<Spark> it = SPARKS.iterator();
        while (it.hasNext()) {
            Spark s = it.next();
            s.age += dt;
            if (s.age >= s.life) { it.remove(); continue; }
            s.vx *= drag; s.vy *= drag; s.vz *= drag;
            s.vy -= 0.10f * dt; // лёгкое осыпание вниз
            s.x += s.vx * dt;
            s.y += s.vy * dt;
            s.z += s.vz * dt;
        }
    }

    private static void renderSparks(Matrix4f m, Vector3f right, Vector3f up, Vec3d cam, float glow, float alphaMul) {
        if (SPARKS.isEmpty()) return;
        int col = SnowlessClient.CONFIG.getTargetEspColor();
        int cr = (col >> 16) & 0xFF, cg = (col >> 8) & 0xFF, cb = col & 0xFF;
        float baseA = (((SnowlessClient.CONFIG.targetEspColor >>> 24) & 0xFF) / 255f) * alphaMul;
        additiveBlend();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        for (Spark s : SPARKS) {
            float k = s.age / s.life;
            // Плавное появление, затем «рассыпание»: уменьшение + мерцание
            float fadeIn = Math.min(1f, s.age / 0.06f);
            float fade = fadeIn * (float) Math.pow(1f - k, 1.6);
            float flicker = 0.72f + 0.28f * (float) Math.sin(s.age * 38f + s.seed);
            float a = fade * flicker * baseA;
            float size = s.size * (1f - 0.65f * k);
            float x = (float) (s.x - cam.x), y = (float) (s.y - cam.y), z = (float) (s.z - cam.z);
            drawGlowDisc(buf, m, right, up, x, y, z, size * 2.6f, cr, cg, cb, Math.round(95f * (0.5f + 0.5f * glow) * a));
            drawGlowDisc(buf, m, right, up, x, y, z, size, hiR, hiG, hiB, Math.round(225f * a));
        }
        BuiltBuffer built = buf.endNullable();
        if (built != null) BufferRenderer.drawWithGlobalProgram(built);
    }

    /** Отдельный вызов, когда активен не «Сканер», а след ещё не догорел */
    private static void drawSparksOnly(Matrix4f m, Vector3f right, Vector3f up, Vec3d cam, float glow) {
        Fog prevFog = RenderSystem.getShaderFog();
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.enableDepthTest();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
            renderSparks(m, right, up, cam, glow, 1f);
        } finally {
            restoreState(prevFog);
        }
    }

    // ==================== 5. ВИХРЬ (мягкие непрерывные ленты) ====================
    // Все линии — сплошные ленты с яркостью в каждой вершине и прозрачными краями:
    // ни одна не появляется рывком и не обрывается — всё проявляется и гаснет по гладкой кривой.
    private static final int STRIP_MAX = 96;
    private static final float[] SX = new float[STRIP_MAX], SY = new float[STRIP_MAX], SZ = new float[STRIP_MAX];
    private static final float[] SW = new float[STRIP_MAX], SA = new float[STRIP_MAX];

    private static void renderVoidVortex(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                          float fx, float fy, float fz, float h, float radius, float timeSec,
                                          int cr, int cg, int cb, float alpha) {
        int wr = Math.min(255, cr + (255 - cr) * 2 / 3);
        int wg = Math.min(255, cg + (255 - cg) * 2 / 3);
        int wb = Math.min(255, cb + (255 - cb) * 2 / 3);
        float centerY = fy + h * 0.5f;
        float ringR = radius + 0.40f;

        // 1. Два наклонных кольца, медленно прецессируют; по каждому бегут две «кометы» с хвостами
        for (int k = 0; k < 2; k++) {
            float sign = k == 0 ? 1f : -1f;
            float prec = timeSec * 0.45f * sign + k * 1.3f;
            float head = timeSec * 2.1f * sign;
            int n = 96;
            for (int i = 0; i < n; i++) {
                float a = (float) (i * Math.PI * 2.0 / (n - 1));
                Vector3f p = vortexRingPoint(0f, 0f, 0f, ringR, a, 0.80f * sign, 0.28f * sign);
                float cp = (float) Math.cos(prec), sp = (float) Math.sin(prec);
                SX[i] = fx + p.x * cp - p.z * sp;
                SY[i] = centerY + p.y;
                SZ[i] = fz + p.x * sp + p.z * cp;
                float c = Math.max(comet(a, head, sign), comet(a, head + (float) Math.PI, sign));
                SA[i] = 0.16f + 0.84f * c;
                SW[i] = 0.030f + 0.040f * c;
            }
            int rr = k == 0 ? cr : wr, rg = k == 0 ? cg : wg, rb = k == 0 ? cb : wb;
            drawSoftStrip(buf, m, n, true, rr, rg, rb, 175f * alpha, 1f);
            drawSoftStrip(buf, m, n, true, hiR, hiG, hiB, 230f * alpha, 0.32f);
        }

        // 2. Три кометы по земле вокруг ног: хвост тает к концу, голова гаснет мягко
        for (int k = 0; k < 3; k++) {
            float headA = timeSec * 1.9f + (float) (k * Math.PI * 2.0 / 3.0);
            int n = 28;
            float sweep = 1.7f;
            for (int i = 0; i < n; i++) {
                float s = i / (float) (n - 1);              // 0 — кончик хвоста, 1 — голова
                float a = headA - sweep * (1f - s);
                float rr = radius + 0.22f + 0.05f * (float) Math.sin(a * 3f + timeSec);
                SX[i] = fx + (float) Math.cos(a) * rr;
                SY[i] = fy + 0.05f;
                SZ[i] = fz + (float) Math.sin(a) * rr;
                float env = (float) Math.pow(s, 1.6) * (1f - smooth01(0.86f, 1f, s));
                SA[i] = env;
                SW[i] = 0.012f + 0.045f * env;
            }
            drawSoftStrip(buf, m, n, false, cr, cg, cb, 170f * alpha, 1f);
            drawSoftStrip(buf, m, n, false, hiR, hiG, hiB, 220f * alpha, 0.35f);
        }

        // 3. Восемь струй, закручивающихся по спирали к ядру. Каждая рождается и гаснет плавно
        int streams = 8, tail = 22;
        for (int k = 0; k < streams; k++) {
            float armBase = (float) (k * Math.PI * 2.0 / streams) + timeSec * 0.9f;
            float life = frac(timeSec * 0.32f + k * 0.37f);
            float lifeEnv = smooth01(0f, 0.18f, life) * (1f - smooth01(0.68f, 1f, life));
            if (lifeEnv <= 0.003f) continue;
            for (int j = 0; j < tail; j++) {
                float q = Math.max(0f, life - j * 0.011f);
                float ang = armBase + q * 4.4f;
                float r = (radius + 0.55f) * (1f - q * 0.86f);
                int idx = tail - 1 - j;                      // от хвоста к голове
                SX[idx] = fx + (float) Math.cos(ang) * r;
                SY[idx] = fy + 0.08f + q * (h + 0.2f);
                SZ[idx] = fz + (float) Math.sin(ang) * r;
                float t = 1f - j / (float) (tail - 1);       // 1 у головы, 0 у хвоста
                float tt = t * t * (3f - 2f * t);
                SA[idx] = lifeEnv * tt * (1f - smooth01(0.93f, 1f, t) * 0.6f);
                SW[idx] = (0.010f + 0.034f * tt) * (1f - q * 0.4f);
            }
            drawSoftStrip(buf, m, tail, false, cr, cg, cb, 160f * alpha, 1f);
            drawSoftStrip(buf, m, tail, false, hiR, hiG, hiB, 215f * alpha, 0.35f);
            // Мягкое свечение на голове струи
            float hx = SX[tail - 1], hy = SY[tail - 1], hz = SZ[tail - 1];
            drawGlowDisc(buf, m, right, up, hx, hy, hz, 0.11f, cr, cg, cb, Math.round(90f * lifeEnv * alpha));
        }

        // 4. Пульсирующее ядро на высоте груди
        float pulse = 0.86f + 0.14f * (float) Math.sin(timeSec * 3.6f);
        float coreY = fy + h * 0.55f;
        drawGlowDisc(buf, m, right, up, fx, coreY, fz, (radius + 0.30f) * pulse, cr, cg, cb, Math.round(95f * alpha));
        drawGlowDisc(buf, m, right, up, fx, coreY, fz, (radius + 0.08f) * pulse, wr, wg, wb, Math.round(150f * alpha));
        drawGlowDisc(buf, m, right, up, fx, coreY, fz, 0.13f * pulse, hiR, hiG, hiB, Math.round(220f * alpha));
    }

    /** Яркость кометы в точке угла a: максимум на голове, экспоненциальный хвост позади, впереди — ноль. */
    private static float comet(float a, float head, float dir) {
        float d = (head - a) * dir;
        d = d - (float) (Math.PI * 2.0) * (float) Math.floor(d / (Math.PI * 2.0));   // 0..2π позади головы
        // Голова нарастает на 0.6 рад, иначе между вершинами кольца она «перескакивает»; 1.75 — нормировка пика к 1
        return Math.min(1f, 1.75f * smooth01(0f, 0.6f, d) * (float) Math.exp(-d));
    }

    private static float smooth01(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static float frac(float x) { return x - (float) Math.floor(x); }

    /**
     * Мягкая лента по точкам SX/SY/SZ с шириной SW и яркостью SA в каждой вершине.
     * Поперёк — от прозрачного края к яркой середине, поэтому линия без углов и ступенек;
     * соседние куски делят вершины, швов и наложений нет.
     */
    private static void drawSoftStrip(BufferBuilder buf, Matrix4f m, int n, boolean closed,
                                      int r, int g, int b, float maxA, float widthMul) {
        if (n < 2) return;
        float pLx = 0, pLy = 0, pLz = 0, pRx = 0, pRy = 0, pRz = 0, pCx = 0, pCy = 0, pCz = 0;
        int pA = 0;
        for (int i = 0; i < n; i++) {
            int i0 = i > 0 ? i - 1 : (closed ? n - 2 : 0);
            int i1 = i < n - 1 ? i + 1 : (closed ? 1 : n - 1);
            float tx = SX[i1] - SX[i0], ty = SY[i1] - SY[i0], tz = SZ[i1] - SZ[i0];
            float vx = -SX[i], vy = -SY[i], vz = -SZ[i];
            float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
            float len = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (len < 1e-6f) { sx = 0f; sy = 1f; sz = 0f; len = 1f; }
            float w = SW[i] * widthMul / len;
            sx *= w; sy *= w; sz *= w;
            float cx = SX[i], cy = SY[i], cz = SZ[i];
            int a = Math.round(MathHelper.clamp(SA[i], 0f, 1f) * maxA);
            if (i > 0 && (a > 1 || pA > 1)) {
                // левая половина: край(0) — середина(a)
                buf.vertex(m, pLx, pLy, pLz).color(r, g, b, 0);
                buf.vertex(m, pCx, pCy, pCz).color(r, g, b, pA);
                buf.vertex(m, cx, cy, cz).color(r, g, b, a);
                buf.vertex(m, pLx, pLy, pLz).color(r, g, b, 0);
                buf.vertex(m, cx, cy, cz).color(r, g, b, a);
                buf.vertex(m, cx + sx, cy + sy, cz + sz).color(r, g, b, 0);
                // правая половина
                buf.vertex(m, pCx, pCy, pCz).color(r, g, b, pA);
                buf.vertex(m, pRx, pRy, pRz).color(r, g, b, 0);
                buf.vertex(m, cx - sx, cy - sy, cz - sz).color(r, g, b, 0);
                buf.vertex(m, pCx, pCy, pCz).color(r, g, b, pA);
                buf.vertex(m, cx - sx, cy - sy, cz - sz).color(r, g, b, 0);
                buf.vertex(m, cx, cy, cz).color(r, g, b, a);
            }
            pLx = cx + sx; pLy = cy + sy; pLz = cz + sz;
            pRx = cx - sx; pRy = cy - sy; pRz = cz - sz;
            pCx = cx; pCy = cy; pCz = cz;
            pA = a;
        }
    }

    private static Vector3f vortexRingPoint(float cx, float cy, float cz, float r, float a, float tiltX, float tiltZ) {
        float lx = (float) Math.cos(a) * r;
        float lz = (float) Math.sin(a) * r;
        float cosX = (float) Math.cos(tiltX), sinX = (float) Math.sin(tiltX);
        float y1 = -lz * sinX;
        float z1 = lz * cosX;
        float cosZ = (float) Math.cos(tiltZ), sinZ = (float) Math.sin(tiltZ);
        float x2 = lx * cosZ - y1 * sinZ;
        float y2 = lx * sinZ + y1 * cosZ;
        return new Vector3f(cx + x2, cy + y2, cz + z1);
    }

    // ==================== ОБЩИЕ ВСПОМОГАТЕЛЬНЫЕ МЕТОДЫ ====================
    private static void drawBeamSegment(BufferBuilder buf, Matrix4f m, Vector3f p1, Vector3f p2,
                                        float halfW, int r, int g, int b, int a) {
        if (a <= 1) return;
        // Без временных векторов: сегментов сотни за кадр
        float tx = p2.x - p1.x, ty = p2.y - p1.y, tz = p2.z - p1.z;
        float tl = tx * tx + ty * ty + tz * tz;
        if (tl < 1e-6f) return;
        // Направление на камеру (камера в начале координат) от середины отрезка
        float vx = -(p1.x + p2.x) * 0.5f, vy = -(p1.y + p2.y) * 0.5f, vz = -(p1.z + p2.z) * 0.5f;
        float sx = ty * vz - tz * vy, sy = tz * vx - tx * vz, sz = tx * vy - ty * vx;
        float sl = sx * sx + sy * sy + sz * sz;
        if (sl < 1e-9f) { sx = 0f; sy = halfW; sz = 0f; }
        else { float k = halfW / (float) Math.sqrt(sl); sx *= k; sy *= k; sz *= k; }

        buf.vertex(m, p1.x + sx, p1.y + sy, p1.z + sz).color(r, g, b, a);
        buf.vertex(m, p1.x - sx, p1.y - sy, p1.z - sz).color(r, g, b, a);
        buf.vertex(m, p2.x - sx, p2.y - sy, p2.z - sz).color(r, g, b, a);

        buf.vertex(m, p1.x + sx, p1.y + sy, p1.z + sz).color(r, g, b, a);
        buf.vertex(m, p2.x - sx, p2.y - sy, p2.z - sz).color(r, g, b, a);
        buf.vertex(m, p2.x + sx, p2.y + sy, p2.z + sz).color(r, g, b, a);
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

    private static void drawFlatRing(BufferBuilder buf, Matrix4f m, float cx, float cy, float cz,
                                     float rIn, float rOut, int r, int g, int b, int a, int segs) {
        if (a <= 1) return;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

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
        if (centerAlpha <= 1) return;
        int segs = 12;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs);
            float a1 = (float) (2.0 * Math.PI * (i + 1) / segs);

            float c0 = (float) Math.cos(a0) * radius, s0 = (float) Math.sin(a0) * radius;
            float c1 = (float) Math.cos(a1) * radius, s1 = (float) Math.sin(a1) * radius;

            float x0 = x + right.x * c0 + up.x * s0;
            float y0 = y + right.y * c0 + up.y * s0;
            float z0 = z + right.z * c0 + up.z * s0;

            float x1 = x + right.x * c1 + up.x * s1;
            float y1 = y + right.y * c1 + up.y * s1;
            float z1 = z + right.z * c1 + up.z * s1;

            buf.vertex(m, x, y, z).color(r, g, b, centerAlpha);
            buf.vertex(m, x0, y0, z0).color(r, g, b, 0);
            buf.vertex(m, x1, y1, z1).color(r, g, b, 0);
        }
    }

    private static Vector3f orbitPoint(float cx, float cy, float cz, float r, float a,
                                       float tiltX, float tiltZ, float precess) {
        float lx = (float) Math.cos(a) * r;
        float ly = (float) Math.sin(a * 2.0f) * 0.14f;
        float lz = (float) Math.sin(a) * r;

        float cosX = (float) Math.cos(tiltX), sinX = (float) Math.sin(tiltX);
        float y1 = ly * cosX - lz * sinX;
        float z1 = ly * sinX + lz * cosX;

        float cosZ = (float) Math.cos(tiltZ), sinZ = (float) Math.sin(tiltZ);
        float x2 = lx * cosZ - y1 * sinZ;
        float y2 = lx * sinZ + y1 * cosZ;

        float cosY = (float) Math.cos(precess), sinY = (float) Math.sin(precess);
        float fx = x2 * cosY - z1 * sinY;
        float fz = x2 * sinY + z1 * cosY;

        return new Vector3f(cx + fx, cy + y2, cz + fz);
    }
}
