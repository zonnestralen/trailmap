package io.github.zonnestralen.charge;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import org.json.JSONObject;

/** Home-screen widget: tonight's advice and the estimated battery level. Tap to open the app on the battery input. */
public class ChargeWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        final PendingResult pr = goAsync();
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                update(app, Engine.compute(app, 1));
            } finally {
                pr.finish();
            }
        }).start();
    }

    static void update(Context c, JSONObject s) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, ChargeWidget.class));
        if (ids == null || ids.length == 0) return;
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.charge_widget);
        JSONObject a = s.optJSONObject("advice");
        JSONObject bat = s.optJSONObject("battery");
        if (bat != null && !bat.optBoolean("unset"))
            v.setTextViewText(R.id.w_pct, (bat.optBoolean("estimated") ? "~" : "") + Math.round(bat.optDouble("pct")) + "%");
        else v.setTextViewText(R.id.w_pct, "–%");
        if (a != null) {
            v.setTextViewText(R.id.w_title, a.optString("title"));
            v.setTextColor(R.id.w_title, a.optBoolean("charge") ? 0xFF5AA9FF : 0xFFF2F2F2);
            String t = a.optString("short", a.optString("text"));
            if (bat != null && bat.optBoolean("unset")) t = "Tap to enter your battery %";
            else if ("close".equals(s.optString("confidence"))) t += " · close call";
            v.setTextViewText(R.id.w_text, t);
        } else {
            v.setTextViewText(R.id.w_title, "Charge Planner");
            v.setTextViewText(R.id.w_text, s.optString("error", "Open the app"));
        }
        v.setTextViewText(R.id.w_time, "Updated " + Engine.fmt("HH:mm").format(new java.util.Date()) + " · tap to update %");
        Intent open = new Intent(c, MainActivity.class).putExtra("battery", true)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 12, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        m.updateAppWidget(ids, v);
    }
}
