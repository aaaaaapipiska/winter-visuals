package com.snowless.visual.util;

import com.snowless.visual.mixin.WardenDisplayText;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.*;

final class WardenArea {
    private static final int RADIUS=96;
    private static final class Chest {
        int until, lastTimer=-1000, seen, first;
        Chest(int tick) { first=seen=tick; }
    }
    private final Map<BlockPos,Chest> map=new LinkedHashMap<>();
    private final Map<BlockPos,Integer> blocked=new HashMap<>();
    private final List<BlockPos> base=new ArrayList<>();
    private final List<BlockPos> loaded=new ArrayList<>();
    private final Deque<BlockPos> trail=new ArrayDeque<>();
    private int cursor, lastScan=-100, ready, soon;
    private BlockPos previous;

    void clear() { blocked.clear(); base.clear(); lastScan=-100; }
    void enter(BlockPos start) {
        if (previous!=null && previous.getSquaredDistance(start)>192*192) map.clear();
        previous=start;
        trail.clear();
        loaded.clear();
        cursor=0;
        ready=soon=0;
        // Keep geometry between trips, but wait for fresh nearby observations.
        for (Chest c:map.values()) { c.seen=-1000; c.lastTimer=-1000; }
    }

    void skip(ClientWorld w,BlockPos pos,int until) {
        if (pos==null) return;
        blocked.merge(pos,until,Math::max);
        var state=w.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE)!=ChestType.SINGLE)
            blocked.merge(pos.offset(ChestBlock.getFacing(state)),until,Math::max);
    }

    private void scan(ClientWorld w,BlockPos origin,int dx,int dz,int now,boolean home) {
        int x=(origin.getX()>>4)+dx,z=(origin.getZ()>>4)+dz;
        if (!w.getChunkManager().isChunkLoaded(x,z)) return;
        for(var e:w.getChunk(x,z).getBlockEntities().values()) {
            if (!(e instanceof ChestBlockEntity)) continue;
            BlockPos pos=e.getPos();
            if (home) {
                if (pos.getSquaredDistance(origin)<=100) base.add(pos);
            } else if (pos.getSquaredDistance(origin)<=RADIUS*RADIUS && Math.abs(pos.getY()-origin.getY())<=22) {
                Chest c=map.computeIfAbsent(pos,k->new Chest(now));
                if (now-c.seen>40) { c.first=now; c.lastTimer=-1000; c.until=0; }
                c.seen=now;
            }
        }
    }

    void observe(ClientWorld w, ClientPlayerEntity p,int now) {
        BlockPos here=p.getBlockPos();
        if (trail.isEmpty() || here.getSquaredDistance(trail.peekLast())>=4) {
            trail.addLast(here);
            if (trail.size()>128) trail.removeFirst();
        }
        // Spread the outer 13x13 chunk scan over 28 ticks. Never request missing chunks.
        for (int i=0;i<6;i++) {
            int dx=cursor%13-6,dz=cursor/13-6;
            cursor=(cursor+1)%169;
            if (Math.abs(dx)>1 || Math.abs(dz)>1) scan(w,here,dx,dz,now,false);
        }
        if (now-lastScan<5) return;
        lastScan=now;
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) scan(w,here,x,z,now,false);
        blocked.values().removeIf(t->t<=now);
        while (map.size()>512) map.remove(map.keySet().iterator().next());
        loaded.clear();
        for (var entry:map.entrySet()) {
            BlockPos pos=entry.getKey();
            if (now-entry.getValue().seen<=35 && pos.getSquaredDistance(here)<=RADIUS*RADIUS
                    && w.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)
                    && w.getBlockEntity(pos) instanceof ChestBlockEntity) loaded.add(pos);
        }
        if (!loaded.isEmpty()) for(var e:w.getOtherEntities(p,p.getBoundingBox().expand(100),
                entity -> entity instanceof DisplayEntity.TextDisplayEntity || entity.hasCustomName())) {
            if (p.squaredDistanceTo(e)>100*100) continue;
            String name;
            if (e instanceof DisplayEntity.TextDisplayEntity display)
                name=((WardenDisplayText)(Object)display).snowless$text().getString();
            else if (e.hasCustomName()) name=e.getName().getString();
            else continue;
            if (name.isEmpty()) continue;
            int seconds=WardenSignals.seconds(WardenSignals.clean(name));
            if (seconds<0 || seconds>3600) continue;
            // Direct coordinate lookup, independent of the number of remembered chests.
            BlockPos above=e.getBlockPos();
            for(int dy=0;dy<=4;dy++) {
                Chest c=map.get(above.down(dy));
                if (c==null) continue;
                c.lastTimer=now;
                c.until=now+20*seconds;
                break;
            }
        }
        ready=soon=0;
        for(BlockPos pos:loaded) {
            Chest c=map.get(pos);
            if (blocked.containsKey(pos)) continue;
            if (available(pos,here,now)) ready++;
            else if (c.until>now && (soon==0 || c.until<soon)) soon=c.until;
        }
    }

    boolean available(BlockPos pos,BlockPos here,int now) {
        Chest c=map.get(pos);
        if (c==null || now-c.seen>35 || blocked.containsKey(pos)) return false;
        // A missing distant hologram is not confirmation. Let nearby entities load.
        return WardenSignals.ready(now-c.first,now-c.lastTimer,c.until-now,c.lastTimer>=0,
                here.getSquaredDistance(pos)<=12*12);
    }

    BlockPos nearest(ClientWorld w,ClientPlayerEntity p,BlockPos origin,boolean home,int now) {
        if (home) {
            base.clear();
            blocked.values().removeIf(t->t<=now);
            for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) scan(w,origin,x,z,now,true);
            return base.stream().filter(t->!blocked.containsKey(t))
                    .min(Comparator.comparingDouble(t->p.squaredDistanceTo(t.toCenterPos()))).orElse(null);
        }
        BlockPos best=null;
        double score=Double.MAX_VALUE;
        boolean bestReady=false;
        for (BlockPos pos:loaded) {
            if (blocked.containsKey(pos)) continue;
            Chest c=map.get(pos);
            double distance=Math.sqrt(pos.getSquaredDistance(p.getBlockPos()));
            double travel=distance*4.5;
            boolean known=available(pos,p.getBlockPos(),now);
            int wait=known?0:c.until-now;
            if (wait>travel+20) continue;
            // Prefer a confirmed target to an unverified distant chest.
            double cost=Math.max(travel,wait)+(known?0:wait>0?4:45)+Math.abs(pos.getY()-p.getY())*4;
            if ((known && !bestReady) || (known==bestReady && cost<score)) {
                score=cost; best=pos; bestReady=known;
            }
        }
        return best;
    }

    boolean delayed(BlockPos pos,int now,BlockPos here) {
        Chest c=map.get(pos);
        return c==null || blocked.containsKey(pos) || now-c.seen>35 ||
                (!available(pos,here,now) && c.until-now>Math.sqrt(pos.getSquaredDistance(here))*5+45);
    }

    int ready() { return ready; }
    int total() { return loaded.size(); }
    int next(int now) { return Math.max(0,(soon-now+19)/20); }

    // One small cached top-down map. Positive Z points down.
    void radar(List<AutoWarden.Dot> dots,BlockPos here,BlockPos target,int now) {
        for(BlockPos step:trail) dot(dots,here,step,0x709CA9C7);
        for(BlockPos pos:loaded) {
            int color=pos.equals(target)?0xFFFFFFFF:available(pos,here,now)?0xFF76E6AC:
                    map.get(pos).until>now?0xFFEE947B:0xFF999DA7;
            dot(dots,here,pos,color);
        }
    }

    private static void dot(List<AutoWarden.Dot> dots,BlockPos here,BlockPos pos,int color) {
        int x=(pos.getX()-here.getX())/2,z=(pos.getZ()-here.getZ())/2;
        if (Math.abs(x)<=22 && Math.abs(z)<=22) dots.add(new AutoWarden.Dot(x,z,color));
    }
    // Choose a reachable direction toward the edge, away from other players.
    static BlockPos edge(ClientWorld world,ClientPlayerEntity p,BlockPos center) {
        BlockPos best=p.getBlockPos();
        double score=-Double.MAX_VALUE;
        for(int i=0;i<12;i++) {
            double a=i*Math.PI/6;
            Vec3d end=center.toCenterPos().add(24*Math.cos(a),0,24*Math.sin(a));
            double value=-p.squaredDistanceTo(end)*.025;
            for(var other:world.getPlayers()) {
                if (other==p || other.isSpectator()) continue;
                value-=Math.max(0,225-other.squaredDistanceTo(end));
            }
            if (value>score) { score=value; best=BlockPos.ofFloored(end); }
        }
        return best;
    }
}
