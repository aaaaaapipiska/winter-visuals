package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;

import java.util.ArrayList;
import java.util.List;

public final class OffhandSwapManager {

    public static class SwappableEntry {
        public final int invIndex;      // 0..35 в PlayerInventory.main
        public final int containerSlot; // 36..44 хотбар, 9..35 инвентарь
        public final ItemStack stack;
        public final boolean isTotem;   // true = талисман/тотем, false = сфера (голова)

        SwappableEntry(int invIndex, int containerSlot, ItemStack stack, boolean isTotem) {
            this.invIndex = invIndex;
            this.containerSlot = containerSlot;
            this.stack = stack;
            this.isTotem = isTotem;
        }
    }

    private static int pinnedInvIndex = -1;
    private static long lastAutoSwapMs = 0L;
    private static float equipAnim = 0.0f;
    private static long lastAnimNanos = System.nanoTime();

    private OffhandSwapManager() {}

    public static boolean isSwappable(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.isOf(Items.TOTEM_OF_UNDYING) || stack.isOf(Items.PLAYER_HEAD);
    }

    public static boolean isTotemOrTalisman(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.isOf(Items.TOTEM_OF_UNDYING);
    }

    public static int toContainerSlot(int invIndex) {
        return (invIndex < 9) ? (36 + invIndex) : invIndex;
    }

    // Собирает все талисманы/тотемы и сферы из инвентаря и хотбара
    public static List<SwappableEntry> collectInventoryItems(ClientPlayerEntity player) {
        List<SwappableEntry> list = new ArrayList<>();
        if (player == null) return list;

        for (int i = 0; i < 36; i++) {
            ItemStack st = player.getInventory().getStack(i);
            if (isSwappable(st)) {
                list.add(new SwappableEntry(i, toContainerSlot(i), st.copy(), isTotemOrTalisman(st)));
            }
        }
        return list;
    }

    // Мгновенный свап слота в левую руку (1 пакет, без зависания предмета на курсоре)
    public static boolean swapToOffhand(MinecraftClient client, int containerSlot) {
        if (client == null || client.player == null || client.interactionManager == null) return false;
        if (containerSlot < 9 || containerSlot > 44) return false;

        client.interactionManager.clickSlot(
                client.player.playerScreenHandler.syncId,
                containerSlot,
                40, // 40 = левая рука (offhand) в PlayerInventory
                SlotActionType.SWAP,
                client.player
        );
        triggerEquipAnimation();
        return true;
    }

    // Назначает выбранный талисман в слот Авто-тотема внизу радиального меню
    public static void assignAutoTotem(ClientPlayerEntity player, int invIndex) {
        if (player == null || SnowlessClient.CONFIG == null) return;
        if (invIndex < 0 || invIndex >= 36) return;

        ItemStack st = player.getInventory().getStack(invIndex);
        if (!isTotemOrTalisman(st)) return;

        pinnedInvIndex = invIndex;
        SnowlessClient.CONFIG.preferredTotemName = st.getName().getString();
        SnowlessClient.CONFIG.autoTotem = true;
        SnowlessClient.CONFIG.save();
    }

    public static void clearAutoTotemSelection() {
        pinnedInvIndex = -1;
        if (SnowlessClient.CONFIG != null) {
            SnowlessClient.CONFIG.preferredTotemName = "";
            SnowlessClient.CONFIG.save();
        }
    }

    // Возвращает слот (0..35) талисмана, лежащего в нижнем слоте Авто-тотема
    public static int resolveAutoTotemInvIndex(ClientPlayerEntity player) {
        if (player == null) return -1;
        String pref = SnowlessClient.CONFIG != null ? SnowlessClient.CONFIG.preferredTotemName : "";

        if (pinnedInvIndex >= 0 && pinnedInvIndex < 36) {
            ItemStack pinned = player.getInventory().getStack(pinnedInvIndex);
            if (isTotemOrTalisman(pinned)) {
                if (pref.isEmpty() || pinned.getName().getString().equals(pref)) {
                    return pinnedInvIndex;
                }
            }
        }

        if (pref != null && !pref.isEmpty()) {
            for (int i = 0; i < 36; i++) {
                ItemStack st = player.getInventory().getStack(i);
                if (isTotemOrTalisman(st) && st.getName().getString().equals(pref)) {
                    pinnedInvIndex = i;
                    return i;
                }
            }
        }

        for (int i = 0; i < 36; i++) {
            if (isTotemOrTalisman(player.getInventory().getStack(i))) {
                pinnedInvIndex = i;
                return i;
            }
        }
        return -1;
    }

    public static ItemStack getAutoTotemDisplayStack(ClientPlayerEntity player) {
        int idx = resolveAutoTotemInvIndex(player);
        if (idx >= 0) {
            return player.getInventory().getStack(idx).copy();
        }
        if (player != null && isTotemOrTalisman(player.getOffHandStack())) {
            return player.getOffHandStack().copy();
        }
        return ItemStack.EMPTY;
    }

    public static void tick(MinecraftClient client) {
        checkAutoTotem(client, false);
    }

    public static void onPacketUpdate(MinecraftClient client, boolean afterTotemPop) {
        checkAutoTotem(client, afterTotemPop);
    }

    private static void checkAutoTotem(MinecraftClient client, boolean forceAfterPop) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.autoTotem) return;
        if (client == null || client.player == null || client.world == null || client.interactionManager == null) return;
        if (client.player.isCreative() || client.player.isSpectator() || !client.player.isAlive()) return;

        int reserveInv = resolveAutoTotemInvIndex(client.player);
        if (reserveInv < 0) return;

        ItemStack offhand = client.player.getOffHandStack();
        String pref = SnowlessClient.CONFIG.preferredTotemName;
        boolean hasPreferredInOffhand = isTotemOrTalisman(offhand)
                && (pref == null || pref.isEmpty() || offhand.getName().getString().equals(pref));
        if (hasPreferredInOffhand) return;

        float effHp = client.player.getHealth() + client.player.getAbsorptionAmount();
        float threshold = SnowlessClient.CONFIG.getAutoTotemHealth();
        boolean lowHp = effHp <= threshold;
        boolean lethalFall = SnowlessClient.CONFIG.autoTotemOnFall
                && client.player.fallDistance > 3.5f
                && (effHp - (client.player.fallDistance - 3.0f)) <= 4.0f;
        boolean crystalDanger = effHp <= 12.0f && hasCrystalNearby(client, 5.5);

        if (forceAfterPop || lowHp || lethalFall || crystalDanger) {
            long now = System.currentTimeMillis();
            if (!forceAfterPop && now - lastAutoSwapMs < 110L) return;
            lastAutoSwapMs = now;
            swapToOffhand(client, toContainerSlot(reserveInv));
        }
    }

    private static boolean hasCrystalNearby(MinecraftClient client, double range) {
        double rSq = range * range;
        for (Entity e : client.world.getEntities()) {
            if (e instanceof EndCrystalEntity && e.squaredDistanceTo(client.player) <= rSq) {
                return true;
            }
        }
        return false;
    }

    public static void triggerEquipAnimation() {
        equipAnim = 1.0f;
        lastAnimNanos = System.nanoTime();
    }

    public static float consumeEquipAnimation() {
        if (equipAnim <= 0.001f) {
            equipAnim = 0.0f;
            return 0.0f;
        }
        long now = System.nanoTime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastAnimNanos) / 1_000_000_000f));
        lastAnimNanos = now;
        equipAnim = Math.max(0.0f, equipAnim - dt * 4.8f);
        return equipAnim * equipAnim;
    }
}