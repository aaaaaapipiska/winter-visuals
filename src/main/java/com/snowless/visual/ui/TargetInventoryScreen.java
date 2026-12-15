package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.TargetIntelTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Locale;

public class TargetInventoryScreen extends Screen {
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private float openAnim = 0f;
    private long lastNanos = System.nanoTime();

    public TargetInventoryScreen() {
        super(Text.literal("Target Inventory"));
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

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) { super.close(); return; }

        LivingEntity target = TargetIntelTracker.getInspectTarget();
        boolean fallbackSelf = (target == null);
        LivingEntity shown = fallbackSelf ? mc.player : target;

        ctx.fill(0, 0, this.width, this.height, GlassUi.applyAlpha(0x5205070C, ease));

        float w = 326f;
        float h = 194f;
        float x = (this.width - w) * 0.5f;
        float y = (this.height - h) * 0.5f;

        int accent = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.getUiAccent() : 0x3B82FF;
        int accentBright = GlassUi.brighten(accent, 0.34f);

        GlassUi.drawSoftShadow(ctx, x, y, w, h, 10f, 10f, GlassUi.applyAlpha(0x88000000, ease));
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, 10f,
                GlassUi.applyAlpha(0xE80C0F16, ease),
                GlassUi.applyAlpha(0xF2080A10, ease));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 10f, 0.9f, GlassUi.applyAlpha(0x58000000 | accent, ease));
        GlassUi.drawTopHighlight(ctx, x, y, w, 10f, GlassUi.applyAlpha(0x30FFFFFF, ease));

        // Шапка с головой, ником и ХП
        if (shown instanceof AbstractClientPlayerEntity ap) {
            PlayerSkinDrawer.draw(ctx, ap.getSkinTextures(), Math.round(x + 9f), Math.round(y + 8f), 18);
        }
        String name = shown.getName().getString();
        if (fallbackSelf) {
            name += Lang.tr(" (нет таргета)", " (no target)");
        }
        GlassUi.drawText(ctx, this.textRenderer, name, x + 32f, y + 9.5f, GlassUi.applyAlpha(0xFFF6F9FF, ease), 0.78f);

        String stats = String.format(Locale.US, "HP %.1f  •  ABS %.1f", com.snowless.visual.util.TargetHealth.health(shown), shown.getAbsorptionAmount());
        GlassUi.drawText(ctx, this.textRenderer, stats, x + 32f, y + 19.5f, GlassUi.applyAlpha(0xFF9EA9BC, ease), 0.58f);

        String closeHint = "[" + SnowlessClient.getKeyDisplayName(SnowlessClient.CONFIG.keyTargetInv) + " / ESC]";
        float hw = GlassUi.getTextWidth(this.textRenderer, closeHint, 0.56f);
        GlassUi.drawText(ctx, this.textRenderer, closeHint, x + w - hw - 9f, y + 11f, GlassUi.applyAlpha(0xFF8C97AB, ease), 0.56f);

        GlassUi.drawRoundedHorizontalGradient(ctx, x + 9f, y + 30f, w - 18f, 0.7f, 0f,
                GlassUi.applyAlpha(0x26FFFFFF, ease), GlassUi.applyAlpha(0x06FFFFFF, ease));

        ItemStack hovered = ItemStack.EMPTY;

        // ==================== ЛЕВАЯ КОЛОНКА: БРОНЯ + ЗАЧАРОВАНИЯ + ПРОЧНОСТЬ ====================
        float leftX = x + 9f;
        float leftW = 132f;
        GlassUi.drawText(ctx, this.textRenderer, Lang.tr("Броня и зачарования", "Armor & Enchantments"),
                leftX, y + 35f, GlassUi.applyAlpha(0xFFD2DCEC, ease), 0.62f);

        float ay = y + 46f;
        for (int i = 0; i < 4; i++) {
            ItemStack piece = shown.getEquippedStack(ARMOR_SLOTS[i]);
            boolean hov = isInside(mouseX, mouseY, leftX, ay, leftW, 24f);

            GlassUi.drawRoundedRect(ctx, leftX, ay, leftW, 24f, 5f,
                    GlassUi.applyAlpha(hov ? 0xAA1D2332 : 0x7A131722, ease));
            GlassUi.drawRoundedOutline(ctx, leftX, ay, leftW, 24f, 5f, 0.65f,
                    GlassUi.applyAlpha(hov ? (0x78000000 | accentBright) : 0x1EFFFFFF, ease));

            if (!piece.isEmpty()) {
                ctx.drawItem(piece, Math.round(leftX + 4f), Math.round(ay + 4f));
                if (hov) hovered = piece;

                int pct = TargetIntelTracker.getDurabilityPercent(piece);
                if (pct >= 0) {
                    int dCol = TargetIntelTracker.getDurabilityColor(pct);
                    String pStr = pct + "%";
                    float pw = GlassUi.getTextWidth(this.textRenderer, pStr, 0.58f);
                    GlassUi.drawText(ctx, this.textRenderer, pStr, leftX + leftW - pw - 5f, ay + 4.5f,
                            GlassUi.applyAlpha(0xFF000000 | dCol, ease), 0.58f);
                    // Мини-полоска прочности снизу карточки
                    float bw = leftW - 28f;
                    GlassUi.drawRoundedRect(ctx, leftX + 23f, ay + 20.5f, bw, 1.5f, 0.75f, GlassUi.applyAlpha(0x441B202C, ease));
                    GlassUi.drawRoundedRect(ctx, leftX + 23f, ay + 20.5f, Math.max(2f, bw * (pct / 100f)), 1.5f, 0.75f,
                            GlassUi.applyAlpha(0xEE000000 | dCol, ease));
                }

                List<String> ench = TargetIntelTracker.getShortEnchants(piece);
                if (ench.isEmpty()) {
                    GlassUi.drawText(ctx, this.textRenderer, Lang.tr("Без чар", "No enchants"),
                            leftX + 23f, ay + 9.0f, GlassUi.applyAlpha(0xFF6F798E, ease), 0.54f);
                } else {
                    String line1 = joinRange(ench, 0, Math.min(3, ench.size()));
                    GlassUi.drawText(ctx, this.textRenderer, line1, leftX + 23f, ay + 4.5f,
                            GlassUi.applyAlpha(0xFFC8E4FF, ease), 0.54f);
                    if (ench.size() > 3) {
                        String line2 = joinRange(ench, 3, Math.min(6, ench.size()));
                        GlassUi.drawText(ctx, this.textRenderer, line2, leftX + 23f, ay + 12.2f,
                                GlassUi.applyAlpha(0xFF9EB8D8, ease), 0.52f);
                    }
                }
            } else {
                GlassUi.drawText(ctx, this.textRenderer, Lang.tr("Пусто", "Empty"),
                        leftX + 23f, ay + 9.0f, GlassUi.applyAlpha(0xFF5A6376, ease), 0.56f);
            }
            ay += 27f;
        }

        // Руки (основная и вторая) под бронёй
        float hy = ay + 2f;
        float handW = (leftW - 4f) * 0.5f;
        ItemStack mainHand = shown.getMainHandStack();
        ItemStack offHand = shown.getOffHandStack();

        ItemStack h1 = drawHandSlot(ctx, leftX, hy, handW, 30f, Lang.tr("Осн.", "Main"), mainHand, mouseX, mouseY, ease, accentBright);
        ItemStack h2 = drawHandSlot(ctx, leftX + handW + 4f, hy, handW, 30f, Lang.tr("Втор.", "Off"), offHand, mouseX, mouseY, ease, accentBright);
        if (!h1.isEmpty()) hovered = h1;
        if (!h2.isEmpty()) hovered = h2;

        // ==================== ПРАВАЯ КОЛОНКА: ИНВЕНТАРЬ / ЗАМЕЧЕННЫЕ ПРЕДМЕТЫ (9×3) ====================
        float rightX = leftX + leftW + 10f;
        GlassUi.drawText(ctx, this.textRenderer, Lang.tr("Инвентарь цели (замеченное)", "Target Inventory (spotted)"),
                rightX, y + 35f, GlassUi.applyAlpha(0xFFD2DCEC, ease), 0.62f);

        List<ItemStack> spotted = fallbackSelf ? collectSelfInventory(mc) : TargetIntelTracker.getSpottedItems(shown);
        float gridX = rightX;
        float gridY = y + 46f;

        for (int i = 0; i < 27; i++) {
            int col = i % 9;
            int row = i / 9;
            float sx = gridX + col * 18.5f;
            float sy = gridY + row * 18.5f;
            boolean hov = isInside(mouseX, mouseY, sx, sy, 17f, 17f);

            GlassUi.drawRoundedRect(ctx, sx, sy, 17f, 17f, 3.2f,
                    GlassUi.applyAlpha(hov ? 0xAA232A3C : 0x70151A25, ease));
            if (hov) {
                GlassUi.drawRoundedOutline(ctx, sx, sy, 17f, 17f, 3.2f, 0.75f, GlassUi.applyAlpha(0x88000000 | accentBright, ease));
            }
            if (i < spotted.size()) {
                ItemStack st = spotted.get(i);
                if (!st.isEmpty()) {
                    ctx.drawItem(st, Math.round(sx + 0.5f), Math.round(sy + 0.5f));
                    ctx.drawStackOverlay(this.textRenderer, st, Math.round(sx + 0.5f), Math.round(sy + 0.5f));
                    if (hov) hovered = st;
                }
            }
        }

        // Информационная строка под сеткой + список активных КД цели
        float cdY = gridY + 3 * 18.5f + 6f;
        List<TargetIntelTracker.CooldownEntry> cds = TargetIntelTracker.getActiveCooldowns(shown);
        GlassUi.drawText(ctx, this.textRenderer,
                cds.isEmpty() ? Lang.tr("Активных КД сейчас нет", "No active cooldowns")
                        : Lang.tr("Активные КД цели:", "Active target CDs:"),
                rightX, cdY, GlassUi.applyAlpha(0xFF9EA9BC, ease), 0.58f);

        long nowMs = System.currentTimeMillis();
        float chipX = rightX;
        float chipY = cdY + 11f;
        int shownCds = Math.min(3, cds.size());
        for (int i = 0; i < shownCds; i++) {
            TargetIntelTracker.CooldownEntry cd = cds.get(i);
            float cw = 52f;
            GlassUi.drawRoundedRect(ctx, chipX, chipY, cw, 19f, 4.5f, GlassUi.applyAlpha(0x88141925, ease));
            GlassUi.drawRoundedOutline(ctx, chipX, chipY, cw, 19f, 4.5f, 0.7f, GlassUi.applyAlpha(0x70000000 | cd.accentRgb, ease));
            ctx.getMatrices().push();
            ctx.getMatrices().translate(chipX + 3f, chipY + 3.2f, 0f);
            ctx.getMatrices().scale(0.75f, 0.75f, 1f);
            ctx.drawItem(cd.icon, 0, 0);
            ctx.getMatrices().pop();
            String sec = String.format(Locale.US, "%.1fs", cd.getRemainingSeconds(nowMs));
            GlassUi.drawText(ctx, this.textRenderer, sec, chipX + 18f, chipY + 6.5f,
                    GlassUi.applyAlpha(0xFFF2F6FC, ease), 0.60f);
            chipX += cw + 4f;
        }

        if (!hovered.isEmpty()) {
            ctx.drawItemTooltip(this.textRenderer, hovered, mouseX, mouseY);
        }
    }

    private ItemStack drawHandSlot(DrawContext ctx, float x, float y, float w, float h, String lbl,
                                   ItemStack st, int mx, int my, float ease, int accentBright) {
        boolean hov = isInside(mx, my, x, y, w, h);
        GlassUi.drawRoundedRect(ctx, x, y, w, h, 5f, GlassUi.applyAlpha(hov ? 0xAA1D2332 : 0x7A131722, ease));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, 5f, 0.65f, GlassUi.applyAlpha(hov ? (0x78000000 | accentBright) : 0x1EFFFFFF, ease));
        GlassUi.drawText(ctx, this.textRenderer, lbl, x + 5f, y + 3.5f, GlassUi.applyAlpha(0xFF8C97AB, ease), 0.52f);

        if (!st.isEmpty()) {
            ctx.drawItem(st, Math.round(x + 5f), Math.round(y + 11.5f));
            ctx.drawStackOverlay(this.textRenderer, st, Math.round(x + 5f), Math.round(y + 11.5f));
            int pct = TargetIntelTracker.getDurabilityPercent(st);
            if (pct >= 0) {
                int col = TargetIntelTracker.getDurabilityColor(pct);
                GlassUi.drawText(ctx, this.textRenderer, pct + "%", x + 25f, y + 16f, GlassUi.applyAlpha(0xFF000000 | col, ease), 0.56f);
            } else {
                List<String> en = TargetIntelTracker.getShortEnchants(st);
                if (!en.isEmpty()) {
                    GlassUi.drawText(ctx, this.textRenderer, en.get(0), x + 24f, y + 16f, GlassUi.applyAlpha(0xFFC8E4FF, ease), 0.52f);
                }
            }
            if (hov) return st;
        }
        return ItemStack.EMPTY;
    }

    private static List<ItemStack> collectSelfInventory(MinecraftClient mc) {
        java.util.ArrayList<ItemStack> list = new java.util.ArrayList<>();
        for (int i = 0; i < 27; i++) {
            ItemStack st = mc.player.getInventory().getStack(i + 9);
            if (!st.isEmpty()) list.add(st);
        }
        return list;
    }

    private static String joinRange(List<String> list, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) sb.append(" • ");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        float w = 326f, h = 194f;
        float x = (this.width - w) * 0.5f;
        float y = (this.height - h) * 0.5f;
        if (!isInside(mouseX, mouseY, x, y, w, h)) {
            super.close();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_E
                || SnowlessClient.matchesTargetInvKey(keyCode, scanCode)) {
            super.close();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}