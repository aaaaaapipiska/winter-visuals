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
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.MathHelper;
import java.util.ArrayList;
import java.util.List;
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
    private ClientWorld currentWorld;
    private String note="";
    private boolean speed, skipSpeed, manual;
    private int missing, reserved=-1, lastDrink=-100, supplyAttempts, lastSync=-1, lastUpdate=-100;
    private int trips, deaths, totalLooted, lastEscape, pathAttempts, lastProgress;
    private int lastHandSwap=-100, repeatedSwap, goalSince;
    private final List<Dot> dots=new ArrayList<>();
    private String[] rows={};
    public record Dot(int x,int y,int color) {}

    public static boolean sprinting() { return walking() && run.path.sprint; }
    public static boolean clearVision() {
        return (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.antiDarkness)
                || (running() && !run.manual && run.cfg.wardenClear);
    }
    public static List<Vec3d> route() {
        return run!=null && run.cfg.wardenRoute && run.path!=null && run.mc.currentScreen==null
                ? run.path.line() : List.of();
    }
    public static List<Dot> dots() { return run==null?List.of():run.dots; }
    public static String[] rows() { return run==null?new String[0]:run.rows; }

    public static void inventory(int id) {
        if (run!=null && run.requested>=0 && run.mc.player!=null
                && run.mc.player.currentScreenHandler instanceof GenericContainerScreenHandler h && h.syncId==id) {
            run.lastSync=id;
            run.lastUpdate=run.now;
        }
    }

    public static void death() {
        if (run==null || run.phase==Phase.DEAD) return;
        if (run.manual) { stop("Смерть · проверь инвентарь"); return; }
        run.change(Phase.DEAD);
        run.deaths++;
        run.retries=0;
        run.reserved=-1;
        run.nextRespawn=run.now+25;
    }

    private int latencyTicks() {
        var entry=mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
        return Math.clamp(entry==null?10:entry.getLatency()/50+4,5,30);
    }

    private static String clock(int ticks) {
        int seconds=Math.max(0,ticks/20);
        return (seconds/60)+":"+(seconds%60<10?"0":"")+seconds%60;
    }

    private void updateHud(ClientPlayerEntity p) {
        dots.clear();
        boolean event=center!=null && (phase==Phase.LOOT || phase==Phase.RETURN);
        if (event) area.radar(dots,p.getBlockPos(),target,now);
        int room=0;
        for(int i=0;i<36;i++) if (i!=reserved && p.getInventory().getStack(i).isEmpty()) room++;
        var info=new ArrayList<String>();
        info.add(phase.label+(target==null?"":" · "+(int)Math.sqrt(target.getSquaredDistance(p.getBlockPos()))+" м"));
        info.add("Сундуки  "+count+"/"+cfg.wardenChests+"   Слоты  "+room);
        if (event) info.add("Готово  "+area.ready()+"/"+area.total()+"   КД  "+clock(area.next(now)*20));
        info.add("Инвиз  "+clock(remaining(p))+(cfg.wardenSpeed?"   Скор. "+clock(speedTicks(p)):""));
        if (pvpUntil>now) info.add("PvP  "+clock(pvpUntil-now));
        info.add("Рейсы "+trips+"   Лут "+totalLooted+"   Смерти "+deaths);
        if (!note.isBlank()) info.add(note);
        rows=info.toArray(String[]::new);
    }

    private AutoWarden(MinecraftClient client) {
        mc=client;
        base=client.player.getBlockPos();
        dimension=client.world.getRegistryKey();
        connection=client.getNetworkHandler().getConnection();
        loot.snapshot(client.player.getInventory());
    }

    public static boolean running() { return run!=null; }
    public static boolean walking() { return run!=null && run.path!=null && run.path.forward; }
    public static boolean jumping() { return walking() && run.path.jump; }
    public static String status() {
        return run==null ? last : run.manual ? "Подсказки · End — стоп" : run.phase.label+" · "+run.count+"/"+run.cfg.wardenChests+" "+run.note;
    }

    public static boolean manual() { return run!=null && run.manual; }

    public static String start(MinecraftClient mc,boolean manual) {
        if (AutoBrewer.running()) return "Сначала останови зельеварку";
        if (running()) return "Уже запущено";
        if (mc.player==null || mc.world==null || mc.getNetworkHandler()==null || !mc.player.isAlive()) return "Войди на сервер";
        AutoWarden bot=new AutoWarden(mc);
        var c=bot.cfg;
        if (manual) {
            if (!c.widgetWarden.enabled) return "Включи HUD Автовардена";
            bot.manual=true;
            run=bot;
            return "";
        }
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
        if (mc.getNetworkHandler()==null || mc.world==null || mc.player==null || mc.interactionManager==null) {
            run.release();
            run.resetTarget();
            if (run.phase==Phase.DRINK) run.change(Phase.SUPPLY);
            if (++run.missing>300 || mc.currentScreen instanceof net.minecraft.client.gui.screen.DisconnectedScreen)
                stop("Нет соединения");
            return;
        }
        if (mc.getNetworkHandler().getConnection()!=run.connection) { stop("Смена подключения"); return; }
        run.missing=0;
        if (InputUtil.isKeyPressed(mc.getWindow().getHandle(),GLFW.GLFW_KEY_END)) {
            stop("Остановлено");
            return;
        }
        AutoWarden bot=run;
        if (bot.manual) {
            if (!mc.player.isAlive()) { death(); return; }
            if (++bot.now%5==1) bot.guide(mc.player);
            return;
        }
        if (bot.using && !mc.player.isUsingItem()) {
            mc.options.useKey.setPressed(false);
            bot.lastDrink=bot.now;
        }
        bot.update(mc.player,mc.world);
        if (run==bot && bot.now%5==1 && bot.cfg.widgetWarden.enabled) bot.updateHud(mc.player);
    }

    // Passive HUD only. No path, chest search, input, inventory clicks or commands.
    private void guide(ClientPlayerEntity p) {
        readCombatBar();
        int room=0;
        for (int i=0;i<36;i++) if (p.getInventory().getStack(i).isEmpty()) room++;
        int invisible=remaining(p);
        int hp=(int)Math.ceil(p.getHealth());
        rows=new String[]{
                WardenSignals.advice(hp,room,invisible,cfg.wardenReserve,now<pvpUntil),
                "HP  "+hp+"   Свободно  "+room,
                "Инвиз  "+(invisible==Integer.MAX_VALUE?"∞":clock(invisible))+"   Запас  "+cfg.wardenReserve+" с",
                "Скорость  "+clock(speedTicks(p)),
                now<pvpUntil ? "PvP ≈ "+clock(pvpUntil-now+19) : "Нет сигнала PvP",
                "Управление вручную"};
    }

    public static void message(String text) {
        if (run==null) return;
        String s=WardenSignals.clean(text);
        if (WardenSignals.pvp(s)) {
            int sec=WardenSignals.seconds(s);
            run.pvpUntil=WardenSignals.ended(s) ? run.now :
                    WardenSignals.combatDeadline(run.now,run.pvpUntil,sec);
        }
        if (run.mc.world!=null && run.phase==Phase.LOOT && run.requested>=0 && run.sync<0 &&
                (s.contains("сундук") || s.contains("открыть")) && WardenSignals.seconds(s)>0) {
            run.area.skip(run.mc.world,run.target,run.now+20*Math.min(300,WardenSignals.seconds(s)));
            run.resetTarget();
        }
    }

    private void readCombatBar() {
        var bars=((WardenBossBars)mc.inGameHud.getBossBarHud()).snowless$bars();
        for(var bar:bars.values()) {
            String name=WardenSignals.clean(bar.getName().getString());
            if (!WardenSignals.pvp(name) || WardenSignals.ended(name)) continue;
            int seconds=WardenSignals.seconds(name);
            // A temporarily hidden boss bar must never shorten the last known deadline.
            pvpUntil=WardenSignals.combatDeadline(now,pvpUntil,seconds);
        }
    }

    private boolean fighting() {
        readCombatBar();
        return now<pvpUntil;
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
        requested=sync=lastSync=-1;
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
        pathAttempts=0;
        if (next==Phase.LOOT) {
            area.enter(center);
            lastProgress=now;
        }
        if (next==Phase.STORE) {
            trips++;
            skipSpeed=false;
            supplyAttempts=0;
        }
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

    private int speedTicks(ClientPlayerEntity p) {
        var e=p.getStatusEffect(StatusEffects.SPEED);
        return e==null?0:e.isInfinite()?Integer.MAX_VALUE:e.getDuration();
    }

    private boolean buffReady(ClientPlayerEntity p) {
        return speed ? speedTicks(p)>300 : remaining(p)>cfg.wardenReserve*20;
    }

    private int potion(ClientPlayerEntity p) {
        for(int i=0;i<36;i++) if (WardenLoot.potion(p.getInventory().getStack(i),speed)) return i;
        return -1;
    }

    // Container player slots are ordered as backpack 9..35 followed by hotbar 0..8.
    private int free(ClientPlayerEntity p) {
        for(int n=9;n<45;n++) {
            int i=n%36;
            if (i!=reserved && p.getInventory().getStack(i).isEmpty()) return i;
        }
        return -1;
    }

    private boolean emptyHand(ClientPlayerEntity p) {
        if (reserved<0) reserved=p.getInventory().selectedSlot;
        p.getInventory().selectedSlot=reserved;
        if (p.getMainHandStack().isEmpty()) { repeatedSwap=0; return true; }
        if (now-lastHandSwap<latencyTicks()) return false;
        int slot=free(p);
        if (slot<0 || ++repeatedSwap>3) { stop("Освободи слот для пустой руки"); return false; }
        lastHandSwap=now;
        mc.interactionManager.clickSlot(p.playerScreenHandler.syncId,slot<9?36+slot:slot,reserved,SlotActionType.SWAP,p);
        readyAt=now+latencyTicks();
        return false;
    }

    private void update(ClientPlayerEntity p,ClientWorld w) {
        now++;
        if (w!=currentWorld) {
            currentWorld=w;
            resetTarget();
            readyAt=Math.max(now+10,readyAt);
        }
        if (path!=null) path.forward=path.jump=false;
        if (!p.isAlive()) {
            death();
            if (now>=nextRespawn) {
                p.requestRespawn();
                nextRespawn=now+80;
            }
            return;
        }
        if (phase==Phase.DEAD) {
            if (now<since+10) return;
            if (mc.currentScreen instanceof DeathScreen) mc.setScreen(null);
            pvpUntil=0;
            readyAt=now+25;
            center=null;
            change(Phase.RETURN);
        }
        if (mc.currentScreen instanceof GenericContainerScreen && requested<0
                && (phase==Phase.DRINK || (phase==Phase.SUPPLY && now-lastDrink<20+latencyTicks()))) {
            release();
            p.closeHandledScreen();
            readyAt=now+latencyTicks();
            change(Phase.SUPPLY);
            return;
        }
        if (mc.currentScreen!=null && !(requested>=0 && mc.currentScreen instanceof GenericContainerScreen)) {
            release();
            if (phase==Phase.DRINK) change(Phase.SUPPLY);
            return;
        }
        if (now%5==0) readCombatBar();
        if (phase==Phase.LOOT && requested<0) area.observe(w,p,now);
        if (now<readyAt) return;
        if (phase==Phase.LOOT && atBase(p)) {
            center=null;
            change(Phase.STORE);
            readyAt=now+latencyTicks();
            return;
        }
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
            if (p.currentScreenHandler!=p.playerScreenHandler) return;
            if (atBase(p)) {
                center=null;
                change(Phase.STORE);
                readyAt=now+latencyTicks();
            } else if (!fighting()) send(true);
            else if (center!=null) retreat(p,w);
            return;
        }
        if (phase!=Phase.LOOT && !atBase(p)) { stop("Вне базы"); return; }
        if (phase==Phase.LOOT && (remaining(p)<=cfg.wardenReserve*20 || count>=cfg.wardenChests
                || free(p)<0 || p.getHealth()<=4 || now-lastProgress>2400)) {
            if (p.currentScreenHandler instanceof GenericContainerScreenHandler h
                    && ((sync>=0 && h.syncId!=sync) || !h.getCursorStack().isEmpty())) {
                stop("Проверь открытый контейнер");
                return;
            }
            if (sync>=0 && now<nextClick) return;
            if (sync>=0 && !transfer.isEmpty() && p.currentScreenHandler.syncId==sync
                    && !ItemStack.areEqual(transfer,p.currentScreenHandler.getSlot(transferIndex).getStack())) took=true;
            if (took) { count++; totalLooted++; }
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
        if (!p.currentScreenHandler.getCursorStack().isEmpty()) { stop("Убери предмет с курсора"); return; }
        if (phase!=Phase.DRINK && !emptyHand(p)) return;
        if (phase==Phase.STORE && !loot.needsStorage(p.getInventory())) {
            loot.snapshot(p.getInventory());
            change(Phase.SUPPLY);
        }
        if (phase==Phase.DRINK) {
            if (buffReady(p)) {
                lastDrink=now;
                supplyAttempts=0;
                change(Phase.SUPPLY);
                readyAt=now+latencyTicks();
            } else if (now-since>70+latencyTicks()) {
                if (speed) { skipSpeed=true; change(Phase.SUPPLY); }
                else stop("Не удалось выпить невидимость");
            } else if (!using) {
                // Look away from the chest before holding use. Never repeat the click.
                p.setPitch(Math.max(-78,p.getPitch()-12));
                if (now-since<5 || p.getPitch()>-60) return;
                if (!WardenLoot.potion(p.getMainHandStack(),speed)) { stop("Пропало зелье"); return; }
                mc.interactionManager.interactItem(p,Hand.MAIN_HAND);
                if (p.isUsingItem()) {
                    using=true;
                    mc.options.useKey.setPressed(true);
                } else stop("Сервер не разрешил пить");
            }
            return;
        }
        if (phase==Phase.SUPPLY) {
            boolean wantSpeed=remaining(p)>cfg.wardenReserve*20 && cfg.wardenSpeed && !skipSpeed;
            if (speed!=wantSpeed) { speed=wantSpeed; resetTarget(); area.clear(); since=now; }
            if (buffReady(p)) {
                if (p.getHealth()<=4) { note="Восстанови здоровье"; return; }
                if (free(p)<0) { stop("Освободи место в инвентаре"); return; }
                p.setPitch(p.getPitch()+MathHelper.clamp(6f-p.getPitch(),-12f,12f));
                if (Math.abs(p.getPitch()-6f)<2) send(false);
                return;
            }
            note=speed?"Стремительность":"Невидимость";
            int slot=potion(p);
            if (slot>=0) {
                if (slot>=9) {
                    if (++supplyAttempts>3) { stop("Не удалось перенести зелье"); return; }
                    int hot=(reserved+1)%9;
                    for(int i=0;i<9;i++) if (i!=reserved && p.getInventory().getStack(i).isEmpty()) { hot=i; break; }
                    mc.interactionManager.clickSlot(p.playerScreenHandler.syncId,slot,hot,SlotActionType.SWAP,p);
                    readyAt=now+latencyTicks();
                } else {
                    change(Phase.DRINK);
                    previousSlot=reserved;
                    p.getInventory().selectedSlot=slot;
                }
                return;
            }
            if (free(p)<0) { stop("Нет места для зелья"); return; }
        }
        seek(p,w);
    }

    private void retreat(ClientPlayerEntity p,ClientWorld w) {
        note=phase==Phase.RETURN?"Жду окончания PvP":"Жду сундук";
        if (!idle || (path==null && now-lastEscape>100 && p.getBlockPos().getSquaredDistance(center)<225)) {
            path=new WardenPath(p,w,WardenArea.edge(w,p,center),true);
            lastEscape=now;
            idle=true;
        }
        if (path!=null && path.tick()!=WardenPath.Result.MOVING) path=null;
    }

    private void seek(ClientPlayerEntity p,ClientWorld w) {
        boolean home=phase!=Phase.LOOT;
        if (!home && target!=null && area.delayed(target,now,p.getBlockPos())) resetTarget();
        if (target!=null && path==null) resetTarget();
        if (now>=nextScan && !(home && target!=null)) {
            nextScan=now+(home?12:5);
            BlockPos candidate=area.nearest(w,p,home?base:center,home,now);
            boolean closer=!home && target!=null && candidate!=null && !candidate.equals(target)
                    && now-goalSince>15 && area.available(candidate,p.getBlockPos(),now)
                    && candidate.getSquaredDistance(p.getBlockPos())+25<target.getSquaredDistance(p.getBlockPos())*.6;
            if (candidate!=null && (target==null || closer)) {
                target=candidate;
                idle=false;
                note="";
                pathAttempts=0;
                goalSince=now;
                path=new WardenPath(p,w,target,false);
            } else if (target==null && home) {
                if (now-since<40) return;
                if (phase==Phase.SUPPLY && speed) {
                    skipSpeed=true;
                    note="Без скорости";
                    return;
                }
                stop(phase==Phase.STORE?"Нет места для разгрузки или смешанные стаки":"Нет доступного зелья в сундуках");
                return;
            }
        }
        if (target==null) {
            if (!home && now-since>20) retreat(p,w);
            return;
        }
        var result=path.tick();
        if (result==WardenPath.Result.MOVING && now-goalSince<600) return;
        if (result==WardenPath.Result.BLOCKED || now-goalSince>=600) {
            if (++pathAttempts<=1) {
                path=new WardenPath(p,w,target,false);
                goalSince=now;
                note="Перестраиваю путь";
                return;
            }
            area.skip(w,target,now+100);
            resetTarget();
            return;
        }
        if (!path.face(target.toCenterPos())) return;
        if (!home && !area.available(target,p.getBlockPos(),now)) {
            note="Жду таймер";
            return;
        }
        var hit=path.sight(p.getEyePos());
        if (hit==null) return;
        mc.interactionManager.interactBlock(p,Hand.MAIN_HAND,hit);
        p.swingHand(Hand.MAIN_HAND);
        requested=now;
        path=null;
        note="Открываю сундук";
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
            nextClick=now+latencyTicks();
            if (phase==Phase.LOOT) pvpUntil=Math.max(pvpUntil,now+640);
        }
        if (sync!=h.syncId || !h.getCursorStack().isEmpty() || now-opened>600) {
            stop("Проверь открытый контейнер");
            return;
        }
        if (now<nextClick) return;
        if (lastSync!=sync || lastUpdate<requested) {
            if (now-opened<60) return;
            p.closeHandledScreen();
            area.skip(w,target,now+120);
            resetTarget();
            return;
        }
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
        int slot=supply && potion(p)>=0?-1:loot.transferSlot(h,p.getInventory(),store,supply,speed);
        if (slot>=0) {
            transferIndex=slot;
            transfer=h.getSlot(slot).getStack().copy();
            if (!store) {
                int empty=free(p);
                if (empty<0) {
                    p.closeHandledScreen();
                    if (supply) stop("Нет места для зелья");
                    else change(Phase.RETURN);
                    return;
                }
                int destination=WardenSignals.containerSlot(h.getRows(),empty);
                if (h.getSlot(destination).hasStack() || !h.getSlot(destination).canInsert(transfer)) {
                    stop("Проверь слоты инвентаря");
                    return;
                }
                mc.interactionManager.clickSlot(sync,slot,0,SlotActionType.PICKUP,p);
                if (!h.getCursorStack().isEmpty()) {
                    int button=supply && transfer.getCount()>1 ? 1:0;
                    mc.interactionManager.clickSlot(sync,destination,button,SlotActionType.PICKUP,p);
                    if (!h.getCursorStack().isEmpty())
                        mc.interactionManager.clickSlot(sync,slot,0,SlotActionType.PICKUP,p);
                }
            } else mc.interactionManager.clickSlot(sync,slot,0,SlotActionType.QUICK_MOVE,p);
            nextClick=now+latencyTicks();
            return;
        }
        if (now-opened<14) return;
        if (phase==Phase.LOOT && took) {
            count++;
            totalLooted++;
            lastProgress=now;
        }
        area.skip(w,target,now+(phase==Phase.LOOT?400:1200));
        p.closeHandledScreen();
        resetTarget();
        readyAt=now+latencyTicks();
    }
}
