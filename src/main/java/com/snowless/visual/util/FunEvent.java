package com.snowless.visual.util;

import com.google.gson.*;
import java.util.*;
import java.util.regex.*;

public record FunEvent(int server, String name, String phase, long until, Pos pos) {
    public record Pos(int x, int y, int z) {}
    public static final List<String> TYPES = List.of("Мистик", "Вулкан", "Маяк убийца", "Сундук смерти",
            "Метеоритный дождь", "Королевская битва", "Груз", "Варден", "Маяк", "Тайник", "Лутбокс");
    private static final Pattern SERVER = Pattern.compile("(?iuU)\\b(?:анархия|anarchy|ан|an)\\s*[-–—:#№ ]*([1-9]\\d{0,3})(?!\\d)");
    private static final Pattern XYZ = Pattern.compile("(?iu)(?:коорд[^\\d\\n-]{0,20}?|[\\[(]|\\bx\\s*[:=]?)\\s*(-?\\d{1,7})[,; |]+(?:y[:= ]*)?(-?\\d{1,3})[,; |]+(?:z[:= ]*)?(-?\\d{1,7})(?!\\d)");
    private static final Pattern XZ = Pattern.compile("(?iu)(?:коорд[^\\d\\n-]{0,20}?|[\\[(]|\\bx\\s*[:=]?)\\s*(-?\\d{1,7})[,; |]+(?:z[:= ]*)?(-?\\d{1,7})\\s*(?:[])]|$)");
    private static final Pattern CLOCK = Pattern.compile("(\\d{1,3}):(\\d\\d)(?::(\\d\\d))?");
    private static final Pattern TIME = Pattern.compile("(\\d+)\\s*(ч|мин|м|сек|с)");
    public static int number(String text) {
        Matcher m = SERVER.matcher(text);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }
    public static String type(String line) {
        String lower = line.toLowerCase(Locale.ROOT).replace('-', ' ');
        for (String n : TYPES) {
            int i = lower.indexOf(n.toLowerCase(Locale.ROOT));
            if (i>=0 && (i==0 || !Character.isLetter(lower.charAt(i-1)))) return n;
        }
        return lower.contains("мистическ") ? "Мистик" : "";
    }
    public static Pos coordinates(String s) {
        Matcher m = XYZ.matcher(s);
        if (!m.find()) {
            m = XZ.matcher(s);
            return m.find() ? new Pos(Integer.parseInt(m.group(1)),64,Integer.parseInt(m.group(2))) : null;
        }
        return new Pos(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }
    public static int delay(String line) {
        Matcher m = CLOCK.matcher(line);
        if (m.find()) {
            int t = Integer.parseInt(m.group(1))*60 + Integer.parseInt(m.group(2));
            return m.group(3)==null ? t : t*60 + Integer.parseInt(m.group(3));
        }
        m = TIME.matcher(line);
        int t = 0;
        while (m.find()) {
            if (m.group(1).length()>5) continue;
            t += Integer.parseInt(m.group(1)) * switch (m.group(2).charAt(0)) {
                case 'ч' -> 3600;
                case 'м' -> 60;
                default -> 1;
            };
        }
        return t;
    }
    public boolean matches(int group, String filter) {
        return (group == 0 || server / 100 == group) && (filter.isEmpty() || filter.equalsIgnoreCase(name));
    }
    public String status(long now) {
        long left = (until-now+999)/1000;
        String label = switch (phase) {
            case "STARTING", "WAITING", "UPCOMING", "SCHEDULED" -> "Starts";
            case "ACTIVATING" -> "Unlock";
            case "ACTIVE", "RUNNING", "STARTED" -> "Live";
            default -> phase.isBlank() ? "Timer" : phase;
        };
        if (until == 0) return label;
        if (left <= 0) return "Updating";
        return label+" "+left/60+":"+(left%60<10?"0":"")+left%60;
    }
    private static String value(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
    public static List<FunEvent> parse(String json, long now) {
        List<FunEvent> out = new ArrayList<>();
        collect(JsonParser.parseString(json), 0, now, out);
        if (out.isEmpty() && !json.trim().equals("[]") && !json.matches("(?s).*\"(?:events|data|result)\"\\s*:\\s*\\[\\s*].*"))
            throw new IllegalArgumentException("Unrecognized event data");
        return List.copyOf(out);
    }
    private static void collect(JsonElement el, int server, long now, List<FunEvent> out) {
        if (el.isJsonArray()) {
            for (var item : el.getAsJsonArray()) collect(item,server,now,out);
        } else if (el.isJsonObject()) {
            var o = el.getAsJsonObject();
            if ("false".equals(value(o,"online"))) return;
            String id = value(o,"server");
            if (!id.isEmpty()) server = number(id.matches("\\d+") ? "an"+id : id);
            String name = value(o,"name"), phase = value(o,"phase").toUpperCase(Locale.ROOT);
            if (server>0 && !name.isBlank() && (o.has("timeLeftSeconds") || !phase.isEmpty() || o.has("type"))) {
                if (Set.of("OFFLINE","ENDED","FINISHED","CANCELLED").contains(phase)) return;
                String seconds = value(o,"timeLeftSeconds");
                long left = seconds.matches("\\d{1,7}") ? Long.parseLong(seconds) : 0;
                String canonical = type(name);
                out.add(new FunEvent(server, canonical.isEmpty()?name:canonical, phase, left>0?now+left*1000:0, null));
                return;
            }
            for (var e : o.entrySet()) {
                int n = number(e.getKey());
                collect(e.getValue(), n==0?server:n,now,out);
            }
        }
    }
}
