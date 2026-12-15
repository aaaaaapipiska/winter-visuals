package com.snowless.visual.util;

import com.snowless.visual.ui.Lang;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.entry.RegistryEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class TargetIntelTracker {

    public static class CooldownEntry {
        public final String key;
        public final String labelRu;
        public final String labelEn;
        public final ItemStack icon;
        public final long startMs;
        public final long endMs;
        public final int accentRgb;

        public CooldownEntry(String key, String labelRu, String labelEn, ItemStack icon, long durationMs, int accentRgb) {
            this.key = key;
            this.labelRu = labelRu;
            this.labelEn = labelEn;
            this.icon = icon.copy();
            this.icon.setCount(1);
            this.startMs = System.currentTimeMillis();
            this.endMs = this.startMs + durationMs;
            this.accentRgb = accentRgb;
        }

        public String getLabel() {
            return Lang.tr(labelRu, labelEn);
        }

        public float getRemainingSeconds(long now) {
            return Math.max(0.0f, (endMs - now) / 1000.0f);
        }

        public float getProgress(long now) {
            long total = Math.max(1L, endMs - startMs);
            return Math.max(0.0f, Math.min(1.0f, (float) (endMs - now) / (float) total));
        }
    }

    private static class PlayerIntel {
        final Map<String, CooldownEntry> cooldowns = new LinkedHashMap<>();
        final LinkedHashMap<String, ItemStack> spottedItems = new LinkedHashMap<>();

        ItemStack lastUsingItem = ItemStack.EMPTY;
        int usingTicks = 0;

        ItemStack lastMain = ItemStack.EMPTY;
        ItemStack lastOff = ItemStack.EMPTY;
        // Ссылки на последние увиденные стаки: новый стак у чужого игрока появляется только
        // с пакетом экипировки от сервера, так что пока ссылка та же — ничего не изменилось
        ItemStack mainRef = null;
        ItemStack offRef = null;
        boolean prevSwinging = false;
        long lastTriggerMs = 0L;
        long lastSeenMs = System.currentTimeMillis();
    }

    // Длительности КД под FunTime PvP (в миллисекундах)
    private static final long CD_ENCHANTED_APPLE_MS = 60_000L;
    private static final long CD_GOLDEN_APPLE_MS    = 5_000L;
    private static final long CD_CHORUS_MS          = 15_000L;
    private static final long CD_PEARL_MS           = 15_000L;
    private static final long CD_POTION_MS          = 12_000L;
    private static final long CD_SNOWBALL_MS        = 30_000L;
    private static final long CD_TRAPKA_MS          = 60_000L;
    private static final long CD_PLAST_MS           = 60_000L;
    private static final long CD_DISORIENT_MS       = 60_000L;
    private static final long CD_DUST_MS            = 60_000L;
    private static final long CD_GOD_AURA_MS        = 60_000L;
    private static final long CD_TORNADO_MS         = 60_000L;

    private static final Map<UUID, PlayerIntel> INTEL_MAP = new HashMap<>();
    private static final Set<Integer> SEEN_PROJECTILES = new HashSet<>();
    private static Object lastWorldRef = null;

    private static LivingEntity lastTrackedTarget = null;
    private static long lastTargetSeenMs = 0L;

    private TargetIntelTracker() {}

    public static LivingEntity getInspectTarget() {
        LivingEntity active = TargetTracker.getTarget();
        long now = System.currentTimeMillis();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            lastTrackedTarget = active;
            lastTargetSeenMs = now;
            return active;
        }
        if (lastTrackedTarget != null && !lastTrackedTarget.isRemoved() && now - lastTargetSeenMs <= 20_000L) {
            return lastTrackedTarget;
        }
        return null;
    }

    public static void tick(MinecraftClient client) {
        if (client == null || client.world == null || client.player == null) {
            INTEL_MAP.clear();
            SEEN_PROJECTILES.clear();
            lastTrackedTarget = null;
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            INTEL_MAP.clear();
            SEEN_PROJECTILES.clear();
            lastTrackedTarget = null;
        }

        long now = System.currentTimeMillis();
        LivingEntity active = TargetTracker.getTarget();
        if (active != null && active.isAlive() && !active.isRemoved()) {
            lastTrackedTarget = active;
            lastTargetSeenMs = now;
        }

        // 1. Отслеживаем всех игроков поблизости (броня, руки, еда, FunTime-расходники)
        for (PlayerEntity p : client.world.getPlayers()) {
            if (p == client.player || !p.isAlive() || p.isSpectator()) continue;
            if (p.squaredDistanceTo(client.player) > 28.0 * 28.0) continue;

            PlayerIntel intel = INTEL_MAP.computeIfAbsent(p.getUuid(), u -> new PlayerIntel());
            intel.lastSeenMs = now;

            ItemStack main = p.getMainHandStack();
            ItemStack off = p.getOffHandStack();

            boolean mainChanged = main != intel.mainRef;
            boolean offChanged = off != intel.offRef;
            // Запоминаем все уникальные предметы, которые цель брала в руки (только при смене)
            if (mainChanged) recordSpotted(intel, main);
            if (offChanged) recordSpotted(intel, off);

            // Детект окончания еды / питья (чарка, гепл, хорус, питьевое зелье)
            if (p.isUsingItem()) {
                ItemStack using = p.getActiveItem();
                if (!using.isEmpty()) {
                    if (intel.lastUsingItem.isEmpty() || !using.isOf(intel.lastUsingItem.getItem())) {
                        intel.lastUsingItem = using.copy();
                        intel.usingTicks = 1;
                    } else {
                        intel.usingTicks++;
                    }
                }
            } else if (!intel.lastUsingItem.isEmpty()) {
                if (intel.usingTicks >= 22) {
                    triggerConsumableCooldown(intel, intel.lastUsingItem);
                }
                intel.lastUsingItem = ItemStack.EMPTY;
                intel.usingTicks = 0;
            }

            // Детект срабатывания FunTime-предметов (трапка, пласт, дезориентация, явная пыль, божья аура, смерч)
            boolean swingStart = p.handSwinging && !intel.prevSwinging;
            intel.prevSwinging = p.handSwinging;

            boolean mainUsed = mainChanged && detectCountDrop(intel.lastMain, main);
            boolean offUsed = offChanged && detectCountDrop(intel.lastOff, off);

            if (mainUsed) {
                triggerSpecialItemCooldown(intel, intel.lastMain, now);
            } else if (offUsed) {
                triggerSpecialItemCooldown(intel, intel.lastOff, now);
            } else if (swingStart && now - intel.lastTriggerMs > 350L) {
                if (isSpecialAbilityItem(main)) {
                    triggerSpecialItemCooldown(intel, main, now);
                } else if (isSpecialAbilityItem(off)) {
                    triggerSpecialItemCooldown(intel, off, now);
                }
            }

            // Копии — только когда стак сменился (раньше 2 копии на игрока каждый тик)
            if (mainChanged) { intel.lastMain = main.copy(); intel.mainRef = main; }
            if (offChanged) { intel.lastOff = off.copy(); intel.offRef = off; }

            // Чистим истёкшие КД
            intel.cooldowns.values().removeIf(cd -> cd.endMs <= now);
        }

        // 2. Детект брошенных снарядов (пёрл, взрывное зелье, снежок / снежок-заморозка)
        for (Entity e : client.world.getEntities()) {
            if (!(e instanceof ThrownItemEntity thrown)) continue;
            if (thrown.age > 3 || !SEEN_PROJECTILES.add(thrown.getId())) continue;

            PlayerEntity thrower = resolveThrower(client, thrown);
            if (thrower == null || thrower == client.player) continue;

            PlayerIntel intel = INTEL_MAP.computeIfAbsent(thrower.getUuid(), u -> new PlayerIntel());
            ItemStack st = thrown.getStack();
            recordSpotted(intel, st);
            triggerThrownCooldown(intel, st);
        }

        if (SEEN_PROJECTILES.size() > 512) {
            SEEN_PROJECTILES.clear();
        }

        // Чистим давно ушедших игроков
        INTEL_MAP.entrySet().removeIf(entry -> {
            PlayerIntel pi = entry.getValue();
            pi.cooldowns.values().removeIf(cd -> cd.endMs <= now);
            return now - pi.lastSeenMs > 180_000L && pi.cooldowns.isEmpty();
        });
    }

    private static PlayerEntity resolveThrower(MinecraftClient client, ThrownItemEntity thrown) {
        Entity owner = thrown.getOwner();
        if (owner instanceof PlayerEntity p) {
            return p;
        }
        PlayerEntity nearest = null;
        double bestSq = 2.6 * 2.6;
        for (PlayerEntity p : client.world.getPlayers()) {
            if (p == client.player || !p.isAlive()) continue;
            double dSq = p.getEyePos().squaredDistanceTo(thrown.getPos());
            if (dSq < bestSq) {
                bestSq = dSq;
                nearest = p;
            }
        }
        return nearest;
    }

    private static boolean detectCountDrop(ItemStack prev, ItemStack cur) {
        if (prev == null || prev.isEmpty()) return false;
        if (!isSpecialAbilityItem(prev) && !isConsumableTriggerItem(prev)) return false;
        if (cur == null || cur.isEmpty()) return prev.getCount() == 1;
        return cur.isOf(prev.getItem()) && cur.getCount() < prev.getCount();
    }

    private static boolean isConsumableTriggerItem(ItemStack st) {
        return st.isOf(Items.ENCHANTED_GOLDEN_APPLE)
                || st.isOf(Items.GOLDEN_APPLE)
                || st.isOf(Items.CHORUS_FRUIT)
                || st.isOf(Items.POTION);
    }

    private static boolean isSpecialAbilityItem(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        return st.isOf(Items.NETHERITE_SCRAP)
                || st.isOf(Items.DRIED_KELP)
                || st.isOf(Items.ENDER_EYE)
                || st.isOf(Items.SUGAR)
                || st.isOf(Items.PHANTOM_MEMBRANE)
                || st.isOf(Items.FIRE_CHARGE);
    }

    private static void triggerConsumableCooldown(PlayerIntel intel, ItemStack st) {
        if (st.isOf(Items.ENCHANTED_GOLDEN_APPLE)) {
            putCd(intel, "god_apple", "Чарка", "God Apple", st, CD_ENCHANTED_APPLE_MS, 0xFF55E0);
        } else if (st.isOf(Items.GOLDEN_APPLE)) {
            putCd(intel, "gapple", "Яблоко", "GApple", st, CD_GOLDEN_APPLE_MS, 0xFFD048);
        } else if (st.isOf(Items.CHORUS_FRUIT)) {
            putCd(intel, "chorus", "Хорус", "Chorus", st, CD_CHORUS_MS, 0xB86BFF);
        } else if (st.isOf(Items.POTION)) {
            putCd(intel, "potion", "Зелье", "Potion", st, CD_POTION_MS, 0xFF5277);
        }
    }

    private static void triggerThrownCooldown(PlayerIntel intel, ItemStack st) {
        if (st.isOf(Items.ENDER_PEARL)) {
            putCd(intel, "pearl", "Пёрл", "Pearl", st, CD_PEARL_MS, 0x45E5FF);
        } else if (st.isOf(Items.SNOWBALL)) {
            putCd(intel, "snowball", "Снежок", "Snowball", st, CD_SNOWBALL_MS, 0x9EE8FF);
        } else if (st.isOf(Items.SPLASH_POTION) || st.isOf(Items.LINGERING_POTION)) {
            putCd(intel, "potion", "Зелье", "Potion", st, CD_POTION_MS, 0xFF5277);
        }
    }

    private static void triggerSpecialItemCooldown(PlayerIntel intel, ItemStack st, long now) {
        intel.lastTriggerMs = now;
        if (isConsumableTriggerItem(st)) {
            triggerConsumableCooldown(intel, st);
            return;
        }
        if (st.isOf(Items.NETHERITE_SCRAP)) {
            putCd(intel, "trapka", "Трапка", "Trapka", st, CD_TRAPKA_MS, 0xFF7744);
        } else if (st.isOf(Items.DRIED_KELP)) {
            putCd(intel, "plast", "Пласт", "Plast", st, CD_PLAST_MS, 0x5CE68A);
        } else if (st.isOf(Items.ENDER_EYE)) {
            putCd(intel, "disorient", "Дезор", "Disorient", st, CD_DISORIENT_MS, 0xA86BFF);
        } else if (st.isOf(Items.SUGAR)) {
            putCd(intel, "dust", "Пыль", "Dust", st, CD_DUST_MS, 0xE8F4FF);
        } else if (st.isOf(Items.PHANTOM_MEMBRANE)) {
            putCd(intel, "aura", "Аура", "God Aura", st, CD_GOD_AURA_MS, 0xFFDE59);
        } else if (st.isOf(Items.FIRE_CHARGE)) {
            putCd(intel, "tornado", "Смерч", "Tornado", st, CD_TORNADO_MS, 0xFF5C33);
        }
    }

    private static void putCd(PlayerIntel intel, String key, String ru, String en, ItemStack icon, long durMs, int rgb) {
        intel.cooldowns.put(key, new CooldownEntry(key, ru, en, icon, durMs, rgb));
    }

    private static void recordSpotted(PlayerIntel intel, ItemStack st) {
        if (st == null || st.isEmpty()) return;
        String id = st.getItem().toString() + "|" + st.getName().getString();
        intel.spottedItems.put(id, st.copy());
        if (intel.spottedItems.size() > 27) {
            String firstKey = intel.spottedItems.keySet().iterator().next();
            intel.spottedItems.remove(firstKey);
        }
    }

    public static List<CooldownEntry> getActiveCooldowns(LivingEntity target) {
        if (target == null) return List.of();
        PlayerIntel intel = INTEL_MAP.get(target.getUuid());
        if (intel == null || intel.cooldowns.isEmpty()) return List.of();
        long now = System.currentTimeMillis();
        List<CooldownEntry> out = new ArrayList<>();
        for (CooldownEntry cd : intel.cooldowns.values()) {
            if (cd.endMs > now) out.add(cd);
        }
        out.sort(Comparator.comparingLong(a -> a.endMs));
        return out;
    }

    public static List<ItemStack> getSpottedItems(LivingEntity target) {
        if (target == null) return List.of();
        PlayerIntel intel = INTEL_MAP.get(target.getUuid());
        if (intel == null || intel.spottedItems.isEmpty()) return List.of();
        return new ArrayList<>(intel.spottedItems.values());
    }

    public static int getDurabilityPercent(ItemStack st) {
        if (st == null || st.isEmpty() || !st.isDamageable()) return -1;
        int max = st.getMaxDamage();
        if (max <= 0) return -1;
        int rem = Math.max(0, max - st.getDamage());
        return Math.max(0, Math.min(100, Math.round((rem * 100.0f) / max)));
    }

    public static int getDurabilityColor(int pct) {
        if (pct >= 65) return 0x62E884;
        if (pct >= 30) return 0xFFD048;
        return 0xFF4D5E;
    }

    public static boolean hasAnyArmor(LivingEntity entity) {
        if (entity == null) return false;
        return !entity.getEquippedStack(EquipmentSlot.HEAD).isEmpty()
                || !entity.getEquippedStack(EquipmentSlot.CHEST).isEmpty()
                || !entity.getEquippedStack(EquipmentSlot.LEGS).isEmpty()
                || !entity.getEquippedStack(EquipmentSlot.FEET).isEmpty();
    }

    // Компактные названия зачарований для отображения прямо в меню брони
    public static List<String> getShortEnchants(ItemStack st) {
        List<String> out = new ArrayList<>();
        if (st == null || st.isEmpty()) return out;
        ItemEnchantmentsComponent ench = st.get(DataComponentTypes.ENCHANTMENTS);
        if (ench == null || ench.isEmpty()) return out;

        for (RegistryEntry<Enchantment> entry : ench.getEnchantments()) {
            int lvl = ench.getLevel(entry);
            String path = entry.getKey().map(k -> k.getValue().getPath()).orElse("");
            String shortName = mapEnchantShort(path);
            String roman = toRoman(lvl);
            out.add(roman.isEmpty() ? shortName : (shortName + " " + roman));
        }
        return out;
    }

    private static String mapEnchantShort(String path) {
        return switch (path) {
            case "protection" -> Lang.tr("Защ", "Prot");
            case "fire_protection" -> Lang.tr("ОгнЗащ", "FProt");
            case "blast_protection" -> Lang.tr("ВзрЗащ", "BProt");
            case "projectile_protection" -> Lang.tr("СнЗащ", "PProt");
            case "feather_falling" -> Lang.tr("Нев", "FF");
            case "respiration" -> Lang.tr("Подв", "Resp");
            case "aqua_affinity" -> Lang.tr("Аква", "Aqua");
            case "thorns" -> Lang.tr("Шипы", "Thrn");
            case "depth_strider" -> Lang.tr("Стр", "Depth");
            case "frost_walker" -> Lang.tr("Лёд", "Frost");
            case "soul_speed" -> Lang.tr("Душ", "Soul");
            case "swift_sneak" -> Lang.tr("Прок", "Snk");
            case "unbreaking" -> Lang.tr("Проч", "Unb");
            case "mending" -> Lang.tr("Поч", "Mend");
            case "sharpness" -> Lang.tr("Остр", "Shrp");
            case "smite" -> Lang.tr("Неб", "Smite");
            case "fire_aspect" -> Lang.tr("Заг", "Fire");
            case "knockback" -> Lang.tr("Отд", "KB");
            case "sweeping_edge" -> Lang.tr("Лезв", "Swp");
            case "looting" -> Lang.tr("Доб", "Loot");
            case "efficiency" -> Lang.tr("Эфф", "Eff");
            case "silk_touch" -> Lang.tr("Шёлк", "Silk");
            case "fortune" -> Lang.tr("Удч", "Fort");
            case "power" -> Lang.tr("Сила", "Pwr");
            case "punch" -> Lang.tr("Отбр", "Pnch");
            case "flame" -> Lang.tr("Гор", "Flm");
            case "infinity" -> Lang.tr("Беск", "Inf");
            case "quick_charge" -> Lang.tr("БЗар", "QChg");
            case "multishot" -> Lang.tr("Трой", "Mult");
            case "piercing" -> Lang.tr("Прон", "Prc");
            case "vanishing_curse" -> Lang.tr("Утр", "Van");
            case "binding_curse" -> Lang.tr("Несн", "Bind");
            default -> {
                if (path.isEmpty()) yield "?";
                String clean = path.replace("_", " ");
                yield clean.length() > 5 ? clean.substring(0, 5) : clean.toUpperCase(Locale.ROOT);
            }
        };
    }

    private static String toRoman(int lvl) {
        return switch (lvl) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> lvl <= 0 ? "" : String.valueOf(lvl);
        };
    }
}