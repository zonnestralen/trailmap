package io.github.zonnestralen.vista;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phone screen: the aerial photo full screen with a small top bar, and the article panel over it
 * (open on launch). Settings and the diagnostic log live in a second panel.
 */
public class MainActivity extends Activity implements Vista.Listener {
    private static final String RELEASES = "https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/vista-"
            + "?per_page=100"; // only this app's tags, so other apps' releases can't push ours off the page
    private static final int CARD = Color.rgb(28, 29, 33);
    private static final int CARD_EDGE = Color.argb(26, 255, 255, 255);
    private static final Typeface SERIF_BOLD = Typeface.create(Typeface.SERIF, Typeface.BOLD);
    private static final int PANEL = Color.argb(242, 16, 17, 20);
    private static final int ACCENT = Color.rgb(74, 144, 226);
    private static final int MUTED = Color.rgb(160, 166, 175);
    private static final int OK = Color.rgb(110, 200, 120);
    private static final int WARN = Color.rgb(240, 180, 80);

    private final Handler main = new Handler(Looper.getMainLooper());
    private Vista vista;
    private Nyt nyt;
    private PhotoView photo;
    private TextView info, panelBtn, updateChip;
    private ScrollView panel;
    private LinearLayout box;
    private String panelMode = "nyt"; // "nyt" or "settings"
    private boolean histOpen, logOpen, chooseAuthors;
    private String openAuthor;
    private View topCardView;
    private boolean scrollToTop;
    private String openTopic;
    private TextView logView;

    // Update check
    private String updateUrl;
    private int updateBuild;
    private boolean checking;
    private String updateLabel;

    // Connection to the player service (the same player the car uses)
    private MediaBrowser browser;
    private MediaController controller;
    private TextView progressText;
    private ProgressBar progressBar;
    private final MediaController.Callback playerCallback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState st) { refreshPanel(); }
        @Override public void onMetadataChanged(MediaMetadata m) { refreshPanel(); }
    };
    private final Runnable logChanged = () -> { if (logView != null) logView.setText(nyt.logText()); };
    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            updateProgress();
            main.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        vista = Vista.get(this);
        nyt = Nyt.get(this);
        getWindow().setStatusBarColor(Color.BLACK);

        FrameLayout root = new FrameLayout(this);
        photo = new PhotoView(this);
        root.addView(photo, new FrameLayout.LayoutParams(-1, -1));

        // Top bar: name and build, Update (only when there is one), Zoom and Settings; a location hint when needed.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(56), dp(16), dp(10));
        top.setOnApplyWindowInsetsListener((v, in) -> { // stay clear of the status bar and camera cutout
            int t = Build.VERSION.SDK_INT >= 30
                    ? in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()).top
                    : in.getSystemWindowInsetTop();
            v.setPadding(dp(16), Math.max(t, dp(24)) + dp(16), dp(16), dp(10));
            return in;
        });
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(210, 0, 0, 0), Color.argb(0, 0, 0, 0)}));
        LinearLayout bar = row();
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView name = text("NYT Player", 24, Color.WHITE);
        name.setTypeface(SERIF_BOLD);
        name.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        titleCol.addView(name);
        titleCol.addView(text("build " + BuildConfig.BUILD_NUMBER, 12, MUTED));
        bar.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));
        updateChip = chip("Update", true, v -> onUpdateButton());
        updateChip.setVisibility(View.GONE);
        bar.addView(updateChip);
        bar.addView(chip("Zoom", false, v -> vista.next()));
        bar.addView(chip("Settings", false, v -> {
            if (panel.getVisibility() == View.VISIBLE && "settings".equals(panelMode)) openPanel("nyt"); else openPanel("settings");
        }));
        top.addView(bar);
        LinearLayout locRow = row();
        locRow.setPadding(0, dp(8), 0, 0);
        info = text("", 13, Color.WHITE);
        locRow.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        locRow.addView(chip("Allow", true, v -> askLocation()));
        top.addView(locRow);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // The panel over the lower part of the screen; the photo stays visible above it.
        panel = new ScrollView(this);
        GradientDrawable pg = new GradientDrawable();
        pg.setColor(PANEL);
        pg.setCornerRadii(new float[]{dp(18), dp(18), dp(18), dp(18), 0, 0, 0, 0});
        panel.setBackground(pg);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(6), dp(14), dp(96));
        panel.addView(box);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, -1);
        np.topMargin = dp(190);
        root.addView(panel, np);

        // One floating button: hide the panel to see the photo, or bring the articles back.
        panelBtn = chip("Photo", true, v -> {
            if (panel.getVisibility() == View.VISIBLE) closePanel(); else openPanel("nyt");
        });
        panelBtn.setTextSize(16);
        panelBtn.setPadding(dp(22), dp(12), dp(22), dp(12));
        panelBtn.setElevation(dp(6));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, dp(18), dp(28));
        root.addView(panelBtn, fp);
        panelBtn.setOnApplyWindowInsetsListener((v, in) -> { // above the gesture/navigation bar
            int bottom = Build.VERSION.SDK_INT >= 30 ? in.getInsets(WindowInsets.Type.systemBars()).bottom : in.getSystemWindowInsetBottom();
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            lp.bottomMargin = bottom + dp(20);
            v.setLayoutParams(lp);
            return in;
        });

        setContentView(root);
        handleIntent(getIntent());
        TopJob.schedule(this, false);
        refreshInfo();
        if (!vista.hasLocationPermission()) askLocation();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    /** From the Sunday digest: open the articles at Most read. */
    private void handleIntent(Intent i) {
        if (i != null && "top".equals(i.getStringExtra(TopJob.EXTRA_SECTION))) {
            scrollToTop = true;
            openTopic = "top";
            openPanel("nyt");
        }
    }

    // ---------- Small view helpers ----------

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

    /** Rounded button; primary = filled accent colour. A null listener shows it disabled. */
    private TextView chip(String label, boolean primary, View.OnClickListener l) {
        TextView t = text(label, 14, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        t.setMinWidth(dp(48));
        t.setMinHeight(dp(44)); // comfortable to hit, also while the car is moving
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(22));
        if (primary) g.setColor(ACCENT);
        else { g.setColor(Color.argb(22, 255, 255, 255)); g.setStroke(Math.max(1, dp(1)), Color.argb(70, 255, 255, 255)); }
        t.setBackground(g);
        if (primary) t.setTypeface(Typeface.DEFAULT_BOLD);
        if (l != null) t.setOnClickListener(l); else t.setAlpha(0.45f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginStart(dp(8));
        t.setLayoutParams(lp);
        return t;
    }

    /** Compact button for article rows, so titles keep their room. */
    private TextView small(String label, boolean primary, View.OnClickListener l) {
        TextView t = chip(label, primary, l);
        t.setTextSize(13);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setMinHeight(dp(40));
        return t;
    }

    private LinearLayout card(String title, String subtitle, View right) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(16));
        g.setStroke(Math.max(1, dp(1) / 2), CARD_EDGE);
        c.setBackground(g);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        c.setLayoutParams(lp);
        LinearLayout h = row();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 19, Color.WHITE);
        t.setTypeface(SERIF_BOLD); // newspaper-style section heading
        col.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) { TextView st = text(subtitle, 12, MUTED); st.setPadding(0, dp(2), 0, 0); col.addView(st); }
        h.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        if (right != null) h.addView(right);
        c.addView(h);
        return c;
    }

    private TextView note(String s) {
        TextView t = text(s, 13, MUTED);
        t.setPadding(0, dp(6), 0, dp(2));
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Color.argb(28, 255, 255, 255));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2));
        lp.topMargin = dp(6);
        v.setLayoutParams(lp);
        return v;
    }

    /** One article: full title and a grey line below, with buttons on the right. */
    private LinearLayout articleRow(String title, String sub, boolean dim, View... buttons) {
        LinearLayout r = row();
        r.setPadding(0, dp(10), 0, dp(4));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 15, Color.WHITE); // full title, wrapped over as many lines as it needs
        t.setLineSpacing(0, 1.08f);
        col.addView(t);
        if (sub != null && !sub.isEmpty()) col.addView(text(sub, 12, MUTED));
        if (dim) col.setAlpha(0.5f);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        for (View b : buttons) r.addView(b);
        return r;
    }

    /** Play, or Resume when the article was started before. */
    private TextView playButton(Nyt.Article a, String list) {
        boolean resume = !nyt.heard(a.url) && nyt.position(a.url) > 5000;
        return small(resume ? "Resume" : "Play", true, v -> play(a, list));
    }

    /** Opens the Claude app (or the share sheet) with the article, to talk about it. */
    private void discuss(String title, String url) {
        String[] about = nyt.about(url);
        StringBuilder b = new StringBuilder("\u201C").append(title).append("\u201D\n\n");
        b.append("Let's discuss this New York Times article");
        b.append(nyt.heard(url) || nyt.position(url) > 60_000 ? " that I listened to.\n\n" : ".\n\n");
        if (about != null && !about[0].isEmpty()) b.append("By: ").append(about[0]).append('\n');
        b.append("Link: ").append(url).append('\n');
        if (about != null && !about[1].isEmpty()) b.append("Summary: ").append(about[1]).append('\n');
        b.append("\nIf you can't open the link, work from the title and summary and tell me so. "
                + "Start with a short take on the main argument, then ask what I thought of it.");
        // Also on the clipboard: if Claude shows an older text, paste this one instead.
        try {
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(android.content.ClipData.newPlainText("Discuss", b.toString()));
        } catch (Exception ignored) {}
        nyt.log("Discuss: " + title + "  " + url + (about != null ? "  (by " + about[0] + ")" : "  (no summary)"));
        final String text = b.toString();
        SharedPreferences p = getSharedPreferences("app", MODE_PRIVATE);
        if (!p.getBoolean("discussExplained2", false)) {
            // The Claude app adds shared text to the chat that is already open, so every article
            // ended up in the same chat. A copied text in a new chat is reliable.
            new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Discuss with Claude")
                    .setMessage("Only this article is copied.\n\nIn Claude, tap New chat. If the message box still holds text from earlier shares, clear it first (Claude keeps unsent text). Then long-press the box and Paste.")
                    .setPositiveButton("Open Claude", (dl, w) -> { p.edit().putBoolean("discussExplained2", true).apply(); openClaude(text, title); })
                    .setNegativeButton("Cancel", null)
                    .show();
        } else {
            openClaude(text, title);
        }
    }

    /** Opens the Claude app itself (not its share screen); the text is on the clipboard. */
    private void openClaude(String text, String title) {
        Intent launch = getPackageManager().getLaunchIntentForPackage("com.anthropic.claude");
        if (launch != null) {
            android.widget.Toast.makeText(this, "Copied: " + title + "\nNew chat › Paste", android.widget.Toast.LENGTH_LONG).show();
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else { // no Claude app: let Android offer the apps that take text
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(send, "Discuss with"));
        }
    }

    private TextView discussButton(String title, String url) {
        TextView t = small("💬", false, v -> discuss(title, url));
        t.setContentDescription("Discuss with Claude");
        return t;
    }

    private TextView laterButton(Nyt.Article a) {
        boolean saved = nyt.isSaved(a.url);
        return small(saved ? "Saved" : "+ Later", false, saved ? null : v -> { nyt.add(a.url, a.title); refreshPanel(); });
    }

    // ---------- Lifecycle ----------

    @Override protected void onStart() {
        super.onStart();
        nyt.addLogListener(logChanged);
        browser = new MediaBrowser(this, new ComponentName(this, VistaMediaService.class),
                new MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        if (browser == null) return;
                        controller = new MediaController(MainActivity.this, browser.getSessionToken());
                        controller.registerCallback(playerCallback);
                        refreshPanel();
                    }
                }, null);
        browser.connect();
        vista.addListener(this);
        vista.start();
        vista.permissionsChanged();
        refreshInfo();
        refreshPanel();
        main.post(progressTick);
        autoCheckUpdate();
    }

    @Override protected void onStop() {
        main.removeCallbacks(progressTick);
        nyt.removeLogListener(logChanged);
        if (controller != null) controller.unregisterCallback(playerCallback);
        controller = null;
        if (browser != null) browser.disconnect();
        browser = null;
        vista.removeListener(this);
        vista.stop();
        super.onStop();
    }

    @Override public void onVistaChanged() { main.post(photo::invalidate); }

    @Override public void onBackPressed() {
        if (panel.getVisibility() == View.VISIBLE && "settings".equals(panelMode)) openPanel("nyt");
        else if (panel.getVisibility() == View.VISIBLE) closePanel();
        else super.onBackPressed();
    }

    private void openPanel(String mode) {
        panelMode = mode;
        panel.setVisibility(View.VISIBLE);
        panel.scrollTo(0, 0);
        panelBtn.setText("Photo");
        refreshPanel();
    }

    private void closePanel() {
        panel.setVisibility(View.GONE);
        panelBtn.setText("Articles");
    }

    private void refreshPanel() {
        if (box == null || panel.getVisibility() != View.VISIBLE) return;
        if (getCurrentFocus() instanceof android.widget.EditText) return; // don't wipe what is being typed
        int y = panel.getScrollY();
        if ("settings".equals(panelMode)) buildSettings(); else buildArticles();
        if (scrollToTop && topCardView != null && "nyt".equals(panelMode)) {
            scrollToTop = false;
            panel.post(() -> {
                View card = (View) topCardView.getParent();
                panel.scrollTo(0, Math.max(0, card.getTop() + topCardView.getTop() - dp(8)));
            });
        } else {
            panel.post(() -> panel.scrollTo(0, y)); // keep the place when a list updates
        }
    }

    // ---------- Playing (through the same player as the car) ----------

    private void play(Nyt.Article a, String list) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        if (controller == null) {
            android.widget.Toast.makeText(this, "The player is still starting. Tap again in a moment.", android.widget.Toast.LENGTH_SHORT).show();
            nyt.log("The player is still starting; tap again in a moment");
            return;
        }
        Bundle ex = new Bundle();
        ex.putString("title", a.title);
        ex.putString("list", list);
        controller.getTransportControls().playFromMediaId(VistaMediaService.OPEN + a.url, ex);
    }

    /** "Now playing": title, status, progress bar and the buttons. Hidden when nothing is loaded. */
    private void addPlayer() {
        progressText = null;
        progressBar = null;
        if (controller == null || controller.getMetadata() == null || controller.getPlaybackState() == null) return;
        MediaMetadata md = controller.getMetadata();
        String id = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        if (id == null || !id.startsWith(VistaMediaService.OPEN)) return;
        int st = controller.getPlaybackState().getState();
        if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE) return;
        boolean playing = st == PlaybackState.STATE_PLAYING;
        boolean loading = st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING;
        boolean error = st == PlaybackState.STATE_ERROR;

        LinearLayout c = card("Now playing", null, null);
        GradientDrawable ng = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(28, 52, 82), Color.rgb(24, 26, 31)});
        ng.setCornerRadius(dp(16));
        ng.setStroke(Math.max(1, dp(1) / 2), Color.argb(60, 74, 144, 226));
        c.setBackground(ng);
        TextView t = text(String.valueOf(md.getString(MediaMetadata.METADATA_KEY_TITLE)), 18, Color.WHITE);
        t.setTypeface(Typeface.SERIF);
        t.setLineSpacing(0, 1.1f);
        t.setPadding(0, dp(6), 0, 0);
        c.addView(t);
        String line = loading ? "Loading…" : md.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (error && controller.getPlaybackState().getErrorMessage() != null) line = controller.getPlaybackState().getErrorMessage().toString();
        if (line != null) {
            TextView l = note(line);
            if (error) l.setTextColor(WARN);
            c.addView(l);
        }
        long dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (dur > 0 && !error) {
            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setMax(1000);
            progressBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
            progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(6));
            lp.topMargin = dp(8);
            c.addView(progressBar, lp);
            progressText = text("", 12, MUTED);
            c.addView(progressText);
            updateProgress();
        }
        LinearLayout r = row();
        r.setPadding(0, dp(8), 0, 0);
        r.setGravity(Gravity.CENTER);
        r.addView(small("−15 s", false, loading || error ? null : v -> controller.getTransportControls().rewind()));
        r.addView(small(playing ? "Pause" : error ? "Try again" : "Play", true, loading ? null : v -> {
            if (playing) controller.getTransportControls().pause(); else controller.getTransportControls().play();
        }));
        r.addView(small("+30 s", false, loading || error ? null : v -> controller.getTransportControls().fastForward()));
        r.addView(small("Stop", false, v -> controller.getTransportControls().stop()));
        c.addView(r);
        final String nowUrl = id.substring(VistaMediaService.OPEN.length());
        final String nowTitle = String.valueOf(md.getString(MediaMetadata.METADATA_KEY_TITLE));
        LinearLayout r2 = row();
        r2.setPadding(0, dp(8), 0, 0);
        r2.setGravity(Gravity.CENTER);
        r2.addView(small("💬  Discuss with Claude", false, v -> discuss(nowTitle, nowUrl)));
        r2.addView(small("Not for me", false, v -> controller.getTransportControls().sendCustomAction("notforme", null)));
        c.addView(r2);
        box.addView(c);
    }

    private void updateProgress() {
        if (progressText == null || controller == null || controller.getPlaybackState() == null || controller.getMetadata() == null) return;
        PlaybackState ps = controller.getPlaybackState();
        long dur = controller.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
        long pos = ps.getPosition();
        if (pos < 0 || dur <= 0) return;
        if (ps.getState() == PlaybackState.STATE_PLAYING) {
            pos += (long) ((android.os.SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime()) * ps.getPlaybackSpeed());
        }
        pos = Math.min(pos, dur);
        progressBar.setProgress((int) (pos * 1000 / dur));
        progressText.setText(clock(pos) + " / " + clock(dur) + "   ·   " + clock(dur - pos) + " left");
    }

    private static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + String.format(Locale.US, "%02d", s % 60);
    }

    // ---------- Articles panel ----------

    private void buildArticles() {
        box.removeAllViews();
        addPlayer();
        boolean busy = nyt.isSearching();
        SimpleDateFormat df = new SimpleDateFormat("EEE HH:mm", Locale.US);

        // Heard today: talk them over in the evening.
        List<Nyt.Played> today = nyt.today();
        if (!today.isEmpty()) {
            LinearLayout td = card("Heard today", "Tap 💬 to talk an article over with Claude", null);
            SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
            for (Nyt.Played p : today) {
                String st = nyt.status(p.url);
                td.addView(articleRow(p.title, hm.format(new Date(p.when)) + (st.isEmpty() ? "" : " · " + st), false,
                        discussButton(p.title, p.url), small("Read", false, v -> openLink(p.url))));
            }
            box.addView(td);
        }

        // Listen later: plays on to the next one by itself.
        List<Nyt.Article> saved = nyt.saved();
        int onPhone = 0;
        for (Nyt.Article a : saved) if (Offline.local(this, a.url) != null) onPhone++;
        LinearLayout later = card("Listen later", nyt.isRefreshing() ? "Refreshing titles and summaries…"
                : saved.isEmpty() ? null : saved.size() + (saved.size() == 1 ? " article" : " articles")
                + (onPhone > 0 ? " · " + onPhone + " on your phone" : "") + " · plays on to the next one",
                saved.isEmpty() ? null : small(nyt.isRefreshing() ? "Refreshing…" : "Refresh", false, busy ? null : v -> refreshSaved()));
        if (saved.isEmpty()) later.addView(note("Empty. In the NYT app, tap Share › NYT Player on an article, or use + Later below."));
        else if (onPhone < saved.size()) later.addView(note("Audio is saved on your phone over wifi, so tunnels don't interrupt."));
        for (Nyt.Article a : saved) {
            String st = nyt.status(a.url);
            if (Offline.local(this, a.url) != null) st = st.isEmpty() ? "On your phone" : st + " · on phone";
            later.addView(articleRow(a.title, st, false,
                    discussButton(a.title, a.url),
                    small("Remove", false, v -> { nyt.remove(a.url); refreshPanel(); }),
                    playButton(a, VistaMediaService.LIST_SAVED)));
        }
        box.addView(later);


        addSearch(busy);

        // Topics, favourites first. Tap a topic to open it.
        LinearLayout tc = card("Topics", "Most read, plus the newest " + Nyt.PER_TOPIC + " with audio per topic",
                small("Search all", false, busy ? null : v -> search(null, false)));

        // Most read: the first list under Topics.
        {
            List<Nyt.Article> top = nyt.top5();
            long t = nyt.top5Time();
            boolean open = "top".equals(openTopic);
            boolean searchingThis = nyt.isSearchingTop();
            tc.addView(divider());
            String sub = searchingThis ? "Searching, about two minutes…" : t == 0 ? "Not searched yet" : top.size() + " with audio · " + df.format(new Date(t));
            LinearLayout tr = articleRow((open ? "▾  " : "▸  ") + "Most read", sub, false,
                    small(searchingThis ? "Searching…" : "Search", false, busy ? null : v -> { openTopic = "top"; search(null, true); }));
            tr.setOnClickListener(v -> { openTopic = open ? null : "top"; refreshPanel(); });
            tr.setContentDescription((open ? "Close " : "Open ") + "Most read, " + sub);
            tc.addView(tr);
            topCardView = tr;
            if (open) {
                if (top.isEmpty() && !searchingThis) tc.addView(note("Tap Search to find the most read articles that can be read aloud."));
                for (Nyt.Article a : top) {
                    LinearLayout ar = articleRow(a.title, nyt.status(a.url), nyt.heard(a.url), discussButton(a.title, a.url), laterButton(a), playButton(a, VistaMediaService.LIST_TOP));
                    ar.setPadding(dp(18), dp(8), 0, dp(4));
                    tc.addView(ar);
                }
            }
        }
        for (String[] tp : Nyt.TOPICS) {
            final String key = tp[0];
            List<Nyt.Article> list = nyt.topic(key);
            long when = nyt.topicTime(key);
            boolean open = key.equals(openTopic);
            boolean searchingThis = key.equals(nyt.searchingTopic());
            tc.addView(divider());
            String sub = searchingThis ? "Searching…" : when == 0 ? "Not searched yet" : list.size() + " with audio · " + df.format(new Date(when));
            LinearLayout tr = articleRow((open ? "▾  " : "▸  ") + tp[1], sub, false,
                    small(searchingThis ? "Searching…" : "Search", false, busy ? null : v -> search(key, false)));
            tr.setOnClickListener(v -> { openTopic = open ? null : key; refreshPanel(); });
            tr.setContentDescription((open ? "Close " : "Open ") + tp[1] + ", " + sub);
            tc.addView(tr);
            if (open) {
                if (list.isEmpty() && !searchingThis) tc.addView(note("Nothing yet. Tap Search."));
                for (Nyt.Article a : list) {
                    LinearLayout ar = articleRow(a.title, nyt.status(a.url), nyt.heard(a.url), discussButton(a.title, a.url), laterButton(a), playButton(a, VistaMediaService.LIST_TOPIC + key));
                    ar.setPadding(dp(18), dp(8), 0, dp(4));
                    tc.addView(ar);
                }
            }
        }
        box.addView(tc);

        addAuthors(df, busy);

        // Played this week.
        List<Nyt.Played> hist = nyt.history();
        LinearLayout hc = card("Played this week", hist.isEmpty() ? "Nothing yet" : hist.size() + (hist.size() == 1 ? " article" : " articles"),
                hist.isEmpty() ? null : small(histOpen ? "Hide" : "Show", false, v -> { histOpen = !histOpen; refreshPanel(); }));
        if (histOpen) {
            for (Nyt.Played p : hist) {
                String st = nyt.status(p.url);
                hc.addView(articleRow(p.title, df.format(new Date(p.when)) + (st.isEmpty() ? "" : " · " + st), false,
                        discussButton(p.title, p.url),
                        small("Read", false, v -> openLink(p.url)),
                        playButton(new Nyt.Article(p.title, p.url, null), VistaMediaService.LIST_HIST)));
            }
        }
        box.addView(hc);

        addRecap();
    }

    /** Authors you follow: their newest pieces with audio, plus a chooser. */
    private void addAuthors(SimpleDateFormat df, boolean busy) {
        List<String> follow = nyt.followed();
        long when = nyt.authorsTime();
        String sub = nyt.isSearchingAuthors() ? "Searching…" : follow.isEmpty() ? "Pick columnists to get their new pieces"
                : follow.size() + (follow.size() == 1 ? " author" : " authors") + (when == 0 ? "" : " · " + df.format(new Date(when)));
        LinearLayout ac = card("Authors you follow", sub,
                follow.isEmpty() ? null : small(nyt.isSearchingAuthors() ? "Searching…" : "Search", false, busy ? null : v -> searchAuthors()));
        for (String n : follow) {
            List<Nyt.Article> list = nyt.authorList(n);
            boolean open = n.equals(openAuthor);
            ac.addView(divider());
            LinearLayout r = articleRow((open ? "▾  " : "▸  ") + n,
                    when == 0 ? "Not searched yet" : list.isEmpty() ? "No recent pieces with audio" : list.size() + " with audio", false);
            r.setOnClickListener(v -> { openAuthor = open ? null : n; refreshPanel(); });
            ac.addView(r);
            if (open) {
                for (Nyt.Article a : list) {
                    LinearLayout ar = articleRow(a.title, nyt.status(a.url), nyt.heard(a.url), discussButton(a.title, a.url), laterButton(a), playButton(a, VistaMediaService.LIST_AUTHOR + n));
                    ar.setPadding(dp(18), dp(8), 0, dp(4));
                    ac.addView(ar);
                }
            }
        }
        ac.addView(divider());
        LinearLayout cr = articleRow(chooseAuthors ? "▾  Choose authors" : "▸  Choose authors", "Follow or unfollow", false);
        cr.setOnClickListener(v -> { chooseAuthors = !chooseAuthors; refreshPanel(); });
        ac.addView(cr);
        if (chooseAuthors) {
            LinearLayout in = row();
            in.setPadding(0, dp(6), 0, dp(4));
            android.widget.EditText name = new android.widget.EditText(this);
            name.setHint("Name, e.g. Paul Krugman");
            name.setTextColor(Color.WHITE);
            name.setHintTextColor(MUTED);
            name.setSingleLine(true);
            name.setTextSize(14);
            in.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            in.addView(small("Follow", true, v -> {
                String t = name.getText().toString().trim();
                if (t.length() < 3) return;
                name.clearFocus();
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(name.getWindowToken(), 0);
                nyt.follow(t, true);
                nyt.log("Following " + t);
                refreshPanel();
            }));
            ac.addView(in);
            List<String> seen = nyt.seenAuthors();
            if (seen.isEmpty()) ac.addView(note("Authors from the feeds appear here after a search."));
            else ac.addView(note("Writing in the feeds lately, most active first:"));
            int shown = 0;
            for (String n : follow) if (!seen.contains(n)) seen.add(0, n);
            for (String n : seen) {
                if (shown++ >= 40) break;
                boolean on = nyt.follows(n);
                ac.addView(articleRow(n, null, false, small(on ? "Following" : "Follow", on, v -> {
                    nyt.follow(n, !on);
                    nyt.log((on ? "Unfollowed " : "Following ") + n);
                    refreshPanel();
                })));
            }
        }
        box.addView(ac);
    }

    /** Search by keyword in the recent articles of all sections. */
    private void addSearch(boolean busy) {
        boolean running = nyt.isSearchingKeyword();
        String q = nyt.searchQuery();
        List<Nyt.Article> res = nyt.searchResults();
        LinearLayout sc = card("Search", "Recent articles of all sections, with audio", null);
        LinearLayout in = row();
        in.setPadding(0, dp(6), 0, dp(4));
        android.widget.EditText field = new android.widget.EditText(this);
        field.setHint("e.g. AI, Netherlands, Krugman");
        field.setTextColor(Color.WHITE);
        field.setHintTextColor(MUTED);
        field.setSingleLine(true);
        field.setTextSize(15);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        if (q != null) field.setText(q);
        Runnable go = () -> {
            String text = field.getText().toString().trim();
            if (text.isEmpty() || nyt.isSearching()) return;
            field.clearFocus();
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(), 0);
            new Thread(() -> { nyt.searchKeyword(text, 8); main.post(this::refreshPanel); }).start();
            main.postDelayed(new Runnable() { // show results as they come in
                @Override public void run() {
                    refreshPanel();
                    if (nyt.isSearchingKeyword()) main.postDelayed(this, 3000);
                }
            }, 300);
        };
        field.setOnEditorActionListener((v, action, ev) -> { go.run(); return true; });
        in.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        in.addView(small(running ? "Searching…" : "Search", true, busy ? null : v -> go.run()));
        sc.addView(in);
        if (running) sc.addView(note(res.size() + " with audio so far · checking the matches one by one"));
        else if (q != null) sc.addView(note(res.isEmpty() ? "No recent article with audio found for \"" + q + "\". The search covers the last few days of each section."
                : res.size() + " with audio, of " + nyt.searchMatches() + " recent articles that match"));
        for (Nyt.Article a : res) {
            sc.addView(articleRow(a.title, nyt.status(a.url) + (a.author != null && !a.author.isEmpty() ? (nyt.status(a.url).isEmpty() ? "" : " · ") + a.author : ""),
                    nyt.heard(a.url), discussButton(a.title, a.url), laterButton(a), playButton(a, null)));
        }
        box.addView(sc);
    }

    private void refreshSaved() {
        if (nyt.isSearching()) return;
        new Thread(() -> { nyt.refreshSaved(); main.post(this::refreshPanel); }).start();
        main.postDelayed(this::refreshPanel, 250);
    }

    private void searchAuthors() {
        if (nyt.isSearching()) return;
        new Thread(() -> { nyt.searchAuthors(); main.post(this::refreshPanel); }).start();
        main.postDelayed(this::refreshPanel, 250);
    }

    /** Your week: listening time per topic and author (this also shapes Top 10 for you). */
    private void addRecap() {
        Nyt.Recap r = nyt.recap(0);
        Nyt.Recap last = nyt.recap(1);
        LinearLayout c = card("Your week", r.totalSec < 60 ? "Nothing listened yet this week"
                : duration(r.totalSec) + " · " + r.heard + (r.heard == 1 ? " article" : " articles") + " finished", null);
        if (!r.topics.isEmpty()) c.addView(note("Topics: " + join(r.topics, 4)));
        if (!r.authors.isEmpty()) c.addView(note("Authors: " + join(r.authors, 3)));
        if (last.totalSec >= 60) c.addView(note("Last week: " + duration(last.totalSec) + (last.topics.isEmpty() ? "" : ", most " + last.topics.get(0)[0])));
        c.addView(note("Top 10 for you puts the topics and authors you listen to most first, and those you mark Not for me last."));
        box.addView(c);
    }

    private static String duration(long sec) {
        long m = Math.round(sec / 60.0);
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    private static String join(List<String[]> l, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(max, l.size()); i++) {
            if (b.length() > 0) b.append(" · ");
            b.append(l.get(i)[0]).append(' ').append(l.get(i)[1]).append(" min");
        }
        return b.toString();
    }

    private void openLink(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { nyt.log("Could not open the link: " + e.getMessage()); }
    }

    /** Searches Most read (top), one topic (key), or all topics, in the background. One search at a time. */
    private void search(String key, boolean top) {
        if (nyt.isSearching()) return;
        if (key != null) openTopic = key;
        new Thread(() -> {
            if (top) nyt.searchPopular();
            else if (key == null) nyt.searchAllTopics();
            else nyt.searchTopic(key);
            main.post(this::refreshPanel);
        }).start();
        main.postDelayed(this::refreshPanel, 250); // show "Searching…"
        if (key == null && !top) main.postDelayed(new Runnable() { // follow "Search all" topic by topic
            @Override public void run() {
                refreshPanel();
                if (nyt.isSearching()) main.postDelayed(this, 3000);
            }
        }, 3000);
    }

    // ---------- Settings panel ----------

    private void buildSettings() {
        box.removeAllViews();
        TextView h = text("Settings", 24, Color.WHITE);
        h.setTypeface(SERIF_BOLD);
        h.setPadding(0, dp(8), 0, 0);
        box.addView(h);

        boolean loc = vista.hasLocationPermission(), bg = background();
        LinearLayout l = card("Location", "For the aerial photo of where you are", status(loc && bg, "!"));
        l.addView(note(loc && bg ? "Allowed all the time, so the photo follows you with the phone locked."
                : "Set location to \"Allow all the time\" so the photo keeps following you in the car."));
        if (!(loc && bg)) { LinearLayout r = row(); r.setPadding(0, dp(6), 0, 0); r.addView(chip("Allow", true, v -> askLocation())); l.addView(r); }
        box.addView(l);

        boolean ov = nyt.canDrawOverlays();
        LinearLayout o = card("Display over other apps", "Optional", status(ov, "off"));
        o.addView(note("Only used when an article has no audio: then NYT Player opens it in the NYT app, also from the car."));
        if (!ov) {
            o.addView(note("Android greys this switch out for apps not installed from the Play Store. To allow it:\n"
                    + "1. Tap \"App info\" below.\n"
                    + "2. Tap ⋮ (top right) › \"Allow restricted settings\" and confirm.\n"
                    + "3. Come back, tap \"Allow\" and switch it on for NYT Player."));
            LinearLayout r = row();
            r.setPadding(0, dp(6), 0, 0);
            r.addView(chip("App info", false, v -> startActivity(
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));
            r.addView(chip("Allow", true, v -> startActivity(
                    new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))));
            o.addView(r);
        }
        box.addView(o);

        LinearLayout d = card("Morning refresh", TopJob.statusLine(this), null);
        d.addView(note("Every day from " + TopJob.START_HOUR + ":00, on wifi or mobile data: Most read, all topics and your authors are searched again, one step at a time. A step that doesn't get through is tried again every 50 minutes until 6:30. Listen later audio is then saved on the phone over wifi, so everything is ready for the morning drive."));
        box.addView(d);

        LinearLayout sd = card("Sunday digest", "Sundays at 7:00", null);
        sd.addView(note("A notification with the most read articles you haven't heard yet. Tap it to pick what you want; nothing is added by itself."));
        box.addView(sd);

        SharedPreferences ap = getSharedPreferences("app", MODE_PRIVATE);
        boolean pv = ap.getBoolean("preview", true);
        LinearLayout pc = card("Preview before playing", pv ? "On" : "Off",
                small(pv ? "Turn off" : "Turn on", !pv, v -> { ap.edit().putBoolean("preview", !pv).apply(); refreshPanel(); }));
        pc.addView(note("When you pick an article from a list in the car, you first hear its headline and one-line summary. Press next ⏭ to skip it; otherwise it starts. Not for Listen later or articles you already started."));
        box.addView(pc);

        int hidden = nyt.hiddenCount();
        LinearLayout nf = card("Not for me", hidden == 0 ? "Nothing hidden yet" : hidden + (hidden == 1 ? " article" : " articles") + " hidden",
                hidden == 0 ? null : small("Forget all", false, v -> { nyt.resetTaste(); refreshPanel(); }));
        nf.addView(note("The Not for me button in the car player hides an article from Top 10 for you and goes to the next one. Topics and authors you skip often move down the list."));
        box.addView(nf);

        LinearLayout car = card("In the car", null, null);
        car.addView(note("Open NYT Player in Android Auto and pick a list. When the car connects, the last unfinished article carries on where you stopped, unless something else is already playing."));
        box.addView(car);

        LinearLayout u = card("Updates", "You have build " + BuildConfig.BUILD_NUMBER, null);
        LinearLayout r = row();
        r.setPadding(0, dp(6), 0, 0);
        r.addView(chip(updateLabel(), true, checking ? null : v -> onUpdateButton()));
        u.addView(r);
        box.addView(u);

        LinearLayout logCard = card("Diagnostics", "What the app did, newest first",
                small(logOpen ? "Hide" : "Show", false, v -> { logOpen = !logOpen; refreshPanel(); }));
        if (logOpen) {
            logView = text(nyt.logText(), 12, MUTED);
            logView.setTextIsSelectable(true);
            logView.setPadding(0, dp(8), 0, 0);
            logCard.addView(logView);
        } else {
            logView = null;
        }
        box.addView(logCard);
    }

    private TextView status(boolean ok, String otherwise) {
        return text(ok ? "✓" : otherwise, ok ? 18 : 14, ok ? OK : WARN);
    }

    // ---------- Location ----------

    private boolean background() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshInfo() {
        View row = (View) info.getParent();
        if (!vista.hasLocationPermission()) {
            info.setText("Allow location to see an aerial photo of where you are.");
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
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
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
        refreshPanel();
    }

    // ---------- Updates: checked on open (at most every 30 minutes), and from Settings ----------

    private String updateLabel() {
        if (checking) return "Checking…";
        if (updateUrl != null) return "Download build " + updateBuild;
        return updateLabel != null ? updateLabel : "Check for updates";
    }

    private static boolean checkedThisLaunch = false;
    private static int popupShownFor = 0;
    private boolean popupWanted = false;

    /** On every app start (and when coming back after 10 minutes): check, and show a pop-up for a newer build. */
    private void autoCheckUpdate() {
        SharedPreferences p = getSharedPreferences("app", MODE_PRIVATE);
        long last = p.getLong("updateCheck", 0);
        if (checkedThisLaunch && System.currentTimeMillis() - last < 10 * 60_000L) return;
        checkedThisLaunch = true;
        p.edit().putLong("updateCheck", System.currentTimeMillis()).apply();
        popupWanted = true;
        checkUpdate();
    }

    private void updatePopup() {
        if (isFinishing() || updateUrl == null || popupShownFor == updateBuild) return;
        popupShownFor = updateBuild;
        final String url = updateUrl;
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Update available")
                .setMessage("NYT Player build " + updateBuild + " is ready. You have build " + BuildConfig.BUILD_NUMBER + ".")
                .setPositiveButton("Download", (dlg, w) -> openLink(url))
                .setNegativeButton("Later", null)
                .show();
    }

    private void onUpdateButton() {
        if (updateUrl != null) { openLink(updateUrl); return; }
        checkUpdate();
    }

    private void checkUpdate() {
        if (checking) return;
        checking = true;
        refreshPanel();
        new Thread(() -> {
            String label, url = null;
            int best = 0;
            try {
                JSONArray a = new JSONArray(new String(Vista.download(RELEASES, 3_000_000), "UTF-8"));
                Pattern p = Pattern.compile("^refs/tags/vista-(\\d+)$");
                for (int i = 0; i < a.length(); i++) {
                    Matcher m = p.matcher(a.getJSONObject(i).optString("ref"));
                    if (m.find()) best = Math.max(best, Integer.parseInt(m.group(1)));
                }
                if (best > BuildConfig.BUILD_NUMBER) {
                    label = "Download build " + best;
                    url = "https://github.com/zonnestralen/trailmap/releases/download/vista-" + best + "/Vista.apk";
                } else {
                    label = "Up to date";
                }
            } catch (Exception e) {
                label = "No connection, try again";
            }
            final String fl = label, fu = url;
            final int fb = best;
            main.post(() -> {
                checking = false;
                updateLabel = fl;
                updateUrl = fu;
                updateBuild = fb;
                updateChip.setVisibility(fu != null ? View.VISIBLE : View.GONE);
                refreshPanel();
                if (popupWanted) { popupWanted = false; updatePopup(); }
            });
        }).start();
    }

    /** Full-screen view that paints the current photo the same way as the car screen. */
    private final class PhotoView extends View {
        private final Painter painter = new Painter();
        PhotoView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) { painter.draw(c, vista.shown(), vista.status(), null); }
    }
}
