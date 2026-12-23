package io.github.zonnestralen.luchtig;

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
import org.json.JSONObject;

/**
 * Two alarms: before the drive home (speaks up only when the weather is bad) and at sunrise (run score).
 * Each run plans the next one. Without a connection it tries again twice, then says so,
 * because silence would look like good weather.
 */
public class Alerts extends BroadcastReceiver {
    static final String COMMUTE = "io.github.zonnestralen.luchtig.COMMUTE", RUN = "io.github.zonnestralen.luchtig.RUN";
    static final int TRIES = 3;

    static PendingIntent alarm(Context c, String action, int attempt, long at) {
        Intent i = new Intent(c, Alerts.class).setAction(action).putExtra("try", attempt).putExtra("at", at);
        // Retries get their own slot so that planning the next day does not overwrite them.
        int id = (COMMUTE.equals(action) ? 1 : 2) + (attempt > 1 ? 10 : 0);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void set(Context c, long when, PendingIntent p) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when * 1000, p);
                return;
            }
        } catch (SecurityException ignored) { } // not allowed: a few minutes late is better than never
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when * 1000, p);
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        JSONObject cfg = Engine.cfg(c);
        long now = System.currentTimeMillis() / 1000;
        long lead = cfg.optInt("lead", 30) * 60L;
        long dep = cfg.optBoolean("commuteOn", true) ? Logic.nextCommute(now, cfg, lead) : 0;
        PendingIntent pc = alarm(c, COMMUTE, 1, dep);
        if (dep > 0) set(c, dep - lead, pc); else am.cancel(pc);
        JSONObject p = Engine.place(cfg, "runPlace");
        long sun = cfg.optBoolean("runOn", true) ? Logic.nextSunrise(now, p.optDouble("lat"), p.optDouble("lon"), cfg.optJSONArray("runDays")) : 0;
        PendingIntent pr = alarm(c, RUN, 1, sun);
        if (sun > 0) set(c, sun, pr); else am.cancel(pr);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        schedule(c);
        final String action = i.getAction();
        if (!COMMUTE.equals(action) && !RUN.equals(action)) return; // boot, update or clock change: only plan
        final Context app = c.getApplicationContext();
        final int attempt = i.getIntExtra("try", 1);
        final long at = i.getLongExtra("at", 0);
        // Plan the next try first: if Android stops this run halfway (very slow connection), it still happens.
        final PendingIntent next = attempt < TRIES ? alarm(app, action, attempt + 1, at) : null;
        if (next != null) set(app, System.currentTimeMillis() / 1000 + 540, next); // 9 minutes: the least that Doze allows
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                if (COMMUTE.equals(action)) commute(app, at, false); else run(app, at, false);
                AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
                if (next != null && am != null) am.cancel(next);
            } catch (Exception e) {
                if (next == null) post(app, action, "No weather data", COMMUTE.equals(action) ? "Could not check the weather for your drive home." : "Could not check the weather for your run.");
            } finally {
                pr.finish();
            }
        }).start();
    }

    /** always = also say so when there is nothing to warn about (the test button). */
    static void commute(Context c, long dep, boolean always) throws Exception {
        JSONObject cfg = Engine.cfg(c);
        if (!always && !cfg.optBoolean("commuteOn", true)) return;
        JSONObject r = Engine.commute(cfg, System.currentTimeMillis() / 1000, dep);
        if (r.has("error")) throw new Exception(r.optString("error"));
        if (always || r.optBoolean("alert"))
            post(c, COMMUTE, "Drive home " + Logic.clock(dep) + ": " + lower(r.optString("title")), r.optString("text"));
    }

    static void run(Context c, long sunrise, boolean always) throws Exception {
        JSONObject cfg = Engine.cfg(c);
        if (!always && !cfg.optBoolean("runOn", true)) return;
        long now = System.currentTimeMillis() / 1000;
        JSONObject r = Engine.runs(cfg, now, sunrise, Math.max(now, sunrise))[0];
        if (r.has("error")) throw new Exception(r.optString("error"));
        if (!always && r.optInt("score") < cfg.optInt("runMin", 1)) return;
        post(c, RUN, r.optString("line"), (r.optBoolean("sunLikely") ? "\u2600 " : "") + r.optString("sun", "Sunrise " + Logic.clock(sunrise)) + ", " + r.optString("place"));
    }

    private static String lower(String s) { return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1); }

    static void post(Context c, String kind, String title, String text) {
        boolean commute = COMMUTE.equals(kind);
        String channel = commute ? "commute" : "run";
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(channel, commute ? "Drive home" : "Run at sunrise",
                    commute ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription(commute ? "Rain, strong wind or slippery roads before you leave" : "Run score for the dunes at sunrise");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent p = PendingIntent.getActivity(c, 20, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_luchtig_notif)
                .setColor(0xFF2370CD)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(p)
                .setAutoCancel(true);
        try {
            NotificationManagerCompat.from(c).notify(commute ? 1 : 2, b.build());
        } catch (SecurityException ignored) { } // notifications not allowed
    }
}
