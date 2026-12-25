package io.github.zonnestralen.luchtig;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** The web UI's door to the settings, the run score and the commute check, which live in Java. */
@CapacitorPlugin(name = "Luchtig")
public class LuchtigPlugin extends Plugin {
    static final ExecutorService BG = Executors.newSingleThreadExecutor();

    interface Job { void run(Context c) throws Exception; }

    void later(PluginCall call, Job job) {
        final Context c = getContext().getApplicationContext();
        BG.execute(() -> {
            try { job.run(c); } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
        });
    }

    @PluginMethod
    public void getConfig(PluginCall call) {
        JSObject o = new JSObject();
        o.put("cfg", Engine.cfg(getContext()).toString());
        o.put("notifications", NotificationManagerCompat.from(getContext()).areNotificationsEnabled());
        call.resolve(o);
    }

    @PluginMethod
    public void setConfig(PluginCall call) {
        String cfg = call.getString("cfg");
        if (cfg == null) { call.reject("cfg missing"); return; }
        try { new JSONObject(cfg); } catch (Exception e) { call.reject("Invalid settings"); return; }
        Engine.prefs(getContext()).edit().putString("cfg", cfg).apply();
        Alerts.schedule(getContext());
        Widget.nudge(getContext(), true);
        call.resolve();
    }

    /** Where the phone is, for the widget: that has no location permission of its own while the app is closed. */
    @PluginMethod
    public void seen(PluginCall call) {
        Double lat = call.getDouble("lat"), lon = call.getDouble("lon");
        if (lat != null && lon != null) try {
            Engine.prefs(getContext()).edit().putString("here", new JSONObject().put("lat", lat).put("lon", lon).put("t", Widget.now()).toString()).apply();
        } catch (Exception ignored) { } // not a number: the fixed place will do
        Widget.nudge(getContext(), false);
        call.resolve();
    }

    /** Asks the home screen to add the widget; asked = false when it can't do that. */
    @PluginMethod
    public void addWidget(PluginCall call) {
        AppWidgetManager m = AppWidgetManager.getInstance(getContext());
        JSObject o = new JSObject();
        o.put("asked", m != null && Build.VERSION.SDK_INT >= 26 && m.isRequestPinAppWidgetSupported() && m.requestPinAppWidget(new ComponentName(getContext(), Widget.class), null, null));
        call.resolve(o);
    }

    @PluginMethod
    public void askNotifications(PluginCall call) {
        Context c = getContext();
        if (Build.VERSION.SDK_INT >= 33 && getActivity() != null
                && ContextCompat.checkSelfPermission(c, "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4713);
        call.resolve();
    }

    @PluginMethod
    public void checks(PluginCall call) {
        later(call, c -> {
            JSObject o = new JSObject();
            o.put("checks", Engine.checks(c).toString());
            call.resolve(o);
        });
    }

    /** Opens Chris's Charge Planner app; opened = false when it is not installed. */
    @PluginMethod
    public void openCharge(PluginCall call) { open(call, "io.github.zonnestralen.charge"); }

    /** Opens Chris's Weerjaren app (this year next to earlier years); opened = false when it is not installed. */
    @PluginMethod
    public void openYears(PluginCall call) { open(call, "io.github.zonnestralen.weerjaren"); }

    private void open(PluginCall call, String app) {
        android.content.Intent i = getContext().getPackageManager().getLaunchIntentForPackage(app);
        JSObject o = new JSObject();
        o.put("opened", i != null);
        if (i != null) getContext().startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        call.resolve(o);
    }

    /** Hands a download to the phone's browser; only for this app's own releases. */
    @PluginMethod
    public void download(PluginCall call) {
        String url = call.getString("url", "");
        if (!url.startsWith("https://github.com/zonnestralen/trailmap/releases/download/")) { call.reject("Unknown link"); return; }
        try {
            getActivity().startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            call.resolve();
        } catch (Exception e) { call.reject("No app on this phone can open that."); }
    }

    /** Sends the real notification now, for the next drive or the next sunrise. */
    @PluginMethod
    public void test(PluginCall call) {
        final boolean commute = "commute".equals(call.getString("kind"));
        later(call, c -> {
            JSONObject cfg = Engine.cfg(c), p = Engine.place(cfg, "runPlace");
            long now = System.currentTimeMillis() / 1000;
            if (commute) {
                long dep = Logic.nextCommute(now, cfg, 0);
                if (dep == 0) throw new Exception("Choose at least one commute day first.");
                Alerts.commute(c, dep, true);
            } else Alerts.run(c, Logic.nextSunrise(now, p.optDouble("lat"), p.optDouble("lon"), null), true);
            call.resolve();
        });
    }
}
