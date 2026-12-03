package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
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

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class HudRenderer {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static LivingEntity lastTarget = null;
    private static float targetAlpha = 0f;
    private static float smoothHp = 1f;
    private static float damageLagHp = 1f;
    private static float smoothAbs = 0f;
    private static long lastNanos = System.nanoTime();

    private HudRenderer() {}

    public static void render(DrawContext context, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        SnowlessConfig cfg = SnowlessClient.CONFIG;
        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        TextRenderer tr = client.textRenderer;
        int accent = cfg.getUiAccent() & 0x00FFFFFF;

        if (!cfg.hud) return;

        float wmBottomY = 8f;
        float wmRightX = 8f;
        if (cfg.hudWatermark && !(client.currentScreen instanceof ImpactOverlayScreen)) {
            float[] wmBounds = renderWatermark(context, tr, client, accent);
            wmRightX = wmBounds[0];
            wmBottomY = wmBounds[1];
        }

        if (cfg.hudHotkeys && !(client.currentScreen instanceof ImpactOverlayScreen)) {
            wmBottomY = renderHotkeys(context, tr, cfg, 8f, wmBottomY + 5f, accent);
        }

        if (cfg.hudCooldowns) {
            renderCooldowns(context, tr, client, Math.max(wmRightX + 6f, 138f), 8f, accent);
        }

        if (cfg.hudPotions) {
            renderActivePotions(context, tr, client, sw, accent);
        }

        renderTargetHud(context, tr, client, sh, wmBottomY, dt, accent);
    }

    // ==================== 1. WATERMARK (2 СТРОКИ КАК НА ВИДЕО) ====================
    private static float[] renderWatermark(DrawContext ctx, TextRenderer tr, MinecraftClient client, int accent) {
        int bright = GlassUi.brighten(accent, 0.34f);

        String nick = client.getSession() != null ? client.getSession().getUsername() : "Snowless";
        if (nick.length() > 12) nick = nick.substring(0, 12);
        String fps = client.getCurrentFps() + " fps";
        String time = LocalTime.now().format(TIME_FMT);

        String line1 = nick + "  •  " + fps + "  •  " + time;
        float w1 = GlassUi.getTextWidth(tr, line1, 0.66f) + 26f;
        float h1 = 15.5f;
        float x = 8f;
        float y = 8f;

        drawGlassBox(ctx, x, y, w1, h1, 5.0f, accent, 0x36);
        GlassUi.drawGlowCircle(ctx, x + 9.5f, y + h1 * 0.5f, 5.5f, 0x55000000 | accent);
        GlassUi.drawCircle(ctx, x + 9.5f, y + h1 * 0.5f, 2.3f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, line1, x + 17f, y + 4.8f, 0xFFF2F6FC, 0.66f);

        // Вторая строка: координаты и пинг
        int px = (int) Math.floor(client.player.getX());
        int py = (int) Math.floor(client.player.getY());
        int pz = (int) Math.floor(client.player.getZ());
        int ping = 0;
        if (client.getNetworkHandler() != null) {
            PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
            if (entry != null) ping = entry.getLatency();
        }
        String coords = px + " " + py + " " + pz;
        String pingStr = ping + " ms";
        String line2 = coords + "   •   " + pingStr;

        float w2 = GlassUi.getTextWidth(tr, line2, 0.62f) + 16f;
        float h2 = 13.5f;
        float y2 = y + h1 + 3.5f;

        drawGlassBox(ctx, x, y2, w2, h2, 4.5f, accent, 0x22);
        GlassUi.drawText(ctx, tr, line2, x + 8f, y2 + 4.1f, 0xFFB8C3D6, 0.62f);

        return new float[]{x + Math.max(w1, w2), y2 + h2};
    }

    // ==================== 2. HOTKEYS (АКТИВНЫЕ МОДУЛИ) ====================
    private static float renderHotkeys(DrawContext ctx, TextRenderer tr, SnowlessConfig cfg, float x, float y, int accent) {
        List<String[]> active = new ArrayList<>();
        if (ImpactModeController.isEnabled()) {
            active.add(new String[]{"Impact Mode", SnowlessClient.getKeyDisplayName(cfg.keyImpact)});
        }
        if (CrushAuraController.isEnabled()) {
            active.add(new String[]{"Crush Aura", SnowlessClient.getKeyDisplayName(cfg.keyCrushAura)});
        }
        if (InspectCamera.isActive()) {
            active.add(new String[]{"Inspect", SnowlessClient.getKeyDisplayName(cfg.keyInspect)});
        }
        if (ZoomController.isActive()) {
            active.add(new String[]{"Zoom", SnowlessClient.getKeyDisplayName(cfg.keyZoom)});
        }
        if (cfg.impactOverlayHud && active.isEmpty()) {
            active.add(new String[]{"Impact Menu", SnowlessClient.getKeyDisplayName(cfg.keyCursor)});
        }
        if (active.isEmpty()) return y - 5f;

        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 104f;
        float headerH = 14.5f;
        float rowH = 11.5f;
        float h = headerH + active.size() * rowH + 4.5f;

        drawGlassBox(ctx, x, y, w, h, 5.5f, accent, 0x2C);
        GlassUi.drawCircle(ctx, x + 7.5f, y + 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Hotkeys", x + 13f, y + 4.5f, 0xFFF2F6FC, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, x + 5f, y + headerH - 0.5f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = y + headerH + 2.5f;
        for (String[] pair : active) {
            GlassUi.drawText(ctx, tr, pair[0], x + 6.5f, ry + 1.5f, 0xFFD2DCEC, 0.60f);
            String keyTag = "[" + pair[1] + "]";
            float kw = GlassUi.getTextWidth(tr, keyTag, 0.58f);
            GlassUi.drawText(ctx, tr, keyTag, x + w - kw - 6.5f, ry + 1.7f, 0xFF000000 | bright, 0.58f);
            ry += rowH;
        }
        return y + h;
    }

    // ==================== 3. COOLDOWNS (КД ПРЕДМЕТОВ) ====================
    private static void renderCooldowns(DrawContext ctx, TextRenderer tr, MinecraftClient client, float x, float y, int accent) {
        List<ItemStack> stacks = new ArrayList<>();
        List<Float> progs = new ArrayList<>();
        Set<Item> seen = new HashSet<>();

        for (int i = 0; i < 36; i++) {
            ItemStack st = client.player.getInventory().getStack(i);
            if (st.isEmpty() || seen.contains(st.getItem())) continue;
            float p = client.player.getItemCooldownManager().getCooldownProgress(st, 0.0f);
            if (p > 0.01f) {
                seen.add(st.getItem());
                stacks.add(st);
                progs.add(p);
            }
        }
        ItemStack off = client.player.getOffHandStack();
        if (!off.isEmpty() && !seen.contains(off.getItem())) {
            float p = client.player.getItemCooldownManager().getCooldownProgress(off, 0.0f);
            if (p > 0.01f) {
                stacks.add(off);
                progs.add(p);
            }
        }
        if (stacks.isEmpty()) return;

        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 108f;
        float headerH = 14.5f;
        float rowH = 13.5f;
        float h = headerH + stacks.size() * rowH + 4f;

        drawGlassBox(ctx, x, y, w, h, 5.5f, accent, 0x2C);
        GlassUi.drawCircle(ctx, x + 7.5f, y + 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Cooldowns", x + 13f, y + 4.5f, 0xFFF2F6FC, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, x + 5f, y + headerH - 0.5f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = y + headerH + 2f;
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack st = stacks.get(i);
            float p = progs.get(i);

            ctx.getMatrices().push();
            ctx.getMatrices().translate(x + 5.5f, ry + 0.8f, 0f);
            ctx.getMatrices().scale(0.66f, 0.66f, 1f);
            ctx.drawItem(st, 0, 0);
            ctx.getMatrices().pop();

            String name = st.getName().getString();
            if (name.length() > 11) name = name.substring(0, 11);
            GlassUi.drawText(ctx, tr, name, x + 18.5f, ry + 3.0f, 0xFFD6DFEE, 0.58f);

            String pct = Math.round(p * 100f) + "%";
            float pw = GlassUi.getTextWidth(tr, pct, 0.56f);
            GlassUi.drawText(ctx, tr, pct, x + w - pw - 6f, ry + 3.2f, 0xFF9EAAC0, 0.56f);

            // Тонкая полоска КД снизу строки
            float bw = w - 24f;
            GlassUi.drawRoundedRect(ctx, x + 18.5f, ry + 10.6f, bw, 1.6f, 0.8f, 0x441B202C);
            GlassUi.drawRoundedRect(ctx, x + 18.5f, ry + 10.6f, Math.max(2f, bw * p), 1.6f, 0.8f, 0xEE000000 | bright);

            ry += rowH;
        }
    }

    // ==================== 4. ACTIVE POTIONS (ЭФФЕКТЫ СПРАВА СВЕРХУ) ====================
    private static void renderActivePotions(DrawContext ctx, TextRenderer tr, MinecraftClient client, int sw, int accent) {
        List<StatusEffectInstance> list = new ArrayList<>(client.player.getStatusEffects());
        if (list.isEmpty()) return;

        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 114f;
        float x = sw - w - 8f;
        float y = 8f;
        float headerH = 14.5f;
        float rowH = 11.5f;
        float h = headerH + list.size() * rowH + 4.5f;

        drawGlassBox(ctx, x, y, w, h, 5.5f, accent, 0x2C);
        GlassUi.drawCircle(ctx, x + 7.5f, y + 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Active potions", x + 13f, y + 4.5f, 0xFFF2F6FC, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, x + 5f, y + headerH - 0.5f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = y + headerH + 2.5f;
        for (StatusEffectInstance inst : list) {
            int potRgb = inst.getEffectType().value().getColor() & 0x00FFFFFF;
            GlassUi.drawCircle(ctx, x + 7.5f, ry + 4.4f, 1.8f, 0xFF000000 | potRgb);

            String base = inst.getEffectType().value().getName().getString();
            String lvl = toRoman(inst.getAmplifier() + 1);
            String label = base + (lvl.isEmpty() ? "" : " " + lvl);
            if (label.length() > 14) label = label.substring(0, 14);
            GlassUi.drawText(ctx, tr, label, x + 12.5f, ry + 1.5f, 0xFFE2E9F5, 0.59f);

            String dur = formatDuration(inst);
            int durCol = (!inst.isInfinite() && inst.getDuration() < 100) ? 0xFFFF5566 : 0xFF9EAAC0;
            float dw = GlassUi.getTextWidth(tr, dur, 0.58f);
            GlassUi.drawText(ctx, tr, dur, x + w - dw - 6f, ry + 1.7f, durCol, 0.58f);

            ry += rowH;
        }
    }

    // ==================== 5. TARGET HUD (ДИЗАЙН ПО ВИДЕО + СЛЕВА ВЫШЕ СЕРЕДИНЫ) ====================
    private static void renderTargetHud(
            DrawContext ctx, TextRenderer tr, MinecraftClient client,
            int sh, float minTopY, float dt, int accent
    ) {
        LivingEntity active = TargetTracker.getTarget();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            if (lastTarget != active) {
                float initRatio = getHpRatio(active);
                smoothHp = initRatio;
                damageLagHp = initRatio;
                smoothAbs = getAbsRatio(active);
            }
            lastTarget = active;
            targetAlpha = Math.min(1f, targetAlpha + dt * 11.0f);
        } else {
            targetAlpha = Math.max(0f, targetAlpha - dt * 7.0f);
            if (targetAlpha <= 0.01f) {
                lastTarget = null;
                return;
            }
        }
        if (lastTarget == null) return;

        smoothHp = GlassUi.smooth(smoothHp, getHpRatio(lastTarget), 14.0f, dt);
        smoothAbs = GlassUi.smooth(smoothAbs, getAbsRatio(lastTarget), 12.0f, dt);
        damageLagHp = (damageLagHp < smoothHp) ? smoothHp : GlassUi.smooth(damageLagHp, smoothHp, 4.5f, dt);

        float ease = GlassUi.easeOutCubic(targetAlpha);
        int bright = GlassUi.brighten(accent, 0.38f);
        int dark = GlassUi.darken(accent, 0.55f);

        float cardW = 132f;
        float cardH = 36f;
        float x = 10f - (1f - ease) * 14f;
        float y = Math.max(minTopY + 10f, sh * 0.42f - cardH * 0.5f);

        // Тёмное матовое стекло + мягкий акцентный ореол
        GlassUi.drawSoftShadow(ctx, x, y, cardW, cardH, 7.5f, 6.5f, GlassUi.applyAlpha(0x74000000, ease));
        GlassUi.drawRoundedGradient(ctx, x, y, cardW, cardH, 7.5f,
                GlassUi.applyAlpha(0xDC0C0F16, ease),
                GlassUi.applyAlpha(0xE8080A10, ease));
        GlassUi.drawRoundedOutline(ctx, x, y, cardW, cardH, 7.5f, 0.85f,
                GlassUi.applyAlpha(0x46000000 | bright, ease));
        GlassUi.drawTopHighlight(ctx, x, y, cardW, 7.5f, GlassUi.applyAlpha(0x28FFFFFF, ease));

        // Голова цели слева
        int headSize = 24;
        float headX = x + 6f;
        float headY = y + (cardH - headSize) * 0.5f;
        GlassUi.drawRoundedRect(ctx, headX - 1f, headY - 1f, headSize + 2f, headSize + 2f, 4f,
                GlassUi.applyAlpha(0xFF151923, ease));

        String rawName = lastTarget.getName().getString();
        if (rawName.length() > 14) rawName = rawName.substring(0, 14);

        if (lastTarget instanceof AbstractClientPlayerEntity targetPlayer) {
            PlayerSkinDrawer.draw(ctx, targetPlayer.getSkinTextures(), Math.round(headX), Math.round(headY), headSize);
            if (lastTarget.hurtTime > 0) {
                float hurtA = (lastTarget.hurtTime / 10.0f) * 0.48f * ease;
                GlassUi.drawRoundedRect(ctx, headX, headY, headSize, headSize, 2.5f, GlassUi.applyAlpha(0xFFFF2438, hurtA));
            }
        } else {
            String initial = rawName.isEmpty() ? "?" : rawName.substring(0, 1).toUpperCase(Locale.ROOT);
            float iw = GlassUi.getTextWidth(tr, initial, 1.0f);
            GlassUi.drawText(ctx, tr, initial, headX + (headSize - iw) * 0.5f, headY + 7.5f,
                    GlassUi.applyAlpha(0xFFFFFFFF, ease), 1.0f);
        }

        float infoX = headX + headSize + 7f;
        float barW = cardW - (infoX - x) - 7.5f;

        // Имя + дистанция
        GlassUi.drawText(ctx, tr, rawName, infoX, y + 6.0f, GlassUi.applyAlpha(0xFFF6F9FF, ease), 0.74f);
        String dist = String.format(Locale.US, "%.1fm", client.player.distanceTo(lastTarget));
        float distW = GlassUi.getTextWidth(tr, dist, 0.56f);
        GlassUi.drawText(ctx, tr, dist, x + cardW - distW - 7.5f, y + 6.8f,
                GlassUi.applyAlpha(0xFF8B97AD, ease), 0.56f);

        // Строка HP: 14.2 (+3.5) как на видео
        float hp = Math.max(0f, lastTarget.getHealth());
        float abs = Math.max(0f, lastTarget.getAbsorptionAmount());
        String hpStr = String.format(Locale.US, "HP: %.1f", hp);
        GlassUi.drawText(ctx, tr, hpStr, infoX, y + 15.6f, GlassUi.applyAlpha(0xFFC5D0E2, ease), 0.63f);
        if (abs > 0.1f) {
            float hpW = GlassUi.getTextWidth(tr, hpStr, 0.63f);
            GlassUi.drawText(ctx, tr, String.format(Locale.US, " (%.1f)", abs),
                    infoX + hpW, y + 15.6f, GlassUi.applyAlpha(0xFFFFD452, ease), 0.63f);
        }

        // Светящаяся градиентная полоса здоровья
        float barY = y + 25.5f;
        float barH = 4.8f;
        GlassUi.drawRoundedRect(ctx, infoX, barY, barW, barH, 2.4f, GlassUi.applyAlpha(0xFF171B26, ease));

        if (damageLagHp > 0.01f) {
            float lagW = Math.max(barH, barW * Math.min(1f, damageLagHp));
            GlassUi.drawRoundedRect(ctx, infoX, barY, lagW, barH, 2.4f, GlassUi.applyAlpha(0x55FFFFFF, ease));
        }
        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            GlassUi.drawSoftShadow(ctx, infoX, barY, fillW, barH, 2.4f, 3.0f,
                    GlassUi.applyAlpha(0x45000000 | accent, ease));
            GlassUi.drawRoundedHorizontalGradient(ctx, infoX, barY, fillW, barH, 2.4f,
                    GlassUi.applyAlpha(0xFF000000 | dark, ease),
                    GlassUi.applyAlpha(0xFF000000 | bright, ease));
        }
        if (smoothAbs > 0.005f) {
            float absW = Math.max(3f, barW * Math.min(1f, smoothAbs));
            GlassUi.drawRoundedHorizontalGradient(ctx, infoX, barY + barH - 1.5f, absW, 1.5f, 0.75f,
                    GlassUi.applyAlpha(0xFFE5A924, ease),
                    GlassUi.applyAlpha(0xFFFFE57A, ease));
        }
    }

    private static void drawGlassBox(DrawContext ctx, float x, float y, float w, float h, float r, int accent, int borderAlpha) {
        GlassUi.drawSoftShadow(ctx, x, y, w, h, r, 4.5f, 0x50000000);
        GlassUi.drawRoundedGradient(ctx, x, y, w, h, r, 0xCC0D1017, 0xD8090B11);
        GlassUi.drawRoundedOutline(ctx, x, y, w, h, r, 0.75f, (borderAlpha << 24) | accent);
        GlassUi.drawTopHighlight(ctx, x, y, w, r, 0x22FFFFFF);
    }

    private static float getHpRatio(LivingEntity e) {
        return Math.max(0f, Math.min(1f, e.getHealth() / Math.max(1f, e.getMaxHealth())));
    }

    private static float getAbsRatio(LivingEntity e) {
        return Math.max(0f, Math.min(1f, e.getAbsorptionAmount() / Math.max(1f, e.getMaxHealth())));
    }

    private static String formatDuration(StatusEffectInstance inst) {
        if (inst.isInfinite()) return "∞";
        int sec = Math.max(0, inst.getDuration() / 20);
        return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
    }

    private static String toRoman(int lvl) {
        return switch (lvl) {
            case 1 -> "";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(lvl);
        };
    }
}