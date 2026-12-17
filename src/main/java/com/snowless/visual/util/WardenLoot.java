package com.snowless.visual.util;

import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.*;
import net.minecraft.screen.GenericContainerScreenHandler;

import java.util.ArrayList;
import java.util.List;

final class WardenLoot {
    private final SnowlessConfig c;
    private final List<String> names;
    private final List<ItemStack> original = new ArrayList<>();

    WardenLoot(SnowlessConfig config) {
        c=config;
        names=List.of(WardenSignals.clean(c.wardenNames==null?"":c.wardenNames).split(",")).stream()
                .map(String::trim).filter(s->!s.isEmpty()).toList();
    }

    boolean configured() {
        return c.wardenArmor || c.wardenPotions || c.wardenFood || c.wardenDust || c.wardenTrap
                || c.wardenDisorient || c.wardenAura || !names.isEmpty();
    }

    static boolean invisible(ItemStack s) {
        if (!s.isOf(Items.POTION)) return false;
        var potion=s.get(DataComponentTypes.POTION_CONTENTS);
        if (potion!=null) for (var effect:potion.getEffects())
            if (effect.getEffectType().equals(StatusEffects.INVISIBILITY)) return true;
        return false;
    }

    private boolean wanted(ItemStack s) {
        if (s.isEmpty()) return false;
        if (c.wardenPotions && (s.isOf(Items.POTION) || s.isOf(Items.SPLASH_POTION)
                || s.isOf(Items.LINGERING_POTION))) return true;
        if (c.wardenArmor && s.getItem() instanceof ArmorItem) return true;
        if (c.wardenFood && s.contains(DataComponentTypes.FOOD)) return true;
        String name=WardenSignals.clean(s.getName().getString());
        return c.wardenDust && name.contains("явн") && name.contains("пыл")
                || c.wardenDisorient && name.contains("дезориент")
                || c.wardenTrap && (name.contains("трапк") || name.contains("ловушк"))
                || c.wardenAura && name.contains("бож") && name.contains("аур")
                || names.stream().anyMatch(name::contains);
    }

    void snapshot(PlayerInventory inv) {
        original.clear();
        for (int i=0;i<36;i++) {
            ItemStack s=inv.getStack(i);
            if (!s.isEmpty()) original.add(s.copy());
        }
    }

    private int surplus(PlayerInventory inv, ItemStack s) {
        int n=0;
        for(int i=0;i<36;i++) {
            ItemStack item=inv.getStack(i);
            if (ItemStack.areItemsAndComponentsEqual(item,s)) n+=item.getCount();
        }
        for(ItemStack item:original)
            if (ItemStack.areItemsAndComponentsEqual(item,s)) n-=item.getCount();
        return n;
    }

    boolean personal(ItemStack s) {
        return original.stream().anyMatch(old -> ItemStack.areItemsAndComponentsEqual(old,s));
    }

    private boolean cargo(ItemStack s) {
        return wanted(s) || s.isOf(Items.GLASS_BOTTLE);
    }

    boolean needsStorage(PlayerInventory inv) {
        for(int i=0;i<36;i++) {
            ItemStack s=inv.getStack(i);
            if (cargo(s) && surplus(inv,s)>0) return true;
        }
        return false;
    }

    // Only shift-click whole stacks. Keep mixed stacks in inventory instead of moving personal supplies.
    int transferSlot(GenericContainerScreenHandler h,PlayerInventory inv,boolean store,boolean supply) {
        int size=h.getRows()*9;
        if (!store) {
            for(int i=0;i<size;i++) {
                ItemStack s=h.getSlot(i).getStack();
                if (supply ? invisible(s) && s.getCount()==1 : wanted(s)) return i;
            }
        } else {
            for(int i=size;i<size+36;i++) {
                ItemStack s=h.getSlot(i).getStack();
                if (!cargo(s) || surplus(inv,s)<s.getCount()) continue;
                for(int j=0;j<size;j++) {
                    var dest=h.getSlot(j);
                    if (dest.canInsert(s) && (!dest.hasStack() ||
                            ItemStack.areItemsAndComponentsEqual(dest.getStack(),s)
                                    && dest.getStack().getCount()<dest.getMaxItemCount(s))) return i;
                }
            }
        }
        return -1;
    }
}
