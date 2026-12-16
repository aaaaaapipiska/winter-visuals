package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.GlassUi;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HandledScreen.class)
public abstract class HandledScreenMixin<T extends ScreenHandler> {

    @Shadow
    protected int x;

    @Shadow
    protected int y;

    @Shadow
    protected int backgroundWidth;

    @Shadow
    protected int backgroundHeight;

    @Shadow
    @Final
    protected T handler;

    @Inject(method = "renderBackground", at = @At("TAIL"))
    private void snowless$customInventory(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.customInventory) return;
        // Инвентарь игрока рисуется целиком своей панелью (InventoryScreenMixin)
        if ((Object) this instanceof InventoryScreen) return;

        int baseRgb = SnowlessClient.CONFIG.getInventoryColor() & 0x00FFFFFF;
        int accent = GlassUi.glassAccent(SnowlessClient.CONFIG.getUiAccent());
        GlassUi.drawGlassSurface(context, x - 1f, y - 1f, backgroundWidth + 2f, backgroundHeight + 2f,
                8f, 0f, -1, baseRgb, accent, 1f);

        for (Slot slot : this.handler.slots) {
            if (!slot.isEnabled()) continue;
            float sx = x + slot.x - 0.5f;
            float sy = y + slot.y - 0.5f;
            boolean hover = mouseX >= sx && mouseX < sx + 17f && mouseY >= sy && mouseY < sy + 17f;
            GlassUi.drawGlassSlot(context, sx, sy, 17f, hover, false, 1f, GlassUi.brighten(accent, 0.34f));
        }
    }
}