package com.snowless.visual.config;

public final class ParticleProfile {
    public static final int WORLD=0, TRAIL=1, HIT=2, KILL=3, LAND=4, ARROW=5, PEARL=6, COUNT=7;
    public static final String[] SOURCES={"Мир","Тропа","Удар","Убийство","Приземление","Стрела","Перл"};
    public static final String[] SHAPES={"Снежинка","Звезда","Сердце","Лепесток","PNG"};
    public static final String[] MOVES={"Спираль","Падение","Парение","Разлёт"};
    public static final String[] COLORS={"Один цвет","Градиент","Палитра"};
    private static final String[] IDS={"world","trail","hit","kill","land","arrow","pearl"};
    public boolean enabled, collision;
    public String png="";
    public int shape, motion, colorMode=1, limit=48, distance=18;
    public int first=0xfffcfcff, second=0xffa4caff, third=0xffffa7cd;
    public float size=.09f, speed=1, gravity, wind=.2f, fadeIn=.12f, hold=.65f, fadeOut=.55f;
    public float glowSize=2.2f, glow=.24f, pulse=.35f;

    public ParticleProfile() {}
    public ParticleProfile(int source) {
        motion=source==WORLD?1:source==TRAIL?2:3;
        shape=source==WORLD?0:1;
        if(source==WORLD) { hold=5; fadeIn=.65f; fadeOut=1; }
    }

    public static String key(SnowlessConfig c,int source) {
        return IDS[source]+switch(source) {
            case WORLD -> c.getParticleStyle();
            case TRAIL -> c.getTrailMode();
            case HIT -> c.getHitEffectStyle();
            case KILL -> c.getKillEffectStyle();
            default -> 0;
        };
    }

    public static boolean active(SnowlessConfig c,int source) {
        return switch(source) {
            case WORLD -> c.whiteCrystals;
            case TRAIL -> c.playerTrail;
            case HIT -> c.hitEffect;
            case KILL -> c.killEffect;
            case LAND -> c.landingWave;
            case ARROW -> c.arrowSmokeTrail;
            default -> c.pearlTrails;
        };
    }

    public static void activate(SnowlessConfig c,int source) {
        switch(source) {
            case WORLD -> c.whiteCrystals=true;
            case TRAIL -> c.playerTrail=true;
            case HIT -> c.hitEffect=true;
            case KILL -> c.killEffect=true;
            case LAND -> c.landingWave=true;
            case ARROW -> c.arrowSmokeTrail=true;
            case PEARL -> c.pearlTrails=true;
        }
    }
}
