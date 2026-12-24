package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.*;
import net.minecraft.potion.Potions;
import net.minecraft.screen.*;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;
import java.util.*;

public final class AutoBrewer {
    public enum Point {
        TOP_S("Сила · верх 1"), END_S("Сила · верх N"), BOTTOM_S("Сила · низ 1"),
        TOP_V("Скорость · верх 1"), END_V("Скорость · верх N"), BOTTOM_V("Скорость · низ 1"),
        STOCK("Реагенты"), WATER("Запас воды"), LOCK("Рычаг паузы"), CLOCK("Лампа варки"),
        OUT("Общий выход II"), ANVIL("Наковальня"), FINAL("Склад III + III");
        public final String title;
        Point(String title) { this.title=title; }
    }
    private enum Job { LOCK, STAND, WATER, START, STOCK, BOTTLES, OUT, ANVIL, FINAL }
    private record Task(Job job, BlockPos pos, Item reagent) {}
    private static Point binding;
    private static boolean continuous;
    private static int cooldown;
    public static void sequence() {
        mark(Point.TOP_S,false);
        continuous=true;
    }
    private static AutoBrewer active;
    private static String message="Выбери точку, затем ПКМ по блоку";
    private static final MinecraftClient mc=MinecraftClient.getInstance();

    private static String key(Point p) {
        var server=mc.getCurrentServerEntry();
        var local=mc.getServer();
        String id=server!=null?server.address:local!=null?local.getSaveProperties().getLevelName():"local";
        return id+"|"+FunEvents.sidebar(mc)+"|"+mc.world.getRegistryKey().getValue()+"|"+p.name();
    }
    public static BlockPos point(Point p) {
        if (mc.world==null) return null;
        Long pos=SnowlessClient.CONFIG.brewery.get(key(p));
        return pos==null?null:BlockPos.fromLong(pos);
    }
    private static boolean correct(Point p,BlockPos pos) {
        var state=mc.world.getBlockState(pos);
        return switch(p) {
            case TOP_S, END_S, BOTTOM_S, TOP_V, END_V, BOTTOM_V -> state.isOf(Blocks.BREWING_STAND);
            case LOCK -> state.isOf(Blocks.LEVER);
            case CLOCK -> state.isOf(Blocks.REDSTONE_LAMP);
            case ANVIL -> state.isIn(net.minecraft.registry.tag.BlockTags.ANVIL);
            default -> state.isOf(Blocks.CHEST)||state.isOf(Blocks.TRAPPED_CHEST)||state.isOf(Blocks.BARREL);
        };
    }
    public static void mark(Point p,boolean clear) {
        if (active!=null || mc.world==null) return;
        binding=null;
        continuous=false;
        if (clear) {
            SnowlessClient.CONFIG.brewery.remove(key(p));
            SnowlessClient.CONFIG.save();
        } else {
            binding=p;
            mc.setScreen(null);
            tell("ПКМ · "+p.title+" · End отменит");
        }
    }
    private static void tell(String text) {
        message=text;
        if (mc.player!=null) mc.player.sendMessage(net.minecraft.text.Text.literal("Зельеварка · "+text),true);
    }
    public static void register() {
        UseBlockCallback.EVENT.register((player,world,hand,hit)->{
            if (!world.isClient() || binding==null || hand!=Hand.MAIN_HAND) return ActionResult.PASS;
            if (cooldown>0) return ActionResult.SUCCESS;
            var pos=hit.getBlockPos();
            if (!correct(binding,pos)) tell("Нужен блок · "+binding.title);
            else {
                SnowlessClient.CONFIG.brewery.put(key(binding),pos.asLong());
                SnowlessClient.CONFIG.save();
                tell(binding.title+" · "+pos.toShortString());
                int next=binding.ordinal()+1;
                binding=continuous && next<(SnowlessClient.CONFIG.brewCombine?13:10)?Point.values()[next]:null;
                cooldown=6;
                if (binding!=null) tell("ПКМ · "+binding.title);
            }
            return ActionResult.SUCCESS;
        });
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            if (cooldown>0) cooldown--;
            if (active==null && binding==null) return;
            if (client.player==null || client.world==null || client.interactionManager==null ||
                    !client.player.isAlive() || InputUtil.isKeyPressed(client.getWindow().getHandle(),GLFW.GLFW_KEY_END)) {
                stop("Остановлено");
                return;
            }
            if (binding!=null && client.currentScreen!=null) binding=null;
            if (active!=null) active.tick();
        });
    }
    public static boolean running() { return active!=null; }
    public static boolean walking() { return active!=null && active.path!=null && active.path.forward; }
    public static boolean jumping() { return walking() && active.path.jump; }
    public static String status() { return message; }
    public static void contents(int sync) {
        if (active!=null && active.opened>=0) active.loaded=sync;
    }
    public static void stop(String why) {
        binding=null;
        active=null;
        tell(why);
    }

    private final net.minecraft.client.world.ClientWorld world=mc.world;
    private final boolean combine=SnowlessClient.CONFIG.brewCombine;
    private final List<Task> stands=new ArrayList<>(), tanks=new ArrayList<>();
    private final Deque<Task> jobs=new ArrayDeque<>();
    private final EnumMap<Point,BlockPos> map=new EnumMap<>(Point.class);
    private WardenPath path;
    private int now,ready,started,opened=-1,loaded=-1,owned=-1,round,combined;
    private final int anarchy=FunEvents.sidebar(mc);
    private BrewControl control;
    private final Map<BlockPos,Integer> delivered=new HashMap<>();
    private int waterBefore=-1;
    private int batch;
    private Item needed;
    private int take;
    private int anvilSince;
    private Task task;
    private final Deque<Click> clicks=new ArrayDeque<>();
    private record Click(int slot,int button,SlotActionType type) {}
    private ItemStack expected=ItemStack.EMPTY;

    public static String start() {
        binding=null;
        if (mc.world==null || mc.player==null || AutoWarden.running()) return "Войди в мир и отключи автовардена";
        var machine=new AutoBrewer();
        String error=machine.prepare();
        if (error!=null) return error;
        active=machine;
        machine.plan();
        return "";
    }
    private String prepare() {
        if (combine) for (int i=0;i<36;i++) {
            if (potion(mc.player.getInventory().getStack(i))!=null)
                return "Убери личные зелья силы и скорости";
        }
        Set<BlockPos> unique=new HashSet<>();
        for (Point p:Point.values()) {
            if (!combine && p.ordinal()>=Point.OUT.ordinal()) break;
            BlockPos pos=point(p);
            if (pos==null || !correct(p,pos)) return "Проверь · "+p.title;
            if (!unique.add(pos) && p!=Point.END_S && p!=Point.END_V) return "Повтор блока · "+p.title;
            if (pos.getSquaredDistance(mc.player.getBlockPos())>48*48) return "Подойди к ферме";
            map.put(p,pos);
        }
        unique.clear();
        for (int wing=0;wing<2;wing++) {
            var a=map.get(wing==0?Point.TOP_S:Point.TOP_V);
            var row=map.get(wing==0?Point.END_S:Point.END_V).subtract(a);
            var down=map.get(wing==0?Point.BOTTOM_S:Point.BOTTOM_V).subtract(a);
            int columns=BrewControl.columns(row.getX(),row.getY(),row.getZ(),down.getX(),down.getY(),down.getZ());
            if (columns==0) return "Геометрия · "+(wing==0?"сила":"скорость");
            var step=new BlockPos(down.getX()/2,-1,down.getZ()/2);
            for (int i=0;i<columns;i++) {
                var top=a.add(Integer.signum(row.getX())*i,0,Integer.signum(row.getZ())*i);
                var tank=top.subtract(step);
                if (!correct(Point.WATER,tank) || map.containsValue(tank) || !unique.add(tank))
                    return "Верхний сундук · "+tank.toShortString();
                tanks.add(new Task(Job.WATER,tank,Items.POTION));
                for (int level=2;level>=0;level--) {
                    var stand=top.add(step.multiply(level));
                    if (!correct(Point.TOP_S,stand) || !unique.add(stand)) return "Стойка · "+stand.toShortString();
                    Item item=level==0?Items.NETHER_WART:level==2?Items.GLOWSTONE_DUST:
                            wing==0?Items.BLAZE_POWDER:Items.SUGAR;
                    stands.add(new Task(Job.STAND,stand,item));
                }
            }
        }
        return null;
    }
    private void enqueue(Job j,Point p) { jobs.add(new Task(j,map.get(p),null)); }
    private void plan() {
        round++;
        delivered.clear();
        batch=0;
        enqueue(Job.LOCK,Point.LOCK);
        if (combine) enqueue(Job.OUT,Point.OUT);
        jobs.addAll(stands);
        jobs.addAll(tanks);
        enqueue(Job.START,Point.LOCK);
        next();
    }
    private void next() {
        path=null;
        control=new BrewControl();
        before=waterBefore=-1;
        result=null;
        opened=loaded=owned=-1;
        task=jobs.poll();
        started=now;
        if (task==null) { ready=now+600; tell("Проход "+round+" завершён · скрещено "+combined); }
        else {
            ready=now+4;
            String label=switch(task.job) {
                case LOCK -> "Пауза";
                case START -> "Запуск";
                case STAND -> "Стойка";
                case BOTTLES, WATER -> "Вода";
                case STOCK -> "Реагенты";
                case OUT -> "Зелья II";
                case ANVIL -> "Скрещивание";
                case FINAL -> "Выгрузка";
            };
            message=label+" · "+task.pos.toShortString();
        }
    }

    private int delay() {
        var e=mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
        return e==null?8:Math.clamp(e.getLatency()/50+3,4,25);
    }
    private void tick() {
        var p=mc.player;
        if (world!=mc.world || AutoWarden.running() || !p.isAlive()) { stop("Смена мира или режима"); return; }
        now++;
        if (now%20==0 && FunEvents.sidebar(mc)!=anarchy) { stop("Смена анархии"); return; }
        if (path!=null) path.forward=path.jump=false;
        if (now<ready) return;
        if (task==null) { if (mc.currentScreen==null) plan(); return; }
        if (opened>=0) {
            var h=p.currentScreenHandler;
            if (h==p.playerScreenHandler) {
                if (owned>=0 || now-opened>100) stop("Окно закрыто или нет ответа");
                return;
            }
            boolean valid=switch(task.job) {
                case STAND -> h instanceof BrewingStandScreenHandler;
                case ANVIL -> h instanceof AnvilScreenHandler;
                default -> h instanceof GenericContainerScreenHandler;
            };
            if (!valid || (owned>=0 && h.syncId!=owned)) { stop("Другое окно"); return; }
            if (loaded!=h.syncId) {
                if (now-opened>100) stop("Нет данных контейнера");
                return;
            }
            if (owned<0) { owned=h.syncId; ready=now+delay(); return; }
            if (now-opened>1200 || !ItemStack.areEqual(expected,h.getCursorStack())) {
                stop("Проверь контейнер и курсор"); return;
            }
            if (!clicks.isEmpty()) {
                var click=clicks.removeFirst();
                mc.interactionManager.clickSlot(owned,click.slot,click.button,click.type,p);
                expected=h.getCursorStack().copy();
                ready=now+delay();
                return;
            }
            if (!expected.isEmpty()) { stop("Предмет остался на курсоре"); return; }
            service(h);
            return;
        }
        if (mc.currentScreen!=null || p.currentScreenHandler!=p.playerScreenHandler) {
            path=null; started=now; return;
        }
        if (now-started>(task.job==Job.START || task.job==Job.LOCK ? 6400 : 800)) { stop("Проверь путь или таймер · "+task.pos.toShortString()); return; }
        if (now%60==0) tell(message);
        var block=world.getBlockState(task.pos);
        boolean lever=task.job==Job.LOCK || task.job==Job.START;
        if (lever) {
            if (!block.isOf(Blocks.LEVER)) { stop("Нет рычага"); return; }
            boolean wanted=task.job==Job.LOCK;
            if (block.get(Properties.POWERED)==wanted) { next(); return; }
        } else if (!correct(switch(task.job) {
            case ANVIL -> Point.ANVIL;
            case STAND -> Point.TOP_S;
            default -> Point.STOCK;
        },task.pos)) { stop("Блок изменён · "+task.pos.toShortString()); return; }
        if (path==null) path=new WardenPath(p,world,task.pos,false);
        var result=path.tick();
        if (result==WardenPath.Result.MOVING) return;
        if (result==WardenPath.Result.BLOCKED) { stop("Нет прохода · "+task.pos.toShortString()); return; }
        var hit=path.sight(p.getEyePos());
        if (hit==null || !path.face(hit.getPos()) || p.isSneaking() || p.isUsingItem()) return;
        if (lever) {
            var clock=world.getBlockState(map.get(Point.CLOCK));
            if (!clock.isOf(Blocks.REDSTONE_LAMP)) { stop("Нет лампы таймера"); return; }
            switch(control.lever(block.get(Properties.POWERED),task.job==Job.LOCK,clock.get(Properties.LIT))) {
                case DONE -> { next(); return; }
                case FAILED -> { stop("Рычаг не переключился"); return; }
                case WAIT -> { message="Жду начала варки"; return; }
                case TOGGLE -> { }
            }
        } else {
            opened=now;
            anvilSince=0;
        }
        mc.interactionManager.interactBlock(p,Hand.MAIN_HAND,hit);
        path=null;
        ready=now+delay()+3;
    }

    private void close() {
        mc.player.closeHandledScreen();
        next();
    }
    private void waitFor(String reason) {
        tell(reason+" · повтор через 15 с");
        jobs.addFirst(task);
        close();
        ready=now+300;
    }
    private void shift(int slot) { clicks.add(new Click(slot,0,SlotActionType.QUICK_MOVE)); }
    private void move(ScreenHandler h,int src,int dest,int count) {
        int n=h.getSlot(src).getStack().getCount();
        clicks.add(new Click(src,0,SlotActionType.PICKUP));
        if (n<=count) clicks.add(new Click(dest,0,SlotActionType.PICKUP));
        else {
            for (int i=0;i<count;i++) clicks.add(new Click(dest,1,SlotActionType.PICKUP));
            clicks.add(new Click(src,0,SlotActionType.PICKUP));
        }
    }
    private static boolean matches(ItemStack s,Item item) {
        if (!s.isOf(item)) return false;
        if (item!=Items.POTION) return !s.contains(DataComponentTypes.CUSTOM_NAME);
        var potion=s.get(DataComponentTypes.POTION_CONTENTS);
        return potion!=null && potion.matches(Potions.WATER);
    }
    private static int find(ScreenHandler h,int start,int end,Item item) {
        for(int i=start;i<end;i++) if (matches(h.getSlot(i).getStack(),item)) return i;
        return -1;
    }
    private static int count(ScreenHandler h,int start,int end,Item item) {
        int n=0;
        for(int i=start;i<end;i++) {
            var s=h.getSlot(i).getStack();
            if (matches(s,item)) n+=s.getCount();
        }
        return n;
    }
    private void fetch(Item item,int amount) {
        needed=item;
        take=amount;
        jobs.addFirst(task);
        boolean water=item==Items.POTION;
        jobs.addFirst(new Task(water?Job.BOTTLES:Job.STOCK,map.get(water?Point.WATER:Point.STOCK),item));
        close();
    }
    private boolean fill(BrewingStandScreenHandler h,int slot,Item item,int goal) {
        var current=h.getSlot(slot).getStack();
        if (!current.isEmpty() && !matches(current,item)) { stop("Лишний предмет · "+task.pos.toShortString()); return false; }
        if (current.getCount()>=goal) return true;
        int from=find(h,5,h.slots.size(),item);
        if (from<0) { fetch(item,64); return false; }
        move(h,from,slot,goal-current.getCount());
        return false;
    }
    private void service(ScreenHandler h) {
        int end=h.slots.size(), split=end-36;
        switch(task.job) {
            case STOCK, BOTTLES -> {
                int have=count(h,split,end,needed);
                int src=find(h,0,split,needed);
                if (have>=take || (have>0 && (src<0 || mc.player.getInventory().getEmptySlot()<0))) { close(); return; }
                if (src<0) { waitFor("Нет ресурса · "+needed.getName().getString()); return; }
                if (mc.player.getInventory().getEmptySlot()<0) { waitFor("Освободи инвентарь"); return; }
                shift(src);
            }
            case STAND -> {
                var stand=(BrewingStandScreenHandler)h;
                if (stand.getFuel()<2 && !fill(stand,4,Items.BLAZE_POWDER,1)) return;
                if (fill(stand,3,task.reagent,Math.clamp(SnowlessClient.CONFIG.brewWater/3+1,2,10))) close();
            }
            case WATER -> {
                int goal=Math.clamp(SnowlessClient.CONFIG.brewWater,3,27);
                int have=count(h,0,split,Items.POTION);
                int carried=count(h,split,end,Items.POTION);
                int supplied=delivered.computeIfAbsent(task.pos,k->have);
                if (waterBefore>=0) {
                    if (carried>=waterBefore) { stop("Вода не переместилась"); return; }
                    supplied+=waterBefore-carried;
                    delivered.put(task.pos,supplied);
                    waterBefore=-1;
                }
                int deficit=BrewControl.deficit(goal,have,supplied);
                if (deficit==0) { close(); return; }
                int dest=-1;
                for (int i=0;i<split;i++) {
                    var s=h.getSlot(i).getStack();
                    if (s.isEmpty()) { dest=i; break; }
                    if (!matches(s,Items.POTION)) { stop("Проверь верхний сундук"); return; }
                }
                if (dest<0) { close(); return; }
                int src=find(h,split,end,Items.POTION);
                if (src<0) {
                    int pending=deficit;
                    for (Task job:jobs) if (job.job==Job.WATER) pending+=goal;
                    fetch(Items.POTION,Math.min(27,pending));
                    return;
                }
                waterBefore=carried;
                move(h,src,dest,deficit);
            }
            case OUT, ANVIL, FINAL -> combine(h,split,end);
            default -> stop("Проверь привязки");
        }
    }

    // The anvil is server-defined. Only accept exactly the effects requested.
    private enum Potion { S2,V2,S3,V3,BOTH }
    private static Potion potion(ItemStack s) {
        if (!s.isOf(Items.POTION)) return null;
        var data=s.get(DataComponentTypes.POTION_CONTENTS);
        if (data==null) return null;
        int strength=0,speed=0;
        for(var effect:data.getEffects()) {
            if (effect.getEffectType().equals(StatusEffects.STRENGTH)) strength=effect.getAmplifier()+1;
            else if (effect.getEffectType().equals(StatusEffects.SPEED)) speed=effect.getAmplifier()+1;
            else return null;
        }
        if (strength==3 && speed==3) return Potion.BOTH;
        if (speed==0) return strength==2?Potion.S2:strength==3?Potion.S3:null;
        if (strength==0) return speed==2?Potion.V2:speed==3?Potion.V3:null;
        return null;
    }
    private static int find(ScreenHandler h,int start,int end,Potion kind) {
        for(int i=start;i<end;i++) if (potion(h.getSlot(i).getStack())==kind) return i;
        return -1;
    }
    private static int count(ScreenHandler h,int start,int end,Potion kind) {
        int n=0;
        for (int i=start;i<end;i++) if (potion(h.getSlot(i).getStack())==kind) n+=h.getSlot(i).getStack().getCount();
        return n;
    }
    private Potion result;
    private int before=-1;
    private void combine(ScreenHandler h,int split,int end) {
        if (task.job==Job.FINAL) {
            int i=find(h,split,end,Potion.BOTH);
            int remaining=count(h,split,end,Potion.BOTH);
            if (before>remaining) { combined+=before-remaining; batch+=before-remaining; before=-1; }
            if (i<0) {
                if (batch>0 && batch<Math.max(1,tanks.size()*3/4))
                    jobs.addFirst(new Task(Job.OUT,map.get(Point.OUT),null));
                close(); return;
            }
            if (before>=0) { waitFor("Склад заполнен"); return; }
            before=count(h,split,end,Potion.BOTH);
            shift(i);
            return;
        }
        if (task.job==Job.OUT) {
            if (find(h,split,end,Potion.BOTH)>=0) {
                jobs.addFirst(new Task(Job.FINAL,map.get(Point.FINAL),null));
                close(); return;
            }
            for (Potion kind:List.of(Potion.S2,Potion.V2)) {
                Potion upgraded=kind==Potion.S2?Potion.S3:Potion.V3;
                int missing=2-count(h,split,end,kind)-2*count(h,split,end,upgraded);
                if (missing<=0) continue;
                int source=find(h,0,split,kind);
                if (source<0) { close(); return; }
                int dest=-1;
                for (int i=split;i<end;i++) if (!h.getSlot(i).hasStack()) { dest=i; break; }
                if (dest<0) { waitFor("Нужно место под зелья"); return; }
                move(h,source,dest,missing);
                return;
            }
            jobs.addFirst(new Task(Job.ANVIL,map.get(Point.ANVIL),null));
            close(); return;
        }
        var anvil=(AnvilScreenHandler)h;
        if (before>=0) {
            if (count(h,split,end,result)<=before || h.getSlot(0).hasStack() || h.getSlot(1).hasStack()) {
                if (now-anvilSince>80) stop("Наковальня не подтвердила обмен");
                return;
            }
            before=-1;
            result=null;
            anvilSince=0;
        }
        if (result==null) {
            if (find(h,split,end,Potion.BOTH)>=0) {
                jobs.addFirst(new Task(Job.FINAL,map.get(Point.FINAL),null));
                close(); return;
            }
            result=find(h,split,end,Potion.S3)<0?Potion.S3:find(h,split,end,Potion.V3)<0?Potion.V3:Potion.BOTH;
        }
        for (int i=0;i<2;i++) {
            Potion want=result==Potion.S3?Potion.S2:result==Potion.V3?Potion.V2:i==0?Potion.S3:Potion.V3;
            var input=h.getSlot(i).getStack();
            if (input.isEmpty()) {
                int src=find(h,split,end,want);
                if (src<0) { stop("Не хватает пары зелий"); return; }
                move(h,src,i,1);
                anvilSince=now;
                return;
            }
            if (potion(input)!=want || input.getCount()!=1) { stop("Проверь вход наковальни"); return; }
        }
        var output=h.getSlot(2);
        int cost=anvil.getLevelCost();
        if (potion(output.getStack())!=result || output.getStack().getCount()!=1 || cost<=0 ||
                cost>mc.player.experienceLevel || !output.canTakeItems(mc.player)) {
            if (now-anvilSince>80) stop("Проверь рецепт и опыт на наковальне");
            return;
        }
        before=count(h,split,end,result);
        anvilSince=now;
        shift(2);
    }
}
