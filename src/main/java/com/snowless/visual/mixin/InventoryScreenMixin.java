package com.snowless.visual.mixin;

import com.snowless.visual.ui.GlassUi;
import com.snowless.visual.ui.InvPanel;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenPos;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.ingame.RecipeBookScreen;
import net.minecraft.client.gui.screen.recipebook.RecipeBookWidget;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Инвентарь игрока в стиле экрана «инвентарь цели»: своя панель, слоты переставлены,
 * ванильная текстура, модель и надписи не рисуются. Логика слотов не трогается.
 */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin extends RecipeBookScreen<PlayerScreenHandler> {
    @Unique private float snowless$open = 0f;
    @Unique private long snowless$last = 0L;

    private InventoryScreenMixin(PlayerScreenHandler h, RecipeBookWidget<?> w, PlayerInventory inv, Text t) {
        super(h, w, inv, t);
    }

    @Inject(method = "init", at = @At("HEAD"))
    private void snowless$layout(CallbackInfo ci) {
        boolean on = InvPanel.enabled();
        if (on) {
            this.backgroundWidth = InvPanel.W;
            this.backgroundHeight = InvPanel.H;
        } else {
            this.backgroundWidth = 176;
            this.backgroundHeight = 166;
        }
        InvPanel.layout(this.handler, on);
        snowless$open = 0f;
        snowless$last = 0L;
    }

    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true)
    private void snowless$background(DrawContext ctx, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        if (!InvPanel.enabled()) return;
        ci.cancel();
        long now = System.nanoTime();
        float dt = snowless$last == 0L ? 0f : Math.min(0.05f, (now - snowless$last) / 1_000_000_000f);
        snowless$last = now;
        snowless$open = Math.min(1f, snowless$open + dt * 9f);
        float ease = 0.35f + 0.65f * GlassUi.easeOutCubic(snowless$open);
        InvPanel.draw(ctx, this.textRenderer, this.handler, this.x, this.y, mouseX, mouseY, ease);
    }

    @Inject(method = "drawForeground", at = @At("HEAD"), cancellable = true)
    private void snowless$foreground(DrawContext ctx, int mouseX, int mouseY, CallbackInfo ci) {
        if (InvPanel.enabled()) ci.cancel();
    }

    @Inject(method = "getRecipeBookButtonPos", at = @At("HEAD"), cancellable = true)
    private void snowless$recipeButton(CallbackInfoReturnable<ScreenPos> cir) {
        if (InvPanel.enabled()) cir.setReturnValue(new ScreenPos(InvPanel.recipeButtonX(this.x), InvPanel.recipeButtonY(this.y)));
    }
}
