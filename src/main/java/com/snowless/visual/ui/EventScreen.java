package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.FunEvent;
import com.snowless.visual.util.FunEvents;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import java.util.*;

public final class EventScreen extends Screen {
    private final Screen parent;
    private final List<String> types = new ArrayList<>();
    private List<FunEvent> rows = List.of();
    private int offset, left, top, w, count;
    private long refresh;
    public EventScreen(Screen parent) {
        super(Text.literal("FunTime"));
        this.parent=parent;
    }
    @Override public boolean shouldPause() { return false; }
    @Override public void close() { client.setScreen(parent); }
    @Override protected void init() {
        w=Math.min(380,width-12);
        count=Math.clamp((height-116)/19,1,10);
        left=(width-w)/2;
        top=(height-100-count*19)/2;
        reload();
    }
    private void reload() {
        var cfg=SnowlessClient.CONFIG;
        var all=FunEvents.rows();
        types.clear();
        types.add("");
        types.addAll(FunEvent.TYPES);
        for (var e:all) if (!types.contains(e.name())) types.add(e.name());
        if (!types.contains(cfg.ftEvent)) types.add(cfg.ftEvent);
        rows=all.stream().filter(e -> e.matches(cfg.ftHundreds,cfg.ftEvent)).toList();
        offset=Math.clamp(offset,0,Math.max(0,rows.size()-count));
        refresh=System.currentTimeMillis()+500;
    }
    private void button(DrawContext ctx,int x,int y,int size,String name,boolean active,int mx,int my) {
        boolean hover=mx>=x && mx<x+size && my>=y && my<y+16;
        GlassUi.drawRoundedGradient(ctx,x,y,size,16,5,active?0xFFF9F9F9:hover?0x55FFFFFF:0x26FFFFFF,
                active?0xFFBBBBBB:0x0CFFFFFF);
        GlassUi.drawTopHighlight(ctx,x,y,size,5,0x52FFFFFF);
        ctx.drawCenteredTextWithShadow(textRenderer,textRenderer.trimToWidth(name,size-4),x+size/2,y+4,
                active?0xFF202020:0xFFFFFFFF);
    }
    @Override public void render(DrawContext ctx,int mx,int my,float delta) {
        FunEvents.poll();
        long now=System.currentTimeMillis();
        if (now>=refresh) reload();
        var cfg=SnowlessClient.CONFIG;
        int x=left+8, y=top+8, inner=w-16;
        GlassUi.drawRoundedGradient(ctx,left,top,w,100+19*count,10,0xF4222225,0xF5070709);
        GlassUi.drawRoundedOutline(ctx,left,top,w,100+19*count,10,1,0x55FFFFFF);
        ctx.drawTextWithShadow(textRenderer,"FunTime  /  Events",x,y+4,0xFFFFFFFF);
        button(ctx,x+inner-40,y,40,"Back",false,mx,my);
        for (int i=0;i<10;i++)
            button(ctx,x+i*inner/10,y+21,inner/10-1,i==0?"All":i+"00",cfg.ftHundreds==i,mx,my);
        button(ctx,x,y+41,inner-94,"‹  "+(cfg.ftEvent.isEmpty()?"All events":cfg.ftEvent)+"  ›",false,mx,my);
        button(ctx,x+inner-90,y+41,90,cfg.ftMarker?"Pin on":"Pin off",cfg.ftMarker,mx,my);
        int start=y+64;
        if (rows.isEmpty()) ctx.drawCenteredTextWithShadow(textRenderer,"No matching announcements",width/2,start+5,0xFFCCCCCC);
        for (int i=0;i<count && i+offset<rows.size();i++) {
            var e=rows.get(i+offset);
            int row=start+i*19;
            boolean hot=mx>=x && mx<x+inner && my>=row && my<row+18;
            GlassUi.drawRoundedRect(ctx,x,row,inner,18,4,hot?0x32FFFFFF:0x0FFFFFFF);
            ctx.drawTextWithShadow(textRenderer,"#"+e.server(),x+5,row+5,0xFFCCCCCC);
            ctx.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(e.name(),inner-150),x+51,row+5,0xFFFFFFFF);
            String label=textRenderer.trimToWidth(e.status(now),92);
            ctx.drawTextWithShadow(textRenderer,label,x+inner-6-textRenderer.getWidth(label),row+5,0xFFFFFFFF);
        }
        int foot=start+19*count+4;
        ctx.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(FunEvents.status(),inner-55),x,foot,0xFFBBBBBB);
        String n=(rows.isEmpty()?0:offset+1)+"/"+rows.size();
        ctx.drawTextWithShadow(textRenderer,n,x+inner-textRenderer.getWidth(n),foot,0xFFCCCCCC);
    }
    @Override public boolean mouseScrolled(double x,double y,double h,double v) {
        offset=Math.clamp(offset-(int)Math.signum(v),0,Math.max(0,rows.size()-count));
        return true;
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        var cfg=SnowlessClient.CONFIG;
        double x=mx-left-8,y=my-top-8;
        int inner=w-16;
        if (x<0 || x>=inner || y<0 || button>1) return false;
        if (y<16 && x>=inner-40) { close(); return true; }
        if (y>=21 && y<37) cfg.ftHundreds=(int)(x*10/inner);
        else if (y>=41 && y<57) {
            if (x>=inner-90) cfg.ftMarker=!cfg.ftMarker;
            else cfg.ftEvent=types.get(Math.floorMod(types.indexOf(cfg.ftEvent)+(button==1 || x<(inner-94)/2?-1:1),types.size()));
        } else if (y>=64 && y<64+count*19 && (int)((y-64)/19)+offset<rows.size()) {
            cfg.ftEvent=rows.get((int)((y-64)/19)+offset).name();
        } else return false;
        cfg.save();
        offset=0;
        reload();
        return true;
    }
}
