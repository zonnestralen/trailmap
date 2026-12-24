package io.github.zonnestralen.vandaag;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.Settings;
import android.util.Base64;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** The screen's door to the other apps, their tiles and Android's installer. */
@CapacitorPlugin(name = "Vandaag")
public class VandaagPlugin extends Plugin implements Installer.Screen {
    private static final ExecutorService MANY = Executors.newCachedThreadPool(), ONE = Executors.newSingleThreadExecutor();
    private interface Work { void run(Context c) throws Exception; }
    private Intent question;
    private boolean visible;

    private void background(ExecutorService on, PluginCall call, Work w) {
        Context c = getContext().getApplicationContext();
        on.execute(() -> { try { w.run(c); } catch (Exception e) { call.reject(e instanceof java.io.IOException ? "No connection" : String.valueOf(e.getMessage())); } });
    }

    private static JSObject js(JSONObject o) throws Exception { return JSObject.fromJSONObject(o); }

    /** Everything that is known without asking anyone: the apps and the last tiles. */
    @PluginMethod
    public void load(PluginCall call) {
        background(MANY, call, c -> {
            JSONObject tiles = new JSONObject();
            for (Apps.App a : Apps.ALL) if (a.tile) tiles.put(a.id, Phone.saved(c, a));
            call.resolve(js(new JSONObject().put("apps", Phone.apps(c)).put("tiles", tiles).put("checked", Phone.prefs(c).getLong("checked", 0))));
        });
    }

    @PluginMethod
    public void check(PluginCall call) {
        background(MANY, call, c -> { Phone.check(c); call.resolve(js(new JSONObject().put("apps", Phone.apps(c)).put("checked", Phone.prefs(c).getLong("checked", 0)))); });
    }

    @PluginMethod
    public void tile(PluginCall call) {
        Apps.App a = Apps.get(call.getString("id"));
        if (a == null || !a.tile) { call.reject("Unknown app"); return; }
        background(MANY, call, c -> { JSONObject t = Phone.tile(c, a, false); TodayWidget.draw(c); call.resolve(js(t)); });
    }

    /** The icon of an installed app as a data address, or nothing. */
    @PluginMethod
    public void icon(PluginCall call) {
        Apps.App a = Apps.get(call.getString("id"));
        background(MANY, call, c -> {
            JSObject o = new JSObject();
            try {
                Drawable d = c.getPackageManager().getApplicationIcon(a.pkg);
                Bitmap b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888);
                d.setBounds(0, 0, 144, 144);
                d.draw(new Canvas(b));
                ByteArrayOutputStream s = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.PNG, 100, s);
                o.put("src", "data:image/png;base64," + Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP));
            } catch (android.content.pm.PackageManager.NameNotFoundException notInstalled) { }
            call.resolve(o);
        });
    }

    @PluginMethod
    public void open(PluginCall call) {
        Apps.App a = Apps.get(call.getString("id"));
        Intent i = a == null ? null : getContext().getPackageManager().getLaunchIntentForPackage(a.pkg);
        if (i == null) { call.reject("Not installed"); return; }
        getActivity().startActivity(i);
        call.resolve();
    }

    /** May Vandaag install apps? Android has a switch for that per app. */
    @PluginMethod
    public void allowed(PluginCall call) {
        JSObject o = new JSObject();
        o.put("allowed", getContext().getPackageManager().canRequestPackageInstalls());
        call.resolve(o);
    }

    @PluginMethod
    public void allow(PluginCall call) {
        getActivity().startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getContext().getPackageName())));
        call.resolve();
    }

    /** Puts an app in the queue; "install" events tell how it goes. */
    @PluginMethod
    public void install(PluginCall call) {
        Apps.App a = Apps.get(call.getString("id"));
        int build = call.getInt("build", 0);
        if (a == null || build < 1) { call.reject("Unknown app"); return; }
        Context c = getContext().getApplicationContext();
        ONE.execute(() -> Installer.run(c, a, build, this));
        call.resolve();
    }

    @Override public void show(String id, String state, int percent, String message) {
        JSObject o = new JSObject();
        o.put("id", id).put("state", state).put("percent", percent).put("message", message);
        notifyListeners("install", o);
    }

    @Override public void ask(Intent q) {
        getActivity().runOnUiThread(() -> { if (visible) getActivity().startActivity(q); else question = q; });
    }

    @Override protected void handleOnResume() {
        visible = true;
        if (question != null) { Intent q = question; question = null; getActivity().startActivity(q); }
    }

    @Override protected void handleOnPause() { visible = false; }

    /** Asks Android to put the widget on the home screen. */
    @PluginMethod
    public void pin(PluginCall call) {
        android.appwidget.AppWidgetManager m = android.appwidget.AppWidgetManager.getInstance(getContext());
        if (!m.isRequestPinAppWidgetSupported() || !m.requestPinAppWidget(new android.content.ComponentName(getContext(), TodayWidget.class), null, null))
            call.reject("Hold your finger on an empty spot of the home screen, choose Widgets, then Vandaag.");
        else call.resolve();
    }

    /** Gives the bars of the phone the colours of the page. */
    @PluginMethod
    public void bars(PluginCall call) {
        boolean dark = Boolean.TRUE.equals(call.getBoolean("dark"));
        int colour = android.graphics.Color.parseColor(call.getString("colour", "#000000"));
        getActivity().runOnUiThread(() -> ((MainActivity) getActivity()).bars(colour, dark));
        call.resolve();
    }
}
