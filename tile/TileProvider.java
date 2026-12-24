package io.github.zonnestralen.tile;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Gives the Vandaag app this app's tile: the same numbers and advice as in the app itself.
 * Only an app signed with the same key gets an answer. The fields of a tile are in tile/README.md.
 */
public abstract class TileProvider extends ContentProvider {
    /** Runs on a background thread and may use the network. quiet: for the widget, so nobody is looking. */
    protected abstract JSONObject tile(Context c, boolean quiet) throws Exception;

    /** How long an answer may be given again, in ms. 0 = always ask tile(). */
    protected long maxAge(boolean quiet) { return 0; }

    /** A tile that only asks to open the app. */
    protected static JSONObject todo(String label, String title) throws JSONException {
        return new JSONObject().put("label", label).put("title", title).put("level", "none");
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (!"tile".equals(method)) return null;
        Context c = getContext();
        if (c.getPackageManager().checkSignatures(Binder.getCallingUid(), Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("Only for apps with the same signature");
        boolean quiet = "quiet".equals(arg);
        Bundle b = new Bundle();
        long id = Binder.clearCallingIdentity();
        try { b.putString("tile", answer(c, quiet)); } catch (Exception e) {
            b.putString("error", e instanceof java.io.IOException ? "No connection" : String.valueOf(e.getMessage()));
        } finally { Binder.restoreCallingIdentity(id); }
        return b;
    }

    private synchronized String answer(Context c, boolean quiet) throws Exception {
        SharedPreferences p = c.getSharedPreferences("tile", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis(), age = now - p.getLong("at", 0);
        String had = p.getString("tile", null);
        if (had != null && age >= 0 && age < maxAge(quiet)) return had;
        JSONObject t = tile(c, quiet);
        if (!t.has("at")) t.put("at", now);
        if (maxAge(quiet) > 0) p.edit().putString("tile", t.toString()).putLong("at", now).apply();
        return t.toString();
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] a, String b, String[] d, String e) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String a, String[] b) { return 0; }
    @Override public int update(Uri u, ContentValues v, String a, String[] b) { return 0; }
}
