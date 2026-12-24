package io.github.zonnestralen.klimaat;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The temperature and humidity outside, for the condensation index and the airing advice: the outdoor sensor while it comes in, otherwise
 * the current weather from Open-Meteo for the place in Settings. Also the forecast for tonight and, for the
 * graph of the condensation index, the temperature of the past weeks. Kept in the preference "weather"; the past
 * hours go into the history under the name PAST.
 */
class Weather {
    static final long SENSOR = 2 * 3600000L, KEEP = 3 * 3600000L, RENEW = 45 * 60000L, FORECAST = 2 * 3600000L;
    static final String PAST = "weather";
    /** Replaced in the emulator test. */
    static String base = "https://api.open-meteo.com/v1/forecast";
    private static Thread busy;

    /** {temp, hum, t, from}, or null when unknown. */
    static JSONObject outside(Context c, long now) throws JSONException {
        JSONObject o = sensor(c, now);
        if (o != null) return o;
        JSONObject w = Engine.obj(c, "weather"), p = Engine.cfg(c).getJSONObject("place");
        return w.has("temp") && same(w, p) && now - w.optLong("t") < KEEP ? w.put("from", p.optString("name")) : null;
    }

    private static JSONObject sensor(Context c, long now) throws JSONException {
        JSONArray a = Engine.sensors(c);
        JSONObject last = Engine.obj(c, "last"), best = null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.getJSONObject(i), l = last.optJSONObject(r.getString("id"));
            if (!r.optBoolean("outdoor") || l == null || now - l.optLong("t") >= SENSOR) continue;
            if (best == null || l.optLong("t") > best.getLong("t"))
                best = new JSONObject().put("temp", l.getDouble("temp")).put("hum", l.opt("hum")).put("t", l.getLong("t")).put("from", r.optString("name"));
        }
        return best;
    }

    private static boolean same(JSONObject w, JSONObject p) { return w.optDouble("lat") == p.optDouble("lat") && w.optDouble("lon") == p.optDouble("lon"); }

    /** The forecast per hour: [[t, temp, humidity, rain in the hour before], ...]; empty when there is none for this place. */
    static double[][] hours(Context c) throws JSONException {
        JSONObject w = Engine.obj(c, "weather");
        JSONArray h = w.optJSONArray("hours");
        if (h == null || !same(w, Engine.cfg(c).getJSONObject("place"))) return new double[0][];
        double[][] a = new double[h.length()][];
        for (int i = 0; i < a.length; i++) { JSONArray x = h.getJSONArray(i); a[i] = new double[] { x.getDouble(0), x.getDouble(1), x.optDouble(2), x.optDouble(3, 0) }; }
        return a;
    }

    private static boolean needed(Context c, long now) throws JSONException {
        JSONObject cfg = Engine.cfg(c), w = Engine.obj(c, "weather");
        JSONArray a = Engine.sensors(c);
        boolean any = false;
        for (int i = 0; i < a.length(); i++) if (Rules.glass(a.getJSONObject(i)) > 0 || Air.on(a.getJSONObject(i))) any = true;
        return any && !(same(w, cfg.getJSONObject("place")) && full(w) && now >= w.optLong("t") && now - w.optLong("t") < (sensor(c, now) == null ? RENEW : FORECAST));
    }

    /** An earlier version of the app stored the temperature only. */
    private static boolean full(JSONObject w) {
        JSONArray h = w.optJSONArray("hours"), x = h == null ? null : h.optJSONArray(0);
        return x != null && x.length() > 3;
    }

    /** Fetches the weather in the background if it is needed; done runs on that thread after it came in. */
    static synchronized void refresh(Context c, Runnable done) {
        if (busy()) return;
        try { if (!needed(c, System.currentTimeMillis())) return; } catch (JSONException e) { return; }
        busy = new Thread(() -> {
            try {
                JSONObject p = Engine.cfg(c).getJSONObject("place");
                boolean first = !same(Engine.obj(c, "weather"), p) || !Engine.obj(c, "weather").has("hours");
                JSONObject j = new JSONObject(get(base + String.format(Locale.US, "?latitude=%.3f&longitude=%.3f&current=temperature_2m,relative_humidity_2m&hourly=temperature_2m,relative_humidity_2m,precipitation&timeformat=unixtime&forecast_days=3&past_days=%d",
                    p.getDouble("lat"), p.getDouble("lon"), first ? 31 : 3)));
                store(c, p, j, System.currentTimeMillis(), first);
                if (done != null) done.run();
            } catch (Exception e) { android.util.Log.w("Klimaat", "no weather: " + e); } // the next check tries again
        }, "weather");
        busy.start();
    }

    /** Keeps an answer of the weather service. first: the first one for this place, so what is stored of another place goes. */
    static void store(Context c, JSONObject p, JSONObject j, long now, boolean first) throws JSONException {
        JSONArray at = j.getJSONObject("hourly").getJSONArray("time"), temp = j.getJSONObject("hourly").getJSONArray("temperature_2m"), hours = new JSONArray(),
            hum = j.getJSONObject("hourly").optJSONArray("relative_humidity_2m"), rain = j.getJSONObject("hourly").optJSONArray("precipitation");
        List<SensorLog.Sample> past = new ArrayList<>();
        for (int i = 0; i < at.length(); i++) {
            if (temp.isNull(i)) continue;
            long t = at.getLong(i) * 1000;
            if (t <= now) past.add(new SensorLog.Sample(t, temp.getDouble(i), 0));
            if (t > now - 3600000L) hours.put(new JSONArray().put(t).put(temp.getDouble(i)).put(hum == null ? JSONObject.NULL : hum.get(i)).put(rain == null ? JSONObject.NULL : rain.get(i)));
        }
        if (first) History.get(c).forget(PAST); // another place
        History.get(c).fill(PAST, past, 30 * 60000L);
        JSONObject w = new JSONObject().put("hours", hours).put("temp", j.getJSONObject("current").getDouble("temperature_2m")).put("hum", j.getJSONObject("current").opt("relative_humidity_2m")).put("t", now).put("lat", p.getDouble("lat")).put("lon", p.getDouble("lon"));
        Engine.prefs(c).edit().putString("weather", w.toString()).apply();
    }

    static synchronized boolean busy() { return busy != null && busy.isAlive(); }

    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(6000);
        h.setReadTimeout(6000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("weather service answered " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { h.disconnect(); }
    }
}
