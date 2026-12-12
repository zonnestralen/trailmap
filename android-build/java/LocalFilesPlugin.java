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

    private static final java.util.List<android.net.Uri> shared = new java.util.ArrayList<>();
    private static LocalFilesPlugin instance;

    @Override
    public void load() { instance = this; }

    /** Called by MainActivity when files are shared to / opened with TrailMap. */
    static void addShared(java.util.List<android.net.Uri> uris) {
        synchronized (shared) { shared.addAll(uris); }
        if (instance != null) instance.notifyListeners("shared", new JSObject(), true);
    }

    private String nameOf(android.net.Uri u) {
        try (android.database.Cursor c = getContext().getContentResolver().query(u, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        String p = u.getLastPathSegment();
        return p != null ? p : "shared.gpx";
    }

    /** Copies a stream to a temp file in the app cache (no big strings in memory). */
    private File toCache(java.io.InputStream in, String name) throws java.io.IOException {
        File dir = new File(getContext().getCacheDir(), "import");
        dir.mkdirs();
        File out = new File(dir, System.currentTimeMillis() + "-" + name.replaceAll("[^A-Za-z0-9._-]", "_"));
        try (java.io.OutputStream o = new java.io.FileOutputStream(out)) {
            byte[] buf = new byte[262144];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        return out;
    }

    /** Next shared file, copied to the app cache; JS reads it from there. Also returns how many are left. */
    @PluginMethod
    public void takeShared(PluginCall call) {
        android.net.Uri u;
        int left;
        synchronized (shared) { u = shared.isEmpty() ? null : shared.remove(0); left = shared.size(); }
        JSObject r = new JSObject();
        r.put("remaining", left);
        if (u == null) { call.resolve(r); return; }
        final android.net.Uri uri = u;
        new Thread(() -> {
            JSObject f = new JSObject();
            String name = nameOf(uri);
            f.put("name", name);
            try (java.io.InputStream in = getContext().getContentResolver().openInputStream(uri)) {
                File c = toCache(in, name);
                f.put("path", c.getAbsolutePath());
                f.put("size", c.length());
            } catch (Throwable e) {
                f.put("error", String.valueOf(e.getMessage()));
            }
            r.put("file", f);
            call.resolve(r);
        }).start();
    }

    /** Copies a file from shared storage (e.g. Download/Recorded.gpx) to the app cache. */
    @PluginMethod
    public void copyToCache(PluginCall call) {
        final String path = call.getString("path", "");
        new Thread(() -> {
            try (FileInputStream in = new FileInputStream(new File(path))) {
                File c = toCache(in, new File(path).getName());
                JSObject r = new JSObject();
                r.put("path", c.getAbsolutePath());
                r.put("size", c.length());
                call.resolve(r);
            } catch (Throwable e) {
                call.reject(String.valueOf(e.getMessage()));
            }
        }).start();
    }

    /** Deletes a temp file created above (only inside the app cache). */
    @PluginMethod
    public void deleteFile(PluginCall call) {
        File f = new File(call.getString("path", ""));
        boolean ok = false;
        try {
            if (f.getCanonicalPath().startsWith(getContext().getCacheDir().getCanonicalPath())) ok = f.delete();
        } catch (Exception ignored) {}
        JSObject r = new JSObject();
        r.put("deleted", ok);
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
