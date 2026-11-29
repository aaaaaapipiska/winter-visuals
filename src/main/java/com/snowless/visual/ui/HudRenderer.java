package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.render.UiRenderUtils;
import com.snowless.visual.util.TargetTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.LivingEntity;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public class HudRenderer {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static float animatedHpRatio = 1.0f;

    public static void render(DrawContext ctx, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.hud) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        int screenW = client.getWindow().getScaledWidth();
        int screenH = client.getWindow().getScaledHeight();

        // 1. Верхний островок (Dynamic Island)
        String time = LocalTime.now().format(TIME_FMT);
        String label = SnowlessClient.NAME + "  •  " + time + "  •  " + client.getCurrentFps() + " FPS";
        int textW = client.textRenderer.getWidth(label);
        int pillW = textW + 20;
        int pillH = 20;
        int pillX = (screenW - pillW) / 2;
        int pillY = 8;

        UiRenderUtils.drawFrostedPanel(ctx, pillX, pillY, pillW, pillH, 0xB80B1018, 0x66D8F3FF);
        ctx.drawTextWithShadow(client.textRenderer, label, pillX + 10, pillY + 6, 0xFFF4FBFF);

        // 2. Target HUD при ударе по врагу
        LivingEntity target = TargetTracker.getTarget();
        if (target != null) {
            float hp = target.getHealth() + target.getAbsorptionAmount();
            float maxHp = Math.max(1f, target.getMaxHealth());
            float targetRatio = Math.min(1f, hp / maxHp);
            animatedHpRatio += (targetRatio - animatedHpRatio) * 0.18f;

            int cardW = 148;
            int cardH = 38;
            int cardX = (screenW - cardW) / 2;
            int cardY = screenH - 92;

            UiRenderUtils.drawFrostedPanel(ctx, cardX, cardY, cardW, cardH, 0xC80B1018, 0x80E0F7FF);

            String name = target.getName().getString();
            if (name.length() > 14) name = name.substring(0, 14) + "…";
            String hpText = String.format("%.1f HP", hp);

            ctx.drawTextWithShadow(client.textRenderer, name, cardX + 10, cardY + 8, 0xFFFFFFFF);
            int hpW = client.textRenderer.getWidth(hpText);
            ctx.drawTextWithShadow(client.textRenderer, hpText, cardX + cardW - hpW - 10, cardY + 8, 0xFFB8ECFF);

            int barX = cardX + 10;
            int barY = cardY + 23;
            int barW = cardW - 20;
            int barH = 6;
            ctx.fill(barX, barY, barX + barW, barY + barH, 0x55FFFFFF);
            int fillW = Math.max(0, (int) (barW * animatedHpRatio));
            ctx.fill(barX, barY, barX + fillW, barY + barH, 0xFFEAF9FF);
        }
    }
}