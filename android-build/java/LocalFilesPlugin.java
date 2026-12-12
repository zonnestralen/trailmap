package io.github.zonnestralen.trailmap;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/** Reads GPX files from shared storage (e.g. Download/) so Locus exports can be imported in one tap. */
@CapacitorPlugin(name = "LocalFiles")
public class LocalFilesPlugin extends Plugin {

    private static final java.util.List<JSObject> shared = new java.util.ArrayList<>();
    private static LocalFilesPlugin instance;

    @Override
    public void load() { instance = this; }

    /** Called by MainActivity when a file is shared to / opened with TrailMap. */
    static void addShared(String name, String text, String error) {
        JSObject o = new JSObject();
        o.put("name", name);
        if (text != null) o.put("text", text);
        if (error != null) o.put("error", error);
        synchronized (shared) { shared.add(o); }
        if (instance != null) instance.notifyListeners("shared", new JSObject(), true);
    }

    @PluginMethod
    public void takeShared(PluginCall call) {
        JSArray files = new JSArray();
        synchronized (shared) { for (JSObject o : shared) files.put(o); shared.clear(); }
        JSObject r = new JSObject();
        r.put("files", files);
        call.resolve(r);
    }

    private boolean granted() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return getContext().checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @PluginMethod
    public void status(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", granted());
        r.put("sdk", Build.VERSION.SDK_INT);
        r.put("root", Environment.getExternalStorageDirectory().getAbsolutePath());
        call.resolve(r);
    }

    @PluginMethod
    public void request(PluginCall call) {
        try {
            String pkg = "package:" + getContext().getPackageName();
            Intent i = Build.VERSION.SDK_INT >= 30
                ? new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse(pkg))
                : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse(pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void list(PluginCall call) {
        File d = new File(call.getString("dir", ""));
        JSArray files = new JSArray();
        File[] fs = d.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (f.isFile() && f.getName().toLowerCase().endsWith(".gpx")) {
                    JSObject o = new JSObject();
                    o.put("name", f.getName());
                    o.put("path", f.getAbsolutePath());
                    o.put("size", f.length());
                    o.put("modified", f.lastModified());
                    files.put(o);
                }
            }
        }
        JSObject r = new JSObject();
        r.put("exists", d.exists());
        r.put("readable", fs != null);
        r.put("files", files);
        call.resolve(r);
    }

    @PluginMethod
    public void read(PluginCall call) {
        try (FileInputStream in = new FileInputStream(new File(call.getString("path", "")))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            JSObject r = new JSObject();
            r.put("text", new String(out.toByteArray(), StandardCharsets.UTF_8));
            call.resolve(r);
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }
}
