package io.github.zonnestralen.keuringsdienst;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The screen's door to NPO's episodes, the shows, the notifications and other apps. */
@CapacitorPlugin(name = "Npo")
public class NpoPlugin extends Plugin {
    static final String NPO_APP = "nl.uitzendinggemist";

    private interface Work { void run() throws Exception; }

    private void background(PluginCall call, Work w) {
        new Thread(() -> { try { w.run(); } catch (Exception e) { call.reject(Store.say(e)); } }).start();
    }

    private JSObject state(List<String> failed) throws Exception {
        Context c = getContext();
        return JSObject.fromJSONObject(new JSONObject().put("shows", Store.shows(c)).put("eps", Store.eps(c)).put("plus", Store.plus(c)).put("got", Store.prefs(c).getLong("got", 0))
                .put("failed", new JSONArray(failed)).put("allowed", NotificationManagerCompat.from(c).areNotificationsEnabled()));
    }

    @PluginMethod
    public void load(PluginCall call) { background(call, () -> { Alerts.schedule(getContext()); call.resolve(state(new ArrayList<>())); }); }

    /** All shows in the list, or only the one in slug. What is new is on the screen then, so no notification. */
    @PluginMethod
    public void refresh(PluginCall call) {
        background(call, () -> {
            List<String> failed = new ArrayList<>();
            Store.refresh(getContext(), call.getString("slug", ""), failed);
            call.resolve(state(failed));
        });
    }

    @PluginMethod
    public void setShows(PluginCall call) {
        background(call, () -> {
            Store.setShows(getContext(), new JSONArray(call.getString("shows", "")));
            Alerts.schedule(getContext());
            call.resolve(state(new ArrayList<>()));
        });
    }

    @PluginMethod
    public void setPlus(PluginCall call) {
        Store.prefs(getContext()).edit().putBoolean("plus", Boolean.TRUE.equals(call.getBoolean("on", true))).apply();
        call.resolve();
    }

    @PluginMethod
    public void search(PluginCall call) { background(call, () -> call.resolve(new JSObject().put("shows", Logic.search(Store::get, call.getString("words", ""))))); }

    @PluginMethod
    public void askNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(getContext(), "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4715);
        call.resolve();
    }

    /** Opens an episode in the NPO Start app, or in the browser when that app is not there. */
    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url", "");
        if (!url.startsWith("https://npo.nl/")) { call.reject("Geen link van NPO"); return; }
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            getActivity().startActivity(i.setPackage(NPO_APP));
            call.resolve(new JSObject().put("app", true));
        } catch (ActivityNotFoundException e) {
            try { getActivity().startActivity(i.setPackage(null)); call.resolve(new JSObject().put("app", false)); } catch (ActivityNotFoundException e2) { call.reject("Geen app op deze telefoon kan dit openen"); }
        }
    }

    /** Hands the download of a new version to the browser. */
    @PluginMethod
    public void download(PluginCall call) {
        String url = call.getString("url", "");
        if (!url.startsWith("https://github.com/zonnestralen/trailmap/releases/download/")) { call.reject("Onbekende link"); return; }
        try { getActivity().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); call.resolve(); } catch (ActivityNotFoundException e) { call.reject("Geen browser gevonden"); }
    }
}
