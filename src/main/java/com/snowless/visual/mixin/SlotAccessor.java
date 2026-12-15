package com.snowless.visual.mixin;

import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Координаты слота в 1.21.4 final — для своей раскладки инвентаря делаем их изменяемыми. */
@Mixin(Slot.class)
public interface SlotAccessor {
    @Mutable
    @Accessor("x")
    void snowless$setX(int x);

    @Mutable
    @Accessor("y")
    void snowless$setY(int y);
}
