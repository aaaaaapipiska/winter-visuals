package com.snowless.visual.mixin;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.GlassUi;
import net.minecraft.client.MinecraftClient;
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
        int accentRgb = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;

        int topBg = 0xEA000000 | baseRgb;
        int botBg = 0xF0000000 | GlassUi.darken(baseRgb, 0.72f);
        int border = 0x80000000 | accentRgb;

        // Заменяем ванильный светло-серый фон на чистую скруглённую панель выбранного цвета
        GlassUi.drawRoundedGradient(context, x - 1f, y - 1f, backgroundWidth + 2f, backgroundHeight + 2f, 8f, topBg, botBg);
        GlassUi.drawRoundedOutline(context, x - 1f, y - 1f, backgroundWidth + 2f, backgroundHeight + 2f, 8f, 1.05f, border);

        // В инвентаре игрока рисуем тёмный бокс и модель персонажа поверх новой панели
        MinecraftClient client = MinecraftClient.getInstance();
        if ((Object) this instanceof InventoryScreen && client.player != null) {
            GlassUi.drawRoundedRect(context, x + 25f, y + 7f, 51f, 72f, 5f, 0xE6181B22);
            GlassUi.drawRoundedOutline(context, x + 25f, y + 7f, 51f, 72f, 5f, 0.8f, 0x35FFFFFF);
            InventoryScreen.drawEntity(context, x + 26, y + 8, x + 75, y + 78, 30, 0.0625f, (float) mouseX, (float) mouseY, client.player);
        }

        // Тёмно-серые клеточки для каждого слота
        for (Slot slot : this.handler.slots) {
            if (!slot.isEnabled()) continue;
            float sx = x + slot.x - 1f;
            float sy = y + slot.y - 1f;
            GlassUi.drawRoundedRect(context, sx, sy, 18f, 18f, 3f, 0xF0252831);
            GlassUi.drawRoundedOutline(context, sx, sy, 18f, 18f, 3f, 0.75f, 0x26FFFFFF);
        }
    }
}