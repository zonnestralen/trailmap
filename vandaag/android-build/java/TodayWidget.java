package io.github.zonnestralen.vandaag;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import java.util.Calendar;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Home-screen widget: a line per tile. A tap on a line opens that app. Android refreshes it every half hour. */
public class TodayWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        draw(c);
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 5) return; // nobody looks at night
        PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                CountDownLatch all = new CountDownLatch(5);
                for (Apps.App a : Apps.ALL) if (a.tile) new Thread(() -> {
                    try { Phone.tile(c, a, true); draw(c); } catch (Exception e) { /* the old line stays */ } finally { all.countDown(); }
                }).start();
                all.await(9, TimeUnit.SECONDS); // Android gives a widget ten seconds; later answers are drawn as well while the app lives
            } catch (InterruptedException e) { /* stop waiting */ } finally { pr.finish(); }
        }).start();
    }

    static void draw(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m == null ? null : m.getAppWidgetIds(new ComponentName(c, TodayWidget.class));
        if (ids == null || ids.length == 0) return;
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.today_widget);
        v.removeAllViews(R.id.t_rows);
        int k = 0;
        for (Apps.App a : Apps.ALL) {
            if (!a.tile) continue;
            JSONObject t = null;
            try { t = Phone.saved(c, a).optJSONObject("tile"); } catch (Exception e) { /* no line */ }
            Intent open = c.getPackageManager().getLaunchIntentForPackage(a.pkg);
            if (t == null || open == null) continue;
            RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.today_widget_row);
            boolean old = System.currentTimeMillis() - t.optLong("at") > 3 * 3600000L;
            String value = t.optString("value"), level = t.optString("level");
            r.setTextViewText(R.id.t_name, t.optString("label"));
            r.setTextViewText(R.id.t_title, t.optString("title"));
            r.setTextViewText(R.id.t_value, value);
            r.setInt(R.id.t_dot, "setColorFilter", c.getColor(old ? R.color.w_none : level.equals("bad") ? R.color.w_bad : level.equals("warn") ? R.color.w_warn : level.equals("info") ? R.color.w_info : level.equals("good") ? R.color.w_good : R.color.w_none));
            for (int id : new int[] { R.id.t_title, R.id.t_value }) r.setTextColor(id, c.getColor(old ? R.color.w_mute : R.color.w_ink));
            r.setOnClickPendingIntent(R.id.t_row, PendingIntent.getActivity(c, 100 + k, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            v.addView(R.id.t_rows, r);
            k++;
        }
        v.setViewVisibility(R.id.t_empty, k == 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        v.setOnClickPendingIntent(R.id.t_root, PendingIntent.getActivity(c, 99, new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        m.updateAppWidget(ids, v);
    }
}
