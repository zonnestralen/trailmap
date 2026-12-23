package io.github.zonnestralen.weerjaren;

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
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Calendar;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Once a morning: compares today's forecast with the records of this date and speaks up when it comes close. */
public class Alerts extends BroadcastReceiver {
    static final String CHECK = "io.github.zonnestralen.weerjaren.CHECK";
    static final int TRIES = 3;

    static JSONObject cfg(Context c) {
        try { return new JSONObject(c.getSharedPreferences("weerjaren", Context.MODE_PRIVATE).getString("cfg", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private static PendingIntent alarm(Context c, int attempt) {
        Intent i = new Intent(c, Alerts.class).setAction(CHECK).putExtra("try", attempt);
        return PendingIntent.getBroadcast(c, attempt > 1 ? 2 : 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        JSONObject cfg = cfg(c);
        // a few minutes early or late is fine here, so no exact alarm and no extra permission
        if (cfg.optBoolean("on")) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Logic.next(Calendar.getInstance(), cfg.optInt("hour", 8)), alarm(c, 1));
        else { am.cancel(alarm(c, 1)); am.cancel(alarm(c, 2)); }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        schedule(c);
        if (!CHECK.equals(i.getAction()) || !cfg(c).optBoolean("on")) return; // boot, update or clock change: only plan
        final Context app = c.getApplicationContext();
        final int attempt = i.getIntExtra("try", 1);
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                Logic.Result r = today(app);
                if (r.near) post(app, r);
            } catch (Exception e) { // no connection: again in a quarter of an hour, then leave it for today
                AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
                if (attempt < TRIES && am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 15 * 60_000L, alarm(app, attempt + 1));
            } finally { pr.finish(); }
        }).start();
    }

    /** Asks Open-Meteo for today. Days run in GMT, like KNMI's. */
    static Logic.Result today(Context c) throws Exception {
        JSONObject cfg = cfg(c);
        if (!cfg.has("lat")) throw new Exception("Open Weerjaren first.");
        String url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&timezone=GMT&forecast_days=1"
                + "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_mean", cfg.getDouble("lat"), cfg.getDouble("lon"));
        JSONObject d = new JSONObject(get(url)).getJSONObject("daily");
        return Logic.check(cfg, d.getJSONArray("time").getString(0), new double[]{one(d, "temperature_2m_max", 10), one(d, "temperature_2m_min", 10), one(d, "precipitation_sum", 10), one(d, "wind_speed_10m_mean", 10 / 3.6)});
    }

    private static double one(JSONObject d, String k, double f) {
        JSONArray a = d.optJSONArray(k);
        return a == null || a.isNull(0) ? Double.NaN : a.optDouble(0) * f;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(12000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("The weather service answered " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { h.disconnect(); }
    }

    static void post(Context c, Logic.Result r) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel("record", "Near a record", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("When today comes close to the hottest, coldest, wettest or windiest this date has been");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, "record")
                .setSmallIcon(R.drawable.ic_weerjaren_notif)
                .setColor(0xFFD5450C)
                .setContentTitle(r.title)
                .setContentText(r.text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(r.text))
                .setContentIntent(PendingIntent.getActivity(c, 20, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true);
        try { NotificationManagerCompat.from(c).notify(1, b.build()); } catch (SecurityException ignored) { } // notifications not allowed
    }
}
