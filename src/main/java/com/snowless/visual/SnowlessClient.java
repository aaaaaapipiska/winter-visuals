package com.snowless.visual;

import com.snowless.visual.util.FunEvents;
import com.snowless.visual.render.FunTimeRenderer;
import com.snowless.visual.util.ClientProjectiles;

import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.BlockOverlayRenderer;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.render.CrystalParticleRenderer;
import com.snowless.visual.render.ParticleStudio;
import com.snowless.visual.render.CustomSkyRenderer;
import com.snowless.visual.render.HandOutlineRenderer;
import com.snowless.visual.render.EnderPearlRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.render.HitEffectRenderer;
import com.snowless.visual.render.LandingWaveRenderer;
import com.snowless.visual.render.ProjectileHelperRenderer;
import com.snowless.visual.render.TargetEspRenderer;
import com.snowless.visual.render.TrailRenderer;
import com.snowless.visual.render.WeatherRenderer;
import com.snowless.visual.render.LocalMistRenderer;
import com.snowless.visual.ui.ClickGuiScreen;
import com.snowless.visual.ui.HudRenderer;
import com.snowless.visual.ui.ImpactOverlayScreen;
import com.snowless.visual.ui.Lang;
import com.snowless.visual.ui.SwapWheelScreen;
import com.snowless.visual.ui.TargetInventoryScreen;
import com.snowless.visual.util.AutoCritHelper;
import com.snowless.visual.util.CombatAdvisor;
import com.snowless.visual.util.CrushAuraController;
import com.snowless.visual.util.HitColorTracker;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.OffhandSwapManager;
import com.snowless.visual.util.ShulkerPreviewUtil;
import com.snowless.visual.util.StructureTracker;
import com.snowless.visual.util.FrameBudget;
import com.snowless.visual.util.TargetIntelTracker;
import com.snowless.visual.util.TargetTracker;
import com.snowless.visual.util.XRayController;
import com.snowless.visual.util.ZoomController;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import org.lwjgl.glfw.GLFW;

public class SnowlessClient implements ClientModInitializer {
    public static final String NAME = "Snowless visual";
    public static SnowlessConfig CONFIG;

    private static KeyBinding guiKey;
    private static KeyBinding impactKey;
    private static KeyBinding cursorKey;
    private static KeyBinding inspectKey;
    private static KeyBinding swapKey;
    private static KeyBinding zoomKey;
    private static KeyBinding crushAuraKey;
    private static KeyBinding targetCdKey;
    private static KeyBinding targetInvKey;
    private static KeyBinding advisorKey;
    private static KeyBinding xrayKey;
    private static boolean optionsSynced = false;

    @Override
    public void onInitializeClient() {
        CONFIG = SnowlessConfig.load();
        ClientProjectiles.register();
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> CustomSkyRenderer.preload());
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> KillEffectRenderer.preload());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> HudRenderer.shutdown());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> ParticleStudio.reload());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> com.snowless.visual.render.AccessoryStudio.close());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> KillEffectRenderer.shutdown());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> CustomSkyRenderer.shutdown());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> HandOutlineRenderer.shutdown());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> LocalMistRenderer.shutdown());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> WeatherRenderer.shutdown());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> com.snowless.visual.render.VideoPostProcessor.shutdown());
        registerKeybinds();
        registerTickEvents();
        registerCombatEvents();
        registerRenderEvents();
    }

    private static void registerKeybinds() {
        guiKey = registerKey("key.snowless.gui", CONFIG.keyGui);
        impactKey = registerKey("key.snowless.impact_mode", CONFIG.keyImpact);
        cursorKey = registerKey("key.snowless.cursor_overlay", CONFIG.keyCursor);
        inspectKey = registerKey("key.snowless.inspect", CONFIG.keyInspect);
        swapKey = registerKey("key.snowless.swap", CONFIG.keySwap);
        zoomKey = registerKey("key.snowless.zoom", CONFIG.keyZoom);
        crushAuraKey = registerKey("key.snowless.crush_aura", CONFIG.keyCrushAura);
        targetCdKey = registerKey("key.snowless.target_cd", CONFIG.keyTargetCd);
        targetInvKey = registerKey("key.snowless.target_inv", CONFIG.keyTargetInv);
        advisorKey = registerKey("key.snowless.advisor", CONFIG.keyAdvisor);
        xrayKey = registerKey("key.snowless.xray", CONFIG.keyXray);
    }

    private static KeyBinding registerKey(String translationKey, int keyCode) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(
                translationKey,
                InputUtil.Type.KEYSYM,
                keyCode > 0 ? keyCode : GLFW.GLFW_KEY_UNKNOWN,
                "category.snowless"
        ));
    }

    private static void registerTickEvents() {
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register(
                (text, overlay) -> com.snowless.visual.util.AutoWarden.message(text.getString()));
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register(
                (text, overlay) -> { if (!overlay) FunEvents.message(text.getString()); });
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler,sender,client)->{
            var entry=client.getCurrentServerEntry();
            CONFIG.enterServer(entry==null ? null : entry.address);
        });
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    CONFIG.leaveServer();
                    FunEvents.reset();
                    ClientProjectiles.switchWorld(null);
                    TrailRenderer.resetWorld();
                    ParticleStudio.reset();
                    StructureTracker.reset();
                    WeatherRenderer.clearAll();
                    FrameBudget.reset();
                });
        ClientTickEvents.END_CLIENT_TICK.register(FunEvents::tick);
        ClientTickEvents.END_CLIENT_TICK.register(FunTimeRenderer::tick);
        ClientTickEvents.END_CLIENT_TICK.register(com.snowless.visual.util.AutoWarden::tick);
        com.snowless.visual.util.AutoBrewer.register();
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            ImpactModeController.onStartTick(client);
            CrushAuraController.onStartTick(client);
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!optionsSynced && client.options != null) {
                optionsSynced = true;
                CONFIG.syncMinecraftVideoOptions();
                applyKeybindsFromConfig();
            }

            handleKeybinds(client);
            handleAutoSprint(client);

            boolean zoomHeld = client.currentScreen == null && client.player != null && zoomKey != null && zoomKey.isPressed();
            ZoomController.setActive(zoomHeld);

            ClientProjectiles.switchWorld(client.world);
            TargetTracker.tick(client);
            StructureTracker.tick(client);
            TargetIntelTracker.tick(client);
            com.snowless.visual.util.CrowdCulling.tick(client);
            CombatAdvisor.tick(client);
            ImpactModeController.tick(client);
            AutoCritHelper.tick(client);
            OffhandSwapManager.tick(client);
            InspectCamera.tick(client);
            KillEffectRenderer.tick(client);
            LandingWaveRenderer.tick(client);
            ParticleStudio.tick(client);
            CrystalParticleRenderer.tick(client);
            HitEffectRenderer.tick(client);
            EnderPearlRenderer.tick(client);
            ProjectileHelperRenderer.tick(client);
            WeatherRenderer.tick(client);
            ShulkerPreviewUtil.tick(client);
        });
    }

    private static void handleKeybinds(MinecraftClient client) {
        while (guiKey.wasPressed()) {
            if (client.currentScreen == null) client.setScreen(new ClickGuiScreen());
        }
        while (cursorKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) client.setScreen(new ImpactOverlayScreen());
        }
        while (impactKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) ImpactModeController.toggle(client);
        }
        while (xrayKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) XRayController.toggle(client);
        }
        while (crushAuraKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) CrushAuraController.toggle(client);
        }
        while (targetCdKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) {
                CONFIG.hudTargetCooldowns = !CONFIG.hudTargetCooldowns;
                CONFIG.save();
                String st = CONFIG.hudTargetCooldowns ? "§aON" : "§7OFF";
                client.player.sendMessage(Text.literal("§bSnowless §7• §f" + Lang.tr("КД таргета ", "Target CD ") + st), true);
            }
        }
        while (targetInvKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) {
                client.setScreen(new TargetInventoryScreen());
            }
        }
        while (advisorKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) {
                CONFIG.hudAdvisor = !CONFIG.hudAdvisor;
                CONFIG.save();
                String st = CONFIG.hudAdvisor ? "§aON" : "§7OFF";
                client.player.sendMessage(Text.literal("§bSnowless §7• §f" + Lang.tr("Советник ", "Advisor ") + st), true);
            }
        }
        while (inspectKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null && CONFIG.inspectCamera) InspectCamera.toggle(client.player);
        }
        while (swapKey.wasPressed()) {
            if (client.currentScreen == null && client.player != null) client.setScreen(new SwapWheelScreen());
        }
    }

    private static void handleAutoSprint(MinecraftClient client) {
        if (!CONFIG.autoSprint || client.player == null || client.currentScreen != null) return;
        if (client.options.forwardKey.isPressed()
                && !client.player.isSneaking()
                && !client.player.horizontalCollision
                && !client.player.isUsingItem()) {
            client.player.setSprinting(true);
        }
    }

    private static void registerCombatEvents() {
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient && entity instanceof LivingEntity target) {
                TargetTracker.setTarget(target);
                ImpactModeController.onAttack(target);
                KillEffectRenderer.onAttack(target);
                if (CONFIG.hitColor) HitColorTracker.markHit(target);
                HitEffectRenderer.onHit(target);

                com.snowless.visual.util.HitSounds.track(player);
            }
            return ActionResult.PASS;
        });
    }

    private static void registerRenderEvents() {
        WorldRenderEvents.START.register(context -> {
            MinecraftClient mc=MinecraftClient.getInstance();
            if (CONFIG!=null && !mc.isPaused())
                FrameBudget.frame(System.nanoTime(),mc.getCurrentFps(),CONFIG.frameMonitor,CONFIG.autoPerformance);
            else FrameBudget.reset();
            ZoomController.updateFrame();
            ImpactModeController.onRenderFrame(context.tickCounter().getTickDelta(false));
        });
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register(BlockOverlayRenderer::render);

        // Composite only opaque terrain, before players or item entities enter the depth buffer.
        WorldRenderEvents.BEFORE_ENTITIES.register(WeatherRenderer::renderGlass);
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            // Пол (мокрый или стеклянный) — первым: частицы и эффекты ложатся уже поверх отражений
            WeatherRenderer.renderFloors(context);
            LocalMistRenderer.render(context);
            LandingWaveRenderer.render(context);
            FunTimeRenderer.render(context);
            TrailRenderer.render(context);
            EnderPearlRenderer.render(context);
            ProjectileHelperRenderer.render(context);
            TargetEspRenderer.render(context);
            KillEffectRenderer.render(context);
            CosmeticsRenderer.render(context);
            CrystalParticleRenderer.render(context);
            ParticleStudio.render(context);
            HitEffectRenderer.render(context);
            WeatherRenderer.renderWorld(context);
        });
        // Оверлейные ESP (Уголки) — после воды/стекла/частиц, чтобы не конфликтовать с их текстурами
        WorldRenderEvents.LAST.register(TargetEspRenderer::renderOverlay);

        HudRenderCallback.EVENT.register((context, tickCounter) -> {
            WeatherRenderer.renderScreenOverlay(context, tickCounter);
            HudRenderer.render(context, tickCounter);
            ShulkerPreviewUtil.renderHandHud(context, tickCounter);
            FunTimeRenderer.hud(context);
        });
    }

    public static boolean matchesSwapKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keySwap == keyCode) || (swapKey != null && swapKey.matchesKey(keyCode, scanCode));
    }

    /**
     * Множитель эффектов для авто-оптимизации: при просадках FPS
     * частицы и брызги сокращаются, чтобы вернуть плавность.
     */
    public static float perfScale() {
        return CONFIG==null || !CONFIG.autoPerformance ? 1f : FrameBudget.scale();
    }
    public static boolean matchesGuiKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyGui == keyCode) || (guiKey != null && guiKey.matchesKey(keyCode, scanCode));
    }
    public static boolean matchesCursorKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyCursor == keyCode) || (cursorKey != null && cursorKey.matchesKey(keyCode, scanCode));
    }
    public static boolean matchesZoomKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyZoom == keyCode) || (zoomKey != null && zoomKey.matchesKey(keyCode, scanCode));
    }
    public static boolean matchesCrushAuraKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyCrushAura == keyCode) || (crushAuraKey != null && crushAuraKey.matchesKey(keyCode, scanCode));
    }
    public static boolean matchesTargetInvKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyTargetInv == keyCode) || (targetInvKey != null && targetInvKey.matchesKey(keyCode, scanCode));
    }
    public static boolean matchesXrayKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyXray == keyCode) || (xrayKey != null && xrayKey.matchesKey(keyCode, scanCode));
    }

    public static void applyKeybindsFromConfig() {
        if (CONFIG == null) return;
        setKey(guiKey, CONFIG.keyGui);
        setKey(impactKey, CONFIG.keyImpact);
        setKey(cursorKey, CONFIG.keyCursor);
        setKey(inspectKey, CONFIG.keyInspect);
        setKey(swapKey, CONFIG.keySwap);
        setKey(zoomKey, CONFIG.keyZoom);
        setKey(crushAuraKey, CONFIG.keyCrushAura);
        setKey(targetCdKey, CONFIG.keyTargetCd);
        setKey(targetInvKey, CONFIG.keyTargetInv);
        setKey(advisorKey, CONFIG.keyAdvisor);
        setKey(xrayKey, CONFIG.keyXray);
        KeyBinding.updateKeysByCode();
    }

    private static void setKey(KeyBinding kb, int keyCode) {
        if (kb == null) return;
        kb.setBoundKey(keyCode > 0 ? InputUtil.fromKeyCode(keyCode, 0) : InputUtil.UNKNOWN_KEY);
    }

    public static String getKeyDisplayName(int keyCode) {
        if (keyCode <= 0) return Lang.tr("Нет", "None");
        return switch (keyCode) {
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RShift";
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "LShift";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCtrl";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "LCtrl";
            case GLFW.GLFW_KEY_RIGHT_ALT -> "RAlt";
            case GLFW.GLFW_KEY_LEFT_ALT -> "LAlt";
            case GLFW.GLFW_KEY_SPACE -> "Space";
            case GLFW.GLFW_KEY_TAB -> "Tab";
            case GLFW.GLFW_KEY_CAPS_LOCK -> "Caps";
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> "~";
            default -> {
                String s = InputUtil.fromKeyCode(keyCode, 0).getLocalizedText().getString();
                yield (s == null || s.isEmpty()) ? ("Key " + keyCode) : s.toUpperCase();
            }
        };
    }
}
