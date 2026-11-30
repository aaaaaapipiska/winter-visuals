package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.TargetTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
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
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.hud) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        TextRenderer tr = client.textRenderer;

        renderTopIsland(context, tr, client, sw);
        renderTargetHud(context, tr, client, sw, sh, dt);
    }

    private static void renderTopIsland(DrawContext context, TextRenderer tr, MinecraftClient client, int sw) {
        String timeStr = LocalTime.now().format(TIME_FMT);
        String fpsStr = client.getCurrentFps() + " fps";
        String text = "Snowless   •   " + fpsStr + "   •   " + timeStr;

        float textW = GlassUi.getTextWidth(tr, text, 0.80f);
        float pillW = textW + 28f;
        float pillH = 20f;
        float x = (sw - pillW) * 0.5f;
        float y = 7f;

        // Белый матовый стеклянный островок сверху (в стиле меню)
        GlassUi.drawFrostedPanel(context, x, y, pillW, pillH, 10f,
                0x80DCE3EC, 0x70BCC6D4, 0xB8FFFFFF, 1.0f);

        GlassUi.drawCircle(context, x + 10.5f, y + pillH * 0.5f, 3.0f, 0xF0FFFFFF);
        GlassUi.drawTextShadow(context, tr, text, x + 18f, y + 6f, 0xFFFFFFFF, 0.80f);
    }

    private static void renderTargetHud(DrawContext context, TextRenderer tr, MinecraftClient client,
                                        int sw, int sh, float dt) {
        LivingEntity active = TargetTracker.getTarget();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            if (lastTarget != active) {
                float initRatio = getHpRatio(active);
                smoothHp = initRatio;
                damageLagHp = initRatio;
            }
            lastTarget = active;
            targetAlpha = Math.min(1f, targetAlpha + dt * 9.5f);
        } else {
            targetAlpha = Math.max(0f, targetAlpha - dt * 6.5f);
            if (targetAlpha <= 0.01f) {
                lastTarget = null;
                return;
            }
        }

        if (lastTarget == null) return;

        float targetRatio = getHpRatio(lastTarget);
        smoothHp += (targetRatio - smoothHp) * Math.min(1f, dt * 13f);
        if (damageLagHp < smoothHp) {
            damageLagHp = smoothHp;
        } else {
            damageLagHp += (smoothHp - damageLagHp) * Math.min(1f, dt * 3.8f);
        }

        float ease = 1f - (float) Math.pow(1f - targetAlpha, 3);
        float cardW = 166f;
        float cardH = 44f;
        float x = (sw - cardW) * 0.5f;
        float y = sh * 0.5f + 36f + (1f - ease) * 6f;

        // Белая матовая стеклянная карточка HP цели
        GlassUi.drawFrostedPanel(context, x, y, cardW, cardH, 13f,
                0x86DCE3EC, 0x76BAC4D2, 0xBCFFFFFF, ease);

        // Круглый стеклянный бейдж слева
        float badgeCx = x + 21f;
        float badgeCy = y + cardH * 0.5f;
        GlassUi.drawCircle(context, badgeCx, badgeCy, 12.5f, GlassUi.applyAlpha(0x52FFFFFF, ease));
        GlassUi.drawRoundedOutline(context, badgeCx - 12.5f, badgeCy - 12.5f, 25f, 25f, 12.5f, 1.0f,
                GlassUi.applyAlpha(0xAAFFFFFF, ease));

        String rawName = lastTarget.getName().getString();
        if (rawName.length() > 13) rawName = rawName.substring(0, 13);
        String initial = rawName.isEmpty() ? "?" : rawName.substring(0, 1).toUpperCase(Locale.ROOT);

        float hpNow = Math.max(0f, lastTarget.getHealth() + lastTarget.getAbsorptionAmount());
        float hpMax = Math.max(1f, lastTarget.getMaxHealth());
        String hpText = String.format(Locale.US, "%.1f / %.0f", hpNow, hpMax);
        String distText = String.format(Locale.US, "%.1fm", client.player.distanceTo(lastTarget));

        // Полоска HP в белом стеклянном стиле
        float barX = x + 40f;
        float barY = y + 29f;
        float barW = cardW - 50f;
        float barH = 7.5f;

        // Подложка полоски
        GlassUi.drawRoundedRect(context, barX, barY, barW, barH, barH * 0.5f, GlassUi.applyAlpha(0x525B677A, ease));

        // Плавный след после удара
        if (damageLagHp > 0.01f) {
            float lagW = Math.max(barH, barW * Math.min(1f, damageLagHp));
            GlassUi.drawRoundedRect(context, barX, barY, lagW, barH, barH * 0.5f, GlassUi.applyAlpha(0x70FFFFFF, ease));
        }

        // Основная белая светящаяся полоска оставшегося HP
        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            int topBarCol = smoothHp < 0.28f ? 0xF0FFD6DE : 0xF8FFFFFF;
            int botBarCol = smoothHp < 0.28f ? 0xE0FF9EB0 : 0xE6D8ECFF;
            GlassUi.drawRoundedGradient(context, barX, barY, fillW, barH, barH * 0.5f,
                    GlassUi.applyAlpha(topBarCol, ease),
                    GlassUi.applyAlpha(botBarCol, ease));
        }
        GlassUi.drawRoundedOutline(context, barX, barY, barW, barH, barH * 0.5f, 0.85f,
                GlassUi.applyAlpha(0xA0FFFFFF, ease));

        // Рукописный текст поверх стекла
        float initW = GlassUi.getTextWidth(tr, initial, 0.96f);
        GlassUi.drawTextShadow(context, tr, initial, badgeCx - initW * 0.5f, badgeCy - 4.5f,
                GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.96f);

        GlassUi.drawTextShadow(context, tr, rawName, barX, y + 7.5f,
                GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.88f);

        float distW = GlassUi.getTextWidth(tr, distText, 0.66f);
        GlassUi.drawTextShadow(context, tr, distText, x + cardW - distW - 10f, y + 8.5f,
                GlassUi.applyAlpha(0xDCEAF6FF, ease), 0.66f);

        GlassUi.drawTextShadow(context, tr, hpText + " HP", barX, y + 19f,
                GlassUi.applyAlpha(0xEEFFFFFF, ease), 0.68f);
    }

    private static float getHpRatio(LivingEntity entity) {
        float max = Math.max(1f, entity.getMaxHealth());
        return Math.max(0f, Math.min(1f, entity.getHealth() / max));
    }
}