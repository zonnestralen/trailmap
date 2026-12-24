package io.github.zonnestralen.spits;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.widget.RemoteViews;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Home-screen widget: live traffic delay on the commute, straight from TomTom.
 * Refreshes about every 15 minutes while the phone is awake (inexact, non-waking alarm),
 * when tapped on the refresh time, and whenever the app saves new settings.
 * Direction follows the clock: before noon home → work, after noon work → home.
 */
public class SpitsWidget extends AppWidgetProvider {
    static final String PREFS = "spits";
    static final String ACTION_REFRESH = "io.github.zonnestralen.spits.REFRESH";

    // Same palette as the app's dark theme
    static final int GREEN = 0xFF3DDC84, AMBER = 0xFFFFB340, RED = 0xFFFF3B5C, GREY = 0xFF8E8E93;

    /** "+18 min" with a smaller, muted "min", like the app. */
    static CharSequence bigDelay(int m) {
        android.text.SpannableString t = new android.text.SpannableString("+" + m + " min");
        int i = t.length() - 3;
        t.setSpan(new android.text.style.RelativeSizeSpan(0.42f), i - 1, t.length(), 0);
        t.setSpan(new android.text.style.ForegroundColorSpan(GREY), i, t.length(), 0);
        return t;
    }

    static void requestRefresh(Context c) {
        c.sendBroadcast(new Intent(c, SpitsWidget.class).setAction(ACTION_REFRESH));
    }

    static PendingIntent refreshIntent(Context c) {
        Intent i = new Intent(c, SpitsWidget.class).setAction(ACTION_REFRESH);
        return PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** The 15-minute timer; marked "auto" so the night pause can skip it (a tap always refreshes). */
    static PendingIntent autoIntent(Context c) {
        Intent i = new Intent(c, SpitsWidget.class).setAction(ACTION_REFRESH).putExtra("auto", true);
        return PendingIntent.getBroadcast(c, 5, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(refreshIntent(c)); // timer from builds before 18
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES, autoIntent(c));
    }

    /** No automatic TomTom calls between 22:00 and 05:00: nobody commutes then, and it saves ~25 calls a night. */
    static boolean night() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 22 || h < 5;
    }

    static boolean hasWidgets(Context c) {
        int[] ids = AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, SpitsWidget.class));
        return ids != null && ids.length > 0;
    }

    @Override
    public void onEnabled(Context c) { schedule(c); }

    @Override
    public void onDisabled(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) { am.cancel(refreshIntent(c)); am.cancel(autoIntent(c)); }
    }

    /**
     * Android also calls this every 30 minutes (updatePeriodMillis), at boot and when a widget is added.
     * Only fetch when the data is old and it isn't night, so it doesn't stack on the 15-minute timer.
     */
    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        schedule(c);
        long at = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("at", 0);
        if (night() || System.currentTimeMillis() - at < 10 * 60 * 1000L) { render(c, false); return; }
        render(c, true);
        fetch(c, goAsync());
    }

    @Override
    public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        if (ACTION_REFRESH.equals(i.getAction())) {
            if (!hasWidgets(c)) return;
            if (i.getBooleanExtra("auto", false) && night()) { render(c, false); return; }
            render(c, true);
            fetch(c, goAsync());
        }
    }

    /** Runs the TomTom call off the main thread, stores the result, redraws. */
    static void fetch(final Context c, final PendingResult pr) { fetch(c, pr, null); }

    /** One fetch at a time: a tap during a running refresh (or widget + alert together) doesn't double the TomTom calls. */
    static final java.util.concurrent.atomic.AtomicBoolean BUSY = new java.util.concurrent.atomic.AtomicBoolean(false);

    static void fetch(final Context c, final PendingResult pr, final Runnable done) {
        final Context app = c.getApplicationContext();
        if (!BUSY.compareAndSet(false, true)) {
            // Another fetch is running: wait for it (max 40 s) and reuse its result.
            new Thread(() -> {
                for (int i = 0; i < 80 && BUSY.get(); i++) { try { Thread.sleep(500); } catch (InterruptedException ignored) { } }
                if (done != null) { try { done.run(); } catch (Exception ignored) { } }
                if (pr != null) pr.finish();
            }).start();
            return;
        }
        new Thread(() -> {
            SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            try {
                String raw = p.getString("config", null);
                if (raw == null) { p.edit().putString("err", "setup").apply(); return; }
                JSONObject cfg = new JSONObject(raw);
                boolean toWork = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 12;
                JSONObject a = cfg.getJSONObject(toWork ? "home" : "work");
                JSONObject b = cfg.getJSONObject(toWork ? "work" : "home");
                JSONArray defs = cfg.optJSONArray("routes");
                JSONObject route = null, best = null;
                String via = "", bestName = "";
                JSONArray routePts = null, bestPts = null;
                int lastCode = 0;
                int n = defs == null ? 0 : defs.length();
                for (int k = 0; k < Math.max(1, n); k++) {
                    String name = "";
                    JSONArray ptsUsed = null;
                    if (n > 0) {
                        JSONObject def = defs.getJSONObject(k);
                        name = def.optString("name", "");
                        JSONArray pts = def.optJSONArray("via");
                        ptsUsed = pts;
                    }
                    JSONObject cand;
                    try {
                        cand = route(p, cfg.getString("key"), a, b, ptsUsed, toWork, "&departAt=now&instructionsType=coded");
                    } catch (Refused x) {
                        lastCode = x.code;
                        if (x.fatal()) break;
                        continue;
                    }
                    String label = name.isEmpty() || "TomTom".equals(name) ? mainRoads(cand) : name;
                    if (k == 0) { route = cand; via = label; routePts = ptsUsed; }
                    if (best == null || cand.getJSONObject("summary").optInt("travelTimeInSeconds", 0)
                            < best.getJSONObject("summary").optInt("travelTimeInSeconds", 0)) {
                        best = cand;
                        bestName = label;
                        bestPts = ptsUsed;
                    }
                }
                boolean regOk = route != null;
                if (route == null) { route = best; via = bestName; routePts = bestPts; }
                int gain = 0;
                if (route != null && best != null && best != route) {
                    gain = route.getJSONObject("summary").optInt("travelTimeInSeconds", 0)
                            - best.getJSONObject("summary").optInt("travelTimeInSeconds", 0);
                }
                if (route == null) {
                    p.edit().putString("err", lastCode == 403 || lastCode == 401 ? "key" : lastCode == 429 ? "limit" : "http " + lastCode).apply();
                    return;
                }
                JSONObject s = route.getJSONObject("summary");
                long now = System.currentTimeMillis();
                if (regOk) SpitsLog.add(p, toWork, cfg.optString("workName", "work"), s.optInt("travelTimeInSeconds", 0),
                        best.getJSONObject("summary").optInt("travelTimeInSeconds", 0), bestName);
                p.edit()
                        .putInt("delay", Math.max(0, s.optInt("travelTimeInSeconds", 0) - s.optInt("noTrafficTravelTimeInSeconds", s.optInt("travelTimeInSeconds", 0))))
                        .putInt("travel", s.optInt("travelTimeInSeconds", 0))
                        .putInt("usual", s.optInt("historicTrafficTravelTimeInSeconds", 0))
                        .putLong("at", now)
                        .putBoolean("toWork", toWork)
                        .putString("toName", cfg.optString("workName", "work"))
                        .putString("via", via)
                        .putString("alt", gain >= 180 ? bestName : "")
                        .putInt("altGain", gain)
                        .putString("bestName", bestName)
                        .putInt("bestTravel", best.getJSONObject("summary").optInt("travelTimeInSeconds", 0))
                        .putString("regNav", SpitsNav.mapsUrl(cfg, toWork, route, routePts))
                        .putString("bestNav", SpitsNav.mapsUrl(cfg, toWork, best, bestPts))
                        .remove("err")
                        .apply();
            } catch (Exception e) {
                p.edit().putString("err", "offline").apply();
            } finally {
                BUSY.set(false);
                render(app, false);
                if (done != null) { try { done.run(); } catch (Exception ignored) { } }
                if (pr != null) pr.finish();
            }
        }).start();
    }

    /** TomTom answered with something else than a route. */
    static class Refused extends Exception {
        final int code;
        Refused(int code) { super(code == 401 || code == 403 ? "API key refused" : code == 429 ? "Daily limit hit" : "TomTom answered " + code); this.code = code; }
        /** Asking again for another route would fail the same way. */
        boolean fatal() { return code == 401 || code == 403 || code == 429; }
    }

    /** Fetches a web address; the emulator test puts its own answers here. */
    interface Web { String get(String url) throws Exception; }

    static Web web = url -> {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new Refused(code);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally { h.disconnect(); }
    };

    /** One TomTom route from a to b along the via points (listed from work to home). */
    static JSONObject route(SharedPreferences p, String key, JSONObject a, JSONObject b, JSONArray via, boolean toWork, String extra) throws Exception {
        StringBuilder locs = new StringBuilder();
        locs.append(a.getDouble("lat")).append(",").append(a.getDouble("lon"));
        int m = via == null ? 0 : via.length();
        for (int i = 0; i < m; i++) {
            JSONObject pt = via.getJSONObject(toWork ? m - 1 - i : i);
            locs.append(":circle(").append(pt.getDouble("lat")).append(",").append(pt.getDouble("lon"))
                .append(",").append(pt.optInt("r", 400)).append(")");
        }
        locs.append(":").append(b.getDouble("lat")).append(",").append(b.getDouble("lon"));
        countCall(p);
        return new JSONObject(web.get("https://api.tomtom.com/routing/1/calculateRoute/" + locs
                + "/json?traffic=true&travelMode=car&routeType=fastest&computeTravelTimeFor=all" + extra
                + "&key=" + URLEncoder.encode(key, "UTF-8"))).getJSONArray("routes").getJSONObject(0);
    }

    static void render(Context c, boolean busy) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.spits_widget);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.getDefault());
        String err = p.getString("err", null);
        long at = p.getLong("at", 0);

        if (p.getString("config", null) == null) {
            v.setTextViewText(R.id.w_label, "SpitsTracker");
            v.setTextViewText(R.id.w_delay, "–");
            v.setTextColor(R.id.w_delay, GREY);
            v.setInt(R.id.w_accent, "setColorFilter", 0xFF3A3A3F);
            v.setTextViewText(R.id.w_detail, "Open SpitsTracker to set up");
            v.setTextViewText(R.id.w_time, "");
        } else if (at == 0) {
            v.setTextViewText(R.id.w_label, "SpitsTracker");
            v.setTextViewText(R.id.w_delay, "–");
            v.setTextColor(R.id.w_delay, GREY);
            v.setInt(R.id.w_accent, "setColorFilter", 0xFF3A3A3F);
            v.setTextViewText(R.id.w_detail, busy ? "Loading…" : message(err));
            v.setTextViewText(R.id.w_time, "↻");
        } else {
            int dm = Math.round(p.getInt("delay", 0) / 60f);
            int tm = Math.round(p.getInt("travel", 0) / 60f);
            boolean toWork = p.getBoolean("toWork", true);
            String name = p.getString("toName", "work");
            String via = p.getString("via", "");
            v.setTextViewText(R.id.w_label, (toWork ? "To " + name : "Home") + (via.isEmpty() ? "" : " via " + via));
            v.setTextViewText(R.id.w_delay, bigDelay(dm));
            boolean stale = System.currentTimeMillis() - at > 45 * 60 * 1000L;
            int col = stale ? GREY : dm < 5 ? GREEN : dm < 15 ? AMBER : RED;
            v.setTextColor(R.id.w_delay, col);
            v.setInt(R.id.w_accent, "setColorFilter", col);
            long arrive = System.currentTimeMillis() + p.getInt("travel", 0) * 1000L;
            v.setTextViewText(R.id.w_detail, stale ? tm + " min at " + hm.format(new Date(at)) + " · tap ↻"
                    : tm + " min · arrive " + hm.format(new Date(arrive)));
            String alt = p.getString("alt", "");
            String t = busy ? "updating…" : (err != null ? message(err) + " · " : "")
                    + (alt.isEmpty() ? "" : alt + " −" + Math.round(p.getInt("altGain", 0) / 60f) + " min · ")
                    + hm.format(new Date(at)) + "  ↻";
            v.setTextViewText(R.id.w_time, t);
        }

        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_root,
                PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(R.id.w_time, refreshIntent(c));
        AppWidgetManager.getInstance(c).updateAppWidget(new ComponentName(c, SpitsWidget.class), v);
    }

    /** The two A/N roads the route spends most kilometres on, e.g. "A4 · A44". */
    static String mainRoads(JSONObject route) {
        try {
            JSONObject g = route.optJSONObject("guidance");
            if (g == null) return "";
            JSONArray ins = g.optJSONArray("instructions");
            if (ins == null) return "";
            Map<String, Integer> km = new HashMap<>();
            for (int i = 0; i + 1 < ins.length(); i++) {
                JSONObject a = ins.getJSONObject(i);
                JSONArray rn = a.optJSONArray("roadNumbers");
                if (rn == null) continue;
                String road = null;
                for (int k = 0; k < rn.length(); k++) {
                    String x = rn.optString(k, "");
                    if (x.matches("^[AN]\\d+$")) { road = x; break; }
                }
                if (road == null) continue;
                int d = ins.getJSONObject(i + 1).optInt("routeOffsetInMeters", 0) - a.optInt("routeOffsetInMeters", 0);
                Integer prev = km.get(road);
                km.put(road, (prev == null ? 0 : prev) + d);
            }
            List<Map.Entry<String, Integer>> list = new ArrayList<>(km.entrySet());
            list.sort((x, y) -> y.getValue() - x.getValue());
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < list.size() && i < 2; i++) {
                if (list.get(i).getValue() < 1500) break;
                if (out.length() > 0) out.append(" · ");
                out.append(list.get(i).getKey());
            }
            return out.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** Counts TomTom calls per UTC day (TomTom's daily quota), shown in the app. */
    static synchronized void countCall(SharedPreferences p) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String day = f.format(new Date());
        int n = day.equals(p.getString("useDay", "")) ? p.getInt("useCount", 0) : 0;
        p.edit().putString("useDay", day).putInt("useCount", n + 1).apply();
    }

    static String message(String err) {
        if (err == null) return "";
        switch (err) {
            case "setup": return "Open SpitsTracker to set up";
            case "key": return "API key refused";
            case "limit": return "Daily limit hit";
            case "offline": return "No connection";
            default: return err;
        }
    }
}
