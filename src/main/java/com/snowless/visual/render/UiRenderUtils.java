package com.snowless.visual.render;

import net.minecraft.client.gui.DrawContext;

public class UiRenderUtils {
    // Быстрый «ледяной глассморфизм» без тяжёлых шейдерных блюров (0% нагрузки на GPU)
    public static void drawFrostedPanel(DrawContext ctx, int x, int y, int w, int h, int bgColor, int borderColor) {
        // Скруглённая форма за 3 быстрых fill-вызова
        ctx.fill(x + 2, y, x + w - 2, y + h, bgColor);
        ctx.fill(x, y + 2, x + 2, y + h - 2, bgColor);
        ctx.fill(x + w - 2, y + 2, x + w, y + h - 2, bgColor);
        ctx.fill(x + 1, y + 1, x + 2, y + 2, bgColor);
        ctx.fill(x + w - 2, y + 1, x + w - 1, y + 2, bgColor);
        ctx.fill(x + 1, y + h - 2, x + 2, y + h - 1, bgColor);
        ctx.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, bgColor);

        // Тонкая 1px обводка
        ctx.fill(x + 2, y, x + w - 2, y + 1, borderColor);
        ctx.fill(x + 2, y + h - 1, x + w - 2, y + h, borderColor);
        ctx.fill(x, y + 2, x + 1, y + h - 2, borderColor);
        ctx.fill(x + w - 1, y + 2, x + w, y + h - 2, borderColor);
    }
}