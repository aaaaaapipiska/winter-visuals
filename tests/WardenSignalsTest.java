package com.snowless.visual.util;

// Compile alongside WardenSignals.java and run with java -ea.
public final class WardenSignalsTest {
    public static void main(String[] args) {
        assert WardenSignals.seconds(WardenSignals.clean("§aДо открытия 01:34")) == 94;
        assert WardenSignals.seconds("ещё 8 сек.") == 8;
        assert WardenSignals.seconds("15с") == 15;
        assert WardenSignals.seconds("00:00") == 0;
        assert WardenSignals.seconds("сундук №42") == -1;
        assert WardenSignals.pvp(WardenSignals.clean("§cPvP 25 сек."));
        assert WardenSignals.ended(WardenSignals.clean("Режим ПВП завершён"));
        assert WardenSignals.command("/home");
        assert WardenSignals.command("/home base_1");
        assert !WardenSignals.command("home");
        assert !WardenSignals.command("/home\n/other");
        System.out.println("Warden signal checks passed");
    }
}
