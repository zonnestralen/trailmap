package io.github.zonnestralen.spits;

import android.content.Context;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/** Hands the app's settings (TomTom key, home/work coordinates) to the home-screen widget. */
@CapacitorPlugin(name = "Spits")
public class SpitsPlugin extends Plugin {
    @PluginMethod
    public void save(PluginCall call) {
        String cfg = call.getString("config");
        if (cfg == null) { call.reject("config missing"); return; }
        Context c = getContext();
        String old = c.getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE).getString("config", null);
        c.getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE).edit().putString("config", cfg).apply();
        boolean refresh = Boolean.TRUE.equals(call.getBoolean("refresh", false)) || !cfg.equals(old);
        if (refresh) SpitsWidget.requestRefresh(c);
        call.resolve();
    }

    /** TomTom calls the widget made today (UTC day), so the app can show total usage. */
    @PluginMethod
    public void usage(PluginCall call) {
        android.content.SharedPreferences p = getContext().getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE);
        JSObject o = new JSObject();
        o.put("day", p.getString("useDay", ""));
        o.put("count", p.getInt("useCount", 0));
        call.resolve(o);
    }

    /** Travel times measured by the widget, the alert and the car screen (see SpitsLog). */
    @PluginMethod
    public void log(PluginCall call) {
        JSObject o = new JSObject();
        o.put("log", getContext().getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE).getString(SpitsLog.KEY, "[]"));
        call.resolve(o);
    }

    /** Saves the commute-alert settings and (re)schedules the background check. */
    @PluginMethod
    public void alert(PluginCall call) {
        String cfg = call.getString("config");
        if (cfg == null) { call.reject("config missing"); return; }
        Context c = getContext();
        c.getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE).edit().putString("alert", cfg).apply();
        SpitsAlert.schedule(c);
        boolean on = cfg.contains("\"on\":true");
        if (on && android.os.Build.VERSION.SDK_INT >= 33 && getActivity() != null
                && androidx.core.content.ContextCompat.checkSelfPermission(c, "android.permission.POST_NOTIFICATIONS")
                   != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            androidx.core.app.ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4711);
        }
        JSObject o = new JSObject();
        o.put("notifications", androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled());
        o.put("next", c.getSharedPreferences(SpitsWidget.PREFS, Context.MODE_PRIVATE).getLong("alertNext", 0));
        call.resolve(o);
    }

    /** Checks the routes now and always shows the notification it would send. */
    @PluginMethod
    public void alertTest(PluginCall call) {
        final Context c = getContext().getApplicationContext();
        SpitsWidget.fetch(c, null, () -> SpitsAlert.evaluate(c, true));
        call.resolve();
    }

    /** Opens a link outside the app; Google Maps links go straight to the Maps app. */
    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url");
        if (url == null) { call.reject("url missing"); return; }
        try {
            getContext().startActivity(SpitsNav.intent(getContext(), url));
            call.resolve();
        } catch (Exception e) {
            call.reject("Could not open " + url);
        }
    }
}
