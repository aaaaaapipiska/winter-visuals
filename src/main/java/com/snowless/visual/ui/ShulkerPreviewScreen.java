package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.ShulkerPreviewUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.collection.DefaultedList;
import org.lwjgl.glfw.GLFW;

public class ShulkerPreviewScreen extends Screen {
    private final ItemStack shulker;
    private final DefaultedList<ItemStack> items;
    private final Screen parent;
    private float openAnim = 0f;
    private long lastNanos = System.nanoTime();

    public ShulkerPreviewScreen(ItemStack shulker, Screen parent) {
        super(shulker.getName());
        this.shulker = shulker.copy();
        this.items = ShulkerPreviewUtil.getContents(this.shulker);
        this.parent = parent;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {}

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;
        openAnim = Math.min(1f, openAnim + dt * 9.0f);
        float ease = GlassUi.easeOutCubic(openAnim);

        ctx.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x4805070C, ease));

        float w = 9 * 18 + 16;
        float h = 3 * 18 + 30;
        float x = (this.width - w) * 0.5f;
        float y = (this.height - h) * 0.5f;
        int accent = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getUiAccent() : 0x3B82FF;

        GlassUi.drawSoftShadow(ctx, x, y, w, h, 9f, 8f, GlassUi.applyAlpha(0x80000000, ease));
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, 9f,
                GlassUi.applyAlpha(0xE80C0F16, ease),
                GlassUi.applyAlpha(0xF2080A10, ease));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 9f, 0.9f, GlassUi.applyAlpha(0x66000000 | accent, ease));
        GlassUi.drawTopHighlight(ctx, x, y, w, 9f, GlassUi.applyAlpha(0x30FFFFFF, ease));

        String title = shulker.getName().getString();
        GlassUi.drawText(ctx, this.textRenderer, title, x + 8f, y + 7.5f, GlassUi.applyAlpha(0xFFF4F7FC, ease), 0.76f);
        GlassUi.drawText(ctx, this.textRenderer, "ESC", x + w - 24f, y + 8f, GlassUi.applyAlpha(0xFF8C97AB, ease), 0.62f);

        float gridX = x + 8f;
        float gridY = y + 22f;
        ItemStack hovered = ItemStack.EMPTY;

        for (int i = 0; i < 27; i++) {
            int col = i % 9;
            int row = i / 9;
            float sx = gridX + col * 18f;
            float sy = gridY + row * 18f;
            boolean hov = mouseX >= sx && mouseX <= sx + 17f && mouseY >= sy && mouseY <= sy + 17f;

            GlassUi.drawRoundedRect(ctx, sx, sy, 16.5f, 16.5f, 3.2f,
                    GlassUi.applyAlpha(hov ? 0xAA232A3C : 0x70161B26, ease));
            if (hov) {
                GlassUi.drawRoundedOutline(ctx, sx, sy, 16.5f, 16.5f, 3.2f, 0.75f, GlassUi.applyAlpha(0x88000000 | accent, ease));
            }

            ItemStack st = items.get(i);
            if (!st.isEmpty()) {
                ctx.drawItem(st, Math.round(sx + 0.25f), Math.round(sy + 0.25f));
                ctx.drawStackOverlay(this.textRenderer, st, Math.round(sx + 0.25f), Math.round(sy + 0.25f));
                if (hov) hovered = st;
            }
        }

        if (!hovered.isEmpty()) {
            ctx.drawItemTooltip(this.textRenderer, hovered, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        float w = 9 * 18 + 16;
        float h = 3 * 18 + 30;
        float x = (this.width - w) * 0.5f;
        float y = (this.height - h) * 0.5f;
        if (mouseX < x || mouseX > x + w || mouseY < y || mouseY > y + h) {
            closeBack();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_E) {
            closeBack();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void closeBack() {
        MinecraftClient.getInstance().setScreen(parent);
    }
}