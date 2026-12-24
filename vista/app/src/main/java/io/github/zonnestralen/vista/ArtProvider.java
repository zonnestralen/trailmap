package io.github.zonnestralen.vista;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.util.List;

/**
 * Artwork for Android Auto, read-only:
 * <ul>
 * <li>/photo/RUN-N.jpg: the current aerial photo;</li>
 * <li>/a/K/SIZE/H.jpg: an article's photo (K = the article's key, H = its photo's hash), cut square;</li>
 * <li>/l/SECTION.png: a coloured square with the section's first letter, for articles without a photo;</li>
 * <li>/t/LIST/K/H.png: a tile for a list in the Browse grid, the photo of article K under the list's colour.</li>
 * </ul>
 * Android Auto caches artwork by URI, so every URI names exactly what it shows. Photos are only
 * fetched from the NYT's own image hosts, by the address the app saved for that article.
 */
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

    // ---------- Addresses ----------

    static String key(String url) { return Integer.toHexString(url.hashCode()); }

    /** The article's photo cut square, or its section letter if it has no photo. */
    static Uri article(Context c, String url, int size) {
        String img = saved(c, url);
        if (img == null || !allowed(img)) return letter(MainActivity.section(url));
        return Uri.parse("content://" + AUTHORITY + "/a/" + key(url) + "/" + size + "/" + key(img) + ".jpg");
    }

    static Uri letter(String section) {
        return Uri.parse("content://" + AUTHORITY + "/l/" + Uri.encode(section.isEmpty() ? "NYT" : section) + ".png");
    }

    /** A Browse tile for a list: the photo of its first unheard article with a photo, under the list's colour. */
    static Uri tile(Context c, String list, List<Nyt.Article> articles) {
        Nyt nyt = Nyt.get(c);
        String pick = null, any = null;
        for (Nyt.Article a : articles) {
            String img = saved(c, a.url);
            if (img == null || !allowed(img)) continue;
            if (!nyt.heard(a.url)) { pick = a.url; break; }
            if (any == null) any = a.url;
        }
        if (pick == null) pick = any;
        String k = pick == null ? "-" : key(pick), h = pick == null ? "-" : key(saved(c, pick));
        return Uri.parse("content://" + AUTHORITY + "/t/" + Uri.encode(list) + "/" + k + "/" + h + ".png");
    }

    /** The photo address saved for an article (what the server side can look up again), or null. */
    static String saved(Context c, String url) {
        return c.getSharedPreferences("progress", Context.MODE_PRIVATE).getString("img" + key(url), null);
    }

    /** Only the NYT's image hosts (and, in test builds, the sample photos of the emulator check). */
    static boolean allowed(String img) {
        Uri u = Uri.parse(img);
        String h = u.getHost();
        if (!"https".equals(u.getScheme()) || h == null) return false;
        if (h.equals("nyt.com") || h.endsWith(".nyt.com") || h.equals("nytimes.com") || h.endsWith(".nytimes.com")) return true;
        return BuildConfig.DEBUG && h.equals("raw.githubusercontent.com") && u.getPath() != null && u.getPath().startsWith("/opencv/");
    }

    // ---------- Serving ----------

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        List<String> p = uri.getPathSegments();
        File f;
        if (p.size() >= 1 && p.get(0).equals("photo")) f = file(getContext());
        else {
            try { f = render(getContext(), p); } catch (Exception e) { f = null; }
        }
        if (f == null || !f.exists()) throw new FileNotFoundException("no picture for " + uri.getPath());
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** Draws the picture a path names (once; later calls use the file). Null if it can't be made. */
    static File render(Context c, List<String> p) throws Exception {
        File dir = new File(c.getCacheDir(), "car");
        dir.mkdirs();
        String name = String.join("_", p).replaceAll("[^A-Za-z0-9._-]", "-");
        File out = new File(dir, name);
        if (out.exists()) return out;
        Bitmap b;
        if (p.size() == 4 && p.get(0).equals("a")) {
            int size = Math.max(64, Math.min(1024, Integer.parseInt(p.get(2))));
            Bitmap photo = photo(c, p.get(1), p.get(3).replace(".jpg", ""), size);
            if (photo == null) return null;
            b = square(photo, size);
        } else if (p.size() == 2 && p.get(0).equals("l")) {
            b = letterTile(c, p.get(1).replace(".png", ""), 256);
        } else if (p.size() == 4 && p.get(0).equals("t")) {
            String k = p.get(2), h = p.get(3).replace(".png", "");
            Bitmap photo = k.equals("-") ? null : photo(c, k, h, 320);
            b = listTile(c, p.get(1), photo, 320);
        } else return null;
        File tmp = new File(dir, name + ".part");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            b.compress(name.endsWith(".png") ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 86, o);
        }
        if (!tmp.renameTo(out)) { tmp.delete(); return null; }
        trim(dir, 400);
        return out;
    }

    /** The photo saved for article key k, if it is still the one with hash h; downloaded once to the cache. */
    static Bitmap photo(Context c, String k, String h, int minSide) throws Exception {
        String img = c.getSharedPreferences("progress", Context.MODE_PRIVATE).getString("img" + k, null);
        if (img == null || !allowed(img) || !key(img).equals(h)) return null;
        File dir = new File(c.getCacheDir(), "art"); // shared with the phone screen
        dir.mkdirs();
        File f = new File(dir, key(img) + ".img");
        if (!f.exists()) {
            byte[] bytes = Vista.download(img, 6_000_000);
            File tmp = new File(dir, f.getName() + ".part");
            java.nio.file.Files.write(tmp.toPath(), bytes);
            if (!tmp.renameTo(f)) tmp.delete();
            trim(dir, 400);
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= minSide) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) f.delete();
        return b;
    }

    static Bitmap square(Bitmap src, int size) {
        int s = Math.min(src.getWidth(), src.getHeight());
        Rect from = new Rect((src.getWidth() - s) / 2, (src.getHeight() - s) / 2, (src.getWidth() + s) / 2, (src.getHeight() + s) / 2);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawBitmap(src, from, new Rect(0, 0, size, size), new Paint(Paint.FILTER_BITMAP_FLAG));
        return b;
    }

    /** Colours by section and list, the same family as the phone's topic tiles. */
    static final int[] PALETTE = {0xFF3E7CB1, 0xFF3FA37A, 0xFFB4553F, 0xFF7A5BB5, 0xFFC0892F, 0xFF2F8C8C, 0xFFB0476E, 0xFF5D7A3A, 0xFF6B7785};

    static int sectionColor(String section) { return PALETTE[Math.abs(section.hashCode()) % PALETTE.length]; }

    static Bitmap letterTile(Context c, String section, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        int color = sectionColor(section);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, size, size, color, darker(color, 0.55f), Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, size, size, p);
        p.setShader(null);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        String letter = section.equals("NYT") ? "T" : section.substring(0, 1).toUpperCase(java.util.Locale.US);
        p.setTextSize(size * 0.5f);
        cv.drawText(letter, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2f, p);
        return b;
    }

    /** List colours and icons for the Browse grid. */
    static int listColor(String list) {
        if (list.equals("mix")) return 0xFFE8743B;
        if (list.equals("foryou")) return 0xFFE0A526;
        if (list.equals("saved")) return 0xFF4A90E2;
        if (list.equals("top")) return 0xFFE0533D;
        if (list.equals("authors")) return 0xFF8E6BD6;
        if (list.equals("history")) return 0xFF6B7785;
        if (list.startsWith("topic:")) {
            for (int i = 0; i < Nyt.TOPICS.length; i++) if (Nyt.TOPICS[i][0].equals(list.substring(6))) return PALETTE[i % PALETTE.length];
        }
        return 0xFF39424D;
    }

    static int listIcon(String list) {
        if (list.equals("mix")) return R.drawable.ic_sunrise;
        if (list.equals("foryou")) return R.drawable.ic_l_star;
        if (list.equals("saved")) return R.drawable.ic_l_bookmark;
        if (list.equals("top")) return R.drawable.ic_l_trending;
        if (list.equals("authors")) return R.drawable.ic_l_person;
        if (list.equals("history")) return R.drawable.ic_l_history;
        if (list.startsWith("topic:")) return R.drawable.ic_l_tag;
        return R.drawable.ic_l_news;
    }

    /** The photo under the list's colour (or the plain colour), with the list's symbol in the corner. */
    static Bitmap listTile(Context c, String list, Bitmap photo, int size) {
        int color = listColor(list);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (photo != null) {
            cv.drawBitmap(square(photo, size), 0, 0, p);
            p.setShader(new LinearGradient(0, 0, 0, size, (color & 0x00FFFFFF) | 0x66000000, (color & 0x00FFFFFF) | 0xE6000000, Shader.TileMode.CLAMP));
        } else {
            p.setShader(new LinearGradient(0, 0, size, size, color, darker(color, 0.6f), Shader.TileMode.CLAMP));
        }
        cv.drawRect(0, 0, size, size, p);
        Drawable d = c.getDrawable(listIcon(list));
        if (d != null) {
            int s = photo != null ? size / 5 : size * 2 / 5;
            int x = photo != null ? size / 12 : (size - s) / 2, y = photo != null ? size - s - size / 12 : (size - s) / 2;
            d.setBounds(x, y, x + s, y + s);
            d.draw(cv);
        }
        return b;
    }

    /** A white symbol on a clear background, for the tabs at the top of the car screen. */
    static Bitmap tabIcon(Context c, int res) {
        int size = 96;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Drawable d = c.getDrawable(res);
        if (d != null) {
            d = d.mutate();
            d.setTint(Color.WHITE);
            d.setBounds(8, 8, size - 8, size - 8);
            d.draw(new Canvas(b));
        }
        return b;
    }

    static int darker(int c, float f) {
        return Color.rgb(Math.round(Color.red(c) * f), Math.round(Color.green(c) * f), Math.round(Color.blue(c) * f));
    }

    /** Keeps the newest files only. */
    private static void trim(File dir, int keep) {
        File[] fs = dir.listFiles();
        if (fs == null || fs.length <= keep) return;
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = keep; i < fs.length; i++) fs[i].delete();
    }

    @Override public String getType(Uri uri) { return uri.getPath() != null && uri.getPath().endsWith(".png") ? "image/png" : "image/jpeg"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
