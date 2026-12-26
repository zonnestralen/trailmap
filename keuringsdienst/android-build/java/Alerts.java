package io.github.zonnestralen.keuringsdienst;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Looks at NPO a few times a day and tells about new episodes of the shows with a notification switched on. */
public class Alerts extends BroadcastReceiver {
    static final String CHECK = "io.github.zonnestralen.keuringsdienst.CHECK";
    private static final int[] HOURS = {8, 13, 18, 21, 23};
    private static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");

    /** Plans the next check. A few minutes late is fine, so no exact alarm and no extra permission. */
    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent p = PendingIntent.getBroadcast(c, 1, new Intent(c, Alerts.class).setAction(CHECK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            boolean any = false;
            JSONArray shows = Store.shows(c);
            for (int i = 0; i < shows.length(); i++) { JSONObject s = shows.getJSONObject(i); any |= s.optBoolean("on") && s.optBoolean("tell"); }
            if (!any) { am.cancel(p); return; }
            LocalDateTime now = LocalDateTime.now(ZONE), t = now.toLocalDate().plusDays(1).atTime(LocalTime.of(HOURS[0], 0));
            for (int i = HOURS.length - 1; i >= 0; i--) if (now.getHour() < HOURS[i]) t = now.toLocalDate().atTime(LocalTime.of(HOURS[i], 0));
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.atZone(ZONE).toInstant().toEpochMilli(), p);
        } catch (Exception ignored) { } // planned again when the app opens
    }

    @Override
    public void onReceive(Context context, Intent i) {
        final Context c = context.getApplicationContext();
        schedule(c); // also after a restart, an update or a clock change
        if (!CHECK.equals(i.getAction())) return;
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { for (Store.News n : Store.refresh(c, "", new ArrayList<>())) post(c, n); } catch (Exception ignored) { } // no connection: the next check is only hours away
            finally { pr.finish(); }
        }).start();
    }

    private static void post(Context c, Store.News n) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel("new", "Nieuwe afleveringen", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        String text = Logic.news(n.eps);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, "new")
                .setSmallIcon(R.drawable.ic_npofav_notif)
                .setColor(0xFF7A5B00)
                .setContentTitle(n.name)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 20, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true);
        try { NotificationManagerCompat.from(c).notify(n.slug, 1, b.build()); } catch (SecurityException ignored) { } // notifications not allowed
    }
}
