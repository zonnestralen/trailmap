package io.github.zonnestralen.klimaat;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Decides when an alert goes off. No Android classes in here: tested by test/LogicTest.java.
 * An alert fires once when a limit is crossed and is only ready to fire again after the value has
 * come back a little past that limit, so a reading that hovers around it doesn't keep buzzing.
 */
class Rules {
    /** Humidity has to stay over the limit this long, so one shower or a breath doesn't count. */
    static final long HOLD_HUM = 10 * 60000L;
    /** After this long without a reading, an unfinished "hold" starts over. */
    static final long GAP = 2 * 3600000L;
    static final long SILENT = 24 * 3600000L;

    static class Event {
        final String key, title, text;
        final boolean on; // false: back to normal, take the notification away
        Event(String key, boolean on, String title, String text) { this.key = key; this.on = on; this.title = title; this.text = text; }
    }

    static final String DEFAULTS = "{\"in\":{\"humHi\":70,\"humLo\":null,\"tempHi\":null,\"tempLo\":null},"
        + "\"out\":{\"humHi\":null,\"humLo\":null,\"tempHi\":null,\"tempLo\":0},"
        + "\"alerts\":true,\"battery\":true,\"silent\":true,\"quiet\":true,\"quietFrom\":\"22:30\",\"quietTo\":\"07:00\","
        + "\"cond\":true,\"condMargin\":5,\"condWatch\":70,\"condAlmost\":85,\"eve\":true,\"eveAt\":\"20:00\",\"byRisk\":true,\"airAlert\":true,\"place\":{\"name\":\"Leiderdorp\",\"lat\":52.158,\"lon\":4.529},"
        + "\"dry\":40,\"wet\":60,\"every\":15}";

    /** The saved settings on top of the defaults. */
    static JSONObject config(String saved) {
        try {
            JSONObject c = new JSONObject(DEFAULTS);
            if (saved == null) return c;
            JSONObject s = new JSONObject(saved);
            for (java.util.Iterator<String> it = s.keys(); it.hasNext(); ) { String k = it.next(); c.put(k, s.get(k)); }
            return c;
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** The limit for one room, NaN = off. A room with its own limits ignores the standard ones. */
    static double limit(JSONObject sensor, JSONObject cfg, String key) {
        JSONObject own = sensor.optJSONObject("own");
        JSONObject l = own != null ? own : cfg.optJSONObject(sensor.optBoolean("outdoor") ? "out" : "in");
        return l == null || l.isNull(key) ? Double.NaN : l.optDouble(key, Double.NaN);
    }

    static String num(double v) {
        String s = v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
        return s.replace('-', '\u2212');
    }

    /** One new reading. st holds this room's alert state and is updated in place. */
    static List<Event> check(JSONObject sensor, JSONObject cfg, JSONObject st, long now, Thermo.Reading r) {
        List<Event> out = new ArrayList<>();
        boolean active = cfg.optBoolean("alerts", true) && sensor.optBoolean("alerts", true);
        String room = sensor.optString("name");
        long prev = st.optLong("t", 0);
        boolean gap = now - prev > GAP;
        put(st, "t", now);
        for (String k : new String[] { "humHi", "humLo", "tempHi", "tempLo" }) {
            boolean hum = k.startsWith("hum"), hi = k.endsWith("Hi");
            double v = hum ? r.hum : r.temp, lim = active ? limit(sensor, cfg, k) : Double.NaN;
            boolean firing = st.optBoolean(k + "On");
            if (Double.isNaN(lim)) {
                if (firing) out.add(new Event(k, false, "", ""));
                st.remove(k + "On"); st.remove(k + "Since");
                continue;
            }
            double over = hi ? v - lim : lim - v; // > 0: past the limit
            if (firing) {
                if (over <= -(hum ? 3 : 0.5)) { st.remove(k + "On"); st.remove(k + "Since"); out.add(new Event(k, false, "", "")); }
                continue;
            }
            if (over <= 0) { st.remove(k + "Since"); continue; }
            long since = st.optLong(k + "Since", 0);
            if (since == 0 || gap) { since = now; put(st, k + "Since", now); }
            if (now - since < (hum ? HOLD_HUM : 0)) continue;
            put(st, k + "On", true);
            String unit = hum ? "%" : " \u00b0C";
            out.add(new Event(k, true, room + ": " + (hum ? "humidity " + r.hum : num(v)) + unit,
                (hi ? "Above" : "Below") + " your limit of " + num(lim) + unit
                + (hum ? " (" + num(r.temp) + " \u00b0C)" : " (humidity " + r.hum + "%)")));
        }
        boolean low = r.bat == 0, lowOn = st.optBoolean("batOn");
        if (low && !lowOn && active && cfg.optBoolean("battery", true)) {
            put(st, "batOn", true);
            out.add(new Event("bat", true, room + ": sensor battery almost empty", "Replace the battery of this sensor soon."));
        } else if (lowOn && (r.bat == 2 || !active)) { st.remove("batOn"); out.add(new Event("bat", false, "", "")); }
        if (st.optBoolean("silentOn")) { st.remove("silentOn"); out.add(new Event("silent", false, "", "")); }
        return out;
    }

    /**
     * A sensor that stays quiet while the phone does hear another one, so the phone is at home.
     * heard = when this sensor was last heard, other = when any other sensor was.
     */
    static Event silent(JSONObject sensor, JSONObject cfg, JSONObject st, long now, long heard, long other) {
        if (!cfg.optBoolean("alerts", true) || !cfg.optBoolean("silent", true) || !sensor.optBoolean("alerts", true)) return null;
        if (heard == 0 || now - heard < SILENT || now - other > 30 * 60000L || st.optBoolean("silentOn")) return null;
        put(st, "silentOn", true);
        return new Event("silent", true, sensor.optString("name") + ": no reading for a day",
            "The other sensors do come in. Check the battery or the distance.");
    }

    // ---------- condensation on windows ----------

    /** Heat loss (U) of the glass for the alert, 0 = no alert here. */
    static double glass(JSONObject sensor, JSONObject cfg) {
        return cfg.optBoolean("cond", true) && cfg.optBoolean("alerts", true) && sensor.optBoolean("alerts", true) ? glass(sensor) : 0;
    }

    /** Heat loss (U) of the glass in this room, 0 = the condensation index isn't used here. */
    static double glass(JSONObject sensor) {
        if (sensor.optBoolean("outdoor")) return 0;
        String g = sensor.optString("glass", ""), n = sensor.optString("name").trim().toLowerCase(java.util.Locale.ROOT);
        if (g.isEmpty()) g = n.equals("gym") || n.equals("office") || n.equals("slaapkamer") ? "old" : "off";
        switch (g) {
            case "single": return 5.8;
            case "old": return 2.8;
            case "hr": return 1.1;
            case "triple": return 0.6;
            default: return 0;
        }
    }

    static double vapour(double t) { return Math.exp(17.62 * t / (243.12 + t)); }

    /** Room humidity (%) at which the inside of the glass gets wet; 100 or more: it can't. Chris's formula. */
    static double wetFrom(double u, double in, double out) {
        return 100 * vapour(pane(u, in, out)) / vapour(in);
    }

    /** Temperature of the inside of the glass. */
    static double pane(double u, double in, double out) { return in - u * 0.13 * (in - out); }

    /** The condensation alert for one new reading; null when nothing changes. out: temperature outside, NaN = unknown. */
    static Event condensation(JSONObject sensor, JSONObject cfg, JSONObject st, long now, Thermo.Reading r, double out) { return condensation(sensor, cfg, st, now, r, out, true); }

    /** airing: false when the air outside is too damp for that to help. */
    static Event condensation(JSONObject sensor, JSONObject cfg, JSONObject st, long now, Thermo.Reading r, double out, boolean airing) {
        double u = glass(sensor, cfg);
        boolean firing = st.optBoolean("condOn"), gap = now - st.optLong("condT") > GAP;
        if (u == 0) {
            st.remove("condOn"); st.remove("condSince");
            return firing ? new Event("cond", false, "", "") : null;
        }
        if (Double.isNaN(out)) return null;
        put(st, "condT", now);
        double wet = wetFrom(u, r.temp, out), lim = wet - cfg.optDouble("condMargin", 5);
        if (firing) {
            if (wet < 100 && r.hum > lim - 3) return null;
            st.remove("condOn"); st.remove("condSince");
            return new Event("cond", false, "", "");
        }
        if (wet >= 100 || r.hum < lim) { st.remove("condSince"); return null; }
        long since = st.optLong("condSince", 0);
        if (since == 0 || gap) { since = now; put(st, "condSince", now); }
        if (now - since < HOLD_HUM) return null;
        put(st, "condOn", true);
        return new Event("cond", true, sensor.optString("name") + ": " + (r.hum >= wet ? "windows are probably wet" : "windows may get wet"),
            "Humidity " + r.hum + "%, condensation from about " + Math.round(wet) + "% with " + num(Math.round(out)) + " \u00b0C outside. " + (airing ? "Air the room or heat it a little." : "Heat the room a little: the air outside is too damp for airing."));
    }

    /** m = minutes since midnight. The period may run past midnight. */
    static boolean quiet(JSONObject cfg, int m) {
        if (!cfg.optBoolean("quiet", true)) return false;
        int a = minutes(cfg.optString("quietFrom"), 1350), b = minutes(cfg.optString("quietTo"), 420);
        return between(m, a, b);
    }

    static boolean between(int m, int a, int b) { return a <= b ? m >= a && m < b : m >= a || m < b; }

    static int minutes(String s, int fallback) {
        try { String[] x = s.split(":"); return Integer.parseInt(x[0]) * 60 + Integer.parseInt(x[1]); }
        catch (Exception e) { return fallback; }
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException e) { throw new IllegalStateException(e); }
    }
}
