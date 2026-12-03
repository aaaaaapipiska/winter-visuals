package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.config.SnowlessConfig.HudWidgetConfig;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.TargetTracker;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class HudRenderer {
    public static final int WIDGET_WATERMARK = 0;
    public static final int WIDGET_HOTKEYS = 1;
    public static final int WIDGET_COOLDOWNS = 2;
    public static final int WIDGET_POTIONS = 3;
    public static final int WIDGET_TARGET = 4;
    public static final int WIDGET_COUNT = 5;

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static LivingEntity lastTarget = null;
    private static float targetAlpha = 0f;
    private static float smoothHp = 1f;
    private static float damageLagHp = 1f;
    private static float smoothAbs = 0f;
    private static long lastNanos = System.nanoTime();

    private HudRenderer() {}

    public static HudWidgetConfig getWidgetConfig(int id) {
        SnowlessConfig c = SnowlessClient.CONFIG;
        return switch (id) {
            case WIDGET_WATERMARK -> c.widgetWatermark;
            case WIDGET_HOTKEYS -> c.widgetHotkeys;
            case WIDGET_COOLDOWNS -> c.widgetCooldowns;
            case WIDGET_POTIONS -> c.widgetPotions;
            default -> c.widgetTargetHud;
        };
    }

    public static String getWidgetName(int id) {
        return switch (id) {
            case WIDGET_WATERMARK -> "Watermark";
            case WIDGET_HOTKEYS -> "Hotkeys";
            case WIDGET_COOLDOWNS -> "Cooldowns";
            case WIDGET_POTIONS -> Lang.tr("Зелья", "Potions");
            default -> "Target HUD";
        };
    }

    public static void render(DrawContext context, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;
        if (client.currentScreen instanceof HudEditorScreen) return; // в редакторе виджеты рисует сам редактор

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (!cfg.hud) return;

        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        TextRenderer tr = client.textRenderer;
        boolean hideTopLeft = client.currentScreen instanceof ImpactOverlayScreen;

        if (cfg.hudWatermark && cfg.widgetWatermark.enabled && !hideTopLeft) {
            drawWidget(context, tr, client, WIDGET_WATERMARK, sw, sh, dt, false);
        }
        if (cfg.hudHotkeys && cfg.widgetHotkeys.enabled && !hideTopLeft) {
            drawWidget(context, tr, client, WIDGET_HOTKEYS, sw, sh, dt, false);
        }
        if (cfg.hudCooldowns && cfg.widgetCooldowns.enabled) {
            drawWidget(context, tr, client, WIDGET_COOLDOWNS, sw, sh, dt, false);
        }
        if (cfg.hudPotions && cfg.widgetPotions.enabled) {
            drawWidget(context, tr, client, WIDGET_POTIONS, sw, sh, dt, false);
        }
        if (cfg.widgetTargetHud.enabled) {
            drawWidget(context, tr, client, WIDGET_TARGET, sw, sh, dt, false);
        }
    }

    // Возвращает фактический экранный прямоугольник {x, y, w, h} отрисованного виджета
    public static float[] drawWidget(DrawContext ctx, TextRenderer tr, MinecraftClient client,
                                     int id, int sw, int sh, float dt, boolean preview) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        HudWidgetConfig wc = getWidgetConfig(id);
        float totalScale = wc.getScale() * cfg.getHudGlobalScale();
        float[] baseSize = measureBaseSize(tr, client, id, preview);
        if (baseSize == null) return null;

        float scaledW = baseSize[0] * totalScale;
        float scaledH = baseSize[1] * totalScale;
        float x = wc.getXPct() * Math.max(1f, sw - scaledW);
        float y = wc.getYPct() * Math.max(1f, sh - scaledH);

        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0f);
        ctx.getMatrices().scale(totalScale, totalScale, 1f);

        int rgb = wc.getRgb();
        float op = wc.getOpacity();

        switch (id) {
            case WIDGET_WATERMARK -> renderWatermarkLocal(ctx, tr, client, rgb, op);
            case WIDGET_HOTKEYS -> renderHotkeysLocal(ctx, tr, cfg, rgb, op, preview);
            case WIDGET_COOLDOWNS -> renderCooldownsLocal(ctx, tr, client, rgb, op, preview);
            case WIDGET_POTIONS -> renderPotionsLocal(ctx, tr, client, rgb, op, preview);
            default -> renderTargetLocal(ctx, tr, client, dt, rgb, op, preview);
        }

        ctx.getMatrices().pop();
        return new float[]{x, y, scaledW, scaledH};
    }

    private static float[] measureBaseSize(TextRenderer tr, MinecraftClient client, int id, boolean preview) {
        return switch (id) {
            case WIDGET_WATERMARK -> {
                String nick = client.getSession() != null ? client.getSession().getUsername() : "Snowless";
                if (nick.length() > 12) nick = nick.substring(0, 12);
                String line1 = nick + "  •  " + client.getCurrentFps() + " fps  •  " + LocalTime.now().format(TIME_FMT);
                float w1 = GlassUi.getTextWidth(tr, line1, 0.66f) + 26f;
                yield new float[]{Math.max(122f, w1), 32.5f};
            }
            case WIDGET_HOTKEYS -> {
                int rows = collectHotkeys(SnowlessClient.CONFIG, preview).size();
                if (rows == 0) yield null;
                yield new float[]{104f, 14.5f + rows * 11.5f + 4.5f};
            }
            case WIDGET_COOLDOWNS -> {
                int rows = collectCooldownCount(client, preview);
                if (rows == 0) yield null;
                yield new float[]{108f, 14.5f + rows * 13.5f + 4f};
            }
            case WIDGET_POTIONS -> {
                int rows = preview ? Math.max(2, client.player.getStatusEffects().size()) : client.player.getStatusEffects().size();
                if (rows == 0) yield null;
                yield new float[]{114f, 14.5f + rows * 11.5f + 4.5f};
            }
            default -> {
                if (!preview && TargetTracker.getTarget() == null && (lastTarget == null || targetAlpha <= 0.01f)) yield null;
                yield new float[]{132f, 36f};
            }
        };
    }

    private static void renderWatermarkLocal(DrawContext ctx, TextRenderer tr, MinecraftClient client, int accent, float op) {
        int bright = GlassUi.brighten(accent, 0.34f);
        String nick = client.getSession() != null ? client.getSession().getUsername() : "Snowless";
        if (nick.length() > 12) nick = nick.substring(0, 12);
        String line1 = nick + "  •  " + client.getCurrentFps() + " fps  •  " + LocalTime.now().format(TIME_FMT);
        float w1 = GlassUi.getTextWidth(tr, line1, 0.66f) + 26f;

        drawGlassBox(ctx, 0f, 0f, w1, 15.5f, 5f, accent, op);
        GlassUi.drawGlowCircle(ctx, 9.5f, 7.75f, 5.5f, GlassUi.applyAlpha(0x55000000 | accent, op));
        GlassUi.drawCircle(ctx, 9.5f, 7.75f, 2.3f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, line1, 17f, 4.8f, 0xFFF2F6FC, 0.66f);

        int px = (int) Math.floor(client.player.getX());
        int py = (int) Math.floor(client.player.getY());
        int pz = (int) Math.floor(client.player.getZ());
        int ping = 0;
        if (client.getNetworkHandler() != null) {
            PlayerListEntry e = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
            if (e != null) ping = e.getLatency();
        }
        String line2 = px + " " + py + " " + pz + "   •   " + ping + " ms";
        float w2 = GlassUi.getTextWidth(tr, line2, 0.62f) + 16f;
        drawGlassBox(ctx, 0f, 19f, w2, 13.5f, 4.5f, accent, op * 0.9f);
        GlassUi.drawText(ctx, tr, line2, 8f, 23.1f, 0xFFB8C3D6, 0.62f);
    }

    private static List<String[]> collectHotkeys(SnowlessConfig cfg, boolean preview) {
        List<String[]> list = new ArrayList<>();
        if (ImpactModeController.isEnabled()) list.add(new String[]{"Impact Mode", SnowlessClient.getKeyDisplayName(cfg.keyImpact)});
        if (CrushAuraController.isEnabled()) list.add(new String[]{"Crush Aura", SnowlessClient.getKeyDisplayName(cfg.keyCrushAura)});
        if (InspectCamera.isActive()) list.add(new String[]{"Inspect", SnowlessClient.getKeyDisplayName(cfg.keyInspect)});
        if (ZoomController.isActive()) list.add(new String[]{"Zoom", SnowlessClient.getKeyDisplayName(cfg.keyZoom)});
        if (list.isEmpty() && preview) {
            list.add(new String[]{"Impact Mode", SnowlessClient.getKeyDisplayName(cfg.keyImpact)});
            list.add(new String[]{"Zoom", SnowlessClient.getKeyDisplayName(cfg.keyZoom)});
        }
        return list;
    }

    private static void renderHotkeysLocal(DrawContext ctx, TextRenderer tr, SnowlessConfig cfg, int accent, float op, boolean preview) {
        List<String[]> active = collectHotkeys(cfg, preview);
        if (active.isEmpty()) return;
        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 104f, h = 14.5f + active.size() * 11.5f + 4.5f;

        drawGlassBox(ctx, 0f, 0f, w, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Hotkeys", 13f, 4.5f, 0xFFF2F6FC, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = 17f;
        for (String[] pair : active) {
            GlassUi.drawText(ctx, tr, pair[0], 6.5f, ry + 1.5f, 0xFFD2DCEC, 0.60f);
            String tag = "[" + pair[1] + "]";
            float kw = GlassUi.getTextWidth(tr, tag, 0.58f);
            GlassUi.drawText(ctx, tr, tag, w - kw - 6.5f, ry + 1.7f, 0xFF000000 | bright, 0.58f);
            ry += 11.5f;
        }
    }

    private static int collectCooldownCount(MinecraftClient client, boolean preview) {
        Set<Item> seen = new HashSet<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = client.player.getInventory().getStack(i);
            if (!st.isEmpty() && !seen.contains(st.getItem())
                    && client.player.getItemCooldownManager().getCooldownProgress(st, 0f) > 0.01f) {
                seen.add(st.getItem());
            }
        }
        ItemStack off = client.player.getOffHandStack();
        if (!off.isEmpty() && !seen.contains(off.getItem())
                && client.player.getItemCooldownManager().getCooldownProgress(off, 0f) > 0.01f) {
            seen.add(off.getItem());
        }
        return preview ? Math.max(1, seen.size()) : seen.size();
    }

    private static void renderCooldownsLocal(DrawContext ctx, TextRenderer tr, MinecraftClient client, int accent, float op, boolean preview) {
        List<ItemStack> stacks = new ArrayList<>();
        List<Float> progs = new ArrayList<>();
        Set<Item> seen = new HashSet<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = client.player.getInventory().getStack(i);
            if (st.isEmpty() || seen.contains(st.getItem())) continue;
            float p = client.player.getItemCooldownManager().getCooldownProgress(st, 0f);
            if (p > 0.01f) { seen.add(st.getItem()); stacks.add(st); progs.add(p); }
        }
        if (stacks.isEmpty() && preview) {
            stacks.add(new ItemStack(Items.ENDER_PEARL));
            progs.add(0.62f);
        }
        if (stacks.isEmpty()) return;

        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 108f, h = 14.5f + stacks.size() * 13.5f + 4f;
        drawGlassBox(ctx, 0f, 0f, w, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Cooldowns", 13f, 4.5f, 0xFFF2F6FC, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = 16.5f;
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack st = stacks.get(i);
            float p = progs.get(i);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(5.5f, ry + 0.8f, 0f);
            ctx.getMatrices().scale(0.66f, 0.66f, 1f);
            ctx.drawItem(st, 0, 0);
            ctx.getMatrices().pop();

            String name = st.getName().getString();
            if (name.length() > 11) name = name.substring(0, 11);
            GlassUi.drawText(ctx, tr, name, 18.5f, ry + 3.0f, 0xFFD6DFEE, 0.58f);
            String pct = Math.round(p * 100f) + "%";
            GlassUi.drawText(ctx, tr, pct, w - GlassUi.getTextWidth(tr, pct, 0.56f) - 6f, ry + 3.2f, 0xFF9EAAC0, 0.56f);
            float bw = w - 24f;
            GlassUi.drawRoundedRect(ctx, 18.5f, ry + 10.6f, bw, 1.6f, 0.8f, 0x441B202C);
            GlassUi.drawRoundedRect(ctx, 18.5f, ry + 10.6f, Math.max(2f, bw * p), 1.6f, 0.8f, 0xEE000000 | bright);
            ry += 13.5f;
        }
    }

    private static void renderPotionsLocal(DrawContext ctx, TextRenderer tr, MinecraftClient client, int accent, float op, boolean preview) {
        List<StatusEffectInstance> list = new ArrayList<>(client.player.getStatusEffects());
        boolean fake = list.isEmpty() && preview;
        if (list.isEmpty() && !preview) return;

        int rows = fake ? 2 : list.size();
        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 114f, h = 14.5f + rows * 11.5f + 4.5f;
        drawGlassBox(ctx, 0f, 0f, w, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, Lang.tr("Зелья", "Active potions"), 13f, 4.5f, 0xFFF2F6FC, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = 17f;
        if (fake) {
            drawPotionRow(ctx, tr, w, ry, 0xFF55C4FF, "Speed II", "1:45", false);
            drawPotionRow(ctx, tr, w, ry + 11.5f, 0xFFFF5566, "Strength II", "0:52", false);
            return;
        }
        for (StatusEffectInstance inst : list) {
            int potRgb = inst.getEffectType().value().getColor() & 0x00FFFFFF;
            String base = inst.getEffectType().value().getName().getString();
            String lvl = toRoman(inst.getAmplifier() + 1);
            String lbl = base + (lvl.isEmpty() ? "" : " " + lvl);
            if (lbl.length() > 14) lbl = lbl.substring(0, 14);
            drawPotionRow(ctx, tr, w, ry, 0xFF000000 | potRgb, lbl, formatDuration(inst), !inst.isInfinite() && inst.getDuration() < 100);
            ry += 11.5f;
        }
    }

    private static void drawPotionRow(DrawContext ctx, TextRenderer tr, float w, float ry, int dotCol, String lbl, String dur, boolean low) {
        GlassUi.drawCircle(ctx, 7.5f, ry + 4.4f, 1.8f, dotCol);
        GlassUi.drawText(ctx, tr, lbl, 12.5f, ry + 1.5f, 0xFFE2E9F5, 0.59f);
        GlassUi.drawText(ctx, tr, dur, w - GlassUi.getTextWidth(tr, dur, 0.58f) - 6f, ry + 1.7f, low ? 0xFFFF5566 : 0xFF9EAAC0, 0.58f);
    }

    private static void renderTargetLocal(DrawContext ctx, TextRenderer tr, MinecraftClient client,
                                          float dt, int accent, float op, boolean preview) {
        LivingEntity shown;
        float ease;
        if (preview) {
            shown = client.player;
            smoothHp = 0.76f;
            damageLagHp = 0.86f;
            smoothAbs = 0.25f;
            ease = 1.0f;
        } else {
            LivingEntity active = TargetTracker.getTarget();
            if (active != null && active.isAlive() && !active.isRemoved()) {
                if (lastTarget != active) {
                    smoothHp = getHpRatio(active);
                    damageLagHp = smoothHp;
                    smoothAbs = getAbsRatio(active);
                }
                lastTarget = active;
                targetAlpha = Math.min(1f, targetAlpha + dt * 11f);
            } else {
                targetAlpha = Math.max(0f, targetAlpha - dt * 7f);
                if (targetAlpha <= 0.01f) { lastTarget = null; return; }
            }
            if (lastTarget == null) return;
            shown = lastTarget;
            smoothHp = GlassUi.smooth(smoothHp, getHpRatio(shown), 14f, dt);
            smoothAbs = GlassUi.smooth(smoothAbs, getAbsRatio(shown), 12f, dt);
            damageLagHp = damageLagHp < smoothHp ? smoothHp : GlassUi.smooth(damageLagHp, smoothHp, 4.5f, dt);
            ease = GlassUi.easeOutCubic(targetAlpha);
        }

        int bright = GlassUi.brighten(accent, 0.38f);
        int dark = GlassUi.darken(accent, 0.55f);
        float cardW = 132f, cardH = 36f;

        drawGlassBox(ctx, 0f, 0f, cardW, cardH, 7.5f, accent, op * ease);

        int headSize = 24;
        float headX = 6f, headY = (cardH - headSize) * 0.5f;
        GlassUi.drawRoundedRect(ctx, headX - 1f, headY - 1f, headSize + 2f, headSize + 2f, 4f, GlassUi.applyAlpha(0xFF151923, ease));

        String rawName = shown.getName().getString();
        if (rawName.length() > 14) rawName = rawName.substring(0, 14);

        if (shown instanceof AbstractClientPlayerEntity tp) {
            PlayerSkinDrawer.draw(ctx, tp.getSkinTextures(), Math.round(headX), Math.round(headY), headSize);
            if (shown.hurtTime > 0) {
                GlassUi.drawRoundedRect(ctx, headX, headY, headSize, headSize, 2.5f,
                        GlassUi.applyAlpha(0xFFFF2438, (shown.hurtTime / 10f) * 0.48f * ease));
            }
        } else {
            String init = rawName.isEmpty() ? "?" : rawName.substring(0, 1).toUpperCase(Locale.ROOT);
            GlassUi.drawText(ctx, tr, init, headX + (headSize - GlassUi.getTextWidth(tr, init, 1f)) * 0.5f, headY + 7.5f,
                    GlassUi.applyAlpha(0xFFFFFFFF, ease), 1f);
        }

        float infoX = headX + headSize + 7f;
        float barW = cardW - infoX - 7.5f;
        GlassUi.drawText(ctx, tr, rawName, infoX, 6.0f, GlassUi.applyAlpha(0xFFF6F9FF, ease), 0.74f);
        String dist = preview ? "2.4m" : String.format(Locale.US, "%.1fm", client.player.distanceTo(shown));
        GlassUi.drawText(ctx, tr, dist, cardW - GlassUi.getTextWidth(tr, dist, 0.56f) - 7.5f, 6.8f,
                GlassUi.applyAlpha(0xFF8B97AD, ease), 0.56f);

        float hp = preview ? 15.2f : Math.max(0f, shown.getHealth());
        float abs = preview ? 4.0f : Math.max(0f, shown.getAbsorptionAmount());
        String hpStr = String.format(Locale.US, "HP: %.1f", hp);
        GlassUi.drawText(ctx, tr, hpStr, infoX, 15.6f, GlassUi.applyAlpha(0xFFC5D0E2, ease), 0.63f);
        if (abs > 0.1f) {
            GlassUi.drawText(ctx, tr, String.format(Locale.US, " (%.1f)", abs),
                    infoX + GlassUi.getTextWidth(tr, hpStr, 0.63f), 15.6f, GlassUi.applyAlpha(0xFFFFD452, ease), 0.63f);
        }

        float barY = 25.5f, barH = 4.8f;
        GlassUi.drawRoundedRect(ctx, infoX, barY, barW, barH, 2.4f, GlassUi.applyAlpha(0xFF171B26, ease));
        if (damageLagHp > 0.01f) {
            GlassUi.drawRoundedRect(ctx, infoX, barY, Math.max(barH, barW * Math.min(1f, damageLagHp)), barH, 2.4f, GlassUi.applyAlpha(0x55FFFFFF, ease));
        }
        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            GlassUi.drawSoftShadow(ctx, infoX, barY, fillW, barH, 2.4f, 3f, GlassUi.applyAlpha(0x45000000 | accent, ease));
            GlassUi.drawRoundedHorizontalGradient(ctx, infoX, barY, fillW, barH, 2.4f,
                    GlassUi.applyAlpha(0xFF000000 | dark, ease), GlassUi.applyAlpha(0xFF000000 | bright, ease));
        }
        if (smoothAbs > 0.005f) {
            GlassUi.drawRoundedHorizontalGradient(ctx, infoX, barY + barH - 1.5f, Math.max(3f, barW * Math.min(1f, smoothAbs)), 1.5f, 0.75f,
                    GlassUi.applyAlpha(0xFFE5A924, ease), GlassUi.applyAlpha(0xFFFFE57A, ease));
        }
    }

    private static void drawGlassBox(DrawContext ctx, float x, float y, float w, float h, float r, int accent, float opacity) {
        float bgOp = Math.max(0.12f, Math.min(1f, opacity));
        GlassUi.drawSoftShadow(ctx, x, y, w, h, r, 4.5f, GlassUi.applyAlpha(0x58000000, bgOp));
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, r,
                GlassUi.applyAlpha(0xD80D1017, bgOp),
                GlassUi.applyAlpha(0xE4090B11, bgOp));
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, r, 0.78f, GlassUi.applyAlpha(0x48000000 | accent, Math.min(1f, bgOp + 0.15f)));
        GlassUi.drawTopHighlight(ctx, x, y, w, r, GlassUi.applyAlpha(0x28FFFFFF, bgOp));
    }

    private static float getHpRatio(LivingEntity e) { return Math.max(0f, Math.min(1f, e.getHealth() / Math.max(1f, e.getMaxHealth()))); }
    private static float getAbsRatio(LivingEntity e) { return Math.max(0f, Math.min(1f, e.getAbsorptionAmount() / Math.max(1f, e.getMaxHealth()))); }

    private static String formatDuration(StatusEffectInstance inst) {
        if (inst.isInfinite()) return "∞";
        int sec = Math.max(0, inst.getDuration() / 20);
        return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
    }

    private static String toRoman(int lvl) {
        return switch (lvl) { case 1 -> ""; case 2 -> "II"; case 3 -> "III"; case 4 -> "IV"; case 5 -> "V"; default -> String.valueOf(lvl); };
    }
}