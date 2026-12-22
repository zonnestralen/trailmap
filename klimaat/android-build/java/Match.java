package io.github.zonnestralen.klimaat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One-time calibration: which sensor is in which room. Compares what each sensor measured at the moment of
 * Chris's TempPro screenshots with the readings in them. No Android classes in here: tested by test/LogicTest.java.
 */
class Match {
    static class Room {
        final String name; final double temp; final int hum, bat;
        Room(String name, double temp, int hum, int bat) { this.name = name; this.temp = temp; this.hum = hum; this.bat = bat; }
    }

    /** 22 December 2026, 21:23 in the Netherlands. */
    static final long AT = 1797970980000L;
    /** In the order of the TempPro app. Battery: 2 = full, 1 = half. */
    static final Room[] ROOMS = {
        new Room("GYM", 14.9, 70, 2), new Room("slaapkamer", 16.6, 61, 2), new Room("tuin", 7.5, 99, 2),
        new Room("LIVING ROOM", 17.7, 52, 2), new Room("OFFICE", 16.2, 64, 1), new Room("Koelkast Keuken", 10.5, 66, 2),
        new Room("Koelkast Garage", 6.5, 31, 2), new Room("Garage", 10.9, 73, 2) };
    /** Another model, which may not be readable: the calibration is complete without it. */
    static final String OPTIONAL = "LIVING ROOM";
    /** The screenshot may show a reading that was already a few minutes old. */
    static final long AROUND = 3 * 60000L;

    static final int LOG = 0, HOUR = 1, LIVE = 2;

    static class Sensor {
        final String id;
        /** Where the samples come from: its log per minute, its log per hour, or only what it measures now. */
        final int kind;
        final int bat;
        final List<double[]> samples = new ArrayList<>(); // {temp, hum}
        /** Result: index in ROOMS or -1, the sample that fitted best, and whether there is no doubt. */
        int room = -1;
        double[] best;
        boolean sure;
        Sensor(String id, int kind, int bat) { this.id = id; this.kind = kind; this.bat = bat; }
    }

    private static final double NONE = 30, NO = 1e6;

    /** How badly this sensor fits this room; around 1 or less is a good fit for a reading from the log. */
    static double cost(Sensor s, Room r, double[] x) {
        double st = s.kind == LOG ? 0.15 : s.kind == HOUR ? 0.6 : 1.5, sh = s.kind == LOG ? 1.5 : s.kind == HOUR ? 4 : 8;
        double t = (x[0] - r.temp) / st, h = (x[1] - r.hum) / sh;
        return t * t + h * h + (s.bat >= 0 && s.bat != r.bat ? 2 : 0);
    }

    private static double[] bestSample(Sensor s, Room r) {
        double[] b = null;
        for (double[] x : s.samples) if (b == null || cost(s, r, x) < cost(s, r, b)) b = x;
        return b;
    }

    /** Fills in room, best and sure. taken: rooms that already have their sensor. */
    static void solve(List<Sensor> all, boolean[] taken) {
        List<Sensor> l = new ArrayList<>();
        for (Sensor s : all) if (!s.samples.isEmpty()) l.add(s);
        double[][] c = new double[l.size()][ROOMS.length];
        for (int i = 0; i < l.size(); i++) for (int r = 0; r < ROOMS.length; r++)
            c[i][r] = taken[r] ? NO : cost(l.get(i), ROOMS[r], bestSample(l.get(i), ROOMS[r]));
        int[] pick = new int[l.size()];
        double total = assign(c, pick);
        for (int i = 0; i < l.size(); i++) {
            Sensor s = l.get(i);
            s.room = pick[i];
            if (pick[i] < 0) continue;
            Room r = ROOMS[pick[i]];
            s.best = bestSample(s, r);
            double keep = c[i][pick[i]];
            c[i][pick[i]] = NO; // how much worse would the best answer be without this pair?
            double other = assign(c, new int[l.size()]);
            c[i][pick[i]] = keep;
            s.sure = s.kind == LOG && Math.abs(s.best[0] - r.temp) < 0.35 && Math.abs(s.best[1] - r.hum) <= 3 && other - total >= 6;
        }
    }

    /** Cheapest way to give every sensor a room of its own, or none (-1). */
    private static double assign(double[][] c, int[] pick) {
        int n = c.length, m = ROOMS.length;
        double[][] best = new double[n + 1][1 << m];
        for (double[] b : best) Arrays.fill(b, Double.MAX_VALUE);
        best[0][0] = 0;
        int[][] how = new int[n + 1][1 << m];
        for (int i = 0; i < n; i++) for (int k = 0; k < 1 << m; k++) {
            if (best[i][k] == Double.MAX_VALUE) continue;
            for (int r = -1; r < m; r++) {
                if (r >= 0 && ((k >> r & 1) == 1 || c[i][r] >= NO)) continue;
                int to = r < 0 ? k : k | 1 << r;
                double v = best[i][k] + (r < 0 ? NONE : c[i][r]);
                if (v < best[i + 1][to]) { best[i + 1][to] = v; how[i + 1][to] = r; }
            }
        }
        int k = 0;
        for (int j = 0; j < 1 << m; j++) if (best[n][j] < best[n][k]) k = j;
        double total = best[n][k];
        for (int i = n; i > 0; i--) { int r = how[i][k]; pick[i - 1] = r; if (r >= 0) k &= ~(1 << r); }
        return total;
    }

    static int index(String name) {
        for (int i = 0; i < ROOMS.length; i++) if (ROOMS[i].name.equalsIgnoreCase(name)) return i;
        return -1;
    }

    /** A new room. In the garage and the fridges the limits for living space make no sense, so they start without. */
    private static JSONObject fresh(String name) throws JSONException {
        JSONObject r = new JSONObject().put("name", name).put("outdoor", name.equalsIgnoreCase("tuin")).put("alerts", true).put("own", JSONObject.NULL);
        if (name.startsWith("Koelkast") || name.equals("Garage"))
            r.put("own", new JSONObject().put("humHi", JSONObject.NULL).put("humLo", JSONObject.NULL).put("tempHi", JSONObject.NULL).put("tempLo", JSONObject.NULL));
        return r;
    }

    /**
     * The room list after giving sensors their names. pairs: sensor id to name. ble: sensor id to Bluetooth name.
     * What was set for a room (limits, alerts) follows the name; the history stays with the sensor.
     */
    static JSONArray rooms(JSONArray have, Map<String, String> pairs, Map<String, String> ble) throws JSONException {
        Map<String, JSONObject> out = new LinkedHashMap<>(), byName = new LinkedHashMap<>();
        for (int i = 0; i < have.length(); i++) {
            JSONObject r = have.getJSONObject(i);
            out.put(r.getString("id"), r);
            byName.put(r.optString("name").toLowerCase(java.util.Locale.ROOT), r);
        }
        for (Map.Entry<String, String> p : pairs.entrySet()) {
            JSONObject t = byName.get(p.getValue().toLowerCase(java.util.Locale.ROOT)), old = out.get(p.getKey());
            JSONObject r = t == null ? fresh(p.getValue()) : new JSONObject(t.toString());
            String b = ble.get(p.getKey());
            r.put("id", p.getKey()).put("ble", b != null ? b : old != null ? old.optString("ble") : "");
            out.put(p.getKey(), r);
        }
        List<JSONObject> l = new ArrayList<>();
        for (int k = 0; k <= ROOMS.length; k++) for (JSONObject r : out.values()) {
            boolean given = pairs.containsKey(r.getString("id"));
            if (k < ROOMS.length) { if (index(r.optString("name")) == k && (given || !has(pairs, r.optString("name")))) l.add(r); continue; }
            if (index(r.optString("name")) >= 0) {
                if (given || !has(pairs, r.optString("name"))) continue;
                r = new JSONObject(r.toString()).put("name", r.optString("ble").isEmpty() ? "Sensor" : r.optString("ble")); // its name belongs to another sensor
            }
            l.add(r);
        }
        return new JSONArray(l);
    }

    private static boolean has(Map<String, String> pairs, String name) {
        for (String v : pairs.values()) if (v.equalsIgnoreCase(name)) return true;
        return false;
    }
}
