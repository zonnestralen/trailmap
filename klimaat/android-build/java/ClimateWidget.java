package io.github.zonnestralen.klimaat;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Home-screen widget: temperature and humidity per room, from the newest readings. Tap to open the app. */
public class ClimateWidget extends AppWidgetProvider {
    private static final int MAX = 8;

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { update(c); }

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        if (m == null) return;
        int[] ids = m.getAppWidgetIds(new ComponentName(c, ClimateWidget.class));
        if (ids != null && ids.length > 0) m.updateAppWidget(ids, build(c, System.currentTimeMillis()));
    }

    static RemoteViews build(Context c, long now) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.klimaat_widget);
        JSONArray a = Engine.sensors(c);
        JSONObject last = Engine.obj(c, "last"), alert = Engine.obj(c, "alert");
        v.removeAllViews(R.id.k_rows);
        long newest = 0;
        for (int i = 0; i < Math.min(a.length(), MAX); i++) {
            JSONObject s = a.optJSONObject(i), l = last.optJSONObject(s.optString("id"));
            RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.klimaat_widget_row);
            r.setTextViewText(R.id.k_name, s.optString("name"));
            if (l != null) {
                long t = l.optLong("t");
                newest = Math.max(newest, t);
                boolean old = now - t > 90 * 60000L;
                JSONObject st = alert.optJSONObject(s.optString("id"));
                boolean tempOn = st != null && (st.optBoolean("tempHiOn") || st.optBoolean("tempLoOn"));
                boolean humOn = st != null && (st.optBoolean("humHiOn") || st.optBoolean("humLoOn"));
                r.setTextViewText(R.id.k_temp, String.format(Locale.ROOT, "%.1f°", l.optDouble("temp")).replace('-', '\u2212'));
                r.setTextViewText(R.id.k_hum, l.optInt("hum") + "%");
                r.setTextColor(R.id.k_temp, old ? 0xFF7F93B5 : tempOn ? 0xFFFFB340 : 0xFFF2F6FF);
                r.setTextColor(R.id.k_hum, old ? 0xFF7F93B5 : humOn ? 0xFFFFB340 : 0xFFA9C4EE);
            }
            v.addView(R.id.k_rows, r);
        }
        v.setTextViewText(R.id.k_time, a.length() == 0 ? "Open Klimaat to add your sensors"
            : newest == 0 ? "No readings yet" : "Last reading " + new SimpleDateFormat(now - newest < 20 * 3600000L ? "HH:mm" : "d MMM HH:mm", Locale.ENGLISH).format(new Date(newest)));
        v.setOnClickPendingIntent(R.id.k_root, PendingIntent.getActivity(c, 2, new Intent(c, MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }
}
