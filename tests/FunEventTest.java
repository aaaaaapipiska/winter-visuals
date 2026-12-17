import com.snowless.visual.util.FunEvent;

public final class FunEventTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        check(FunEvent.number("⚡ Анархия-221") == 221);
        check(FunEvent.number("anarchy109") == 109);
        check(FunEvent.number("Coins: 999") == 0);
        check(FunEvent.type("[1] Мистический сундук").equals("Мистик"));
        check(FunEvent.type("Маяк-убийца").equals("Маяк убийца"));
        check(FunEvent.coordinates("|| Координаты: [1506 65 -1555]").equals(new FunEvent.Pos(1506,65,-1555)));
        check(FunEvent.coordinates("X: -202, Y: 71, Z: 99").equals(new FunEvent.Pos(-202,71,99)));
        check(FunEvent.coordinates("1 2 3") == null);
        check(FunEvent.coordinates("[-112 381]").equals(new FunEvent.Pos(-112,64,381)));
        check(FunEvent.type("Загрузка мира").isEmpty());
        check(FunEvent.delay("начнётся через 2 мин 33 сек") == 153);
        check(FunEvent.delay("01:05:10") == 3910);
        var entries = FunEvent.parse("""
            {"data":[{"server":"anarchy221","type":"DEATH_CHEST","name":"Сундук смерти",
                         "timeLeftSeconds":58,"phase":"STARTING"},
                     {"server":"anarchy303","online":false,"name":"Вулкан","phase":"ACTIVE"},
                     {"server":"anarchy901","name":"Вулкан","phase":"ACTIVE"}]}
            """, 1000);
        check(entries.size()==2);
        check(entries.getFirst().matches(2,"Сундук смерти"));
        check(!entries.getFirst().matches(1,""));
        check(entries.getFirst().status(4000).equals("Starts 0:55"));
        check(entries.getLast().matches(9,"Вулкан"));
        check(entries.getLast().status(4000).equals("Live"));
        System.out.println("FunEvent checks passed");
    }
}
