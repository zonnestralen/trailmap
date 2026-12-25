package io.github.zonnestralen.dansrooster;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Reminds of starred lessons, and looks at the timetable twice a day for changes and new parties. */
public class Alerts extends BroadcastReceiver {
    static final String CHECK = "io.github.zonnestralen.dansrooster.CHECK", REMIND = "io.github.zonnestralen.dansrooster.REMIND";
    private static final LocalTime[] TIMES = {LocalTime.of(9, 0), LocalTime.of(16, 30)};

    private static PendingIntent alarm(Context c, String action) {
        return PendingIntent.getBroadcast(c, action.equals(CHECK) ? 1 : 2, new Intent(c, Alerts.class).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static long millis(LocalDateTime t) { return t.atZone(Store.ZONE).toInstant().toEpochMilli(); }

    /** Plans the next check and the next reminder. A few minutes early or late is fine, so no exact alarms and no extra permission. */
    static void schedule(Context c) {
        NextWidget.update(c); // everything that changes the planning also changes the widget
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            JSONObject cfg = Store.cfg(c);
            LocalDateTime now = LocalDateTime.now(Store.ZONE);
            if (cfg.optBoolean("changes") || cfg.optBoolean("parties")) {
                LocalDateTime t = now.toLocalDate().plusDays(1).atTime(TIMES[0]);
                for (int i = TIMES.length - 1; i >= 0; i--) if (now.toLocalTime().isBefore(TIMES[i])) t = now.toLocalDate().atTime(TIMES[i]);
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis(t), alarm(c, CHECK));
            } else am.cancel(alarm(c, CHECK));
            Logic.Due d = cfg.optBoolean("remind") ? Logic.next(Store.data(c), Store.stars(c), cfg.optInt("lead", 60), now) : null;
            if (d != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis(d.at), alarm(c, REMIND));
            else am.cancel(alarm(c, REMIND));
        } catch (Exception ignored) { } // planned again when the app opens
    }

    @Override
    public void onReceive(Context context, Intent i) {
        final Context c = context.getApplicationContext();
        final String action = String.valueOf(i.getAction());
        if (action.equals(REMIND)) try { remind(c); } catch (Exception ignored) { }
        schedule(c); // also after a restart, an update or a clock change
        if (!action.equals(CHECK)) return;
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { tell(c, Store.refresh(c)); } catch (Exception ignored) { } // no connection: the next check is only hours away
            try { tell(c, Store.parties(c)); } catch (Exception ignored) { }
            finally { pr.finish(); }
        }).start();
    }

    private static void remind(Context c) throws Exception {
        JSONObject cfg = Store.cfg(c);
        if (!cfg.optBoolean("remind")) return;
        LocalDateTime now = LocalDateTime.now(Store.ZONE).truncatedTo(ChronoUnit.SECONDS), from = now.minusMinutes(90);
        long last = Store.prefs(c).getLong("reminded", 0);
        if (last > 0) { LocalDateTime l = LocalDateTime.ofInstant(Instant.ofEpochMilli(last), Store.ZONE); if (l.isAfter(from) && l.isBefore(now)) from = l; }
        for (Logic.Due d : Logic.due(Store.data(c), Store.stars(c), cfg.optInt("lead", 60), from, now)) reminder(c, d.lesson, d.starts.toLocalDate().equals(now.toLocalDate()));
        Store.prefs(c).edit().putLong("reminded", millis(now)).apply();
    }

    static void reminder(Context c, JSONObject l, boolean today) {
        String who = l.optString("who"), room = l.optString("room");
        post(c, "remind", 1000 + (l.optString("id").hashCode() & 0xffffff), l.optString("title") + (today ? " at " : " tomorrow at ") + l.optString("time"), room + (room.isEmpty() || who.isEmpty() ? "" : ", with ") + who);
    }

    /** Notifies about what a check found, as far as the settings ask for it. */
    static void tell(Context c, JSONArray news) throws Exception {
        JSONObject cfg = Store.cfg(c);
        for (int i = 0; i < news.length(); i++) {
            JSONObject n = news.getJSONObject(i);
            boolean mine = n.getString("kind").equals("changed") || n.getString("kind").equals("gone");
            if (cfg.optBoolean(mine ? "changes" : "parties")) post(c, mine ? "changes" : "parties", 10 + (n.getString("title") + n.getString("text")).hashCode() % 900, n.getString("title"), n.getString("text"));
        }
    }

    static void post(Context c, String channel, int id, String title, String text) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel("remind", "Lesson reminders", NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel("changes", "Changes in your lessons", NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel("parties", "New parties and seasons", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_dansrooster_notif)
                .setColor(0xFFC2185B)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 20, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true);
        try { NotificationManagerCompat.from(c).notify(id, b.build()); } catch (SecurityException ignored) { } // notifications not allowed
    }
}
