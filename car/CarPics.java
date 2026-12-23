package io.github.zonnestralen.car;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/** Serves the tile pictures to Android Auto: content://PACKAGE.car/NAME/VERSION. Read only, and only these pictures. */
public class CarPics extends ContentProvider {
    private static File file(Context c, String name) { return new File(new File(c.getCacheDir(), "car"), name + ".png"); }

    /** Stores a picture; the version in the address makes the car fetch it again when it changes. */
    static Uri save(Context c, String name, Bitmap b, long version) throws IOException {
        File f = file(c, name), part = new File(f.getPath() + ".part");
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(part)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        if (!part.renameTo(f)) throw new IOException("could not save " + name);
        return Uri.parse("content://" + c.getPackageName() + ".car/" + name + "/" + version);
    }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        String name = u.getPathSegments().isEmpty() ? "" : u.getPathSegments().get(0);
        if (!mode.equals("r") || !name.matches("[a-z0-9]+")) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext(), name), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return "image/png"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
