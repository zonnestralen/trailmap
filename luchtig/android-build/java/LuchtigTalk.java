package io.github.zonnestralen.luchtig;

import io.github.zonnestralen.car.Tile;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The words and numbers on the car tiles. No Android classes, so a plain Java test checks them. */
final class LuchtigTalk {
    static final int QUARTERS = 24;
    private static final double WET = 0.1; // mm/h, below this it counts as dry
    private static final String[] FROM = {"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"};

    private LuchtigTalk() { }

    /** mm/h per quarter of an hour from now: the rain radar as far as it reaches, then the forecast. NaN = not known. */
    static double[] rain(JSONObject om, List<double[]> radar, long now) {
        double[] r = new double[QUARTERS];
        for (int i = 0; i < QUARTERS; i++) {
            Logic.Win w = Logic.window(om, radar, now + i * 900L, now + (i + 1) * 900L);
            r[i] = w.rainKnown ? w.rainMm * 4 : Double.NaN;
        }
        return r;
    }

    private static String how(double peak) { return peak < 1 ? "Light rain" : peak < 5 ? "Rain" : "Heavy rain"; }

    static Tile rainTile(String place, double[] r, long now) throws Exception {
        int known = 0, from = -1, to = -1;
        double sum = 0, peak = 0;
        for (int i = 0; i < r.length; i++) {
            if (Double.isNaN(r[i])) continue;
            known++;
            sum += r[i] / 4;
            if (r[i] < WET) continue;
            if (from < 0) from = i;
            peak = Math.max(peak, r[i]);
        }
        if (known < 4) throw new Exception("No rain forecast now");
        Tile t = new Tile("rain");
        t.top = place;
        if (from < 0) {
            t.big = "dry";
            t.low = "until " + Logic.clock(now + r.length * 900L);
            t.color = Tile.GREEN;
            t.title = "Dry for 6 hours";
            t.sub = place;
            t.speech = "In " + place + " it stays dry for the next six hours.";
            return t;
        }
        // The first shower ends at the first half hour without rain.
        for (to = from; to < r.length; to++) if (!(r[to] >= WET) && (to + 1 >= r.length || !(r[to + 1] >= WET))) break;
        double first = 0;
        for (int i = from; i < to; i++) if (r[i] > first) first = r[i];
        boolean ends = to < r.length, again = false;
        for (int i = to; i < r.length; i++) again |= r[i] >= WET;
        String a = Logic.clock(now + from * 900L), b = Logic.clock(now + to * 900L), total = Logic.mm(sum);
        t.color = first >= 5 ? Tile.RED : Tile.BLUE;
        if (from == 0) {
            t.big = ends ? b : "rain";
            t.low = ends ? "dry again" : "for 6 hours";
            t.title = ends ? "Rain until " + b : "Rain for 6 hours";
            t.speech = how(first) + " in " + place + " now, " + (ends ? "until about " + b + "." : "and it goes on for the next six hours.");
        } else {
            t.big = a;
            t.low = how(first).toLowerCase(java.util.Locale.ROOT) + (ends ? " to " + b : "");
            t.title = how(first) + " from " + a;
            t.speech = "In " + place + " it is dry until about " + a + ". Then " + how(first).toLowerCase(java.util.Locale.ROOT) + (ends ? " until about " + b + "." : ".");
        }
        t.sub = place + " · " + total + " in 6 hours";
        t.speech += (again ? " More rain follows later." : "") + " In all " + total.replace(" mm", " millimetres") + " in six hours.";
        return t;
    }

    /** An answer of Engine.commute. */
    static Tile drive(JSONObject r, long now) throws Exception {
        if (r.has("error")) throw new Exception(r.optString("error"));
        long at = r.optLong("at");
        boolean soon = Math.abs(at - now) < 60, today = Logic.clock(at).compareTo(Logic.clock(now)) >= 0 && at - now < 86400;
        String when = soon ? "now" : (today ? "" : "next, ") + Logic.clock(at);
        Tile t = new Tile("drive");
        t.top = "drive home";
        t.big = r.optBoolean("alert") ? "careful" : "clear";
        t.low = when;
        t.color = r.optBoolean("alert") ? Tile.AMBER : Tile.GREEN;
        t.title = "Drive home: " + lower(r.optString("title"));
        t.sub = soon ? "If you drive now" : "Leaving " + when;
        t.speech = "Drive home, " + (soon ? "if you leave now" : "leaving " + (today ? "at " : "next time at ") + Logic.clock(at)) + ": " + lower(r.optString("title")) + ". " + spoken(r.optString("text"));
        return t;
    }

    static Tile wind(String place, JSONObject om, long now) throws Exception {
        JSONObject h = om.getJSONObject("hourly");
        JSONArray t = h.getJSONArray("time"), w = h.getJSONArray("wind_speed_10m"), g = h.getJSONArray("wind_gusts_10m"), d = h.optJSONArray("wind_direction_10m");
        int cur = -1, top = -1;
        double gust = 0;
        for (int i = 0; i < t.length(); i++) {
            long at = t.optLong(i);
            if (Double.isNaN(Logic.num(w, i))) continue;
            if (Math.abs(at - now) <= 1800 && cur < 0) cur = i;
            if (at < now - 1800 || at > now + 6 * 3600) continue;
            if (top < 0 || Logic.num(w, i) > Logic.num(w, top)) top = i;
            gust = Logic.max(gust, Logic.num(g, i));
        }
        if (cur < 0 || top < 0) throw new Exception("No wind forecast now");
        int b = Logic.bft(Logic.num(w, cur)), most = Logic.bft(Logic.num(w, top));
        double deg = Logic.num(d, cur);
        String from = Double.isNaN(deg) ? "" : FROM[(int) Math.round(deg / 45) % 8];
        Tile x = new Tile("wind");
        x.top = from.isEmpty() ? "wind" : from;
        x.big = b + " Bft";
        x.low = "gusts " + Math.round(gust) + " km/h";
        x.color = most >= 7 || gust >= 75 ? Tile.RED : most >= 5 ? Tile.AMBER : Tile.GREEN;
        x.title = "Wind " + b + " Bft" + (from.isEmpty() ? "" : ", " + from);
        x.sub = most > b ? "Up to " + most + " Bft at " + Logic.clock(t.optLong(top)) : "Gusts up to " + Math.round(gust) + " km/h";
        x.speech = "Wind in " + place + ": " + b + " Beaufort" + (from.isEmpty() ? "" : " from the " + from) + "."
                + (most > b ? " It rises to " + most + " Beaufort around " + Logic.clock(t.optLong(top)) + "." : " It won't get stronger in the next six hours.")
                + " Gusts up to " + Math.round(gust) + " kilometres an hour.";
        return x;
    }

    static String lower(String s) { return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1); }

    /** Units in full, for the voice. */
    static String spoken(String s) {
        return s.replace(" Bft", " Beaufort").replace(" km/h", " kilometres an hour").replaceAll(" mm\\b", " millimetres").replace("°C", " degrees");
    }

    /** When to look at for the drive tile: now, if this is about the time of the drive home on a commute day; else the next one. */
    static long departure(long now, JSONObject cfg) {
        long next = Logic.nextCommute(now, cfg, 0), last = Logic.nextCommute(now - 3 * 3600, cfg, 0);
        if (last > 0 && last <= now) return now; // left at most three hours ago
        return next > 0 && next - now < 3600 ? now : next;
    }
}
