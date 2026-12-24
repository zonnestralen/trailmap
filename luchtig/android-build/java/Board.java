package io.github.zonnestralen.luchtig;

import io.github.zonnestralen.car.Tile;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** What the home-screen widget says, as one small JSON object that is also its memory. No Android classes, so a plain Java test checks it. */
final class Board {
    static final int STRIP = 6;             // columns in the hours strip, two hours apart
    static final long STALE = 90 * 60;      // older than this counts as out of date
    private static final long GPS_AGE = 3 * 3600;
    private static final String[] COMP = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private Board() { }

    /** Where the widget looks: the phone's place if the app saw it at most three hours ago, else the fixed place. */
    static JSONObject place(JSONObject cfg, JSONObject seen, long now) throws Exception {
        if ("gps".equals(cfg.optString("locMode")) && seen != null && seen.has("lat") && Math.abs(now - seen.optLong("t")) < GPS_AGE)
            return new JSONObject().put("lat", seen.optDouble("lat")).put("lon", seen.optDouble("lon")).put("name", "My location");
        JSONObject h = cfg.optJSONObject("home");
        return h == null ? new JSONObject().put("lat", 52.158).put("lon", 4.529).put("name", "Leiderdorp") : h;
    }

    /** Nearest KNMI station with a fresh temperature from Buienradar's feed, or null. */
    static JSONObject station(JSONObject feed, double lat, double lon, long now) {
        JSONObject a = feed == null ? null : feed.optJSONObject("actual");
        JSONArray l = a == null ? null : a.optJSONArray("stationmeasurements");
        JSONObject best = null;
        double near = 60; // km
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
        f.setTimeZone(Logic.AMS);
        for (int i = 0; l != null && i < l.length(); i++) {
            JSONObject s = l.optJSONObject(i);
            if (s == null || Double.isNaN(s.optDouble("temperature")) || Double.isNaN(s.optDouble("lat")) || Double.isNaN(s.optDouble("lon"))) continue;
            double km = Math.hypot((s.optDouble("lon") - lon) * Math.cos(Math.toRadians(lat)), s.optDouble("lat") - lat) * 111.2;
            try { if (km >= near || Math.abs(now - f.parse(s.optString("timestamp")).getTime() / 1000) > STALE) continue; } catch (Exception e) { continue; }
            near = km;
            best = s;
        }
        return best;
    }

    /** Everything about now and the coming hours. radar and station may be null. */
    static JSONObject make(String place, JSONObject om, List<double[]> radar, JSONObject station, long now) throws Exception {
        JSONObject h = om.getJSONObject("hourly"), o = new JSONObject();
        JSONArray t = h.getJSONArray("time"), temp = h.getJSONArray("temperature_2m"), code = h.optJSONArray("weather_code"), day = h.optJSONArray("is_day");
        int cur = -1;
        for (int i = 0; i < t.length(); i++) if (Math.abs(t.optLong(i) - now) <= 1800) { cur = i; break; }
        if (cur < 0 || Double.isNaN(Logic.num(temp, cur))) throw new Exception("No forecast now");
        double deg = Logic.num(temp, cur), feels = Logic.num(h.optJSONArray("apparent_temperature"), cur), wind = Logic.num(h.optJSONArray("wind_speed_10m"), cur), dir = Logic.num(h.optJSONArray("wind_direction_10m"), cur);
        if (station != null) { // measured beats forecast; the station reports wind in m/s
            deg = station.optDouble("temperature");
            if (!Double.isNaN(station.optDouble("feeltemperature"))) feels = station.optDouble("feeltemperature");
            if (!Double.isNaN(station.optDouble("windspeed"))) wind = station.optDouble("windspeed") * 3.6;
            if (!Double.isNaN(station.optDouble("winddirectiondegrees"))) dir = station.optDouble("winddirectiondegrees");
        }
        o.put("at", now).put("place", place).put("temp", Math.round(deg)).put("code", (int) or(Logic.num(code, cur), 3)).put("day", or(Logic.num(day, cur), 1) > 0);
        o.put("facts", (Double.isNaN(feels) ? "" : "Feels like " + degrees(feels)) + (Double.isNaN(wind) ? "" : (Double.isNaN(feels) ? "" : ", ") + Logic.bft(wind) + " Bft" + (Double.isNaN(dir) ? "" : " " + COMP[(int) Math.round(dir / 45) % 8])));

        long q = now - now % 900; // whole quarters, as in the app
        double[] r = LuchtigTalk.rain(om, radar, q);
        JSONArray bars = new JSONArray();
        double sum = 0;
        for (double v : r) { bars.put(Double.isNaN(v) ? JSONObject.NULL : (Object) (Math.round(v * 100) / 100.0)); if (!Double.isNaN(v)) sum += v / 4; }
        long end = q + r.length * 900L;
        try {
            Tile x = LuchtigTalk.rainTile(place, r, q);
            boolean dry = x.big.equals("dry");
            // Clock times stay true while the widget waits for its next update; "for 6 hours" would not.
            o.put("rain", dry ? "Dry until at least " + Logic.clock(end) : x.big.equals("rain") ? "Rain until at least " + Logic.clock(end) : x.title);
            o.put("dry", dry).put("total", dry ? "" : Logic.mm(sum));
        } catch (Exception e) { o.put("rain", "No rain forecast now").put("dry", true).put("total", ""); }
        o.put("bars", bars).put("from", q).put("radarTo", radar == null || radar.isEmpty() ? 0 : (long) radar.get(radar.size() - 1)[0] + 300);

        JSONArray strip = new JSONArray();
        for (int i = cur + 1; i < t.length() && strip.length() < STRIP; i += 2) {
            if (Double.isNaN(Logic.num(temp, i))) break;
            strip.put(new JSONObject().put("t", t.optLong(i)).put("temp", Math.round(Logic.num(temp, i))).put("code", (int) or(Logic.num(code, i), 3)).put("day", or(Logic.num(day, i), 1) > 0));
        }
        return o.put("strip", strip);
    }

    /** The rows below: a run at the next sunrise and the next drive home. */
    static JSONObject run(JSONObject r, long now) throws Exception {
        if (r == null || r.has("error")) return null;
        String line = r.optString("line");
        int dot = line.indexOf(": ");
        return row("Run " + when(r.optLong("at"), now), r.optInt("score") + "/10" + (dot < 0 ? "" : ", " + line.substring(dot + 2).replaceFirst("\\. [^.]*[.!]$", "")), r.optInt("score") >= 6 ? 1 : 0, r.optLong("at"));
    }

    static JSONObject drive(JSONObject r, long now) throws Exception {
        if (r == null || r.has("error")) return null;
        return row("Drive " + when(r.optLong("at"), now), r.optBoolean("alert") ? r.optString("title") : "Clear, no rain or strong wind", r.optBoolean("alert") ? 2 : 1, r.optLong("at"));
    }

    /** tone: 0 plain, 1 good, 2 careful. */
    private static JSONObject row(String name, String text, int tone, long at) throws Exception {
        return new JSONObject().put("name", name).put("text", text).put("tone", tone).put("t", at);
    }

    static String when(long at, long now) {
        Calendar a = Calendar.getInstance(Logic.AMS), b = Calendar.getInstance(Logic.AMS);
        a.setTimeInMillis(at * 1000);
        b.setTimeInMillis(now * 1000);
        boolean today = a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
        return (today ? "" : new String[]{"Mon ", "Tue ", "Wed ", "Thu ", "Fri ", "Sat ", "Sun "}[Logic.isoDay(a) - 1]) + Logic.clock(at);
    }

    static String degrees(double v) { long d = Math.round(v); return (d < 0 ? "\u2212" + -d : String.valueOf(d)) + "°"; }

    private static double or(double v, double other) { return Double.isNaN(v) ? other : v; }
}
