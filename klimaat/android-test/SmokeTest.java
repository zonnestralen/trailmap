package io.github.zonnestralen.klimaat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.UiAutomation;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** The whole chain on a real Android: made-up adverts in, then rooms, history, alerts, widget and screens out. */
@RunWith(AndroidJUnit4.class)
public class SmokeTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();

    /** A TP357 advert, built the way the sensor sends it. */
    static byte[] adv(double temp, int hum, int bat) {
        int t = (int) Math.round(temp * 10);
        return new byte[] { 2, 1, 6, 7, (byte) 0xff, (byte) 0xC2, (byte) t, (byte) (t >> 8), (byte) hum, (byte) bat, 0x2C, 0, 0 };
    }

    private void save(String name, Bitmap b) throws Exception {
        try (FileOutputStream o = new FileOutputStream(new File(c.getExternalFilesDir(null), name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    private String js(ActivityScenario<MainActivity> s, String code) throws Exception {
        ArrayBlockingQueue<String> q = new ArrayBlockingQueue<>(1);
        s.onActivity(a -> a.getBridge().getWebView().evaluateJavascript(code, q::add));
        return q.poll(10, TimeUnit.SECONDS);
    }

    private void until(ActivityScenario<MainActivity> s, String code) throws Exception {
        String v = null;
        for (int i = 0; i < 40; i++) { v = js(s, code); if ("true".equals(v)) return; SystemClock.sleep(500); }
        throw new AssertionError(code + " stayed " + v + "; page: " + js(s, "document.body.innerText.slice(0,600)"));
    }

    @Test public void wholeChain() throws Exception {
        for (String p : Scan.permissions()) ui.grantRuntimePermission(c.getPackageName(), p);
        ui.grantRuntimePermission(c.getPackageName(), "android.permission.POST_NOTIFICATIONS");
        long now = System.currentTimeMillis(), min = 60000L;
        String gym = "AA:BB:CC:00:00:01", tuin = "AA:BB:CC:00:00:02";

        // Condensation comes last; a check at install time may already have fetched the weather
        Engine.prefs(c).edit().putString("cfg", "{\"cond\":false,\"airAlert\":false}").commit();

        // A new sensor is offered, not stored
        assertNull(Engine.advert(c, gym, "TP357 (0001)", adv(18.4, 74, 2), -60, now));
        assertNull(Engine.advert(c, "AA:BB:CC:00:00:09", "Some TV", adv(18.4, 74, 2), -60, now));
        assertEquals(1, Engine.state(c).getJSONArray("found").length());

        Engine.saveSensors(c, new JSONArray()
            .put(new JSONObject().put("id", gym).put("ble", "TP357 (0001)").put("name", "GYM"))
            .put(new JSONObject().put("id", tuin).put("ble", "TP357 (0002)").put("name", "tuin").put("outdoor", true)));
        for (long t = now - 30L * 86400000L; t < now - 40 * min; t += 30 * min) {
            double w = Math.sin(t / 86400000.0 * 6.283);
            History.get(c).add(gym, t, 18 + 2 * w, (int) (58 - 6 * w));
            History.get(c).add(tuin, t, 6 + 4 * w, (int) (85 - 6 * w));
        }

        // Alerts: humidity after it lasted, frost at once
        assertEquals(gym, Engine.advert(c, gym, null, adv(18.4, 74, 2), -60, now - 20 * min));
        assertEquals(0, count());
        Engine.advert(c, gym, null, adv(18.4, 74, 2), -60, now - 5 * min);
        assertEquals(1, count());
        Engine.advert(c, tuin, null, adv(-0.6, 91, 1), -80, now);
        Engine.advert(c, gym, null, adv(18.5, 75, 2), -60, now);
        assertEquals(2, count());
        assertEquals(-0.6, Engine.obj(c, "last").getJSONObject(tuin).getDouble("temp"), 0.001);
        assertEquals(3, History.get(c).read(gym, now - 25 * min, min).length());

        // Widget
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                FrameLayout f = new FrameLayout(c);
                View v = ClimateWidget.build(c, now).apply(c, f);
                f.addView(v);
                float d = c.getResources().getDisplayMetrics().density;
                int w = (int) (210 * d), h = (int) (120 * d);
                f.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                f.layout(0, 0, w, h);
                assertEquals("18.5°", ((TextView) v.findViewById(R.id.k_temp)).getText().toString());
                Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                f.draw(new Canvas(b));
                save("4-widget", b);
            } catch (Exception e) { throw new IllegalStateException(e); }
        });

        // Background check: has to finish by itself, whatever this emulator's Bluetooth does
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> Check.run(c, null));
        long end = SystemClock.elapsedRealtime() + Check.LISTEN + 8000;
        while (!Engine.obj(c, "check").has("t") && SystemClock.elapsedRealtime() < end) SystemClock.sleep(500);
        JSONObject chk = Engine.obj(c, "check");
        Log.i("Smoke", "check: " + chk + ", scan problem: " + Scan.problem(c));
        assertTrue("check finished", chk.has("t"));
        assertEquals(2, chk.getInt("of"));

        // Download: a whole year from a make-believe sensor, into the real database. Fresh rooms, so nothing is stored yet.
        String old = "AA:BB:CC:00:00:03", neu = "AA:BB:CC:00:00:04";
        BluetoothAdapter ad = ((BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter();
        Scan.saw(ad.getRemoteDevice(old), System.currentTimeMillis());
        Scan.saw(ad.getRemoteDevice(neu), System.currentTimeMillis());
        Download.Opener real = Download.opener;
        Download.opener = new Download.Opener() {
            @Override public SensorLog.Link open(Context x, BluetoothDevice d, String ble) { return new FakeSensor(ble.startsWith("TP357S")); }
            @Override public void close(SensorLog.Link l) { }
        };
        Download.Host quiet = new Download.Host() { @Override public void scanning(boolean on) { } @Override public void changed() { } };
        for (int go = 0; go < 2; go++) {
            JSONArray jobs = new JSONArray().put(Download.job(new JSONObject().put("id", old).put("ble", "TP357 (0003)"), 400))
                .put(Download.job(new JSONObject().put("id", neu).put("ble", "TP357S (0004)"), 400))
                .put(Download.job(new JSONObject().put("id", "AA:BB:CC:00:00:05").put("ble", "TP357 (0005)"), 7));
            Download d = new Download(c, quiet, jobs, false);
            d.start(); d.join(90000);
            JSONArray r = d.progress().getJSONArray("rooms");
            Log.i("Smoke", "download " + go + ": " + d.progress());
            assertEquals("done", r.getJSONObject(0).getString("step"));
            assertEquals("done", r.getJSONObject(1).getString("step"));
            assertEquals("fail", r.getJSONObject(2).getString("step"));
            int a = r.getJSONObject(0).getInt("added"), b = r.getJSONObject(1).getInt("added");
            if (go == 0) { assertTrue("year added " + a, a > 8900 && a < 9100); assertTrue("20 days added " + b, b == 5000); }
            else assertTrue("second time adds next to nothing: " + a + ", " + b, a <= 2 && b <= 2);
        }
        assertEquals(2, count()); // old readings raise no alert

        // Calibration: two sensors in range, one with a log that fits the slaapkamer, one that doesn't answer
        String s1 = "AA:BB:CC:00:00:06", s2 = "AA:BB:CC:00:00:07";
        Download.look = 0;
        Download.opener = new Download.Opener() {
            @Override public SensorLog.Link open(Context x, BluetoothDevice d, String ble) throws java.io.IOException {
                if (d.getAddress().equals(s2)) throw new java.io.IOException("no connection");
                FakeSensor f = new FakeSensor(ble.startsWith("TP357S")); f.temp = 166; f.hum = 61; return f;
            }
            @Override public void close(SensorLog.Link l) { }
        };
        String lastBefore = Engine.prefs(c).getString("last", "{}"), alertBefore = Engine.prefs(c).getString("alert", "{}");
        String keep = Engine.prefs(c).getString("sensors", null);
        long t0 = System.currentTimeMillis();
        Engine.advert(c, s1, "TP357S (0006)", adv(15.8, 63, 2), -60, t0);
        Engine.advert(c, s2, "TP357 (0007)", adv(8.0, 97, 2), -60, t0);
        Scan.saw(ad.getRemoteDevice(s1), t0); Scan.saw(ad.getRemoteDevice(s2), t0);
        Download k = new Download(c, quiet, null, false);
        k.start(); k.join(60000);
        JSONObject cal = Calibration.view(c);
        Log.i("Smoke", "calibration: " + cal + " " + k.progress());
        // The TP357S keeps 20 days per minute, so this holds until 11 January 2027; after that there is only a guess
        if (System.currentTimeMillis() - Match.AT < 15L * 86400000L) {
            assertEquals("slaapkamer", cal.getJSONObject("sensors").getString(s1));
            assertEquals("slaapkamer", Engine.sensor(c, s1).getString("name"));
        }
        JSONArray chk2 = cal.getJSONArray("check");
        assertEquals("tuin", chk2.getJSONObject(chk2.length() - 1).getString("name"));
        assertTrue(cal.getBoolean("pending"));
        java.util.Map<String, String> own = new java.util.HashMap<>(), names = new java.util.HashMap<>();
        own.put(s2, "tuin"); names.put(s2, "TP357 (0007)");
        Calibration.apply(c, own, names);
        assertEquals("tuin", Engine.sensor(c, s2).getString("name"));
        assertTrue(Engine.sensor(c, s2).getBoolean("outdoor"));
        assertEquals("TP357 (0002)", Engine.sensor(c, tuin).getString("name")); // had that name before
        // Opening the app: the last day of both, but not again within 15 minutes. The reason of a failure is kept.
        assertEquals("no connection", Engine.obj(c, "download").getJSONObject(s2).getString("why"));
        assertFalse(Engine.obj(c, "download").getJSONObject(s1).has("why"));
        long t1 = System.currentTimeMillis();
        Scan.saw(ad.getRemoteDevice(s1), t1); Scan.saw(ad.getRemoteDevice(s2), t1);
        assertEquals(0, Download.lastDay(c, t1).length());
        t1 += 16 * min;
        Scan.saw(ad.getRemoteDevice(s1), t1); Scan.saw(ad.getRemoteDevice(s2), t1);
        assertEquals(2, Download.lastDay(c, t1).length());
        assertEquals(1, Download.lastDay(c, t1).getJSONObject(0).getInt("days"));
        // Back to how it was, for the screens
        Engine.saveSensors(c, new JSONArray(keep));
        Calibration.close(c);
        Engine.prefs(c).edit().putString("last", lastBefore).putString("alert", alertBefore).commit();
        Download.opener = real;

        // Screens
        try (ActivityScenario<MainActivity> s = ActivityScenario.launch(MainActivity.class)) {
            until(s, "document.querySelectorAll('[data-room]').length===2");
            until(s, "document.querySelector('[data-room]').innerText.includes('18.5')");
            // 18.5 C and 75% inside, -0.6 C and 91% outside: that air is far drier
            until(s, "document.getElementById('airAll').innerText.includes('Air GYM now')");
            SystemClock.sleep(1500);
            save("1-rooms", ui.takeScreenshot());
            js(s, "document.querySelector('[data-room]').click()");
            until(s, "!!document.querySelector('#cTemp svg polyline')");
            js(s, "document.querySelector('[data-r=month]').click()");
            until(s, "!!document.querySelector('#cHum svg polygon')");
            SystemClock.sleep(800);
            save("2-month", ui.takeScreenshot());
            js(s, "document.querySelector('[data-r=year]').click()");
            until(s, "document.querySelector('#rTable summary').textContent==='Per month'&&!!document.querySelector('#cTemp svg')");
            js(s, "document.getElementById('rHist').click()");
            until(s, "document.querySelectorAll('.hrow').length===1&&document.getElementById('hLabel').textContent==='Download last week'");
            // No such sensor around here: has to end in a clear message by itself
            js(s, "document.getElementById('hGo').click()");
            until(s, "document.getElementById('hLabel').textContent==='Stop'");
            SystemClock.sleep(27000);
            until(s, "document.getElementById('hList').innerText.includes('out of range')");
            save("5-download", ui.takeScreenshot());
            js(s, "history.back()");
            until(s, "!document.getElementById('vRoom').hidden");
            js(s, "history.back()");
            until(s, "!document.getElementById('vRooms').hidden");
            js(s, "document.getElementById('toSet').click()");
            until(s, "document.querySelector('#limIn [data-l=humHi]').value==='70'");
            // The plugin really is behind the page
            js(s, "Capacitor.Plugins.Climate.setConfig({cfg:JSON.stringify({every:30})}).then(()=>window._ok=1)");
            until(s, "window._ok===1");
            assertEquals(30, Engine.cfg(c).getInt("every"));
            assertEquals(70, Engine.cfg(c).getJSONObject("in").getInt("humHi"));
        }
        ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
        SystemClock.sleep(2000);
        save("3-alerts", ui.takeScreenshot());

        // Condensation: 18.5 C and 75% with -0.6 C outside is far past the point for old double glazing
        // (the calibration above gave the tuin sensor another name for a moment, which took its frost alert away)
        assertEquals(1, count());
        Engine.clearAlerts(c, tuin);
        Engine.advert(c, tuin, null, adv(-0.6, 91, 1), -80, now + min);
        assertEquals(2, count());
        assertEquals("tuin", Weather.outside(c, now + min).getString("from"));
        assertTrue(Engine.cfg(c).getBoolean("cond"));
        Engine.advert(c, gym, null, adv(18.5, 75, 2), -60, now + min);
        assertEquals(2, count());
        Engine.advert(c, gym, null, adv(18.5, 75, 2), -60, now + 12 * min);
        assertEquals(3, count());

        // The index: with a forecast of -4 C tonight, and the graph with the temperature outside
        JSONObject cfg = Engine.cfg(c), place = cfg.getJSONObject("place");
        JSONArray at = new JSONArray(), temps = new JSONArray(), hums = new JSONArray(), rain = new JSONArray(); // an answer like the weather service gives: a month back, two days on
        for (long h = now / 3600000 - 31 * 24; h < now / 3600000 + 55; h++) { at.put(h * 3600); temps.put(h * 3600000 > now ? -4 : 3); hums.put(90); rain.put(0.4); }
        Weather.store(c, place, new JSONObject().put("current", new JSONObject().put("time", now / 1000).put("temperature_2m", 1).put("relative_humidity_2m", 88))
            .put("hourly", new JSONObject().put("time", at).put("temperature_2m", temps).put("relative_humidity_2m", hums).put("precipitation", rain)), now, true);
        assertEquals(31 * 24 + 1, History.get(c).times(Weather.PAST, 0).length);
        assertEquals(55, Weather.hours(c).length);
        JSONObject risk = Engine.state(c).getJSONObject("risk").getJSONObject(gym);
        Log.i("Smoke", "risk: " + risk);
        assertTrue(risk.getInt("now") > 100);
        assertTrue(risk.getJSONObject("night").getInt("index") > risk.getInt("now"));
        assertTrue("cooled on recent nights", risk.getJSONObject("night").has("cools"));
        JSONArray pts = Engine.withIndex(c, gym, History.get(c).read(gym, now - 7 * 86400000L, 60 * min), now - 7 * 86400000L, 60 * min);
        assertTrue(pts.length() > 100);
        assertTrue(pts.getJSONArray(50).getInt(7) > 40);

        // Airing: one notification a day, then the timer with a real alarm
        Engine.prefs(c).edit().putString("cfg", cfg.put("quiet", false).put("eve", false).toString()).commit();
        JSONObject air = Engine.state(c).getJSONObject("air").getJSONObject(gym);
        Log.i("Smoke", "air: " + air);
        assertEquals("now", air.getString("say"));
        assertTrue(air.getBoolean("rain"));
        assertTrue(air.getInt("after") < 60);
        Engine.airing(c, System.currentTimeMillis());
        assertEquals(4, count());
        Engine.nm(c).cancel("allair", 1);
        Engine.airing(c, System.currentTimeMillis());
        assertEquals(3, count());
        long open = System.currentTimeMillis();
        Engine.airStart(c, new JSONArray().put(gym), 1, open);
        assertEquals(3, count());
        while (count() < 4 && System.currentTimeMillis() - open < 90000) SystemClock.sleep(300);
        long took = System.currentTimeMillis() - open;
        Log.i("Smoke", "timer of 60 s: notification after " + took + " ms");
        assertTrue("timer rang after " + took, took >= 60000 && took < 80000);
        Engine.nm(c).cancel("allairDone", 1);
        // The alarm also starts a check for a fresh reading; let that finish
        for (int i = 0; i < 120 && Engine.obj(c, "check").optLong("t") < open; i++) SystemClock.sleep(500);
        assertTrue(Engine.obj(c, "check").getLong("t") > open);
        assertEquals(3, count());
        cfg.put("eve", true);

        // The evening warning comes once
        java.util.Calendar eve = java.util.Calendar.getInstance();
        cfg.put("eveAt", String.format(java.util.Locale.ROOT, "%02d:%02d", eve.get(java.util.Calendar.HOUR_OF_DAY), eve.get(java.util.Calendar.MINUTE)));
        Engine.prefs(c).edit().putString("cfg", cfg.toString()).commit();
        if (eve.get(java.util.Calendar.HOUR_OF_DAY) < 21) { // it does not run past midnight
            Engine.evening(c, System.currentTimeMillis());
            assertEquals(4, count());
            Engine.nm(c).cancel("alleve", 1);
            Engine.evening(c, System.currentTimeMillis());
            assertEquals(3, count());
        }

        // Removing a room takes its history and alert along
        Engine.remove(c, tuin);
        SystemClock.sleep(500);
        assertEquals(2, count());
        // Without the sensor outside it comes from the weather service. Only logged: that may be busy
        Engine.prefs(c).edit().remove("weather").commit();
        Weather.refresh(c, null);
        for (int i = 0; i < 28 && Weather.busy(); i++) SystemClock.sleep(500);
        Log.i("Smoke", "weather: " + Weather.outside(c, System.currentTimeMillis()) + ", " + Weather.hours(c).length + " hours, tonight " + Engine.risk(c, System.currentTimeMillis()));
        assertEquals(0, History.get(c).read(tuin, 0, min).length());
        assertNotNull(Engine.sensor(c, gym));
    }

    private int count() {
        SystemClock.sleep(700);
        int n = 0;
        for (StatusBarNotification s : Engine.nm(c).getActiveNotifications()) if ((s.getNotification().flags & android.app.Notification.FLAG_GROUP_SUMMARY) == 0) n++;
        return n;
    }
}
