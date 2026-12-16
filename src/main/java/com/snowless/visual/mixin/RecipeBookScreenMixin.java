package com.snowless.visual.mixin;

import com.snowless.visual.ui.InvPanel;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.ingame.RecipeBookScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RecipeBookScreen.class)
public abstract class RecipeBookScreenMixin {
    @Inject(method = "addRecipeBook", at = @At("HEAD"), cancellable = true)
    private void snowless$skipRecipeControls(CallbackInfo ci) {
        if ((Object) this instanceof InventoryScreen && InvPanel.enabled()) ci.cancel();
    }
}
