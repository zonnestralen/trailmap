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
    private boolean logOpen = false;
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
        top.setPadding(dp(16), dp(36), dp(16), dp(10));
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(200, 0, 0, 0), Color.argb(0, 0, 0, 0)}));
        LinearLayout bar = row();
        TextView name = text("Vista", 22, Color.WHITE);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(name);
        TextView build = text("  build " + BuildConfig.BUILD_NUMBER, 12, MUTED);
        bar.addView(build, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(chip("Zoom", false, v -> vista.next()));
        updBtn = chip("Updates", false, v -> onUpdateButton());
        bar.addView(updBtn);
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
        np.topMargin = dp(130);
        root.addView(nytPanel, np);

        nytBtn = chip("NYT audio", true, v -> toggleNyt());
        nytBtn.setTextSize(16);
        nytBtn.setPadding(dp(22), dp(12), dp(22), dp(12));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, dp(18), dp(28));
        root.addView(nytBtn, fp);

        setContentView(root);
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
        t.setPadding(dp(14), dp(7), dp(14), dp(7));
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
    private LinearLayout articleRow(String title, View... buttons) {
        LinearLayout r = row();
        r.setPadding(0, dp(8), 0, dp(4));
        TextView t = text(title, 14, Color.WHITE);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        for (View b : buttons) r.addView(b);
        return r;
    }

    // ---------- lifecycle ----------

    @Override protected void onStart() {
        super.onStart();
        Nyt.get(this).addLogListener(logChanged);
        if (nytPanel.getVisibility() == View.VISIBLE) buildNyt();
        vista.addListener(this);
        vista.start();
        vista.permissionsChanged();
        refreshInfo();
    }

    @Override protected void onStop() {
        Nyt.get(this).removeLogListener(logChanged);
        vista.removeListener(this);
        vista.stop();
        super.onStop();
    }

    @Override public void onVistaChanged() { photo.invalidate(); }

    @Override public void onBackPressed() {
        if (nytPanel.getVisibility() == View.VISIBLE) toggleNyt(); else super.onBackPressed();
    }

    private void toggleNyt() {
        boolean open = nytPanel.getVisibility() == View.VISIBLE;
        if (!open) buildNyt();
        nytPanel.setVisibility(open ? View.GONE : View.VISIBLE);
        nytBtn.setText(open ? "NYT audio" : "Close");
    }

    // ---------- NYT panel ----------

    private void buildNyt() {
        Nyt nyt = Nyt.get(this);
        nytBox.removeAllViews();
        nytBox.addView(note("In the car, open Vista and pick a list. To add an article, use Share › Vista in the NYT app."));

        if (!nyt.canDrawOverlays()) {
            LinearLayout setup = card("Setup", null);
            setup.addView(note("Allow \"Display over other apps\" so Vista can open the NYT app from the car when an article has no audio."));
            LinearLayout r = row();
            r.addView(chip("Allow", true, v -> startActivity(
                    new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))));
            setup.addView(r);
            nytBox.addView(setup);
        }

        List<Nyt.Article> saved = nyt.saved();
        LinearLayout later = card("Listen later", text(saved.size() + "", 14, MUTED));
        if (saved.isEmpty()) later.addView(note("Nothing yet. Share an article to Vista."));
        for (Nyt.Article a : saved) {
            later.addView(articleRow(a.title,
                    chip("Open", false, v -> nyt.openInNytApp(a.url, a.title)),
                    chip("Remove", false, v -> { nyt.remove(a.url); buildNyt(); })));
        }
        nytBox.addView(later);

        LinearLayout topCard = card("Top 5 with audio", chip(nyt.isSearching() ? "Searching…" : "Search", true, v -> searchTop5()));
        long t = nyt.top5Time();
        topCard.addView(note(nyt.isSearching() ? "Checking the most read articles one by one, about a minute."
                : t == 0 ? "Not searched yet. Tap Search." : "Most read articles that can be read aloud · searched "
                + new SimpleDateFormat("EEE HH:mm", Locale.US).format(new Date(t))));
        for (Nyt.Article a : nyt.top5()) {
            boolean isSaved = nyt.isSaved(a.url);
            TextView add = chip(isSaved ? "Saved" : "+ Later", false, isSaved ? null : v -> { nyt.add(a.url, a.title); buildNyt(); });
            if (isSaved) add.setAlpha(0.5f);
            topCard.addView(articleRow(a.title, add, chip("Open", false, v -> nyt.openInNytApp(a.url, a.title))));
        }
        nytBox.addView(topCard);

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

    /** Only the Search button starts a search; it runs in the background and the list updates when done. */
    private void searchTop5() {
        Nyt nyt = Nyt.get(this);
        if (nyt.isSearching()) return;
        new Thread(() -> {
            nyt.searchPopular();
            main.post(() -> { if (nytPanel.getVisibility() == View.VISIBLE) buildNyt(); });
        }).start();
        main.postDelayed(this::buildNyt, 200); // show "Searching…"
    }

    // ---------- location and updates ----------

    private boolean background() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshInfo() {
        View row = (View) info.getParent();
        if (!vista.hasLocationPermission()) {
            info.setText("Vista needs your location.");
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
