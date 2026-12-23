package io.github.zonnestralen.trailmap;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Foreground service that keeps the app (and its Bluetooth link to the watch) alive in the background. */
public class HrService extends Service {
    private static final String CH = "hr_live";
    private static final int ID = 4242;
    private static HrService inst;
    private static String text = "Connecting to watch…";
    static final String ACTION_STOP = "stop_hr";
    /** Set by the plugin: what to do when the user taps Stop in the notification. */
    static Runnable onStop;
    // "Session ended, save?" – answers are kept in preferences until the screen has picked them up
    private static final String CH_ASK = "session_end", PREFS = "hr_sessions";
    private static final int ID_ASK = 4243;
    static final String ACTION_SAVE = "save_session", ACTION_DISCARD = "discard_session";
    static Runnable onAnswer;
    private boolean fg = false;

    static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE); }

    static void ask(Context c, long id, String detail) {
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CH_ASK, "Training ended", NotificationManager.IMPORTANCE_HIGH));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH_ASK) : new Notification.Builder(c);
        Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        int ic = c.getResources().getIdentifier("ic_stat_heart", "drawable", c.getPackageName());
        b.setSmallIcon(ic != 0 ? ic : c.getApplicationInfo().icon)
         .setContentTitle("Training ended, save?")
         .setContentText(detail)
         .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
         .addAction(new Notification.Action.Builder(null, "Save", answer(c, ACTION_SAVE, id)).build())
         .addAction(new Notification.Action.Builder(null, "Discard", answer(c, ACTION_DISCARD, id)).build());
        nm.notify("s" + id, ID_ASK, b.build());
    }

    private static PendingIntent answer(Context c, String action, long id) {
        // the data URI makes each session's buttons distinct
        Intent i = new Intent(c, HrService.class).setAction(action).setData(android.net.Uri.parse("session:" + id)).putExtra("id", id);
        return PendingIntent.getService(c, 2, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void cancelAsk(Context c, long id) {
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel("s" + id, ID_ASK);
    }

    static void start(Context c) {
        Intent i = new Intent(c, HrService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void stop(Context c) { c.stopService(new Intent(c, HrService.class)); }

    static void update(String t) {
        text = t;
        HrService s = inst;
        if (s != null) {
            NotificationManager nm = (NotificationManager) s.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID, s.build());
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        inst = this;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Live heart rate", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
    }

    private Notification build() {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        // monochrome heart for the status bar (a full-colour launcher icon shows as a white square there)
        int ic = getResources().getIdentifier("ic_stat_heart", "drawable", getPackageName());
        b.setSmallIcon(ic != 0 ? ic : getApplicationInfo().icon)
         .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()))
         .setContentText(text)
         .setOngoing(true)
         .setOnlyAlertOnce(true)
         .setContentIntent(pi);
        Intent stop = new Intent(this, HrService.class).setAction(ACTION_STOP);
        PendingIntent sp = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        b.addAction(new Notification.Action.Builder(null, "Stop", sp).build());
        return b.build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if (ACTION_SAVE.equals(act) || ACTION_DISCARD.equals(act)) {
            long id = intent.getLongExtra("id", 0);
            prefs(this).edit().putString("a" + id, System.currentTimeMillis() + "," + (ACTION_SAVE.equals(act) ? 1 : 0)).apply();
            cancelAsk(this, id);
            Runnable r = onAnswer;
            if (r != null) r.run();
            if (!fg) stopSelf(startId);   // only started for this answer
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(act)) {
            Runnable r = onStop;
            if (r != null) r.run();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification n = build();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(ID, n);
            fg = true;
        } catch (Exception e) { stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() { inst = null; super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
