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
}
