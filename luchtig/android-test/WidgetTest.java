package io.github.zonnestralen.luchtig;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** The home-screen widget on a real Android: placed, filled with today's real weather, refreshed and removed. */
@RunWith(AndroidJUnit4.class)
public class WidgetTest {
    private final Instrumentation in = InstrumentationRegistry.getInstrumentation();
    private final Context c = in.getTargetContext();
    private final float d = c.getResources().getDisplayMetrics().density;

    private void shot(String name, View v, int w, int h) throws Exception {
        int pw = Math.round(w * d), ph = Math.round(h * d);
        v.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, pw, ph);
        Bitmap b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        try (FileOutputStream o = new FileOutputStream(new File(c.getExternalFilesDir(null), name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    private void picture(String name, JSONObject o, long now, int w, int h) {
        in.runOnMainSync(() -> {
            try {
                FrameLayout f = new FrameLayout(c);
                RemoteViews v = Widget.build(c, o, now, w, h, null);
                f.addView(v.apply(c, f));
                shot(name, f, w, h);
                for (int id : new int[]{R.id.w_temp, R.id.w_rain, R.id.w_text1, R.id.w_text2}) { // nothing falls off the bottom
                    View x = f.findViewById(id);
                    if (!x.isShown() || x.getHeight() == 0) continue;
                    int[] at = new int[2], root = new int[2];
                    x.getLocationInWindow(at);
                    f.getLocationInWindow(root);
                    assertTrue(name + ": " + ((TextView) x).getText() + " fits", at[1] - root[1] + x.getHeight() <= f.getHeight());
                }
            } catch (Exception e) { throw new IllegalStateException(e); }
        });
    }

    private static JSONObject sample(long now, boolean dry, int code, boolean day) throws Exception {
        JSONArray bars = new JSONArray(), strip = new JSONArray();
        double[] r = {0, 0, 0, .3, .8, 2.4, 4.1, 1.2, .2, 0, 0, 0, 0, 0, .2, .6, .6, .2, 0, 0, 0, 0, 0, 0};
        for (double v : r) bars.put(dry ? 0 : v);
        int[] codes = {2, 3, 61, 80, 71, 0};
        for (int i = 0; i < 6; i++) strip.put(new JSONObject().put("t", now - now % 3600 + (1 + 2 * i) * 3600).put("temp", 7 - 2 * i).put("code", codes[i]).put("day", i < 3));
        return new JSONObject().put("at", now).put("place", "Leiderdorp").put("temp", 7).put("code", code).put("day", day).put("facts", "Feels like 4°, 4 Bft SW")
                .put("rain", dry ? "Dry until at least 20:00" : "Rain from 14:45").put("dry", dry).put("total", dry ? "" : "2.6 mm").put("bars", bars).put("strip", strip)
                .put("from", now - now % 900).put("radarTo", now + 7200)
                .put("run", new JSONObject().put("name", "Run Fri 08:49").put("text", "4/10, dry, but overcast and feels like 3°C").put("tone", 0).put("t", now + 40000))
                .put("drive", new JSONObject().put("name", "Drive 17:00").put("text", "Rain and strong wind").put("tone", 2).put("t", now + 9000));
    }

    @Test public void looks() throws Exception {
        long now = Widget.now();
        picture("w1-rain-4x2", sample(now, false, 61, true), now, 340, 150);
        picture("w2-dry-4x2", sample(now, true, 1, true), now, 340, 150);
        picture("w3-rain-4x3", sample(now, false, 80, false), now, 340, 240);
        picture("w4-dry-4x3", sample(now, true, 2, false), now, 340, 240);
        picture("w5-rain-2x2", sample(now, false, 61, true), now, 160, 170);
        picture("w6-dry-2x2", sample(now, true, 0, true), now, 150, 150);
        picture("w7-4x1", sample(now, false, 3, true), now, 340, 92);
        picture("w8-old", sample(now - 9000, true, 0, true), now, 340, 150);
        picture("w9-empty", new JSONObject(), now, 340, 150);
    }

    @Test public void placed() throws Exception {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        ComponentName me = new ComponentName(c, Widget.class);
        try (FileInputStream f = new android.os.ParcelFileDescriptor.AutoCloseInputStream(in.getUiAutomation().executeShellCommand("appwidget grantbind --package " + c.getPackageName() + " --user 0"))) { while (f.read() >= 0) { } }
        AppWidgetHost host = new AppWidgetHost(c, 77);
        int id = host.allocateAppWidgetId();
        Bundle size = new Bundle();
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 340);
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 240);
        assertTrue("may place widgets", m.bindAppWidgetIdIfAllowed(id, me, size));
        for (int i = 0; i < 90 && !Widget.memory(c).has("temp"); i++) SystemClock.sleep(500);
        JSONObject o = Widget.memory(c);
        Log.i("Smoke", "widget: " + o);
        assertTrue("weather came in", o.has("temp"));
        assertNotNull("half-hourly update planned", c.getSystemService(JobScheduler.class).getPendingJob(7001));
        AppWidgetHostView[] v = new AppWidgetHostView[1];
        in.runOnMainSync(() -> { v[0] = host.createView(c, id, m.getAppWidgetInfo(id)); host.startListening(); });
        SystemClock.sleep(1500);
        in.runOnMainSync(() -> {
            try { shot("w0-real", v[0], 340, 240); } catch (Exception e) { throw new IllegalStateException(e); }
            assertEquals(Board.degrees(o.optDouble("temp")), ((TextView) v[0].findViewById(R.id.w_temp)).getText().toString());
        });
        // The refresh button fetches again
        SystemClock.sleep(1500);
        in.runOnMainSync(() -> v[0].findViewById(R.id.w_refresh).performClick());
        for (int i = 0; i < 90 && Widget.memory(c).optLong("at") == o.optLong("at"); i++) SystemClock.sleep(500);
        assertTrue("refreshed", Widget.memory(c).optLong("at") > o.optLong("at"));
        // Removed: no more updates
        host.deleteAppWidgetId(id);
        for (int i = 0; i < 20 && c.getSystemService(JobScheduler.class).getPendingJob(7001) != null; i++) SystemClock.sleep(500);
        assertNull(c.getSystemService(JobScheduler.class).getPendingJob(7001));
        in.runOnMainSync(host::stopListening);
    }
}
