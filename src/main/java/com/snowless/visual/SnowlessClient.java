package com.snowless.visual;

import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.BlockOverlayRenderer;
import com.snowless.visual.render.ChinaHatRenderer;
import com.snowless.visual.render.CosmeticsRenderer;
import com.snowless.visual.render.CrystalParticleRenderer;
import com.snowless.visual.render.CustomSkyRenderer;
import com.snowless.visual.render.EnderPearlRenderer;
import com.snowless.visual.render.KillEffectRenderer;
import com.snowless.visual.render.LandingWaveRenderer;
import com.snowless.visual.render.TargetEspRenderer;
import com.snowless.visual.render.TrailRenderer;
import com.snowless.visual.ui.ClickGuiScreen;
import com.snowless.visual.ui.HudRenderer;
import com.snowless.visual.util.HitColorTracker;
import com.snowless.visual.util.InspectCamera;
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
    private static KeyBinding inspectKey;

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

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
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
            if (CONFIG.autoSprint && client.player != null && client.currentScreen == null) {
                if (client.options.forwardKey.isPressed()
                        && !client.player.isSneaking()
                        && !client.player.horizontalCollision
                        && !client.player.isUsingItem()) {
                    client.player.setSprinting(true);
                }
            }
            InspectCamera.tick(client);
            TargetTracker.tick(client);
            KillEffectRenderer.tick(client);
            LandingWaveRenderer.tick(client);
            CrystalParticleRenderer.tick(client);
            EnderPearlRenderer.tick(client);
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
            TargetEspRenderer.render(context);
            KillEffectRenderer.render(context);
            ChinaHatRenderer.render(context);
            CosmeticsRenderer.render(context);
            CrystalParticleRenderer.render(context);
        });

        HudRenderCallback.EVENT.register(HudRenderer::render);
    }
}