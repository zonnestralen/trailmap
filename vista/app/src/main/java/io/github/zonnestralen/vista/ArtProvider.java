package io.github.zonnestralen.vista;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Serves the current photo (read-only) so Android Auto's media view can show it as artwork. */
public class ArtProvider extends ContentProvider {
    public static final String AUTHORITY = "io.github.zonnestralen.vista.art";

    static File file(Context c) { return new File(c.getFilesDir(), "current.jpg"); }

    /**
     * Android Auto caches artwork by URI, also across app restarts. The photo counter restarts at 1
     * on every launch, so a plain "/photo/1.jpg" brought back an old cached picture (the Commons
     * photos of the previous version). A per-launch tag keeps every URI new.
     */
    private static final String RUN = Long.toString(System.currentTimeMillis(), 36);

    public static Uri uri(int version) {
        return Uri.parse("content://" + AUTHORITY + "/photo/" + RUN + "-" + version + ".jpg");
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = file(getContext());
        if (!f.exists()) throw new FileNotFoundException("no photo yet");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "image/jpeg"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
