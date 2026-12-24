package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.util.AutoWarden;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

public final class WardenScreen extends Screen {
    private final SnowlessConfig c = SnowlessClient.CONFIG;
    private final Screen parent;
    private final String[] labels = {"Зелья", "Броня", "Еда и яблоки", "Явная пыль",
            "Дезориентация", "Трапки", "Божья аура"};
    private final boolean[] enabled = {c.wardenPotions, c.wardenArmor, c.wardenFood,
            c.wardenDust, c.wardenDisorient, c.wardenTrap, c.wardenAura};
    private int x, y, w, col;
    private String error = "";
    private boolean manual = !AutoWarden.running() || AutoWarden.manual();

    public WardenScreen(Screen parent) {
        super(Text.literal("Автоварден"));
        this.parent = parent;
    }

    @Override protected void init() {
        w = Math.min(374, width - 32);
        col = (w - 8) / 2;
        x = (width - w) / 2;
        y = (height - 216) / 2;
        field(0, 30, col, "На ивент", c.wardenEvent, s -> c.wardenEvent = s);
        field(col + 8, 30, col, "На базу", c.wardenBase, s -> c.wardenBase = s);
        field(0, 154, w, "Дополнительные названия", c.wardenNames, s -> c.wardenNames = s);
    }

    private void field(int dx, int dy, int width, String hint, String value, java.util.function.Consumer<String> save) {
        var box = new TextFieldWidget(textRenderer, x+dx, y+dy, width, 16, Text.literal(hint));
        box.setMaxLength(255);
        box.setText(value == null ? "" : value);
        box.setChangedListener(save);
        box.setEditable(!AutoWarden.running());
        addDrawableChild(box);
    }

    private void button(DrawContext d, int dx, int dy, int width, String label, boolean on) {
        GlassUi.drawRoundedRect(d, x+dx, y+dy, width, 16, 5, on ? 0xAD675988 : 0x992A303A);
        d.drawCenteredTextWithShadow(textRenderer, label, x+dx+width/2, y+dy+4, on ? -1 : 0xFFCCD0DB);
    }

    private void label(DrawContext d, String text, int dx, int dy) {
        d.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(text, w-dx), x+dx, y+dy, 0xFFE0DEED);
    }

    @Override public void render(DrawContext d, int mx, int my, float delta) {
        GlassUi.drawRoundedRect(d, x-10, y-8, w+20, 232, 10, 0xEE10131C);
        label(d, "Автоварден  ·  FunTime", 0, 1);
        label(d, "На ивент", 0, 18);
        label(d, "На базу", col+8, 18);
        button(d, 0, 51, col, "−   Сундуков  " + c.wardenChests + "   +", false);
        button(d, col+8, 51, col, "−   Запас  " + c.wardenReserve + " с   +", false);
        for (int i=0; i<labels.length; i++)
            button(d, (i%2)*(col+8), 71+(i/2)*18, col, (enabled[i] ? "✓ " : "") + labels[i], enabled[i]);
        label(d, "Ещё предметы по имени, через запятую", 0, 143);
        button(d, col+8, 125, col, manual ? "Режим · Подсказки" : "Режим · Авто", manual);
        String hint=manual ? "Только HUD · управление вручную" : "FunTime запрещает автоход и автокоманды";
        label(d, !error.isEmpty() ? error : AutoWarden.running() ? AutoWarden.status() : hint, 0, 177);
        button(d, 0, 195, col, "Сохранить и назад", false);
        button(d, col+8, 195, col, AutoWarden.running() ? "Остановить" : manual ? "Включить HUD" : "Старт на базе", true);
        super.render(d, mx, my, delta);
    }

    private void store() {
        c.wardenPotions=enabled[0]; c.wardenArmor=enabled[1]; c.wardenFood=enabled[2];
        c.wardenDust=enabled[3]; c.wardenDisorient=enabled[4]; c.wardenTrap=enabled[5]; c.wardenAura=enabled[6];
        c.save();
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0 || mx<x || mx>=x+w) return super.mouseClicked(mx,my,button);
        int right = mx >= x+col+8 ? 1 : 0;
        double dx = mx-x-right*(col+8), dy = my-y;
        if (dx<col && dy>=195 && dy<211) {
            if (right==0) close();
            else if (AutoWarden.running()) {
                AutoWarden.stop("Остановлено");
                clearAndInit();
            } else {
                store();
                error = AutoWarden.start(client,manual);
                if (error.isEmpty()) client.setScreen(null);
            }
            return true;
        }
        if (!AutoWarden.running() && dx<col) {
            if (dy>=51 && dy<67) {
                int sign = dx<col/2 ? -1 : 1;
                if (right==0) c.wardenChests=Math.clamp(c.wardenChests+sign,1,50);
                else c.wardenReserve=Math.clamp(c.wardenReserve+sign*5,10,120);
                return true;
            }
            if (dy>=71 && dy<141 && ((int)dy-71)%18<16) {
                int i=((int)dy-71)/18*2+right;
                if (i<enabled.length) enabled[i]=!enabled[i];
                else { manual=!manual; error=""; }
                return true;
            }
        }
        return super.mouseClicked(mx,my,button);
    }

    @Override public void renderBackground(DrawContext d, int mx, int my, float delta) {}
    @Override public void close() { store(); client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
