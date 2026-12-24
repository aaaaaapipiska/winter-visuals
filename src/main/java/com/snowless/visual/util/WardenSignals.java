package com.snowless.visual.util;

import java.util.Locale;
import java.util.regex.*;

final class WardenSignals {
    private static final Pattern TIME = Pattern.compile("(?<!\\d)(?:(\\d{1,2}):(\\d{2})(?!\\d)|(\\d{1,3})\\s*(?:сек|[сs](?!\\p{L})))");
    private static final Pattern FORMAT = Pattern.compile("§.");
    static String clean(String s) {
        return FORMAT.matcher(s).replaceAll("").toLowerCase(Locale.ROOT).replace('ё','е').trim();
    }
    static int seconds(String line) {
        Matcher m = TIME.matcher(line);
        if (!m.find()) return -1;
        if (m.group(2)!=null && Integer.parseInt(m.group(2))>=60) return -1;
        return m.group(1) == null ? Integer.parseInt(m.group(3))
                : Integer.parseInt(m.group(1))*60 + Integer.parseInt(m.group(2));
    }
    static boolean pvp(String s) {
        return s.contains("пвп") || s.contains("pvp") || s.contains("режим боя");
    }
    static boolean ended(String s) {
        return s.contains("закончил") || s.contains("заверш") || s.contains("вышли из")
                || s.contains("отключен") || s.contains("истек");
    }
    static boolean command(String s) {
        return s != null && s.matches("/[\\p{L}\\d_:-]+(?: [\\p{L}\\d_.:-]+)*") && s.length() <= 255;
    }
    static int containerSlot(int rows,int inventoryIndex) {
        return rows*9+(inventoryIndex+27)%36;
    }

    static boolean ready(int age,int sinceTimer,int remaining,boolean hadTimer,boolean near) {
        if (age<10 || sinceTimer<8) return false;
        return hadTimer ? remaining<=0 : near && age>=15 && sinceTimer>=15;
    }

    static int combatDeadline(int now,int current,int seconds) {
        int delay=seconds<0 ? 32 : Math.min(300,seconds)+1;
        return Math.max(current,now+20*delay);
    }

    static String advice(int hp,int room,int invisible,int reserve,boolean fighting) {
        if (hp<=4) return "Опасно · мало HP";
        if (fighting) return "PvP · не телепортируйся";
        if (room==0) return "Разгрузи инвентарь";
        if (invisible<=0) return "Нет невидимости";
        if (invisible<=reserve*20) return "Пора на базу";
        if (room<=2) return "Мало места";
        return "Следи за таймером";
    }

    private WardenSignals() {}
}
