package com.snowless.visual;

import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.BlockOverlayRenderer;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.render.CrystalParticleRenderer;
import com.snowless.visual.render.CustomSkyRenderer;
import com.snowless.visual.render.EnderPearlRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.render.LandingWaveRenderer;
import com.snowless.visual.render.ProjectileHelperRenderer;
import com.snowless.visual.render.TargetEspRenderer;
import com.snowless.visual.render.TrailRenderer;
import com.snowless.visual.ui.ClickGuiScreen;
import com.snowless.visual.ui.HudRenderer;
import com.snowless.visual.ui.ImpactOverlayScreen;
import com.snowless.visual.ui.SwapWheelScreen;
import com.snowless.visual.util.AutoCritHelper;
import com.snowless.visual.util.HitColorTracker;
import com.snowless.visual.util.ImpactModeController;
import com.snowless.visual.util.InspectCamera;
import com.snowless.visual.util.OffhandSwapManager;
import com.snowless.visual.util.TargetTracker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.LivingEntity;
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
    private static boolean optionsSynced = false;

    public static boolean matchesSwapKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keySwap == keyCode) || (swapKey != null && swapKey.matchesKey(keyCode, scanCode));
    }

    public static boolean matchesGuiKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyGui == keyCode) || (guiKey != null && guiKey.matchesKey(keyCode, scanCode));
    }

    public static boolean matchesCursorKey(int keyCode, int scanCode) {
        return (CONFIG != null && CONFIG.keyCursor == keyCode) || (cursorKey != null && cursorKey.matchesKey(keyCode, scanCode));
    }

    public static void applyKeybindsFromConfig() {
        if (CONFIG == null) return;
        setKey(guiKey, CONFIG.keyGui);
        setKey(impactKey, CONFIG.keyImpact);
        setKey(cursorKey, CONFIG.keyCursor);
        setKey(inspectKey, CONFIG.keyInspect);
        setKey(swapKey, CONFIG.keySwap);
        KeyBinding.updateKeysByCode();
    }

    private static void setKey(KeyBinding kb, int keyCode) {
        if (kb == null) return;
        kb.setBoundKey(keyCode > 0 ? InputUtil.fromKeyCode(keyCode, 0) : InputUtil.UNKNOWN_KEY);
    }

    public static String getKeyDisplayName(int keyCode) {
        if (keyCode <= 0) return "Нет";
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
            default -> {
                String s = InputUtil.fromKeyCode(keyCode, 0).getLocalizedText().getString();
                yield (s == null || s.isEmpty()) ? ("Key " + keyCode) : s.toUpperCase();
            }
        };
    }

    @Override
    public void onInitializeClient() {
        CONFIG = SnowlessConfig.load();

        guiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.gui",
                InputUtil.Type.KEYSYM,
                CONFIG.keyGui,
                "category.snowless"
        ));

        impactKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.impact_mode",
                InputUtil.Type.KEYSYM,
                CONFIG.keyImpact,
                "category.snowless"
        ));

        cursorKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.cursor_overlay",
                InputUtil.Type.KEYSYM,
                CONFIG.keyCursor,
                "category.snowless"
        ));

        inspectKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.inspect",
                InputUtil.Type.KEYSYM,
                CONFIG.keyInspect,
                "category.snowless"
        ));

        swapKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.swap",
                InputUtil.Type.KEYSYM,
                CONFIG.keySwap,
                "category.snowless"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!optionsSynced && client.options != null) {
                optionsSynced = true;
                CONFIG.syncMinecraftVideoOptions();
                applyKeybindsFromConfig();
            }
            while (guiKey.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new ClickGuiScreen());
                }
            }
            while (cursorKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    client.setScreen(new ImpactOverlayScreen());
                }
            }
            while (impactKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    ImpactModeController.toggle(client);
                }
            }
            while (inspectKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null && CONFIG.inspectCamera) {
                    InspectCamera.toggle(client.player);
                }
            }
            while (swapKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    client.setScreen(new SwapWheelScreen());
                }
            }

            if (CONFIG.autoSprint && client.player != null && client.currentScreen == null) {
                if (client.options.forwardKey.isPressed()
                        && !client.player.isSneaking()
                        && !client.player.horizontalCollision
                        && !client.player.isUsingItem()) {
                    client.player.setSprinting(true);
                }
            }

            TargetTracker.tick(client);
            ImpactModeController.tick(client);
            AutoCritHelper.tick(client);
            OffhandSwapManager.tick(client);
            InspectCamera.tick(client);
            KillEffectRenderer.tick(client);
            LandingWaveRenderer.tick(client);
            CrystalParticleRenderer.tick(client);
            EnderPearlRenderer.tick(client);
            ProjectileHelperRenderer.tick(client);
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient && entity instanceof LivingEntity target) {
                TargetTracker.setTarget(target);
                ImpactModeController.onAttack(target);
                KillEffectRenderer.onAttack(target);
                if (CONFIG.hitColor) {
                    HitColorTracker.markHit(target);
                }
                if (CONFIG.whiteCrystals) {
                    CrystalParticleRenderer.spawnHitBurst(target);
                }
            }
            return ActionResult.PASS;
        });

        WorldRenderEvents.START.register(context ->
                ImpactModeController.onRenderFrame(context.tickCounter().getTickDelta(false))
        );
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register(BlockOverlayRenderer::render);
        WorldRenderEvents.BEFORE_ENTITIES.register(CustomSkyRenderer::render);

        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            LandingWaveRenderer.render(context);
            TrailRenderer.render(context);
            EnderPearlRenderer.render(context);
            ProjectileHelperRenderer.render(context);
            TargetEspRenderer.render(context);
            KillEffectRenderer.render(context);
            CosmeticsRenderer.render(context);
            CrystalParticleRenderer.render(context);
        });

        HudRenderCallback.EVENT.register(HudRenderer::render);
    }
}