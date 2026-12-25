package io.github.zonnestralen.luchtig;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Settings and the weather the alerts need. The app's cards ask the same code, so they never disagree. */
final class Engine {
    static final String DEFAULTS = "{"
            + "\"locMode\":\"gps\",\"home\":{\"name\":\"Leiderdorp\",\"lat\":52.158,\"lon\":4.529},"
            + "\"commuteOn\":true,\"commuteDays\":[1,2,3,4,5],\"commuteTime\":\"17:00\",\"lead\":30,\"duration\":60,"
            + "\"from\":{\"name\":\"Rotterdam\",\"lat\":51.920,\"lon\":4.540},\"to\":{\"name\":\"Leiderdorp\",\"lat\":52.158,\"lon\":4.529},"
            + "\"rainMm\":0.3,\"windBft\":6,"
            + "\"runOn\":true,\"runDays\":[1,2,3,4,5,6,7],\"runPlace\":{\"name\":\"AWD, Noordwijk side\",\"lat\":52.300,\"lon\":4.540},"
            + "\"runMin\":1,\"windDrop\":5,\"windCap\":7,\"feelsMin\":5,\"feelsMax\":18,\"sunBonus\":true,\"coldBelow\":5,\"overcastFrom\":75,\"energyOn\":true,\"energyWhen\":\"nights\"}";

    private Engine() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("luchtig", Context.MODE_PRIVATE); }

    static JSONObject cfg(Context c) {
        try {
            JSONObject o = new JSONObject(DEFAULTS);
            JSONObject saved = new JSONObject(prefs(c).getString("cfg", "{}"));
            for (Iterator<String> k = saved.keys(); k.hasNext(); ) { String x = k.next(); if (!saved.isNull(x)) o.put(x, saved.get(x)); }
            return o;
        } catch (Exception e) {
            try { return new JSONObject(DEFAULTS); } catch (Exception never) { return new JSONObject(); }
        }
    }

    static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(12000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("weather service answered " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { h.disconnect(); }
    }

    private static String ll(JSONObject p, String k) { return String.format(Locale.US, "%.3f", p.optDouble(k)); }

    /** Open-Meteo for several places in one call; always a list, in the order asked. */
    static JSONArray forecast(JSONObject... places) throws Exception {
        StringBuilder la = new StringBuilder(), lo = new StringBuilder();
        for (JSONObject p : places) {
            if (la.length() > 0) { la.append(','); lo.append(','); }
            la.append(ll(p, "lat"));
            lo.append(ll(p, "lon"));
        }
        Object o = new JSONTokener(get("https://api.open-meteo.com/v1/forecast?latitude=" + la + "&longitude=" + lo
                + "&hourly=temperature_2m,apparent_temperature,dew_point_2m,precipitation,precipitation_probability,snowfall,weather_code,wind_speed_10m,wind_gusts_10m,wind_direction_10m,cloud_cover_low,cloud_cover_mid,cloud_cover_high,visibility,is_day"
                + "&minutely_15=precipitation&timeformat=unixtime&timezone=Europe%2FAmsterdam&past_days=1&forecast_days=9")).nextValue();
        return o instanceof JSONArray ? (JSONArray) o : new JSONArray().put(o);
    }

    /** Buienradar's next two hours, or null: the model's rain is the fallback. */
    static List<double[]> radar(JSONObject p, long now) {
        try {
            List<double[]> r = Logic.raintext(get("https://gpsgadget.buienradar.nl/data/raintext?lat="
                    + String.format(Locale.US, "%.2f", p.optDouble("lat")) + "&lon=" + String.format(Locale.US, "%.2f", p.optDouble("lon"))), now);
            return r.isEmpty() ? null : r;
        } catch (Exception e) { return null; }
    }

    static JSONObject place(JSONObject cfg, String key) {
        JSONObject p = cfg.optJSONObject(key);
        return p == null ? new JSONObject() : p;
    }

    private static JSONObject towards(JSONObject p, double km, double deg) throws Exception {
        double[] x = Logic.away(p.optDouble("lat"), p.optDouble("lon"), km, deg);
        return new JSONObject().put("lat", x[0]).put("lon", x[1]);
    }

    static JSONObject[] runs(JSONObject cfg, long now, long sunrise, long... at) throws Exception { return runs(cfg, now, new long[]{sunrise}, at); }

    /** Run score for the hour that starts at each given moment; a run around one of the sunrises also gets the chance to see it. */
    static JSONObject[] runs(JSONObject cfg, long now, long[] sunrises, long... at) throws Exception {
        JSONObject p = place(cfg, "runPlace");
        double az = Logic.sunAzimuth(sunrises[0], p.optDouble("lat")); // moves less than 5 degrees in a week
        JSONArray all = forecast(p, towards(p, 25, az), towards(p, 80, az));
        JSONObject om = all.getJSONObject(0);
        List<double[]> radar = radar(p, now);
        JSONObject[] out = new JSONObject[at.length];
        for (int i = 0; i < at.length; i++) {
            long dawn = 0;
            for (long s : sunrises) if (Math.abs(at[i] - s) < 1800) dawn = s;
            double sun = dawn == 0 ? Double.NaN : Logic.sunChance(om, all.getJSONObject(1), all.getJSONObject(2), dawn);
            out[i] = Logic.run(Logic.window(om, radar, at[i], at[i] + 3600), cfg, sun);
            if (dawn != 0) out[i].put("sun", Logic.sunText(dawn, sun)).put("sunLikely", sun >= 0.6);
            if (!Double.isNaN(sun)) out[i].put("sunChance", Logic.percent(sun));
            out[i].put("at", at[i]).put("place", p.optString("name"));
        }
        return out;
    }

    static JSONObject commute(JSONObject cfg, long now, long dep) throws Exception {
        JSONObject a = place(cfg, "from"), b = place(cfg, "to");
        JSONArray om = forecast(a, b);
        long end = dep + Math.max(15, cfg.optInt("duration", 60)) * 60L;
        Logic.Win[] w = {Logic.window(om.getJSONObject(0), radar(a, now), dep, end), Logic.window(om.getJSONObject(1), radar(b, now), dep, end)};
        return Logic.commute(new String[]{a.optString("name"), b.optString("name")}, w, cfg).put("at", dep);
    }

    /** For the app's cards: running now, at the next sunrise and on the mornings ahead, and the next drive home. */
    static JSONObject checks(Context c) throws Exception {
        JSONObject cfg = cfg(c), o = new JSONObject();
        long now = System.currentTimeMillis() / 1000;
        JSONObject p = place(cfg, "runPlace");
        long sun = Logic.nextSunrise(now, p.optDouble("lat"), p.optDouble("lon"), null);
        try {
            long[] ahead = Logic.mornings(now, p.optDouble("lat"), p.optDouble("lon")), dawns = new long[ahead.length + 1], at = new long[ahead.length + 2];
            at[0] = now;
            at[1] = dawns[0] = sun;
            for (int i = 0; i < ahead.length; i++) at[i + 2] = dawns[i + 1] = ahead[i];
            JSONObject[] r = runs(cfg, now, dawns, at);
            o.put("now", r[0]).put("sunrise", r[1]).put("mornings", Logic.compare(Arrays.copyOfRange(r, 2, r.length), now));
        } catch (Exception e) { o.put("runError", String.valueOf(e.getMessage())); }
        long dep = Logic.nextCommute(now, cfg, 0);
        if (dep > 0) try { o.put("commute", commute(cfg, now, dep)); } catch (Exception e) { o.put("commuteError", String.valueOf(e.getMessage())); }
        return o;
    }
}
