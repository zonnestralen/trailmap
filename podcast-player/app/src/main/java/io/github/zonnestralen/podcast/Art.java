package io.github.zonnestralen.podcast;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Artwork: fetched once, kept small on disk and in memory. */
final class Art {
    private static final int SIZE = 640;
    /** Its own threads, so covers never wait behind feed checks, suggestions or summaries. */
    private static final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(24 << 20) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    /** Local JPEG for an artwork address; downloads it if needed. Not for the main thread. */
    static File file(Context c, String url) throws IOException {
        File dir = new File(c.getCacheDir(), "art");
        dir.mkdirs();
        File f = new File(dir, Integer.toHexString(url.hashCode()) + "_" + url.length() + ".jpg");
        if (f.length() > 0) return f;
        byte[] b = Net.get(url, 20 << 20);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        o.inSampleSize = 1;
        while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= SIZE) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (m == null) throw new IOException("Not an image");
        float s = SIZE / (float) Math.max(m.getWidth(), m.getHeight());
        if (s < 1) m = Bitmap.createScaledBitmap(m, Math.max(1, Math.round(m.getWidth() * s)), Math.max(1, Math.round(m.getHeight() * s)), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        m.compress(Bitmap.CompressFormat.JPEG, 88, out);
        File t = File.createTempFile("art", null, dir);
        try (FileOutputStream w = new FileOutputStream(t)) { w.write(out.toByteArray()); }
        if (!t.renameTo(f)) throw new IOException("Could not save artwork");
        return f;
    }

    static void into(ImageView v, String url, boolean large) {
        String key = (large ? "L" : "S") + url;
        if (key.equals(v.getTag())) return;
        v.setTag(key);
        Bitmap hit = url == null ? null : memory.get(key);
        v.setImageBitmap(hit);
        if (hit != null || url == null || url.isEmpty()) return;
        Context c = v.getContext().getApplicationContext();
        pool.execute(() -> {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = large ? 1 : 3;
                Bitmap b = BitmapFactory.decodeFile(file(c, url).getPath(), o);
                if (b == null) return;
                memory.put(key, b);
                Repo.main.post(() -> { if (key.equals(v.getTag())) v.setImageBitmap(b); });
            } catch (IOException e) {
                Repo.main.post(() -> { if (key.equals(v.getTag())) v.setTag(null); }); // try again next time
            }
        });
    }
}
