package io.github.zonnestralen.weerjaren;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileOutputStream;
import org.json.JSONObject;

/** The screen's door to sharing a picture and to the morning notification. */
@CapacitorPlugin(name = "Weerjaren")
public class WeerjarenPlugin extends Plugin {
    @PluginMethod
    public void share(PluginCall call) {
        String data = call.getString("data"), name = call.getString("name", "weerjaren.png");
        if (data == null) { call.reject("No picture"); return; }
        try {
            Context c = getContext();
            File dir = new File(c.getCacheDir(), "share");
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) f.delete(); // only the newest picture is kept
            dir.mkdirs();
            File f = new File(dir, name.replaceAll("[^A-Za-z0-9._-]", "-"));
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(Base64.decode(data, Base64.DEFAULT)); }
            Uri uri = FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TITLE, call.getString("title", "Weerjaren")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newUri(c.getContentResolver(), "Weerjaren", uri)); // the preview in Android's share sheet
            getActivity().startActivity(Intent.createChooser(i, null));
            call.resolve();
        } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @PluginMethod
    public void setAlert(PluginCall call) {
        String cfg = call.getString("cfg");
        try { new JSONObject(cfg); } catch (Exception e) { call.reject("Invalid settings"); return; }
        getContext().getSharedPreferences("weerjaren", Context.MODE_PRIVATE).edit().putString("cfg", cfg).apply();
        Alerts.schedule(getContext());
        call.resolve();
    }

    /** What a tapped notification asked for, once: {what: "summary"}. */
    @PluginMethod
    public void opened(PluginCall call) {
        JSObject o = new JSObject();
        Intent i = getActivity().getIntent();
        if (i != null && i.hasExtra("open")) { o.put("what", i.getStringExtra("open")); i.removeExtra("open"); }
        call.resolve(o);
    }

    @PluginMethod
    public void notifications(PluginCall call) {
        JSObject o = new JSObject();
        o.put("allowed", NotificationManagerCompat.from(getContext()).areNotificationsEnabled());
        call.resolve(o);
    }

    @PluginMethod
    public void askNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(getContext(), "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4714);
        call.resolve();
    }

    /** Does the morning check now and always sends its answer, also when no record is near. */
    @PluginMethod
    public void testAlert(PluginCall call) {
        final Context c = getContext().getApplicationContext();
        new Thread(() -> {
            try {
                Logic.Result r = Alerts.today(c);
                Alerts.post(c, r);
                JSObject o = new JSObject();
                o.put("text", NotificationManagerCompat.from(c).areNotificationsEnabled() ? "Sent: " + r.title + "." : "Notifications are off for Weerjaren in Android's settings.");
                call.resolve(o);
            } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
        }).start();
    }
}
