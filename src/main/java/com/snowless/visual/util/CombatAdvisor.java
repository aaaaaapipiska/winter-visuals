package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.ui.Lang;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

public final class CombatAdvisor {
    public static class Suggestion {
        public final ItemStack stack;
        public final String tag;
        public final String slotLabel;
        public final int accentRgb;

        public Suggestion(ItemStack stack, String tag, String slotLabel, int accentRgb) {
            this.stack = stack;
            this.tag = tag;
            this.slotLabel = slotLabel;
            this.accentRgb = accentRgb;
        }
    }

    private static class DamageEvent {
        final long timeMs;
        final float amount;
        DamageEvent(long timeMs, float amount) { this.timeMs = timeMs; this.amount = amount; }
    }

    private static final Deque<DamageEvent> DAMAGE_LOG = new ArrayDeque<>(16);
    private static float prevEffectiveHp = -1f;
    private static long lastDamageMs = 0L;

    private static Suggestion healSuggestion = null;
    private static Suggestion swapSuggestion = null;

    private CombatAdvisor() {}

    public static Suggestion getHealSuggestion() { return healSuggestion; }
    public static Suggestion getSwapSuggestion() { return swapSuggestion; }
    public static boolean hasAnySuggestion() { return healSuggestion != null || swapSuggestion != null; }

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.hudAdvisor) {
            healSuggestion = null;
            swapSuggestion = null;
            return;
        }
        if (client == null || client.player == null || client.world == null) {
            healSuggestion = null;
            swapSuggestion = null;
            DAMAGE_LOG.clear();
            prevEffectiveHp = -1f;
            return;
        }

        ClientPlayerEntity player = client.player;
        long now = System.currentTimeMillis();

        // Учёт входящего урона за последние 3 секунды (детект бурста)
        float curEhp = player.getHealth() + player.getAbsorptionAmount();
        if (prevEffectiveHp > 0f && curEhp < prevEffectiveHp - 0.35f) {
            DAMAGE_LOG.addLast(new DamageEvent(now, prevEffectiveHp - curEhp));
            lastDamageMs = now;
        }
        prevEffectiveHp = curEhp;
        while (!DAMAGE_LOG.isEmpty() && now - DAMAGE_LOG.peekFirst().timeMs > 3000L) {
            DAMAGE_LOG.removeFirst();
        }
        float recentDmg = 0f;
        for (DamageEvent de : DAMAGE_LOG) recentDmg += de.amount;

        // Контекст боя: активная цель или ближайшие игроки в радиусе 9 блоков
        LivingEntity target = TargetTracker.getTarget();
        if (target != null && (!target.isAlive() || target.isRemoved() || player.distanceTo(target) > 12.0f)) {
            target = null;
        }
        int nearbyEnemies = 0;
        for (PlayerEntity other : client.world.getPlayers()) {
            if (other == player || !other.isAlive() || other.isCreative() || other.isSpectator()) continue;
            if (player.distanceTo(other) <= 9.0f) {
                nearbyEnemies++;
                if (target == null) target = other;
            }
        }
        boolean inCombat = target != null || (now - lastDamageMs < 6500L) || nearbyEnemies > 0;

        healSuggestion = computeHealSuggestion(player, inCombat, recentDmg);
        swapSuggestion = computeSwapSuggestion(player, target, nearbyEnemies, inCombat, recentDmg);
    }

    // ==================== 1. УМНАЯ РЕКОМЕНДАЦИЯ ПО ХИЛУ ====================
    private static Suggestion computeHealSuggestion(ClientPlayerEntity p, boolean inCombat, float recentDmg) {
        float hp = p.getHealth();
        float maxHp = Math.max(20.0f, p.getMaxHealth());
        float abs = p.getAbsorptionAmount();
        int food = p.getHungerManager().getFoodLevel();
        float sat = p.getHungerManager().getSaturationLevel();

        boolean hasRegen = p.hasStatusEffect(StatusEffects.REGENERATION);
        boolean onFireDanger = p.isOnFire() && !p.hasStatusEffect(StatusEffects.FIRE_RESISTANCE);

        // Полное ХП и полный голод -> ничего не показываем
        if (hp >= maxHp - 1.0f && food >= 19 && !onFireDanger) {
            return null;
        }

        // Поиск лучших доступных (не на КД) хил-предметов в инвентаре (приоритет хотбару 0..8)
        int healPotSlot = -1, regenPotSlot = -1, charSlot = -1, gapSlot = -1, foodSlot = -1, escSlot = -1;
        float bestFoodVal = -1f;
        int bestHealAmp = -1;

        for (int s = 0; s < 36; s++) {
            ItemStack st = p.getInventory().getStack(s);
            if (st.isEmpty() || isOnCooldown(p, st)) continue;
            boolean hotbar = s < 9;

            if (st.isOf(Items.ENCHANTED_GOLDEN_APPLE)) {
                if (charSlot < 0 || (hotbar && charSlot >= 9)) charSlot = s;
            } else if (st.isOf(Items.GOLDEN_APPLE)) {
                if (gapSlot < 0 || (hotbar && gapSlot >= 9)) gapSlot = s;
            } else if (st.isOf(Items.SPLASH_POTION) || st.isOf(Items.POTION) || st.isOf(Items.LINGERING_POTION)) {
                PotionContentsComponent pc = st.get(DataComponentTypes.POTION_CONTENTS);
                String name = getLowerMeta(st);
                int hAmp = getEffectAmp(pc, StatusEffects.INSTANT_HEALTH);
                if (hAmp >= 0 || name.contains("исцел") || name.contains("медик") || name.contains("хил")) {
                    int score = Math.max(0, hAmp) * 10 + (st.isOf(Items.SPLASH_POTION) ? 6 : 0) + (hotbar ? 4 : 0);
                    if (score > bestHealAmp) {
                        bestHealAmp = score;
                        healPotSlot = s;
                    }
                }
                int rAmp = getEffectAmp(pc, StatusEffects.REGENERATION);
                if (rAmp >= 0 || name.contains("реген")) {
                    if (regenPotSlot < 0 || (hotbar && regenPotSlot >= 9)) regenPotSlot = s;
                }
            } else if (st.isOf(Items.CHORUS_FRUIT) || st.isOf(Items.ENDER_PEARL)) {
                if (escSlot < 0 || (hotbar && escSlot >= 9)) escSlot = s;
            } else if (st.contains(DataComponentTypes.FOOD)) {
                FoodComponent fc = st.get(DataComponentTypes.FOOD);
                if (fc != null && !st.isOf(Items.ROTTEN_FLESH) && !st.isOf(Items.SPIDER_EYE) && !st.isOf(Items.PUFFERFISH)) {
                    float val = fc.saturation() * 2.2f + fc.nutrition() + (st.isOf(Items.GOLDEN_CARROT) ? 8f : 0f) + (hotbar ? 4f : 0f);
                    if (val > bestFoodVal) {
                        bestFoodVal = val;
                        foodSlot = s;
                    }
                }
            }
        }

        // УРОВЕНЬ 1: КРИТИЧЕСКОЕ ХП (<= 7.5 или <= 10.0 под жёстким бурстом без абсорбции)
        boolean critical = hp <= 7.5f || (hp <= 10.0f && recentDmg >= 6.5f && abs < 1.0f);
        if (critical) {
            if (healPotSlot >= 0) {
                return make(p, healPotSlot, Lang.tr("ХИЛ", "HEAL"), 0xFF3855);
            }
            if (charSlot >= 0) {
                return make(p, charSlot, Lang.tr("ЧАРКА", "GOD"), 0xFF4AD4);
            }
            if (gapSlot >= 0) {
                return make(p, gapSlot, Lang.tr("ГЕПЛ", "GAP"), 0xFFCC38);
            }
            if (regenPotSlot >= 0 && !hasRegen) {
                return make(p, regenPotSlot, Lang.tr("РЕГ", "REG"), 0xFF6699);
            }
            if (escSlot >= 0) {
                return make(p, escSlot, Lang.tr("ЛИВ", "ESC"), 0x52E5FF);
            }
            return null;
        }

        // УРОВЕНЬ 2: СРЕДНЯЯ ПРОСАДКА (<= 13.5 ХП, либо горишь без огнестойкости)
        boolean midDanger = hp <= 13.5f || (onFireDanger && hp <= 15.5f) || (inCombat && hp <= 15.0f && recentDmg >= 4.5f);
        if (midDanger) {
            // Если чуть ниже 10.5 и есть взрывное исцеление -> мгновенный хил
            if (hp <= 10.5f && healPotSlot >= 0) {
                return make(p, healPotSlot, Lang.tr("ХИЛ", "HEAL"), 0xFF5266);
            }
            // В обычной просадке 8..14 ХП самый выгодный выбор — гепл (даёт абсорбцию + реген)
            if (gapSlot >= 0 && (abs < 1.0f || hp <= 12.0f)) {
                return make(p, gapSlot, Lang.tr("ГЕПЛ", "GAP"), 0xFFD048);
            }
            if (regenPotSlot >= 0 && !hasRegen && inCombat) {
                return make(p, regenPotSlot, Lang.tr("РЕГ", "REG"), 0xFF70A6);
            }
            if (healPotSlot >= 0 && hp <= 12.5f) {
                return make(p, healPotSlot, Lang.tr("ХИЛ", "HEAL"), 0xFF5266);
            }
            // Еда (золотая морковь), если гепла нет или абсорбция уже висит
            if (foodSlot >= 0 && food < 20) {
                return make(p, foodSlot, Lang.tr("ЕДА", "FOOD"), 0x62E884);
            }
            return null;
        }

        // УРОВЕНЬ 3: МНОГО ХП (> 13.5) — никогда не тратим чарку, аккуратно держим сатурацию морковкой/едой
        if (foodSlot >= 0 && (food <= 17 || (hp < maxHp - 1.5f && food < 20) || (inCombat && sat <= 1.0f && food <= 18))) {
            return make(p, foodSlot, Lang.tr("ЕДА", "FOOD"), 0x62E884);
        }
        // Если голод полный (20), идёт бой, а ХП подсело (13.5..15.5) без регена — гепл или реген
        if (inCombat && hp <= 15.5f && !hasRegen && abs < 1.0f) {
            if (regenPotSlot >= 0) return make(p, regenPotSlot, Lang.tr("РЕГ", "REG"), 0xFF70A6);
            if (gapSlot >= 0) return make(p, gapSlot, Lang.tr("ГЕПЛ", "GAP"), 0xFFD048);
        }

        return null;
    }

    // ==================== 2. УМНАЯ РЕКОМЕНДАЦИЯ СВАПА ТОТЕМА / СФЕРЫ ====================
    private static Suggestion computeSwapSuggestion(ClientPlayerEntity p, LivingEntity target,
                                                    int nearbyEnemies, boolean inCombat, float recentDmg) {
        if (!inCombat && p.getHealth() >= p.getMaxHealth() - 2.0f) {
            return null;
        }

        float hp = p.getHealth();
        float abs = p.getAbsorptionAmount();
        float enemyHp = target != null ? (TargetHealth.health(target) + target.getAbsorptionAmount()) : 20.0f;
        float enemyMax = target != null ? Math.max(20.0f, target.getMaxHealth()) : 20.0f;

        // Определяем тактическую задачу прямо сейчас:
        // 0 = ВПИТ (танковать/выжить), 1 = ДОБИВ (урон), 2 = ЛИВ (скорость/уход)
        int goal;
        if (hp <= 7.0f && nearbyEnemies >= 2 && p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            goal = 2; // уже держим тотем в окружении -> уходим
        } else if (hp <= 11.5f || recentDmg >= 5.5f || (target != null && enemyHp > hp + abs + 5.5f && hp <= 14.0f)) {
            goal = 0; // впитать / не умереть
        } else if (target != null && (enemyHp <= 10.0f || enemyHp / enemyMax <= 0.48f) && hp >= 11.5f) {
            goal = 1; // добить врага
        } else if (nearbyEnemies >= 2 && hp <= 13.0f) {
            goal = 2; // выгодно разорвать дистанцию
        } else {
            return null;
        }

        ItemStack currentOff = p.getOffHandStack();
        boolean mustBeTotem = (goal == 0 && hp <= 9.5f);

        int bestSlot = -1;
        float bestScore = -1f;
        float currentOffScore = scoreOffhandCandidate(currentOff, goal, mustBeTotem, false);

        for (int s = 0; s < 36; s++) {
            ItemStack st = p.getInventory().getStack(s);
            if (!isOffhandArtifact(st)) continue;
            float sc = scoreOffhandCandidate(st, goal, mustBeTotem, s < 9);
            if (sc > bestScore) {
                bestScore = sc;
                bestSlot = s;
            }
        }

        if (bestSlot < 0 || bestScore <= 1.0f) {
            // Если надо ливнуть, а сферы скорости нет — подсказываем пёрл/хорус
            if (goal == 2) {
                for (int s = 0; s < 36; s++) {
                    ItemStack st = p.getInventory().getStack(s);
                    if ((st.isOf(Items.ENDER_PEARL) || st.isOf(Items.CHORUS_FRUIT)) && !isOnCooldown(p, st)) {
                        return make(p, s, Lang.tr("ЛИВ", "ESC"), 0x4CE8FF);
                    }
                }
            }
            return null;
        }

        // Если лучший предмет уже надет в левой руке (или текущий почти такой же хороший) — не спамим
        ItemStack bestStack = p.getInventory().getStack(bestSlot);
        if (isSameArtifact(currentOff, bestStack) || currentOffScore >= bestScore - 2.5f) {
            return null;
        }

        return switch (goal) {
            case 1 -> make(p, bestSlot, Lang.tr("ДОБИВ", "KILL"), 0xFF4D5E);
            case 2 -> make(p, bestSlot, Lang.tr("ЛИВ", "ESC"), 0x4CE8FF);
            default -> make(p, bestSlot, Lang.tr("ВПИТ", "TANK"), 0x4A9BFF);
        };
    }

    private static boolean isOffhandArtifact(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        if (st.isOf(Items.TOTEM_OF_UNDYING) || st.isOf(Items.PLAYER_HEAD)) return true;
        // Дополнительная поддержка кастомных талисманов/артефактов FunTime с атрибутами
        AttributeModifiersComponent am = st.get(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        return am != null && !am.modifiers().isEmpty() && !st.contains(DataComponentTypes.FOOD);
    }

    // Универсальный скоринг FunTime сфер, талисманов и тотемов по атрибутам, названию и лору
    private static float scoreOffhandCandidate(ItemStack st, int goal, boolean mustBeTotem, boolean hotbar) {
        if (!isOffhandArtifact(st)) return -1f;
        boolean isTotem = st.isOf(Items.TOTEM_OF_UNDYING);
        if (mustBeTotem && !isTotem) return -1f;

        String meta = getLowerMeta(st);
        float dmg = 0f, tank = 0f, esc = 0f;

        // 1. Точный разбор реальных атрибутов предмета
        AttributeModifiersComponent am = st.get(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if (am != null) {
            for (AttributeModifiersComponent.Entry e : am.modifiers()) {
                String path = e.attribute().getKey().map(k -> k.getValue().getPath()).orElse("");
                double v = e.modifier().value();
                if (path.contains("attack_damage")) dmg += (float) (v * 6.0);
                else if (path.contains("attack_speed")) dmg += (float) (v * 4.0);
                else if (path.contains("armor") || path.contains("toughness")) tank += (float) (v * 4.5);
                else if (path.contains("max_health")) tank += (float) (v * 3.8);
                else if (path.contains("movement_speed")) esc += (float) (v * 45.0);
            }
        }

        // 2. Разбор названий и лора FunTime сфер/талисманов
        if (containsAny(meta, "крушител", "карател", "андромед", "аполлон", "арес", "стикс", "гран", "урон", "сил")) dmg += 14f;
        if (containsAny(meta, "пандор", "титан", "осирис", "ехидн", "дедал", "гармон", "феникс", "брон", "здоров", "защит", "сопрот")) tank += 14f;
        if (containsAny(meta, "астре", "химер", "гермес", "скорост", "быстр", "ветр")) esc += 15f;

        // Тотем бессмертия всегда ценен для выживания (особенно кастомный талисман-тотем)
        if (isTotem) {
            tank += 18f;
            if (dmg > 0f) dmg += 4f; // талисман с уроном безопаснее сферы при равном уроне
        }

        float base = switch (goal) {
            case 1 -> dmg * 1.4f + (isTotem ? 2.0f : 0.0f);
            case 2 -> esc * 1.5f + (isTotem ? 3.0f : 0.0f);
            default -> tank * 1.4f + (isTotem ? 8.0f : 0.0f);
        };
        if (base <= 0.1f) return -1f;
        return base + (hotbar ? 1.5f : 0.0f);
    }

    private static int getEffectAmp(PotionContentsComponent pc, Object targetEffect) {
        if (pc == null) return -1;
        int best = -1;
        for (StatusEffectInstance inst : pc.getEffects()) {
            if (inst.getEffectType().equals(targetEffect)) {
                best = Math.max(best, inst.getAmplifier());
            }
        }
        return best;
    }

    // ItemStack сравнивается по ссылке, поэтому WeakHashMap работает как кэш «стак → строка»:
    // название с лором собирается один раз на стак, а не каждый тик для всех слотов
    private static final java.util.Map<ItemStack, String> META_CACHE = new java.util.WeakHashMap<>();

    private static String getLowerMeta(ItemStack st) {
        return META_CACHE.computeIfAbsent(st, CombatAdvisor::buildLowerMeta);
    }

    private static String buildLowerMeta(ItemStack st) {
        StringBuilder sb = new StringBuilder();
        sb.append(st.getName().getString()).append(' ');
        LoreComponent lore = st.get(DataComponentTypes.LORE);
        if (lore != null) {
            for (Text line : lore.lines()) {
                sb.append(line.getString()).append(' ');
            }
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private static boolean containsAny(String src, String... keys) {
        for (String k : keys) {
            if (src.contains(k)) return true;
        }
        return false;
    }

    private static boolean isOnCooldown(ClientPlayerEntity p, ItemStack st) {
        return p.getItemCooldownManager().getCooldownProgress(st, 0f) > 0.01f;
    }

    private static boolean isSameArtifact(ItemStack a, ItemStack b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        return a.isOf(b.getItem()) && a.getName().getString().equals(b.getName().getString());
    }

    private static Suggestion make(ClientPlayerEntity p, int slot, String tag, int rgb) {
        ItemStack copy = p.getInventory().getStack(slot).copy();
        String sl = slot < 9 ? String.valueOf(slot + 1) : "E";
        return new Suggestion(copy, tag, sl, rgb);
    }
}