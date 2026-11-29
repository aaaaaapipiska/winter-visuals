package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.UiRenderUtils;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public class ClickGuiScreen extends Screen {
    private record ToggleItem(String name, String desc, BooleanSupplier getter, Consumer<Boolean> setter) {}

    private final List<ToggleItem> items;
    private int panelX, panelY;
    private final int panelW = 240;
    private final int rowH = 30;

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        SnowlessConfig c = SnowlessClient.CONFIG;
        this.items = List.of(
                new ToggleItem("Custom Sky", "Зимнее звёздное небо", () -> c.customSky, v -> c.customSky = v),
                new ToggleItem("White Crystals", "Белые парящие кристаллы", () -> c.whiteCrystals, v -> c.whiteCrystals = v),
                new ToggleItem("Target ESP", "Белые кольца вокруг цели", () -> c.targetEsp, v -> c.targetEsp = v),
                new ToggleItem("China Hat", "Ледяная шляпа (F5)", () -> c.chinaHat, v -> c.chinaHat = v),
                new ToggleItem("Snow Steps", "Всегда хруст снега", () -> c.snowSteps, v -> c.snowSteps = v),
                new ToggleItem("Winter HUD", "Верхний островок и Target HUD", () -> c.hud, v -> c.hud = v)
        );
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // Лёгкое затемнение вместо тяжёлого размытия
        context.fill(0, 0, this.width, this.height, 0x66060B14);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);

        int panelH = 48 + items.size() * rowH + 10;
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;

        UiRenderUtils.drawFrostedPanel(ctx, panelX, panelY, panelW, panelH, 0xDF0A0F18, 0x88E2F7FF);

        // Заголовок
        ctx.drawTextWithShadow(this.textRenderer, SnowlessClient.NAME, panelX + 14, panelY + 12, 0xFFFFFFFF);
        ctx.drawTextWithShadow(this.textRenderer, "Right Shift / ESC", panelX + 14, panelY + 25, 0x88B8D8E8);
        ctx.fill(panelX + 12, panelY + 39, panelX + panelW - 12, panelY + 40, 0x33D8F3FF);

        int y = panelY + 46;
        for (ToggleItem item : items) {
            boolean enabled = item.getter().getAsBoolean();
            boolean hovered = mouseX >= panelX + 10 && mouseX <= panelX + panelW - 10 && mouseY >= y && mouseY <= y + rowH - 4;

            int rowBg = enabled ? 0x33E0F7FF : (hovered ? 0x22FFFFFF : 0x14FFFFFF);
            int rowBorder = enabled ? 0x99FFFFFF : 0x28FFFFFF;
            UiRenderUtils.drawFrostedPanel(ctx, panelX + 10, y, panelW - 20, rowH - 4, rowBg, rowBorder);

            ctx.drawTextWithShadow(this.textRenderer, item.name(), panelX + 18, y + 5, enabled ? 0xFFFFFFFF : 0xFF9FB2C4);
            ctx.drawTextWithShadow(this.textRenderer, item.desc(), panelX + 18, y + 15, 0x77CFE6F5);

            // Переключатель ON / OFF
            String state = enabled ? "ON" : "OFF";
            int sw = this.textRenderer.getWidth(state);
            ctx.drawTextWithShadow(this.textRenderer, state, panelX + panelW - 18 - sw, y + 9, enabled ? 0xFFE6FAFF : 0x668899AA);

            y += rowH;
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int y = panelY + 46;
            for (ToggleItem item : items) {
                if (mouseX >= panelX + 10 && mouseX <= panelX + panelW - 10 && mouseY >= y && mouseY <= y + rowH - 4) {
                    item.setter().accept(!item.getter().getAsBoolean());
                    SnowlessClient.CONFIG.save();
                    return true;
                }
                y += rowH;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}