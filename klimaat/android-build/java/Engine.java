package io.github.zonnestralen.klimaat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Everything that happens with a reading, wherever it came from (app on screen or background check):
 * remember it, store it in the history, and see whether it should raise an alert.
 * Preferences: cfg (settings), sensors (the rooms, in order), last (newest reading per sensor), alert (alert state).
 */
class Engine {
    private static final String CH = "alerts", CH_QUIET = "alerts_quiet";
    /** ThermoPro sensors heard that are not a room yet. Only kept while the app runs. */
    private static final Map<String, JSONObject> found = new HashMap<>();
    private static final Map<String, Long> seen = new HashMap<>();
    private static long widgetAt;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("klimaat", Context.MODE_PRIVATE); }

    static JSONObject cfg(Context c) { return Rules.config(prefs(c).getString("cfg", null)); }

    static JSONObject obj(Context c, String key) {
        try { return new JSONObject(prefs(c).getString(key, "{}")); } catch (JSONException e) { return new JSONObject(); }
    }

    static JSONArray sensors(Context c) {
        try { return new JSONArray(prefs(c).getString("sensors", "[]")); } catch (JSONException e) { return new JSONArray(); }
    }

    static JSONObject sensor(Context c, String id) {
        JSONArray a = sensors(c);
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return a.optJSONObject(i);
        return null;
    }

    static synchronized void saveSensors(Context c, JSONArray a) {
        prefs(c).edit().putString("sensors", a.toString()).apply();
        for (int i = 0; i < a.length(); i++) found.remove(a.optJSONObject(i).optString("id"));
    }

    /** Takes in one advert. Returns the sensor id if it belongs to a room, else null. */
    static synchronized String advert(Context c, String id, String name, byte[] raw, int rssi, long now) {
        JSONObject room = sensor(c, id);
        if (room == null && !Thermo.isThermoPro(name)) return null;
        Thermo.Reading r = Thermo.decode(raw);
        try {
            if (room == null) {
                JSONObject f = new JSONObject().put("id", id).put("ble", name).put("rssi", rssi).put("t", now).put("raw", Thermo.hex(raw));
                if (r != null) f.put("temp", r.temp).put("hum", r.hum).put("bat", r.bat);
                else if (found.containsKey(id)) return null; // keep an earlier good reading
                found.put(id, f);
                return null;
            }
            if (r == null) return null;
            Long before = seen.get(id);
            if (before != null && now - before < 2000 && now >= before) return id; // they repeat themselves several times a second
            seen.put(id, now);

            JSONObject last = obj(c, "last"), l = last.optJSONObject(id);
            long stored = l == null ? 0 : l.optLong("stored");
            if (now - stored >= History.STEP || stored > now) { History.get(c).add(id, now, r.temp, r.hum); stored = now; }
            last.put(id, new JSONObject().put("t", now).put("temp", r.temp).put("hum", r.hum).put("bat", r.bat).put("rssi", rssi).put("stored", stored));

            JSONObject alert = obj(c, "alert"), st = alert.optJSONObject(id);
            if (st == null) st = new JSONObject();
            for (Rules.Event e : Rules.check(room, cfg(c), st, now, r)) show(c, id, e, now);
            JSONObject o = Weather.outside(c, now);
            Rules.Event wet = Rules.condensation(room, cfg(c), st, now, r, o == null ? Double.NaN : o.getDouble("temp"));
            if (wet != null) show(c, id, wet, now);
            alert.put(id, st);
            prefs(c).edit().putString("last", last.toString()).putString("alert", alert.toString()).apply();
        } catch (JSONException e) { throw new IllegalStateException(e); }
        if (now - widgetAt > 60000 || now < widgetAt) { widgetAt = now; ClimateWidget.update(c); }
        return id;
    }

    /** Every ThermoPro sensor heard since then, room or not: {id, ble, name, temp, hum, bat}. */
    static synchronized List<JSONObject> nearby(Context c, long since) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = sensors(c);
        JSONObject last = obj(c, "last");
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.getJSONObject(i), l = last.optJSONObject(r.getString("id"));
            if (l != null && l.optLong("t") >= since)
                out.add(new JSONObject().put("id", r.getString("id")).put("ble", r.optString("ble")).put("name", r.optString("name")).put("temp", l.opt("temp")).put("hum", l.opt("hum")).put("bat", l.opt("bat")));
        }
        for (JSONObject f : found.values())
            if (f.optLong("t") >= since && f.has("temp") && sensor(c, f.getString("id")) == null)
                out.add(new JSONObject().put("id", f.getString("id")).put("ble", f.optString("ble")).put("name", f.optString("ble")).put("temp", f.opt("temp")).put("hum", f.opt("hum")).put("bat", f.opt("bat")));
        return out;
    }

    static synchronized void clearAlerts(Context c, String id) {
        JSONObject alert = obj(c, "alert");
        alert.remove(id);
        prefs(c).edit().putString("alert", alert.toString()).apply();
        for (String k : new String[] { "humHi", "humLo", "tempHi", "tempLo", "bat", "silent", "cond" }) nm(c).cancel(id + k, 1);
    }

    /** After a background check: anything that has gone quiet, old rows, and the widget. */
    static synchronized void afterCheck(Context c, long now, int heard, String problem) {
        try {
            JSONArray a = sensors(c);
            JSONObject last = obj(c, "last"), alert = obj(c, "alert"), cfg = cfg(c);
            for (int i = 0; i < a.length(); i++) {
                String id = a.getJSONObject(i).getString("id");
                long other = 0;
                for (int j = 0; j < a.length(); j++) if (j != i) other = Math.max(other, at(last, a.getJSONObject(j).getString("id")));
                JSONObject st = alert.optJSONObject(id);
                if (st == null) st = new JSONObject();
                Rules.Event e = Rules.silent(a.getJSONObject(i), cfg, st, now, at(last, id), other);
                if (e != null) { show(c, id, e, now); alert.put(id, st); }
            }
            JSONObject chk = new JSONObject().put("t", now).put("heard", heard).put("of", a.length()).put("problem", problem == null ? JSONObject.NULL : problem);
            prefs(c).edit().putString("alert", alert.toString()).putString("check", chk.toString()).apply();
            evening(c, now);
            History.get(c).prune(now);
        } catch (JSONException e) { throw new IllegalStateException(e); }
        ClimateWidget.update(c);
    }

    private static long at(JSONObject last, String id) { JSONObject l = last.optJSONObject(id); return l == null ? 0 : l.optLong("t"); }

    /** Takes a room out, with its history and its notifications. */
    static synchronized void remove(Context c, String id) throws JSONException {
        JSONArray a = sensors(c), b = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!id.equals(a.getJSONObject(i).getString("id"))) b.put(a.getJSONObject(i));
        JSONObject last = obj(c, "last"), alert = obj(c, "alert"), dl = obj(c, "download");
        last.remove(id); alert.remove(id); dl.remove(id); seen.remove(id);
        prefs(c).edit().putString("sensors", b.toString()).putString("last", last.toString()).putString("alert", alert.toString()).putString("download", dl.toString()).apply();
        History.get(c).forget(id);
        clearAlerts(c, id);
    }

    /** How far a room cools at night, kept for ten minutes: it reads a week of history. */
    private static final Map<String, double[]> cools = new HashMap<>();

    private static double cooling(Context c, String id, long now, long[] night) throws JSONException {
        double[] k = cools.get(id);
        if (k != null && now >= k[0] && now - k[0] < 600000) return k[1];
        JSONArray h = History.get(c).read(id, now - 8 * Risk.DAY, 900000L);
        long[] t = new long[h.length()];
        double[] v = new double[t.length];
        for (int i = 0; i < t.length; i++) { t[i] = h.getJSONArray(i).getLong(0); v[i] = h.getJSONArray(i).getDouble(1); }
        k = new double[] { now, Risk.cooling(t, v, now, night) };
        cools.put(id, k);
        return k[1];
    }

    /** The condensation index per room with glazing: {id: {now, pane, wet, night: {index, out, at, temp, cools}}}. Parts that aren't known are left out. */
    static synchronized JSONObject risk(Context c, long now) throws JSONException {
        JSONObject all = new JSONObject(), last = obj(c, "last"), o = Weather.outside(c, now);
        JSONArray a = sensors(c);
        long[] night = Risk.night(now);
        double[] cold = Risk.coldest(Weather.hours(c), night);
        for (int i = 0; i < a.length(); i++) {
            String id = a.getJSONObject(i).getString("id");
            JSONObject l = last.optJSONObject(id), r = new JSONObject();
            double u = Rules.glass(a.getJSONObject(i));
            if (u == 0 || l == null) continue;
            double in = l.getDouble("temp"), hum = l.getDouble("hum");
            if (o != null) {
                double out = o.getDouble("temp");
                r.put("now", Math.round(Risk.index(u, in, hum, out))).put("wet", Math.round(Rules.wetFrom(u, in, out))).put("pane", Rules.pane(u, in, out));
            }
            if (cold != null) {
                double d = cooling(c, id, now, night), later = in + (Double.isNaN(d) ? 0 : d);
                JSONObject n = new JSONObject().put("index", Math.round(Risk.index(u, in, hum, later, cold[0]))).put("out", cold[0]).put("at", (long) cold[1]).put("temp", later).put("pane", Rules.pane(u, later, cold[0]));
                r.put("night", Double.isNaN(d) ? n : n.put("cools", d));
            }
            all.put(id, r);
        }
        return all;
    }

    /**
     * Adds the condensation index to the history points of a room with glazing, as a last value; null where the temperature
     * outside isn't known. That comes from the outdoor sensor, and from the weather service where it has nothing.
     */
    static JSONArray withIndex(Context c, String id, JSONArray points, long from, long bucket) throws JSONException {
        JSONObject room = sensor(c, id);
        double u = room == null ? 0 : Rules.glass(room);
        if (u == 0) return points;
        List<String> ids = new ArrayList<>();
        JSONArray a = sensors(c);
        for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).optBoolean("outdoor")) ids.add(a.getJSONObject(i).getString("id"));
        ids.add(Weather.PAST);
        Double[] out = new Double[points.length()];
        for (String s : ids) {
            JSONArray h = History.get(c).read(s, from - 2 * Risk.HOUR, bucket);
            long[] t = new long[h.length()];
            for (int i = 0; i < t.length; i++) t[i] = h.getJSONArray(i).getLong(0);
            for (int i = 0; i < out.length; i++) {
                int k = out[i] != null ? -1 : Risk.near(t, points.getJSONArray(i).getLong(0), Math.max(bucket, Risk.HOUR));
                if (k >= 0) out[i] = h.getJSONArray(k).getDouble(1);
            }
        }
        for (int i = 0; i < out.length; i++) {
            JSONArray p = points.getJSONArray(i);
            p.put(out[i] == null ? JSONObject.NULL : Math.round(Risk.index(u, p.getDouble(1), p.getDouble(4), out[i])));
        }
        return points;
    }

    /** The evening warning: once per evening, and again only when another room joins. */
    static synchronized void evening(Context c, long now) throws JSONException {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(now);
        JSONObject cfg = cfg(c), eve = obj(c, "eve"), last = obj(c, "last"), risk = risk(c, now);
        if (!Risk.evening(cfg, k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE))) return;
        String day = k.get(Calendar.YEAR) + "-" + k.get(Calendar.DAY_OF_YEAR);
        JSONObject told = day.equals(eve.optString("day")) ? eve.getJSONObject("rooms") : new JSONObject();
        JSONArray a = sensors(c);
        List<JSONObject> l = new ArrayList<>();
        boolean more = false;
        double out = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.getJSONObject(i), r = risk.optJSONObject(s.getString("id")), n = r == null ? null : r.optJSONObject("night");
            if (n == null || !s.optBoolean("alerts", true) || now - at(last, s.getString("id")) > 2 * 3600000L || n.getInt("index") < cfg.optDouble("condAlmost", 85)) continue;
            l.add(new JSONObject().put("name", s.optString("name")).put("index", n.getInt("index")).put("hum", last.getJSONObject(s.getString("id")).getInt("hum")));
            out = n.getDouble("out");
            if (!told.has(s.getString("id"))) { more = true; told.put(s.getString("id"), true); }
        }
        if (!more) return;
        Collections.sort(l, (x, y) -> y.optInt("index") - x.optInt("index"));
        show(c, "all", Risk.warning(l, out, cfg.optDouble("condAlmost", 85)), now);
        prefs(c).edit().putString("eve", new JSONObject().put("day", day).put("rooms", told).toString()).apply();
    }

    static synchronized JSONObject state(Context c) throws JSONException {
        JSONArray f = new JSONArray();
        for (Iterator<JSONObject> it = found.values().iterator(); it.hasNext(); ) f.put(it.next());
        long now = System.currentTimeMillis();
        JSONObject o = Weather.outside(c, now), cfg = cfg(c);
        return new JSONObject().put("outside", o == null ? JSONObject.NULL : o).put("risk", risk(c, now)).put("cfg", cfg).put("sensors", sensors(c)).put("last", obj(c, "last")).put("alert", obj(c, "alert"))
            .put("check", obj(c, "check")).put("download", obj(c, "download")).put("calib", Calibration.view(c)).put("found", f);
    }

    // ---------- notifications ----------

    static NotificationManager nm(Context c) { return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE); }

    static void show(Context c, String id, Rules.Event e, long now) {
        if (!e.on) { nm(c).cancel(id + e.key, 1); return; }
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(now);
        boolean quiet = Rules.quiet(cfg(c), t.get(Calendar.HOUR_OF_DAY) * 60 + t.get(Calendar.MINUTE));
        if (Build.VERSION.SDK_INT >= 26) {
            nm(c).createNotificationChannel(new NotificationChannel(CH, "Room alerts", NotificationManager.IMPORTANCE_HIGH));
            nm(c).createNotificationChannel(new NotificationChannel(CH_QUIET, "Room alerts in quiet hours (silent)", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(c, MainActivity.class).putExtra("room", id).setAction("room:" + id)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification n = new NotificationCompat.Builder(c, quiet ? CH_QUIET : CH)
            .setSmallIcon(R.drawable.ic_stat_klimaat)
            .setContentTitle(e.title)
            .setContentText(e.text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(e.text))
            .setWhen(now).setShowWhen(true)
            .setPriority(quiet ? NotificationCompat.PRIORITY_LOW : NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
            .build();
        nm(c).notify(id + e.key, 1, n);
    }
}
