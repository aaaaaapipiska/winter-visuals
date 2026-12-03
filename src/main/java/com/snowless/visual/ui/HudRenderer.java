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
        renderBottomTargetHud(context, tr, sw, sh, dt, accent);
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

    private static void renderBottomTargetHud(DrawContext context, TextRenderer tr, int sw, int sh, float dt, int accent) {
        LivingEntity active = TargetTracker.getTarget();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            if (lastTarget != active) {
                float initRatio = getHpRatio(active);
                smoothHp = initRatio;
                damageLagHp = initRatio;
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

        if (lastTarget == null) return;

        float targetRatio = getHpRatio(lastTarget);
        smoothHp += (targetRatio - smoothHp) * Math.min(1f, dt * 13.5f);
        if (damageLagHp < smoothHp) {
            damageLagHp = smoothHp;
        } else {
            damageLagHp += (smoothHp - damageLagHp) * Math.min(1f, dt * 4.0f);
        }

        float ease = 1f - (float) Math.pow(1f - targetAlpha, 3);

        float cardW = 128f;
        float cardH = 34f;
        float x = sw * 0.5f + 22f;
        float y = sh - 80f + (1f - ease) * 5f;

        GlassUi.drawRoundedOutline(context, x - 1.4f, y - 1.4f, cardW + 2.8f, cardH + 2.8f, 8.2f, 2.2f,
                GlassUi.applyAlpha(0x36000000 | accent, ease));
        GlassUi.drawRoundedGradient(context, x, y, cardW, cardH, 7f,
                GlassUi.applyAlpha(0xDE0C0E14, ease),
                GlassUi.applyAlpha(0xE8080A0F, ease));
        GlassUi.drawRoundedOutline(context, x, y, cardW, cardH, 7f, 1.15f,
                GlassUi.applyAlpha(0xD8000000 | accent, ease));

        int headSize = 22;
        float headX = x + 6f;
        float headY = y + 6f;
        GlassUi.drawRoundedRect(context, headX - 1f, headY - 1f, headSize + 2f, headSize + 2f, 4f,
                GlassUi.applyAlpha(0xFF1A1D26, ease));

        String rawName = lastTarget.getName().getString();
        if (rawName.length() > 13) rawName = rawName.substring(0, 13);

        if (lastTarget instanceof AbstractClientPlayerEntity targetPlayer) {
            PlayerSkinDrawer.draw(context, targetPlayer.getSkinTextures(), Math.round(headX), Math.round(headY), headSize);
            if (lastTarget.hurtTime > 0) {
                float hurtAlpha = (lastTarget.hurtTime / 10.0f) * 0.45f * ease;
                GlassUi.drawRoundedRect(context, headX, headY, headSize, headSize, 2f, GlassUi.applyAlpha(0xFFFF2030, hurtAlpha));
            }
        } else {
            String initial = rawName.isEmpty() ? "?" : rawName.substring(0, 1).toUpperCase(Locale.ROOT);
            float iw = GlassUi.getTextWidth(tr, initial, 1.0f);
            GlassUi.drawText(context, tr, initial, headX + (headSize - iw) * 0.5f, headY + 7f,
                    GlassUi.applyAlpha(0xFFFFFFFF, ease), 1.0f);
        }

        float infoX = headX + headSize + 7f;
        float barW = cardW - (infoX - x) - 7f;

        GlassUi.drawText(context, tr, rawName, infoX, y + 6f, GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.84f);

        float hp = Math.max(0f, lastTarget.getHealth());
        float abs = Math.max(0f, lastTarget.getAbsorptionAmount());
        String hpLine = abs > 0.1f
                ? String.format(Locale.US, "HP: %.1f + %.1f", hp, abs)
                : String.format(Locale.US, "HP: %.1f", hp);
        GlassUi.drawText(context, tr, hpLine, infoX, y + 15.5f, GlassUi.applyAlpha(0xFFB8C4D4, ease), 0.72f);

        float barY = y + 25f;
        float barH = 4.2f;
        GlassUi.drawRoundedRect(context, infoX, barY, barW, barH, 2.1f, GlassUi.applyAlpha(0xFF1C202B, ease));

        if (damageLagHp > 0.01f) {
            float lagW = Math.max(barH, barW * Math.min(1f, damageLagHp));
            GlassUi.drawRoundedRect(context, infoX, barY, lagW, barH, 2.1f,
                    GlassUi.applyAlpha(0x66000000 | accent, ease));
        }
        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            int lightAccent = GlassUi.brighten(accent, 0.35f);
            GlassUi.drawRoundedGradient(context, infoX, barY, fillW, barH, 2.1f,
                    GlassUi.applyAlpha(0xFF000000 | lightAccent, ease),
                    GlassUi.applyAlpha(0xFF000000 | accent, ease));
        }
    }

    private static float getHpRatio(LivingEntity entity) {
        float max = Math.max(1f, entity.getMaxHealth());
        return Math.max(0f, Math.min(1f, entity.getHealth() / max));
    }
}