package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.StructureTracker;
import com.snowless.visual.util.TargetTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

public final class HudRenderer {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    // 9x9 пиксель-арт сердца: 0=пусто, 1=контур, 2=основной цвет, 3=блик
    private static final int[][] HEART_PIXELS = {
            {0, 1, 1, 0, 0, 0, 1, 1, 0},
            {1, 2, 2, 1, 0, 1, 2, 2, 1},
            {1, 3, 2, 2, 1, 2, 2, 2, 1},
            {1, 2, 2, 2, 2, 2, 2, 2, 1},
            {1, 2, 2, 2, 2, 2, 2, 2, 1},
            {0, 1, 2, 2, 2, 2, 2, 1, 0},
            {0, 0, 1, 2, 2, 2, 1, 0, 0},
            {0, 0, 0, 1, 2, 1, 0, 0, 0},
            {0, 0, 0, 0, 1, 0, 0, 0, 0}
    };

    // 9x9 пиксель-арт голода: 0=пусто, 1=контур, 2=мясо, 3=блик, 4=косточка
    private static final int[][] FOOD_PIXELS = {
            {0, 0, 0, 0, 1, 1, 1, 0, 0},
            {0, 0, 0, 1, 2, 3, 2, 1, 0},
            {0, 0, 1, 2, 3, 2, 2, 2, 1},
            {0, 0, 1, 2, 2, 2, 2, 2, 1},
            {0, 0, 1, 2, 2, 2, 2, 1, 0},
            {0, 1, 4, 1, 2, 2, 1, 0, 0},
            {1, 4, 4, 4, 1, 1, 0, 0, 0},
            {1, 4, 1, 4, 1, 0, 0, 0, 0},
            {0, 1, 0, 1, 0, 0, 0, 0, 0}
    };

    private static LivingEntity lastTarget = null;
    private static float targetAlpha = 0f;
    private static float smoothHp = 1f;
    private static float damageLagHp = 1f;
    private static long lastNanos = System.nanoTime();

    private HudRenderer() {}

    public static void render(DrawContext context, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        TextRenderer tr = client.textRenderer;
        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;

        if (SnowlessClient.CONFIG.impactOverlayHud && !(client.currentScreen instanceof ImpactOverlayScreen)) {
            renderImpactTopLeftBadge(context, tr, accent);
        }

        if (!SnowlessClient.CONFIG.hud) return;

        renderTopBar(context, tr, client, sw, accent);
        renderStructureTrackerHud(context, tr, client, sw, accent);
        renderLeftTargetHud(context, tr, client, sh, dt, accent);
    }

    // ==================== КАСТОМНЫЕ СЕРДЦА ====================
    public static void renderCustomHearts(DrawContext context, PlayerEntity player, int x, int y, int lines,
                                          int regeneratingHeartIndex, float maxHealth, int health,
                                          int absorption, boolean blinking) {
        int baseRgb = SnowlessClient.CONFIG.getHeartColor() & 0x00FFFFFF;
        if (player.hasStatusEffect(StatusEffects.POISON)) {
            baseRgb = 0x7ED957;
        } else if (player.hasStatusEffect(StatusEffects.WITHER)) {
            baseRgb = 0x3A3442;
        } else if (player.isFrozen()) {
            baseRgb = 0x62D8FF;
        }

        int normalHearts = MathHelper.ceil(maxHealth / 2.0f);
        int absHearts = MathHelper.ceil(absorption / 2.0f);
        int outlineCol = blinking ? 0xFFF2F6FF : 0xEB0A0C12;
        int emptyFill = 0xA8161A24;

        for (int i = normalHearts + absHearts - 1; i >= 0; i--) {
            int row = i / 10;
            int col = i % 10;
            int hx = x + col * 8;
            int hy = y - row * lines;

            if (health + absorption <= 4 && ((player.age + i) % 3 == 0)) {
                hy += (i % 2 == 0) ? -1 : 1;
            }
            if (i == regeneratingHeartIndex) {
                hy -= 2;
            }

            boolean isAbs = i >= normalHearts;
            int fillRgb = isAbs ? 0xFFFFD045 : baseRgb;
            int hiRgb = GlassUi.brighten(fillRgb, 0.42f);

            int state;
            if (isAbs) {
                int idx = i - normalHearts;
                int v = (idx + 1) * 2;
                state = v <= absorption ? 2 : (v - 1 == absorption ? 1 : 0);
            } else {
                int v = (i + 1) * 2;
                state = v <= health ? 2 : (v - 1 == health ? 1 : 0);
            }

            drawPixelHeart(context, hx, hy, state, outlineCol, emptyFill, 0xFF000000 | fillRgb, 0xFF000000 | hiRgb);
        }
    }

    private static void drawPixelHeart(DrawContext context, int x, int y, int state,
                                       int outlineCol, int emptyCol, int fillCol, int hiCol) {
        for (int py = 0; py < 9; py++) {
            for (int px = 0; px < 9; px++) {
                int cell = HEART_PIXELS[py][px];
                if (cell == 0) continue;
                int col;
                if (cell == 1) {
                    col = outlineCol;
                } else {
                    boolean filled = (state == 2) || (state == 1 && px <= 4);
                    if (!filled) {
                        col = emptyCol;
                    } else {
                        col = (cell == 3) ? hiCol : fillCol;
                    }
                }
                context.fill(x + px, y + py, x + px + 1, y + py + 1, col);
            }
        }
    }

    // ==================== КАСТОМНЫЙ ГОЛОД + НАСЫЩЕННОСТЬ ====================
    public static void renderCustomHungerAndSaturation(DrawContext context, PlayerEntity player, int top, int right) {
        int food = player.getHungerManager().getFoodLevel();
        float sat = Math.max(0f, Math.min(20f, player.getHungerManager().getSaturationLevel()));
        boolean showSat = SnowlessClient.CONFIG.showSaturation;

        int foodRgb = SnowlessClient.CONFIG.getHungerColor() & 0x00FFFFFF;
        if (player.hasStatusEffect(StatusEffects.HUNGER)) {
            foodRgb = 0x6BBF59;
        }
        int foodHi = GlassUi.brighten(foodRgb, 0.38f);
        int satOutlineCol = 0xFFFFD84D;
        int darkOutline = 0xEB0A0C12;
        int emptyCol = 0xA8161A24;
        int boneCol = 0xFFE6DCC8;
        int emptyBoneCol = 0x885C5966;

        for (int i = 0; i < 10; i++) {
            int fx = right - i * 8 - 9;
            int fy = top;

            if (sat <= 0.0f && player.age % Math.max(1, food * 3 + 1) == 0 && (i % 2 == 0)) {
                fy += (player.age % 2 == 0 ? 1 : -1);
            }

            int v = (i + 1) * 2;
            int foodState = v <= food ? 2 : (v - 1 == food ? 1 : 0);

            int satState = 0;
            if (showSat && sat > 0.05f) {
                if (sat >= v - 0.1f) {
                    satState = 2;
                } else if (sat >= v - 1.1f) {
                    satState = 1;
                }
            }

            drawPixelFood(context, fx, fy, foodState, satState, darkOutline, satOutlineCol,
                    emptyCol, 0xFF000000 | foodRgb, 0xFF000000 | foodHi, boneCol, emptyBoneCol);
        }

        if (showSat) {
            float barW = 81f;
            float barH = 2.0f;
            float bx = right - barW;
            float by = top + 10.0f;
            GlassUi.drawRoundedRect(context, bx, by, barW, barH, 1.0f, 0x9912151E);
            if (sat > 0.05f) {
                float fillW = Math.max(2.5f, barW * (sat / 20.0f));
                GlassUi.drawRoundedHorizontalGradient(context, right - fillW, by, fillW, barH, 1.0f,
                        0xFFFFA828, 0xFFFFEA70);
            }
        }
    }

    private static void drawPixelFood(DrawContext context, int x, int y, int foodState, int satState,
                                      int darkOutline, int satOutline, int emptyCol,
                                      int fillCol, int hiCol, int boneCol, int emptyBoneCol) {
        for (int py = 0; py < 9; py++) {
            for (int px = 0; px < 9; px++) {
                int cell = FOOD_PIXELS[py][px];
                if (cell == 0) continue;
                int col;
                if (cell == 1) {
                    boolean hasSatBorder = (satState == 2) || (satState == 1 && px >= 4);
                    col = hasSatBorder ? satOutline : darkOutline;
                } else if (cell == 4) {
                    col = (foodState > 0) ? boneCol : emptyBoneCol;
                } else {
                    boolean filled = (foodState == 2) || (foodState == 1 && px >= 4);
                    if (!filled) {
                        col = emptyCol;
                    } else {
                        col = (cell == 3) ? hiCol : fillCol;
                    }
                }
                context.fill(x + px, y + py, x + px + 1, y + py + 1, col);
            }
        }
    }

    // ==================== ПАНЕЛЬ IMPACT СЛЕВА СВЕРХУ ====================
    private static void renderImpactTopLeftBadge(DrawContext context, TextRenderer tr, int accent) {
        boolean on = ImpactModeController.isEnabled();
        boolean tracking = ImpactModeController.isTracking();
        int accentBright = GlassUi.brighten(accent, 0.32f);

        String title = "Impact Mode";
        String status = ImpactModeController.getStatusLabel();
        String keys = "[" + SnowlessClient.getKeyDisplayName(SnowlessClient.CONFIG.keyCursor) + "] настройки";

        float x = 8f;
        float y = 8f;
        float w = 132f;
        float h = 28f;

        GlassUi.drawRoundedGradient(context, x, y, w, h, 6.5f, 0xCC0D1017, 0xD8090B10);
        GlassUi.drawRoundedOutline(context, x, y, w, h, 6.5f, 0.85f,
                tracking ? (0xCC000000 | accentBright) : (on ? (0x66000000 | accent) : 0x26FFFFFF));

        int dotCol = tracking ? (0xFF000000 | accentBright) : (on ? 0xFFFFD452 : 0xFF5D6678);
        if (on) {
            GlassUi.drawGlowCircle(context, x + 10.5f, y + 10.5f, 5.5f, tracking ? (0x4A000000 | accent) : 0x36FFD452);
        }
        GlassUi.drawCircle(context, x + 10.5f, y + 10.5f, 2.3f, dotCol);

        GlassUi.drawText(context, tr, title, x + 17f, y + 7.2f, 0xFFF2F6FC, 0.72f);

        float stW = GlassUi.getTextWidth(tr, status, 0.60f);
        float pillW = stW + 8f;
        float pillX = x + w - pillW - 6f;
        GlassUi.drawRoundedRect(context, pillX, y + 5.8f, pillW, 10f, 3.2f,
                tracking ? (0x44000000 | accent) : 0x441B202C);
        GlassUi.drawText(context, tr, status, pillX + 4f, y + 8.0f,
                tracking ? 0xFFFFFFFF : (on ? 0xFFFFE184 : 0xFF8C96A8), 0.60f);

        String targetName = ImpactModeController.getLockedTargetName();
        String sub = !targetName.isEmpty() ? ("Цель: " + targetName) : keys;
        if (sub.length() > 21) sub = sub.substring(0, 21);
        GlassUi.drawText(context, tr, sub, x + 17f, y + 17.5f, 0xFF94A0B6, 0.58f);
    }

    // ==================== ВЕРХНЯЯ ПЛАШКА ====================
    private static void renderTopBar(DrawContext context, TextRenderer tr, MinecraftClient client, int sw, int accent) {
        String timeStr = LocalTime.now().format(TIME_FMT);
        String fpsStr = client.getCurrentFps() + " fps";
        String text = timeStr + "  •  Snowless  •  " + fpsStr;

        float textW = GlassUi.getTextWidth(tr, text, 0.80f);
        float pillW = textW + 20f;
        float pillH = 16f;
        float x = (sw - pillW) * 0.5f;
        float y = 6f;

        GlassUi.drawRoundedRect(context, x, y, pillW, pillH, 5f, 0xCC0D0F14);
        GlassUi.drawRoundedOutline(context, x, y, pillW, pillH, 5f, 0.9f, 0x70000000 | accent);
        GlassUi.drawText(context, tr, text, x + 10f, y + 4.5f, 0xFFEAEFF7, 0.80f);
    }

    // ==================== ПОИСК ДАНЖЕЙ И СПАВНЕРОВ СПРАВА ====================
    private static void renderStructureTrackerHud(DrawContext context, TextRenderer tr, MinecraftClient client, int sw, int accent) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.structureTracker || client.player == null) return;
        List<StructureTracker.Entry> list = StructureTracker.getEntries();
        if (list.isEmpty()) return;

        float rowH = 12.5f;
        float panelW = 148f;
        float panelH = 19f + list.size() * rowH + 4f;
        float x = sw - panelW - 8f;
        float y = 28f;

        GlassUi.drawRoundedGradient(context, x, y, panelW, panelH, 6.5f, 0xCC0D1017, 0xDA090B11);
        GlassUi.drawRoundedOutline(context, x, y, panelW, panelH, 6.5f, 0.85f, 0x55000000 | accent);

        GlassUi.drawText(context, tr, "Данжи рядом", x + 7f, y + 5.5f, 0xFFF2F6FC, 0.70f);
        String cnt = String.valueOf(list.size());
        float cw = GlassUi.getTextWidth(tr, cnt, 0.62f);
        GlassUi.drawText(context, tr, cnt, x + panelW - cw - 7f, y + 6.0f, 0xFF94A0B6, 0.62f);

        float py = y + 18f;
        for (StructureTracker.Entry e : list) {
            GlassUi.drawCircle(context, x + 9.5f, py + 4.0f, 2.1f, 0xFF000000 | e.color);

            String label = e.label;
            if (label.length() > 18) label = label.substring(0, 18);
            GlassUi.drawText(context, tr, label, x + 15f, py + 1.2f, 0xFFE5ECF7, 0.62f);

            int yDiff = e.pos.getY() - client.player.getBlockY();
            String yArrow = yDiff > 5 ? "▲" : (yDiff < -5 ? "▼" : "•");
            String meta = Math.round(e.distance) + "m " + yArrow + e.pos.getY();
            float mw = GlassUi.getTextWidth(tr, meta, 0.56f);
            GlassUi.drawText(context, tr, meta, x + panelW - mw - 6.5f, py + 1.6f, 0xFF9AA6BC, 0.56f);

            py += rowH;
        }
    }

    // ==================== НОВЫЙ TARGET HUD (СЛЕВА ЧУТЬ ВЫШЕ СЕРЕДИНЫ) ====================
    private static void renderLeftTargetHud(DrawContext context, TextRenderer tr, MinecraftClient client, int sh, float dt, int accent) {
        LivingEntity active = TargetTracker.getTarget();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            if (lastTarget != active) {
                float initRatio = getHpRatio(active);
                smoothHp = initRatio;
                damageLagHp = initRatio;
            }
            lastTarget = active;
            targetAlpha = Math.min(1f, targetAlpha + dt * 10.5f);
        } else {
            targetAlpha = Math.max(0f, targetAlpha - dt * 6.5f);
            if (targetAlpha <= 0.01f) {
                lastTarget = null;
                return;
            }
        }

        if (lastTarget == null) return;

        float targetRatio = getHpRatio(lastTarget);
        smoothHp += (targetRatio - smoothHp) * Math.min(1f, dt * 14.0f);
        if (damageLagHp < smoothHp) {
            damageLagHp = smoothHp;
        } else {
            damageLagHp += (smoothHp - damageLagHp) * Math.min(1f, dt * 3.8f);
        }

        float ease = 1f - (float) Math.pow(1f - targetAlpha, 3);
        int accentBright = GlassUi.brighten(accent, 0.34f);

        float cardW = 148f;
        float cardH = 44f;
        float x = 10f - (1f - ease) * 14f;
        float y = Math.max(44f, sh * 0.40f - cardH * 0.5f);

        GlassUi.drawSoftShadow(context, x, y, cardW, cardH, 8.5f, 8f, GlassUi.applyAlpha(0x6E000000, ease));
        GlassUi.drawRoundedGradient(context, x, y, cardW, cardH, 8.5f,
                GlassUi.applyAlpha(0xDE0E1119, ease),
                GlassUi.applyAlpha(0xEA090B11, ease));
        GlassUi.drawRoundedOutline(context, x, y, cardW, cardH, 8.5f, 0.9f,
                GlassUi.applyAlpha(0x55000000 | accent, ease));
        GlassUi.drawTopHighlight(context, x, y, cardW, 8.5f, GlassUi.applyAlpha(0x26FFFFFF, ease));

        GlassUi.drawRoundedRect(context, x + 2.0f, y + 7f, 2.2f, cardH - 14f, 1.1f,
                GlassUi.applyAlpha(0xFF000000 | accentBright, ease));

        int headSize = 28;
        float headX = x + 8.5f;
        float headY = y + (cardH - headSize) * 0.5f;
        GlassUi.drawRoundedRect(context, headX - 1.2f, headY - 1.2f, headSize + 2.4f, headSize + 2.4f, 4.5f,
                GlassUi.applyAlpha(0xFF191D28, ease));
        GlassUi.drawRoundedOutline(context, headX - 1.2f, headY - 1.2f, headSize + 2.4f, headSize + 2.4f, 4.5f, 0.7f,
                GlassUi.applyAlpha(0x36FFFFFF, ease));

        String rawName = lastTarget.getName().getString();
        if (rawName.length() > 13) rawName = rawName.substring(0, 13);

        if (lastTarget instanceof AbstractClientPlayerEntity targetPlayer) {
            PlayerSkinDrawer.draw(context, targetPlayer.getSkinTextures(), Math.round(headX), Math.round(headY), headSize);
            if (lastTarget.hurtTime > 0) {
                float hurtAlpha = (lastTarget.hurtTime / 10.0f) * 0.48f * ease;
                GlassUi.drawRoundedRect(context, headX, headY, headSize, headSize, 3f, GlassUi.applyAlpha(0xFFFF2438, hurtAlpha));
            }
        } else {
            String initial = rawName.isEmpty() ? "?" : rawName.substring(0, 1).toUpperCase(Locale.ROOT);
            float iw = GlassUi.getTextWidth(tr, initial, 1.15f);
            GlassUi.drawText(context, tr, initial, headX + (headSize - iw) * 0.5f, headY + 9f,
                    GlassUi.applyAlpha(0xFFFFFFFF, ease), 1.15f);
        }

        float infoX = headX + headSize + 7.5f;
        float rightEdge = x + cardW - 8f;
        float barW = rightEdge - infoX;

        GlassUi.drawText(context, tr, rawName, infoX, y + 7.5f, GlassUi.applyAlpha(0xFFF6F9FF, ease), 0.78f);

        if (client.player != null) {
            String distStr = String.format(Locale.US, "%.1fm", client.player.distanceTo(lastTarget));
            float dw = GlassUi.getTextWidth(tr, distStr, 0.58f);
            GlassUi.drawRoundedRect(context, rightEdge - dw - 6f, y + 6.5f, dw + 6f, 9.5f, 3f,
                    GlassUi.applyAlpha(0x601A202E, ease));
            GlassUi.drawText(context, tr, distStr, rightEdge - dw - 3f, y + 8.5f,
                    GlassUi.applyAlpha(0xFFA8B5CC, ease), 0.58f);
        }

        float hp = Math.max(0f, lastTarget.getHealth());
        float maxHp = Math.max(1f, lastTarget.getMaxHealth());
        float abs = Math.max(0f, lastTarget.getAbsorptionAmount());

        String hpStr = String.format(Locale.US, "%.1f", hp);
        GlassUi.drawText(context, tr, hpStr + " HP", infoX, y + 19.0f,
                GlassUi.applyAlpha(0xFFD5DFEE, ease), 0.66f);

        if (abs > 0.1f) {
            float hpW = GlassUi.getTextWidth(tr, hpStr + " HP", 0.66f);
            String absStr = String.format(Locale.US, " +%.1f", abs);
            GlassUi.drawText(context, tr, absStr, infoX + hpW + 1f, y + 19.0f,
                    GlassUi.applyAlpha(0xFFFFD85A, ease), 0.64f);
        }

        String pctStr = Math.round(targetRatio * 100f) + "%";
        float pw = GlassUi.getTextWidth(tr, pctStr, 0.60f);
        GlassUi.drawText(context, tr, pctStr, rightEdge - pw, y + 19.5f,
                GlassUi.applyAlpha(0xFF8F9CB2, ease), 0.60f);

        float barY = y + 30.5f;
        float barH = 5.5f;
        GlassUi.drawRoundedRect(context, infoX, barY, barW, barH, 2.75f, GlassUi.applyAlpha(0xFF171B26, ease));

        if (damageLagHp > 0.01f) {
            float lagW = Math.max(barH, barW * Math.min(1f, damageLagHp));
            GlassUi.drawRoundedRect(context, infoX, barY, lagW, barH, 2.75f,
                    GlassUi.applyAlpha(0x55FFFFFF, ease));
        }

        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            int hpStart = (smoothHp < 0.30f) ? 0xFFFF2E46 : accent;
            int hpEnd = GlassUi.brighten(hpStart, 0.36f);
            GlassUi.drawRoundedHorizontalGradient(context, infoX, barY, fillW, barH, 2.75f,
                    GlassUi.applyAlpha(0xFF000000 | hpStart, ease),
                    GlassUi.applyAlpha(0xFF000000 | hpEnd, ease));
        }

        if (abs > 0.1f) {
            float absRatio = Math.min(1f, abs / maxHp);
            float absW = Math.max(3f, barW * absRatio);
            GlassUi.drawRoundedHorizontalGradient(context, infoX, barY + barH + 1.5f, absW, 1.6f, 0.8f,
                    GlassUi.applyAlpha(0xFFFFB22E, ease),
                    GlassUi.applyAlpha(0xFFFFEA70, ease));
        }
    }

    private static float getHpRatio(LivingEntity entity) {
        float max = Math.max(1f, entity.getMaxHealth());
        return Math.max(0f, Math.min(1f, entity.getHealth() / max));
    }
}