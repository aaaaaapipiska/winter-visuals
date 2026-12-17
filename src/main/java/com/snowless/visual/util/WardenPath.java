package com.snowless.visual.util;

import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;

import java.util.*;

final class WardenPath {
    private record Node(BlockPos pos, int cost, int estimate, Node previous) {}
    private final PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::estimate));
    private final Set<BlockPos> visited = new HashSet<>();
    private final Deque<BlockPos> route = new ArrayDeque<>();
    private final ClientWorld world;
    private final ClientPlayerEntity player;
    private final BlockPos goal;
    private final boolean shelter;
    private Node best;
    private int stalled;
    private double distance = Double.MAX_VALUE;
    boolean forward, jump;

    WardenPath(ClientPlayerEntity p, ClientWorld w, BlockPos goal, boolean shelter) {
        this.player=p;
        this.world=w;
        this.goal=goal;
        this.shelter=shelter;
        best=new Node(p.getBlockPos(),0,0,null);
        queue.add(best);
    }

    private boolean clear(BlockPos pos) {
        var b=world.getBlockState(pos);
        return b.getFluidState().isEmpty() && !b.isOf(Blocks.FIRE) && !b.isOf(Blocks.SWEET_BERRY_BUSH)
                && !b.isOf(Blocks.COBWEB) && !b.isOf(Blocks.POWDER_SNOW)
                && b.getCollisionShape(world,pos,ShapeContext.absent()).isEmpty();
    }

    private boolean floor(BlockPos pos) {
        var b=world.getBlockState(pos);
        return b.isSideSolidFullSquare(world,pos,Direction.UP) && !b.isOf(Blocks.MAGMA_BLOCK)
                && !b.isOf(Blocks.CACTUS) && b.getFluidState().isEmpty();
    }

    private BlockPos step(BlockPos from, Direction direction) {
        BlockPos n=from.offset(direction);
        if (!world.getChunkManager().isChunkLoaded(n.getX()>>4,n.getZ()>>4) || !clear(n.up())) return null;
        if (!clear(n)) return floor(n) && clear(from.up(2)) && clear(n.up(2)) ? n.up() : null;
        if (floor(n.down())) return n;
        return clear(n.down()) && floor(n.down(2)) ? n.down() : null;
    }

    BlockHitResult sight(Vec3d eye) {
        Vec3d center=goal.toCenterPos();
        if (eye.squaredDistanceTo(center)>16) return null;
        var hit=world.raycast(new RaycastContext(eye,center,RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE,player));
        return hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(goal) ? hit : null;
    }

    private boolean search() {
        for(int budget=0; budget<64 && !queue.isEmpty() && visited.size()<1600; budget++) {
            Node n=queue.poll();
            BlockPos pos=n.pos();
            if (!visited.add(pos)) continue;
            if (pos.getSquaredDistance(goal)<best.pos().getSquaredDistance(goal)) best=n;
            if (shelter ? pos.getSquaredDistance(goal)<=2 :
                    sight(Vec3d.ofBottomCenter(pos).add(0,1.62,0))!=null) {
                finish(n);
                return true;
            }
            for (Direction d : Direction.Type.HORIZONTAL) {
                BlockPos next=step(pos,d);
                if (next==null || visited.contains(next)) continue;
                int cost=n.cost()+10+Math.abs(next.getY()-pos.getY())*4;
                queue.add(new Node(next,cost,cost+10*next.getManhattanDistance(goal),n));
            }
        }
        if (!queue.isEmpty() && visited.size()<1600) return false;
        if (shelter) finish(best);
        else queue.clear();
        return true;
    }

    private void finish(Node n) {
        queue.clear();
        visited.clear();
        for (;n.previous()!=null;n=n.previous()) route.addFirst(n.pos());
    }

    boolean face(Vec3d point) {
        Vec3d delta=point.subtract(player.getEyePos());
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalLength()));
        float turn=MathHelper.wrapDegrees(yaw-player.getYaw());
        player.setYaw(player.getYaw()+Math.clamp(turn*.42f,-24f,24f));
        player.setPitch(player.getPitch()+Math.clamp((pitch-player.getPitch())*.36f,-15f,15f));
        return Math.abs(turn)<6 && Math.abs(pitch-player.getPitch())<5;
    }

    enum Result { MOVING, ARRIVED, BLOCKED }

    Result tick() {
        forward=jump=false;
        if (!queue.isEmpty() && !search()) return Result.MOVING;
        while (!route.isEmpty()) {
            BlockPos next=route.peekFirst();
            Vec3d to=Vec3d.ofBottomCenter(next);
            double diff=player.getPos().squaredDistanceTo(to);
            if (diff<.16) {
                route.removeFirst();
                distance=Double.MAX_VALUE;
                stalled=0;
                continue;
            }
            if (diff<distance-.02) { distance=diff; stalled=0; }
            if (++stalled>28 || diff>9 || !clear(next) || !floor(next.down())) return Result.BLOCKED;
            face(to.add(0,1.52,0));
            Vec3d delta=to.subtract(player.getPos());
            float targetYaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            forward=Math.abs(MathHelper.wrapDegrees(targetYaw-player.getYaw()))<28;
            jump=forward && next.getY()>player.getY()+.45 && player.isOnGround();
            return Result.MOVING;
        }
        return shelter || sight(player.getEyePos())!=null ? Result.ARRIVED : Result.BLOCKED;
    }
}
