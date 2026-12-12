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

/** Receives GPX files shared to TrailMap and hands them to the web app one at a time via temp files. */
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






    // ---- Barometer: pressure in hPa, sent to the web app about once a second ----
    private android.hardware.SensorEventListener pressureListener;
    private long lastPressureSent = 0;

    @PluginMethod
    public void pressureStart(PluginCall call) {
        android.hardware.SensorManager sm = (android.hardware.SensorManager) getContext().getSystemService(android.content.Context.SENSOR_SERVICE);
        android.hardware.Sensor s = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_PRESSURE);
        JSObject r = new JSObject();
        r.put("available", s != null);
        if (s != null && pressureListener == null) {
            pressureListener = new android.hardware.SensorEventListener() {
                @Override
                public void onSensorChanged(android.hardware.SensorEvent e) {
                    long now = System.currentTimeMillis();
                    if (now - lastPressureSent < 1000) return;
                    lastPressureSent = now;
                    JSObject d = new JSObject();
                    d.put("hPa", e.values[0]);
                    d.put("t", now);
                    notifyListeners("pressure", d);
                }
                @Override
                public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {}
            };
            sm.registerListener(pressureListener, s, android.hardware.SensorManager.SENSOR_DELAY_NORMAL);
        }
        call.resolve(r);
    }

    @PluginMethod
    public void pressureStop(PluginCall call) {
        android.hardware.SensorManager sm = (android.hardware.SensorManager) getContext().getSystemService(android.content.Context.SENSOR_SERVICE);
        if (sm != null && pressureListener != null) sm.unregisterListener(pressureListener);
        pressureListener = null;
        call.resolve();
    }
}
