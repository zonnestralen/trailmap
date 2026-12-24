package io.github.zonnestralen.vandaag;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** What is on this phone and what is new: installed builds, newest builds, and the tiles of the other apps. */
final class Phone {
    private Phone() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("vandaag", Context.MODE_PRIVATE); }

    /** The installed build; 0 = installed but unknown, -1 = not installed. */
    static int build(Context c, Apps.App a) {
        PackageInfo i;
        try { i = c.getPackageManager().getPackageInfo(a.pkg, 0); } catch (PackageManager.NameNotFoundException e) { return -1; }
        if (i.getLongVersionCode() > 1) return (int) i.getLongVersionCode();
        String key = "build_" + a.id;
        String[] had = prefs(c).getString(key, "0:0").split(":");
        if (Long.parseLong(had[0]) == i.lastUpdateTime) return Integer.parseInt(had[1]);
        int n = 0;
        try (ZipFile z = new ZipFile(i.applicationInfo.sourceDir)) {
            for (Enumeration<? extends ZipEntry> e = z.entries(); n == 0 && e.hasMoreElements(); ) {
                ZipEntry x = e.nextElement();
                if (!x.getName().matches("assets/public/[^/]+\\.(html|js)") || x.getSize() > 2000000) continue;
                try (InputStream in = z.getInputStream(x)) { n = Apps.build(new String(all(in), StandardCharsets.UTF_8)); }
            }
        } catch (Exception e) { return 0; }
        prefs(c).edit().putString(key, i.lastUpdateTime + ":" + n).apply();
        return n;
    }

    static byte[] all(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        return b.toByteArray();
    }

    /** Every app: what is installed and, as of the last check, what is newest. */
    static JSONArray apps(Context c) throws Exception {
        JSONObject top = new JSONObject(prefs(c).getString("newest", "{}"));
        JSONArray out = new JSONArray();
        for (Apps.App a : Apps.ALL)
            out.put(new JSONObject().put("id", a.id).put("name", a.name).put("tile", a.tile).put("build", build(c, a)).put("newest", top.optInt(a.id)));
        return out;
    }

    static void check(Context c) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(Apps.REPO + ".git/info/refs?service=git-upload-pack").openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("GitHub answered " + h.getResponseCode());
            Map<String, Integer> m;
            try (InputStream in = h.getInputStream()) { m = Apps.newest(new String(all(in), StandardCharsets.UTF_8)); }
            if (m.isEmpty()) throw new Exception("GitHub's list of builds looks different");
            prefs(c).edit().putString("newest", new JSONObject(m).toString()).putLong("checked", System.currentTimeMillis()).apply();
        } finally { h.disconnect(); }
    }

    /**
     * Asks an app for its tile. {state: "ok", tile, error?}, where an error comes with the last good tile if there is one;
     * state "missing" = not installed, "old" = a build without a tile.
     */
    static JSONObject tile(Context c, Apps.App a, boolean quiet) throws Exception {
        if (build(c, a) < 0) return new JSONObject().put("state", "missing");
        ContentProviderClient p = c.getContentResolver().acquireUnstableContentProviderClient(Uri.parse("content://" + a.pkg + ".tile"));
        if (p == null) return new JSONObject().put("state", "old");
        String error;
        try {
            Bundle b = p.call("tile", quiet ? "quiet" : null, null);
            String t = b == null ? null : b.getString("tile");
            if (t != null) {
                prefs(c).edit().putString("tile_" + a.id, new JSONObject(t).toString()).apply();
                return saved(c, a);
            }
            error = b == null ? "No answer" : b.getString("error", "No answer");
        } catch (Exception e) { error = "No answer from " + a.name; } finally { p.close(); }
        return saved(c, a).put("state", "ok").put("error", error);
    }

    static JSONObject saved(Context c, Apps.App a) throws Exception {
        String t = prefs(c).getString("tile_" + a.id, null);
        return t == null ? new JSONObject() : new JSONObject().put("state", "ok").put("tile", new JSONObject(t));
    }
}
