package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.GlassUi;
import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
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

    // ==================== КАСТОМНЫЕ СЕРДЦА ====================
    @Inject(method = "renderHealthBar", at = @At("HEAD"), cancellable = true)
    private void snowless$customHealthBar(
            DrawContext context, PlayerEntity player, int x, int y, int lines,
            int regeneratingHeartIndex, float maxHealth, int lastHealth, int health,
            int absorption, boolean blinking, CallbackInfo ci
    ) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customHearts) return;
        ci.cancel();

        int baseRgb;
        if (player.hasStatusEffect(StatusEffects.WITHER)) {
            baseRgb = 0x3E2B4A;
        } else if (player.hasStatusEffect(StatusEffects.POISON)) {
            baseRgb = 0x62D848;
        } else if (player.isFrozen()) {
            baseRgb = 0x6BE6FF;
        } else {
            baseRgb = SnowlessClient.CONFIG.getHeartColor() & 0x00FFFFFF;
        }

        int totalMaxHearts = MathHelper.ceil((double) maxHealth / 2.0);
        int absHearts = MathHelper.ceil((double) absorption / 2.0);
        int totalHearts = totalMaxHearts + absHearts;

        int outlineCol = blinking ? 0xFFF2F6FF : 0xE60A0C12;
        int emptyCol = 0xC4161A24;

        for (int i = totalHearts - 1; i >= 0; i--) {
            int row = i / 10;
            int col = i % 10;
            int hx = x + col * 8;
            int hy = y - row * lines;

            if (health + absorption <= 4 && ((player.age + i * 7) % 3 == 0)) {
                hy += 1;
            }
            if (i == regeneratingHeartIndex) {
                hy -= 2;
            }

            if (i >= totalMaxHearts) {
                int absIdx = i - totalMaxHearts;
                int absVal = absorption - absIdx * 2;
                int mode = absVal >= 2 ? 2 : (absVal == 1 ? 1 : 0);
                snowless$drawPixelHeart(context, hx, hy, mode, 0xFFD452, outlineCol, emptyCol, false);
            } else {
                int hpVal = health - i * 2;
                int lastVal = lastHealth - i * 2;
                int mode = hpVal >= 2 ? 2 : (hpVal == 1 ? 1 : 0);
                boolean flashGhost = blinking && mode < 2 && lastVal > hpVal;
                snowless$drawPixelHeart(context, hx, hy, mode, baseRgb, outlineCol, emptyCol, flashGhost);
            }
        }
    }

    // ==================== КАСТОМНЫЙ ГОЛОД + НАСЫЩЕННОСТЬ ====================
    @Inject(method = "renderFood", at = @At("HEAD"), cancellable = true)
    private void snowless$customFoodBar(DrawContext context, PlayerEntity player, int top, int right, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customHunger) return;
        ci.cancel();

        int food = player.getHungerManager().getFoodLevel();
        float saturation = player.getHungerManager().getSaturationLevel();
        boolean hungerFx = player.hasStatusEffect(StatusEffects.HUNGER);
        int baseRgb = hungerFx ? 0x76C942 : (SnowlessClient.CONFIG.getHungerColor() & 0x00FFFFFF);

        for (int j = 0; j < 10; j++) {
            int fy = top;
            if (saturation <= 0.0f && player.age % (food * 3 + 1) == 0) {
                fy += ((player.age + j * 5) % 3) - 1;
            }
            int fx = right - j * 8 - 9;

            int val = food - j * 2;
            int mode = val >= 2 ? 2 : (val == 1 ? 1 : 0);
            snowless$drawPixelDrumstick(context, fx, fy, mode, baseRgb, hungerFx);

            if (SnowlessClient.CONFIG.showSaturation) {
                float satSlot = saturation - j * 2.0f;
                if (satSlot > 0.01f) {
                    snowless$drawSaturationOverlay(context, fx, fy, satSlot);
                }
            }
        }
    }

    // Отображение насыщенности поверх ванильного голода, если кастомный голод выключен
    @Inject(method = "renderFood", at = @At("TAIL"))
    private void snowless$vanillaFoodSaturation(DrawContext context, PlayerEntity player, int top, int right, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || SnowlessClient.CONFIG.customHunger || !SnowlessClient.CONFIG.showSaturation) return;

        int food = player.getHungerManager().getFoodLevel();
        float saturation = player.getHungerManager().getSaturationLevel();
        if (saturation <= 0.01f) return;

        for (int j = 0; j < 10; j++) {
            float satSlot = saturation - j * 2.0f;
            if (satSlot <= 0.01f) break;
            int fx = right - j * 8 - 9;
            int fy = top;
            if (saturation <= 0.0f && player.age % (food * 3 + 1) == 0) {
                fy += ((player.age + j * 5) % 3) - 1;
            }
            snowless$drawSaturationOverlay(context, fx, fy, satSlot);
        }
    }

    @Unique
    private static void snowless$drawPixelHeart(
            DrawContext ctx, int x, int y, int mode, int rgb,
            int outline, int empty, boolean flashGhost
    ) {
        int main = 0xFF000000 | rgb;
        int dark = 0xFF000000 | GlassUi.darken(rgb, 0.72f);
        int shine = 0xFF000000 | GlassUi.brighten(rgb, 0.62f);
        int ghost = 0x99000000 | GlassUi.brighten(rgb, 0.35f);

        // Контур 9x9 (точная форма ванильного сердца)
        ctx.fill(x + 1, y,     x + 3, y + 1, outline);
        ctx.fill(x + 6, y,     x + 8, y + 1, outline);
        ctx.fill(x,     y + 1, x + 1, y + 5, outline);
        ctx.fill(x + 3, y + 1, x + 4, y + 2, outline);
        ctx.fill(x + 5, y + 1, x + 6, y + 2, outline);
        ctx.fill(x + 8, y + 1, x + 9, y + 5, outline);
        ctx.fill(x + 4, y + 2, x + 5, y + 3, outline);
        ctx.fill(x + 1, y + 5, x + 2, y + 6, outline);
        ctx.fill(x + 7, y + 5, x + 8, y + 6, outline);
        ctx.fill(x + 2, y + 6, x + 3, y + 7, outline);
        ctx.fill(x + 6, y + 6, x + 7, y + 7, outline);
        ctx.fill(x + 3, y + 7, x + 4, y + 8, outline);
        ctx.fill(x + 5, y + 7, x + 6, y + 8, outline);
        ctx.fill(x + 4, y + 8, x + 5, y + 9, outline);

        // Внутренняя подложка пустого сердца
        int bg = flashGhost ? ghost : empty;
        ctx.fill(x + 1, y + 1, x + 3, y + 2, bg);
        ctx.fill(x + 6, y + 1, x + 8, y + 2, bg);
        ctx.fill(x + 1, y + 2, x + 4, y + 3, bg);
        ctx.fill(x + 5, y + 2, x + 8, y + 3, bg);
        ctx.fill(x + 1, y + 3, x + 8, y + 5, bg);
        ctx.fill(x + 2, y + 5, x + 7, y + 6, bg);
        ctx.fill(x + 3, y + 6, x + 6, y + 7, bg);
        ctx.fill(x + 4, y + 7, x + 5, y + 8, bg);

        if (mode <= 0) return;

        // Левая половина
        ctx.fill(x + 1, y + 1, x + 3, y + 2, main);
        ctx.fill(x + 1, y + 2, x + 4, y + 3, main);
        ctx.fill(x + 1, y + 3, x + 5, y + 5, main);
        ctx.fill(x + 2, y + 5, x + 5, y + 6, dark);
        ctx.fill(x + 3, y + 6, x + 5, y + 7, dark);
        ctx.fill(x + 4, y + 7, x + 5, y + 8, dark);
        // Блик
        ctx.fill(x + 2, y + 2, x + 3, y + 3, shine);

        if (mode >= 2) {
            // Правая половина
            ctx.fill(x + 6, y + 1, x + 8, y + 2, main);
            ctx.fill(x + 5, y + 2, x + 8, y + 3, main);
            ctx.fill(x + 5, y + 3, x + 8, y + 5, main);
            ctx.fill(x + 5, y + 5, x + 7, y + 6, dark);
            ctx.fill(x + 5, y + 6, x + 6, y + 7, dark);
        }
    }

    @Unique
    private static void snowless$drawPixelDrumstick(
            DrawContext ctx, int x, int y, int mode, int rgb, boolean hungerFx
    ) {
        int outline = hungerFx ? 0xE61F3314 : 0xE60A0C12;
        int empty = 0xC4161A24;
        int main = 0xFF000000 | rgb;
        int dark = 0xFF000000 | GlassUi.darken(rgb, 0.70f);
        int shine = 0xFF000000 | GlassUi.brighten(rgb, 0.55f);
        int bone = mode > 0 ? 0xFFEAE2D3 : 0xFF474E5E;

        // Контур 9x9
        ctx.fill(x + 2, y,     x + 5, y + 1, outline);
        ctx.fill(x + 1, y + 1, x + 2, y + 2, outline);
        ctx.fill(x + 5, y + 1, x + 6, y + 2, outline);
        ctx.fill(x,     y + 2, x + 1, y + 5, outline);
        ctx.fill(x + 6, y + 2, x + 7, y + 5, outline);
        ctx.fill(x + 5, y + 4, x + 6, y + 5, outline);
        ctx.fill(x + 1, y + 5, x + 2, y + 6, outline);
        ctx.fill(x + 4, y + 5, x + 5, y + 6, outline);
        ctx.fill(x + 6, y + 5, x + 7, y + 6, outline);
        ctx.fill(x + 2, y + 6, x + 4, y + 7, outline);
        ctx.fill(x + 5, y + 6, x + 6, y + 8, outline);
        ctx.fill(x + 7, y + 6, x + 8, y + 7, outline);
        ctx.fill(x + 8, y + 7, x + 9, y + 8, outline);
        ctx.fill(x + 6, y + 8, x + 8, y + 9, outline);

        // Внутренняя подложка мяса
        ctx.fill(x + 2, y + 1, x + 5, y + 2, empty);
        ctx.fill(x + 1, y + 2, x + 6, y + 4, empty);
        ctx.fill(x + 1, y + 4, x + 5, y + 5, empty);
        ctx.fill(x + 2, y + 5, x + 4, y + 6, empty);

        // Косточка
        ctx.fill(x + 5, y + 5, x + 6, y + 6, bone);
        ctx.fill(x + 6, y + 6, x + 7, y + 7, bone);
        ctx.fill(x + 6, y + 7, x + 8, y + 8, bone);

        if (mode <= 0) return;

        // Правая часть (голод убывает слева направо)
        ctx.fill(x + 3, y + 1, x + 5, y + 2, main);
        ctx.fill(x + 3, y + 2, x + 6, y + 4, main);
        ctx.fill(x + 3, y + 4, x + 5, y + 5, dark);
        ctx.fill(x + 3, y + 5, x + 4, y + 6, dark);

        if (mode >= 2) {
            // Полная иконка
            ctx.fill(x + 2, y + 1, x + 3, y + 2, main);
            ctx.fill(x + 1, y + 2, x + 3, y + 4, main);
            ctx.fill(x + 1, y + 4, x + 3, y + 5, dark);
            ctx.fill(x + 2, y + 5, x + 3, y + 6, dark);
            ctx.fill(x + 2, y + 2, x + 3, y + 3, shine);
        } else {
            ctx.fill(x + 4, y + 2, x + 5, y + 3, shine);
        }
    }

    @Unique
    private static void snowless$drawSaturationOverlay(DrawContext ctx, int x, int y, float satSlot) {
        int goldFull = 0xFFFFD84A;
        int goldSoft = 0xAAFFD84A;
        int col = satSlot >= 1.0f ? goldFull : goldSoft;

        // Правая/нижняя золотая дуга (видна при любой насыщенности в слоте)
        ctx.fill(x + 3, y,     x + 5, y + 1, col);
        ctx.fill(x + 5, y + 1, x + 6, y + 2, col);
        ctx.fill(x + 6, y + 2, x + 7, y + 5, col);
        ctx.fill(x + 6, y + 8, x + 8, y + 9, col);

        // Левая/верхняя золотая дуга (когда слот насыщен >= 1.5)
        if (satSlot >= 1.5f) {
            ctx.fill(x + 2, y,     x + 3, y + 1, goldFull);
            ctx.fill(x + 1, y + 1, x + 2, y + 2, goldFull);
            ctx.fill(x,     y + 2, x + 1, y + 5, goldFull);
            ctx.fill(x + 1, y + 5, x + 2, y + 6, goldFull);
            ctx.fill(x + 2, y + 6, x + 4, y + 7, goldFull);
        }
    }
}