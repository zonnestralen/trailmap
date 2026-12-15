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
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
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
        } catch (Exception e) { stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() { inst = null; super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
