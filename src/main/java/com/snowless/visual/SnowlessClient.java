package com.snowless.visual;

import com.snowless.visual.config.SnowlessConfig;
import com.snowless.visual.render.BlockOverlayRenderer;
import com.snowless.visual.render.ChinaHatRenderer;
import com.snowless.visual.render.CrystalParticleRenderer;
import com.snowless.visual.render.CustomSkyRenderer;
import com.snowless.visual.render.EnderPearlRenderer;
import com.snowless.visual.render.TargetEspRenderer;
import com.snowless.visual.render.TrailRenderer;
import com.snowless.visual.ui.ClickGuiScreen;
import com.snowless.visual.ui.HudRenderer;
import com.snowless.visual.util.HitColorTracker;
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

    @Override
    public void onInitializeClient() {
        CONFIG = SnowlessConfig.load();

        guiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.snowless.gui",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_SHIFT,
                "category.snowless"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (guiKey.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new ClickGuiScreen());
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
            CrystalParticleRenderer.tick(client);
            EnderPearlRenderer.tick(client);
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient && entity instanceof LivingEntity target) {
                TargetTracker.setTarget(target);
                if (CONFIG.hitColor) {
                    HitColorTracker.markHit(target);
                }
                if (CONFIG.whiteCrystals) {
                    CrystalParticleRenderer.spawnHitBurst(target);
                }
            }
            return ActionResult.PASS;
        });

        // Переливающаяся подсветка блоков при наведении
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register(BlockOverlayRenderer::render);

        // Кастомное зимнее небо
        WorldRenderEvents.BEFORE_ENTITIES.register(CustomSkyRenderer::render);

        // 3D-визуалы поверх мира
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            TrailRenderer.render(context);
            EnderPearlRenderer.render(context);
            TargetEspRenderer.render(context);
            ChinaHatRenderer.render(context);
            CrystalParticleRenderer.render(context);
        });

        // HUD
        HudRenderCallback.EVENT.register(HudRenderer::render);
    }
}