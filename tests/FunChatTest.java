package com.snowless.visual.util;

/** Run against compiled client classes. No game connection required. */
public final class FunChatTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        FunEvents.reset();
        long t=System.currentTimeMillis();
        FunEvents.accept("[Ивенты]\n[1] Вулкан:\n|| Статус: » Начнётся через 32 сек",221,t);
        check(FunEvents.rows().size()==1);
        check(FunEvents.rows().getFirst().status(t).equals("Starts 0:32"));
        FunEvents.accept("[Вулкан] Начался! Координаты: [1506 65 -1555]",221,t+32000);
        var e=FunEvents.rows().getFirst();
        check(e.status(t+33000).equals("Live"));
        check(e.pos().equals(new FunEvent.Pos(1506,65,-1555)));
        FunEvents.accept("[Мистический сундук]",303,t+34000);
        FunEvents.accept("Координаты: [-17 70 295]",303,t+34100);
        check(FunEvents.rows().size()==2);
        check(FunEvents.rows().stream().anyMatch(x -> x.server()==303 && x.pos().x()==-17));
        FunEvents.accept("[Вулкан] завершён",221,t+36000);
        check(FunEvents.rows().size()==1);
        FunEvents.reset();
        check(FunEvents.rows().isEmpty());
        System.out.println("FunTime chat checks passed");
    }
}
