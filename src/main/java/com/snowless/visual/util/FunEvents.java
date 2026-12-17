package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

public final class FunEvents {
    private record Notice(FunEvent event, long expires) {}
    private static final Map<String,Notice> local = new LinkedHashMap<>();
    private static List<FunEvent> remote = List.of();
    private static long nextPoll, snapshot, pendingUntil;
    private static String pending = "", status = "Chat only";
    private static int server, pendingServer;
    private static boolean loading;
    private static HttpClient http;

    public static void reset() {
        server = pendingServer = 0;
        pending = "";
        local.clear();
    }
    private static int sidebar(MinecraftClient mc) {
        if (mc.world == null) return 0;
        var title = mc.world.getScoreboard().getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        return title == null ? 0 : FunEvent.number(title.getDisplayName().getString());
    }
    public static void tick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return;
        if (mc.player.age % 10 == 0) server = sidebar(mc);
        if (mc.player.age % 20 == 0) {
            long now = System.currentTimeMillis();
            local.values().removeIf(n -> now > n.expires());
        }
    }
    public static void message(String text) {
        var mc = MinecraftClient.getInstance();
        if (mc.world == null) return;
        int current = sidebar(mc);
        server = current;
        long now = System.currentTimeMillis();
        accept(text,server,now);
    }
    static void accept(String text, int current, long now) {
        for (String line : text.replaceAll("§.", "").replace('−','-').split("\\R")) {
            if (line.matches("^\\s*(?:[ГЛGL] |<|\\[.[^]]*] )?\\w{3,16} » .*")) continue;
            String lower = line.toLowerCase(Locale.ROOT);
            String name = FunEvent.type(lower);
            int id = FunEvent.number(line);
            if (!name.isEmpty()) {
                pending = name;
                pendingServer = id == 0 ? current : id;
                pendingUntil = now + 4000;
            }
            if (pending.isEmpty() || now>pendingUntil || pendingServer==0) continue;
            if (name.isEmpty() && id!=0 && id!=pendingServer) continue;
            if (name.isEmpty() && !lower.contains("статус") && !lower.contains("коорд")
                    && !lower.contains("через") && FunEvent.coordinates(line)==null) continue;
            String key = pendingServer + ":" + pending;
            if (lower.contains("заверш") || lower.contains("закончился") || lower.contains("окончен")) {
                local.remove(key);
                pending = "";
                continue;
            }
            var pos = FunEvent.coordinates(line);
            int seconds = FunEvent.delay(lower);
            boolean future = lower.contains("начн") || lower.contains("старт через") || lower.contains("появится");
            boolean active = lower.contains("начал") || lower.contains("появил") || lower.contains("активирован");
            if (pos == null && !future && !active && seconds==0) continue;
            FunEvent prev = local.containsKey(key) ? local.get(key).event() : null;
            if (pos==null && prev!=null && !future) pos = prev.pos();
            String phase = future ? "STARTING" : lower.contains("до откры") || lower.contains("до изверж") ? "ACTIVATING" : "ACTIVE";
            long until = seconds>0 ? now + seconds * 1000L : 0;
            if (seconds==0 && pos!=null && prev!=null && prev.until()>now && !active && name.isEmpty()) {
                phase=prev.phase();
                until=prev.until();
            }
            long expires = Math.max(now,until) + (phase.equals("STARTING") && until>0 ? 0 : 600_000);
            local.remove(key);
            local.put(key,new Notice(new FunEvent(pendingServer,pending,phase,until,pos), expires));
        }
    }
    public static FunEvent marker() {
        var cfg = SnowlessClient.CONFIG;
        if (!cfg.ftMarker || server==0 || MinecraftClient.getInstance().world==null
                || !MinecraftClient.getInstance().world.getRegistryKey().equals(net.minecraft.world.World.OVERWORLD)) return null;
        FunEvent latest = null;
        for (var notice : local.values()) {
            FunEvent event = notice.event();
            if (event.server()==server && event.pos()!=null && event.matches(0,cfg.ftEvent)) latest=event;
        }
        return latest;
    }
    public static List<FunEvent> rows() {
        Map<String,FunEvent> rows = new HashMap<>();
        local.forEach((key,n) -> rows.put(key,n.event()));
        if (System.currentTimeMillis()-snapshot < 90000)
            for (var e: remote) rows.put(e.server()+":"+e.name(),e);
        var list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparingLong(FunEvent::until).thenComparingInt(FunEvent::server));
        return list;
    }
    public static String status() { return loading?"Updating…":status; }

    /** Poll only while the board is open. Never persist or log the personal token. */
    public static void poll() {
        long now = System.currentTimeMillis();
        if (loading || now<nextPoll) return;
        nextPoll = now+30000;
        String token = System.getenv("FUNTIME_CLIENT_TOKEN");
        if (token==null || token.isBlank()) {
            status="Chat only · set FUNTIME_CLIENT_TOKEN for all servers";
            return;
        }
        loading = true;
        Thread.startVirtualThread(() -> {
            try {
                if (http==null) http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
                var request = HttpRequest.newBuilder(URI.create("https://api.funtime.su/v2/events"))
                        .timeout(Duration.ofSeconds(10)).header("client-token",token.strip()).GET().build();
                var reply = http.send(request,HttpResponse.BodyHandlers.ofString());
                int code = reply.statusCode();
                if (code!=200) {
                    long retry = 60;
                    String delay=reply.headers().firstValue("retry-after").orElse("");
                    if (code==429 && delay.matches("\\d{1,8}")) retry=Math.max(retry,Long.parseLong(delay));
                    fail("API "+code+" · chat available",retry);
                    return;
                }
                long when=System.currentTimeMillis();
                var events=FunEvent.parse(reply.body(),when);
                MinecraftClient.getInstance().execute(() -> {
                    loading=false;
                    snapshot=when;
                    remote=events;
                    status="FunTime API + chat";
                });
            } catch (Exception ex) {
                fail("API unavailable or unknown format · chat available",60);
            }
        });
    }
    private static void fail(String reason,long seconds) {
        MinecraftClient.getInstance().execute(() -> {
            nextPoll=System.currentTimeMillis()+seconds*1000;
            loading=false;
            status=reason;
        });
    }
}
