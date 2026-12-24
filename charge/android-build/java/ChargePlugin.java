package io.github.zonnestralen.charge;

import android.content.Context;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** The web UI's door to the planner, which lives in Java so the notification and widget use the same code. */
@CapacitorPlugin(name = "Charge")
public class ChargePlugin extends Plugin {
    static final ExecutorService BG = Executors.newSingleThreadExecutor();

    void answer(PluginCall call, int mode) {
        final Context c = getContext().getApplicationContext();
        BG.execute(() -> {
            try {
                JSONObject s = Engine.compute(c, mode);
                ChargeWidget.update(c, s);
                JSObject o = new JSObject();
                o.put("state", s.toString());
                call.resolve(o);
            } catch (Exception e) {
                call.reject("Something went wrong: " + e.getMessage());
            }
        });
    }

    /** mode 0: cached prices, 1: refresh if stale, 2: refresh now. */
    @PluginMethod
    public void state(PluginCall call) {
        answer(call, call.getInt("mode", 1));
    }

    @PluginMethod
    public void setBattery(PluginCall call) {
        Double pct = call.getDouble("pct");
        if (pct == null || pct.isNaN() || pct < 0 || pct > 100) { call.reject("Enter a battery level from 0 to 100%"); return; }
        try {
            JSONObject e = new JSONObject().put("pct", pct).put("at", System.currentTimeMillis());
            Engine.prefs(getContext()).edit().putString("entry", e.toString()).apply();
        } catch (Exception ex) { call.reject(ex.toString()); return; }
        answer(call, 0);
    }

    @PluginMethod
    public void setConfig(PluginCall call) {
        String cfg = call.getString("cfg");
        if (cfg == null) { call.reject("cfg missing"); return; }
        try { new JSONObject(cfg); } catch (Exception e) { call.reject("Invalid settings"); return; }
        Context c = getContext();
        Engine.prefs(c).edit().putString("cfg", cfg).apply();
        ChargeAlert.schedule(c);
        if (cfg.contains("\"notify\":true")) askNotifications();
        answer(call, 0);
    }

    /** Tapping a day flips it between driving and not driving (holiday, working from home). */
    @PluginMethod
    public void toggleDay(PluginCall call) {
        String date = call.getString("date");
        Boolean drive = call.getBoolean("drive");
        if (date == null) { call.reject("date missing"); return; }
        Context c = getContext();
        try {
            JSONObject over = Engine.obj(Engine.prefs(c), "over");
            if (drive == null) over.remove(date); else over.put(date, drive.booleanValue());
            Engine.prefs(c).edit().putString("over", over.toString()).apply();
        } catch (Exception ex) { call.reject(ex.toString()); return; }
        answer(call, 0);
    }

    /** Answer to "Did you charge last night?": no drops that night's planned charge from the battery estimate. */
    @PluginMethod
    public void chargeAnswer(PluginCall call) {
        String date = call.getString("date");
        Boolean done = call.getBoolean("done");
        if (date == null || done == null) { call.reject("date missing"); return; }
        Context c = getContext();
        try {
            android.content.SharedPreferences p = Engine.prefs(c);
            android.content.SharedPreferences.Editor e = p.edit().putString("ack", date);
            if (!done) {
                JSONObject log = Engine.obj(p, "log");
                log.put(date, 0);
                e.putString("log", log.toString());
            }
            JSONObject hist = Engine.obj(p, "hist");
            History.answer(hist, date, done);
            e.putString("hist", hist.toString());
            e.apply();
        } catch (Exception ex) { call.reject(ex.toString()); return; }
        answer(call, 0);
    }

    @PluginMethod
    public void testNotify(PluginCall call) {
        askNotifications();
        final Context c = getContext().getApplicationContext();
        BG.execute(() -> {
            try {
                ChargeAlert.notify(c, Engine.compute(c, 1));
                call.resolve();
            } catch (Exception e) {
                call.reject(String.valueOf(e.getMessage()));
            }
        });
    }

    /** True once after the app was opened from the notification's battery button. */
    @PluginMethod
    public void consumeAction(PluginCall call) {
        android.content.SharedPreferences p = Engine.prefs(getContext());
        boolean b = p.getBoolean("openBattery", false);
        if (b) p.edit().remove("openBattery").apply();
        JSObject o = new JSObject();
        o.put("battery", b);
        o.put("notifications", androidx.core.app.NotificationManagerCompat.from(getContext()).areNotificationsEnabled());
        call.resolve(o);
    }

    void askNotifications() {
        Context c = getContext();
        if (android.os.Build.VERSION.SDK_INT >= 33 && getActivity() != null
                && androidx.core.content.ContextCompat.checkSelfPermission(c, "android.permission.POST_NOTIFICATIONS")
                   != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            androidx.core.app.ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4712);
        }
    }
}
