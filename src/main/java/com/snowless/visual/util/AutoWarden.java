package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.mixin.WardenBossBars;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

public final class AutoWarden {
    private enum Phase {
        SUPPLY("Поиск зелья"), DRINK("Невидимость"), OUT("Телепорт на ивент"),
        LOOT("Поиск добычи"), RETURN("Возврат после PvP"), IN("Телепорт на базу"),
        STORE("Разгрузка"), DEAD("Возрождение");
        final String label;
        Phase(String label) { this.label=label; }
    }

    private static AutoWarden run;
    private static String last="Старт у сундуков на базе · End — стоп";
    private final MinecraftClient mc;
    private final SnowlessConfig cfg=SnowlessClient.CONFIG;
    private final WardenArea area=new WardenArea();
    private final WardenLoot loot=new WardenLoot(cfg);
    private final BlockPos base;
    private final Object dimension, connection;
    private Phase phase=Phase.SUPPLY;
    private BlockPos center, target;
    private WardenPath path;
    private int now, since, nextScan, nextClick, opened, pvpUntil, previousSlot=-1, nextRespawn;
    private int requested=-1, sync=-1, count, retries, readyAt;
    private boolean packet, idle, took, using;
    private int failures;
    private ItemStack transfer=ItemStack.EMPTY;
    private int transferIndex;
    private String note="";

    private AutoWarden(MinecraftClient client) {
        mc=client;
        base=client.player.getBlockPos();
        dimension=client.world.getRegistryKey();
        connection=client.getNetworkHandler();
        loot.snapshot(client.player.getInventory());
    }

    public static boolean running() { return run!=null; }
    public static boolean walking() { return run!=null && run.path!=null && run.path.forward; }
    public static boolean jumping() { return walking() && run.path.jump; }
    public static String status() {
        return run==null ? last : run.phase.label+" · "+run.count+"/"+run.cfg.wardenChests+" "+run.note;
    }

    public static String start(MinecraftClient mc) {
        if (running()) return "Уже запущено";
        if (mc.player==null || mc.world==null || !mc.player.isAlive()) return "Войди на сервер";
        AutoWarden bot=new AutoWarden(mc);
        var c=bot.cfg;
        if (!WardenSignals.command(c.wardenEvent) || !WardenSignals.command(c.wardenBase)
                || c.wardenEvent.equalsIgnoreCase(c.wardenBase)) return "Укажи две разные команды с /";
        if (!bot.loot.configured()) return "Выбери добычу";
        if (c.wardenReserve<10 || c.wardenReserve>120 || c.wardenChests<1 || c.wardenChests>50)
            return "Проверь лимит и запас";
        run=bot;
        return "";
    }

    public static void stop(String reason) {
        if (run==null) return;
        var bot=run;
        run=null;
        bot.release();
        last=reason;
        if (bot.mc.player!=null) bot.mc.player.sendMessage(Text.literal("Автоварден · "+reason),false);
    }

    public static void teleported() {
        if (running() && (run.phase==Phase.OUT || run.phase==Phase.IN)) run.packet=true;
    }

    public static void tick(MinecraftClient mc) {
        if (run==null) return;
        if (mc.getNetworkHandler()!=run.connection || mc.world==null || mc.player==null || mc.interactionManager==null) {
            stop("Нет соединения");
            return;
        }
        if (InputUtil.isKeyPressed(mc.getWindow().getHandle(),GLFW.GLFW_KEY_END)) {
            stop("Остановлено");
            return;
        }
        run.update(mc.player,mc.world);
    }

    public static void message(String text) {
        if (run==null) return;
        String s=WardenSignals.clean(text);
        if (WardenSignals.pvp(s)) {
            int sec=WardenSignals.seconds(s);
            run.pvpUntil=WardenSignals.ended(s) ? run.now :
                    run.now+20*(sec>0 ? Math.min(300,sec)+1 : 32);
        }
        if (run.mc.world!=null && run.phase==Phase.LOOT && run.requested>=0 && run.sync<0 &&
                (s.contains("сундук") || s.contains("открыть")) && WardenSignals.seconds(s)>0) {
            run.area.skip(run.mc.world,run.target,run.now+20*Math.min(300,WardenSignals.seconds(s)));
            run.resetTarget();
        }
    }

    private boolean fighting() {
        if (now<pvpUntil) return true;
        var bars=((WardenBossBars)mc.inGameHud.getBossBarHud()).snowless$bars();
        for(var bar:bars.values()) {
            String name=WardenSignals.clean(bar.getName().getString());
            if (WardenSignals.pvp(name) && !WardenSignals.ended(name)) return true;
        }
        return false;
    }

    private boolean atBase(ClientPlayerEntity p) {
        return mc.world.getRegistryKey()==dimension && p.getBlockPos().getSquaredDistance(base)<=144;
    }

    private void release() {
        if (using) {
            mc.options.useKey.setPressed(false);
            using=false;
        }
        if (previousSlot>=0 && mc.player!=null) mc.player.getInventory().selectedSlot=previousSlot;
        previousSlot=-1;
    }

    private void resetTarget() {
        target=null;
        path=null;
        idle=false;
        requested=sync=-1;
        transfer=ItemStack.EMPTY;
        failures=0;
        nextScan=now;
        took=false;
        note="";
    }

    private void change(Phase next) {
        release();
        resetTarget();
        area.clear();
        phase=next;
        since=now;
        packet=false;
    }

    private void send(boolean home) {
        if (fighting() || mc.currentScreen!=null || now<readyAt) return;
        String command=home?cfg.wardenBase:cfg.wardenEvent;
        if (!WardenSignals.command(command)) { stop("Неверная команда"); return; }
        change(home?Phase.IN:Phase.OUT);
        mc.getNetworkHandler().sendChatCommand(command.substring(1));
    }

    private int remaining(ClientPlayerEntity p) {
        var e=p.getStatusEffect(StatusEffects.INVISIBILITY);
        return e==null?0:e.isInfinite()?Integer.MAX_VALUE:e.getDuration();
    }

    private int potion(ClientPlayerEntity p) {
        for(int i=0;i<36;i++) if (WardenLoot.invisible(p.getInventory().getStack(i))) return i;
        return -1;
    }

    private void update(ClientPlayerEntity p,ClientWorld w) {
        now++;
        if (path!=null) path.forward=path.jump=false;
        if (!p.isAlive() || mc.currentScreen instanceof DeathScreen) {
            if (phase!=Phase.DEAD) {
                change(Phase.DEAD);
                nextRespawn=now+25;
            }
            if (now>=nextRespawn && !p.isAlive()) {
                p.requestRespawn();
                nextRespawn=now+80;
            }
            return;
        }
        if (phase==Phase.DEAD) {
            pvpUntil=0;
            readyAt=now+25;
            center=null;
            change(Phase.RETURN);
        }
        if (mc.currentScreen!=null && !(requested>=0 && mc.currentScreen instanceof GenericContainerScreen)) {
            release();
            if (phase==Phase.DRINK) change(Phase.SUPPLY);
            return;
        }
        if (now%20==1) p.sendMessage(Text.literal("Автоварден · "+status()+" · End — стоп"),true);
        if (now<readyAt) return;
        if (phase==Phase.OUT || phase==Phase.IN) {
            boolean home=phase==Phase.IN;
            if (packet && now-since>=12 && (home ? atBase(p) : !atBase(p))) {
                retries=0;
                if (!home) {
                    count=0;
                    center=p.getBlockPos();
                    change(Phase.LOOT);
                } else {
                    center=null;
                    change(Phase.STORE);
                }
                readyAt=now+12;
            } else if (now-since>400) {
                if (home && ++retries<=2) change(Phase.RETURN);
                else stop("Телепорт не подтверждён. Проверь команды и точку базы");
            }
            return;
        }
        if (phase==Phase.RETURN) {
            if (!fighting()) send(true);
            else if (center!=null) retreat(p,w);
            return;
        }
        if (phase!=Phase.LOOT && !atBase(p)) { stop("Вне базы"); return; }
        if (phase==Phase.LOOT && (remaining(p)<=cfg.wardenReserve*20 || count>=cfg.wardenChests
                || p.getInventory().getEmptySlot()<0)) {
            if (sync>=0 && now<nextClick) return;
            if (requested>=0 && sync<0 && mc.currentScreen==null && now-requested<40) return;
            if (mc.currentScreen!=null) {
                if (sync<0) pvpUntil=Math.max(pvpUntil,now+640);
                p.closeHandledScreen();
            }
            change(Phase.RETURN);
            return;
        }
        if (requested>=0) {
            chest(p,w);
            return;
        }
        if (mc.currentScreen!=null || p.currentScreenHandler!=p.playerScreenHandler) return;
        if (phase==Phase.STORE && !loot.needsStorage(p.getInventory())) {
            loot.snapshot(p.getInventory());
            change(Phase.SUPPLY);
        }
        if (phase==Phase.DRINK) {
            if (remaining(p)>cfg.wardenReserve*20) {
                change(Phase.SUPPLY);
                readyAt=now+5;
            } else if (now-since>65) stop("Не удалось выпить зелье");
            else if (!using && now-since>=4) {
                if (!WardenLoot.invisible(p.getMainHandStack())) { stop("Пропало зелье"); return; }
                mc.interactionManager.interactItem(p,Hand.MAIN_HAND);
                using=true;
                mc.options.useKey.setPressed(true);
            }
            return;
        }
        if (phase==Phase.SUPPLY) {
            if (remaining(p)>cfg.wardenReserve*20) {
                if (p.getInventory().getEmptySlot()<0) { stop("Освободи место в инвентаре"); return; }
                send(false);
                return;
            }
            int slot=potion(p);
            if (slot>=0) {
                if (slot>=9) {
                    int free=-1;
                    for(int i=0;i<9;i++) if (p.getInventory().getStack(i).isEmpty()) { free=i;break; }
                    if (free<0) free=p.getInventory().selectedSlot;
                    mc.interactionManager.clickSlot(p.playerScreenHandler.syncId,slot,free,SlotActionType.SWAP,p);
                    readyAt=now+6;
                } else {
                    change(Phase.DRINK);
                    previousSlot=p.getInventory().selectedSlot;
                    p.getInventory().selectedSlot=slot;
                }
                return;
            }
            if (p.getInventory().getEmptySlot()<0) { stop("Нет места для зелья"); return; }
        }
        seek(p,w);
    }

    private void retreat(ClientPlayerEntity p,ClientWorld w) {
        note="· у края";
        if (!idle) {
            path=new WardenPath(p,w,WardenArea.edge(w,p,center),true);
            idle=true;
        }
        if (path!=null && path.tick()!=WardenPath.Result.MOVING) path=null;
    }

    private void seek(ClientPlayerEntity p,ClientWorld w) {
        boolean basePhase=phase!=Phase.LOOT;
        if (target==null && now>=nextScan) {
            nextScan=now+15;
            target=area.nearest(w,p,basePhase?base:center,basePhase,now);
            if (target!=null) {
                idle=false;
                note="";
                path=new WardenPath(p,w,target,false);
            } else if (basePhase) {
                stop(phase==Phase.STORE?"Нет места для разгрузки или смешанные стаки":"Нет доступного зелья в сундуках");
                return;
            }
        }
        if (target==null) {
            if (!basePhase) retreat(p,w);
            return;
        }
        var result=path.tick();
        if (result==WardenPath.Result.MOVING) return;
        if (result==WardenPath.Result.BLOCKED) {
            area.skip(w,target,now+160);
            resetTarget();
            return;
        }
        if (!path.face(target.toCenterPos())) return;
        if (!basePhase && !target.equals(area.nearest(w,p,center,false,now))) {
            resetTarget();
            return;
        }
        var hit=path.sight(p.getEyePos());
        if (hit==null) return;
        mc.interactionManager.interactBlock(p,Hand.MAIN_HAND,hit);
        p.swingHand(Hand.MAIN_HAND);
        requested=now;
        path=null;
    }

    private void chest(ClientPlayerEntity p,ClientWorld w) {
        if (!(mc.currentScreen instanceof GenericContainerScreen) ||
                !(p.currentScreenHandler instanceof GenericContainerScreenHandler h)) {
            if (sync>=0 || now-requested>40) {
                area.skip(w,target,now+120);
                resetTarget();
            }
            return;
        }
        if (sync<0) {
            sync=h.syncId;
            opened=now;
            nextClick=now+8;
            if (phase==Phase.LOOT) pvpUntil=Math.max(pvpUntil,now+640);
        }
        if (sync!=h.syncId || !h.getCursorStack().isEmpty() || now-opened>600) {
            stop("Проверь открытый контейнер");
            return;
        }
        if (now<nextClick) return;
        if (!transfer.isEmpty()) {
            ItemStack after=h.getSlot(transferIndex).getStack();
            if (ItemStack.areEqual(transfer,after)) {
                if (++failures>=3) {
                    p.closeHandledScreen();
                    area.skip(w,target,now+300);
                    resetTarget();
                    return;
                }
            } else {
                failures=0;
                took=true;
            }
            transfer=ItemStack.EMPTY;
        }
        boolean store=phase==Phase.STORE, supply=phase==Phase.SUPPLY;
        int slot=supply && potion(p)>=0?-1:loot.transferSlot(h,p.getInventory(),store,supply);
        if (slot>=0) {
            transferIndex=slot;
            transfer=h.getSlot(slot).getStack().copy();
            if (!store && !supply && loot.personal(transfer)) {
                // Avoid merging event loot into pre-existing supplies.
                int empty=h.getRows()*9;
                while (empty<h.getRows()*9+36 && h.getSlot(empty).hasStack()) empty++;
                if (empty>=h.getRows()*9+36) { p.closeHandledScreen(); change(Phase.RETURN); return; }
                mc.interactionManager.clickSlot(sync,slot,0,SlotActionType.PICKUP,p);
                if (!h.getCursorStack().isEmpty())
                    mc.interactionManager.clickSlot(sync,empty,0,SlotActionType.PICKUP,p);
            } else mc.interactionManager.clickSlot(sync,slot,0,SlotActionType.QUICK_MOVE,p);
            nextClick=now+5;
            return;
        }
        if (now-opened<14) return;
        if (phase==Phase.LOOT && took) count++;
        area.skip(w,target,now+(phase==Phase.LOOT?400:1200));
        p.closeHandledScreen();
        resetTarget();
        readyAt=now+5;
    }
}
