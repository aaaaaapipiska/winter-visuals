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
import com.snowless.visual.ui.SwapWheelScreen;
import com.snowless.visual.util.AutoCritHelper;
import com.snowless.visual.util.BestAura;
import com.snowless.visual.util.HitColorTracker;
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
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import org.lwjgl.glfw.GLFW;

public class SnowlessClient implements ClientModInitializer {
    public static final String NAME = "Snowless visual";
    public static SnowlessConfig CONFIG;
    private static KeyBinding guiKey;
    private static KeyBinding inspectKey;
    private static KeyBinding swapKey;
    private static KeyBinding auraLockKey;
    private static KeyBinding auraToggleKey;
    private static boolean optionsSynced = false;

    public static boolean matchesSwapKey(int keyCode, int scanCode) {
        return swapKey != null && swapKey.matchesKey(keyCode, scanCode);
    }

    @Override
    public void onInitializeClient() {
        CONFIG = SnowlessConfig.load();

        guiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.gui",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_SHIFT,
                "category.snowless"
        ));

        inspectKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.inspect",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_V,
                "category.snowless"
        ));

        swapKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.swap",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_R,
                "category.snowless"
        ));

        // Фиксация одного игрока для BestAura (по умолчанию G)
        auraLockKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.aura_lock",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_G,
                "category.snowless"
        ));

        // Быстрое переключение BestAura (по умолчанию K)
        auraToggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.aura_toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_K,
                "category.snowless"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!optionsSynced && client.options != null) {
                optionsSynced = true;
                CONFIG.syncMinecraftVideoOptions();
            }
            while (guiKey.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new ClickGuiScreen());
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
            while (auraLockKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    BestAura.toggleLockTarget(client);
                }
            }
            while (auraToggleKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    CONFIG.bestAura = !CONFIG.bestAura;
                    CONFIG.save();
                    client.player.sendMessage(Text.literal(
                            CONFIG.bestAura ? "§bBestAura §7• §aВключена" : "§bBestAura §7• §cВыключена"
                    ), true);
                }
            }

            if (CONFIG.autoSprint
                    && !BestAura.shouldSuppressSprint()
                    && client.player != null
                    && client.currentScreen == null) {
                if (client.options.forwardKey.isPressed()
                        && !client.player.isSneaking()
                        && !client.player.horizontalCollision
                        && !client.player.isUsingItem()) {
                    client.player.setSprinting(true);
                }
            }

            TargetTracker.tick(client);
            BestAura.tick(client);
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