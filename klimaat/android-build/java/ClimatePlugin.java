package io.github.zonnestralen.klimaat;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import androidx.core.app.NotificationManagerCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import org.json.JSONArray;
import org.json.JSONObject;

/** The web UI's door to the sensors, the history and the settings. Sends "change" events while the app listens. */
@CapacitorPlugin(name = "Climate", permissions = {
    @Permission(alias = "ble", strings = { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT }),
    @Permission(alias = "bleOld", strings = { Manifest.permission.ACCESS_FINE_LOCATION }),
    @Permission(alias = "notify", strings = { "android.permission.POST_NOTIFICATIONS" })
})
public class ClimatePlugin extends Plugin {
    static String openRoom; // set by a tap on a notification
    private final Handler main = new Handler(Looper.getMainLooper());
    private Scan scan;
    private boolean pending;

    private String alias() { return Build.VERSION.SDK_INT >= 31 ? "ble" : "bleOld"; }

    private JSObject state() throws Exception {
        Context c = getContext();
        JSONObject s = Engine.state(c);
        String p = Scan.problem(c);
        s.put("problem", p == null ? JSONObject.NULL : p);
        s.put("listening", scan != null);
        s.put("notifications", NotificationManagerCompat.from(c).areNotificationsEnabled());
        s.put("unrestricted", ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(c.getPackageName()));
        s.put("openRoom", openRoom == null ? JSONObject.NULL : openRoom);
        openRoom = null;
        JSObject o = new JSObject();
        o.put("state", s.toString());
        return o;
    }

    private void answer(PluginCall call) {
        try { call.resolve(state()); } catch (Exception e) { call.reject("Something went wrong: " + e.getMessage()); }
    }

    private final Runnable tell = () -> {
        pending = false;
        if (scan != null) try { notifyListeners("change", state()); } catch (Exception ignored) { }
    };

    @PluginMethod public void state(PluginCall call) { answer(call); }

    /** Asks for Bluetooth if needed and starts listening. ask:false never shows the permission question. */
    @PluginMethod public void start(PluginCall call) {
        if (getPermissionState(alias()) != PermissionState.GRANTED && Boolean.TRUE.equals(call.getBoolean("ask", false))) {
            requestPermissionForAlias(alias(), call, "started");
            return;
        }
        listen(call);
    }

    @PermissionCallback private void started(PluginCall call) { listen(call); }

    private void listen(PluginCall call) {
        main.post(() -> {
            if (scan == null) {
                Scan s = new Scan(getContext(), new Scan.Listener() {
                    @Override public void heard(String id) { if (!pending) { pending = true; main.postDelayed(tell, 1000); } }
                    @Override public void failed(String why) { main.post(ClimatePlugin.this::halt); }
                });
                if (s.start(false) == null) { scan = s; Check.live = true; }
            }
            answer(call);
        });
    }

    private void halt() {
        if (scan != null) scan.stop();
        scan = null;
        Check.live = false;
    }

    @PluginMethod public void stop(PluginCall call) { main.post(() -> { halt(); call.resolve(); }); }

    @Override protected void handleOnStop() { halt(); ClimateWidget.update(getContext()); }
    @Override protected void handleOnDestroy() { halt(); }

    @PluginMethod public void saveSensors(PluginCall call) {
        try {
            JSONArray a = new JSONArray(call.getString("sensors", ""));
            for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getString("id").isEmpty()) throw new Exception("room without sensor");
            Engine.saveSensors(getContext(), a);
        } catch (Exception e) { call.reject("Not saved: " + e.getMessage()); return; }
        Check.schedule(getContext());
        ClimateWidget.update(getContext());
        answer(call);
    }

    @PluginMethod public void removeSensor(PluginCall call) {
        try { Engine.remove(getContext(), call.getString("id", "")); } catch (Exception e) { call.reject("Not removed: " + e.getMessage()); return; }
        ClimateWidget.update(getContext());
        answer(call);
    }

    @PluginMethod public void setConfig(PluginCall call) {
        String cfg = call.getString("cfg");
        try { new JSONObject(cfg); } catch (Exception e) { call.reject("Not saved: invalid settings"); return; }
        Engine.prefs(getContext()).edit().putString("cfg", cfg).apply();
        Check.schedule(getContext());
        ClimateWidget.update(getContext());
        answer(call);
    }

    @PluginMethod public void history(PluginCall call) {
        try {
            JSObject o = new JSObject();
            o.put("points", History.get(getContext()).read(call.getString("id", ""), call.getLong("from", 0L), Math.max(60000L, call.getLong("bucket", 900000L))));
            call.resolve(o);
        } catch (Exception e) { call.reject("Could not read the history: " + e.getMessage()); }
    }

    @PluginMethod public void askNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33 && getPermissionState("notify") != PermissionState.GRANTED) requestPermissionForAlias("notify", call, "notifyAsked");
        else answer(call);
    }

    @PermissionCallback private void notifyAsked(PluginCall call) { answer(call); }

    @PluginMethod public void testAlert(PluginCall call) {
        if (!NotificationManagerCompat.from(getContext()).areNotificationsEnabled()) { call.reject("Notifications are off for Klimaat in Android's settings."); return; }
        Engine.show(getContext(), "", new Rules.Event("test", true, "Test alert", "Alerts from Klimaat look like this."), System.currentTimeMillis());
        call.resolve();
    }

    /** Android's own question whether the app may keep checking in the background. */
    @SuppressLint("BatteryLife")
    @PluginMethod public void allowBackground(PluginCall call) { open(call, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getContext().getPackageName()))); }

    @PluginMethod public void openSettings(PluginCall call) {
        open(call, "bluetooth".equals(call.getString("what")) ? new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName())));
    }

    private void open(PluginCall call, Intent i) {
        try { getActivity().startActivity(i); call.resolve(); } catch (Exception e) { call.reject("This phone can't open that setting from here."); }
    }
}
