package io.github.zonnestralen.luchtig;

import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Home-screen widget: the weather now, rain in the coming hours and, when there is room, the next run and drive home.
 * A job fetches new weather every half hour, only with a connection. Until then the widget shows the last weather with its time.
 */
public class Widget extends AppWidgetProvider {
    static final String REFRESH = "io.github.zonnestralen.luchtig.REFRESH";
    private static final int JOB = 7001;
    private static final long FRESH = 20 * 60, ROWS = 2 * 3600; // seconds
    private static final ExecutorService BG = Executors.newSingleThreadExecutor();
    private static final int[][] ROW = {{R.id.w_row1, R.id.w_name1, R.id.w_text1}, {R.id.w_row2, R.id.w_name2, R.id.w_text2}};

    static int[] ids(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m == null ? null : m.getAppWidgetIds(new ComponentName(c, Widget.class));
        return ids == null ? new int[0] : ids;
    }

    // ---------- events

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        plan(c);
        draw(c, null);
        fetchLater(c, false);
    }

    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { m.updateAppWidget(id, build(c, memory(c), now(), size(o)[0], size(o)[1], null)); }

    @Override public void onDisabled(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s != null) s.cancel(JOB);
    }

    @Override public void onReceive(Context c, Intent i) {
        if (!REFRESH.equals(i.getAction())) { super.onReceive(c, i); return; }
        draw(c, "Refreshing\u2026");
        fetchLater(c, true);
    }

    /** Fetch while the broadcast stays open, so that Android keeps the app awake for it. */
    private void fetchLater(Context c, boolean always) {
        final Context app = c.getApplicationContext();
        final PendingResult pr = goAsync();
        BG.execute(() -> {
            try { if (always || now() - memory(app).optLong("at") > FRESH) fetch(app); } finally { draw(app, null); if (pr != null) pr.finish(); }
        });
    }

    /** From the app: new settings or a new place count at once, otherwise only when the widget is behind. */
    static void nudge(Context c, boolean always) {
        final Context app = c.getApplicationContext();
        if (ids(app).length == 0) return;
        plan(app);
        BG.execute(() -> { if (always || now() - memory(app).optLong("at") > FRESH) fetch(app); draw(app, null); });
    }

    static void plan(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s == null || (android.os.Build.VERSION.SDK_INT >= 24 && s.getPendingJob(JOB) != null)) return;
        s.schedule(new JobInfo.Builder(JOB, new ComponentName(c, Job.class)).setPeriodic(30 * 60000L).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
    }

    /** The half-hourly update. */
    public static class Job extends JobService {
        @Override public boolean onStartJob(JobParameters p) {
            if (ids(this).length == 0) return false;
            BG.execute(() -> { try { fetch(this); } finally { draw(this, null); jobFinished(p, false); } });
            return true;
        }
        @Override public boolean onStopJob(JobParameters p) { return false; } // the next half hour comes by itself
    }

    // ---------- the weather

    static long now() { return System.currentTimeMillis() / 1000; }

    static JSONObject memory(Context c) {
        try { return new JSONObject(Engine.prefs(c).getString("widget", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private static JSONObject seen(Context c) {
        try { return new JSONObject(Engine.prefs(c).getString("here", "{}")); } catch (Exception e) { return null; }
    }

    /** False when there is no new weather; the old stays. */
    static boolean fetch(Context c) {
        try {
            long now = now();
            JSONObject cfg = Engine.cfg(c), p = Board.place(cfg, seen(c), now), old = memory(c), station = null;
            JSONObject om = Engine.forecast(p).getJSONObject(0);
            try { station = Board.station(new JSONObject(Engine.get("https://data.buienradar.nl/2.0/feed/json")), p.optDouble("lat"), p.optDouble("lon"), now); } catch (Exception ignored) { } // then the forecast's temperature
            JSONObject o = Board.make(p.optString("name"), om, Engine.radar(p, now), station, now);
            // The run and the drive change slowly: every two hours, after new settings, and when their moment has passed.
            String key = String.valueOf(cfg.toString().hashCode());
            boolean keep = key.equals(old.optString("key")) && now - old.optLong("rowsAt") < ROWS && later(old.optJSONObject("run"), now) && later(old.optJSONObject("drive"), now);
            if (keep) o.put("run", old.opt("run")).put("drive", old.opt("drive")).put("rowsAt", old.optLong("rowsAt")).put("key", key);
            else {
                boolean whole = true;
                JSONObject r = Engine.place(cfg, "runPlace");
                long sun = cfg.optBoolean("runOn", true) ? Logic.nextSunrise(now, r.optDouble("lat"), r.optDouble("lon"), cfg.optJSONArray("runDays")) : 0;
                if (sun > 0) try { o.put("run", Board.run(Engine.runs(cfg, now, sun, sun)[0], now)); } catch (Exception e) { whole = false; }
                long dep = cfg.optBoolean("commuteOn", true) ? Logic.nextCommute(now, cfg, 0) : 0;
                if (dep > 0) try { o.put("drive", Board.drive(Engine.commute(cfg, now, dep), now)); } catch (Exception e) { whole = false; }
                o.put("rowsAt", whole ? now : 0).put("key", key);
            }
            Engine.prefs(c).edit().putString("widget", o.toString()).apply();
            return true;
        } catch (Exception e) { return false; }
    }

    private static boolean later(JSONObject row, long now) { return row == null || row.optLong("t") > now; }

    // ---------- the picture

    /** Width and height in dp of the widget on an upright phone. */
    private static int[] size(Bundle o) {
        int w = o == null ? 0 : o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), h = o == null ? 0 : o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
        return new int[]{w > 0 ? w : 300, h > 0 ? h : 150};
    }

    static void draw(Context c, String busy) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        if (m == null) return;
        JSONObject o = memory(c);
        for (int id : ids(c)) { int[] s = size(m.getAppWidgetOptions(id)); m.updateAppWidget(id, build(c, o, now(), s[0], s[1], busy)); }
    }

    static RemoteViews build(Context c, JSONObject o, long now, int w, int h, String busy) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.luchtig_widget);
        PendingIntent open = PendingIntent.getActivity(c, 30, new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_root, open);
        v.setOnClickPendingIntent(R.id.w_refresh, PendingIntent.getBroadcast(c, 31, new Intent(c, Widget.class).setAction(REFRESH), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        boolean wide = w >= 230, empty = !o.has("temp"), old = now - o.optLong("at") > Board.STALE;
        String place = busy != null ? busy : empty ? "Tap to refresh" : old ? "Not updated since " + Board.when(o.optLong("at"), now) : o.optString("place") + ", " + Logic.clock(o.optLong("at"));
        v.setViewVisibility(R.id.w_col, wide ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.w_foot, wide ? View.GONE : View.VISIBLE);
        for (int id : new int[]{R.id.w_place, R.id.w_foot}) { v.setTextViewText(id, place); v.setTextColor(id, old && !empty && busy == null ? 0xFFFFD98A : 0xFFFFFFFF); }
        if (empty) {
            v.setTextViewText(R.id.w_temp, "–");
            v.setTextViewText(R.id.w_facts, "");
            v.setTextViewText(R.id.w_rain, busy != null ? "" : "No weather yet");
            for (int id : new int[]{R.id.w_icon, R.id.w_chart, R.id.w_row1, R.id.w_row2}) v.setViewVisibility(id, View.GONE);
            return v;
        }
        int code = o.optInt("code");
        boolean day = o.optBoolean("day");
        v.setInt(R.id.w_root, "setBackgroundResource", code >= 3 ? day ? R.drawable.widget_grey : R.drawable.widget_night_grey : day ? R.drawable.widget_day : R.drawable.widget_night);
        float d = c.getResources().getDisplayMetrics().density;
        v.setViewVisibility(R.id.w_icon, View.VISIBLE);
        v.setImageViewBitmap(R.id.w_icon, WidgetArt.icon(code, day, Math.round(44 * d)));
        v.setTextViewText(R.id.w_temp, Board.degrees(o.optDouble("temp")));
        v.setTextViewText(R.id.w_facts, o.optString("facts"));
        String total = o.optString("total");
        v.setTextViewText(R.id.w_rain, o.optString("rain") + (wide && !total.isEmpty() ? " (" + total + ")" : ""));
        // What is left below the header decides what else fits. Font size in Android's settings makes the text parts taller.
        float font = Math.max(1, c.getResources().getConfiguration().fontScale), left = h - 24 - 46 * font - (wide ? 24 : 58) * font;
        JSONObject[] rows = {o.optJSONObject("run"), o.optJSONObject("drive")};
        int n = 0;
        float each = 24 * font;
        for (int i = 0; i < rows.length; i++) {
            boolean show = wide && rows[i] != null && rows[i].optLong("t") > now && left >= 52 + (n + 1) * each;
            v.setViewVisibility(ROW[i][0], show ? View.VISIBLE : View.GONE);
            if (!show) continue;
            n++;
            v.setTextViewText(ROW[i][1], rows[i].optString("name"));
            v.setTextViewText(ROW[i][2], rows[i].optString("text"));
            v.setTextColor(ROW[i][2], rows[i].optInt("tone") == 2 ? 0xFFFFD98A : 0xFFFFFFFF);
        }
        left -= n * each;
        boolean chart = left >= 36;
        v.setViewVisibility(R.id.w_chart, chart ? View.VISIBLE : View.GONE);
        if (chart) {
            int cw = Math.round((w - 24) * d), ch = Math.round(Math.min(left, 150) * d);
            v.setImageViewBitmap(R.id.w_chart, o.optBoolean("dry") ? WidgetArt.strip(o.optJSONArray("strip"), cw, ch, d * font) : WidgetArt.rain(o, cw, ch, d * font));
            v.setContentDescription(R.id.w_chart, o.optBoolean("dry") ? "Weather in the coming hours" : "Rain in the coming 6 hours");
        }
        return v;
    }
}
