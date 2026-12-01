package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.BestAura;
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
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.hud) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        TextRenderer tr = client.textRenderer;
        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;

        renderTopBar(context, tr, client, sw, accent);
        renderBottomTargetHud(context, tr, sw, sh, dt, accent);
    }

    private static void renderTopBar(DrawContext context, TextRenderer tr, MinecraftClient client, int sw, int accent) {
        String timeStr = LocalTime.now().format(TIME_FMT);
        String fpsStr = client.getCurrentFps() + " fps";
        String auraTag = SnowlessClient.CONFIG.bestAura
                ? (BestAura.hasLockedTarget() ? "  •  Aura [LOCK]" : "  •  Aura")
                : "";
        String text = timeStr + "  •  Snowless  •  " + fpsStr + auraTag;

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
        boolean locked = BestAura.isLocked(lastTarget);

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
        if (rawName.length() > (locked ? 10 : 13)) rawName = rawName.substring(0, locked ? 10 : 13);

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

        // Яркая пилюля LOCK справа сверху, если этот игрок зафиксирован для BestAura
        if (locked) {
            String lockTag = "LOCK";
            float lw = GlassUi.getTextWidth(tr, lockTag, 0.56f);
            float bx = x + cardW - lw - 11f;
            float by = y + 5.2f;
            GlassUi.drawRoundedRect(context, bx, by, lw + 6f, 9.5f, 3f, GlassUi.applyAlpha(0xCC000000 | accent, ease));
            GlassUi.drawText(context, tr, lockTag, bx + 3f, by + 2.2f, GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.56f);
        }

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