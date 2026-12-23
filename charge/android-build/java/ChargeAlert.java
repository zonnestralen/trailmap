package io.github.zonnestralen.charge;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import java.util.Calendar;
import org.json.JSONObject;

/**
 * Evening notification with tonight's advice (default 20:00). Refreshes the prices first,
 * so it uses tomorrow's auction prices and the latest forecast. Inexact alarm that may fire
 * in Doze, so no exact-alarm permission is needed (it can be a few minutes late).
 */
public class ChargeAlert extends BroadcastReceiver {
    static final String ACTION = "io.github.zonnestralen.charge.EVENING";
    static final String CHANNEL = "charge_evening";
    static final int NOTIF_ID = 77;

    static final String AGAIN = "io.github.zonnestralen.charge.EVENING_AGAIN";

    /** A second chance 10 minutes later, for when Android stops the first run before its answer is in. */
    static PendingIntent againIntent(Context c) {
        Intent i = new Intent(c, ChargeAlert.class).setAction(AGAIN);
        return PendingIntent.getBroadcast(c, 4, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static PendingIntent alarmIntent(Context c) {
        Intent i = new Intent(c, ChargeAlert.class).setAction(ACTION);
        return PendingIntent.getBroadcast(c, 3, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        JSONObject cfg = Engine.cfg(c);
        if (!cfg.optBoolean("notify", true)) { am.cancel(alarmIntent(c)); return; }
        int m = 20 * 60;
        try {
            String[] x = cfg.optString("notifyAt", "20:00").split(":");
            m = Integer.parseInt(x[0]) * 60 + Integer.parseInt(x[1]);
        } catch (Exception ignored) { }
        Calendar t = Calendar.getInstance(Engine.AMS);
        t.set(Calendar.HOUR_OF_DAY, m / 60);
        t.set(Calendar.MINUTE, m % 60);
        t.set(Calendar.SECOND, 0);
        t.set(Calendar.MILLISECOND, 0);
        if (!t.after(Calendar.getInstance(Engine.AMS))) t.add(Calendar.DAY_OF_YEAR, 1);
        Engine.prefs(c).edit().putLong("alertNext", t.getTimeInMillis()).apply();
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.getTimeInMillis(), alarmIntent(c));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        schedule(c);
        final boolean first = ACTION.equals(i.getAction());
        if (!first && !AGAIN.equals(i.getAction())) return; // boot or app update: only reschedule
        if (!Engine.cfg(c).optBoolean("notify", true)) return;
        final PendingResult pr = goAsync();
        final Context app = c.getApplicationContext();
        final AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (first && am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 600000L, againIntent(c));
        new Thread(() -> {
            try {
                // The second chance works with the prices it has: an answer from older prices beats none.
                JSONObject s = Engine.compute(app, first ? 1 : 0);
                ChargeWidget.update(app, s);
                JSONObject a = s.optJSONObject("advice");
                boolean quiet = "charge".equals(Engine.cfg(app).optString("notifyWhen"))
                        && a != null && !a.optBoolean("charge") && !s.optBoolean("shortfall");
                if (!quiet) notify(app, s);
                if (am != null) am.cancel(againIntent(app));
            } catch (Exception ignored) {
            } finally {
                pr.finish();
            }
        }).start();
    }

    static void notify(Context c, JSONObject s) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Tonight's charging advice", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Evening message: charge tonight or wait for a cheaper night");
            nm.createNotificationChannel(ch);
        }
        String title, text;
        JSONObject a = s.optJSONObject("advice");
        if (a != null) { title = a.optString("title"); text = a.optString("text"); }
        else { title = "Charge Planner"; text = "No plan: " + s.optString("error", "no price data"); }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pOpen = PendingIntent.getActivity(c, 10, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent bat = new Intent(c, MainActivity.class).putExtra("battery", true)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pBat = PendingIntent.getActivity(c, 11, bat, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_charge_notif)
                .setColor(0xFF1764C4)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pOpen)
                .setAutoCancel(true)
                .addAction(0, "Update battery %", pBat);
        try {
            NotificationManagerCompat.from(c).notify(NOTIF_ID, b.build());
        } catch (SecurityException ignored) { } // notifications not allowed
    }
}
