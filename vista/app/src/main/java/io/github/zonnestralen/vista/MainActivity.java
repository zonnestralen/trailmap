package io.github.zonnestralen.vista;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Phone screen: the aerial photo full screen, a small top bar, and an NYT panel that slides over it. */
public class MainActivity extends Activity implements Vista.Listener {
    private static final String RELEASES = "https://api.github.com/repos/zonnestralen/trailmap/releases?per_page=40";
    private static final int CARD = Color.rgb(30, 32, 36);
    private static final int PANEL = Color.argb(240, 16, 17, 20);
    private static final int ACCENT = Color.rgb(74, 144, 226);
    private static final int MUTED = Color.rgb(160, 166, 175);

    private Vista vista;
    private PhotoView photo;
    private TextView info, locBtn, updBtn, nytBtn;
    private String updateUrl;
    private ScrollView nytPanel;
    private LinearLayout nytBox;
    private TextView nytLog;
    private boolean histOpen = false;
    private String openTopic = null;
    private boolean logOpen = false;
    private String panelMode = "nyt"; // "nyt" or "settings"
    private android.media.browse.MediaBrowser browser;
    private android.media.session.MediaController controller;
    private final android.media.session.MediaController.Callback playerCallback = new android.media.session.MediaController.Callback() {
        @Override public void onPlaybackStateChanged(android.media.session.PlaybackState st) { refreshPanel(); }
        @Override public void onMetadataChanged(android.media.MediaMetadata m) { refreshPanel(); }
    };
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable logChanged = () -> { if (nytLog != null) nytLog.setText(Nyt.get(this).logText()); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        vista = Vista.get(this);
        getWindow().setStatusBarColor(Color.BLACK);

        FrameLayout root = new FrameLayout(this);
        photo = new PhotoView(this);
        root.addView(photo, new FrameLayout.LayoutParams(-1, -1));

        // Top bar: name, build, two small buttons; a location hint only when needed.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(56), dp(16), dp(10));
        // Keep the buttons clear of the status bar and camera cutout (Android 15 draws edge to edge).
        top.setOnApplyWindowInsetsListener((v, in) -> {
            int t = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                t = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout()).top;
            } else {
                t = in.getSystemWindowInsetTop();
            }
            v.setPadding(dp(16), Math.max(t, dp(24)) + dp(20), dp(16), dp(10));
            return in;
        });
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(200, 0, 0, 0), Color.argb(0, 0, 0, 0)}));
        LinearLayout bar = row();
        TextView name = text("NYT Player", 22, Color.WHITE);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(name);
        TextView build = text("  build " + BuildConfig.BUILD_NUMBER, 12, MUTED);
        bar.addView(build, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(chip("Zoom", false, v -> vista.next()));
        bar.addView(chip("Settings", false, v -> openPanel("settings")));
        top.addView(bar);
        LinearLayout locRow = row();
        info = text("", 13, Color.WHITE);
        locRow.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        locBtn = chip("Allow", true, v -> askLocation());
        locRow.addView(locBtn);
        top.addView(locRow);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // NYT panel over the lower part of the screen.
        nytPanel = new ScrollView(this);
        GradientDrawable pg = new GradientDrawable();
        pg.setColor(PANEL);
        pg.setCornerRadii(new float[]{dp(18), dp(18), dp(18), dp(18), 0, 0, 0, 0});
        nytPanel.setBackground(pg);
        nytPanel.setVisibility(View.GONE);
        nytBox = new LinearLayout(this);
        nytBox.setOrientation(LinearLayout.VERTICAL);
        nytBox.setPadding(dp(14), dp(12), dp(14), dp(90));
        nytPanel.addView(nytBox);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, -1);
        np.topMargin = dp(160);
        root.addView(nytPanel, np);

        nytBtn = chip("NYT audio", true, v -> {
            if (nytPanel.getVisibility() == View.VISIBLE) closePanel(); else openPanel("nyt");
        });
        nytBtn.setTextSize(16);
        nytBtn.setPadding(dp(22), dp(12), dp(22), dp(12));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, dp(18), dp(28));
        root.addView(nytBtn, fp);

        setContentView(root);
        TopJob.schedule(this, false);
        refreshInfo();
        if (!vista.hasLocationPermission()) askLocation();
    }

    // ---------- small view helpers ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    /** Rounded text button; primary = filled accent colour. */
    private TextView chip(String label, boolean primary, View.OnClickListener l) {
        TextView t = text(label, 14, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        if (primary) g.setColor(ACCENT); else { g.setColor(Color.argb(90, 255, 255, 255)); }
        t.setBackground(g);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginStart(dp(8));
        t.setLayoutParams(lp);
        return t;
    }

    private LinearLayout card(String title, View right) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(14));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        c.setLayoutParams(lp);
        LinearLayout h = row();
        TextView t = text(title, 16, Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        h.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (right != null) h.addView(right);
        c.addView(h);
        return c;
    }

    private TextView note(String s) {
        TextView t = text(s, 13, MUTED);
        t.setPadding(0, dp(4), 0, dp(2));
        return t;
    }

    /** One article: title (max 2 lines) with small buttons on the right. */
    private LinearLayout articleRow(String title, String sub, View... buttons) {
        LinearLayout r = row();
        r.setPadding(0, dp(8), 0, dp(4));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 14, Color.WHITE);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        if (sub != null && !sub.isEmpty()) col.addView(text(sub, 12, MUTED));
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        for (View b : buttons) r.addView(b);
        return r;
    }

    // ---------- lifecycle ----------

    @Override protected void onStart() {
        super.onStart();
        Nyt.get(this).addLogListener(logChanged);
        browser = new android.media.browse.MediaBrowser(this,
                new android.content.ComponentName(this, VistaMediaService.class),
                new android.media.browse.MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        controller = new android.media.session.MediaController(MainActivity.this, browser.getSessionToken());
                        controller.registerCallback(playerCallback);
                        refreshPanel();
                    }
                }, null);
        browser.connect();
        refreshPanel();
        vista.addListener(this);
        vista.start();
        vista.permissionsChanged();
        refreshInfo();
    }

    @Override protected void onStop() {
        Nyt.get(this).removeLogListener(logChanged);
        if (controller != null) controller.unregisterCallback(playerCallback);
        controller = null;
        if (browser != null) browser.disconnect();
        vista.removeListener(this);
        vista.stop();
        super.onStop();
    }

    @Override public void onVistaChanged() { photo.invalidate(); }

    @Override public void onBackPressed() {
        if (nytPanel.getVisibility() == View.VISIBLE) closePanel(); else super.onBackPressed();
    }

    private void openPanel(String mode) {
        panelMode = mode;
        nytPanel.setVisibility(View.VISIBLE);
        nytBtn.setText("Close");
        refreshPanel();
    }

    private void closePanel() {
        nytPanel.setVisibility(View.GONE);
        nytBtn.setText("NYT audio");
    }

    private void refreshPanel() {
        if (nytPanel == null || nytPanel.getVisibility() != View.VISIBLE) return;
        if ("settings".equals(panelMode)) buildSettings(); else buildNyt();
    }

    /** Plays an article with Vista's own player (same as in the car); without audio it opens the NYT app. */
    private void play(Nyt.Article a, String list) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        if (controller == null) { Nyt.get(this).log("Player not ready yet, try again"); return; }
        Bundle ex = new Bundle();
        ex.putString("title", a.title);
        ex.putString("list", list);
        controller.getTransportControls().playFromMediaId("open:" + a.url, ex);
    }

    /** "Now playing" card with Pause/Play and Stop, when an article is loaded. */
    private void addPlayer() {
        if (controller == null || controller.getMetadata() == null || controller.getPlaybackState() == null) return;
        String id = controller.getMetadata().getString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID);
        if (id == null || !id.startsWith("open:")) return;
        int st = controller.getPlaybackState().getState();
        if (st == android.media.session.PlaybackState.STATE_STOPPED || st == android.media.session.PlaybackState.STATE_NONE) return;
        boolean playing = st == android.media.session.PlaybackState.STATE_PLAYING;
        LinearLayout c = card("Now playing", null);
        TextView t = text(String.valueOf(controller.getMetadata().getString(android.media.MediaMetadata.METADATA_KEY_TITLE)), 14, Color.WHITE);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        String line = controller.getMetadata().getString(android.media.MediaMetadata.METADATA_KEY_ARTIST);
        if (st == android.media.session.PlaybackState.STATE_BUFFERING || st == android.media.session.PlaybackState.STATE_CONNECTING) line = "Loading…";
        if (line != null) c.addView(note(line));
        LinearLayout r = row();
        r.setPadding(0, dp(6), 0, 0);
        r.addView(chip("−15 s", false, v -> controller.getTransportControls().rewind()));
        r.addView(chip(playing ? "Pause" : "Play", true, v -> {
            if (playing) controller.getTransportControls().pause(); else controller.getTransportControls().play();
        }));
        r.addView(chip("+30 s", false, v -> controller.getTransportControls().fastForward()));
        r.addView(chip("Stop", false, v -> controller.getTransportControls().stop()));
        c.addView(r);
        nytBox.addView(c);
    }

    // ---------- Settings panel ----------

    private void buildSettings() {
        Nyt nyt = Nyt.get(this);
        nytBox.removeAllViews();
        TextView h = text("Settings", 20, Color.WHITE);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        nytBox.addView(h);

        boolean loc = vista.hasLocationPermission(), bg = background();
        LinearLayout l = card("Location", text(loc && bg ? "✓" : "!", 16, loc && bg ? Color.rgb(110, 200, 120) : Color.rgb(240, 180, 80)));
        l.addView(note(loc && bg ? "Allowed all the time, so the car screen follows you with the phone locked."
                : "Set location to \"Allow all the time\" so the car screen keeps following you."));
        if (!(loc && bg)) { LinearLayout r = row(); r.addView(chip("Allow", true, v -> askLocation())); l.addView(r); }
        nytBox.addView(l);

        boolean ov = nyt.canDrawOverlays();
        LinearLayout o = card("Display over other apps", text(ov ? "✓" : "optional", 14, ov ? Color.rgb(110, 200, 120) : MUTED));
        o.addView(note("Only needed when an article has no audio: then NYT Player opens it in the NYT app from the car."));
        if (!ov) {
            o.addView(note("Android greys this switch out for apps not installed from the Play Store. To allow it:\n"
                    + "1. Tap \"App info\" below.\n"
                    + "2. Tap ⋮ (top right) › \"Allow restricted settings\" and confirm.\n"
                    + "3. Come back and tap \"Allow\", then switch it on for NYT Player."));
            LinearLayout r = row();
            r.setPadding(0, dp(6), 0, 0);
            r.addView(chip("App info", false, v -> startActivity(
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));
            r.addView(chip("Allow", true, v -> startActivity(
                    new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))));
            o.addView(r);
        }
        nytBox.addView(o);

        LinearLayout u = card("Updates", null);
        u.addView(note("You have build " + BuildConfig.BUILD_NUMBER + "."));
        LinearLayout r = row();
        r.setPadding(0, dp(6), 0, 0);
        updBtn = chip(updateUrl != null ? "Download" : "Check for updates", true, v -> onUpdateButton());
        r.addView(updBtn);
        u.addView(r);
        nytBox.addView(u);
    }

    // ---------- NYT panel ----------

    private void buildNyt() {
        Nyt nyt = Nyt.get(this);
        nytBox.removeAllViews();
        nytBox.addView(note("In the car, open NYT Player and pick a list. To add an article, use Share › NYT Player in the NYT app. When an article ends, the next one in the list starts."));


        addPlayer();

        List<Nyt.Article> saved = nyt.saved();
        LinearLayout later = card("Listen later", text(saved.size() + "", 14, MUTED));
        if (saved.isEmpty()) later.addView(note("Nothing yet. Share an article to NYT Player."));
        for (Nyt.Article a : saved) {
            later.addView(articleRow(a.title, nyt.status(a.url),
                    chip(nyt.position(a.url) > 5000 ? "Resume" : "Play", true, v -> play(a, "saved")),
                    chip("Remove", false, v -> { nyt.remove(a.url); buildNyt(); })));
        }
        nytBox.addView(later);

        LinearLayout topCard = card("Top 10 with audio", chip(nyt.isSearching() ? "Searching…" : "Search", true, v -> searchTop5()));
        long t = nyt.top5Time();
        topCard.addView(note(nyt.isSearching() ? "Checking the most read articles one by one, about two minutes."
                : t == 0 ? "Not searched yet. Tap Search. It also refreshes daily at 5:00 on wifi." : "Most read, read aloud · refreshes daily at 5:00 on wifi · last "
                + new SimpleDateFormat("EEE HH:mm", Locale.US).format(new Date(t))));
        for (Nyt.Article a : nyt.top5()) {
            boolean isSaved = nyt.isSaved(a.url);
            TextView add = chip(isSaved ? "Saved" : "+ Later", false, isSaved ? null : v -> { nyt.add(a.url, a.title); buildNyt(); });
            if (isSaved) add.setAlpha(0.5f);
            boolean heard = nyt.heard(a.url);
            LinearLayout ar = articleRow(a.title, nyt.status(a.url), add,
                    chip(!heard && nyt.position(a.url) > 5000 ? "Resume" : "Play", true, v -> play(a, "top")));
            if (heard) ar.getChildAt(0).setAlpha(0.5f);
            topCard.addView(ar);
        }
        nytBox.addView(topCard);

        LinearLayout tc = card("Topics", chip(nyt.isSearching() ? "Searching…" : "Search all", false, v -> searchTopics(null)));
        tc.addView(note("Newest articles that can be read aloud, " + Nyt.PER_TOPIC + " per topic. Also refreshed daily at 5:00 on wifi. In the car each topic is its own list."));
        SimpleDateFormat tf = new SimpleDateFormat("EEE HH:mm", Locale.US);
        for (String[] tp : Nyt.TOPICS) {
            List<Nyt.Article> list = nyt.topic(tp[0]);
            long when = nyt.topicTime(tp[0]);
            boolean busy = tp[0].equals(nyt.searchingTopic());
            boolean open = tp[0].equals(openTopic);
            String sub = busy ? "searching…" : when == 0 ? "not searched yet" : list.size() + " with audio · " + tf.format(new Date(when));
            LinearLayout tr = articleRow(tp[1], sub,
                    chip(open ? "Hide" : "Show", false, v -> { openTopic = tp[0].equals(openTopic) ? null : tp[0]; buildNyt(); }),
                    chip("Search", true, v -> searchTopics(tp[0])));
            tc.addView(tr);
            if (open) {
                if (list.isEmpty()) tc.addView(note("Nothing yet. Tap Search."));
                for (Nyt.Article a : list) {
                    boolean isSaved = nyt.isSaved(a.url), heard = nyt.heard(a.url);
                    TextView add = chip(isSaved ? "Saved" : "+ Later", false, isSaved ? null : v -> { nyt.add(a.url, a.title); buildNyt(); });
                    if (isSaved) add.setAlpha(0.5f);
                    LinearLayout ar = articleRow("   " + a.title, nyt.status(a.url), add,
                            chip(!heard && nyt.position(a.url) > 5000 ? "Resume" : "Play", true, v -> play(a, "topic:" + tp[0])));
                    if (heard) ar.getChildAt(0).setAlpha(0.5f);
                    tc.addView(ar);
                }
            }
        }
        nytBox.addView(tc);

        List<Nyt.Played> hist = nyt.history();
        LinearLayout hc = card("Played this week", chip(histOpen ? "Hide" : "Show " + hist.size(), false, v -> { histOpen = !histOpen; buildNyt(); }));
        if (histOpen) {
            if (hist.isEmpty()) hc.addView(note("Nothing played in the last 7 days."));
            SimpleDateFormat df = new SimpleDateFormat("EEE HH:mm", Locale.US);
            for (Nyt.Played p : hist) {
                String sub = df.format(new Date(p.when)) + (p.heard ? " · heard" : nyt.position(p.url) > 5000 ? " · " + nyt.status(p.url) : "");
                hc.addView(articleRow(p.title, sub,
                        chip("Read", false, v -> {
                            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(p.url))); } catch (Exception ignored) {}
                        }),
                        chip("Play", true, v -> play(new Nyt.Article(p.title, p.url, null), null))));
            }
        }
        nytBox.addView(hc);

        LinearLayout logCard = card("Log", chip(logOpen ? "Hide" : "Show", false, v -> { logOpen = !logOpen; buildNyt(); }));
        if (logOpen) {
            LinearLayout r = row();
            r.setPadding(0, dp(6), 0, dp(4));
            r.addView(chip("Test first article", false, v -> {
                List<Nyt.Article> l = nyt.saved();
                if (l.isEmpty()) return;
                Nyt.Article a = l.get(0);
                nyt.log("Test: " + a.title);
                new Thread(() -> nyt.findAudio(a.url)).start();
            }));
            logCard.addView(r);
            nytLog = text(nyt.logText(), 12, MUTED);
            nytLog.setTextIsSelectable(true);
            logCard.addView(nytLog);
        } else {
            nytLog = null;
        }
        nytBox.addView(logCard);
    }

    /** Searches one topic, or all of them (key null), in the background. */
    private void searchTopics(String key) {
        Nyt nyt = Nyt.get(this);
        if (nyt.isSearching()) return;
        if (key != null) openTopic = key;
        new Thread(() -> {
            if (key == null) nyt.searchAllTopics(); else nyt.searchTopic(key);
            main.post(this::refreshPanel);
        }).start();
        main.postDelayed(this::refreshPanel, 200);
    }

    /** Only the Search button starts a search; it runs in the background and the list updates when done. */
    private void searchTop5() {
        Nyt nyt = Nyt.get(this);
        if (nyt.isSearching()) return;
        new Thread(() -> {
            nyt.searchPopular();
            main.post(this::refreshPanel);
        }).start();
        main.postDelayed(this::refreshPanel, 200); // show "Searching…"
    }

    // ---------- location and updates ----------

    private boolean background() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshInfo() {
        View row = (View) info.getParent();
        if (!vista.hasLocationPermission()) {
            info.setText("NYT Player needs your location for the aerial photo.");
            row.setVisibility(View.VISIBLE);
        } else if (!background()) {
            info.setText("For the car: set location to \"Allow all the time\".");
            row.setVisibility(View.VISIBLE);
        } else {
            row.setVisibility(View.GONE);
        }
    }

    private void askLocation() {
        if (!vista.hasLocationPermission()) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        } else if (!background()) {
            if (Build.VERSION.SDK_INT >= 30) {
                // Android 11+ only offers "Allow all the time" on the app's settings page.
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } else {
                requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 2);
            }
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        vista.permissionsChanged();
        refreshInfo();
    }

    private void onUpdateButton() {
        if (updateUrl != null) {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(updateUrl)));
            return;
        }
        updBtn.setText("Checking…");
        Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String label;
            String url = null;
            try {
                JSONArray a = new JSONArray(new String(Vista.download(RELEASES, 3_000_000), "UTF-8"));
                int best = 0;
                Pattern p = Pattern.compile("^vista-(\\d+)$");
                for (int i = 0; i < a.length(); i++) {
                    Matcher m = p.matcher(a.getJSONObject(i).optString("tag_name"));
                    if (m.find()) best = Math.max(best, Integer.parseInt(m.group(1)));
                }
                if (best > BuildConfig.BUILD_NUMBER) {
                    label = "Get build " + best;
                    url = "https://github.com/zonnestralen/trailmap/releases/download/vista-" + best + "/Vista.apk";
                } else {
                    label = "Up to date";
                }
            } catch (Exception e) {
                label = "Offline";
            }
            final String fl = label, fu = url;
            h.post(() -> { updBtn.setText(fl); updateUrl = fu; });
        }).start();
    }

    /** Full-screen view that paints the current photo the same way as the car screen. */
    private final class PhotoView extends View {
        private final Painter painter = new Painter();
        PhotoView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) { painter.draw(c, vista.shown(), vista.status(), null); }
    }
}
