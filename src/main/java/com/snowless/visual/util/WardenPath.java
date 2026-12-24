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
    boolean forward, jump, sprint;
    private float rotationSpeed, pitchSpeed;
    private final Map<BlockPos,Integer> costs=new HashMap<>();
    private final List<Vec3d> line=new ArrayList<>(33);
    List<Vec3d> line() { return line; }

    private void refreshLine() {
        line.clear();
        line.add(player.getPos().add(0,.12,0));
        for (BlockPos step:route) {
            line.add(Vec3d.ofBottomCenter(step).add(0,.12,0));
            if (line.size()>=32) break;
        }
        if (!shelter && line.size()<32) line.add(goal.toCenterPos());
    }

    WardenPath(ClientPlayerEntity p, ClientWorld w, BlockPos goal, boolean shelter) {
        this.player=p;
        this.world=w;
        this.goal=goal;
        this.shelter=shelter;
        best=new Node(p.getBlockPos(),0,0,null);
        queue.add(best);
        costs.put(best.pos(),0);
    }

    private boolean clear(BlockPos pos) {
        var b=world.getBlockState(pos);
        return b.getFluidState().isEmpty() && !b.isOf(Blocks.FIRE) && !b.isOf(Blocks.SWEET_BERRY_BUSH)
                && !b.isOf(Blocks.COBWEB) && !b.isOf(Blocks.POWDER_SNOW)
                && b.getCollisionShape(world,pos,ShapeContext.absent()).isEmpty();
    }

    private boolean floor(BlockPos pos) {
        var b=world.getBlockState(pos);
        boolean support=b.isSideSolidFullSquare(world,pos,Direction.UP)
                || b.getBlock() instanceof net.minecraft.block.SlabBlock
                || b.getBlock() instanceof net.minecraft.block.StairsBlock;
        return support && !b.isOf(Blocks.MAGMA_BLOCK)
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
        if (world.getBlockState(goal).isOf(Blocks.LEVER)) {
            center=world.getBlockState(goal).getOutlineShape(world,goal).getBoundingBox().getCenter()
                    .add(goal.getX(),goal.getY(),goal.getZ());
        }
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
                BlockPos straight=step(pos,d);
                if (straight==null) continue;
                offer(n,straight,10);
                // Only cut corners when both side cells are unobstructed and level.
                if (straight.getY()!=pos.getY()) continue;
                Direction side=d.rotateYClockwise();
                BlockPos diagonal=straight.offset(side);
                if (pos.offset(side).equals(step(pos,side)) && diagonal.equals(step(straight,side)))
                    offer(n,diagonal,14);
            }
        }
        if (!queue.isEmpty() && visited.size()<1600) return false;
        if (shelter) finish(best);
        else queue.clear();
        return true;
    }

    private void offer(Node n,BlockPos next,int weight) {
        if (visited.contains(next)) return;
        int cost=n.cost()+weight+Math.abs(next.getY()-n.pos().getY())*4;
        if (cost>=costs.getOrDefault(next,Integer.MAX_VALUE)) return;
        costs.put(next,cost);
        int dx=Math.abs(goal.getX()-next.getX()), dz=Math.abs(goal.getZ()-next.getZ());
        queue.add(new Node(next,cost,cost+10*Math.max(dx,dz)+4*Math.min(dx,dz),n));
    }

    private void finish(Node n) {
        costs.clear();
        queue.clear();
        visited.clear();
        for (;n.previous()!=null;n=n.previous()) route.addFirst(n.pos());
        refreshLine();
    }

    boolean face(Vec3d point) {
        Vec3d delta=point.subtract(player.getEyePos());
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalLength()));
        float turn=MathHelper.wrapDegrees(yaw-player.getYaw());
        float tilt=pitch-player.getPitch();
        rotationSpeed=MathHelper.lerp(.47f,rotationSpeed,MathHelper.clamp(turn*.46f,-22f,22f));
        pitchSpeed=MathHelper.lerp(.42f,pitchSpeed,MathHelper.clamp(tilt*.38f,-12f,12f));
        player.setYaw(player.getYaw()+limit(rotationSpeed,turn));
        player.setPitch(player.getPitch()+limit(pitchSpeed,tilt));
        return Math.abs(turn)<6 && Math.abs(pitch-player.getPitch())<5;
    }

    private static float limit(float step,float error) {
        if (step*error<0) return 0;
        return Math.abs(step)>Math.abs(error)?error:step;
    }

    enum Result { MOVING, ARRIVED, BLOCKED }

    Result tick() {
        forward=jump=sprint=false;
        if (!queue.isEmpty() && !search()) return Result.MOVING;
        if (!shelter && sight(player.getEyePos())!=null) return Result.ARRIVED;
        if (!line.isEmpty()) line.set(0,player.getPos().add(0,.12,0));
        while (!route.isEmpty()) {
            BlockPos next=route.peekFirst();
            Vec3d to=Vec3d.ofBottomCenter(next);
            Vec3d delta=to.subtract(player.getPos());
            double diff=delta.horizontalLengthSquared();
            if (diff<.21 && Math.abs(delta.y)<.64) {
                route.removeFirst();
                refreshLine();
                distance=Double.MAX_VALUE;
                stalled=0;
                continue;
            }
            if (diff<distance-.02) { distance=diff; stalled=0; }
            if (++stalled>28 || diff>9 || !clear(next) || !floor(next.down())) return Result.BLOCKED;
            Vec3d aim=to;
            if (route.size()>1) {
                var it=route.iterator();
                it.next();
                Vec3d ahead=Vec3d.ofBottomCenter(it.next());
                if (ahead.subtract(to).dotProduct(delta)>.1) aim=to.lerp(ahead,.45);
            }
            face(new Vec3d(aim.x,player.getEyeY()-.12,aim.z));
            float targetYaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            forward=Math.abs(MathHelper.wrapDegrees(targetYaw-player.getYaw()))<28;
            sprint=forward && route.size()>2 && Math.abs(MathHelper.wrapDegrees(targetYaw-player.getYaw()))<15;
            jump=forward && next.getY()>player.getY()+.65 && player.isOnGround();
            return Result.MOVING;
        }
        return shelter || sight(player.getEyePos())!=null ? Result.ARRIVED : Result.BLOCKED;
    }
}
