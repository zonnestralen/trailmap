package io.github.zonnestralen.luchtig;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;
import android.webkit.WebView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** The app itself on a real Android: the mornings ahead with today's real forecast, and the offer of a newer build (this one is build 1). */
@RunWith(AndroidJUnit4.class)
public class MorningTest {
    private final Instrumentation in = InstrumentationRegistry.getInstrumentation();
    private final Context c = in.getTargetContext();
    private WebView web;

    private String js(String code) throws Exception {
        String[] out = new String[1];
        CountDownLatch l = new CountDownLatch(1);
        in.runOnMainSync(() -> web.evaluateJavascript(code, v -> { out[0] = v; l.countDown(); }));
        assertTrue("the page answers", l.await(20, TimeUnit.SECONDS));
        return out[0];
    }

    private void until(String what, String code) throws Exception {
        for (int i = 0; i < 90; i++) {
            if ("true".equals(js(code))) return;
            SystemClock.sleep(1000);
        }
        shot("m-failed");
        throw new AssertionError(what + ": " + js("document.body.innerText.slice(0, 1500)"));
    }

    private void shot(String name) throws Exception {
        SystemClock.sleep(1200);
        Bitmap b = in.getUiAutomation().takeScreenshot();
        try (FileOutputStream o = new FileOutputStream(new File(c.getExternalFilesDir(null), name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    @Test
    public void mornings() throws Exception {
        JSONArray m = null;
        for (int i = 0; m == null && i < 5; i++) { // the free weather service sometimes refuses a shared address
            JSONObject o = Engine.checks(c);
            m = o.optJSONArray("mornings");
            if (m == null) { Log.i("Smoke", "mornings: " + o.optString("runError")); SystemClock.sleep(15000); }
        }
        assertTrue("two or three mornings", m != null && (m.length() == 2 || m.length() == 3));
        int best = 0;
        for (int i = 0; i < m.length(); i++) {
            JSONObject r = m.getJSONObject(i);
            Log.i("Smoke", "morning " + r);
            assertTrue("a score", r.getInt("score") >= 1 && r.getInt("score") <= 10);
            assertTrue("a chance of sun", r.getInt("sunChance") >= 5 && r.getInt("sunChance") <= 95);
            if (r.optBoolean("best")) best++;
        }
        assertEquals("one best morning", 1, best);
    }

    @Test
    public void app() throws Exception {
        in.getUiAutomation().executeShellCommand("pm grant " + c.getPackageName() + " android.permission.POST_NOTIFICATIONS").close();
        in.getUiAutomation().executeShellCommand("pm grant " + c.getPackageName() + " android.permission.ACCESS_FINE_LOCATION").close();
        MainActivity a = (MainActivity) in.startActivitySync(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        web = a.getBridge().getWebView();
        until("the pop-up offers the newest build", "document.getElementById('updDlg').open");
        shot("m-update");
        IntentFilter view = new IntentFilter(Intent.ACTION_VIEW);
        view.addDataScheme("https");
        Instrumentation.ActivityMonitor browser = in.addMonitor(view, new Instrumentation.ActivityResult(Activity.RESULT_OK, null), true);
        js("document.getElementById('updGo').click()");
        until("the download is handed over", "document.getElementById('updGo').textContent === 'Download again'");
        assertEquals("opened once", 1, browser.getHits());
        in.removeMonitor(browser);
        js("document.getElementById('updLater').click()");
        until("the mornings are on the card", "document.querySelectorAll('.morn').length >= 2");
        js("document.querySelector('.morn summary').click(); document.getElementById('runCard').scrollIntoView()");
        until("a tap shows the reasons", "!!document.querySelector('.morn[open] .why li')");
        shot("m-run");
        in.runOnMainSync(a::finish);
    }
}
