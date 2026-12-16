package com.snowless.visual.mixin;

import com.snowless.visual.ui.InvPanel;
import net.minecraft.client.gui.screen.recipebook.RecipeBookWidget;
import net.minecraft.screen.AbstractRecipeScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RecipeBookWidget.class)
public abstract class RecipeBookWidgetMixin {
    @Shadow @Final protected AbstractRecipeScreenHandler craftingScreenHandler;

    // initialize и update читают это значение до смещения панели и обработки ввода.
    // Сохранённое состояние книги для верстака и обычного инвентаря не меняем.
    @Inject(method = "isGuiOpen", at = @At("HEAD"), cancellable = true)
    private void snowless$hideInventoryRecipes(CallbackInfoReturnable<Boolean> cir) {
        if (craftingScreenHandler instanceof PlayerScreenHandler && InvPanel.enabled()) {
            cir.setReturnValue(false);
        }
    }
}
