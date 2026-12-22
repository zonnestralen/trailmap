package io.github.zonnestralen.klimaat;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The temperature outside, for the condensation alert: the outdoor sensor while it comes in, otherwise
 * the current temperature from Open-Meteo for the place in Settings. Kept in the preference "weather".
 */
class Weather {
    static final long SENSOR = 2 * 3600000L, KEEP = 3 * 3600000L, RENEW = 45 * 60000L;
    /** Replaced in the emulator test. */
    static String base = "https://api.open-meteo.com/v1/forecast";
    private static Thread busy;

    /** {temp, t, from}, or null when unknown. */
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
                best = new JSONObject().put("temp", l.getDouble("temp")).put("t", l.getLong("t")).put("from", r.optString("name"));
        }
        return best;
    }

    private static boolean same(JSONObject w, JSONObject p) { return w.optDouble("lat") == p.optDouble("lat") && w.optDouble("lon") == p.optDouble("lon"); }

    private static boolean needed(Context c, long now) throws JSONException {
        JSONObject cfg = Engine.cfg(c), w = Engine.obj(c, "weather");
        JSONArray a = Engine.sensors(c);
        boolean any = false;
        for (int i = 0; i < a.length(); i++) if (Rules.glass(a.getJSONObject(i), cfg) > 0) any = true;
        return any && sensor(c, now) == null && !(same(w, cfg.getJSONObject("place")) && now - w.optLong("t") < RENEW);
    }

    /** Fetches the temperature in the background if it is needed; done runs on that thread after it came in. */
    static synchronized void refresh(Context c, Runnable done) {
        if (busy()) return;
        try { if (!needed(c, System.currentTimeMillis())) return; } catch (JSONException e) { return; }
        busy = new Thread(() -> {
            try {
                JSONObject p = Engine.cfg(c).getJSONObject("place");
                JSONObject j = new JSONObject(get(base + String.format(Locale.US, "?latitude=%.3f&longitude=%.3f&current=temperature_2m", p.getDouble("lat"), p.getDouble("lon"))));
                JSONObject w = new JSONObject().put("temp", j.getJSONObject("current").getDouble("temperature_2m")).put("t", System.currentTimeMillis()).put("lat", p.getDouble("lat")).put("lon", p.getDouble("lon"));
                Engine.prefs(c).edit().putString("weather", w.toString()).apply();
                if (done != null) done.run();
            } catch (Exception e) { android.util.Log.w("Klimaat", "no weather: " + e); } // the next check tries again
        }, "weather");
        busy.start();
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
