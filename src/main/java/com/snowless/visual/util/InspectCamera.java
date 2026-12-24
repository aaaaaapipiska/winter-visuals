package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.ClickGuiScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;

public final class InspectCamera {
    private static boolean active = false;
    private static float progress = 0.0f;
    private static float camYaw = 0.0f;
    private static float camPitch = 9.0f;
    private static float distance = 3.5f, distanceTarget = 3.5f;
    private static float turnProgress, turnYaw, turnPitch;
    private static float savedYaw, savedPitch, savedAngle;
    private static boolean initialized = false;
    private static long lastNanos = System.nanoTime();

    // Режим меню: камера разворачивается к лицу игрока, модель уходит в левую часть экрана
    private static boolean menuWanted = false;
    private static boolean menuWas = false;
    private static float menuBlend = 0.0f;
    private static float menuFocusX = 0.27f;
    private static float menuDragYaw = 0.0f, menuDragPitch = 0.0f;
    // Вращение мышью крутит не камеру, а модель своего игрока — только на клиенте, сервер не знает
    private static float modelSpinTarget = 0.0f, modelSpin = 0.0f;
    private static float menuZoom = 3.0f, menuZoomTarget = 3.0f;

    private static final float MENU_PITCH = 6.0f;
    private static final float MENU_ZOOM_MIN = 1.7f, MENU_ZOOM_MAX = 4.6f;

    private InspectCamera() {}

    public static void toggle(ClientPlayerEntity player) {
        if (player == null) return;
        if (!active) {
            if (!initialized && progress <= 0.01f) {
                camYaw = player.getYaw();
                camPitch = player.getPitch();
                initialized = true;
            }
            distanceTarget = SnowlessClient.CONFIG.getInspectDistance();
            if (progress <= .01f) distance = distanceTarget;
            startTurn(player.getYaw() + SnowlessClient.CONFIG.inspectAngle, 11f);
            active = true;
        } else {
            active = false;
        }
        lastNanos = System.nanoTime();
    }

    private static void startTurn(float yaw, float pitch) {
        turnProgress = 0;
        turnYaw = MathHelper.wrapDegrees(yaw - camYaw);
        turnPitch = pitch - camPitch;
    }

    public static float getDistance() { return distance; }

    public static void scroll(double steps) {
        distanceTarget = MathHelper.clamp(distanceTarget - (float)steps * .5f, 1f, 12f);
    }

    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null) {
            active = false;
            initialized = false;
            progress = 0.0f;
            menuBlend = 0.0f;
            menuWas = false;
            menuWanted = false;
            return;
        }
        if (SnowlessClient.CONFIG != null && !SnowlessClient.CONFIG.inspectCamera) {
            active = false;
        }
    }

    /** Меню сообщает каждый кадр: нужна ли камера и где на экране (доля ширины) должен стоять игрок. */
    public static void setMenuWanted(boolean wanted, float focusX) {
        menuWanted = wanted;
        if (wanted) menuFocusX = MathHelper.clamp(focusX, 0.08f, 0.5f);
    }

    public static boolean isMenuPreviewActive(MinecraftClient client) {
        return menuWanted
                && SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.menuCamera
                && client.currentScreen instanceof ClickGuiScreen
                && client.player != null && client.world != null;
    }

    /** Перетаскивание мышью в свободной части экрана — поворот модели игрока вокруг своей оси. */
    public static void addMenuDrag(float dx, float dy) {
        modelSpinTarget += dx * 0.9f;
    }

    /** Визуальный доворот корпуса своего игрока в градусах (0 вне меню). */
    public static float getModelSpin() { return modelSpin; }

    public static void addMenuZoom(float amount) {
        menuZoomTarget = MathHelper.clamp(menuZoomTarget + amount, MENU_ZOOM_MIN, MENU_ZOOM_MAX);
    }

    public static void resetMenuView() {
        // Возвращаемся к ближайшему «лицом к камере», а не отматываем все накрученные обороты
        modelSpin = MathHelper.wrapDegrees(modelSpin);
        modelSpinTarget = 0.0f;
        menuDragYaw = 0.0f;
        menuDragPitch = 0.0f;
        menuZoomTarget = 3.0f;
    }

    public static void updateFrame(ClientPlayerEntity player) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
        lastNanos = now;

        boolean menu = isMenuPreviewActive(MinecraftClient.getInstance());
        if (menu && !menuWas) {
            if (progress <= 0.01f) {
                camYaw = player.getYaw();
                camPitch = player.getPitch();
                initialized = true;
            }
            if (active) {
                float remaining = 1f - ease(turnProgress);
                savedYaw = camYaw + turnYaw * remaining;
                savedPitch = camPitch + turnPitch * remaining;
                savedAngle = SnowlessClient.CONFIG.inspectAngle;
            }
            resetMenuView();
            menuZoom = menuZoomTarget;
        }
        if (!menu && menuWas && active) {
            if (savedAngle != SnowlessClient.CONFIG.inspectAngle)
                startTurn(player.getYaw() + SnowlessClient.CONFIG.inspectAngle, 11f);
            else startTurn(savedYaw, savedPitch);
        }
        menuWas = menu;
        distance += (distanceTarget - distance) * (1f - (float)Math.exp(-14f * dt));
        menuBlend += ((menu ? 1.0f : 0.0f) - menuBlend) * (1.0f - (float) Math.exp(-(menu ? 4.5f : 6.0f) * dt));
        menuZoom += (menuZoomTarget - menuZoom) * (1.0f - (float) Math.exp(-10.0f * dt));
        // Модель докручивается с инерцией; при закрытии меню плавно встаёт как была
        if (!menu) { modelSpinTarget = 0.0f; modelSpin = MathHelper.wrapDegrees(modelSpin); }
        modelSpin += (modelSpinTarget - modelSpin) * (1.0f - (float) Math.exp(-(menu ? 12.0f : 7.0f) * dt));
        if (!menu && Math.abs(modelSpin) < 0.05f) modelSpin = 0.0f;

        if ((active || menu) && !initialized) {
            camYaw = player.getYaw();
            camPitch = player.getPitch();
            initialized = true;
        }

        if (menu) {
            // Корпус стоя может быть повёрнут до 50° от головы — разворачиваем его к взгляду,
            // иначе камера смотрит в лицо, а грудь и плечи остаются боком. Только визуально, на сервер не уходит.
            float bodyDiff = MathHelper.wrapDegrees(player.getYaw() - player.bodyYaw);
            if (Math.abs(bodyDiff) > 0.05f) {
                float nb = player.bodyYaw + bodyDiff * (1.0f - (float) Math.exp(-7.0f * dt));
                player.bodyYaw = nb;
                player.prevBodyYaw = nb;
            }

            // Мягкий облёт к лицу игрока; доворот продолжается всегда, чтобы перетаскивание было плавным
            progress = Math.min(1.0f, progress + dt * 1.9f);
            float targetYaw = MathHelper.wrapDegrees(player.getYaw() + 180.0f + menuDragYaw);
            float targetPitch = MENU_PITCH + menuDragPitch;
            float r = 1.0f - (float) Math.exp(-5.2f * dt);
            float yawErr = MathHelper.wrapDegrees(targetYaw - camYaw);
            float pitchErr = targetPitch - camPitch;
            // Экспонента в конце почти замирает — добираем остаток, чтобы камера встала ровно напротив
            camYaw += Math.abs(yawErr) < 0.6f ? yawErr * Math.min(1.0f, r * 3.0f) : yawErr * r;
            camPitch += Math.abs(pitchErr) < 0.6f ? pitchErr * Math.min(1.0f, r * 3.0f) : pitchErr * r;
        } else if (active) {
            float step = dt * 3f * SnowlessClient.CONFIG.inspectSpeed;
            progress = Math.min(1f, progress + step);
            if (turnProgress < 1f) {
                // Add only this frame's part of the orbit so mouse input is never pulled back.
                float next = Math.min(1f, turnProgress + step);
                float part = ease(next) - ease(turnProgress);
                camYaw = MathHelper.wrapDegrees(camYaw + turnYaw * part);
                camPitch = MathHelper.clamp(camPitch + turnPitch * part, -85f, 85f);
                turnProgress = next;
            }
        } else if (progress > 0.0f) {
            float yawDiff = MathHelper.wrapDegrees(player.getYaw() - camYaw);
            float pitchDiff = player.getPitch() - camPitch;
            float returnRate = 1.0f - (float) Math.exp(-9.5f * dt);
            camYaw += yawDiff * returnRate;
            camPitch += pitchDiff * returnRate;

            float align = 1.0f - Math.min(1.0f, Math.abs(yawDiff) / 110.0f);
            progress = Math.max(0.0f, progress - dt * (0.55f + 2.65f * align * align));
            if (progress <= 0.002f) {
                progress = 0.0f;
                initialized = false;
            }
        }
    }

    public static void addMouseDelta(float dx, float dy) {
        camYaw = MathHelper.wrapDegrees(camYaw + dx * 0.16f);
        camPitch = MathHelper.clamp(camPitch + dy * 0.16f, -85.0f, 85.0f);
    }

    public static boolean isActive() { return active; }
    public static boolean isRendering() {
        return active || progress > 0.002f || isMenuPreviewActive(MinecraftClient.getInstance());
    }
    public static float getProgress() { return progress; }
    public static float getEasedProgress() {
        return ease(progress);
    }
    private static float ease(float t) {
        return t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f);
    }
    /** 0..1: насколько сейчас действует раскладка камеры меню (дистанция, сдвиг вбок). */
    public static float getMenuBlend() { return menuBlend; }
    public static float getMenuDistance() { return menuZoom; }

    /**
     * Сдвиг камеры вправо на единицу дистанции, при котором игрок окажется в точке menuFocusX экрана.
     * Половина горизонтального угла обзора: tan(vfov/2) * aspect.
     */
    public static float getSideFactor(MinecraftClient client) {
        double vfov = Math.toRadians(client.options.getFov().getValue());
        float aspect = client.getWindow().getFramebufferWidth() / (float) Math.max(1, client.getWindow().getFramebufferHeight());
        // Режим 4:3 растягивает картинку — горизонтальный угол обзора как у 4:3
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.aspect43) aspect = Math.min(aspect, 4.0f / 3.0f);
        float tanH = (float) Math.tan(vfov * 0.5) * aspect;
        return tanH * (1.0f - 2.0f * menuFocusX);
    }

    /**
     * Доворот камеры вправо (в градусах), при котором игрок встаёт в точку menuFocusX экрана.
     * Камера при этом остаётся ровно напротив лица: раньше её сдвигали вбок параллельно,
     * и игрок был виден под углом ~35°, будто камера «не довернулась».
     */
    public static float getSideAngle(MinecraftClient client) {
        return (float) Math.toDegrees(Math.atan(getSideFactor(client)));
    }

    public static float getYaw() { return camYaw; }
    public static float getPitch() { return camPitch; }
}
