package io.github.zonnestralen.vista;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.Xml;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NYT articles for the car: a "Listen later" list (shared from the NYT app or a browser)
 * plus section feeds. Tapping one in Android Auto opens it in the NYT app on the phone
 * and then tries to press Play on the NYT app's player.
 */
public final class Nyt {
    public static final String NYT_PACKAGE = "com.nytimes.android";
    public static final String EXAMPLE = "https://www.nytimes.com/2026/12/11/opinion/mindy-kaling-glp1-ro-weight-women.html";
    private static final String TAG = "VistaNyt";
    private static final Pattern NYT_URL = Pattern.compile("https?://((www\\.|mobile\\.)?nytimes\\.com|nyti\\.ms)/[^\\s\"'<>]+");

    public static final String[][] FEEDS = {
            {"opinion", "NYT Opinion", "https://rss.nytimes.com/services/xml/rss/nyt/Opinion.xml"},
            {"home", "NYT Front page", "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml"},
    };

    public static final class Article {
        public final String title, url, note;
        Article(String t, String u, String n) { title = t; url = u; note = n; }
    }

    private static Nyt instance;
    public static synchronized Nyt get(Context c) {
        if (instance == null) instance = new Nyt(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Runnable> logListeners = new CopyOnWriteArrayList<>();
    private final ArrayList<String> log = new ArrayList<>();

    private Nyt(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("nyt", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("seeded", false)) {
            add(EXAMPLE, null);
            prefs.edit().putBoolean("seeded", true).apply();
        }
    }

    // ---------- Listen later list ----------

    /** Finds a nytimes.com link in shared text. */
    public static String findUrl(String text) {
        if (text == null) return null;
        Matcher m = NYT_URL.matcher(text);
        if (!m.find()) return null;
        String u = m.group().replaceFirst("^http://", "https://").replace("://mobile.", "://www.");
        if (u.contains("nyti.ms/")) return u; // short link: keep as is
        int q = u.indexOf('?');
        return q > 0 ? u.substring(0, q) : u;
    }

    /** "mindy-kaling-glp1-ro-weight-women" -> "Mindy kaling glp1 ro weight women". */
    public static String titleFromUrl(String url) {
        String s = url.replaceFirst("\\.html$", "").replaceFirst(".*/", "").replace('-', ' ').trim();
        return s.isEmpty() ? url : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public synchronized List<Article> saved() {
        List<Article> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("saved", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Article(o.optString("t"), o.optString("u"), "Saved"));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized boolean add(String url, String title) {
        if (url == null) return false;
        List<Article> list = saved();
        JSONArray a = new JSONArray();
        try {
            String t = title == null || title.trim().isEmpty() ? titleFromUrl(url) : title.trim();
            a.put(new JSONObject().put("t", t).put("u", url));
            for (Article x : list) if (!x.url.equals(url) && a.length() < 30) a.put(new JSONObject().put("t", x.title).put("u", x.url));
        } catch (Exception ignored) {}
        prefs.edit().putString("saved", a.toString()).apply();
        return true;
    }

    public synchronized void remove(String url) {
        JSONArray a = new JSONArray();
        try {
            for (Article x : saved()) if (!x.url.equals(url)) a.put(new JSONObject().put("t", x.title).put("u", x.url));
        } catch (Exception ignored) {}
        prefs.edit().putString("saved", a.toString()).apply();
    }

    // ---------- Section feeds (RSS) ----------

    /** Blocking: call off the main thread. */
    public List<Article> feed(String key) {
        for (String[] f : FEEDS) if (f[0].equals(key)) {
            try {
                return parseRss(Vista.download(f[2], 3_000_000));
            } catch (Exception e) {
                Log.w(TAG, "feed " + key, e);
                return new ArrayList<>();
            }
        }
        return new ArrayList<>();
    }

    static List<Article> parseRss(byte[] xml) throws Exception {
        List<Article> out = new ArrayList<>();
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new ByteArrayInputStream(xml), null);
        String title = null, link = null, tag = null;
        boolean inItem = false;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                tag = p.getName();
                if ("item".equals(tag)) { inItem = true; title = null; link = null; }
            } else if (ev == XmlPullParser.TEXT && inItem && tag != null) {
                if ("title".equals(tag)) title = (title == null ? "" : title) + p.getText();
                else if ("link".equals(tag)) link = (link == null ? "" : link) + p.getText();
            } else if (ev == XmlPullParser.END_TAG) {
                if ("item".equals(p.getName())) {
                    inItem = false;
                    String u = findUrl(link);
                    if (u != null && title != null && out.size() < 40) out.add(new Article(title.trim(), u, null));
                }
                tag = null;
            }
        }
        return out;
    }

    // ---------- Opening in the NYT app ----------

    public boolean canDrawOverlays() {
        return Settings.canDrawOverlays(ctx);
    }

    public boolean canControlMedia() {
        String s = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(ctx.getPackageName());
    }

    /**
     * Opens the article in the NYT app, also when Vista is in the background (needs
     * "Display over other apps"), then presses Play on the NYT player if it shows up
     * (needs notification access, which lets Vista see other apps' players).
     */
    public void openInNytApp(String url, String title) {
        log("Open: " + title);
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setPackage(NYT_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        View overlay = null;
        if (Build.VERSION.SDK_INT >= 35 && canDrawOverlays()) overlay = showTinyOverlay();
        try {
            ctx.startActivity(i);
            log("  asked Android to open the NYT app" + (canDrawOverlays() ? "" : " (no 'Display over other apps' permission: may be blocked)"));
        } catch (Exception e) {
            log("  could not open NYT app: " + e.getClass().getSimpleName() + " " + e.getMessage());
            try {
                ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                log("  opened the link without naming the NYT app instead");
            } catch (Exception e2) {
                log("  that failed too: " + e2.getMessage());
            }
        }
        final View ov = overlay;
        if (ov != null) main.postDelayed(() -> removeOverlay(ov), 3000);
        for (int s : new int[]{3, 6, 10, 15}) main.postDelayed(() -> checkNytPlayer(s), s * 1000L);
    }

    private View showTinyOverlay() {
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            View v = new View(ctx);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            wm.addView(v, lp);
            return v;
        } catch (Exception e) {
            log("  overlay failed: " + e.getMessage());
            return null;
        }
    }

    private void removeOverlay(View v) {
        try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).removeView(v); } catch (Exception ignored) {}
    }

    private boolean pressedPlay = false;

    private void checkNytPlayer(int seconds) {
        if (seconds == 3) pressedPlay = false;
        if (pressedPlay) return;
        if (!canControlMedia()) {
            if (seconds == 3) log("  no notification access: can't press Play in the NYT app");
            return;
        }
        try {
            MediaSessionManager m = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> sessions = m.getActiveSessions(new ComponentName(ctx, NytListener.class));
            MediaController nyt = null;
            StringBuilder seen = new StringBuilder();
            for (MediaController c : sessions) {
                seen.append(c.getPackageName()).append(' ');
                if (NYT_PACKAGE.equals(c.getPackageName())) nyt = c;
            }
            if (nyt == null) {
                log("  after " + seconds + " s: no NYT player yet (players: " + (seen.length() == 0 ? "none" : seen.toString().trim()) + ")");
                return;
            }
            PlaybackState st = nyt.getPlaybackState();
            int state = st == null ? -1 : st.getState();
            CharSequence t = nyt.getMetadata() == null ? null : nyt.getMetadata().getDescription().getTitle();
            log("  after " + seconds + " s: NYT player found, state " + state + (t == null ? "" : ", \"" + t + "\""));
            if (state != PlaybackState.STATE_PLAYING) {
                nyt.getTransportControls().play();
                log("  pressed Play on the NYT player");
            }
            pressedPlay = true;
        } catch (Exception e) {
            log("  player check failed: " + e.getMessage());
        }
    }

    // ---------- Diagnostics shown on the phone ----------

    public synchronized void log(String s) {
        Log.i(TAG, s);
        log.add(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " " + s);
        while (log.size() > 60) log.remove(0);
        for (Runnable r : logListeners) main.post(r);
    }

    public synchronized String logText() {
        StringBuilder b = new StringBuilder();
        for (int i = log.size() - 1; i >= 0; i--) b.append(log.get(i)).append('\n');
        return b.toString();
    }

    public void addLogListener(Runnable r) { logListeners.addIfAbsent(r); }
    public void removeLogListener(Runnable r) { logListeners.remove(r); }
}
