package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public class InGameHudMixin {

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void snowless$customCrosshair(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        if (InspectCamera.isRendering()) {
            ci.cancel();
            return;
        }
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customCrosshair) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || !client.options.getPerspective().isFirstPerson() || client.options.hudHidden) {
            return;
        }

        ci.cancel();

        int cx = context.getScaledWindowWidth() / 2;
        int cy = context.getScaledWindowHeight() / 2;
        int col = 0xFF000000 | (SnowlessClient.CONFIG.getCrosshairColor() & 0x00FFFFFF);
        int outline = 0xB8000000;

        int len = 4;
        int gap = 2;

        // Тонкая тёмная обводка, чтобы прицел был виден на любом фоне
        context.fill(cx - gap - len - 1, cy - 1, cx - gap + 1, cy + 2, outline);
        context.fill(cx + gap, cy - 1, cx + gap + len + 2, cy + 2, outline);
        context.fill(cx - 1, cy - gap - len - 1, cx + 2, cy - gap + 1, outline);
        context.fill(cx - 1, cy + gap, cx + 2, cy + gap + len + 2, outline);

        // Сам цветной прицел
        context.fill(cx - gap - len, cy, cx - gap, cy + 1, col);
        context.fill(cx + gap + 1, cy, cx + gap + len + 1, cy + 1, col);
        context.fill(cx, cy - gap - len, cx + 1, cy - gap, col);
        context.fill(cx, cy + gap + 1, cx + 1, cy + gap + len + 1, col);
        // Точка по центру
        context.fill(cx, cy, cx + 1, cy + 1, col);

        // Полоска отката удара (кд меча) под прицелом
        float cd = client.player.getAttackCooldownProgress(0.0f);
        if (cd < 0.99f) {
            int barW = 16;
            int bx = cx - barW / 2;
            int by = cy + 9;
            context.fill(bx - 1, by - 1, bx + barW + 1, by + 3, 0x99000000);
            context.fill(bx, by, bx + Math.max(1, Math.round(barW * cd)), by + 2, col);
        }
    }
}