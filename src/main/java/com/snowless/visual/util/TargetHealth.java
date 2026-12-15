package com.snowless.visual.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.scoreboard.ReadableScoreboardScore;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardCriterion;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardObjective;

import java.util.Locale;

/**
 * Здоровье цели — только из того, что присылает сервер, без собственных подсчётов урона и регена.
 *
 * Источники по приоритету:
 *  1. Scoreboard со здоровьем (под ником или в табе с «сердечками»). Многие PvP-сервера подменяют
 *     здоровье в метаданных сущности, а настоящее отдают именно так; счёт хранится в клиентском
 *     scoreboard и тогда, когда игрок вне зоны прорисовки — после возвращения HP сразу верное.
 *  2. Метаданные сущности (getHealth) — их сервер шлёт при каждом изменении и при появлении сущности.
 *
 * Счёт в scoreboard целый; если метаданные отличаются от него меньше чем на единицу, берём их
 * ради дробной точности.
 */
public final class TargetHealth {
    private TargetHealth() {}

    public static float health(LivingEntity e) {
        float meta = Math.max(0f, e.getHealth());
        if (!(e instanceof PlayerEntity p)) return meta;
        Integer score = scoreHealth(p);
        if (score == null) return meta;
        float max = Math.max(1f, e.getMaxHealth());
        float s = Math.min(score, max);
        return Math.abs(meta - s) < 1.0f ? meta : s;
    }

    public static float maxHealth(LivingEntity e) {
        return Math.max(1f, e.getMaxHealth());
    }

    private static Integer scoreHealth(PlayerEntity p) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return null;
        Scoreboard sb = mc.world.getScoreboard();
        Integer v = read(sb, sb.getObjectiveForSlot(ScoreboardDisplaySlot.BELOW_NAME), p, false);
        if (v == null) v = read(sb, sb.getObjectiveForSlot(ScoreboardDisplaySlot.LIST), p, true);
        return v;
    }

    private static Integer read(Scoreboard sb, ScoreboardObjective obj, PlayerEntity p, boolean heartsOnly) {
        if (obj == null) return null;
        boolean hearts = obj.getRenderType() == ScoreboardCriterion.RenderType.HEARTS;
        if (heartsOnly ? !hearts : !(hearts || looksLikeHealth(obj))) return null;
        ReadableScoreboardScore s = sb.getScore(p, obj);
        if (s == null) return null;
        int v = s.getScore();
        // Отбрасываем то, что явно не здоровье (проценты, рейтинг и т.п.)
        if (v < 0 || v > p.getMaxHealth() + 2f) return null;
        return v;
    }

    private static boolean looksLikeHealth(ScoreboardObjective obj) {
        String n = obj.getDisplayName().getString().toLowerCase(Locale.ROOT);
        return n.contains("❤") || n.contains("♥") || n.contains("hp") || n.contains("health")
                || n.contains("здоров") || n.contains("хп") || n.contains("жизн");
    }
}
