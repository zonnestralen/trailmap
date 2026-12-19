package io.github.zonnestralen.podcast;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/** Gives Android Auto artwork as content://…/e/EPISODE or …/s/PODCAST. The "v" part changes with the image, so nothing stale is shown. */
public class ArtProvider extends ContentProvider {
    static Uri ep(Db.Ep e) { return uri("e", e.id, e.art); }
    static Uri show(Db.Show s) { return uri("s", s.id, s.image); }

    private static Uri uri(String kind, long id, String url) {
        return Uri.parse("content://io.github.zonnestralen.podcast.art/" + kind + "/" + id + "?v=" + Integer.toHexString(String.valueOf(url).hashCode()));
    }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        try {
            List<String> p = u.getPathSegments();
            long id = Long.parseLong(p.get(1));
            Db db = Db.get(getContext());
            String url = null;
            if (p.get(0).equals("e")) {
                Db.Ep e = db.ep(id);
                if (e != null) url = e.art;
            } else {
                Db.Show s = db.show(id);
                if (s != null) url = s.image;
            }
            if (url == null || url.isEmpty()) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(Art.file(getContext(), url), ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException | RuntimeException e) {
            throw new FileNotFoundException(String.valueOf(e.getMessage()));
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return "image/jpeg"; }
    @Override public Cursor query(Uri u, String[] a, String b, String[] c, String d) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String a, String[] b) { return 0; }
    @Override public int update(Uri u, ContentValues v, String a, String[] b) { return 0; }
}
