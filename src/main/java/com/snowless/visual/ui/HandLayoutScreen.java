package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.Perspective;
import net.minecraft.text.Text;
import net.minecraft.util.Arm;
import org.lwjgl.glfw.GLFW;

public final class HandLayoutScreen extends Screen {
    private final Screen parent;
    private final SnowlessConfig cfg = SnowlessClient.CONFIG;
    private final Perspective previous;
    private boolean arms, left, dragging, locked;
    private final boolean wasEnabled;
    private boolean edited;
    private double mouseStartX, mouseStartY;
    private float startX, startY;

    public HandLayoutScreen(Screen parent) {
        super(Text.literal(Lang.tr("Позиции рук", "Hand positions")));
        this.parent = parent;
        var mc = MinecraftClient.getInstance();
        previous = mc.options.getPerspective();
        mc.options.setPerspective(Perspective.FIRST_PERSON);
        left = mc.player != null && mc.player.getMainArm() == Arm.LEFT;
        arms = mc.player != null && mc.player.getMainHandStack().isEmpty() && mc.player.getOffHandStack().isEmpty();
        wasEnabled = cfg.viewModel;
        cfg.viewModel = true;
    }

    public boolean previewArms() { return arms; }

    private boolean holding(boolean side) {
        if (arms || client == null || client.player == null) return false;
        var player = client.player;
        return !(side == (player.getMainArm() == Arm.LEFT)
                ? player.getMainHandStack() : player.getOffHandStack()).isEmpty();
    }

    private SnowlessConfig.HandPlacement placement(boolean side,boolean edit) {
        if (!holding(side)) return cfg.placement(side,false);
        var p=client.player;
        return cfg.itemSlot(side,side==(p.getMainArm()==Arm.LEFT)?p.getMainHandStack():p.getOffHandStack(),edit);
    }
    private SnowlessConfig.HandPlacement slot() { return placement(left,false); }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {}

    private int barWidth() { return Math.min(width - 8, 310); }

    private int buttonAt(double mx, double my) {
        int start = (width - barWidth()) / 2;
        if (my < 10 || my > 29 || mx < start || mx >= start + barWidth()) return -1;
        return (int)((mx-start) * 5 / barWidth());
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        if (client == null || client.player == null) { close(); return; }
        float w = barWidth(), x = (width-w)*0.5f;
        GlassUi.drawRoundedRect(ctx,x,6,w,42,9,0xDF10121C);
        GlassUi.drawRoundedOutline(ctx,x,6,w,42,9,0.8f,0x54C4C8DC);
        for (int i=0; i<5; i++) {
            String label = switch (i) {
                case 0 -> Lang.tr("Левая","Left");
                case 1 -> Lang.tr("Правая","Right");
                case 2 -> arms ? Lang.tr("Без вещей","Bare hands") : Lang.tr("Как в игре","In game");
                case 3 -> Lang.tr("Сброс","Reset");
                default -> Lang.tr("Готово","Done");
            };
            float bx = x + w*i/5;
            boolean selected = i == (left ? 0 : 1);
            if (selected || buttonAt(mx,my) == i || i == 2)
                GlassUi.drawRoundedRect(ctx,bx+2,10,w/5-4,18,6,
                        selected ? (cfg.uiAccentColor & 0xFFFFFF) | 0x99000000 : 0x21FFFFFF);
            GlassUi.drawText(ctx,textRenderer,label,bx+w/10-textRenderer.getWidth(label)*0.35f,16,0xFFF6F6FC,0.7f);
        }
        var p = slot();
        String status = (holding(left) ? Lang.tr("Предмет", "Item") : Lang.tr("Рука", "Arm"))
                + "    X " + Math.round(p.x*100) + "%    Y " + Math.round(p.y*100) + "%    Z " + Math.round(p.depth*100);
        centered(ctx,status,34);
        String hint = Lang.tr("Тяни мышью   ·   Колесо — глубина   ·   TAB — режим   ·   Esc — готово",
                "Drag to move   ·   Scroll for depth   ·   TAB for mode   ·   Esc to finish");
        float hw = textRenderer.getWidth(hint)*0.68f+16;
        GlassUi.drawRoundedRect(ctx,(width-hw)/2,height-22,hw,16,7,0xD810121C);
        centered(ctx,hint,height-17);
    }

    private void centered(DrawContext ctx, String label, float y) {
        GlassUi.drawText(ctx,textRenderer,label,(width-textRenderer.getWidth(label)*0.68f)*0.5f,y,0xFFE5E6F2,0.68f);
    }

    private SnowlessConfig.HandPlacement dragSlot;

    private boolean nearestSide(double mx, double my) {
        var l = placement(true,false);
        var r = placement(false,false);
        double lx = mx - width * (0.18 + l.x), ly = my - height * (0.78 + l.y);
        double rx = mx - width * (0.82 + r.x), ry = my - height * (0.78 + r.y);
        return lx*lx + ly*ly <= rx*rx + ry*ry;
    }

    private void reset() {
        edited = true;
        placement(left,true).set(0,0,0);
        dragging = false;
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return false;
        int target = buttonAt(mx,my);
        if (target >= 0) {
            switch (target) {
                case 0,1 -> { left = target == 0; locked = true; }
                case 2 -> arms = !arms;
                case 3 -> reset();
                case 4 -> close();
            }
            return true;
        }
        if (!locked) left = nearestSide(mx, my);
        locked = false;
        dragging = true;
        mouseStartX = mx;
        mouseStartY = my;
        dragSlot = placement(left,true);
        startX = dragSlot.x;
        startY = dragSlot.y;
        return true;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (!dragging || button != 0) return false;
        var p = dragging ? dragSlot : placement(left,true);
        edited = true;
        p.set(startX+(float)((mx-mouseStartX)/width), startY+(float)((my-mouseStartY)/height), p.depth);
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0) dragging = false;
        return true;
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (dragging) return true;
        if (!locked && my > 48) left = nearestSide(mx, my);
        var p = dragging ? dragSlot : placement(left,true);
        edited = true;
        p.set(p.x,p.y,p.depth + (float)vertical*0.025f);
        return true;
    }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_TAB) { arms = !arms; dragging = false; return true; }
        if (key == GLFW.GLFW_KEY_R) { reset(); return true; }
        return super.keyPressed(key,scanCode,modifiers);
    }

    @Override public void close() {
        if (client != null) client.setScreen(client.player == null ? null : parent);
    }

    @Override public void removed() {
        MinecraftClient.getInstance().options.setPerspective(previous);
        if (!edited) cfg.viewModel = wasEnabled;
        cfg.save();
        super.removed();
    }
}
