package io.github.zonnestralen.podcast;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Subscribing, searching and refreshing. */
final class Repo {
    static final String FIRST = "https://podcasts.apple.com/podcast/pivot/id1073226719";
    /** The Atlantic's narrated articles (its Megaphone feed; Apple's search doesn't list it). */
    static final String ATLANTIC = "https://feeds.megaphone.fm/audioarticles";

    /** Database work, one thing at a time so reads see earlier writes. */
    static final ExecutorService io = Executors.newSingleThreadExecutor();
    static final ExecutorService net = Executors.newFixedThreadPool(4);
    static final Handler main = new Handler(Looper.getMainLooper());
    /** Called on the main thread when lists may have changed. */
    static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    private static final Runnable tell = () -> { for (Runnable r : listeners) r.run(); };

    static void changed() {
        main.removeCallbacks(tell);
        main.postDelayed(tell, 100);
    }

    static final class Found {
        String title, author, image, url;
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("app", Context.MODE_PRIVATE); }

    /** Searches Apple's public podcast directory (no key or account needed). */
    static List<Found> search(String q) throws Exception {
        String cc = Locale.getDefault().getCountry();
        return itunes("https://itunes.apple.com/search?media=podcast&limit=30&term=" + Uri.encode(q)
                + (cc.length() == 2 ? "&country=" + cc : ""));
    }

    static List<Found> itunes(String url) throws Exception {
        JSONArray a = new JSONObject(new String(Net.get(url, 4 << 20), StandardCharsets.UTF_8)).getJSONArray("results");
        List<Found> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Found f = new Found();
            f.url = o.optString("feedUrl");
            if (f.url.isEmpty()) continue;
            f.title = o.optString("collectionName");
            f.author = o.optString("artistName");
            f.image = o.optString("artworkUrl600", o.optString("artworkUrl100"));
            l.add(f);
        }
        return l;
    }

    private static final Pattern URL_IN = Pattern.compile("(?i)\\b(?:https?|feed|pcast)://\\S+");
    private static final Pattern APPLE = Pattern.compile("(?i)(?:podcasts|itunes)\\.apple\\.com/\\S*?id(\\d+)");

    static String urlIn(String s) {
        Matcher m = URL_IN.matcher(s == null ? "" : s);
        return m.find() ? m.group().replaceFirst("(?i)^(feed|pcast)://", "https://") : null;
    }

    /** Subscribes to a feed address, an Apple Podcasts link, or a web page that points to a feed. */
    static long subscribe(Context c, String input) throws Exception {
        if (input.startsWith("find:")) input = find(input.substring(5));
        String url = urlIn(input);
        if (url == null) throw new IOException("That is not a link");
        Matcher m = APPLE.matcher(url);
        if (m.find()) {
            List<Found> l = itunes("https://itunes.apple.com/lookup?entity=podcast&id=" + m.group(1));
            if (l.isEmpty()) throw new IOException("This podcast has no public feed");
            url = l.get(0).url;
        }
        for (int i = 0; i < 2; i++) {
            HttpURLConnection h = Net.open(url);
            int code = h.getResponseCode();
            if (code != 200) { h.disconnect(); throw new IOException("Server answered " + code); }
            String etag = h.getHeaderField("ETag"), mod = h.getHeaderField("Last-Modified");
            byte[] b = Net.bytes(h, 40 << 20);
            String head = new String(b, 0, Math.min(b.length, 300000), StandardCharsets.UTF_8);
            if (head.contains("<rss")) {
                Feed f = Feed.parse(new ByteArrayInputStream(b));
                long id = Db.get(c).store(url, f, etag, mod);
                changed();
                return id;
            }
            String next = Feed.linkIn(head);
            if (next == null) break;
            url = new URL(new URL(url), next).toString();
        }
        throw new IOException("No podcast feed at that link. Try searching by name.");
    }

    /** Feed addresses in an OPML export (Castbox: Settings, Import/Export, Export OPML). */
    static List<String> opml(java.io.InputStream in) throws Exception {
        org.xmlpull.v1.XmlPullParser x = android.util.Xml.newPullParser();
        x.setInput(in, null);
        List<String> l = new ArrayList<>();
        for (int t = x.getEventType(); t != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; t = x.next()) {
            if (t != org.xmlpull.v1.XmlPullParser.START_TAG || !"outline".equalsIgnoreCase(x.getName())) continue;
            for (int i = 0; i < x.getAttributeCount(); i++)
                if ("xmlUrl".equalsIgnoreCase(x.getAttributeName(i)) && !x.getAttributeValue(i).isEmpty() && !l.contains(x.getAttributeValue(i)))
                    l.add(x.getAttributeValue(i));
        }
        return l;
    }

    private static final Object refreshing = new Object();

    /** Checks every podcast for new episodes. Returns how many could not be reached. Not for the main thread. */
    static int refresh(Context c) {
        synchronized (refreshing) {
            Db db = Db.get(c);
            int failed = 0;
            List<Db.Show> all = db.shows();
            for (Db.Show s : all) {
                try {
                    String[] v = db.validators(s.id);
                    HttpURLConnection h = Net.open(s.url, "If-None-Match", v[0], "If-Modified-Since", v[1]);
                    int code = h.getResponseCode();
                    if (code == 304) { h.disconnect(); continue; }
                    if (code != 200) { h.disconnect(); failed++; continue; }
                    String etag = h.getHeaderField("ETag"), mod = h.getHeaderField("Last-Modified");
                    Feed f = Feed.parse(new ByteArrayInputStream(Net.bytes(h, 40 << 20)));
                    if (db.show(s.id) != null) db.store(s.url, f, etag, mod); // not if removed meanwhile
                } catch (Exception e) {
                    failed++;
                }
            }
            db.clean();
            Jobs.autoDownload(c);
            if (failed == 0 || failed < all.size()) prefs(c).edit().putLong("refreshed", System.currentTimeMillis()).apply();
            changed();
            return failed;
        }
    }

    static boolean stale(Context c) {
        return System.currentTimeMillis() - prefs(c).getLong("refreshed", 0) > 30 * 60000L;
    }

    /** Standard podcasts, each added once (also to an app that was installed before it joined the list). */
    static final String[] DEFAULTS = {FIRST, ATLANTIC,
            // ChrisE's Castbox library, found by name in Apple's directory ("find:name|maker")
            // (The Atlantic Out Loud is not in Apple's directory any more; its narrated articles continue in Atlantic Audio Articles)
            "find:The Daily|New York Times",
            "find:Zomergasten|VPRO",
            "find:Het Uur|NRC",
            "find:The Opinions|New York Times",
            "find:Radio Atlantic|Atlantic",
            "find:Modern Love|New York Times",
            "find:The Ezra Klein Show|New York Times",
            "find:Club Random|Bill Maher",
            "find:The Audio Long Read|Guardian"};

    /** The feed of a podcast found by name, and by maker when given ("name|maker"), in Apple's directory. */
    static String find(String spec) throws Exception {
        String[] p = spec.split("\\|", 2);
        String want = norm(p[0]), maker = p.length > 1 ? norm(p[1]) : "";
        // the phone's own country first, then the Dutch and US directories (Dutch podcasts aren't in every country's)
        Found close = null;
        for (String cc : new String[]{Locale.getDefault().getCountry(), "NL", "US"}) {
            if (cc.length() != 2) continue;
            for (String q : new String[]{p[0] + (p.length > 1 ? " " + p[1] : ""), p[0]}) {
                for (Found f : itunes("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=15&country=" + cc + "&term=" + Uri.encode(q))) {
                    String t = norm(f.title), a = norm(f.author);
                    boolean byMaker = maker.isEmpty() || a.contains(maker) || t.contains(maker);
                    if (t.equals(want) && byMaker) return f.url;
                    if (close == null && byMaker && (t.contains(want) || want.contains(t))) close = f;
                }
            }
            if (close != null) return close.url;
        }
        throw new IOException("Could not find " + p[0]);
    }

    private static String norm(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    /** First start: begin with the standard podcasts. Tried again next time if there was no network. */
    static void firstRun(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        boolean old = p.getBoolean("started", false);
        Exception failed = addDefaults(c, p, old);
        if (failed != null) {
            Thread.sleep(10000); // one more try for those that failed: Apple's search limits quick lookups
            failed = addDefaults(c, p, old);
        }
        if (failed != null) {
            if (Db.get(c).shows().isEmpty()) throw failed;
            return; // the others work; try the missing ones next time
        }
        p.edit().putBoolean("started", true).apply();
    }

    /** Adds the standard podcasts not added before; returns the last failure, or null. */
    private static Exception addDefaults(Context c, SharedPreferences p, boolean old) {
        Exception failed = null;
        for (int i = 0; i < DEFAULTS.length; i++) {
            String key = "default:" + i;
            if (p.getBoolean(key, false)) continue;
            // Pivot was the only standard podcast in the first builds
            if (i == 0 && old) { p.edit().putBoolean(key, true).apply(); continue; }
            try {
                subscribe(c, DEFAULTS[i]);
                p.edit().putBoolean(key, true).apply();
            } catch (Exception e) {
                Log.w("Podcast", "standard podcast " + DEFAULTS[i] + ": " + e);
                failed = e;
            }
        }
        return failed;
    }
}
