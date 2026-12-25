package com.snowless.visual.mixin;

import com.snowless.visual.util.InspectCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class CameraMixin {

    @Shadow
    private boolean thirdPerson;

    @Shadow
    private float cameraY;

    @Shadow
    private float lastCameraY;

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Shadow
    protected abstract void setPos(double x, double y, double z);

    @Shadow
    protected abstract void moveBy(float f, float g, float h);

    @Shadow
    private float clipToSpace(float f) {
        return f;
    }

    @Inject(method = "update", at = @At("TAIL"))
    private void snowless$inspectCamera(BlockView area, Entity focusedEntity, boolean thirdPerson, boolean inverseView, float tickDelta, CallbackInfo ci) {
        com.snowless.visual.render.FirstPersonMotion.sample((Camera)(Object)this, focusedEntity, thirdPerson);
        var cfg=com.snowless.visual.SnowlessClient.CONFIG;
        if (!InspectCamera.isRendering()) {
            if (thirdPerson && cfg!=null && cfg.thirdCustom && focusedEntity==MinecraftClient.getInstance().player
                    && area instanceof net.minecraft.world.World world) {
                var camera=(Camera)(Object)this;
                var origin=focusedEntity.getLerpedPos(tickDelta).add(0,MathHelper.lerp(tickDelta,lastCameraY,cameraY),0);
                var offset=camera.getRotation().transform(new org.joml.Vector3f(cfg.thirdX,cfg.thirdY,cfg.thirdDistance));
                var end=origin.add(offset.x,offset.y,offset.z);
                var hit=world.raycast(new net.minecraft.world.RaycastContext(origin,end,
                        net.minecraft.world.RaycastContext.ShapeType.VISUAL,net.minecraft.world.RaycastContext.FluidHandling.NONE,focusedEntity));
                if (hit.getType()!=net.minecraft.util.hit.HitResult.Type.MISS)
                    end=origin.add(end.subtract(origin).normalize().multiply(Math.max(0,origin.distanceTo(hit.getPos())-.18)));
                setPos(end.x,end.y,end.z);
            }
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (!(focusedEntity instanceof ClientPlayerEntity player) || player != client.player) return;

        InspectCamera.updateFrame(player);
        if (!InspectCamera.isRendering()) return;

        float prog = InspectCamera.getProgress();
        float ease = InspectCamera.getEasedProgress();

        this.thirdPerson = prog > 0.04f;

        double eyeX = MathHelper.lerp(tickDelta, focusedEntity.prevX, focusedEntity.getX());
        double eyeY = MathHelper.lerp(tickDelta, focusedEntity.prevY, focusedEntity.getY())
                + MathHelper.lerp(tickDelta, this.lastCameraY, this.cameraY);
        double eyeZ = MathHelper.lerp(tickDelta, focusedEntity.prevZ, focusedEntity.getZ());

        this.setPos(eyeX, eyeY, eyeZ);
        this.setRotation(InspectCamera.getYaw(), InspectCamera.getPitch());

        // Обычный осмотр (V) и камера меню плавно смешиваются по menuBlend
        float menuK = InspectCamera.getMenuBlend();
        float baseDist = InspectCamera.getDistance();
        float dist = MathHelper.lerp(menuK, baseDist, InspectCamera.getMenuDistance()) * ease;

        if (dist > 0.01f) {
            float d = this.clipToSpace(dist);
            float up = -0.36f * menuK * ease;
            // Камера стоит ровно напротив лица, а в левую часть экрана игрока уводит доворот,
            // а не сдвиг вбок: так модель всегда смотрит прямо в камеру при любом зуме
            this.moveBy(-d, up, 0.0f);
            float turn = InspectCamera.getSideAngle(client) * menuK;
            if (Math.abs(turn) > 0.01f) this.setRotation(InspectCamera.getYaw() + turn, InspectCamera.getPitch());
        }
    }
}