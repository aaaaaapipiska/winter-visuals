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
    private final Map<BlockPos,Integer> blocked=new HashMap<>();

    void clear() { blocked.clear(); }

    void skip(ClientWorld w,BlockPos pos,int until) {
        if (pos==null) return;
        blocked.merge(pos,until,Math::max);
        var state=w.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE)!=ChestType.SINGLE)
            blocked.merge(pos.offset(ChestBlock.getFacing(state)),until,Math::max);
    }

    BlockPos nearest(ClientWorld w,ClientPlayerEntity p,BlockPos origin,boolean base,int now) {
        blocked.values().removeIf(t->t<=now);
        int radius=base?10:40;
        List<BlockPos> targets=new ArrayList<>();
        int cx=origin.getX()>>4,cz=origin.getZ()>>4;
        int range=(radius+15)/16;
        for(int x=cx-range;x<=cx+range;x++) for(int z=cz-range;z<=cz+range;z++) {
            if (!w.getChunkManager().isChunkLoaded(x,z)) continue;
            for(var entity:w.getChunk(x,z).getBlockEntities().values()) {
                if (!(entity instanceof ChestBlockEntity)) continue;
                BlockPos pos=entity.getPos();
                if (pos.getSquaredDistance(origin)<=radius*radius && Math.abs(pos.getY()-origin.getY())<=7)
                    targets.add(pos);
            }
        }
        if (!base && !targets.isEmpty()) {
            for(var e:w.getEntities()) {
                String name;
                if (e instanceof DisplayEntity.TextDisplayEntity display)
                    name=((WardenDisplayText)(Object)display).snowless$text().getString();
                else if (e.hasCustomName()) name=e.getName().getString();
                else continue;
                String line=WardenSignals.clean(name);
                int secs=WardenSignals.seconds(line);
                if (secs<=0 && !line.contains("закрыт") && !line.contains("перезаряд")) continue;
                for(BlockPos pos:targets) {
                    double y=e.getY()-pos.getY();
                    if (y>=0 && y<4 && Math.abs(e.getX()-pos.getX()-.5)<.8 && Math.abs(e.getZ()-pos.getZ()-.5)<.8)
                        skip(w,pos, now+Math.clamp(secs,1,5)*20);
                }
            }
        }
        return targets.stream().filter(t->!blocked.containsKey(t))
                .min(Comparator.comparingDouble(t->p.squaredDistanceTo(t.toCenterPos()))).orElse(null);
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
