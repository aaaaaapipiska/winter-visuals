package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.AutoWarden;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.config.SnowlessConfig.HudWidgetConfig;
import com.snowless.visual.util.CombatAdvisor;
import com.snowless.visual.util.CombatAdvisor.Suggestion;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.StructureTracker;
import com.snowless.visual.util.TargetIntelTracker;
import com.snowless.visual.util.TargetHealth;
import com.snowless.visual.util.TargetIntelTracker.CooldownEntry;
import com.snowless.visual.util.TargetTracker;
import com.snowless.visual.util.XRayController;
import com.snowless.visual.util.ZoomController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.EquipmentSlot;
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
    public static final int WIDGET_ADVISOR = 5;
    public static final int WIDGET_TARGET_CD = 6;
    public static final int WIDGET_WARDEN = 7;
    public static final int WIDGET_PHANTOM = 8;
    public static final int WIDGET_KEYBOARD = 9;
    public static final int WIDGET_COUNT = 10;

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static LivingEntity lastTarget = null;
    private static float targetAlpha = 0f;
    private static float advisorAlpha = 0f;
    private static float smoothHp = 1f;
    private static float damageLagHp = 1f;
    private static float smoothAbs = 0f;
    // Анимация полосы HP: «отщеп» урона держится и стекает, при хилле вперёд выбегает светлый призрак
    private static float healGhost = 1f, lagHold = 0f, dmgFlash = 0f, healFlash = 0f, hpNum = 20f, lastHpRaw = -1f;
    private static long lastNanos = System.nanoTime();

    private HudRenderer() {}

    public static HudWidgetConfig getWidgetConfig(int id) {
        SnowlessConfig c = SnowlessClient.CONFIG;
        return switch (id) {
            case WIDGET_WATERMARK -> c.widgetWatermark;
            case WIDGET_HOTKEYS -> c.widgetHotkeys;
            case WIDGET_COOLDOWNS -> c.widgetCooldowns;
            case WIDGET_POTIONS -> c.widgetPotions;
            case WIDGET_ADVISOR -> c.widgetAdvisor;
            case WIDGET_KEYBOARD -> c.widgetKeyboard;
            case WIDGET_PHANTOM -> c.widgetPhantom;
            case WIDGET_WARDEN -> c.widgetWarden;
            case WIDGET_TARGET_CD -> c.widgetTargetCooldowns;
            default -> c.widgetTargetHud;
        };
    }

    public static String getWidgetName(int id) {
        return switch (id) {
            case WIDGET_WATERMARK -> "Watermark";
            case WIDGET_HOTKEYS -> "Hotkeys";
            case WIDGET_COOLDOWNS -> "Cooldowns";
            case WIDGET_POTIONS -> Lang.tr("Зелья", "Potions");
            case WIDGET_ADVISOR -> Lang.tr("PvP-советник", "PvP Advisor");
            case WIDGET_KEYBOARD -> Lang.tr("Клавиатура","Keystrokes");
            case WIDGET_PHANTOM -> "Phantom Inventory";
            case WIDGET_WARDEN -> Lang.tr("Автоварден","Auto Warden");
            case WIDGET_TARGET_CD -> Lang.tr("КД таргета", "Target CD");
            default -> "Target HUD";
        };
    }

    private static final MenuGlass liquid = new MenuGlass();
    private static boolean useLiquid;

    public static void shutdown() { KeyboardOverlay.close(); liquid.close(); }

    public static void render(DrawContext context, RenderTickCounter tickCounter) {
        useLiquid = SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.hudLiquidGlass;
        if (useLiquid) liquid.beginHud();
        try {
            renderWidgets(context,tickCounter);
        } finally {
            useLiquid=false;
        }
    }

    private static void renderWidgets(DrawContext context, RenderTickCounter tickCounter) {
        if (SnowlessClient.CONFIG == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;
        if (client.currentScreen instanceof HudEditorScreen) return;

        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;

        SnowlessConfig cfg = SnowlessClient.CONFIG;
        if (cfg.frameMonitor && client.currentScreen==null) {
            String metrics=com.snowless.visual.util.FrameBudget.label();
            if (!metrics.isEmpty()) context.drawTextWithShadow(client.textRenderer,metrics,
                    Math.max(2,context.getScaledWindowWidth()-client.textRenderer.getWidth(metrics)-5),5,0xffeeeeee);
        }
        if (!cfg.hud) return;
        if (cfg.practiceAim) com.snowless.visual.render.FirstPersonMotion.practice(context, client);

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
        if (cfg.hudAdvisor && cfg.widgetAdvisor.enabled) {
            drawWidget(context, tr, client, WIDGET_ADVISOR, sw, sh, dt, false);
        }
        if (cfg.widgetKeyboard.enabled)
            drawWidget(context,tr,client,WIDGET_KEYBOARD,sw,sh,dt,false);
        if (cfg.widgetPhantom.enabled)
            drawWidget(context,tr,client,WIDGET_PHANTOM,sw,sh,dt,false);
        if (AutoWarden.running() && cfg.widgetWarden.enabled)
            drawWidget(context,tr,client,WIDGET_WARDEN,sw,sh,dt,false);
        if (cfg.hudTargetCooldowns && cfg.widgetTargetCooldowns.enabled) {
            drawWidget(context, tr, client, WIDGET_TARGET_CD, sw, sh, dt, false);
        }
        if (cfg.funtimeHelpers && cfg.funtimeHints) {
            com.snowless.visual.render.ProjectileHelperRenderer.drawPlacementHint(context, client, tickCounter.getTickDelta(false));
        }
        if (cfg.structureTracker) {
            renderStructureTrackerHud(context, tr, client, sw, sh, cfg);
        }
    }

    private static void renderStructureTrackerHud(DrawContext ctx, TextRenderer tr, MinecraftClient client,
                                                  int sw, int sh, SnowlessConfig cfg) {
        List<StructureTracker.Entry> list = StructureTracker.getEntries();
        if (list.isEmpty()) return;

        float scale = cfg.getHudGlobalScale();
        float rowH = 12.0f;
        float panelW = 144f;
        float panelH = 17.5f + list.size() * rowH + 4.0f;
        float x = sw - panelW * scale - 8f;
        float y = Math.max(58f, sh * 0.36f);

        int accent = GlassUi.glassAccent(SnowlessClient.CONFIG.getUiAccent());
        int bright = GlassUi.brighten(accent, 0.34f);

        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0f);
        ctx.getMatrices().scale(scale, scale, 1f);

        drawGlassBox(ctx, 0f, 0f, panelW, panelH, 5.5f, accent, 0.92f);
        GlassUi.drawCircle(ctx, 7.5f, 7.4f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, Lang.tr("Данжи рядом", "Nearby Dungeons"), 13f, 4.7f, 0xFFF5F5F7, 0.64f);

        String cnt = String.valueOf(list.size());
        float cw = GlassUi.getTextWidth(tr, cnt, 0.58f);
        GlassUi.drawText(ctx, tr, cnt, panelW - cw - 6.5f, 5.0f, 0xFF9F9FA1, 0.58f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14.5f, panelW - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float py = 17.5f;
        for (StructureTracker.Entry e : list) {
            GlassUi.drawCircle(ctx, 8.0f, py + 4.0f, 1.9f, 0xFF000000 | e.color);

            String label = e.label;
            if (label.length() > 17) label = label.substring(0, 17);
            GlassUi.drawText(ctx, tr, label, 13.5f, py + 1.3f, 0xFFEBEBED, 0.59f);

            int yDiff = e.pos.getY() - client.player.getBlockY();
            String yArrow = yDiff > 5 ? "▲" : (yDiff < -5 ? "▼" : "•");
            String meta = Math.round(e.distance) + "m " + yArrow + e.pos.getY();
            float mw = GlassUi.getTextWidth(tr, meta, 0.55f);
            GlassUi.drawText(ctx, tr, meta, panelW - mw - 6.0f, py + 1.6f, 0xFFA5A5A7, 0.55f);

            py += rowH;
        }

        ctx.getMatrices().pop();
    }

    static void startPreview() {
        useLiquid=SnowlessClient.CONFIG.hudLiquidGlass;
        if (useLiquid) liquid.beginHud();
    }
    static void endPreview() { useLiquid=false; }

    private static int columns=1;
    private static boolean vertical() { return GlassUi.widget.layout==2; }
    private static boolean horizontal() { return GlassUi.widget.layout==1; }

    private static void row(DrawContext ctx,int i,float w,float pitch) {
        ctx.getMatrices().push();
        ctx.getMatrices().translate(i%columns*w,(i/columns-i)*pitch,0);
    }

    private static int lastCombat=-100;
    private static java.util.UUID combatPlayer;

    public static float[] drawWidget(DrawContext ctx, TextRenderer tr, MinecraftClient client,
                                     int id, int sw, int sh, float dt, boolean preview) {
        SnowlessConfig cfg = SnowlessClient.CONFIG;
        HudWidgetConfig wc = getWidgetConfig(id);
        var player=client.player;
        if (player==null) return null;
        if (wc.material<0) wc.material=id==WIDGET_PHANTOM ? 3:0;
        if (combatPlayer!=player.getUuid() || lastCombat>player.age) { combatPlayer=player.getUuid(); lastCombat=-100; }
        if (player.hurtTime>0 || (player.getLastAttackTime()>0 && player.age-player.getLastAttackTime()<10))
            lastCombat=player.age;
        if (!preview && ((wc.condition==1 && player.age-lastCombat>100)
                || (wc.condition==2 && player.getVelocity().lengthSquared()<.0004))) return null;
        GlassUi.widget=wc;
        ctx.getMatrices().push();
        try {
        float[] baseSize = measureBaseSize(tr, client, id, preview);
        if (baseSize == null) return null;
        columns=1;
        float pitch=switch(id) {
            case WIDGET_HOTKEYS,WIDGET_POTIONS -> 11.5f;
            case WIDGET_COOLDOWNS -> 13.5f;
            case WIDGET_TARGET_CD -> 14;
            default -> 0;
        };
        if (horizontal() && pitch>0) {
            int rows=Math.max(1,Math.round((baseSize[1]-19)/pitch));
            columns=Math.min(rows,3);
            baseSize[0]*=columns;
            baseSize[1]=19+((rows+columns-1)/columns)*pitch;
        }
        float angle=(float)Math.toRadians(wc.rotation);
        float co=Math.abs((float)Math.cos(angle)), si=Math.abs((float)Math.sin(angle));
        float bw=baseSize[0]*co+baseSize[1]*si, bh=baseSize[0]*si+baseSize[1]*co;
        float totalScale=Math.min(wc.getScale()*cfg.getHudGlobalScale(),Math.min(sw/bw,sh/bh));
        float scaledW=bw*totalScale, scaledH=bh*totalScale;
        float x=wc.getXPct()*(sw-scaledW), y=wc.getYPct()*(sh-scaledH);
        ctx.getMatrices().translate(x+scaledW/2,y+scaledH/2,0);
        ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotation(angle));
        ctx.getMatrices().scale(totalScale,totalScale,1f);
        ctx.getMatrices().translate(-baseSize[0]/2+wc.offsetX,-baseSize[1]/2+wc.offsetY,0);
        int rgb=wc.iconColor==0 ? wc.getRgb() : wc.iconColor&0xffffff;
        float op = wc.getOpacity();

        switch (id) {
            case WIDGET_WATERMARK -> renderWatermarkLocal(ctx, tr, client, rgb, op);
            case WIDGET_HOTKEYS -> renderHotkeysLocal(ctx, tr, cfg, rgb, op, preview);
            case WIDGET_COOLDOWNS -> renderCooldownsLocal(ctx, tr, client, rgb, op, preview);
            case WIDGET_POTIONS -> renderPotionsLocal(ctx, tr, client, rgb, op, preview);
            case WIDGET_ADVISOR -> renderAdvisorLocal(ctx, tr, dt, rgb, op, preview);
            case WIDGET_KEYBOARD -> KeyboardOverlay.draw(ctx,client,wc,dt,totalScale,preview);
            case WIDGET_PHANTOM -> renderPhantom(ctx, tr, client);
            case WIDGET_WARDEN -> renderWarden(ctx,tr,rgb,op,preview);
            case WIDGET_TARGET_CD -> renderTargetCooldownsLocal(ctx, tr, rgb, op, preview);
            default -> renderTargetLocal(ctx, tr, client, dt, rgb, op, preview);
        }

        return new float[]{x, y, scaledW, scaledH};
        } finally {
            ctx.getMatrices().pop();
            GlassUi.widget=null;
        }
    }

    private static float[] measureBaseSize(TextRenderer tr, MinecraftClient client, int id, boolean preview) {
        return switch (id) {
            case WIDGET_WATERMARK -> {
                String nick = client.getSession() != null ? client.getSession().getUsername() : "Snowless";
                if (nick.length() > 12) nick = nick.substring(0, 12);
                String line1 = nick + "  •  " + client.getCurrentFps() + " fps  •  " + LocalTime.now().format(TIME_FMT);
                float w1 = GlassUi.getTextWidth(tr, line1, 0.66f) + 26f;
                yield new float[]{horizontal()?w1+126:Math.max(122f, w1), horizontal()?16f:32.5f};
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
            case WIDGET_ADVISOR -> {
                int count = preview ? 2
                        : ((CombatAdvisor.getHealSuggestion() != null ? 1 : 0)
                        + (CombatAdvisor.getSwapSuggestion() != null ? 1 : 0));
                if (!preview && !CombatAdvisor.hasAnySuggestion() && advisorAlpha <= 0.02f) yield null;
                yield new float[]{106f, count == 0 ? 17f : vertical() && count==2 ? 76f : 46f};
            }
            case WIDGET_KEYBOARD -> new float[]{KeyboardOverlay.WIDTH,KeyboardOverlay.HEIGHT};
            case WIDGET_PHANTOM -> vertical()?new float[]{27,81}:new float[]{81,27};
            case WIDGET_WARDEN -> vertical()?new float[]{166,131}:new float[]{166,80};
            case WIDGET_TARGET_CD -> {
                int rows = preview ? 3 : TargetIntelTracker.getActiveCooldowns(TargetIntelTracker.getInspectTarget()).size();
                if (rows == 0) yield null;
                yield new float[]{116f, 15.0f + Math.min(6, rows) * 14.0f + 4.0f};
            }
            default -> {
                LivingEntity active = TargetTracker.getTarget();
                if (!preview && active == null && (lastTarget == null || targetAlpha <= 0.01f)) yield null;
                LivingEntity ref = preview ? client.player : (active != null ? active : lastTarget);
                boolean armorRow = SnowlessClient.CONFIG.targetHudArmorPct && (preview || TargetIntelTracker.hasAnyArmor(ref));
                yield new float[]{138f, (armorRow ? 48f : 36f)+(vertical()?28:0)};
            }
        };
    }

    // ==================== ВИДЖЕТ КД ПРЕДМЕТОВ ТАРГЕТА ====================
    private static void itemIcon(DrawContext ctx,ItemStack stack,int x,int y) {
        int tint=GlassUi.widget.iconColor;
        if(tint==0) { ctx.drawItem(stack,x,y); return; }
        ctx.draw();
        float[] old=com.mojang.blaze3d.systems.RenderSystem.getShaderColor();
        float r=old[0],g=old[1],b=old[2],a=old[3];
        try {
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor((tint>>16&255)/255f,
                    (tint>>8&255)/255f,(tint&255)/255f,(tint>>>24)/255f);
            ctx.drawItem(stack,x,y);
            ctx.draw();
        } finally {
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor(r,g,b,a);
        }
    }

    private static void renderPhantom(DrawContext ctx, TextRenderer tr, MinecraftClient client) {
        if (client.player == null) return;
        if (GlassUi.widget.material!=3)
            drawGlassBox(ctx,0,0,vertical()?27:81,vertical()?81:27,4,GlassUi.widget.getRgb(),GlassUi.widget.getOpacity());
        var inv = client.player.getInventory();
        ctx.getMatrices().push();
        ctx.getMatrices().scale(.5f, .5f, 1f);
        for (int i = 0; i < 27; i++) {
            ItemStack stack = inv.getStack(9 + i);
            if (stack.isEmpty()) continue;
            int cols=vertical()?3:9;
            int x = i % cols * 18 + 1, y = i / cols * 18 + 1;
            itemIcon(ctx,stack, x, y);
            ctx.drawStackOverlay(tr, stack, x, y);
        }
        ctx.getMatrices().pop();
    }

    private static final String[] WARDEN_PREVIEW={"Поиск добычи · 14 м", "Сундуки  2/5   Слоты  19",
            "Готово  4/28   КД  0:07", "Инвиз  5:32", "Рейсы 1   Лут 7   Смерти 0"};

    private static void renderWarden(DrawContext ctx,TextRenderer tr,int accent,float op,boolean preview) {
        drawGlassBox(ctx,0,0,166,vertical()?131:80,5.5f,accent,op);
        GlassUi.drawText(ctx,tr,AutoWarden.manual()?"Warden · HUD":"Auto Warden",6,5,0xFFF6F6FC,.69f);
        GlassUi.drawText(ctx,tr,"End · стоп",123,5,0xFFD3D5DC,.57f);
        if (AutoWarden.manual() && !preview) {
            float lineY=17;
            for (String line:AutoWarden.rows()) {
                GlassUi.drawText(ctx,tr,tr.trimToWidth(line,244),6,lineY,0xFFE1E3ED,.62f);
                lineY+=10;
            }
            return;
        }
        ctx.getMatrices().push();
        if (vertical()) ctx.getMatrices().translate(-52,55,0);
        GlassUi.drawRoundedRect(ctx,109,18,51,51,5,0x66000000);
        for (var dot:AutoWarden.dots()) {
            int x=134+dot.x(), y=43+dot.y();
            ctx.fill(x,y,x+2,y+2,dot.color());
        }
        GlassUi.drawCircle(ctx,134,43,2,0xFF000000|GlassUi.brighten(accent,.55f));
        GlassUi.drawText(ctx,tr,"N",132,19,0xFFD3D5DC,.48f);
        ctx.getMatrices().pop();
        float y=17;
        for (String line:preview?WARDEN_PREVIEW:AutoWarden.rows()) {
            GlassUi.drawText(ctx,tr,tr.trimToWidth(line,168),6,y,0xFFE1E3ED,.59f);
            y+=8.7f;
        }
    }

    private static void renderTargetCooldownsLocal(DrawContext ctx, TextRenderer tr, int accent, float op, boolean preview) {
        List<CooldownEntry> list;
        if (preview) {
            list = List.of(
                    new CooldownEntry("god", "Чарка", "God Apple", new ItemStack(Items.ENCHANTED_GOLDEN_APPLE), 44_000L, 0xFF55E0),
                    new CooldownEntry("trap", "Трапка", "Trapka", new ItemStack(Items.NETHERITE_SCRAP), 28_000L, 0xFF7744),
                    new CooldownEntry("pearl", "Пёрл", "Pearl", new ItemStack(Items.ENDER_PEARL), 9_500L, 0x45E5FF)
            );
        } else {
            LivingEntity target = TargetIntelTracker.getInspectTarget();
            list = TargetIntelTracker.getActiveCooldowns(target);
        }
        if (list.isEmpty()) return;

        int rows = Math.min(6, list.size());
        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 116f;
        float h = 15.0f + rows * 14.0f + 4.0f;
        long now = System.currentTimeMillis();

        float step=w==116?14f:w==108?13.5f:11.5f;
        if (columns>1) h=19+(float)Math.ceil(Math.round((h-19)/step)/(double)columns)*step;
        drawGlassBox(ctx, 0f, 0f, w*columns, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.4f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, Lang.tr("КД таргета", "Target CD"), 13f, 4.7f, 0xFFF5F5F7, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14.5f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = 17.0f;
        for (int i = 0; i < rows; i++) {
            row(ctx,i,w,14.0f);
            CooldownEntry cd = list.get(i);
            float prog = preview ? (0.75f - i * 0.20f) : cd.getProgress(now);
            float sec = preview ? (44.0f - i * 16.5f) : cd.getRemainingSeconds(now);
            int cRgb = cd.accentRgb & 0x00FFFFFF;

            ctx.getMatrices().push();
            ctx.getMatrices().translate(5.5f, ry + 0.6f, 0f);
            ctx.getMatrices().scale(0.68f, 0.68f, 1f);
            itemIcon(ctx,cd.icon, 0, 0);
            ctx.getMatrices().pop();

            GlassUi.drawText(ctx, tr, cd.getLabel(), 19.0f, ry + 2.6f, 0xFFE8E8EA, 0.59f);
            String tStr = String.format(Locale.US, "%.1fs", sec);
            float tw = GlassUi.getTextWidth(tr, tStr, 0.58f);
            GlassUi.drawText(ctx, tr, tStr, w - tw - 6.0f, ry + 2.8f, 0xFF000000 | GlassUi.brighten(cRgb, 0.22f), 0.58f);

            float bw = w - 25f;
            GlassUi.drawRoundedRect(ctx, 19.0f, ry + 10.8f, bw, 1.7f, 0.85f, 0x44202022);
            GlassUi.drawRoundedRect(ctx, 19.0f, ry + 10.8f, Math.max(2f, bw * prog), 1.7f, 0.85f, 0xEE000000 | cRgb);
            ctx.getMatrices().pop();
            ry += 14.0f;
        }
    }

    private static void renderAdvisorLocal(DrawContext ctx, TextRenderer tr, float dt, int accent, float op, boolean preview) {
        Suggestion heal = preview
                ? new Suggestion(new ItemStack(Items.GOLDEN_APPLE), Lang.tr("ГЕПЛ", "GAP"), "2", 0xFFD048)
                : CombatAdvisor.getHealSuggestion();
        Suggestion swap = preview
                ? new Suggestion(new ItemStack(Items.TOTEM_OF_UNDYING), Lang.tr("ВПИТ", "TANK"), "3", 0x4A9BFF)
                : CombatAdvisor.getSwapSuggestion();

        String cue = preview ? Lang.tr("Отойди и восстановись", "Back off and recover") : CombatAdvisor.getCue();
        boolean active = heal != null || swap != null || cue != null;
        if (preview) {
            advisorAlpha = 1f;
        } else {
            advisorAlpha = active ? Math.min(1f, advisorAlpha + dt * 11f) : Math.max(0f, advisorAlpha - dt * 8f);
        }
        if (advisorAlpha <= 0.02f || !active) return;

        float ease = GlassUi.easeOutCubic(advisorAlpha);
        int count = (heal != null ? 1 : 0) + (swap != null ? 1 : 0);
        float cardW = 106f;
        drawGlassBox(ctx, 0f, 0f, cardW, count == 0 ? 17f : vertical() && count==2 ? 76f : 46f, 6f, accent, op * ease);
        if (cue == null) cue = Lang.tr("Свап во вторую руку", "Swap offhand");
        float scale = Math.min(0.65f, 96f / Math.max(1f, GlassUi.getTextWidth(tr, cue, 1f)));
        float labelW = GlassUi.getTextWidth(tr, cue, scale);
        GlassUi.drawText(ctx, tr, cue, (cardW - labelW) / 2f, 5f, GlassUi.applyAlpha(0xFFF6F7FC, ease), scale);
        float cx = count == 2 && !vertical() ? 18.5f : 37f;
        if (heal != null) {
            drawAdvisorSlot(ctx, tr, cx, 16f, heal, ease);
            if (!vertical()) cx += 37f;
        }
        if (swap != null) drawAdvisorSlot(ctx, tr, cx, vertical() && count==2 ? 46f:16f, swap, ease);
    }

    private static void drawAdvisorSlot(DrawContext ctx, TextRenderer tr, float x, float y, Suggestion s, float ease) {
        int col = s.accentRgb & 0x00FFFFFF;
        GlassUi.drawRoundedRect(ctx, x, y, 32f, 26f, 5.2f, GlassUi.applyAlpha(0x8A19191B, ease));
        GlassUi.drawRoundedOutline(ctx, x, y, 32f, 26f, 5.2f, 0.85f, GlassUi.applyAlpha(0x88000000 | col, ease));

        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + 8.5f, y + 1.5f, 0f);
        ctx.getMatrices().scale(0.94f, 0.94f, 1f);
        itemIcon(ctx,s.stack, 0, 0);
        ctx.getMatrices().pop();

        float sw = GlassUi.getTextWidth(tr, s.slotLabel, 0.50f);
        GlassUi.drawText(ctx, tr, s.slotLabel, x + 30.2f - sw, y + 2.0f, GlassUi.applyAlpha(0xFFD3D3D5, ease), 0.50f);

        float tw = GlassUi.getTextWidth(tr, s.tag, 0.52f);
        GlassUi.drawText(ctx, tr, s.tag, x + (32f - tw) * 0.5f, y + 18.6f, GlassUi.applyAlpha(0xFF000000 | GlassUi.brighten(col, 0.25f), ease), 0.52f);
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
        GlassUi.drawText(ctx, tr, line1, 17f, 4.8f, 0xFFF5F5F7, 0.66f);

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
        if (horizontal()) ctx.getMatrices().translate(w1+4,-18,0);
        drawGlassBox(ctx, 0f, 19f, w2, 13.5f, 4.5f, accent, op * 0.9f);
        GlassUi.drawText(ctx, tr, line2, 8f, 23.1f, 0xFFC2C2C4, 0.62f);
    }

    private static List<String[]> collectHotkeys(SnowlessConfig cfg, boolean preview) {
        List<String[]> list = new ArrayList<>();
        if (XRayController.isEnabled()) list.add(new String[]{"X-Ray", SnowlessClient.getKeyDisplayName(cfg.keyXray)});
        if (ImpactModeController.isEnabled()) list.add(new String[]{"Impact Mode", SnowlessClient.getKeyDisplayName(cfg.keyImpact)});
        if (CrushAuraController.isEnabled()) list.add(new String[]{"Crush Aura", SnowlessClient.getKeyDisplayName(cfg.keyCrushAura)});
        if (InspectCamera.isActive()) list.add(new String[]{"Inspect", SnowlessClient.getKeyDisplayName(cfg.keyInspect)});
        if (ZoomController.isActive()) list.add(new String[]{"Zoom", SnowlessClient.getKeyDisplayName(cfg.keyZoom)});
        if (list.isEmpty() && preview) {
            list.add(new String[]{"Zoom", SnowlessClient.getKeyDisplayName(cfg.keyZoom)});
        }
        return list;
    }

    private static void renderHotkeysLocal(DrawContext ctx, TextRenderer tr, SnowlessConfig cfg, int accent, float op, boolean preview) {
        List<String[]> active = collectHotkeys(cfg, preview);
        if (active.isEmpty()) return;
        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 104f, h = 14.5f + active.size() * 11.5f + 4.5f;

        float step=w==116?14f:w==108?13.5f:11.5f;
        if (columns>1) h=19+(float)Math.ceil(Math.round((h-19)/step)/(double)columns)*step;
        drawGlassBox(ctx, 0f, 0f, w*columns, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Hotkeys", 13f, 4.5f, 0xFFF5F5F7, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = 17f;
        for (String[] pair : active) {
            row(ctx,Math.round((ry-17)/11.5f),w,11.5f);
            GlassUi.drawText(ctx, tr, pair[0], 6.5f, ry + 1.5f, 0xFFDBDBDD, 0.60f);
            String tag = "[" + pair[1] + "]";
            float kw = GlassUi.getTextWidth(tr, tag, 0.58f);
            GlassUi.drawText(ctx, tr, tag, w - kw - 6.5f, ry + 1.7f, 0xFF000000 | bright, 0.58f);
            ctx.getMatrices().pop();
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
        // Вторая рука: размер виджета её учитывает (collectCooldownCount), значит и рисовать надо
        ItemStack off = client.player.getOffHandStack();
        if (!off.isEmpty() && !seen.contains(off.getItem())) {
            float p = client.player.getItemCooldownManager().getCooldownProgress(off, 0f);
            if (p > 0.01f) { stacks.add(off); progs.add(p); }
        }
        if (stacks.isEmpty() && preview) {
            stacks.add(new ItemStack(Items.ENDER_PEARL));
            progs.add(0.62f);
        }
        if (stacks.isEmpty()) return;

        int bright = GlassUi.brighten(accent, 0.34f);
        float w = 108f, h = 14.5f + stacks.size() * 13.5f + 4f;
        float step=w==116?14f:w==108?13.5f:11.5f;
        if (columns>1) h=19+(float)Math.ceil(Math.round((h-19)/step)/(double)columns)*step;
        drawGlassBox(ctx, 0f, 0f, w*columns, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, "Cooldowns", 13f, 4.5f, 0xFFF5F5F7, 0.64f);
        GlassUi.drawRoundedHorizontalGradient(ctx, 5f, 14f, w - 10f, 0.6f, 0f, 0x26FFFFFF, 0x05FFFFFF);

        float ry = 16.5f;
        for (int i = 0; i < stacks.size(); i++) {
            row(ctx,i,w,13.5f);
            ItemStack st = stacks.get(i);
            float p = progs.get(i);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(5.5f, ry + 0.8f, 0f);
            ctx.getMatrices().scale(0.66f, 0.66f, 1f);
            itemIcon(ctx,st, 0, 0);
            ctx.getMatrices().pop();

            String name = st.getName().getString();
            if (name.length() > 11) name = name.substring(0, 11);
            GlassUi.drawText(ctx, tr, name, 18.5f, ry + 3.0f, 0xFFDEDEE0, 0.58f);
            String pct = Math.round(p * 100f) + "%";
            GlassUi.drawText(ctx, tr, pct, w - GlassUi.getTextWidth(tr, pct, 0.56f) - 6f, ry + 3.2f, 0xFFA9A9AB, 0.56f);
            float bw = w - 24f;
            GlassUi.drawRoundedRect(ctx, 18.5f, ry + 10.6f, bw, 1.6f, 0.8f, 0x44202022);
            GlassUi.drawRoundedRect(ctx, 18.5f, ry + 10.6f, Math.max(2f, bw * p), 1.6f, 0.8f, 0xEE000000 | bright);
            ctx.getMatrices().pop();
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
        float step=w==116?14f:w==108?13.5f:11.5f;
        if (columns>1) h=19+(float)Math.ceil(Math.round((h-19)/step)/(double)columns)*step;
        drawGlassBox(ctx, 0f, 0f, w*columns, h, 5.5f, accent, op);
        GlassUi.drawCircle(ctx, 7.5f, 7.2f, 1.9f, 0xFF000000 | bright);
        GlassUi.drawText(ctx, tr, Lang.tr("Зелья", "Active potions"), 13f, 4.5f, 0xFFF5F5F7, 0.64f);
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
        row(ctx,Math.round((ry-17)/11.5f),w,11.5f);
        GlassUi.drawCircle(ctx, 7.5f, ry + 4.4f, 1.8f, dotCol);
        GlassUi.drawText(ctx, tr, lbl, 12.5f, ry + 1.5f, 0xFFE8E8EA, 0.59f);
        GlassUi.drawText(ctx, tr, dur, w - GlassUi.getTextWidth(tr, dur, 0.58f) - 6f, ry + 1.7f, low ? 0xFFFF5566 : 0xFFA9A9AB, 0.58f);
        ctx.getMatrices().pop();
    }

    // ==================== TARGET HUD + ПРОЧНОСТЬ БРОНИ В ПРОЦЕНТАХ ====================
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
                    healGhost = smoothHp;
                    smoothAbs = getAbsRatio(active);
                    hpNum = TargetHealth.health(active);
                    lastHpRaw = hpNum;
                    lagHold = dmgFlash = healFlash = 0f;
                }
                lastTarget = active;
                targetAlpha = Math.min(1f, targetAlpha + dt * 11f);
            } else {
                targetAlpha = Math.max(0f, targetAlpha - dt * 7f);
                if (targetAlpha <= 0.01f) { lastTarget = null; return; }
            }
            if (lastTarget == null) return;
            shown = lastTarget;
            float raw = TargetHealth.health(shown);
            float target = getHpRatio(shown);
            // Новое событие от сервера: урон или хилл
            if (lastHpRaw >= 0f && raw < lastHpRaw - 0.01f) { dmgFlash = 1f; lagHold = 0.38f; }
            if (lastHpRaw >= 0f && raw > lastHpRaw + 0.01f) { healFlash = 1f; }
            lastHpRaw = raw;
            if (target < smoothHp) {
                smoothHp = GlassUi.smooth(smoothHp, target, 18f, dt);          // урон — полоса падает быстро
                healGhost = Math.min(healGhost, target);
            } else {
                healGhost = Math.max(healGhost, target);                         // хилл — призрак сразу, заливка догоняет
                smoothHp = GlassUi.smooth(smoothHp, target, 5.5f, dt);
            }
            if (healGhost <= smoothHp + 0.002f) healGhost = smoothHp;
            if (damageLagHp < smoothHp) damageLagHp = smoothHp;
            else if (lagHold > 0f) lagHold -= dt;
            else damageLagHp = GlassUi.smooth(damageLagHp, smoothHp, 5f, dt);
            smoothAbs = GlassUi.smooth(smoothAbs, getAbsRatio(shown), 10f, dt);
            hpNum = GlassUi.smooth(hpNum, raw, 12f, dt);
            if (Math.abs(hpNum - raw) < 0.05f) hpNum = raw;
            dmgFlash = Math.max(0f, dmgFlash - dt * 3.2f);
            healFlash = Math.max(0f, healFlash - dt * 2.4f);
            ease = GlassUi.easeOutCubic(targetAlpha);
        }

        boolean showArmor = SnowlessClient.CONFIG.targetHudArmorPct && (preview || TargetIntelTracker.hasAnyArmor(shown));
        int bright = GlassUi.brighten(accent, 0.38f);
        int dark = GlassUi.darken(accent, 0.55f);
        float cardW = 138f;
        float cardH = showArmor ? 48f : 36f;

        drawGlassBox(ctx, 0f, 0f, cardW, cardH+(vertical()?28:0), 7.5f, accent, op * ease);

        int headSize = 24;
        float headX = vertical()?57f:6f, headY = 6f;
        GlassUi.drawRoundedRect(ctx, headX - 1f, headY - 1f, headSize + 2f, headSize + 2f, 4f, GlassUi.applyAlpha(0xFF19191B, ease));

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

        if (vertical()) ctx.getMatrices().translate(0,28,0);
        float infoX = vertical()?7f:headX+headSize+7f;
        float barW = cardW - infoX - 7.5f;
        GlassUi.drawText(ctx, tr, rawName, infoX, 6.0f, GlassUi.applyAlpha(0xFFF9F9FB, ease), 0.74f);
        String dist = preview ? "2.4m" : String.format(Locale.US, "%.1fm", client.player.distanceTo(shown));
        GlassUi.drawText(ctx, tr, dist, cardW - GlassUi.getTextWidth(tr, dist, 0.56f) - 7.5f, 6.8f,
                GlassUi.applyAlpha(0xFF969698, ease), 0.56f);

        float hp = preview ? 15.2f : Math.max(0f, hpNum);
        float abs = preview ? 4.0f : Math.max(0f, shown.getAbsorptionAmount());
        String hpStr = String.format(Locale.US, "HP: %.1f", hp);
        GlassUi.drawText(ctx, tr, hpStr, infoX, 15.6f, GlassUi.applyAlpha(0xFFCFCFD1, ease), 0.63f);
        if (abs > 0.1f) {
            GlassUi.drawText(ctx, tr, String.format(Locale.US, " (%.1f)", abs),
                    infoX + GlassUi.getTextWidth(tr, hpStr, 0.63f), 15.6f, GlassUi.applyAlpha(0xFFFFD452, ease), 0.63f);
        }

        float barY = 25.5f, barH = 4.8f;
        // Вспышки: красноватая при уроне, светлая при хилле
        if (dmgFlash > 0.01f) GlassUi.drawSoftShadow(ctx, infoX, barY, barW, barH, 2.4f, 4f, GlassUi.applyAlpha(0x60FF3045, ease * dmgFlash));
        if (healFlash > 0.01f) GlassUi.drawSoftShadow(ctx, infoX, barY, barW, barH, 2.4f, 4f, GlassUi.applyAlpha(0x50D8FFE0, ease * healFlash));
        GlassUi.drawRoundedRect(ctx, infoX, barY, barW, barH, 2.4f, GlassUi.applyAlpha(0xFF1B1B1D, ease));
        // Отщеп урона: сначала белый, стекая — краснеет и тает
        if (damageLagHp > smoothHp + 0.002f) {
            int chip = GlassUi.lerpColor(0xB0FF4A5A, 0xE0FFFFFF, Math.min(1f, lagHold / 0.38f));
            GlassUi.drawRoundedRect(ctx, infoX, barY, Math.max(barH, barW * Math.min(1f, damageLagHp)), barH, 2.4f, GlassUi.applyAlpha(chip, ease));
        }
        // Призрак хилла: куда дорастёт полоса, мягко пульсирует
        if (healGhost > smoothHp + 0.002f) {
            float pulse = 0.75f + 0.25f * (float) Math.sin(System.nanoTime() / 1e9 * 9.0);
            GlassUi.drawRoundedRect(ctx, infoX, barY, Math.max(barH, barW * Math.min(1f, healGhost)), barH, 2.4f,
                    GlassUi.applyAlpha(0x70E6FFF0, ease * pulse));
        }
        if (smoothHp > 0.005f) {
            float fillW = Math.max(barH, barW * Math.min(1f, smoothHp));
            GlassUi.drawSoftShadow(ctx, infoX, barY, fillW, barH, 2.4f, 3f, GlassUi.applyAlpha(0x45000000 | accent, ease));
            GlassUi.drawRoundedHorizontalGradient(ctx, infoX, barY, fillW, barH, 2.4f,
                    GlassUi.applyAlpha(0xFF000000 | dark, ease), GlassUi.applyAlpha(0xFF000000 | bright, ease));
            // Блик на конце полосы в момент удара/хилла
            float fl = Math.max(dmgFlash, healFlash);
            if (fl > 0.01f) GlassUi.drawGlowCircle(ctx, infoX + fillW - 1f, barY + barH * 0.5f, 5f, GlassUi.applyAlpha(0xC0FFFFFF, ease * fl));
        }
        if (smoothAbs > 0.005f) {
            GlassUi.drawRoundedHorizontalGradient(ctx, infoX, barY + barH - 1.5f, Math.max(3f, barW * Math.min(1f, smoothAbs)), 1.5f, 0.75f,
                    GlassUi.applyAlpha(0xFFE5A924, ease), GlassUi.applyAlpha(0xFFFFE57A, ease));
        }

        if (showArmor) {
            GlassUi.drawRoundedHorizontalGradient(ctx, 6f, 33.2f, cardW - 12f, 0.55f, 0f,
                    GlassUi.applyAlpha(0x22FFFFFF, ease), GlassUi.applyAlpha(0x05FFFFFF, ease));
            ItemStack[] fakeArmor = preview ? new ItemStack[]{
                    new ItemStack(Items.NETHERITE_HELMET),
                    new ItemStack(Items.NETHERITE_CHESTPLATE),
                    new ItemStack(Items.NETHERITE_LEGGINGS),
                    new ItemStack(Items.NETHERITE_BOOTS)
            } : null;
            int[] fakePcts = {96, 84, 58, 24};

            float slotW = (cardW - 12f) / 4.0f;
            for (int i = 0; i < 4; i++) {
                float ax = 6f + i * slotW;
                ItemStack piece = preview ? fakeArmor[i] : shown.getEquippedStack(ARMOR_SLOTS[i]);
                if (piece.isEmpty()) {
                    GlassUi.drawText(ctx, tr, "—", ax + 11f, 37.5f, GlassUi.applyAlpha(0xFF5F5F61, ease), 0.55f);
                    continue;
                }
                ctx.getMatrices().push();
                ctx.getMatrices().translate(ax + 1f, 35.4f, 0f);
                ctx.getMatrices().scale(0.58f, 0.58f, 1f);
                itemIcon(ctx,piece, 0, 0);
                ctx.getMatrices().pop();

                int pct = preview ? fakePcts[i] : TargetIntelTracker.getDurabilityPercent(piece);
                String pTxt = pct >= 0 ? (pct + "%") : "—";
                int pCol = pct >= 0 ? TargetIntelTracker.getDurabilityColor(pct) : 0x9EAAC0;
                GlassUi.drawText(ctx, tr, pTxt, ax + 11.5f, 37.8f, GlassUi.applyAlpha(0xFF000000 | pCol, ease), 0.53f);
            }
        }
    }

    private static void drawGlassBox(DrawContext ctx,float x,float y,float w,float h,float r,int accent,float opacity) {
        var wc=GlassUi.widget;
        if (wc!=null) {
            if (wc.material==3) return;
            x-=wc.offsetX;
            y-=wc.offsetY;
        }
        if (wc==null || wc.material==0) glass(ctx,x,y,w,h,r,accent,opacity);
        if (wc==null) return;
        int fill=wc.material==2 ? 0xff000000 : wc.background!=0 ? wc.background : wc.material==1 ? 0xff252830 : 0;
        if (fill!=0) GlassUi.drawRoundedRect(ctx,x,y,w,h,r,GlassUi.applyAlpha(fill,wc.material==2 ? 1f:opacity));
        if (wc.border!=0) GlassUi.drawRoundedOutline(ctx,x,y,w,h,r,.8f,GlassUi.applyAlpha(wc.border,opacity));
    }

    private static void glass(DrawContext ctx, float x, float y, float w, float h, float r, int accent, float opacity) {
        float op = Math.max(0.12f, Math.min(1f, opacity));
        float cut = Math.min(5f, h * 0.28f);
        boolean drawn=false;
        if (useLiquid && h>0 && w>0) {
            var m=ctx.getMatrices().peek().getPositionMatrix();
            float sw=ctx.getScaledWindowWidth(), sh=ctx.getScaledWindowHeight();
            ctx.draw();
            float scale=(float)Math.hypot(m.m00(),m.m01());
            float cx=m.m30()+(x+w/2)*m.m00()+(y+h/2)*m.m10();
            float cy=m.m31()+(x+w/2)*m.m01()+(y+h/2)*m.m11();
            liquid.rotation=(float)Math.atan2(m.m01(),m.m00());
            drawn=liquid.draw((cx-w*scale/2)/sw,(cy-h*scale/2)/sh,
                    w*scale/sw,h*scale/sh,Math.min(.5f,r/h),.25f,.1f,.96f*SnowlessClient.CONFIG.glassOpacity*op,-.018f,0,false);
        }
        if (drawn) {
            GlassUi.drawRoundedRect(ctx,x,y,w,h,r,GlassUi.applyAlpha(0x15000000 | (accent&0xffffff),op));
        } else {
            GlassUi.drawSoftShadow(ctx, x, y + 1.5f, w, h, r, 6f, GlassUi.applyAlpha(0x70000000, op));
            GlassUi.drawGlassSurface(ctx, x, y, w, h, r, cut, 1, SnowlessClient.CONFIG.menuGlassColor, accent, op);
        }
        // Блик пробегает по виджету раз в ~7 секунд; соседние виджеты — со сдвигом
        double tt = (System.nanoTime() / 1e9 + (x * 0.013 + y * 0.021)) % 7.0;
        if (tt < 1.4) GlassUi.drawShine(ctx, x, y, w, h, (float) (tt / 1.4), 0xFFFFFF, op * 0.10f);
    }

    private static float getHpRatio(LivingEntity e) { return Math.max(0f, Math.min(1f, TargetHealth.health(e) / TargetHealth.maxHealth(e))); }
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
