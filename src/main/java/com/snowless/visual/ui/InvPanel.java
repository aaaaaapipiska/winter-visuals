package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.mixin.SlotAccessor;
import com.snowless.visual.util.TargetHealth;
import com.snowless.visual.util.TargetIntelTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.Slot;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Инвентарь игрока в раскладке и стиле экрана «инвентарь цели» (B), плюс крафт 2×2.
 * Слоты — настоящие ванильные: мы только переставляем их координаты, поэтому клики,
 * перетаскивание, шифт-клик и подсказки работают как обычно.
 */
public final class InvPanel {
    // Компактно, примерно с ванильный инвентарь: броня тонкими строками, без лишних заголовков
    public static final int W = 294, H = 160;

    // Раскладка (локальные координаты панели, левый верхний угол предмета 16×16)
    private static final float LEFT_X = 9f, LEFT_W = 104f, CARD_H = 18f, CARD_STEP = 19f, CARDS_Y = 30f;
    private static final float HAND_Y = CARDS_Y + 4 * CARD_STEP + 2f, HAND_H = 20f;
    private static final float HAND_W = (LEFT_W - 3f) * 0.5f;
    private static final int GRID_X = 123, GRID_Y = 31, HOTBAR_Y = GRID_Y + 3 * 18 + 4;
    private static final int CRAFT_Y = 117, RESULT_X = GRID_X + 2 * 18 + 20, RESULT_Y = CRAFT_Y + 9;

    private static final Map<Slot, int[]> ORIGINAL = new WeakHashMap<>();

    private InvPanel() {}

    public static boolean enabled() {
        return SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.customInventory;
    }

    /** Ставит слоты обработчика игрока на места новой раскладки (или возвращает ванильные). */
    public static void layout(PlayerScreenHandler h, boolean custom) {
        for (int i = 0; i < h.slots.size(); i++) {
            Slot s = h.slots.get(i);
            int[] orig = ORIGINAL.computeIfAbsent(s, k -> new int[]{k.x, k.y});
            int x = orig[0], y = orig[1];
            if (custom) {
                int[] p = position(i);
                if (p != null) { x = p[0]; y = p[1]; }
            }
            ((SlotAccessor) s).snowless$setX(x);
            ((SlotAccessor) s).snowless$setY(y);
        }
    }

    private static int[] position(int idx) {
        if (idx == 0) return new int[]{RESULT_X, RESULT_Y};
        if (idx >= 1 && idx <= 4) { int k = idx - 1; return new int[]{GRID_X + (k % 2) * 18, CRAFT_Y + (k / 2) * 18}; }
        if (idx >= 5 && idx <= 8) return new int[]{Math.round(LEFT_X + 1f), Math.round(CARDS_Y + 1f + (idx - 5) * CARD_STEP)};
        if (idx >= 9 && idx <= 35) { int k = idx - 9; return new int[]{GRID_X + (k % 9) * 18, GRID_Y + (k / 9) * 18}; }
        if (idx >= 36 && idx <= 44) return new int[]{GRID_X + (idx - 36) * 18, HOTBAR_Y};
        if (idx == 45) return new int[]{Math.round(LEFT_X + HAND_W + 3f + 2f), Math.round(HAND_Y + 2f)};
        return null;
    }

    public static int recipeButtonX(int x) { return x + W - 29; }
    public static int recipeButtonY(int y) { return y + H - 27; }

    /** Фон, карточки брони, руки, клетки слотов и шапка. Сами предметы рисует ванильный экран. */
    public static void draw(DrawContext ctx, TextRenderer tr, PlayerScreenHandler h, float x, float y,
                            int mx, int my, float ease) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity pl = mc.player;
        if (pl == null) return;
        int accent = GlassUi.glassAccent(SnowlessClient.CONFIG.getUiAccent());
        int accentBright = GlassUi.brighten(accent, 0.34f);
        float w = W, hgt = H;

        GlassUi.drawSoftShadow(ctx, x, y, w, hgt, 10f, 10f, GlassUi.applyAlpha(0x88000000, ease));
        GlassUi.drawGlassSurface(ctx, x, y, w, hgt, 10f, 0f, -1,
                SnowlessClient.CONFIG.getInventoryColor(), accent, ease);
        GlassUi.drawRoundedHorizontalGradient(ctx, x + 9f, y + 24.7f, 85f, 1f, 0.5f,
                GlassUi.applyAlpha(0xBE000000 | accentBright, ease), accentBright);

        // Шапка: голова, ник, HP — одной строкой
        PlayerSkinDrawer.draw(ctx, pl.getSkinTextures(), Math.round(x + 9f), Math.round(y + 6f), 14);
        GlassUi.drawText(ctx, tr, pl.getName().getString(), x + 28f, y + 6.5f, GlassUi.applyAlpha(0xFFF6F9FF, ease), 0.68f);
        String stats = String.format(Locale.US, "HP %.1f  •  ABS %.1f  •  LVL %d  •  %s %d",
                TargetHealth.health(pl), pl.getAbsorptionAmount(), pl.experienceLevel, Lang.tr("Броня", "Armor"), pl.getArmor());
        GlassUi.drawText(ctx, tr, stats, x + 28f, y + 15f, GlassUi.applyAlpha(0xFFCAD1E1, ease), 0.5f);
        String hint = "[" + mc.options.inventoryKey.getBoundKeyLocalizedText().getString() + " / ESC]";
        float hw = GlassUi.getTextWidth(tr, hint, 0.5f);
        GlassUi.drawText(ctx, tr, hint, x + w - hw - 9f, y + 9f, GlassUi.applyAlpha(0xFFB6BFD1, ease), 0.5f);
        GlassUi.drawRoundedHorizontalGradient(ctx, x + 9f, y + 25f, w - 18f, 0.6f, 0f,
                GlassUi.applyAlpha(0x26FFFFFF, ease), GlassUi.applyAlpha(0x06FFFFFF, ease));

        // ===== Левая колонка: броня тонкими строками — предмет, чары, прочность =====
        float lx = x + LEFT_X;
        for (int i = 0; i < 4; i++) {
            float ay = y + CARDS_Y + i * CARD_STEP;
            ItemStack piece = h.slots.get(5 + i).getStack();
            boolean hov = inside(mx, my, lx, ay, LEFT_W, CARD_H);
            GlassUi.drawRoundedGradient(ctx, lx, ay, LEFT_W, CARD_H, 4f,
                    GlassUi.applyAlpha(hov ? 0x59000000 | accentBright : 0x343F4B61, ease),
                    GlassUi.applyAlpha(0x94101420, ease));
            if (hov) GlassUi.drawRoundedOutline(ctx, lx, ay, LEFT_W, CARD_H, 4f, 0.6f, GlassUi.applyAlpha(0x78000000 | accentBright, ease));
            if (!piece.isEmpty()) {
                float tx = lx + 20f;
                int pct = TargetIntelTracker.getDurabilityPercent(piece);
                float pw = 0f;
                if (pct >= 0) {
                    int dCol = TargetIntelTracker.getDurabilityColor(pct);
                    String pStr = pct + "%";
                    pw = GlassUi.getTextWidth(tr, pStr, 0.5f);
                    GlassUi.drawText(ctx, tr, pStr, lx + LEFT_W - pw - 4f, ay + 4f, GlassUi.applyAlpha(0xFF000000 | dCol, ease), 0.5f);
                    float bw = LEFT_W - 24f;
                    GlassUi.drawRoundedRect(ctx, tx, ay + 14.6f, bw, 1.2f, 0.6f, GlassUi.applyAlpha(0x441B202C, ease));
                    GlassUi.drawRoundedRect(ctx, tx, ay + 14.6f, Math.max(1.5f, bw * (pct / 100f)), 1.2f, 0.6f,
                            GlassUi.applyAlpha(0xDD000000 | dCol, ease));
                }
                List<String> ench = TargetIntelTracker.getShortEnchants(piece);
                float maxW = LEFT_W - 24f - pw - 3f;
                String line = ench.isEmpty() ? Lang.tr("без чар", "no enchants") : join(ench, 0, ench.size());
                GlassUi.drawText(ctx, tr, clip(tr, line, 0.48f, maxW), tx, ay + 4.3f,
                        GlassUi.applyAlpha(ench.isEmpty() ? 0xFFABB6CB : 0xFFC8E4FF, ease), 0.48f);
            }
        }

        // Руки: основная (выбранный слот хотбара, только показ) и вторая (настоящий слот)
        float hy = y + HAND_Y;
        drawHandCard(ctx, tr, lx, hy, Lang.tr("Осн.", "Main"), pl.getMainHandStack(), true, mx, my, ease, accentBright);
        drawHandCard(ctx, tr, lx + HAND_W + 3f, hy, Lang.tr("Втор.", "Off"), h.slots.get(45).getStack(), false, mx, my, ease, accentBright);

        // ===== Правая колонка: инвентарь, хотбар, крафт =====
        float rx = x + GRID_X - 1f;
        int sel = pl.getInventory().selectedSlot;
        for (int i = 9; i <= 44; i++) {
            Slot s = h.slots.get(i);
            boolean selected = i - 36 == sel;
            drawCell(ctx, x + s.x, y + s.y, inside(mx, my, x + s.x - 0.5f, y + s.y - 0.5f, 17f, 17f), selected, ease, accentBright);
        }
        GlassUi.drawRoundedHorizontalGradient(ctx, rx, y + HOTBAR_Y - 2.5f, 9 * 18f - 1f, 0.6f, 0f,
                GlassUi.applyAlpha(0x1EFFFFFF, ease), GlassUi.applyAlpha(0x04FFFFFF, ease));

        GlassUi.drawText(ctx, tr, Lang.tr("Крафт", "Crafting"), rx, y + CRAFT_Y - 8f, GlassUi.applyAlpha(0xFFB8C2D4, ease), 0.5f);
        for (int i = 1; i <= 4; i++) {
            Slot s = h.slots.get(i);
            drawCell(ctx, x + s.x, y + s.y, inside(mx, my, x + s.x - 0.5f, y + s.y - 0.5f, 17f, 17f), false, ease, accentBright);
        }
        // Стрелка к результату
        float ax = x + GRID_X + 2 * 18 + 3f, ayy = y + RESULT_Y + 8f;
        GlassUi.drawRoundedHorizontalGradient(ctx, ax, ayy - 0.6f, 12f, 1.2f, 0.6f,
                GlassUi.applyAlpha(0x22FFFFFF, ease), GlassUi.applyAlpha(0xAAFFFFFF, ease));
        Icons.glyph(ctx, "chev-r", ax + 13f, ayy, 2.2f, GlassUi.applyAlpha(0xCCFFFFFF, ease), 0f);
        Slot res = h.slots.get(0);
        boolean resHov = inside(mx, my, x + res.x - 3f, y + res.y - 3f, 22f, 22f);
        GlassUi.drawRoundedRect(ctx, x + res.x - 3f, y + res.y - 3f, 22f, 22f, 5f, GlassUi.applyAlpha(resHov ? 0xAA232A3C : 0x88151A25, ease));
        GlassUi.drawRoundedOutline(ctx, x + res.x - 3f, y + res.y - 3f, 22f, 22f, 5f, 0.75f,
                GlassUi.applyAlpha(res.hasStack() ? (0x90000000 | accentBright) : 0x26FFFFFF, ease));

        // Опыт справа от крафта
        float sx = x + RESULT_X + 28f, sy = y + CRAFT_Y + 3f;
        GlassUi.drawRoundedRect(ctx, sx, sy + 9f, 50f, 2.5f, 1.25f, GlassUi.applyAlpha(0x87050810, ease));
        float fill = 50f * pl.experienceProgress;
        if (fill > 0f) GlassUi.drawRoundedHorizontalGradient(ctx, sx, sy + 9f, fill, 2.5f, 1.25f,
                GlassUi.applyAlpha(0xFF000000 | accent, ease), GlassUi.applyAlpha(0xFF000000 | accentBright, ease));
        GlassUi.drawText(ctx, tr, Lang.tr("Опыт", "XP") + "  " + Math.round(pl.experienceProgress * 100f) + "%", sx, sy,
                GlassUi.applyAlpha(0xFFCAD1E1, ease), 0.5f);
    }

    private static String clip(TextRenderer tr, String s, float scale, float maxW) {
        if (GlassUi.getTextWidth(tr, s, scale) <= maxW) return s;
        int n = s.length();
        while (n > 1 && GlassUi.getTextWidth(tr, s.substring(0, n) + "..", scale) > maxW) n--;
        return s.substring(0, n) + "..";
    }

    private static void drawHandCard(DrawContext ctx, TextRenderer tr, float x, float y, String lbl, ItemStack st,
                                     boolean drawItem, int mx, int my, float ease, int accentBright) {
        boolean hov = inside(mx, my, x, y, HAND_W, HAND_H);
        GlassUi.drawRoundedGradient(ctx, x, y, HAND_W, HAND_H, 4f,
                    GlassUi.applyAlpha(hov ? 0x59000000 | accentBright : 0x343F4B61, ease),
                    GlassUi.applyAlpha(0x94101420, ease));
        if (hov) GlassUi.drawRoundedOutline(ctx, x, y, HAND_W, HAND_H, 4f, 0.6f, GlassUi.applyAlpha(0x78000000 | accentBright, ease));
        GlassUi.drawText(ctx, tr, lbl, x + 21f, y + 4f, GlassUi.applyAlpha(0xFFB6BFD1, ease), 0.46f);
        if (st.isEmpty()) return;
        if (drawItem) {
            ctx.drawItem(st, Math.round(x + 2f), Math.round(y + 2f));
            ctx.drawStackOverlay(tr, st, Math.round(x + 2f), Math.round(y + 2f));
        }
        int pct = TargetIntelTracker.getDurabilityPercent(st);
        if (pct >= 0) {
            GlassUi.drawText(ctx, tr, pct + "%", x + 21f, y + 11f, GlassUi.applyAlpha(0xFF000000 | TargetIntelTracker.getDurabilityColor(pct), ease), 0.48f);
        }
    }

    private static void drawCell(DrawContext ctx, float ix, float iy, boolean hov, boolean selected, float ease, int accentBright) {
        float sx = ix - 0.5f, sy = iy - 0.5f;
        GlassUi.drawGlassSlot(ctx, sx, sy, 17f, hov, selected, ease, accentBright);
    }

    private static String join(List<String> list, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) sb.append(" • ");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
