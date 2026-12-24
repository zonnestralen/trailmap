package io.github.zonnestralen.klimaat;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.util.HashSet;
import java.util.Set;

/**
 * The background check: every 15 minutes (Settings) listen briefly for the known sensors. An alarm
 * rather than a permanent service, so there is no fixed notification and hardly any battery use.
 * It is inexact: when the phone lies still for long, Android may run it a bit later.
 */
public class Check extends BroadcastReceiver {
    static final String ACTION = "io.github.zonnestralen.klimaat.CHECK", AIRED = "io.github.zonnestralen.klimaat.AIRED";
    /** Stops as soon as every sensor is heard. A background broadcast may take 60 s at most. */
    static final long LISTEN = 40000;
    /** Set while the app is on screen: it is already listening then. */
    static volatile boolean live;

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long every = Math.max(5, Engine.cfg(c).optInt("every", 15)) * 60000L;
        PendingIntent p = PendingIntent.getBroadcast(c, 1, new Intent(c, Check.class).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + every, p);
    }

    @Override public void onReceive(Context ctx, Intent i) {
        final Context c = ctx.getApplicationContext();
        if (AIRED.equals(i.getAction())) {
            try { Engine.airDone(c, System.currentTimeMillis()); } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        } else schedule(c);
        if (live || Engine.sensors(c).length() == 0) return;
        run(c, goAsync());
    }

    /** done may be null (tests). */
    static void run(final Context c, final PendingResult done) {
        final int all = Engine.sensors(c).length();
        final Set<String> heard = new HashSet<>();
        final Handler main = new Handler(Looper.getMainLooper());
        final PowerManager.WakeLock wl = ((PowerManager) c.getSystemService(Context.POWER_SERVICE))
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "klimaat:check");
        wl.acquire(LISTEN + 10000);
        final boolean[] ended = { false };
        final Scan[] scan = { null };
        final String[] why = { null };
        final long stop = SystemClock.elapsedRealtime() + LISTEN + 5000;
        final Runnable[] end = { null };
        end[0] = () -> {
            if (ended[0]) return;
            if (Weather.busy() && SystemClock.elapsedRealtime() < stop) { scan[0].stop(); main.postDelayed(end[0], 500); return; }
            ended[0] = true;
            scan[0].stop();
            try { Engine.afterCheck(c, System.currentTimeMillis(), heard.size(), why[0]); }
            finally {
                if (wl.isHeld()) wl.release();
                if (done != null) done.finish();
            }
        };
        scan[0] = new Scan(c, new Scan.Listener() { // scan callbacks arrive on the main thread, like end
            @Override public void heard(String id) { if (id != null && heard.add(id) && heard.size() >= all) main.post(end[0]); }
            @Override public void failed(String w) { why[0] = w; main.post(end[0]); }
        });
        Weather.refresh(c, null);
        why[0] = scan[0].start(true);
        if (why[0] != null) main.post(end[0]); else main.postDelayed(end[0], LISTEN);
    }
}
