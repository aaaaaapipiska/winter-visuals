package com.snowless.visual.util;

// Compile alongside WardenSignals.java and run with java -ea.
public final class WardenSignalsTest {
    public static void main(String[] args) {
        assert WardenSignals.seconds(WardenSignals.clean("§aДо открытия 01:34")) == 94;
        assert WardenSignals.seconds("ещё 8 сек.") == 8;
        assert WardenSignals.seconds("15с") == 15;
        assert WardenSignals.seconds("00:00") == 0;
        assert WardenSignals.seconds("сундук №42") == -1;
        assert WardenSignals.seconds("03:54") == 234;
        assert WardenSignals.seconds(WardenSignals.clean("PvP-режим активен, до конца 30 сек.")) == 30;
        // The hologram vanishes at zero. Missing distant labels alone are not evidence.
        assert !WardenSignals.ready(3,1000,0,false,true);
        assert !WardenSignals.ready(30,1000,0,false,false);
        assert WardenSignals.ready(30,1000,0,false,true);
        assert !WardenSignals.ready(30,5,50,true,true);
        assert !WardenSignals.ready(30,20,1,true,true);
        assert !WardenSignals.ready(30,20,4000,true,true);
        assert !WardenSignals.ready(11,1000,0,false,true);
        assert WardenSignals.seconds("03:75")==-1;
        assert WardenSignals.combatDeadline(100,740,2)==740;
        assert WardenSignals.combatDeadline(100,0,-1)==740;
        assert WardenSignals.combatDeadline(100,200,30)==720;
        assert WardenSignals.advice(4,0,0,50,true).contains("HP");
        assert WardenSignals.advice(20,0,0,50,true).contains("PvP");
        assert WardenSignals.advice(20,3,1000,50,false).contains("базу");
        assert WardenSignals.advice(20,3,1001,50,false).contains("таймер");
        assert WardenSignals.ready(90,40,0,true,false);
        for (int rows : new int[]{3,6}) {
            for (int reserved=0; reserved<9; reserved++) {
                boolean[] seen=new boolean[36];
                for (int index=0;index<36;index++) {
                    if (index==reserved) continue;
                    int slot=WardenSignals.containerSlot(rows,index)-9*rows;
                    assert slot>=0 && slot<36 && !seen[slot];
                    assert slot!=27+reserved;
                    assert slot==(index<9 ? 27+index : index-9);
                    seen[slot]=true;
                }
            }
        }
        assert WardenSignals.pvp(WardenSignals.clean("§cPvP 25 сек."));
        assert WardenSignals.ended(WardenSignals.clean("Режим ПВП завершён"));
        assert WardenSignals.command("/home");
        assert WardenSignals.command("/home base_1");
        assert !WardenSignals.command("home");
        assert !WardenSignals.command("/home\n/other");
        System.out.println("Warden signal checks passed");
    }
}
