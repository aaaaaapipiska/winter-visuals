package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.OffhandSwapManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class SwapWheelScreen extends Screen {
    private float openAnim = 0.0f;
    private boolean closing = false;
    private int hoveredIndex = -1;
    private boolean hoveredAutoSlot = false;
    private float autoAssignPulse = 0.0f;
    private long lastFrameNanos = System.nanoTime();

    public SwapWheelScreen() {
        super(Text.literal("Offhand Swap"));
    }

    private void requestClose() {
        closing = true;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastFrameNanos) / 1_000_000_000f));
        lastFrameNanos = now;

        if (closing) {
            openAnim = Math.max(0.0f, openAnim - dt * 11.0f);
            if (openAnim <= 0.01f) {
                super.close();
                return;
            }
        } else {
            openAnim = Math.min(1.0f, openAnim + dt * 9.0f);
        }

        autoAssignPulse = GlassUi.smooth(autoAssignPulse, 0.0f, 9.0f, dt);

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) {
            super.close();
            return;
        }

        float ease = GlassUi.easeOutCubic(openAnim);
        float scale = 0.86f + 0.14f * ease;

        int accent = SnowlessClient.CONFIG != null ? (SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF) : 0xFF334B;
        int accentBright = GlassUi.brighten(accent, 0.30f);

        // Мягкая виньетка фокуса
        context.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x3805070B, ease));

        float cx = this.width * 0.5f;
        float cy = this.height * 0.5f - 18.0f;
        float outerR = 76.0f;
        float innerR = 27.0f;
        float itemOrbitR = 51.5f;

        List<OffhandSwapManager.SwappableEntry> items = OffhandSwapManager.collectInventoryItems(mc.player);
        int count = items.size();

        // Определяем наведение на сектор кольца
        hoveredIndex = -1;
        if (!closing && count > 0) {
            double dx = mouseX - cx;
            double dy = mouseY - cy;
            double dist = Math.hypot(dx, dy);
            if (dist >= innerR * 0.9f && dist <= outerR * 1.15f) {
                double ang = Math.atan2(dy, dx) + Math.PI * 0.5; // 0 = строго сверху
                if (ang < 0) ang += Math.PI * 2.0;
                double step = (Math.PI * 2.0) / count;
                int idx = (int) Math.floor(((ang + step * 0.5) % (Math.PI * 2.0)) / step);
                if (idx >= 0 && idx < count) {
                    hoveredIndex = idx;
                }
            }
        }

        // Координаты нижнего слота Авто-тотема
        float slotW = 136.0f;
        float slotH = 32.0f;
        float slotX = cx - slotW * 0.5f;
        float slotY = cy + outerR + 14.0f;
        hoveredAutoSlot = !closing && isInside(mouseX, mouseY, slotX, slotY, slotW, slotH);

        context.getMatrices().push();
        context.getMatrices().translate(cx, cy, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-cx, -cy, 0f);

        // ================= КРУГЛАЯ СТЕКЛЯННАЯ ПАНЕЛЬ =================
        GlassUi.drawGlowCircle(context, cx, cy, outerR + 14f, GlassUi.applyAlpha(0x48000000, ease));
        GlassUi.drawCircle(context, cx, cy, outerR, GlassUi.applyAlpha(0xD40C0F16, ease));
        GlassUi.drawRing(context, cx, cy, outerR, 1.15f, GlassUi.applyAlpha(0x34FFFFFF, ease));
        GlassUi.drawRing(context, cx, cy, innerR, 1.0f, GlassUi.applyAlpha(0x30FFFFFF, ease));

        if (count > 0) {
            double step = (Math.PI * 2.0) / count;
            for (int i = 0; i < count; i++) {
                OffhandSwapManager.SwappableEntry entry = items.get(i);
                double a = -Math.PI * 0.5 + i * step;
                float ix = cx + (float) Math.cos(a) * itemOrbitR;
                float iy = cy + (float) Math.sin(a) * itemOrbitR;
                boolean hov = (i == hoveredIndex);

                // Разделительные лучи между секторами
                if (count > 1) {
                    double divA = a - step * 0.5;
                    float x1 = cx + (float) Math.cos(divA) * (innerR + 2f);
                    float y1 = cy + (float) Math.sin(divA) * (innerR + 2f);
                    float x2 = cx + (float) Math.cos(divA) * (outerR - 2f);
                    float y2 = cy + (float) Math.sin(divA) * (outerR - 2f);
                    GlassUi.drawLine(context, x1, y1, x2, y2, 0.75f, GlassUi.applyAlpha(0x1EFFFFFF, ease));
                }

                // Подсветка ячейки (красно-акцентная для талисманов, ледяная для сфер)
                int badgeCol = entry.isTotem ? (0xFF000000 | accent) : 0xFF38C8FF;
                if (hov) {
                    GlassUi.drawGlowCircle(context, ix, iy, 22f, GlassUi.applyAlpha(0x55000000 | (badgeCol & 0x00FFFFFF), ease));
                    GlassUi.drawCircle(context, ix, iy, 15.5f, GlassUi.applyAlpha(0x44000000 | (badgeCol & 0x00FFFFFF), ease));
                    GlassUi.drawRing(context, ix, iy, 15.5f, 1.0f, GlassUi.applyAlpha(0xDDFFFFFF, ease));
                } else {
                    GlassUi.drawCircle(context, ix, iy, 13.5f, GlassUi.applyAlpha(0x66171B26, ease));
                }

                // Отрисовка 3D-иконки предмета
                float itemScale = hov ? 1.18f : 1.0f;
                context.getMatrices().push();
                context.getMatrices().translate(ix, iy, 0f);
                context.getMatrices().scale(itemScale, itemScale, 1f);
                context.drawItem(entry.stack, -8, -8);
                context.getMatrices().pop();

                if (entry.stack.getCount() > 1) {
                    String cnt = String.valueOf(entry.stack.getCount());
                    GlassUi.drawTextShadow(context, this.textRenderer, cnt, ix + 4f, iy + 4f,
                            GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.65f);
                }
            }
        } else {
            String empty = "Нет талисманов / сфер";
            float ew = GlassUi.getTextWidth(this.textRenderer, empty, 0.66f);
            GlassUi.drawText(context, this.textRenderer, empty, cx - ew * 0.5f, cy + outerR - 20f,
                    GlassUi.applyAlpha(0xFF7D879B, ease), 0.66f);
        }

        // ================= ЦЕНТРАЛЬНЫЙ ХАБ (ЛЕВАЯ РУКА + НАЗВАНИЕ) =================
        GlassUi.drawCircle(context, cx, cy, innerR - 1f, GlassUi.applyAlpha(0xEE11141D, ease));
        ItemStack offhand = mc.player.getOffHandStack();
        if (!offhand.isEmpty()) {
            context.drawItem(offhand, Math.round(cx) - 8, Math.round(cy) - 8);
        } else {
            String lh = "Рука";
            float lhw = GlassUi.getTextWidth(this.textRenderer, lh, 0.62f);
            GlassUi.drawText(context, this.textRenderer, lh, cx - lhw * 0.5f, cy - 3f,
                    GlassUi.applyAlpha(0xFF6B7488, ease), 0.62f);
        }

        // Подпись выбранного элемента над кругом
        if (hoveredIndex >= 0 && hoveredIndex < count) {
            OffhandSwapManager.SwappableEntry hovEntry = items.get(hoveredIndex);
            String title = hovEntry.stack.getName().getString();
            if (title.length() > 26) title = title.substring(0, 26);
            String hint = hovEntry.isTotem ? "ЛКМ — в руку   •   ПКМ — в автосвап" : "ЛКМ — взять сферу в левую руку";

            float tw = GlassUi.getTextWidth(this.textRenderer, title, 0.78f);
            float hw = GlassUi.getTextWidth(this.textRenderer, hint, 0.62f);
            float pillW = Math.max(tw, hw) + 18f;
            float pillY = cy - outerR - 30f;

            GlassUi.drawRoundedRect(context, cx - pillW * 0.5f, pillY, pillW, 24f, 6f, GlassUi.applyAlpha(0xD80D1017, ease));
            GlassUi.drawRoundedOutline(context, cx - pillW * 0.5f, pillY, pillW, 24f, 6f, 0.8f,
                    GlassUi.applyAlpha(0x66000000 | accent, ease));
            GlassUi.drawText(context, this.textRenderer, title, cx - tw * 0.5f, pillY + 4f,
                    GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.78f);
            GlassUi.drawText(context, this.textRenderer, hint, cx - hw * 0.5f, pillY + 14.5f,
                    GlassUi.applyAlpha(0xFF9AA5B8, ease), 0.62f);
        }

        // ================= НИЖНИЙ СЛОТ АВТОСВАПА ТОТЕМОВ =================
        boolean autoOn = SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.autoTotem;
        int slotBorder = GlassUi.lerpColor(
                hoveredAutoSlot ? 0x55FFFFFF : 0x28FFFFFF,
                0xCC000000 | accentBright,
                Math.max(autoOn ? 0.55f : 0f, autoAssignPulse)
        );
        GlassUi.drawSoftShadow(context, slotX, slotY, slotW, slotH, 8f, 6f, GlassUi.applyAlpha(0x66000000, ease));
        GlassUi.drawRoundedGradient(context, slotX, slotY, slotW, slotH, 8f,
                GlassUi.applyAlpha(0xDC11141E, ease),
                GlassUi.applyAlpha(0xE60B0D14, ease));
        GlassUi.drawRoundedOutline(context, slotX, slotY, slotW, slotH, 8f, 0.9f, GlassUi.applyAlpha(slotBorder, ease));

        // Ячейка под иконку талисмана слева в нижней плашке
        float boxX = slotX + 6f;
        float boxY = slotY + 5f;
        float boxS = 22f;
        GlassUi.drawRoundedRect(context, boxX, boxY, boxS, boxS, 5f, GlassUi.applyAlpha(0xFF191D29, ease));
        GlassUi.drawRoundedOutline(context, boxX, boxY, boxS, boxS, 5f, 0.75f,
                GlassUi.applyAlpha(autoOn ? (0x88000000 | accentBright) : 0x26FFFFFF, ease));

        ItemStack autoStack = OffhandSwapManager.getAutoTotemDisplayStack(mc.player);
        if (!autoStack.isEmpty()) {
            context.drawItem(autoStack, Math.round(boxX) + 3, Math.round(boxY) + 3);
        } else {
            GlassUi.drawRing(context, boxX + boxS * 0.5f, boxY + boxS * 0.5f, 4.5f, 0.9f,
                    GlassUi.applyAlpha(0xFF565E70, ease));
        }

        String autoTitle = autoStack.isEmpty() ? "Слот автосвапа" : autoStack.getName().getString();
        if (autoTitle.length() > 15) autoTitle = autoTitle.substring(0, 15);
        GlassUi.drawText(context, this.textRenderer, autoTitle, boxX + boxS + 7f, slotY + 6.5f,
                GlassUi.applyAlpha(0xFFF3F6FC, ease), 0.70f);

        String sub = autoOn
                ? ("Авто-тотем • ≤" + Math.round(SnowlessClient.CONFIG.getAutoTotemHealth()) + " HP")
                : "Авто-тотем выключен";
        GlassUi.drawText(context, this.textRenderer, sub, boxX + boxS + 7f, slotY + 17.5f,
                GlassUi.applyAlpha(autoOn ? (0xEE000000 | accentBright) : 0xFF7D879B, ease), 0.60f);

        context.getMatrices().pop();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return true;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return true;

        List<OffhandSwapManager.SwappableEntry> items = OffhandSwapManager.collectInventoryItems(mc.player);

        // Клик по элементу на кольце
        if (hoveredIndex >= 0 && hoveredIndex < items.size()) {
            OffhandSwapManager.SwappableEntry entry = items.get(hoveredIndex);
            if (button == 0) {
                // ЛКМ — плавно берём талисман или сферу в левую руку
                OffhandSwapManager.swapToOffhand(mc, entry.containerSlot);
                requestClose();
                return true;
            } else if (button == 1 && entry.isTotem) {
                // ПКМ — назначаем этот талисман в нижний слот Авто-тотема
                OffhandSwapManager.assignAutoTotem(mc.player, entry.invIndex);
                autoAssignPulse = 1.0f;
                return true;
            }
        }

        // Клик по нижнему слоту Авто-тотема
        if (hoveredAutoSlot) {
            if (button == 0) {
                // Перебираем доступные талисманы из инвентаря в слот автосвапа
                List<OffhandSwapManager.SwappableEntry> totems = items.stream().filter(e -> e.isTotem).toList();
                if (!totems.isEmpty()) {
                    int curInv = OffhandSwapManager.resolveAutoTotemInvIndex(mc.player);
                    int nextPos = 0;
                    for (int i = 0; i < totems.size(); i++) {
                        if (totems.get(i).invIndex == curInv) {
                            nextPos = (i + 1) % totems.size();
                            break;
                        }
                    }
                    OffhandSwapManager.assignAutoTotem(mc.player, totems.get(nextPos).invIndex);
                    autoAssignPulse = 1.0f;
                } else if (SnowlessClient.CONFIG != null) {
                    SnowlessClient.CONFIG.autoTotem = !SnowlessClient.CONFIG.autoTotem;
                    SnowlessClient.CONFIG.save();
                }
                return true;
            } else if (button == 1 && SnowlessClient.CONFIG != null) {
                SnowlessClient.CONFIG.autoTotem = !SnowlessClient.CONFIG.autoTotem;
                SnowlessClient.CONFIG.save();
                autoAssignPulse = 1.0f;
                return true;
            }
        }

        if (button == 0 || button == 1) {
            requestClose();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || SnowlessClient.matchesSwapKey(keyCode, scanCode)) {
            requestClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}