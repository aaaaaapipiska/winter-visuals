package com.snowless.visual.mixin;

import com.snowless.visual.ui.GlassUi;
import net.minecraft.client.font.BakedGlyph;
import net.minecraft.client.font.FontStorage;
import net.minecraft.client.font.GlyphAtlasTexture;
import net.minecraft.client.font.RenderableGlyph;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Текстура глифов интерфейсного шрифта — со сглаживанием (linear). Глифы запекаются крупнее,
 * чем рисуются, и при выборке «ближайшим пикселем» буквы рябят и рвутся. Ванильный пиксельный
 * шрифт не трогаем — ему нужна именно чёткая выборка.
 */
@Mixin(FontStorage.class)
public abstract class FontStorageMixin {
    @Shadow @Final private Identifier id;
    @Shadow @Final private List<GlyphAtlasTexture> glyphAtlases;

    @Inject(method = "bake(Lnet/minecraft/client/font/RenderableGlyph;)Lnet/minecraft/client/font/BakedGlyph;", at = @At("RETURN"))
    private void snowless$smoothAtlas(RenderableGlyph glyph, CallbackInfoReturnable<BakedGlyph> cir) {
        if (!GlassUi.UI_FONT.equals(this.id)) return;
        for (GlyphAtlasTexture atlas : this.glyphAtlases) atlas.setFilter(true, false);
    }
}
