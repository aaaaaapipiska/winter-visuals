package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.TargetTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.LivingEntity;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class HudRenderer {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static LivingEntity lastTarget = null;
    private static float targetAlpha = 0f;
    private static float smoothHp = 1f;
    private static float damageLagHp = 1f;
    private static float smoothAbs = 0f;
    private static long lastNanos = System.nanoTime();

    private HudRenderer() {}

    public static void render(DrawContext context, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        TextRenderer tr = client.textRenderer;
        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;

        // Вкладка Impact Mode слева сверху (сворачивается, когда не открыт курсор)
        if (SnowlessClient.CONFIG.impactOverlayHud && !(client.currentScreen instanceof ImpactOverlayScreen)) {
            renderImpactTopLeftBadge(context, tr, accent);
        }

        if (!SnowlessClient.CONFIG.hud) return;

        renderTopBar(context, tr, client, sw, accent);
        renderLeftTargetHud(context, tr, client, sh, dt, accent);
    }

    private static void renderImpactTopLeftBadge(DrawContext context, TextRenderer tr, int accent) {
        boolean on = ImpactModeController.isEnabled();
        boolean tracking = ImpactModeController.isTracking();
        int accentBright = GlassUi.brighten(accent, 0.32f);

        String title = "Impact Mode";
        String status = ImpactModeController.getStatusLabel();
        String keys = "[" + SnowlessClient.getKeyDisplayName(SnowlessClient.CONFIG.keyCursor) + "] настройки";

        float x = 8f;
        float y = 8f;
        float w = 132f;
        float h = 28f;

        GlassUi.drawRoundedGradient(context, x, y, w, h, 6.5f, 0xCC0D1017, 0xD8090B10);
        GlassUi.drawRoundedOutline(context, x, y, w, h, 6.5f, 0.85f,
                tracking ? (0xCC000000 | accentBright) : (on ? (0x66000000 | accent) : 0x26FFFFFF));

        int dotCol = tracking ? (0xFF000000 | accentBright) : (on ? 0xFFFFD452 : 0xFF5D6678);
        if (on) {
            GlassUi.drawGlowCircle(context, x + 10.5f, y + 10.5f, 5.5f, tracking ? (0x4A000000 | accent) : 0x36FFD452);
        }
        GlassUi.drawCircle(context, x + 10.5f, y + 10.5f, 2.3f, dotCol);

        GlassUi.drawText(context, tr, title, x + 17f, y + 7.2f, 0xFFF2F6FC, 0.72f);

        float stW = GlassUi.getTextWidth(tr, status, 0.60f);
        float pillW = stW + 8f;
        float pillX = x + w - pillW - 6f;
        GlassUi.drawRoundedRect(context, pillX, y + 5.8f, pillW, 10f, 3.2f,
                tracking ? (0x44000000 | accent) : 0x441B202C);
        GlassUi.drawText(context, tr, status, pillX + 4f, y + 8.0f,
                tracking ? 0xFFFFFFFF : (on ? 0xFFFFE184 : 0xFF8C96A8), 0.60f);

        String targetName = ImpactModeController.getLockedTargetName();
        String sub = !targetName.isEmpty() ? ("Цель: " + targetName) : keys;
        if (sub.length() > 21) sub = sub.substring(0, 21);
        GlassUi.drawText(context, tr, sub, x + 17f, y + 17.5f, 0xFF94A0B6, 0.58f);
    }

    private static void renderTopBar(DrawContext context, TextRenderer tr, MinecraftClient client, int sw, int accent) {
        String timeStr = LocalTime.now().format(TIME_FMT);
        String fpsStr = client.getCurrentFps() + " fps";
        String text = timeStr + "  •  Snowless  •  " + fpsStr;

        float textW = GlassUi.getTextWidth(tr, text, 0.80f);
        float pillW = textW + 20f;
        float pillH = 16f;
        float x = (sw - pillW) * 0.5f;
        float y = 6f;

        GlassUi.drawRoundedRect(context, x, y, pillW, pillH, 5f, 0xCC0D0F14);
        GlassUi.drawRoundedOutline(context, x, y, pillW, pillH, 5f, 0.9f, 0x70000000 | accent);
        GlassUi.drawText(context, tr, text, x + 10f, y + 4.5f, 0xFFEAEFF7, 0.80f);
    }

    // Левый край, чуть выше вертикальной середины экрана
    private static void renderLeftTargetHud(
            DrawContext context, TextRenderer tr, MinecraftClient client,
            int sh, float dt, int accent
    ) {
        LivingEntity active = TargetTracker.getTarget();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            if (lastTarget != active) {
                float initRatio = getHpRatio(active);
                smoothHp = initRatio;
                damageLagHp = initRatio;
                smoothAbs = getAbsRatio(active);
            }
            lastTarget = active;
            targetAlpha = Math.min(1f, targetAlpha + dt * 10.0f);
        } else {
            targetAlpha = Math.max(0f, targetAlpha - dt * 6.5f);
            if (targetAlpha <= 0.01f) {
                lastTarget = null;
                return;
            }
        }

        if (lastTarget == null || client.player == null) return;

        float targetRatio = getHpRatio(lastTarget);
        float targetAbsRatio = getAbsRatio(lastTarget);
        smoothHp = GlassUi.smooth(smoothHp, targetRatio, 14.0f, dt);
        smoothAbs = GlassUi.smooth(smoothAbs, targetAbsRatio, 12.0f, dt);
        if (damageLagHp < smoothHp) {
            damageLagHp = smoothHp;
        } else {
            damageLagHp = GlassUi.smooth(damageLagHp, smoothHp, 4.2f, dt);
        }

        float ease = GlassUi.easeOutCubic(targetAlpha);
        int accentBright = GlassUi.brighten(accent, 0.34f);
        int accentDark = GlassUi.darken(accent, 0.58f);

        float cardW = 148f;
        float cardH = 42f;
        float x = 10f - (1f - ease) * 16f;
        float y = Math.max(46f, sh * 0.41f - cardH * 0.5f);

        // Корпус карточки
        GlassUi.drawSoftShadow(context, x, y, cardW, cardH, 8.5f, 7f, GlassUi.applyAlpha(0x70000000, ease));
        GlassUi.drawRoundedGradient(context, x, y, cardW, cardH, 8.5f,
                GlassUi.applyAlpha(0xE20C0F16, ease),
                GlassUi.applyAlpha(0xEC080A10, ease));
        GlassUi.drawGlowCircle(context, x + 22f, y + cardH * 0.5f, 26f,
                GlassUi.applyAlpha(0x1E000000 | accent, ease));
        GlassUi.drawRoundedOutline(context, x, y, cardW, cardH, 8.5f, 0.85f,
                GlassUi.applyAlpha(0x48000000 | accentBright, ease));
        GlassUi.drawTopHighlight(context, x, y, cardW, 8.5f, GlassUi.applyAlpha(0x28FFFFFF, ease));

        // Вертикальный акцентный индикатор слева
        GlassUi.drawRoundedGradient(context, x + 2.5f, y + 7f, 2.2f, cardH - 14f, 1.1f,
                GlassUi.applyAlpha(0xFF000000 | accentBright, ease),
                GlassUi.applyAlpha(0xFF000000 | accent, ease));

        // Аватар цели
        int headSize = 26;
        float headX = x + 9f;
        float headY = y + (cardH - headSize) * 0.5f;
        GlassUi.drawRoundedRect(context, headX - 1.2f, headY - 1.2f, headSize + 2.4f, headSize + 2.4f, 4.5f,
                GlassUi.applyAlpha(0xFF171B26, ease));
        GlassUi.drawRoundedOutline(context, headX - 1.2f, headY - 1.2f, headSize + 2.4f, headSize + 2.4f, 4.5f, 0.7f,
                GlassUi.applyAlpha(0x28FFFFFF, ease));

        String rawName = lastTarget.getName().getString();
        if (rawName.length() > 13) rawName = rawName.substring(0, 13);

        if (lastTarget instanceof AbstractClientPlayerEntity targetPlayer) {
            PlayerSkinDrawer.draw(context, targetPlayer.getSkinTextures(), Math.round(headX), Math.round(headY), headSize);
            if (lastTarget.hurtTime > 0) {
                float hurtAlpha = (lastTarget.hurtTime / 10.0f) * 0.48f * ease;
                GlassUi.drawRoundedRect(context, headX, headY, headSize, headSize, 2.5f,
                        GlassUi.applyAlpha(0xFFFF2438, hurtAlpha));
            }
        } else {
            String initial = rawName.isEmpty() ? "?" : rawName.substring(0, 1).toUpperCase(Locale.ROOT);
            float iw = GlassUi.getTextWidth(tr, initial, 1.05f);
            GlassUi.drawText(context, tr, initial, headX + (headSize - iw) * 0.5f, headY + 8.5f,
                    GlassUi.applyAlpha(0xFFF2F6FC, ease), 1.05f);
        }

        // Текстовый блок справа от головы
        float infoX = headX + headSize + 7.5f;
        float barW = cardW - (infoX - x) - 8f;

        // Верхняя строка: имя + бейдж WIN/LOSE
        GlassUi.drawText(context, tr, rawName, infoX, y + 6.5f, GlassUi.applyAlpha(0xFFF6F9FF, ease), 0.78f);

        float myTotal = client.player.getHealth() + client.player.getAbsorptionAmount();
        float targetHp = Math.max(0f, lastTarget.getHealth());
        float targetAbs = Math.max(0f, lastTarget.getAbsorptionAmount());
        float targetTotal = targetHp + targetAbs;

        boolean winning = myTotal >= targetTotal;
        String tag = winning ? "WIN" : "LOSE";
        int tagRgb = winning ? 0x35F5BE : 0xFF4567;
        float tagW = GlassUi.getTextWidth(tr, tag, 0.56f);
        float pillW = tagW + 7f;
        float pillX = x + cardW - pillW - 7.5f;
        GlassUi.drawRoundedRect(context, pillX, y + 5.8f, pillW, 9.5f, 3.0f,
                GlassUi.applyAlpha(0x34000000 | tagRgb, ease));
        GlassUi.drawText(context, tr, tag, pillX + 3.5f, y + 7.9f,
                GlassUi.applyAlpha(0xFF000000 | tagRgb, ease), 0.56f);

        // Средняя строка: HP (+ поглощение) слева и дистанция справа
        String hpText = String.format(Locale.US, "%.1f HP", targetHp);
        GlassUi.drawText(context, tr, hpText, infoX, y + 17.5f, GlassUi.applyAlpha(0xFFD2DCEC, ease), 0.66f);

        if (targetAbs > 0.1f) {
            float hpW = GlassUi.getTextWidth(tr, hpText, 0.66f);
            String absText = String.format(Locale.US, " +%.1f", targetAbs);
            GlassUi.drawText(context, tr, absText, infoX + hpW, y + 17.5f, GlassUi.applyAlpha(0xFFFFD452, ease), 0.66f);
        }

        String distStr = String.format(Locale.US, "%.1fm", client.player.distanceTo(lastTarget));
        float distW = GlassUi.getTextWidth(tr, distStr, 0.60f);
        GlassUi.drawText(context, tr, distStr, x + cardW - distW - 8f, y + 18.0f,
                GlassUi.applyAlpha(0xFF8A96AC, ease), 0.60f);

        // Нижняя строка: полоса здоровья + хвост урона + полоса поглощения
        float barY = y + 29.5f;
        float barH = 5.4f;
        GlassUi.drawRoundedRect(context, infoX, barY, barW, barH, 2.7f, GlassUi.applyAlpha(0xFF161A25, ease));

        if (damageLagHp > 0.01f) {
            float lagW = Math.max(barH, barW * Math.min(1f, damageLagHp));
            GlassUi.drawRoundedRect(context, infoX, barY, lagW, barH, 2.7f,
                    GlassUi.applyAlpha(0x66FFFFFF, ease));
        }
        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            GlassUi.drawRoundedHorizontalGradient(context, infoX, barY, fillW, barH, 2.7f,
                    GlassUi.applyAlpha(0xFF000000 | accentDark, ease),
                    GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        }
        if (smoothAbs > 0.005f) {
            float absW = Math.max(3f, barW * Math.min(1f, smoothAbs));
            GlassUi.drawRoundedHorizontalGradient(context, infoX, barY + barH - 1.8f, absW, 1.8f, 0.9f,
                    GlassUi.applyAlpha(0xFFE0A21B, ease),
                    GlassUi.applyAlpha(0xFFFFE57A, ease));
        }
    }

    private static float getHpRatio(LivingEntity entity) {
        float max = Math.max(1f, entity.getMaxHealth());
        return Math.max(0f, Math.min(1f, entity.getHealth() / max));
    }

    private static float getAbsRatio(LivingEntity entity) {
        float max = Math.max(1f, entity.getMaxHealth());
        return Math.max(0f, Math.min(1f, entity.getAbsorptionAmount() / max));
    }
}