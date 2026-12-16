package io.github.zonnestralen.spits;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Commute alert. During the alert window (weekdays, e.g. 15:30–18:30) it checks the routes every
 * ~10 minutes in the background and notifies only when the situation changes:
 *  - an alternative is at least N minutes faster than the regular route,
 *  - the regular route is 10+ minutes slower than usual and nothing is faster,
 *  - after one of those: back to normal, a good moment to leave.
 * Uses inexact alarms that may fire during Doze, so no exact-alarm permission is needed.
 */
public class SpitsAlert extends BroadcastReceiver {
    static final String ACTION = "io.github.zonnestralen.spits.ALERT_CHECK";
    static final String CHANNEL = "spits_alert";
    static final int NOTIF_ID = 42;
    static final long EVERY = 10 * 60 * 1000L;

    static JSONObject cfg(Context c) {
        try {
            String s = prefs(c).getString("alert", null);
            return s == null ? null : new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE);
    }

    static PendingIntent checkIntent(Context c) {
        Intent i = new Intent(c, SpitsAlert.class).setAction(ACTION);
        return PendingIntent.getBroadcast(c, 2, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static int minutes(String hhmm, int def) {
        try {
            String[] x = hhmm.split(":");
            return Integer.parseInt(x[0]) * 60 + Integer.parseInt(x[1]);
        } catch (Exception e) {
            return def;
        }
    }

    static boolean inWindow(JSONObject a, Calendar cal) {
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        if (a.optBoolean("weekdays", true) && (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY)) return false;
        int m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        return m >= minutes(a.optString("from"), 930) && m < minutes(a.optString("to"), 1110);
    }

    static long nextCheck(JSONObject a, long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now + EVERY);
        if (inWindow(a, cal)) return now + EVERY;
        int from = minutes(a.optString("from"), 930);
        for (int d = 0; d < 8; d++) {
            Calendar s = Calendar.getInstance();
            s.setTimeInMillis(now);
            s.add(Calendar.DAY_OF_YEAR, d);
            s.set(Calendar.HOUR_OF_DAY, from / 60);
            s.set(Calendar.MINUTE, from % 60);
            s.set(Calendar.SECOND, 0);
            s.set(Calendar.MILLISECOND, 0);
            if (s.getTimeInMillis() > now && inWindow(a, s)) return s.getTimeInMillis();
        }
        return now + 24 * 3600 * 1000L;
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        JSONObject a = cfg(c);
        if (a == null || !a.optBoolean("on")) { am.cancel(checkIntent(c)); return; }
        long next = nextCheck(a, System.currentTimeMillis());
        prefs(c).edit().putLong("alertNext", next).apply();
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, checkIntent(c));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String act = i.getAction();
        if (!ACTION.equals(act)) { // boot, app update: alarms are gone, set them again (alert and widget timer)
            schedule(c);
            if (SpitsWidget.hasWidgets(c)) SpitsWidget.schedule(c);
            return;
        }
        schedule(c);
        JSONObject a = cfg(c);
        if (a == null || !a.optBoolean("on") || !inWindow(a, Calendar.getInstance())) return;
        SharedPreferences p = prefs(c);
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (!today.equals(p.getString("alertDay", ""))) p.edit().putString("alertDay", today).putString("alertState", "ok").apply();
        final Context app = c.getApplicationContext();
        SpitsWidget.fetch(app, goAsync(), () -> evaluate(app, false));
    }

    /** Decides whether the fresh widget data is worth a notification. force: always notify (test button). */
    static void evaluate(Context c, boolean force) {
        SharedPreferences p = prefs(c);
        JSONObject a = cfg(c);
        int minGain = (a == null ? 5 : a.optInt("gain", 5)) * 60;
        String err = p.getString("err", null);
        long at = p.getLong("at", 0);
        if (err != null || System.currentTimeMillis() - at > 5 * 60 * 1000L) {
            if (force) post(c, "SpitsTracker", "Couldn't check the routes: " + SpitsWidget.message(err == null ? "offline" : err), "");
            return;
        }
        int travel = p.getInt("travel", 0), usual = p.getInt("usual", 0), gain = p.getInt("altGain", 0);
        int bestTravel = p.getInt("bestTravel", travel);
        String reg = p.getString("via", ""), best = p.getString("bestName", "");
        if (reg.isEmpty()) reg = "Your route";
        boolean toWork = p.getBoolean("toWork", false);
        int vsUsual = usual > 0 ? travel - usual : 0;
        String prev = p.getString("alertState", "ok");

        String state;
        if (gain >= minGain || (prev.equals("alt:" + best) && gain >= minGain - 120)) state = "alt:" + best;
        else if (vsUsual >= 600 || (prev.equals("slow") && vsUsual >= 300)) state = "slow";
        else state = "ok";

        if (!force && state.equals(prev)) return;
        p.edit().putString("alertState", state).apply();

        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.getDefault());
        long now = System.currentTimeMillis();
        String where = toWork ? "at work" : "home";
        int tm = Math.round(travel / 60f), bm = Math.round(bestTravel / 60f), um = Math.round(vsUsual / 60f);
        String usualTxt = usual <= 0 ? "" : um > 0 ? ", +" + um + " vs usual" : um < 0 ? ", " + um + " vs usual" : ", as usual";
        if (state.startsWith("alt:")) {
            post(c, best + " is " + Math.round(gain / 60f) + " min faster",
                    reg + " " + tm + " min" + usualTxt + ". " + best + " " + bm + " min, " + where + " "
                            + hm.format(new Date(now + bestTravel * 1000L)) + ".",
                    p.getString("bestNav", ""));
        } else if (state.equals("slow")) {
            post(c, reg + " +" + um + " min vs usual",
                    tm + " min, " + where + " " + hm.format(new Date(now + travel * 1000L)) + ". No faster route right now.",
                    p.getString("regNav", ""));
        } else {
            post(c, force && prev.equals("ok") ? reg + ": nothing special" : reg + " back to normal",
                    tm + " min" + usualTxt + ", " + where + " " + hm.format(new Date(now + travel * 1000L)) + ". Good moment to leave.",
                    p.getString("regNav", ""));
        }
    }

    static void post(Context c, String title, String text, String navUrl) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Commute alert", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Faster route or jam on your way home");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_spits_notif)
                .setColor(title.contains("faster") || title.contains("normal") ? SpitsWidget.GREEN : SpitsWidget.AMBER)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
                .setAutoCancel(true)
                .setTimeoutAfter(45 * 60 * 1000L)
                .setContentIntent(PendingIntent.getActivity(c, 3, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        if (navUrl != null && !navUrl.isEmpty()) {
            b.addAction(0, "Navigate", PendingIntent.getActivity(c, 4, SpitsNav.intent(c, navUrl),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        try {
            if (NotificationManagerCompat.from(c).areNotificationsEnabled()) nm.notify(NOTIF_ID, b.build());
        } catch (SecurityException ignored) { }
    }
}
