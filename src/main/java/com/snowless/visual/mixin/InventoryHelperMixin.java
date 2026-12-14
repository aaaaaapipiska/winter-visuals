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

import java.util.ArrayDeque;

@Mixin(HandledScreen.class)
public abstract class InventoryHelperMixin<T extends ScreenHandler> {

    @Shadow @Nullable protected Slot focusedSlot;
    @Shadow @Final protected T handler;

    @Shadow @Nullable protected abstract Slot getSlotAt(double x, double y);

    /** Очередь слотов, задетых курсором при зажатом Ctrl. */
    @Unique private final ArrayDeque<Slot> snowless$moveQueue = new ArrayDeque<>();
    /** Слот, над которым курсор был в прошлый раз: повторно он ставится в очередь только после ухода с него. */
    @Unique @Nullable private Slot snowless$hoverSlot = null;
    @Unique private double snowless$lastMx = Double.NaN;
    @Unique private double snowless$lastMy = Double.NaN;
    @Unique private long snowless$lastMoveMs = 0L;

    @Unique private static final long SNOWLESS$MOVE_INTERVAL_MS = 40L;

    @Inject(method = "render", at = @At("TAIL"))
    private void snowless$inventoryHelpersRender(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.interactionManager == null) return;

        // 1. Быстрое складывание: зажать Ctrl и провести курсором по слотам
        snowless$tickQuickMove(mc);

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

    @Unique
    private void snowless$tickQuickMove(MinecraftClient mc) {
        boolean active = SnowlessClient.CONFIG.ctrlQuickMove && Screen.hasControlDown();
        if (!active) {
            snowless$resetQuickMove();
            return;
        }

        // Точная позиция курсора в GUI-координатах
        double mx = mc.mouse.getX() * mc.getWindow().getScaledWidth() / Math.max(1, mc.getWindow().getWidth());
        double my = mc.mouse.getY() * mc.getWindow().getScaledHeight() / Math.max(1, mc.getWindow().getHeight());

        // Проходим весь путь курсора с прошлого кадра, чтобы не терять слоты при быстром движении
        if (Double.isNaN(this.snowless$lastMx)) {
            this.snowless$lastMx = mx;
            this.snowless$lastMy = my;
        }
        double dx = mx - this.snowless$lastMx;
        double dy = my - this.snowless$lastMy;
        int steps = Math.max(1, (int) Math.ceil(Math.hypot(dx, dy) / 3.0));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Slot s = this.getSlotAt(this.snowless$lastMx + dx * t, this.snowless$lastMy + dy * t);
            if (s != this.snowless$hoverSlot) {
                this.snowless$hoverSlot = s;
                if (s != null && s.hasStack() && !this.snowless$moveQueue.contains(s)) {
                    this.snowless$moveQueue.addLast(s);
                }
            }
        }
        this.snowless$lastMx = mx;
        this.snowless$lastMy = my;

        // Переносим по одному слоту с небольшим интервалом
        long now = System.currentTimeMillis();
        while (!this.snowless$moveQueue.isEmpty() && now - this.snowless$lastMoveMs >= SNOWLESS$MOVE_INTERVAL_MS) {
            Slot s = this.snowless$moveQueue.pollFirst();
            if (s == null || !s.hasStack() || !this.handler.slots.contains(s)) continue;
            mc.interactionManager.clickSlot(this.handler.syncId, s.id, 0, SlotActionType.QUICK_MOVE, mc.player);
            this.snowless$lastMoveMs = now;
        }
    }

    @Unique
    private void snowless$resetQuickMove() {
        this.snowless$moveQueue.clear();
        this.snowless$hoverSlot = null;
        this.snowless$lastMx = Double.NaN;
        this.snowless$lastMy = Double.NaN;
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void snowless$clearQuickMove(CallbackInfo ci) {
        snowless$resetQuickMove();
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