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
import java.util.LinkedHashMap;
import java.util.Map;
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
    private Download download;
    private boolean onScreen = true;

    private String alias() { return Build.VERSION.SDK_INT >= 31 ? "ble" : "bleOld"; }

    private JSObject state() throws Exception {
        Context c = getContext();
        JSONObject s = Engine.state(c);
        String p = Scan.problem(c);
        s.put("problem", p == null ? JSONObject.NULL : p);
        s.put("listening", scan != null);
        s.put("notifications", NotificationManagerCompat.from(c).areNotificationsEnabled());
        s.put("unrestricted", ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(c.getPackageName()));
        Download d = download;
        s.put("job", d == null ? JSONObject.NULL : d.progress());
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
        if (scan != null || download != null) try { notifyListeners("change", state()); } catch (Exception ignored) { }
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
            onScreen = true;
            if (!downloading()) scanOn();
            Weather.refresh(getContext(), () -> main.post(tell));
            answer(call);
        });
    }

    private void scanOn() {
        if (scan != null) return;
        Scan s = new Scan(getContext(), new Scan.Listener() {
            @Override public void heard(String id) { if (!pending) { pending = true; main.postDelayed(tell, 1000); } }
            @Override public void failed(String why) { main.post(ClimatePlugin.this::halt); }
        });
        if (s.start(false) == null) { scan = s; Check.live = true; }
    }

    private boolean downloading() { return download != null && download.isAlive(); }

    private void halt() {
        if (scan != null) scan.stop();
        scan = null;
        Check.live = downloading();
    }

    @PluginMethod public void stop(PluginCall call) { main.post(() -> { onScreen = false; halt(); call.resolve(); }); }

    /**
     * download({days, id}): the history of one room, or of all of them without an id.
     * download({calibrate: true}): works out which sensor is where, see Match.
     * download({auto: true}): the last 24 hours of the rooms in range.
     */
    @PluginMethod public void download(PluginCall call) {
        main.post(() -> {
            try {
                boolean auto = Boolean.TRUE.equals(call.getBoolean("auto", false));
                if (downloading()) { if (auto) answer(call); else call.reject("A download is already running."); return; }
                String p = Scan.problem(getContext());
                if (p != null) { if (auto) answer(call); else call.reject(p.equals("off") ? "Bluetooth is off." : "Klimaat has no access to Bluetooth."); return; }
                boolean calib = Boolean.TRUE.equals(call.getBoolean("calibrate", false));
                JSONArray jobs = calib ? null : new JSONArray(), rooms = Engine.sensors(getContext());
                if (calib) { } else if (auto) jobs = Download.lastDay(getContext(), System.currentTimeMillis());
                else for (int i = 0; i < rooms.length(); i++)
                    if (call.getString("id") == null || call.getString("id").equals(rooms.getJSONObject(i).getString("id")))
                        jobs.put(Download.job(rooms.getJSONObject(i), Math.max(1, Math.min(400, call.getInt("days", 7)))));
                if (jobs != null && jobs.length() == 0) { answer(call); return; }
                scanOn();
                screen(!auto || calib);
                download = new Download(getContext(), new Download.Host() {
                    @Override public void scanning(boolean on) {
                        main.post(() -> {
                            if (!on) { if (scan != null) scan.stop(); scan = null; Check.live = true; return; }
                            screen(false);
                            Check.live = false;
                            if (onScreen) scanOn(); else ClimateWidget.update(getContext());
                        });
                    }
                    @Override public void changed() { main.post(() -> { if (!pending) { pending = true; main.postDelayed(tell, 300); } }); }
                }, jobs, auto && !calib);
                download.start();
                Check.live = true;
                answer(call);
            } catch (Exception e) { call.reject("Something went wrong: " + e.getMessage()); }
        });
    }

    /** calibration({pairs: {id: name}}): the user's own choice for doubtful sensors. calibration({close: true}): done with it. */
    @PluginMethod public void calibration(PluginCall call) {
        try {
            JSONObject p = call.getObject("pairs");
            if (p != null) {
                Map<String, String> pairs = new LinkedHashMap<>(), ble = new LinkedHashMap<>();
                JSONArray k = Calibration.state(getContext()).getJSONArray("check");
                for (int i = 0; i < k.length(); i++) {
                    String id = k.getJSONObject(i).getString("id");
                    if (p.optString(id).isEmpty()) continue;
                    pairs.put(id, p.getString(id));
                    ble.put(id, k.getJSONObject(i).optString("ble"));
                }
                Calibration.apply(getContext(), pairs, ble);
            }
            if (Boolean.TRUE.equals(call.getBoolean("close", false))) Calibration.close(getContext());
        } catch (Exception e) { call.reject("Not saved: " + e.getMessage()); return; }
        ClimateWidget.update(getContext());
        answer(call);
    }

    @PluginMethod public void cancelDownload(PluginCall call) { if (download != null) download.cancel(); call.resolve(); }

    /** Keeps the screen on during a download the user is watching. */
    private void screen(boolean on) {
        if (getActivity() == null) return;
        int f = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (on) getActivity().getWindow().addFlags(f); else getActivity().getWindow().clearFlags(f);
    }

    @Override protected void handleOnStop() { onScreen = false; halt(); ClimateWidget.update(getContext()); }
    @Override protected void handleOnDestroy() { if (download != null) download.cancel(); onScreen = false; halt(); }

    @PluginMethod public void saveSensors(PluginCall call) {
        try {
            JSONArray a = new JSONArray(call.getString("sensors", ""));
            for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getString("id").isEmpty()) throw new Exception("room without sensor");
            Engine.saveSensors(getContext(), a);
            Weather.refresh(getContext(), () -> main.post(tell));
        } catch (Exception e) { call.reject("Not saved: " + e.getMessage()); return; }
        Check.schedule(getContext());
        ClimateWidget.update(getContext());
        answer(call);
    }

    /** air({ids, min}): the windows of these rooms are open, tell when to close them. air({}): they are closed. */
    @PluginMethod public void air(PluginCall call) {
        try {
            long now = System.currentTimeMillis();
            if (call.getArray("ids") == null) Engine.airStop(getContext(), now);
            else Engine.airStart(getContext(), call.getArray("ids"), Math.max(1, Math.min(60, call.getInt("min", 10))), now);
        } catch (Exception e) { call.reject("Timer not changed: " + e.getMessage()); return; }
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
        Weather.refresh(getContext(), () -> main.post(tell));
        Check.schedule(getContext());
        ClimateWidget.update(getContext());
        answer(call);
    }

    @PluginMethod public void history(PluginCall call) {
        try {
            JSObject o = new JSObject();
            // Not call.getLong: that ignores numbers small enough to be an int, such as bucket
            String id = call.getString("id", "");
            long from = call.getData().optLong("from"), bucket = Math.max(60000L, call.getData().optLong("bucket", 900000L));
            JSONArray p = History.get(getContext()).read(id, from, bucket);
            o.put("points", Engine.withIndex(getContext(), id, p, from, bucket));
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
