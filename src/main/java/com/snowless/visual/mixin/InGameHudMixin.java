package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.GlassUi;
import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.math.MatrixStack;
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

    @Unique
    private boolean snowless$scaledMainHud = false;

    @Inject(method = "renderMainHud", at = @At("HEAD"))
    private void snowless$scaleMainHudHead(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        this.snowless$scaledMainHud = false;
        if (SnowlessClient.CONFIG == null) return;
        float scale = SnowlessClient.CONFIG.getHudGlobalScale();
        if (Math.abs(scale - 1.0f) <= 0.005f) return;

        MatrixStack ms = context.getMatrices();
        ms.push();
        float cx = context.getScaledWindowWidth() * 0.5f;
        float bottom = context.getScaledWindowHeight();
        ms.translate(cx, bottom, 0.0f);
        ms.scale(scale, scale, 1.0f);
        ms.translate(-cx, -bottom, 0.0f);
        this.snowless$scaledMainHud = true;
    }

    @Inject(method = "renderMainHud", at = @At("RETURN"))
    private void snowless$scaleMainHudReturn(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        if (this.snowless$scaledMainHud) {
            context.getMatrices().pop();
            this.snowless$scaledMainHud = false;
        }
    }

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void snowless$customCrosshair(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        if (InspectCamera.isRendering()) { ci.cancel(); return; }
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customCrosshair) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || !client.options.getPerspective().isFirstPerson() || client.options.hudHidden) return;

        ci.cancel();
        int cx = context.getScaledWindowWidth() / 2;
        int cy = context.getScaledWindowHeight() / 2;
        int col = SnowlessClient.CONFIG.crosshairColor;
        int outline = 0xB8000000;
        int len = 4, gap = 2;

        context.fill(cx - gap - len - 1, cy - 1, cx - gap + 1, cy + 2, outline);
        context.fill(cx + gap, cy - 1, cx + gap + len + 2, cy + 2, outline);
        context.fill(cx - 1, cy - gap - len - 1, cx + 2, cy - gap + 1, outline);
        context.fill(cx - 1, cy + gap, cx + 2, cy + gap + len + 2, outline);

        context.fill(cx - gap - len, cy, cx - gap, cy + 1, col);
        context.fill(cx + gap + 1, cy, cx + gap + len + 1, cy + 1, col);
        context.fill(cx, cy - gap - len, cx + 1, cy - gap, col);
        context.fill(cx, cy + gap + 1, cx + 1, cy + gap + len + 1, col);
        context.fill(cx, cy, cx + 1, cy + 1, col);

        float cd = client.player.getAttackCooldownProgress(0.0f);
        if (cd < 0.99f) {
            int barW = 16, bx = cx - barW / 2, by = cy + 9;
            context.fill(bx - 1, by - 1, bx + barW + 1, by + 3, 0x99000000);
            context.fill(bx, by, bx + Math.max(1, Math.round(barW * cd)), by + 2, col);
        }
    }

    @Inject(method = "renderHealthBar", at = @At("HEAD"), cancellable = true)
    private void snowless$customHealthBar(
            DrawContext context, PlayerEntity player, int x, int y, int lines,
            int regeneratingHeartIndex, float maxHealth, int lastHealth, int health,
            int absorption, boolean blinking, CallbackInfo ci
    ) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customHearts) return;
        ci.cancel();

        int baseRgb = player.hasStatusEffect(StatusEffects.WITHER) ? 0x3E2B4A
                : (player.hasStatusEffect(StatusEffects.POISON) ? 0x62D848
                : (player.isFrozen() ? 0x6BE6FF : (SnowlessClient.CONFIG.getHeartColor() & 0x00FFFFFF)));

        int totalMaxHearts = MathHelper.ceil((double) maxHealth / 2.0);
        int totalHearts = totalMaxHearts + MathHelper.ceil((double) absorption / 2.0);
        // Контур тонируется цветом сердца: форму пустого слота видно при любом перекрасе
        int outlineCol = blinking ? 0xFFF2F6FF : (0xE6000000 | GlassUi.darken(baseRgb, 0.42f));
        int socketCol = 0xE00D1018;
        // Пульс на низком ХП: заполненные сердца «дышат», урон сразу бросается в глаза
        float pulse = (health <= 6 && health > 0)
                ? (0.78f + 0.22f * (float) Math.sin(player.age * 0.30))
                : 1.0f;
        // Прозрачность сердец из редактора цвета в меню
        float heartA = (player.hasStatusEffect(StatusEffects.WITHER) || player.hasStatusEffect(StatusEffects.POISON) || player.isFrozen())
                ? 1.0f
                : ((SnowlessClient.CONFIG.heartColor >>> 24) & 0xFF) / 255f;

        for (int i = totalHearts - 1; i >= 0; i--) {
            int hx = x + (i % 10) * 8;
            int hy = y - (i / 10) * lines;
            if (health + absorption <= 4 && ((player.age + i * 7) % 3 == 0)) hy += 1;
            if (i == regeneratingHeartIndex) hy -= 2;

            if (i >= totalMaxHearts) {
                int av = absorption - (i - totalMaxHearts) * 2;
                snowless$drawPixelHeart(context, hx, hy, av >= 2 ? 2 : (av == 1 ? 1 : 0), 0xFFD452, outlineCol, socketCol, false, 1.0f, 1.0f);
            } else {
                int hv = health - i * 2;
                int mode = hv >= 2 ? 2 : (hv == 1 ? 1 : 0);
                boolean ghost = blinking && mode < 2 && (lastHealth - i * 2) > hv;
                snowless$drawPixelHeart(context, hx, hy, mode, baseRgb, outlineCol, socketCol, ghost, pulse, heartA);
            }
        }
    }

    @Inject(method = "renderFood", at = @At("HEAD"), cancellable = true)
    private void snowless$customFoodBar(DrawContext context, PlayerEntity player, int top, int right, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customHunger) return;
        ci.cancel();

        int food = player.getHungerManager().getFoodLevel();
        float sat = player.getHungerManager().getSaturationLevel();
        boolean hfx = player.hasStatusEffect(StatusEffects.HUNGER);
        int baseRgb = hfx ? 0x76C942 : (SnowlessClient.CONFIG.getHungerColor() & 0x00FFFFFF);

        for (int j = 0; j < 10; j++) {
            int fy = top + (sat <= 0f && player.age % (food * 3 + 1) == 0 ? ((player.age + j * 5) % 3) - 1 : 0);
            int fx = right - j * 8 - 9;
            int val = food - j * 2;
            snowless$drawPixelDrumstick(context, fx, fy, val >= 2 ? 2 : (val == 1 ? 1 : 0), baseRgb, hfx);
            if (SnowlessClient.CONFIG.showSaturation && sat - j * 2f > 0.01f) {
                snowless$drawSaturationOverlay(context, fx, fy, sat - j * 2f);
            }
        }
    }

    @Inject(method = "renderFood", at = @At("TAIL"))
    private void snowless$vanillaFoodSaturation(DrawContext context, PlayerEntity player, int top, int right, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || SnowlessClient.CONFIG.customHunger || !SnowlessClient.CONFIG.showSaturation) return;
        float sat = player.getHungerManager().getSaturationLevel();
        if (sat <= 0.01f) return;
        for (int j = 0; j < 10; j++) {
            float slot = sat - j * 2f;
            if (slot <= 0.01f) break;
            snowless$drawSaturationOverlay(context, right - j * 8 - 9, top, slot);
        }
    }

    @Unique
    private static void snowless$drawPixelHeart(DrawContext ctx, int x, int y, int mode, int rgb,
                                                int outline, int socket, boolean ghost, float pulse, float alphaMul) {
        // Вертикальный градиент: светлый верх -> основной цвет -> тёмный низ
        int fa = Math.max(1, Math.round(255 * Math.max(0f, Math.min(1f, alphaMul))));
        int top = (fa << 24) | GlassUi.darken(GlassUi.brighten(rgb, 0.55f), pulse);
        int main = (fa << 24) | GlassUi.darken(rgb, pulse);
        int bottom = (fa << 24) | GlassUi.darken(GlassUi.darken(rgb, 0.68f), pulse);
        int shine = (fa << 24) | GlassUi.brighten(rgb, 0.9f);
        int bg = ghost ? (0x99000000 | GlassUi.brighten(rgb, 0.35f)) : socket;

        ctx.fill(x + 1, y, x + 3, y + 1, outline); ctx.fill(x + 6, y, x + 8, y + 1, outline);
        ctx.fill(x, y + 1, x + 1, y + 5, outline); ctx.fill(x + 3, y + 1, x + 4, y + 2, outline);
        ctx.fill(x + 5, y + 1, x + 6, y + 2, outline); ctx.fill(x + 8, y + 1, x + 9, y + 5, outline);
        ctx.fill(x + 4, y + 2, x + 5, y + 3, outline); ctx.fill(x + 1, y + 5, x + 2, y + 6, outline);
        ctx.fill(x + 7, y + 5, x + 8, y + 6, outline); ctx.fill(x + 2, y + 6, x + 3, y + 7, outline);
        ctx.fill(x + 6, y + 6, x + 7, y + 7, outline); ctx.fill(x + 3, y + 7, x + 4, y + 8, outline);
        ctx.fill(x + 5, y + 7, x + 6, y + 8, outline); ctx.fill(x + 4, y + 8, x + 5, y + 9, outline);

        // Пустой слот — тёмная гильза, читаемая при любом цвете сердца
        ctx.fill(x + 1, y + 1, x + 3, y + 2, bg); ctx.fill(x + 6, y + 1, x + 8, y + 2, bg);
        ctx.fill(x + 1, y + 2, x + 4, y + 3, bg); ctx.fill(x + 5, y + 2, x + 8, y + 3, bg);
        ctx.fill(x + 1, y + 3, x + 8, y + 5, bg); ctx.fill(x + 2, y + 5, x + 7, y + 6, bg);
        ctx.fill(x + 3, y + 6, x + 6, y + 7, bg); ctx.fill(x + 4, y + 7, x + 5, y + 8, bg);
        if (mode <= 0) return;

        // Левая половина сердца
        ctx.fill(x + 1, y + 1, x + 3, y + 2, top); ctx.fill(x + 1, y + 2, x + 4, y + 3, top);
        ctx.fill(x + 1, y + 3, x + 5, y + 5, main); ctx.fill(x + 2, y + 5, x + 5, y + 6, bottom);
        ctx.fill(x + 3, y + 6, x + 5, y + 7, bottom); ctx.fill(x + 4, y + 7, x + 5, y + 8, bottom);
        ctx.fill(x + 2, y + 2, x + 3, y + 3, shine);
        if (mode >= 2) {
            // Правая половина
            ctx.fill(x + 6, y + 1, x + 8, y + 2, top); ctx.fill(x + 5, y + 2, x + 8, y + 3, top);
            ctx.fill(x + 5, y + 3, x + 8, y + 5, main); ctx.fill(x + 5, y + 5, x + 7, y + 6, bottom);
            ctx.fill(x + 5, y + 6, x + 6, y + 7, bottom);
        }
    }

    @Unique
    private static void snowless$drawPixelDrumstick(DrawContext ctx, int x, int y, int mode, int rgb, boolean hfx) {
        int outline = hfx ? 0xE61F3314 : 0xE60A0C12, empty = 0xC4161A24;
        int main = 0xFF000000 | rgb, dark = 0xFF000000 | GlassUi.darken(rgb, 0.70f), shine = 0xFF000000 | GlassUi.brighten(rgb, 0.55f);
        int bone = mode > 0 ? 0xFFEAE2D3 : 0xFF474E5E;

        ctx.fill(x + 2, y, x + 5, y + 1, outline); ctx.fill(x + 1, y + 1, x + 2, y + 2, outline);
        ctx.fill(x + 5, y + 1, x + 6, y + 2, outline); ctx.fill(x, y + 2, x + 1, y + 5, outline);
        ctx.fill(x + 6, y + 2, x + 7, y + 5, outline); ctx.fill(x + 5, y + 4, x + 6, y + 5, outline);
        ctx.fill(x + 1, y + 5, x + 2, y + 6, outline); ctx.fill(x + 4, y + 5, x + 5, y + 6, outline);
        ctx.fill(x + 6, y + 5, x + 7, y + 6, outline); ctx.fill(x + 2, y + 6, x + 4, y + 7, outline);
        ctx.fill(x + 5, y + 6, x + 6, y + 8, outline); ctx.fill(x + 7, y + 6, x + 8, y + 7, outline);
        ctx.fill(x + 8, y + 7, x + 9, y + 8, outline); ctx.fill(x + 6, y + 8, x + 8, y + 9, outline);

        ctx.fill(x + 2, y + 1, x + 5, y + 2, empty); ctx.fill(x + 1, y + 2, x + 6, y + 4, empty);
        ctx.fill(x + 1, y + 4, x + 5, y + 5, empty); ctx.fill(x + 2, y + 5, x + 4, y + 6, empty);
        ctx.fill(x + 5, y + 5, x + 6, y + 6, bone); ctx.fill(x + 6, y + 6, x + 7, y + 7, bone);
        ctx.fill(x + 6, y + 7, x + 8, y + 8, bone);
        if (mode <= 0) return;

        ctx.fill(x + 3, y + 1, x + 5, y + 2, main); ctx.fill(x + 3, y + 2, x + 6, y + 4, main);
        ctx.fill(x + 3, y + 4, x + 5, y + 5, dark); ctx.fill(x + 3, y + 5, x + 4, y + 6, dark);
        if (mode >= 2) {
            ctx.fill(x + 2, y + 1, x + 3, y + 2, main); ctx.fill(x + 1, y + 2, x + 3, y + 4, main);
            ctx.fill(x + 1, y + 4, x + 3, y + 5, dark); ctx.fill(x + 2, y + 5, x + 3, y + 6, dark);
            ctx.fill(x + 2, y + 2, x + 3, y + 3, shine);
        } else {
            ctx.fill(x + 4, y + 2, x + 5, y + 3, shine);
        }
    }

    @Unique
    private static void snowless$drawSaturationOverlay(DrawContext ctx, int x, int y, float satSlot) {
        int col = satSlot >= 1.0f ? 0xFFFFD84A : 0xAAFFD84A;
        ctx.fill(x + 3, y, x + 5, y + 1, col); ctx.fill(x + 5, y + 1, x + 6, y + 2, col);
        ctx.fill(x + 6, y + 2, x + 7, y + 5, col); ctx.fill(x + 6, y + 8, x + 8, y + 9, col);
        if (satSlot >= 1.5f) {
            ctx.fill(x + 2, y, x + 3, y + 1, 0xFFFFD84A); ctx.fill(x + 1, y + 1, x + 2, y + 2, 0xFFFFD84A);
            ctx.fill(x, y + 2, x + 1, y + 5, 0xFFFFD84A); ctx.fill(x + 1, y + 5, x + 2, y + 6, 0xFFFFD84A);
            ctx.fill(x + 2, y + 6, x + 4, y + 7, 0xFFFFD84A);
        }
    }
}