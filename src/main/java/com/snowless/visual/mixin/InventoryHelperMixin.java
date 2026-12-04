package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.ShulkerPreviewScreen;
import com.snowless.visual.util.ShulkerPreviewUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(HandledScreen.class)
public abstract class InventoryHelperMixin<T extends ScreenHandler> {

    @Shadow @Nullable protected Slot focusedSlot;
    @Shadow @Final protected T handler;

    @Unique private int snowless$lastMovedSlot = -1;
    @Unique private long snowless$lastMoveMs = 0L;

    @Inject(method = "render", at = @At("TAIL"))
    private void snowless$inventoryHelpersRender(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.interactionManager == null) return;

        // 1. Быстрое складывание при зажатом Ctrl + проведении курсором по слотам
        if (SnowlessClient.CONFIG.ctrlQuickMove && Screen.hasControlDown()) {
            if (this.focusedSlot != null && this.focusedSlot.hasStack()) {
                long now = System.currentTimeMillis();
                if (this.focusedSlot.id != this.snowless$lastMovedSlot && now - this.snowless$lastMoveMs >= 45L) {
                    mc.interactionManager.clickSlot(this.handler.syncId, this.focusedSlot.id, 0, SlotActionType.QUICK_MOVE, mc.player);
                    this.snowless$lastMovedSlot = this.focusedSlot.id;
                    this.snowless$lastMoveMs = now;
                }
            } else {
                this.snowless$lastMovedSlot = -1;
            }
        } else {
            this.snowless$lastMovedSlot = -1;
        }

        // 2. Превью шалкера при наведении в инвентаре
        if (SnowlessClient.CONFIG.shulkerPreview && this.focusedSlot != null && this.focusedSlot.hasStack()) {
            ItemStack st = this.focusedSlot.getStack();
            if (ShulkerPreviewUtil.isShulker(st)) {
                int sw = context.getScaledWindowWidth();
                int sh = context.getScaledWindowHeight();
                float w = 9 * 18 + 12;
                float h = 3 * 18 + 24;
                float px = mouseX + 12f;
                float py = mouseY - h - 10f;
                if (px + w > sw - 4f) px = mouseX - w - 12f;
                if (py < 4f) py = mouseY + 14f;
                if (py + h > sh - 4f) py = sh - h - 4f;

                context.getMatrices().push();
                context.getMatrices().translate(0f, 0f, 400f);
                ShulkerPreviewUtil.drawShulkerBoxPopup(context, mc, st, px, py, 0.96f);
                context.getMatrices().pop();
            }
        }
    }

    // 3. ПКМ по шалкеру в инвентаре (при пустом курсоре) открывает окно просмотра
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void snowless$openShulkerOnRightClick(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> cir) {
        if (button != 1 || SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.shulkerPreview) return;
        if (this.focusedSlot == null || !this.focusedSlot.hasStack()) return;
        if (!this.handler.getCursorStack().isEmpty()) return;

        ItemStack st = this.focusedSlot.getStack();
        if (ShulkerPreviewUtil.isShulker(st)) {
            MinecraftClient.getInstance().setScreen(new ShulkerPreviewScreen(st, (Screen) (Object) this));
            cir.setReturnValue(true);
        }
    }
}