package io.github.zonnestralen.dansrooster;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Home-screen widget: the next starred lesson or party in the colour of its style, and what comes after it when there is room. */
public class NextWidget extends AppWidgetProvider {
    static final String LESSON = "lesson";
    private static final String DRAW = "io.github.zonnestralen.dansrooster.DRAW";
    /** In dp: from this width there is room for a large time on the right, from these heights for four and for three lines. */
    private static final int WIDE = 215, TALL = 105, THREE = 68, HERO = 104, ROW = 40, ROWS = 5;

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { update(c); }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { update(c); }
    @Override public void onReceive(Context c, Intent i) { if (DRAW.equals(i.getAction())) update(c); else super.onReceive(c, i); }

    static void update(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m == null ? null : m.getAppWidgetIds(new ComponentName(c, NextWidget.class));
            if (ids == null || ids.length == 0) return;
            LocalDateTime now = LocalDateTime.now(Store.ZONE);
            List<Logic.Due> next = Logic.coming(Store.data(c), Store.stars(c), now, ROWS + 1);
            for (int id : ids) {
                if (Build.VERSION.SDK_INT >= 31) { m.updateAppWidget(id, new RemoteViews(sizes(c, next, now))); continue; }
                Bundle o = m.getAppWidgetOptions(id); // upright: the smallest width and the largest height
                m.updateAppWidget(id, build(c, next, now, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110)));
            }
            // "Tomorrow" becomes "Today" and a lesson that is over makes place. It need not wake the phone, because nobody looks then.
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.setWindow(AlarmManager.RTC, Logic.redraw(next, now).atZone(Store.ZONE).toInstant().toEpochMilli() + 1000, 10 * 60000L,
                    PendingIntent.getBroadcast(c, 3, new Intent(c, NextWidget.class).setAction(DRAW), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        } catch (Exception ignored) { } // keeps what it shows; drawn again at the next change
    }

    /** Android 12 and up picks the one that fits, also while the widget is being resized. */
    private static Map<SizeF, RemoteViews> sizes(Context c, List<Logic.Due> next, LocalDateTime now) throws Exception {
        Map<SizeF, RemoteViews> v = new HashMap<>();
        List<int[]> all = new ArrayList<>();
        for (int[] s : new int[][]{{100, 40}, {145, 40}, {100, TALL}, {100, 140}, {WIDE, 40}, {WIDE, THREE}, {WIDE, 96}}) all.add(s);
        for (int n = 1; n <= ROWS; n++) all.add(new int[]{WIDE, HERO + n * ROW});
        for (int[] s : all) v.put(new SizeF(s[0], s[1]), build(c, next, now, s[0], s[1]));
        return v;
    }

    static RemoteViews build(Context c, List<Logic.Due> next, LocalDateTime now, int width, int height) throws Exception {
        boolean wide = width >= WIDE, tall = height >= TALL, place = height >= (wide ? THREE : TALL);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.dans_widget), h = new RemoteViews(c.getPackageName(), wide ? R.layout.dans_widget_wide : tall ? R.layout.dans_widget_tall : R.layout.dans_widget_low);
        v.removeAllViews(R.id.d_hero);
        v.removeAllViews(R.id.d_rows);
        if (next.isEmpty()) {
            boolean none = Store.stars(c).length() == 0;
            h.setViewVisibility(R.id.d_time, View.GONE);
            h.setTextViewText(R.id.d_title, none ? "Star your lessons" : "No lessons coming up");
            h.setTextViewText(R.id.d_day, "Dansrooster");
            line(h, none ? "Then your next one shows here" : "Tap to see the timetable", place);
            colour(c, h, R.id.d_back, "setColorFilter", R.color.d_la);
            v.setOnClickPendingIntent(R.id.d_hero, tap(c, ""));
        } else {
            Logic.Due d = next.get(0);
            long days = ChronoUnit.DAYS.between(now.toLocalDate(), d.starts.toLocalDate());
            JSONArray breaks = Store.data(c).optJSONArray("breaks");
            String day = Logic.day(d.starts, now, true);
            if (wide && days > 1) day += ", in " + days + " days";
            else if (width < 145 && !tall && days > 1) day = day.substring(4); // only "11 Jan" fits
            h.setTextViewText(R.id.d_time, d.lesson.getString("time"));
            h.setTextViewText(R.id.d_title, d.lesson.getString("title"));
            h.setTextViewText(R.id.d_day, day);
            if (height >= (wide ? 96 : 140)) { h.setInt(R.id.d_title, "setMaxLines", 2); if (!wide) h.setInt(R.id.d_place, "setMaxLines", 2); } // long names of workshops and parties
            line(h, Logic.place(d, breaks == null ? new JSONArray() : breaks), place);
            colour(c, h, R.id.d_back, "setColorFilter", style(d.lesson));
            v.setOnClickPendingIntent(R.id.d_hero, tap(c, d.lesson.getString("id")));
        }
        v.addView(R.id.d_hero, h);
        int rows = wide ? Math.min(next.size() - 1, (height - HERO) / ROW) : 0;
        for (int i = 1; i <= rows; i++) {
            Logic.Due d = next.get(i);
            RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.dans_widget_row);
            r.setTextViewText(R.id.d_time, d.lesson.getString("time"));
            r.setTextViewText(R.id.d_title, d.lesson.getString("title"));
            r.setTextViewText(R.id.d_day, Logic.day(d.starts, now, true));
            colour(c, r, R.id.d_time, "setTextColor", style(d.lesson));
            r.setOnClickPendingIntent(R.id.d_row, tap(c, d.lesson.getString("id")));
            v.addView(R.id.d_rows, r);
        }
        v.setViewVisibility(R.id.d_rows, rows > 0 ? View.VISIBLE : View.GONE);
        return v;
    }

    private static void line(RemoteViews h, String text, boolean room) {
        h.setTextViewText(R.id.d_place, text);
        h.setViewVisibility(R.id.d_place, room && !text.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** From Android 12 the widget follows the switch between light and dark by itself. */
    private static void colour(Context c, RemoteViews v, int id, String method, int colour) {
        if (Build.VERSION.SDK_INT >= 31) v.setColor(id, method, colour); else v.setInt(id, method, c.getColor(colour));
    }

    private static int style(JSONObject l) {
        switch (l.optString("style")) {
            case "la": return R.color.d_la; case "cuban": return R.color.d_cuban; case "rueda": return R.color.d_rueda; case "lady": return R.color.d_lady;
            case "fusion": return R.color.d_fusion; case "domin": return R.color.d_domin; case "kizomba": return R.color.d_kizomba; case "zouk": return R.color.d_zouk;
            case "brazil": return R.color.d_brazil; case "belly": return R.color.d_belly; case "other": return R.color.d_other;
            default: return R.color.d_gold; // parties and trial evenings
        }
    }

    private static PendingIntent tap(Context c, String id) {
        Intent i = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP).setData(Uri.parse("dansrooster:" + id)); // the address keeps the taps apart
        if (!id.isEmpty()) i.putExtra(LESSON, id);
        return PendingIntent.getActivity(c, 21, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
