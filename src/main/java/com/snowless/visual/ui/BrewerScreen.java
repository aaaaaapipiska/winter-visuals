package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.AutoBrewer;
import com.snowless.visual.util.AutoBrewer.Point;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

public final class BrewerScreen extends Screen {
    private final Screen parent;
    private String error="";
    private int x,y,w,col,row;
    public BrewerScreen(Screen parent) {
        super(Text.literal("Автозельеварка"));
        this.parent=parent;
    }
    @Override protected void init() {
        w=Math.min(378,width-24);
        col=(w-6)/2;
        row=Math.clamp((height-65)/9,13,20);
        x=(width-w)/2;
        y=(height-9*row-48)/2;
    }
    @Override public boolean shouldPause() { return false; }
    @Override public void close() { client.setScreen(parent); }
    @Override public void renderBackground(DrawContext d,int mx,int my,float delta) {}
    private void label(DrawContext d,String text,int dy) {
        d.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(text,w),x,y+dy,0xFFEBEEF5);
    }
    private void button(DrawContext d,int i,String text,boolean on,int mx,int my) {
        int left=x+i%2*(col+6), top=y+26+i/2*row;
        boolean hover=mx>=left && mx<left+col && my>=top && my<top+row-2;
        GlassUi.drawRoundedRect(d,left,top,col,row-2,5,hover?0xAA657281:on?0x99444F61:0x992B2D36);
        d.drawCenteredTextWithShadow(textRenderer,textRenderer.trimToWidth(text,col-6),left+col/2,top+(row-10)/2,on?-1:0xFFCED3DC);
    }
    @Override public void render(DrawContext d,int mx,int my,float delta) {
        var c=SnowlessClient.CONFIG;
        GlassUi.drawRoundedRect(d,x-7,y-6,w+14,row*9+58,10,0xF0101218);
        label(d,"Автозельеварка   ·   FunTime",0);
        label(d,"ЛКМ — выбрать, затем ПКМ по блоку. ПКМ здесь — сброс",13);
        for (Point p:Point.values()) {
            if (!c.brewCombine && p.ordinal()>=10) break;
            var pos=AutoBrewer.point(p);
            button(d,p.ordinal(),(pos==null?"":"✓ ")+p.title,pos!=null,mx,my);
        }
        button(d,13,"Скрещивание · "+(c.brewCombine?"вкл":"выкл"),c.brewCombine,mx,my);
        button(d,14,"Вода на сундук · "+c.brewWater,true,mx,my);
        button(d,15,"Назад",false,mx,my);
        button(d,16,"Привязать по порядку",false,mx,my);
        button(d,17,AutoBrewer.running()?"Остановить · End":"Запустить",true,mx,my);
        label(d,error.isEmpty()?AutoBrewer.status():error,29+9*row);
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        int dx=(int)mx-x,dy=(int)my-y-26;
        if (dx<0 || dx>=w || dy<0 || dy>=row*9 || dy%row>=row-2 || dx%(col+6)>=col) return false;
        int i=dy/row*2+dx/(col+6);
        var c=SnowlessClient.CONFIG;
        error="";
        if (i==15) close();
        else if (i==17 && button==0) {
            if (AutoBrewer.running()) AutoBrewer.stop("Остановлено");
            else {
                error=AutoBrewer.start();
                if (error.isEmpty()) client.setScreen(null);
            }
        } else if (!AutoBrewer.running()) {
            if (i<(c.brewCombine?13:10)) AutoBrewer.mark(Point.values()[i],button==1);
            else if (i==13) { c.brewCombine=!c.brewCombine; c.save(); }
            else if (i==14) { c.brewWater=c.brewWater>=27?3:c.brewWater+3; c.save(); }
            else if (i==16) AutoBrewer.sequence();
        }
        return true;
    }
}
