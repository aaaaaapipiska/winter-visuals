package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.GlassUi;
import com.snowless.visual.ui.ShulkerPreviewScreen;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.hit.HitResult;

public final class ShulkerPreviewUtil {
    private static boolean prevUsePressed = false;

    private ShulkerPreviewUtil() {}

    public static boolean isShulker(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock;
    }

    public static DefaultedList<ItemStack> getContents(ItemStack shulker) {
        DefaultedList<ItemStack> list = DefaultedList.ofSize(27, ItemStack.EMPTY);
        if (!isShulker(shulker)) return list;
        ContainerComponent container = shulker.get(DataComponentTypes.CONTAINER);
        if (container != null) {
            container.copyTo(list);
        }
        return list;
    }

    // Открытие просмотра по ПКМ в воздух, когда шалкер в руке (ПКМ по блоку ставит его как обычно)
    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.shulkerPreview) {
            prevUsePressed = false;
            return;
        }
        if (client == null || client.player == null || client.currentScreen != null) {
            prevUsePressed = false;
            return;
        }

        boolean useNow = client.options.useKey.isPressed();
        if (useNow && !prevUsePressed) {
            boolean lookingAtAir = client.crosshairTarget == null || client.crosshairTarget.getType() == HitResult.Type.MISS;
            if (lookingAtAir) {
                ItemStack main = client.player.getMainHandStack();
                ItemStack off = client.player.getOffHandStack();
                ItemStack target = isShulker(main) ? main : (isShulker(off) ? off : ItemStack.EMPTY);
                if (!target.isEmpty()) {
                    client.setScreen(new ShulkerPreviewScreen(target, null));
                }
            }
        }
        prevUsePressed = useNow;
    }

    // HUD-превью, когда игрок держит шалкер в основной или второй руке
    public static void renderHandHud(DrawContext ctx, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.shulkerPreview) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden || mc.currentScreen != null) return;

        ItemStack main = mc.player.getMainHandStack();
        ItemStack off = mc.player.getOffHandStack();
        ItemStack shulker = isShulker(main) ? main : (isShulker(off) ? off : ItemStack.EMPTY);
        if (shulker.isEmpty()) return;

        int sw = ctx.getScaledWindowWidth();
        int sh = ctx.getScaledWindowHeight();
        float boxW = 9 * 18 + 12;
        float boxH = 3 * 18 + 24;
        float x = sw - boxW - 10f;
        float y = sh - boxH - 10f;

        drawShulkerBoxPopup(ctx, mc, shulker, x, y, 0.92f);
    }

    public static void drawShulkerBoxPopup(DrawContext ctx, MinecraftClient mc, ItemStack shulker, float x, float y, float alpha) {
        DefaultedList<ItemStack> items = getContents(shulker);
        int accent = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getUiAccent() : 0x3B82FF;
        float w = 9 * 18 + 12;
        float h = 3 * 18 + 24;

        GlassUi.drawSoftShadow(ctx, x, y, w, h, 8f, 6f, GlassUi.applyAlpha(0x70000000, alpha));
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, 8f,
                GlassUi.applyAlpha(0xE00C0F16, alpha),
                GlassUi.applyAlpha(0xEC080A10, alpha));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 8f, 0.85f, GlassUi.applyAlpha(0x55000000 | accent, alpha));
        GlassUi.drawTopHighlight(ctx, x, y, w, 8f, GlassUi.applyAlpha(0x28FFFFFF, alpha));

        String title = shulker.getName().getString();
        if (title.length() > 22) title = title.substring(0, 22) + "…";
        GlassUi.drawText(ctx, mc.textRenderer, title, x + 7f, y + 6.5f, GlassUi.applyAlpha(0xFFF2F6FC, alpha), 0.70f);

        float gridX = x + 6f;
        float gridY = y + 18f;
        for (int i = 0; i < 27; i++) {
            int col = i % 9;
            int row = i / 9;
            float sx = gridX + col * 18f;
            float sy = gridY + row * 18f;
            GlassUi.drawRoundedRect(ctx, sx, sy, 16.5f, 16.5f, 3f, GlassUi.applyAlpha(0x66161B26, alpha));
            ItemStack st = items.get(i);
            if (!st.isEmpty()) {
                ctx.drawItem(st, Math.round(sx + 0.25f), Math.round(sy + 0.25f));
                ctx.drawStackOverlay(mc.textRenderer, st, Math.round(sx + 0.25f), Math.round(sy + 0.25f));
            }
        }
    }
}