package io.github.zonnestralen.podcast;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONArray;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.zonnestralen.look.Skin;

/** The phone screens: Continue / New / Podcasts, one podcast, one episode, adding, and the full player. */
public class MainActivity extends Activity {
    private static final String TAGS = "https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/";
    private static int offered; // the pop-up appears once per build

    private final Deque<String> stack = new ArrayDeque<>(); // "cont", "new", "shows", "show:ID", "ep:ID:LIST", "add"
    private FrameLayout root, content;
    private LinearLayout column, header, tabs;
    private TextView heading;
    private ImageButton back, refresh, settings, search;
    private TextView skipBar, undoBar;
    private Mini mini;
    private Sheet sheet;
    private ListenableFuture<MediaController> connecting;
    private MediaController player;
    private int barTop, barBottom;
    private boolean visible, loading;
    private String problem = "";

    // ---------- small view helpers

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    int col(int id) { return getColor(id); }
    private Skin skin; // the look all apps share (look/native)

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(col(color));
        t.setTypeface(Skin.font(this, bold ? 650 : 420, 100));
        return t;
    }

    ImageButton icon(int res, String label, int size, int pad, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(res);
        b.setContentDescription(label);
        b.setImageTintList(ColorStateList.valueOf(col(R.color.text)));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(0xFFFFFFFF, 100)));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        b.setOnClickListener(click);
        return b;
    }

    /** A round button at the top of the screen. */
    private ImageButton headIcon(int res, String label, View.OnClickListener click) {
        ImageButton b = icon(res, label, 44, 11, click);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(col(R.color.track), 22), null));
        LinearLayout.LayoutParams p = lp(dp(44), dp(44), 0);
        p.setMarginStart(dp(8));
        b.setLayoutParams(p);
        return b;
    }

    GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    ImageView cover(int r) {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackgroundColor(col(R.color.line));
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View w, Outline o) { o.setRoundRect(0, 0, w.getWidth(), w.getHeight(), dp(r)); }
        });
        return v;
    }

    /** a, moved toward b by the fraction f (fully opaque). */
    static int mix(int a, int b, float f) {
        int r = Math.round(((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = Math.round(((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = Math.round((a & 255) * (1 - f) + (b & 255) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** A cover as tall as it is wide. */
    ImageView squareCover(int r) {
        ImageView v = new ImageView(this) {
            @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
        };
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackgroundColor(col(R.color.line));
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View w, Outline o) { o.setRoundRect(0, 0, w.getWidth(), w.getHeight(), dp(r)); }
        });
        return v;
    }

    /** Three podcasts side by side in the Podcasts grid. */
    private static final class ShowRow { final List<Db.Show> shows = new ArrayList<>(); }

    /** A day heading in New. */
    private static final class Day {
        final String name;
        Day(String n) { name = n; }
    }

    /** New, with "Today", "Yesterday", "This week" and "Earlier" headings. */
    private static List<Object> withDays(List<Db.Ep> l) {
        List<Object> o = new ArrayList<>();
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
        long today = c.getTimeInMillis(), yesterday = today - 86400000L, week = today - 6 * 86400000L;
        String last = null;
        for (Db.Ep e : l) {
            String d = e.pub >= today ? "Today" : e.pub >= yesterday ? "Yesterday" : e.pub >= week ? "This week" : "Earlier";
            if (!d.equals(last)) { o.add(new Day(d)); last = d; }
            o.add(e);
        }
        return o;
    }

    TextView button(String s, boolean main, View.OnClickListener click) {
        TextView b = skin.button(s, col(main ? R.color.accent : R.color.track), col(main ? R.color.on_accent : R.color.text), click);
        b.setTextSize(15);
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    LinearLayout box(boolean vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!vertical) l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- life cycle

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        android.content.SharedPreferences p = Repo.prefs(base);
        if (p.contains("dark")) { // the "Dark mode" switch of before Appearance
            if (p.getBoolean("dark", false)) Skin.theme(base, Skin.DARK);
            p.edit().remove("dark").apply();
            if (Build.VERSION.SDK_INT >= 31) base.getSystemService(android.app.UiModeManager.class).setApplicationNightMode(android.app.UiModeManager.MODE_NIGHT_AUTO);
        }
        Skin.apply(this, base);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        skin = new Skin(this, 0xFF0F3D3E, 0xFF174748, 0xFF0F4F50, 0xFFFFB84D);
        skin.bars();
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this);
        root.setBackgroundColor(col(R.color.bg));
        column = box(true);
        root.addView(column, MATCH, MATCH);

        header = box(false);
        header.setPadding(dp(8), dp(6), dp(12), 0);
        back = icon(R.drawable.ic_back, "Back", 48, 12, v -> onBackPressed());
        heading = text("", 24, R.color.text, true);
        heading.setTypeface(skin.title());
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setPadding(dp(8), 0, dp(8), 0);
        refresh = headIcon(R.drawable.ic_refresh, "Check for new episodes", v -> refresh(true));
        settings = headIcon(R.drawable.ic_settings, "Settings", v -> go("settings"));
        search = headIcon(R.drawable.ic_search, "Search", v -> go("find"));
        header.addView(back);
        header.addView(heading, lp(0, WRAP, 1));
        header.addView(search);
        header.addView(refresh);
        header.addView(settings);
        column.addView(header, MATCH, dp(64));

        content = new FrameLayout(this);
        column.addView(content, lp(MATCH, 0, 1));
        mini = new Mini();
        column.addView(mini.view, MATCH, WRAP);
        // the tabs, at the bottom where a thumb reaches them
        tabs = box(false);
        tabs.setBackgroundColor(col(R.color.card));
        tabs.setPadding(dp(4), dp(5), dp(4), dp(3));
        View rule = new View(this);
        rule.setBackgroundColor(col(R.color.line));
        column.addView(rule, MATCH, dp(1));
        column.addView(tabs, MATCH, WRAP);
        sheet = new Sheet();
        root.addView(sheet.view, MATCH, MATCH);
        skipBar = text("", 15, R.color.bg, true);
        skipBar.setGravity(Gravity.CENTER_VERTICAL);
        skipBar.setPadding(dp(18), 0, dp(18), 0);
        skipBar.setMinHeight(dp(48));
        skipBar.setBackground(round(col(R.color.text), 14));
        skipBar.setVisibility(View.GONE);
        skipBar.setOnClickListener(v -> undoSkip());
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sp.bottomMargin = dp(150);
        root.addView(skipBar, sp);
        undoBar = text("", 15, R.color.bg, true);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setSingleLine();
        undoBar.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        undoBar.setPadding(dp(18), 0, dp(18), 0);
        undoBar.setMinHeight(dp(48));
        undoBar.setBackground(round(col(R.color.text), 14));
        undoBar.setVisibility(View.GONE);
        undoBar.setOnClickListener(v -> { Runnable a = undoAction; undoHide.run(); if (a != null) a.run(); });
        FrameLayout.LayoutParams up2 = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        up2.bottomMargin = dp(210);
        up2.leftMargin = up2.rightMargin = dp(16);
        root.addView(undoBar, up2);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, in) -> { insets(in); return in; });

        if (b != null && b.getStringArray("stack") != null) for (String s : b.getStringArray("stack")) stack.addLast(s);
        if (stack.isEmpty()) stack.push("new");
        show();
        handle(getIntent(), b != null);
        Jobs.schedule(this);
    }

    @SuppressWarnings("deprecation")
    private void insets(WindowInsets in) {
        int left, right, bottom;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            barTop = i.top; barBottom = i.bottom; left = i.left; right = i.right;
            bottom = Math.max(i.bottom, in.getInsets(WindowInsets.Type.ime()).bottom);
        } else {
            barTop = in.getSystemWindowInsetTop(); bottom = barBottom = in.getSystemWindowInsetBottom();
            left = in.getSystemWindowInsetLeft(); right = in.getSystemWindowInsetRight();
        }
        column.setPadding(left, barTop, right, bottom);
        sheet.view.setPadding(left, barTop, right, barBottom);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putStringArray("stack", stack.toArray(new String[0]));
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handle(i, false);
    }

    private void handle(Intent i, boolean again) {
        if (again || i == null) return;
        if (i.getBooleanExtra("player", false)) sheet.open(false);
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            if (Repo.urlIn(t) != null) subscribe(t);
            else toast("No podcast link in what you shared");
        }
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        Repo.listeners.add(reload);
        connecting = new MediaController.Builder(this, new SessionToken(this, new ComponentName(this, PlayService.class))).buildAsync();
        ListenableFuture<MediaController> mine = connecting;
        mine.addListener(() -> {
            if (mine != connecting || mine.isCancelled()) return;
            try {
                player = mine.get();
                player.addListener(events);
            } catch (Exception e) {
                toast("The player could not start");
            }
            playerChanged();
        }, Repo.main::post);
        reload();
        refresh(false);
        Repo.main.post(tick);
        checkUpdate(false);
    }

    @Override protected void onStop() {
        visible = false;
        Repo.listeners.remove(reload);
        Repo.main.removeCallbacks(tick);
        if (player != null) player.removeListener(events);
        player = null;
        MediaController.releaseFuture(connecting);
        connecting = null;
        super.onStop();
    }

    @Override public void onBackPressed() {
        if (sheet.open) { sheet.close(); return; }
        if (stack.size() > 1) { stack.pop(); show(); return; }
        super.onBackPressed();
    }

    private void refresh(boolean asked) {
        if (loading || !asked && !Repo.stale(this) && Repo.prefs(this).getBoolean("default:" + (Repo.DEFAULTS.length - 1), false)) return;
        loading = true;
        refresh.animate().rotationBy(360 * 20).setDuration(20000).start();
        if (asked) toast("Checking for new episodes");
        Repo.net.execute(() -> {
            String p = "";
            try {
                Repo.firstRun(this);
                int failed = Repo.refresh(this);
                if (failed > 0) p = failed == 1 ? "Could not reach 1 podcast" : "Could not reach " + failed + " podcasts";
            } catch (Exception e) {
                p = "Could not load podcasts. Check your connection.";
            }
            String msg = p;
            Repo.main.post(() -> {
                loading = false;
                problem = msg;
                refresh.animate().cancel();
                refresh.setRotation(0);
                if (visible && asked && !msg.isEmpty()) toast(msg);
                reload();
            });
        });
    }

    // ---------- navigation

    private void go(String page) {
        if (page.equals(stack.peek())) return;
        stack.push(page);
        show();
    }

    private boolean home() { return stack.size() == 1; }

    private void tab(String t) {
        stack.clear();
        stack.push(t);
        show();
    }

    private Rows rows; // the list on screen, if any
    private int version;

    private final Runnable reload = this::reload;

    private void show() {
        String p = stack.peek();
        back.setVisibility(home() ? View.GONE : View.VISIBLE);
        refresh.setVisibility(home() ? View.VISIBLE : View.GONE);
        settings.setVisibility(home() ? View.VISIBLE : View.GONE);
        search.setVisibility(home() ? View.VISIBLE : View.GONE);
        heading.setText(home() ? "ChrisCast" : p.equals("add") ? "Add podcast" : p.equals("settings") ? "Settings"
                : p.equals("find") ? "Search" : p.startsWith("find:") ? "In this episode" : "");
        tabs.removeAllViews();
        String at = stack.peekLast(); // the tab this page was opened from
        tab("New", R.drawable.ic_list_new, "new", at);
        tab("Play queue", R.drawable.ic_list_next, "next", at);
        tab("Continue", R.drawable.ic_list_continue, "cont", at);
        tab("Podcasts", R.drawable.ic_list_shows, "shows", at);
        tab("Listened", R.drawable.ic_list_done, "done", at);
        content.removeAllViews();
        rows = null;
        InputMethodManager im = getSystemService(InputMethodManager.class);
        im.hideSoftInputFromWindow(root.getWindowToken(), 0);
        if (p.equals("add")) { addPage(); return; }
        if (p.equals("settings")) { settingsPage(); return; }
        if (p.startsWith("find")) { findPage(); return; }
        if (!p.startsWith("ep:")) {
            rows = new Rows(p);
            content.addView(rows.view, MATCH, MATCH);
        }
        reload();
    }

    private void tab(String name, int icon, String id, String now) {
        boolean on = id.equals(now);
        int c = col(on ? R.color.accent : R.color.dim);
        LinearLayout cell = box(true);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, dp(4), 0, dp(4));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(c));
        LinearLayout.LayoutParams ip = lp(dp(56), dp(30), 0);
        i.setPadding(dp(16), dp(3), dp(16), dp(3));
        i.setBackground(round(on ? skin.soft : 0, 15));
        cell.addView(i, ip);
        TextView t = text(name, 12, on ? R.color.accent : R.color.dim, true);
        t.setSingleLine();
        t.setPadding(0, dp(3), 0, 0);
        cell.addView(t, lp(WRAP, WRAP, 0));
        View.OnClickListener go = v -> tab(id);
        cell.setOnClickListener(go);
        t.setOnClickListener(go);
        cell.setSelected(on);
        cell.setContentDescription(name);
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 12)));
        tabs.addView(cell, lp(0, WRAP, 1));
    }

    private boolean swiping, reloadLater;
    private String settingsShown = "";

    private String settingsSig() {
        android.content.SharedPreferences p = Repo.prefs(this);
        return p.getInt("latest", 0) + "/" + p.getLong("latest_at", 0) + "/" + Ads.haveModel(this);
    }

    private void swiping(boolean on) {
        swiping = on;
        if (!on && reloadLater) { reloadLater = false; reload(); }
    }

    /** Reads the current page's data again and shows it. */
    private void reload() {
        String p = stack.peek();
        if (p == null || p.equals("add")) return;
        if (p.equals("settings")) {
            // the switches show their own state; built again only for news about updates, and never while the key is being typed
            if (!settingsSig().equals(settingsShown) && !(getCurrentFocus() instanceof EditText)) settingsPage();
            return;
        }
        if (p.startsWith("find")) { // only news from the index (more episodes searchable) redraws the results
            if (!Search.status.equals(findStatus)) runFind();
            return;
        }
        if (swiping) { reloadLater = true; return; } // rows must not change under the finger
        int mine = ++version;
        Db db = Db.get(this);
        Repo.io.execute(() -> {
            if (p.startsWith("ep:")) {
                String[] x = p.split(":", 3);
                Db.Ep e = db.ep(Long.parseLong(x[1]));
                AdInfo ai = e == null ? null : adInfo(db, e);
                Repo.main.post(() -> {
                    if (mine != version) return;
                    if (e == null) { if (stack.size() > 1) stack.pop(); else tab("new"); show(); return; }
                    String sig = pageSig(e, ai);
                    if (sig.equals(shownSig) && content.getChildCount() > 0) epButtons(e, x[2]); // only the play state or download progress moved
                    else { shownSig = sig; episodePage(e, x[2], ai); }
                });
            } else if (p.equals("shows")) {
                List<Db.Show> sh = db.shows();
                java.util.Map<Long, Integer> counts = db.newCounts();
                List<Object> l = new ArrayList<>();
                for (int i = 0; i < sh.size(); i += 3) {
                    ShowRow r = new ShowRow();
                    r.shows.addAll(sh.subList(i, Math.min(sh.size(), i + 3)));
                    l.add(r);
                }
                List<Suggest.Item> sg = Suggest.get(this);
                if (!sh.isEmpty()) {
                    l.add("Suggested");
                    l.addAll(sg.subList(0, Math.min(15, sg.size())));
                }
                Repo.main.post(() -> { if (swiping) reloadLater = true; else if (mine == version && rows != null) { rows.counts = counts; rows.set(l, null); } });
            } else {
                Db.Show s = p.startsWith("show:") ? db.show(Long.parseLong(p.substring(5))) : null;
                List<Db.Ep> eps = db.list(p, Feed.MAX_ITEMS);
                List<Object> l = p.equals("new") ? withDays(eps) : new ArrayList<>(eps);
                List<Db.Ep> started = p.equals("new") ? db.list("cont", 1) : new ArrayList<>();
                Repo.main.post(() -> {
                    if (swiping) { reloadLater = true; return; }
                    if (mine != version || rows == null) return;
                    if (p.equals("new")) rows.hero(started.isEmpty() ? null : started.get(0));
                    rows.set(l, s);
                });
            }
        });
    }

    // ---------- lists

    private final class Rows extends BaseAdapter {
        final String page;
        final FrameLayout view = new FrameLayout(MainActivity.this);
        final ListView list = new ListView(MainActivity.this);
        final TextView empty = text("", 16, R.color.dim, false);
        final LinearLayout top = box(false);
        List<Object> data = new ArrayList<>();
        java.util.Map<Long, Integer> counts = new java.util.HashMap<>();

        Rows(String page) {
            this.page = page;
            list.setDivider(null);
            list.setSelector(android.R.color.transparent);
            list.setClipToPadding(false);
            list.setPadding(dp(12), 0, dp(12), dp(12));
            list.addHeaderView(top, null, false);
            list.setAdapter(this);
            view.addView(list, MATCH, MATCH);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(40), 0, dp(40), dp(60));
            view.addView(empty, MATCH, MATCH);
        }

        /** "Continue listening": the last episode you started, at the top of New. */
        void hero(Db.Ep e) {
            top.removeAllViews();
            if (e == null) return;
            boolean on = player != null && PlayService.epOf(player.getCurrentMediaItem()) == e.id && player.getPlayWhenReady();
            LinearLayout h = box(true);
            h.setPadding(dp(16), dp(14), dp(16), dp(16));
            h.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(col(R.color.fill), 24), null));
            LinearLayout line = box(false);
            LinearLayout t = box(true);
            TextView a = text("Continue listening", 14, R.color.text, true), n = text(e.title, 21, R.color.text, true);
            n.setMaxLines(3);
            n.setEllipsize(TextUtils.TruncateAt.END);
            n.setLineSpacing(0, 1.05f);
            n.setPadding(0, dp(6), 0, dp(6));
            long left = Math.max(0, e.dur - e.pos);
            TextView m = text(e.dur > 0 ? Math.max(1, Math.round(left / 60000.0)) + (left < 90000 ? " minute left" : " minutes left") : e.showTitle, 14, R.color.text, true);
            for (TextView x : new TextView[]{a, n, m}) { x.setTextColor(0xFFFFFFFF); t.addView(x); }
            t.setPadding(0, 0, dp(12), 0);
            line.addView(t, lp(0, WRAP, 1));
            ImageView c = cover(14);
            Art.into(c, e.art, false);
            line.addView(c, dp(72), dp(72));
            h.addView(line, MATCH, WRAP);
            if (e.dur > 0) {
                ProgressBar b = bar(0x40FFFFFF, 0xFFFFB84D, 3);
                b.setProgress((int) (e.pos * 1000 / e.dur));
                LinearLayout.LayoutParams bp = lp(MATCH, dp(6), 0);
                bp.topMargin = dp(12);
                h.addView(b, bp);
            }
            TextView go = skin.button(on ? "Pause" : "Play", 0xFFFFB84D, 0xFF14181C, v -> play(e, "cont"));
            LinearLayout.LayoutParams gp = lp(MATCH, WRAP, 0);
            gp.topMargin = dp(14);
            h.addView(go, gp);
            h.setOnClickListener(v -> go("ep:" + e.id + ":cont"));
            LinearLayout.LayoutParams hp = lp(0, WRAP, 1);
            hp.topMargin = dp(4);
            hp.bottomMargin = dp(4);
            top.addView(h, hp);
        }

        void set(List<Object> l, Db.Show s) {
            data = l;
            empty.setVisibility(l.isEmpty() ? View.VISIBLE : View.GONE);
            empty.setText(loading ? "Loading…" : !problem.isEmpty() ? problem
                    : page.equals("cont") ? "Episodes you have started appear here"
                    : page.equals("next") ? "Swipe an episode in New to the right, or tap “Add to Play queue” on its page"
                    : page.equals("done") ? "Episodes you have finished appear here"
                    : page.equals("new") ? "You're all caught up" : "");
            if (page.equals("shows") && top.getChildCount() == 0) {
                top.setPadding(dp(8), dp(4), dp(4), dp(4));
                ImageView plus = new ImageView(MainActivity.this);
                plus.setImageResource(R.drawable.ic_add);
                plus.setImageTintList(ColorStateList.valueOf(col(R.color.on_accent)));
                plus.setPadding(dp(16), dp(16), dp(16), dp(16));
                plus.setBackground(round(col(R.color.accent), 14));
                top.addView(plus, lp(dp(60), dp(60), 0));
                TextView t = text("Add podcast", 16, R.color.accent, true);
                t.setPadding(dp(14), 0, 0, 0);
                top.addView(t, lp(0, WRAP, 1));
                top.setContentDescription("Add podcast");
                top.setMinimumHeight(dp(80));
                top.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 20)));
                top.setOnClickListener(v -> go("add"));
            }
            if (s != null && top.getChildCount() == 0) {
                top.setPadding(dp(8), dp(4), dp(8), dp(16));
                ImageView c = cover(12);
                Art.into(c, s.image, true);
                top.addView(c, lp(dp(104), dp(104), 0));
                LinearLayout t = box(true);
                t.setPadding(dp(16), 0, 0, 0);
                TextView n = text(s.title, 21, R.color.text, true);
                n.setMaxLines(2);
                t.addView(n);
                TextView a = text(s.author, 14, R.color.dim, false);
                a.setMaxLines(1);
                a.setEllipsize(TextUtils.TruncateAt.END);
                t.addView(a);
                TextView u = text("Unsubscribe", 14, R.color.accent, true);
                u.setPadding(0, dp(12), dp(16), dp(12));
                u.setOnClickListener(v -> unsubscribe(s));
                t.addView(u);
                top.addView(t, lp(0, WRAP, 1));
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int i) { return data.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public int getViewTypeCount() { return 4; }
        @Override public int getItemViewType(int i) {
            Object o = data.get(i);
            return o instanceof String ? 1 : o instanceof Day ? 2 : o instanceof ShowRow ? 3 : 0;
        }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Object o = data.get(i);
            if (o instanceof Day) {
                TextView t = old != null ? (TextView) old : text("", 17, R.color.text, true);
                t.setPadding(dp(4), dp(i == 0 ? 8 : 18), dp(4), dp(8));
                t.setText(((Day) o).name);
                return t;
            }
            if (o instanceof ShowRow) {
                Grid g = old != null ? (Grid) old.getTag() : new Grid();
                g.fill((ShowRow) o, counts);
                return g.view;
            }
            if (o instanceof String) {
                LinearLayout h = old != null ? (LinearLayout) old : box(true);
                if (old == null) {
                    h.setPadding(dp(4), dp(24), dp(4), dp(12));
                    TextView t = text((String) o, 17, R.color.text, true);
                    h.addView(t);
                    TextView d = text("Tap + to follow, swipe away what you don't want"
                            + (Claude.key(MainActivity.this).isEmpty() ? ". For picks based on what you listen to, send your list to the Claude app, or add a Claude API key in Settings." : "."), 13, R.color.dim, false);
                    d.setPadding(0, dp(4), 0, 0);
                    h.addView(d);
                    // the list of podcasts to the Claude app, for suggestions on the Claude plan (no API credits)
                    TextView ask = button("Send my podcast list to Claude", false, v -> askClaude());
                    LinearLayout.LayoutParams ap = lp(MATCH, WRAP, 0);
                    ap.topMargin = dp(12);
                    h.addView(ask, ap);
                }
                return h;
            }
            Row r = old == null ? new Row() : (Row) old.getTag();
            card(r.view, i == 0 || getItemViewType(i - 1) != 0, i == data.size() - 1 || getItemViewType(i + 1) != 0);
            if (o instanceof Suggest.Item) {
                Suggest.Item it = (Suggest.Item) o;
                r.fill(it.title, (it.claude ? "✦ " : "") + it.reason + (it.author.isEmpty() ? "" : " · " + it.author), it.image, "Follow " + it.title, 0, false);
                if (!it.about.isEmpty()) {
                    r.about.setText(it.about);
                    r.about.setVisibility(View.VISIBLE);
                    r.view.setGravity(Gravity.TOP);
                }
                r.play.setImageResource(R.drawable.ic_add);
                r.play.setOnClickListener(v -> subscribe(it.url));
                r.view.setOnClickListener(v -> new AlertDialog.Builder(MainActivity.this).setTitle(it.title)
                        .setMessage((it.author.isEmpty() ? "" : it.author + "\n\n") + it.reason + (it.about.isEmpty() ? "" : "\n\n" + it.about))
                        .setPositiveButton("Follow", (d, w) -> subscribe(it.url))
                        .setNegativeButton("Not for me", (d, w) -> dismissed(it))
                        .setNeutralButton("Cancel", null).show());
                r.view.onSwipe = dir -> dismissed(it);
                r.view.labels("Not for me", "Not for me", false);
            } else if (o instanceof Db.Show) {
                Db.Show s = (Db.Show) o;
                r.fill(s.title, s.author, s.image, null, 0, false);
                r.view.setOnClickListener(v -> go("show:" + s.id));
                r.view.onSwipe = dir -> unsubscribe(s);
                r.view.labels("Unsubscribe", "Unsubscribe", false);
            } else {
                Db.Ep e = (Db.Ep) o;
                boolean on = player != null && PlayService.epOf(player.getCurrentMediaItem()) == e.id && player.getPlayWhenReady();
                String sub = (page.startsWith("show:") ? "" : e.showTitle + " · ") + Text.when(e.pub) + Text.length(e) + status(e);
                sub = Text.unbroken(sub, !page.startsWith("show:"));
                r.fill(e.title, sub, e.art, on ? "Pause" : "Play", e.dur > 0 && e.pos > 0 ? (int) (e.pos * 1000 / e.dur) : 0, e.played);
                r.download(e);
                r.play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
                r.play.setOnClickListener(v -> play(e, page));
                r.view.setOnClickListener(v -> go("ep:" + e.id + ":" + page));
                // in New: left removes, right adds to the Play queue; elsewhere both remove
                r.view.onSwipe = page.startsWith("show:") ? null : dir -> { if (dir > 0 && page.equals("new")) queued(e); else swipedAway(e); };
                if (page.equals("new")) r.view.labels("Remove", "Add to Play queue", true); else r.view.labels("Remove", "Remove", false);
            }
            return r.view;
        }
    }

    /** Rows that follow each other look like one card: only its first and last row have round corners. */
    private void card(Swipe v, boolean first, boolean last) {
        float a = first ? dp(20) : 0, z = last ? dp(20) : 0;
        v.corners = new float[]{a, a, a, a, z, z, z, z};
        GradientDrawable g = round(col(R.color.card), 0), mask = round(0xFFFFFFFF, 0);
        g.setCornerRadii(v.corners);
        mask.setCornerRadii(v.corners);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), g, mask));
        v.line = !last;
    }

    /** A list row that can be swiped sideways. While it moves, a coloured label behind it says what letting go will do. */
    private final class Swipe extends LinearLayout {
        /** Called with -1 for a swipe to the left, 1 for one to the right. */
        java.util.function.IntConsumer onSwipe;
        /** What a swipe to the left and to the right does, shown behind the row. */
        String leftLabel = "Remove", rightLabel = "Remove";
        float[] corners; // of the card this row is part of
        boolean line; // a thin line below it, when another row follows
        boolean rightAdds; // the right swipe adds (accent colour) instead of removing (red)
        private float x0, y0, shift;
        private boolean sliding;
        private final android.graphics.Paint fill = new android.graphics.Paint(), ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Swipe() {
            super(MainActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            ink.setTextSize(dp(15));
            ink.setTypeface(Skin.font(MainActivity.this, 650, 100));
        }

        void labels(String left, String right, boolean adds) { leftLabel = left; rightLabel = right; rightAdds = adds; }

        private void shift(float dx) {
            shift = dx;
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).setTranslationX(dx);
            invalidate();
        }

        @Override protected void dispatchDraw(android.graphics.Canvas c) {
            if (line) {
                fill.setColor(col(R.color.line));
                c.drawRect(dp(14), getHeight() - Math.max(1, dp(0.5f)), getWidth() - dp(14), getHeight(), fill);
            }
            if (shift != 0) {
                if (corners != null) {
                    android.graphics.Path card = new android.graphics.Path();
                    card.addRoundRect(0, 0, getWidth(), getHeight(), corners, android.graphics.Path.Direction.CW);
                    c.clipPath(card);
                }
                boolean right = shift > 0;
                fill.setColor(right && rightAdds ? col(R.color.accent) : 0xFFB3261E);
                ink.setColor(right && rightAdds ? col(R.color.on_accent) : 0xFFFFFFFF);
                float w = getWidth(), h = getHeight();
                if (right) c.drawRect(0, 0, shift, h, fill); else c.drawRect(w + shift, 0, w, h, fill);
                String t = right ? rightLabel : leftLabel;
                float tw = ink.measureText(t), y = h / 2f - (ink.descent() + ink.ascent()) / 2f;
                c.save();
                if (right) { c.clipRect(0, 0, shift, h); c.drawText(t, dp(20), y, ink); }
                else { c.clipRect(w + shift, 0, w, h); c.drawText(t, w - dp(20) - tw, y, ink); }
                c.restore();
            }
            super.dispatchDraw(c);
        }

        private void settle(float to, Runnable then) {
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(shift, to).setDuration(160);
            a.addUpdateListener(v -> shift((float) v.getAnimatedValue()));
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator x) { if (then != null) then.run(); }
            });
            a.start();
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (onSwipe == null) return false;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { x0 = e.getRawX(); y0 = e.getRawY(); sliding = false; return false; }
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(e.getRawX() - x0) > dp(16) && Math.abs(e.getRawX() - x0) > 2 * Math.abs(e.getRawY() - y0)) {
                sliding = true;
                setPressed(false);
                swiping(true);
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!sliding) {
                if (onSwipe != null && e.getActionMasked() == MotionEvent.ACTION_DOWN) { x0 = e.getRawX(); y0 = e.getRawY(); }
                if (onSwipe != null && e.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(e.getRawX() - x0) > dp(16)
                        && Math.abs(e.getRawX() - x0) > 2 * Math.abs(e.getRawY() - y0)) {
                    sliding = true;
                    setPressed(false);
                    swiping(true);
                    getParent().requestDisallowInterceptTouchEvent(true);
                } else return super.onTouchEvent(e);
            }
            float dx = e.getRawX() - x0;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    shift(dx);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    sliding = false;
                    if (Math.abs(dx) > getWidth() / 3f && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        java.util.function.IntConsumer r = onSwipe;
                        int dir = dx < 0 ? -1 : 1;
                        settle(dir * getWidth(), () -> { shift(0); r.accept(dir); swiping(false); });
                    } else {
                        settle(0, () -> swiping(false));
                    }
                    break;
                default:
            }
            return true;
        }
    }

    /** Swiped away from New, Play queue, Continue or Listened: hidden there for good (with Undo), and its download goes. */
    private void swipedAway(Db.Ep e) {
        Db db = Db.get(this);
        Repo.io.execute(() -> {
            db.hide(e.id, true);
            Repo.changed();
            Repo.main.post(() -> undo("Removed “" + e.title + "”", () -> Repo.io.execute(() -> {
                db.unhide(e.id);
                Repo.changed();
            })));
        });
    }

    /** Opens the Claude app (or the share sheet) with the podcast list and a question for suggestions. */
    private void askClaude() {
        Repo.io.execute(() -> {
            String q = Suggest.askText(this);
            Repo.main.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, q);
                try {
                    startActivity(new Intent(i).setPackage("com.anthropic.claude"));
                } catch (android.content.ActivityNotFoundException e) {
                    startActivity(Intent.createChooser(i, "Send podcast list to"));
                }
            });
        });
    }

    private void dismissed(Suggest.Item it) {
        Repo.io.execute(() -> Suggest.dismiss(this, it));
        undo("Won't suggest “" + it.title + "” again", () -> Repo.io.execute(() -> Suggest.undismiss(this, it)));
    }

    private void queued(Db.Ep e) {
        Db db = Db.get(this);
        Repo.io.execute(() -> {
            boolean was = db.inUpNext(e.id);
            db.upNext(e.id, true);
            Repo.changed();
            Repo.main.post(() -> undo("Added to Play queue", was ? null : () -> Repo.io.execute(() -> { db.upNext(e.id, false); Repo.changed(); })));
        });
    }

    private Runnable undoAction;
    private final Runnable undoHide = () -> { undoAction = null; if (undoBar != null) undoBar.setVisibility(View.GONE); };

    private void undo(String what, Runnable action) {
        undoAction = action;
        undoBar.setText(action == null ? what : what + "  ·  Undo");
        undoBar.setVisibility(View.VISIBLE);
        Repo.main.removeCallbacks(undoHide);
        Repo.main.postDelayed(undoHide, 6000);
    }

    /** One line of the Podcasts grid: three covers with their names and a badge for new episodes. */
    private final class Grid {
        final LinearLayout view = box(false);
        final FrameLayout[] cells = new FrameLayout[3];
        final ImageView[] art = new ImageView[3];
        final TextView[] name = new TextView[3], badge = new TextView[3];
        final LinearLayout[] boxes = new LinearLayout[3];

        Grid() {
            view.setTag(this);
            view.setPadding(0, dp(6), 0, dp(6));
            for (int k = 0; k < 3; k++) {
                LinearLayout b = box(true);
                b.setPadding(dp(6), dp(4), dp(6), dp(4));
                FrameLayout f = new FrameLayout(MainActivity.this);
                art[k] = squareCover(16);
                f.addView(art[k], MATCH, WRAP);
                badge[k] = text("", 12, R.color.on_accent, true);
                badge[k].setGravity(Gravity.CENTER);
                badge[k].setMinWidth(dp(24));
                badge[k].setPadding(dp(6), dp(2), dp(6), dp(2));
                badge[k].setBackground(round(col(R.color.accent), 12));
                FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
                bp.topMargin = bp.rightMargin = dp(5);
                f.addView(badge[k], bp);
                b.addView(f, MATCH, WRAP);
                name[k] = text("", 13, R.color.text, false);
                name[k].setMaxLines(2);
                name[k].setEllipsize(TextUtils.TruncateAt.END);
                name[k].setPadding(dp(2), dp(6), dp(2), 0);
                b.addView(name[k]);
                b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 14)));
                boxes[k] = b;
                cells[k] = f;
                view.addView(b, lp(0, WRAP, 1));
            }
        }

        void fill(ShowRow r, java.util.Map<Long, Integer> counts) {
            for (int k = 0; k < 3; k++) {
                LinearLayout b = boxes[k];
                if (k >= r.shows.size()) { b.setVisibility(View.INVISIBLE); b.setOnClickListener(null); b.setOnLongClickListener(null); continue; }
                Db.Show s = r.shows.get(k);
                b.setVisibility(View.VISIBLE);
                Art.into(art[k], s.image, true);
                name[k].setText(s.title);
                Integer n = counts.get(s.id);
                badge[k].setVisibility(n == null || n == 0 ? View.GONE : View.VISIBLE);
                badge[k].setText(n == null ? "" : String.valueOf(n));
                b.setOnClickListener(v -> go("show:" + s.id));
                b.setOnLongClickListener(v -> { unsubscribe(s); return true; });
            }
        }
    }

    private final class Row {
        final Swipe view = new Swipe();
        final ImageView art = cover(14);
        final TextView title = text("", 16, R.color.text, true), sub = text("", 13, R.color.dim, false);
        final TextView about = text("", 14, R.color.text, false); // a suggested podcast's description
        final ImageButton play = icon(R.drawable.ic_play, "Play", 48, 11, null);
        final ImageView state = new ImageView(MainActivity.this); // downloaded, downloading or not
        final ProgressBar bar = thin();

        Row() {
            view.setTag(this);
            view.setPadding(dp(14), dp(12), dp(6), dp(12));
            view.addView(art, lp(dp(60), dp(60), 0));
            LinearLayout t = box(true);
            t.setPadding(dp(14), 0, dp(6), 0);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            sub.setMaxLines(2); // podcast, date, length and download status, in full
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, dp(3), 0, 0);
            t.addView(title);
            t.addView(sub);
            about.setMaxLines(8);
            about.setEllipsize(TextUtils.TruncateAt.END);
            about.setLineSpacing(0, 1.15f);
            about.setPadding(0, dp(6), 0, dp(2));
            about.setVisibility(View.GONE);
            t.addView(about);
            LinearLayout.LayoutParams p = lp(MATCH, dp(3), 0);
            p.topMargin = dp(7);
            t.addView(bar, p);
            view.addView(t, lp(0, WRAP, 1));
            state.setVisibility(View.GONE);
            view.addView(state, lp(dp(18), dp(18), 0));
            play.setImageTintList(ColorStateList.valueOf(col(R.color.accent)));
            view.addView(play);
        }

        void download(Db.Ep e) {
            state.setVisibility(e.played ? View.GONE : View.VISIBLE);
            state.setImageResource(e.dl == 2 ? R.drawable.ic_dl_done : e.dl == 1 ? R.drawable.ic_dl_busy : R.drawable.ic_dl_none);
            state.setImageTintList(ColorStateList.valueOf(col(e.dl == 0 ? R.color.dim : R.color.accent)));
            state.setAlpha(e.dl == 0 ? 0.6f : 1f);
            state.setContentDescription(e.dl == 2 ? "Downloaded" : e.dl == 1 ? "Downloading" : "Not downloaded");
        }

        void fill(String a, String b, String url, String action, int permille, boolean faded) {
            about.setVisibility(View.GONE);
            state.setVisibility(View.GONE);
            view.setGravity(Gravity.CENTER_VERTICAL);
            title.setText(a);
            sub.setText(b);
            Art.into(art, url, false);
            bar.setVisibility(permille > 0 ? View.VISIBLE : View.GONE);
            bar.setProgress(permille);
            play.setVisibility(action == null ? View.GONE : View.VISIBLE);
            play.setContentDescription(action);
            view.setAlpha(faded ? 0.6f : 1);
        }
    }

    ProgressBar thin() { return bar(col(R.color.line), col(R.color.accent), 2); }

    ProgressBar bar(int back, int front, int r) {
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        GradientDrawable bg = round(back, r), fg = round(front, r);
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                bg, new android.graphics.drawable.ClipDrawable(fg, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)});
        l.setId(0, android.R.id.background);
        l.setId(1, android.R.id.progress);
        p.setProgressDrawable(l);
        return p;
    }

    private static String status(Db.Ep e) {
        if (e.dl != 1) return ""; // the icon shows it
        Integer n = Jobs.progress.get(e.id);
        return n == null ? " · Waiting to download" : " · Downloading " + n + "%";
    }

    // ---------- one episode

    private String shownSig = ""; // what the episode page on screen shows, to rebuild it only when that changes
    private TextView epPlay, epDl;

    /** Everything the episode page shows, except the play state and download progress (those change in place). */
    private String pageSig(Db.Ep e, AdInfo a) {
        StringBuilder b = new StringBuilder().append(e.id).append('|').append(e.dl).append('|').append(e.played).append('|').append(e.title)
                .append('|').append(e.desc == null ? 0 : e.desc.hashCode()).append('|').append(e.art).append('|').append(Claude.key(this).isEmpty())
                .append('|').append(summarizing.contains(e.id));
        if (a != null) {
            b.append('|').append(a.upNext).append('|').append(a.two).append(a.speech).append('|').append(a.chapters).append('|').append(a.summary == null ? 0 : a.summary.hashCode())
                    .append('|').append(a.heard).append('|').append(a.transcript);
            for (long[] m : a.marks) b.append(',').append(m[0]);
            for (Db.Scan sc : new Db.Scan[]{a.twoScan, a.speechScan}) if (sc != null) b.append('|').append(sc.state).append(sc.note);
            for (List<long[]> ads : java.util.Arrays.asList(a.twoAds, a.speechAds)) for (long[] x : ads) b.append(';').append(x[0]).append('-').append(x[1]);
        }
        return b.toString();
    }

    /** Play and download buttons, updated without rebuilding the page. */
    private void epButtons(Db.Ep e, String list) {
        if (epPlay == null || epDl == null) return;
        boolean on = player != null && PlayService.epOf(player.getCurrentMediaItem()) == e.id && player.getPlayWhenReady();
        epPlay.setText(on ? "Pause" : e.pos > 0 ? "Continue" : "Play");
        Integer pc = Jobs.progress.get(e.id);
        epDl.setText(e.dl == 2 ? "Delete download" : e.dl == 1 ? (pc == null ? "Waiting · Cancel" : pc + "% · Cancel") : "Download");
    }

    private void episodePage(Db.Ep e, String list, AdInfo ai) {
        int y = content.getChildCount() > 0 ? content.getChildAt(0).getScrollY() : 0;
        content.removeAllViews();
        ScrollView s = new ScrollView(this);
        LinearLayout l = box(true);
        l.setPadding(dp(20), dp(4), dp(20), dp(24));
        s.addView(l);
        LinearLayout t = box(false);
        ImageView c = cover(12);
        Art.into(c, e.art, true);
        t.addView(c, lp(dp(104), dp(104), 0));
        LinearLayout n = box(true);
        n.setPadding(dp(16), 0, 0, 0);
        TextView show = text(e.showTitle, 15, R.color.accent, true);
        show.setPadding(0, dp(8), 0, dp(8));
        show.setOnClickListener(v -> go("show:" + e.show));
        n.addView(show);
        n.addView(text(Text.when(e.pub) + Text.length(e), 14, R.color.dim, false));
        t.addView(n, lp(0, WRAP, 1));
        l.addView(t);
        TextView h = text(e.title, 22, R.color.text, true);
        h.setPadding(0, dp(16), 0, dp(16));
        l.addView(h);
        boolean on = player != null && PlayService.epOf(player.getCurrentMediaItem()) == e.id && player.getPlayWhenReady();
        LinearLayout b = box(false);
        epPlay = button(on ? "Pause" : e.pos > 0 ? "Continue" : "Play", true, v -> play(e, list));
        b.addView(epPlay, lp(0, WRAP, 1));
        Integer pc = Jobs.progress.get(e.id);
        TextView d = button(e.dl == 2 ? "Delete download" : e.dl == 1 ? (pc == null ? "Waiting · Cancel" : pc + "% · Cancel") : "Download", false, v -> {
            Db db = Db.get(this);
            Repo.io.execute(() -> {
                if (e.dl == 0 && e.hidden) db.hide(e.id, false); // else the next clean-up takes it away again
                db.dl(e.id, e.dl == 0 ? 1 : 0);
                if (e.dl == 0) Jobs.download(this);
                Repo.changed();
            });
        });
        epDl = d;
        LinearLayout.LayoutParams dlp = lp(0, WRAP, 1);
        dlp.leftMargin = dp(10);
        b.addView(d, dlp);
        l.addView(b);
        // second row: played and Play queue, as lighter buttons
        LinearLayout b2 = box(false);
        b2.setPadding(0, dp(10), 0, dp(6));
        boolean in = ai != null && ai.upNext;
        TextView m = button(e.played ? "Mark as unplayed" : "Mark as played", false,
                v -> { PlayService.marked = e.played ? 0 : e.id; Repo.io.execute(() -> { Db.get(this).played(e.id, !e.played); Repo.changed(); }); });
        b2.addView(m, lp(0, WRAP, 1));
        TextView q = button(in ? "In Play queue ✓" : "Add to Play queue", false,
                v -> Repo.io.execute(() -> { if (e.hidden) Db.get(this).hide(e.id, false); Db.get(this).upNext(e.id, !in); Repo.changed(); }));
        q.setContentDescription(in ? "Remove from Play queue" : "Add to Play queue");
        LinearLayout.LayoutParams qp = lp(0, WRAP, 1);
        qp.leftMargin = dp(10);
        b2.addView(q, qp);
        l.addView(b2);
        if (ai != null && ai.transcript > 0) {
            TextView f = button("Read and search the transcript", false, v -> go("find:" + e.id + ":" + list));
            f.setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(R.drawable.ic_search, R.color.accent), null, null, null);
            f.setCompoundDrawablePadding(dp(8));
            LinearLayout.LayoutParams fp = lp(MATCH, WRAP, 0);
            fp.bottomMargin = dp(6);
            l.addView(f, fp);
            TextView fn = text(ai.transcript == Db.PODCAST ? "Transcript from the podcast. Tap a line to play from there."
                    : "Transcribed on this phone, so names can be off. Tap a line to play from there.", 13, R.color.dim, false);
            fn.setPadding(0, 0, 0, dp(4));
            l.addView(fn);
        }
        summaryBlock(l, e, ai);
        if (ai != null && !ai.marks.isEmpty()) {
            section(l, "Bookmarks");
            for (long[] m2 : ai.marks) {
                TextView bm = text("▶  " + Text.clock(m2[1]), 15, R.color.accent, true);
                bm.setPadding(0, dp(8), 0, dp(8));
                bm.setOnClickListener(v -> playAt(e, list, m2[1]));
                bm.setOnLongClickListener(v -> {
                    Repo.io.execute(() -> { Db.get(this).unbookmark(m2[0]); Repo.changed(); });
                    toast("Bookmark removed");
                    return true;
                });
                l.addView(bm);
            }
        }
        if (ai != null && ai.chapters != null && !ai.chapters.isEmpty()) {
            LinearLayout ch = box(true);
            l.addView(ch);
            org.json.JSONArray known = chapterCache.get(ai.chapters);
            if (known != null) chapters(ch, known, e, list); // fetched before: no waiting, no jump
            else Repo.net.execute(() -> {
                try {
                    String js = new String(Net.get(ai.chapters, 2 << 20), StandardCharsets.UTF_8);
                    org.json.JSONArray a = new org.json.JSONObject(js).getJSONArray("chapters");
                    chapterCache.put(ai.chapters, a);
                    Repo.io.execute(() -> Search.chapters(Db.get(this), e.id, js));
                    Repo.main.post(() -> chapters(ch, a, e, list));
                } catch (Exception ignored) {
                    // no chapters after all
                }
            });
        }
        if (e.desc != null && !e.desc.isEmpty()) section(l, "Show notes");
        TextView x = text(e.desc, 15, R.color.text, false);
        x.setLineSpacing(0, 1.25f);
        x.setText(notes(e, list));
        x.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        l.addView(x);
        if (e.desc != null && e.desc.length() > 600) { // long notes fold up
            x.setMaxLines(10);
            x.setEllipsize(TextUtils.TruncateAt.END);
            TextView more = text("More", 15, R.color.accent, true);
            more.setPadding(0, dp(8), dp(24), dp(8));
            more.setOnClickListener(v -> {
                boolean open = x.getMaxLines() > 10;
                x.setMaxLines(open ? 10 : Integer.MAX_VALUE);
                more.setText(open ? "More" : "Less");
            });
            l.addView(more);
        }
        // the ad-skipping test, below the notes
        LinearLayout ads = box(true);
        ads.setPadding(0, dp(20), 0, 0);
        adBlock(ads, e, ai);
        if (ads.getChildCount() > 0) l.addView(ads);
        content.addView(s, MATCH, MATCH);
        s.post(() -> s.scrollTo(0, y));
    }

    private void chapters(LinearLayout ch, org.json.JSONArray a, Db.Ep e, String list) {
        if (a.length() == 0) return;
        section(ch, "Chapters");
        for (int i = 0; i < a.length(); i++) {
            org.json.JSONObject o = a.optJSONObject(i);
            if (o == null || !o.optBoolean("toc", true)) continue;
            long at = Math.round(o.optDouble("startTime", 0) * 1000);
            TextView t = text(Text.clock(at) + "   " + o.optString("title"), 15, R.color.text, false);
            t.setPadding(0, dp(8), 0, dp(8));
            t.setOnClickListener(v -> playAt(e, list, at));
            ch.addView(t);
        }
    }

    private static final java.util.Map<String, org.json.JSONArray> chapterCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static final Pattern TIME = Pattern.compile("\\b(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})\\b");
    private static final Pattern WEB = Pattern.compile("(?i)\\b(?:https?://|www\\.)[^\\s<>\"]+[^\\s<>\".,;:!?)]");

    /** Show notes with tappable web links, and times ("12:34") that play from there. */
    private CharSequence notes(Db.Ep e, String list) {
        android.text.SpannableString s = new android.text.SpannableString(e.desc == null ? "" : e.desc);
        Matcher m = WEB.matcher(s);
        while (m.find()) {
            String u = m.group().toLowerCase(java.util.Locale.ROOT).startsWith("www.") ? "https://" + m.group() : m.group();
            s.setSpan(new android.text.style.URLSpan(u), m.start(), m.end(), 0);
        }
        m = TIME.matcher(s);
        while (m.find()) {
            if (s.getSpans(m.start(), m.end(), android.text.style.URLSpan.class).length > 0) continue;
            long ms = ((m.group(1) == null ? 0 : Long.parseLong(m.group(1)) * 3600) + Long.parseLong(m.group(2)) * 60 + Long.parseLong(m.group(3))) * 1000;
            if (e.dur > 0 && ms > e.dur) continue;
            s.setSpan(new android.text.style.ClickableSpan() {
                @Override public void onClick(View v) { playAt(e, list, ms); }
            }, m.start(), m.end(), 0);
        }
        return s;
    }

    /** Plays an episode from a chosen time. */
    private void playAt(Db.Ep e, String list, long ms) {
        if (player == null) return;
        if (PlayService.epOf(player.getCurrentMediaItem()) == e.id) {
            player.seekTo(ms);
            if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
        } else {
            player.setMediaItem(new MediaItem.Builder().setMediaId(PlayService.id(e.id, list))
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle(e.title).setArtist(e.showTitle).setArtworkUri(ArtProvider.ep(e)).build()).build(), ms);
            player.prepare();
        }
        player.play();
    }

    // ---------- search inside episodes

    private EditText findBox;
    private LinearLayout findOut;
    private String findStatus = "";
    private static boolean indexKicked;
    private static final java.util.Map<String, String> findQueries = new java.util.HashMap<>();
    private final Runnable findNow = this::runFind;

    android.graphics.drawable.Drawable tinted(int res, int color) {
        android.graphics.drawable.Drawable d = getDrawable(res).mutate();
        d.setTint(col(color));
        d.setBounds(0, 0, dp(20), dp(20));
        return d;
    }

    /** "find": all episodes; "find:EP:LIST": one episode, its whole transcript until something is typed. */
    private void findPage() {
        String p = stack.peek();
        boolean one = p.startsWith("find:");
        LinearLayout page = box(true);
        LinearLayout field = box(false);
        field.setPadding(dp(14), 0, dp(4), 0);
        GradientDrawable fb = round(col(R.color.track), 14);
        field.setBackground(fb);
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.drawable.ic_search);
        ic.setImageTintList(ColorStateList.valueOf(col(R.color.dim)));
        field.addView(ic, lp(dp(22), dp(22), 0));
        findBox = new EditText(this);
        findBox.setHint(one ? "Search in this episode" : "Words said, titles, notes");
        findBox.setSingleLine(true);
        findBox.setTextSize(16);
        findBox.setTextColor(col(R.color.text));
        findBox.setHintTextColor(col(R.color.dim));
        findBox.setBackground(null);
        findBox.setPadding(dp(10), 0, dp(4), 0);
        findBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findBox.setContentDescription("Search");
        field.addView(findBox, lp(0, dp(52), 1));
        ImageButton clear = icon(R.drawable.ic_close, "Clear", 44, 12, v -> findBox.setText(""));
        clear.setImageTintList(ColorStateList.valueOf(col(R.color.dim)));
        field.addView(clear);
        LinearLayout.LayoutParams fp = lp(MATCH, WRAP, 0);
        fp.leftMargin = fp.rightMargin = dp(16);
        fp.topMargin = dp(4);
        fp.bottomMargin = dp(6);
        page.addView(field, fp);
        ScrollView sv = new ScrollView(this);
        findOut = box(true);
        findOut.setPadding(dp(20), dp(4), dp(20), dp(24));
        sv.addView(findOut);
        page.addView(sv, lp(MATCH, 0, 1));
        content.addView(page, MATCH, MATCH);
        String had = findQueries.get(p);
        if (had != null) { findBox.setText(had); findBox.setSelection(had.length()); }
        clear.setVisibility(had == null || had.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        findBox.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int d) { }
            @Override public void onTextChanged(CharSequence a, int b, int c, int d) { }
            @Override public void afterTextChanged(android.text.Editable a) {
                clear.setVisibility(a.length() == 0 ? View.INVISIBLE : View.VISIBLE);
                Repo.main.removeCallbacks(findNow);
                Repo.main.postDelayed(findNow, 250);
            }
        });
        findBox.setOnEditorActionListener((v, a, ev) -> {
            remember(findBox.getText().toString());
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(findBox.getWindowToken(), 0);
            runFind();
            return true;
        });
        if (!indexKicked) { // the first search in a while: fetch what isn't in the index yet
            indexKicked = true;
            android.content.Context app = getApplicationContext();
            Repo.net.execute(() -> Search.work(app, () -> false));
        }
        runFind();
        if (!one) findBox.post(() -> {
            findBox.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(findBox, 0);
        });
    }

    private void remember(String q) {
        q = q.trim();
        if (q.isEmpty()) return;
        List<String> l = new ArrayList<>();
        l.add(q);
        for (String r : Repo.prefs(this).getString("recent_find", "").split("\n"))
            if (!r.isEmpty() && !r.equalsIgnoreCase(q) && l.size() < 6) l.add(r);
        Repo.prefs(this).edit().putString("recent_find", TextUtils.join("\n", l)).apply();
    }

    private void runFind() {
        String p = stack.peek();
        if (p == null || !p.startsWith("find") || findBox == null) return;
        String q = findBox.getText().toString().trim();
        findQueries.put(p, q);
        String[] x = p.split(":", 3);
        long only = x.length == 3 ? Long.parseLong(x[1]) : 0;
        String list = x.length == 3 ? x[2] : "";
        String status = Search.status;
        int mine = ++version;
        Db db = Db.get(this);
        Repo.io.execute(() -> {
            Db.Ep one = only > 0 ? db.ep(only) : null;
            List<Db.Hit> hits = q.isEmpty() ? (only > 0 ? db.transcript(only) : new ArrayList<>()) : db.find(q, only, only > 0 ? 400 : 200);
            List<Db.Ep> eps = only == 0 && !q.isEmpty() ? db.findEps(q, 40) : new ArrayList<>();
            java.util.Map<Long, Db.Ep> of = new java.util.HashMap<>();
            if (one != null) of.put(one.id, one);
            for (Db.Hit h : hits) if (!of.containsKey(h.ep)) { Db.Ep e = db.ep(h.ep); if (e != null && !e.hidden) of.put(h.ep, e); }
            int[] cov = db.coverage();
            int tr = only > 0 ? db.transcriptOf(only) : 0;
            Repo.main.post(() -> {
                if (mine != version || !p.equals(stack.peek()) || findOut == null) return;
                findStatus = status;
                findResults(q, only, list, one, hits, eps, of, cov, tr);
            });
        });
    }

    private void findResults(String q, long only, String list, Db.Ep one, List<Db.Hit> hits, List<Db.Ep> eps,
                             java.util.Map<Long, Db.Ep> of, int[] cov, int tr) {
        findOut.removeAllViews();
        if (only > 0) {
            if (one == null) return;
            findOut.addView(epHead(one, tr == Db.PODCAST ? "Transcript from the podcast" : tr == Db.PHONE ? "Transcribed on this phone" : "No transcript yet"));
            if (hits.isEmpty()) {
                findOut.addView(note(!q.isEmpty() ? "“" + q + "” isn't in this episode's transcript or chapters."
                        : "This episode has no transcript yet. Podcasts that publish one get it fetched automatically; for the others, switch on "
                        + "“Transcribe downloaded episodes” in Settings and download the episode."));
                return;
            }
            if (!q.isEmpty()) findOut.addView(count(hits.size() == 1 ? "1 moment" : hits.size() + " moments"));
            long now = player != null && PlayService.epOf(player.getCurrentMediaItem()) == only ? player.getCurrentPosition() : -1;
            View here = null;
            for (int i = 0; i < hits.size(); i++) {
                Db.Hit h = hits.get(i);
                boolean playing = q.isEmpty() && now >= 0 && h.at >= 0 && h.at <= now && (i + 1 == hits.size() || hits.get(i + 1).at > now);
                View m = moment(h, one, list, playing);
                if (playing) here = m;
                findOut.addView(m);
            }
            View go = here;
            if (go != null) findOut.post(() -> ((ScrollView) findOut.getParent()).smoothScrollTo(0, Math.max(0, go.getTop() - dp(120))));
            return;
        }
        if (q.isEmpty()) {
            findOut.addView(note("Find the episode where something was said, and play it from that moment. Search looks in titles, show notes, chapters and transcripts."));
            String recent = Repo.prefs(this).getString("recent_find", "");
            if (!recent.isEmpty()) {
                section(findOut, "Recent");
                LinearLayout chips = box(false);
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                hs.addView(chips);
                for (String r : recent.split("\n")) {
                    TextView c = button(r, false, v -> { findBox.setText(r); findBox.setSelection(r.length()); });
                    LinearLayout.LayoutParams cp = lp(WRAP, WRAP, 0);
                    cp.rightMargin = dp(8);
                    chips.addView(c, cp);
                }
                findOut.addView(hs);
            }
            section(findOut, "Searchable");
            findOut.addView(coverage(cov));
            return;
        }
        java.util.Map<Long, List<Db.Hit>> by = new java.util.LinkedHashMap<>();
        for (Db.Hit h : hits) if (of.containsKey(h.ep)) by.computeIfAbsent(h.ep, k -> new ArrayList<>()).add(h);
        if (!by.isEmpty()) {
            section(findOut, "Said in episodes");
            int shown = 0;
            for (java.util.Map.Entry<Long, List<Db.Hit>> en : by.entrySet()) {
                if (shown++ >= 25) break;
                Db.Ep e = of.get(en.getKey());
                String elist = "show:" + e.show;
                List<Db.Hit> l = en.getValue();
                l.sort((a, b) -> Long.compare(a.at, b.at));
                findOut.addView(epHead(e, e.showTitle + " · " + Text.when(e.pub)));
                for (int i = 0; i < Math.min(3, l.size()); i++) findOut.addView(moment(l.get(i), e, elist, false));
                if (l.size() > 3) {
                    TextView more = text((l.size() - 3) + " more in this episode  ›", 14, R.color.accent, true);
                    more.setPadding(dp(76), dp(6), 0, dp(10));
                    more.setOnClickListener(v -> { remember(q); findQueries.put("find:" + e.id + ":" + elist, q); go("find:" + e.id + ":" + elist); });
                    findOut.addView(more);
                }
            }
        }
        java.util.List<Db.Ep> rest = new ArrayList<>();
        for (Db.Ep e : eps) if (!by.containsKey(e.id)) rest.add(e);
        if (!rest.isEmpty()) {
            section(findOut, "In titles and show notes");
            for (Db.Ep e : rest) {
                View h = epHead(e, e.showTitle + " · " + Text.when(e.pub) + Text.length(e));
                findOut.addView(h);
            }
        }
        if (by.isEmpty() && rest.isEmpty()) findOut.addView(note("Nothing found for “" + q + "”."));
        section(findOut, "Searchable");
        findOut.addView(coverage(cov));
    }

    private TextView note(String s) {
        TextView t = text(s, 15, R.color.dim, false);
        t.setLineSpacing(0, 1.2f);
        t.setPadding(0, dp(12), 0, dp(4));
        return t;
    }

    private TextView count(String s) {
        TextView t = text(s, 13, R.color.dim, true);
        t.setPadding(0, dp(12), 0, dp(4));
        return t;
    }

    /** How much can be searched inside, and how to get more. */
    private View coverage(int[] cov) {
        LinearLayout l = box(true);
        String s = (cov[0] == 0 ? "No transcripts yet" : cov[0] == 1 ? "1 episode with a transcript" : cov[0] + " episodes with a transcript")
                + (cov[1] > 0 ? ", " + cov[1] + " more with chapters only" : "") + "."
                + (!Search.status.isEmpty() ? " " + Search.status : cov[2] > 0 ? " " + cov[2] + " transcripts still to fetch." : "");
        l.addView(note(s));
        if (!Search.transcribe(this)) {
            l.addView(note("Few podcasts publish transcripts. Switch on “Transcribe downloaded episodes” and the phone writes down what is said in "
                    + "downloaded English episodes while it charges. Free, and nothing leaves the phone."));
            TextView b = button("Open Settings", false, v -> go("settings"));
            LinearLayout.LayoutParams bp = lp(WRAP, WRAP, 0);
            bp.topMargin = dp(8);
            l.addView(b, bp);
        }
        return l;
    }

    /** An episode in the results: cover, title, a line under it; tap for its page. */
    private View epHead(Db.Ep e, String sub) {
        LinearLayout r = box(false);
        r.setPadding(0, dp(14), 0, dp(6));
        ImageView c = cover(8);
        Art.into(c, e.art, false);
        r.addView(c, lp(dp(56), dp(56), 0));
        LinearLayout t = box(true);
        t.setPadding(dp(14), 0, 0, 0);
        TextView n = text(e.title, 16, R.color.text, true);
        n.setMaxLines(2);
        n.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(n);
        TextView d = text(sub, 13, R.color.dim, false);
        d.setSingleLine();
        d.setEllipsize(TextUtils.TruncateAt.END);
        d.setPadding(0, dp(2), 0, 0);
        t.addView(d);
        r.addView(t, lp(0, WRAP, 1));
        r.setOnClickListener(v -> { remember(findBox.getText().toString()); go("ep:" + e.id + ":show:" + e.show); });
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 10)));
        r.setContentDescription(e.title);
        return r;
    }

    /** One moment: its time and the words around the match; tap to play from just before it. */
    private View moment(Db.Hit h, Db.Ep e, String list, boolean playing) {
        LinearLayout r = box(false);
        r.setGravity(Gravity.TOP);
        r.setPadding(dp(6), dp(8), dp(6), dp(8));
        TextView t = text(h.at >= 0 ? "▶ " + Text.clock(h.at) : "", 14, R.color.accent, true);
        t.setSingleLine();
        r.addView(t, lp(dp(70), WRAP, 0));
        TextView w = text("", 15, R.color.text, false);
        w.setLineSpacing(0, 1.2f);
        w.setText(marked(h.snip, h.src));
        r.addView(w, lp(0, WRAP, 1));
        if (playing) r.setBackground(round((col(R.color.accent) & 0x00FFFFFF) | 0x1F000000, 10));
        if (h.at >= 0) {
            android.graphics.drawable.Drawable bg = playing ? round((col(R.color.accent) & 0x00FFFFFF) | 0x1F000000, 10) : null;
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), bg, round(0xFFFFFFFF, 10)));
            r.setOnClickListener(v -> {
                remember(findBox.getText().toString());
                playAt(e, list, Math.max(0, h.at - 1500));
                toast("Playing from " + Text.clock(h.at));
            });
            r.setContentDescription("Play from " + Text.clock(h.at) + ": " + w.getText());
        }
        return r;
    }

    /** A snippet with its matches in bold on a light accent; chapter titles say so. */
    private CharSequence marked(String snip, int src) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        if (src == Db.CHAPTER) {
            b.append("Chapter  ");
            b.setSpan(new android.text.style.ForegroundColorSpan(col(R.color.dim)), 0, b.length(), 0);
        }
        int from = -1;
        String s = snip == null ? "" : snip;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == 1) from = b.length();
            else if (ch == 2 && from >= 0) {
                b.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), from, b.length(), 0);
                b.setSpan(new android.text.style.BackgroundColorSpan((col(R.color.accent) & 0x00FFFFFF) | 0x2E000000), from, b.length(), 0);
                from = -1;
            } else b.append(ch);
        }
        return b;
    }

    // ---------- summary by Claude

    private static final java.util.Set<Long> summarizing = new HashSet<>();

    private void summaryBlock(LinearLayout l, Db.Ep e, AdInfo ai) {
        if (Claude.key(this).isEmpty() || ai == null) return;
        section(l, "Summary");
        String have = ai.summary;
        if (have != null) {
            TextView t = text(have, 15, R.color.text, false);
            t.setLineSpacing(0, 1.25f);
            t.setTextIsSelectable(true);
            l.addView(t);
            if (!have.endsWith("transcript (ads taken out).") && ai.heard) {
                TextView again = text("Summarize again from the transcript", 15, R.color.accent, true);
                again.setPadding(0, dp(12), 0, dp(4));
                again.setOnClickListener(v -> { if (!summarizing.contains(e.id)) summarize(e); });
                l.addView(again);
            }
            return;
        }
        boolean busy = summarizing.contains(e.id);
        TextView b = button(busy ? "Summarizing…" : "Summarize with Claude", false, v -> { if (!summarizing.contains(e.id)) summarize(e); });
        l.addView(b, lp(MATCH, WRAP, 0));
        TextView n = text(ai.heard ? "From the transcript the phone made, without the ads."
                : "From the show notes. With “Listen for sponsor phrases” on, downloaded episodes get summaries of what is actually said.", 13, R.color.dim, false);
        n.setPadding(0, dp(6), 0, 0);
        l.addView(n);
    }

    private void summarize(Db.Ep e) {
        summarizing.add(e.id);
        Repo.changed();
        Repo.net.execute(() -> {
            String err = null;
            try {
                Claude.summarize(this, Db.get(this), e);
            } catch (Exception x) {
                err = x.getMessage();
            }
            String m = err;
            Repo.main.post(() -> {
                summarizing.remove(e.id);
                if (m != null) toast(m);
                Repo.changed();
            });
        });
    }

    // ---------- ads in one episode

    private static final class AdInfo {
        boolean two, speech, upNext;
        List<long[]> marks;
        String chapters, summary;
        boolean heard;
        int transcript; // 0 none, else where it comes from (Db.PHONE or Db.PODCAST)
        Db.Scan twoScan, speechScan;
        List<long[]> twoAds, speechAds;
    }

    private AdInfo adInfo(Db db, Db.Ep e) {
        AdInfo a = new AdInfo();
        a.upNext = db.inUpNext(e.id);
        a.marks = db.bookmarks(e.id);
        a.chapters = db.chapters(e.id);
        a.summary = Claude.saved(this, e.id);
        a.heard = Claude.heard(db, e.id);
        a.transcript = db.transcriptOf(e.id);
        a.two = Ads.two(this);
        a.speech = Ads.speech(this);
        a.twoScan = db.scan(e.id, Ads.TWO);
        a.speechScan = db.scan(e.id, Ads.SPEECH);
        a.twoAds = db.ads(e.id, true, false);
        a.speechAds = db.ads(e.id, false, true);
        return a;
    }

    private void adBlock(LinearLayout l, Db.Ep e, AdInfo a) {
        if (a == null || !a.two && !a.speech) return;
        LinearLayout card = box(true);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable g = round(col(R.color.card), 20);
        card.setBackground(g);
        card.addView(text("Ad skipping (test)", 15, R.color.text, true));
        if (e.dl != 2) {
            TextView t = text("Ads are looked for in downloaded episodes. Download this one first.", 14, R.color.dim, false);
            t.setPadding(0, dp(6), 0, 0);
            card.addView(t);
        } else {
            if (a.two) method(card, "Comparing downloads", a.twoScan, a.twoAds);
            if (a.speech) method(card, "Listening for sponsors", a.speechScan, a.speechAds);
            // "Check now" while nothing is running: also when a check waits for wifi or the charger
            boolean busy = a.two && a.twoScan.state == Db.BUSY || a.speech && a.speechScan.state == Db.BUSY;
            if (!busy) {
                TextView b = button("Check now", false, v -> {
                    Db db = Db.get(this);
                    boolean two = a.two, speech = a.speech;
                    Repo.io.execute(() -> {
                        if (two) db.scan(e.id, Ads.TWO, Db.WAIT, "Waiting for wifi", 0);
                        if (speech) db.scan(e.id, Ads.SPEECH, Db.WAIT, "Waiting for wifi", 0);
                        Repo.prefs(this).edit().putBoolean("now:" + e.id, true).apply();
                        Jobs.scan(this, false);
                        Repo.changed();
                    });
                });
                LinearLayout.LayoutParams bp = lp(MATCH, WRAP, 0);
                bp.topMargin = dp(10);
                card.addView(b, bp);
            }
        }
        LinearLayout.LayoutParams cp = lp(MATCH, WRAP, 0);
        cp.bottomMargin = dp(16);
        l.addView(card, cp);
    }

    private void method(LinearLayout card, String name, Db.Scan s, List<long[]> ads) {
        String state = s.state == 0 ? "Not checked yet" : s.note == null ? "" : s.note;
        TextView t = text(name + ": " + state, 14, R.color.dim, false);
        t.setPadding(0, dp(8), 0, 0);
        card.addView(t);
        if (s.state != Db.DONE) return;
        for (long[] p : ads) {
            TextView x = text(Text.clock(p[0]) + " to " + Text.clock(p[1]) + "  ·  " + Math.round((p[1] - p[0]) / 1000.0) + " s", 14, R.color.accent, true);
            x.setPadding(dp(8), dp(6), 0, dp(2));
            card.addView(x);
        }
    }

    // ---------- skip notice: "Skipped ad · Undo"

    private void skipBar() {
        long[] k = PlayService.skipped;
        boolean show = k != null && player != null && PlayService.epOf(player.getCurrentMediaItem()) == k[0]
                && System.currentTimeMillis() - k[3] < 8000 && !PlayService.heard.contains(k[0] + ":" + k[1]);
        if (show) skipBar.setText("Skipped ad (" + Math.round((k[2] - k[1]) / 1000.0) + " s)  ·  Undo");
        skipBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void undoSkip() {
        long[] k = PlayService.skipped;
        if (k == null || player == null) return;
        PlayService.heard.add(k[0] + ":" + k[1]);
        player.seekTo(k[1]);
        skipBar.setVisibility(View.GONE);
    }

    // ---------- settings

    private void settingsPage() {
        settingsShown = settingsSig();
        int y = content.getChildCount() > 0 ? content.getChildAt(0).getScrollY() : 0;
        content.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout page = box(true), l;
        page.setPadding(dp(12), 0, dp(12), dp(24));
        sv.addView(page);
        android.content.SharedPreferences p = Repo.prefs(this);

        l = group(page, "Appearance");
        l.addView(skin.appearance(), MATCH, WRAP);
        TextView au = text("Automatic follows your phone.", 14, R.color.dim, false);
        au.setPadding(0, dp(8), 0, 0);
        l.addView(au);

        l = group(page, "Playing");
        toggle(l, "Play the next episode by itself", "When an episode ends, the next one in the list it came from (or in Play queue) starts.",
                p.getBoolean("autoplay", true), on -> { p.edit().putBoolean("autoplay", on).apply(); Repo.changed(); });

        toggle(l, "Smart rewind", "After a pause, start a few seconds earlier: 5 s after half a minute, 10 s after 5 minutes, 30 s after an hour.",
                p.getBoolean("smart_rewind", true), on -> p.edit().putBoolean("smart_rewind", on).apply());
        toggle(l, "Volume boost", "Louder voices for a noisy car (about +8 dB).",
                p.getBoolean("boost", false), on -> { p.edit().putBoolean("boost", on).apply(); Repo.changed(); });
        toggle(l, "Voice clarity", "Less rumble, clearer speech.",
                p.getBoolean("clarity", false), on -> { p.edit().putBoolean("clarity", on).apply(); Repo.changed(); });

        l = group(page, "Downloads");
        toggle(l, "Download new episodes", "Everything from the past 7 days, and at least the latest three of each podcast, ready for the car. "
                        + "Played downloads are removed after three days, and all downloads a month after they arrived.",
                p.getBoolean("auto_dl", true), on -> {
                    p.edit().putBoolean("auto_dl", on).apply();
                    if (on) Repo.io.execute(() -> Jobs.autoDownload(this));
                });
        toggle(l, "Also on mobile data", "Off: downloads wait for wifi. Comparing downloads for ads always waits for wifi.",
                Jobs.mobile(this), on -> {
                    p.edit().putBoolean("mobile_dl", on).apply();
                    Jobs.downloadAgain(this);
                    Repo.changed();
                });

        l = group(page, "Updates");
        l.addView(text("ChrisCast, build " + BuildConfig.BUILD_NUMBER + (BuildConfig.TEST ? " (test version)" : ""), 15, R.color.text, false));
        int latest = p.getInt("latest", 0);
        long at = p.getLong("latest_at", 0);
        TextView lv = text(latest == 0 ? "Latest version: not checked yet"
                : "Latest version: build " + latest + (latest > BuildConfig.BUILD_NUMBER ? " (tap Check for updates to get it)" : latest == BuildConfig.BUILD_NUMBER ? " (you have it)" : "")
                + " · checked " + Text.when(at) + " " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(new java.util.Date(at)),
                14, latest > BuildConfig.BUILD_NUMBER ? R.color.accent : R.color.dim, latest > BuildConfig.BUILD_NUMBER);
        lv.setPadding(0, dp(4), 0, 0);
        l.addView(lv);
        if (System.currentTimeMillis() - at > 10 * 60000L) checkUpdate(false); // quietly, at most every ten minutes
        TextView u = button("Check for updates", true, v -> checkUpdate(true));
        LinearLayout.LayoutParams up = lp(MATCH, WRAP, 0);
        up.topMargin = dp(12);
        l.addView(u, up);

        l = group(page, "Search inside episodes");
        TextView fs = text("Search (the magnifier at the top) looks in titles, show notes, chapters and transcripts. Transcripts that podcasts publish "
                + "themselves are fetched for free. Nothing costs money and nothing leaves the phone.", 14, R.color.dim, false);
        fs.setPadding(0, 0, 0, dp(8));
        l.addView(fs);
        toggle(l, "Transcribe downloaded episodes", "For podcasts without a transcript of their own: the phone writes down what is said while it charges on wifi, "
                + "so you can search it and jump to the moment. English podcasts only; uses the same 40 MB speech model as Listen for sponsor phrases"
                + (Ads.haveModel(this) ? " (already on the phone)." : "."), Search.transcribe(this), on -> switched("transcribe", Ads.SPEECH, on));

        l = group(page, "Summaries");
        TextView sn = text("With your own Claude API key, each episode page gets a Summarize button. A summary costs a few cents on your API account. "
                + "Make a key at console.anthropic.com under API keys. The key stays on this phone.", 14, R.color.dim, false);
        sn.setPadding(0, 0, 0, dp(8));
        l.addView(sn);
        EditText k = new EditText(this);
        k.setHint("Claude API key (sk-ant-…)");
        k.setSingleLine(true);
        k.setTextSize(15);
        k.setTextColor(col(R.color.text));
        k.setHintTextColor(col(R.color.dim));
        k.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        k.setText(Claude.key(this));
        k.setContentDescription("Claude API key");
        k.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int d) { }
            @Override public void onTextChanged(CharSequence a, int b, int c, int d) { }
            @Override public void afterTextChanged(android.text.Editable a) { Claude.key(MainActivity.this, a.toString().trim()); }
        });
        l.addView(k, lp(MATCH, WRAP, 0));

        l = group(page, "Skip ads (test)");
        TextView note = text("Ads are found in downloaded episodes and skipped while you listen. Tap “Skipped ad · Undo” to hear one after all. "
                + "Each episode page shows what was found, with a Check now button.", 14, R.color.dim, false);
        note.setPadding(0, 0, 0, dp(8));
        l.addView(note);
        toggle(l, "Compare two downloads", "Downloads each episode twice more over wifi and skips the parts that differ. Finds ads that change per download, "
                + "not ones the hosts read themselves.", Ads.two(this), on -> switched("ads_two", Ads.TWO, on));
        toggle(l, "Listen for sponsor phrases", "Transcribes episodes on the phone while the phone charges on wifi (or right away with Check now), and skips from “support for this show comes from” "
                + "until the show is back. Also finds host-read ads, but can miss or cut. Gets a 40 MB English speech model once"
                + (Ads.haveModel(this) ? " (already on the phone)." : "."), Ads.speech(this), on -> switched("ads_speech", Ads.SPEECH, on));

        content.addView(sv, MATCH, MATCH);
        sv.post(() -> sv.scrollTo(0, y));
    }

    private void switched(String key, int method, boolean on) {
        Repo.prefs(this).edit().putBoolean(key, on).apply();
        Repo.io.execute(() -> {
            if (on) {
                Db.get(this).wantScans(method);
                Jobs.scan(this, false);
            }
            Repo.changed();
        });
    }

    private void section(LinearLayout l, String name) {
        TextView t = text(name, 17, R.color.text, true);
        t.setPadding(0, dp(20), 0, dp(8));
        l.addView(t);
    }

    /** A card with a title in Settings. */
    private LinearLayout group(LinearLayout page, String name) {
        LinearLayout c = box(true);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(round(col(R.color.card), 20));
        TextView t = text(name, 17, R.color.text, true);
        t.setPadding(0, 0, 0, dp(6));
        c.addView(t);
        LinearLayout.LayoutParams p = lp(MATCH, WRAP, 0);
        p.topMargin = dp(12);
        page.addView(c, p);
        return c;
    }

    private void toggle(LinearLayout l, String name, String sub, boolean on, java.util.function.Consumer<Boolean> change) {
        LinearLayout r = box(false);
        r.setPadding(0, dp(8), 0, dp(8));
        LinearLayout t = box(true);
        t.addView(text(name, 16, R.color.text, true));
        TextView d = text(sub, 14, R.color.dim, false);
        d.setPadding(0, dp(3), dp(12), 0);
        t.addView(d);
        r.addView(t, lp(0, WRAP, 1));
        android.widget.Switch w = new android.widget.Switch(this);
        w.setChecked(on);
        w.setContentDescription(name);
        w.setOnCheckedChangeListener((b, c) -> change.accept(c));
        r.addView(w);
        r.setOnClickListener(v -> w.toggle());
        l.addView(r, MATCH, WRAP);
    }

    // ---------- adding and removing podcasts

    private void addPage() {
        LinearLayout l = box(true);
        EditText q = new EditText(this);
        q.setHint("Podcast name or feed link");
        q.setTextSize(17);
        q.setTextColor(col(R.color.text));
        q.setHintTextColor(col(R.color.dim));
        q.setSingleLine();
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        GradientDrawable g = round(col(R.color.track), 14);
        q.setBackground(g);
        q.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams p = lp(MATCH, dp(54), 0);
        p.setMargins(dp(20), dp(4), dp(20), dp(8));
        l.addView(q, p);
        TextView imp = text("Import from Castbox (OPML file)", 15, R.color.accent, true);
        imp.setPadding(dp(20), dp(8), dp(20), dp(8));
        imp.setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*"), OPML));
        l.addView(imp);
        TextView note = text("", 15, R.color.dim, false);
        note.setPadding(dp(20), dp(8), dp(20), dp(8));
        l.addView(note);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(dp(12), 0, dp(12), dp(12));
        l.addView(list, lp(MATCH, 0, 1));
        content.addView(l, MATCH, MATCH);
        q.requestFocus();
        q.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(q, 0), 150);
        q.setOnEditorActionListener((v, a, k) -> {
            String s = q.getText().toString().trim();
            if (s.isEmpty()) return true;
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(q.getWindowToken(), 0);
            if (Repo.urlIn(s) != null) { subscribe(s); return true; }
            note.setText("Searching…");
            Repo.net.execute(() -> {
                try {
                    List<Repo.Found> r = Repo.search(s);
                    Set<String> have = new HashSet<>();
                    for (Db.Show h : Db.get(this).shows()) have.add(h.url);
                    Repo.main.post(() -> {
                        note.setText(r.isEmpty() ? "Nothing found for “" + s + "”" : "");
                        list.setAdapter(new FoundRows(r, have));
                    });
                } catch (Exception e) {
                    Repo.main.post(() -> note.setText("Search failed. Check your connection and try again."));
                }
            });
            return true;
        });
    }

    private final class FoundRows extends BaseAdapter {
        final List<Repo.Found> data;
        final Set<String> have;

        FoundRows(List<Repo.Found> d, Set<String> h) { data = d; have = h; }

        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int i) { return data.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Row r = old == null ? new Row() : (Row) old.getTag();
            card(r.view, i == 0, i == getCount() - 1);
            Repo.Found f = data.get(i);
            boolean got = have.contains(f.url);
            r.fill(f.title, got ? "Subscribed" : f.author, f.image, got ? null : "Add", 0, got);
            r.play.setImageResource(R.drawable.ic_add);
            View.OnClickListener c = got ? null : v -> subscribe(f.url);
            r.play.setOnClickListener(c);
            r.view.setOnClickListener(c);
            r.view.onSwipe = null;
            return r.view;
        }
    }

    private static final int OPML = 7;

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != OPML || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        toast("Importing podcasts…");
        Repo.net.execute(() -> {
            String msg;
            try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
                List<String> feeds = Repo.opml(in);
                Set<String> have = new HashSet<>();
                for (Db.Show h : Db.get(this).shows()) have.add(h.url);
                int added = 0, failed = 0;
                for (String f : feeds) {
                    if (have.contains(f)) continue;
                    try { Repo.subscribe(this, f); added++; } catch (Exception e) { failed++; }
                }
                msg = feeds.isEmpty() ? "No podcasts in that file" : "Added " + added + (added == 1 ? " podcast" : " podcasts")
                        + (failed > 0 ? ", " + failed + " could not be reached" : "");
                Repo.refresh(this);
            } catch (Exception e) {
                msg = "Could not read that file";
            }
            String m = msg;
            Repo.main.post(() -> { toast(m); if (!isDestroyed()) tab("shows"); });
        });
    }

    private void subscribe(String link) {
        toast("Adding podcast…");
        Repo.net.execute(() -> {
            try {
                long id = Repo.subscribe(this, link);
                Repo.main.post(() -> { if (!isDestroyed()) { tab("shows"); go("show:" + id); } });
            } catch (Exception e) {
                String m = e instanceof java.net.UnknownHostException ? "No connection" : e.getMessage();
                Repo.main.post(() -> toast("Could not add it: " + m));
            }
        });
    }

    private void unsubscribe(Db.Show s) {
        new AlertDialog.Builder(this).setTitle("Unsubscribe from " + s.title + "?")
                .setMessage("This also removes its downloads and listening positions.")
                .setPositiveButton("Unsubscribe", (d, w) -> {
                    MediaItem now = player == null ? null : player.getCurrentMediaItem();
                    Repo.io.execute(() -> {
                        Db db = Db.get(this);
                        Db.Ep e = db.ep(PlayService.epOf(now));
                        boolean stop = e != null && e.show == s.id;
                        Repo.main.post(() -> { if (stop && player != null) { player.stop(); player.clearMediaItems(); } });
                        db.remove(s.id);
                        Repo.changed();
                    });
                    tab("shows");
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------- playing

    private void play(Db.Ep e, String list) {
        if (player == null) return;
        if (PlayService.epOf(player.getCurrentMediaItem()) == e.id && player.getPlaybackState() != Player.STATE_ENDED) {
            toggle();
            return;
        }
        player.setMediaItem(new MediaItem.Builder().setMediaId(PlayService.id(e.id, list))
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(e.title).setArtist(e.showTitle).setArtworkUri(ArtProvider.ep(e)).build()).build());
        player.prepare();
        player.play();
    }

    private void toggle() {
        if (player == null) return;
        if (player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_IDLE && player.getPlaybackState() != Player.STATE_ENDED) {
            player.pause();
            return;
        }
        if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
        if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
        player.play();
    }

    private long toldAt;

    private final Player.Listener events = new Player.Listener() {
        @Override public void onEvents(Player p, Player.Events e) {
            if (e.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED, Player.EVENT_TIMELINE_CHANGED))
                playerChanged();
        }

        @Override public void onPlayerError(PlaybackException e) {
            boolean net = e.errorCode >= 2000 && e.errorCode < 3000;
            if (e.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) return; // goes on as a stream
            if (net && System.currentTimeMillis() - toldAt < 60000) return;
            toldAt = System.currentTimeMillis();
            toast(net ? "Can't reach this episode. Trying again when there is a connection." : "This episode can't be played");
        }
    };

    private void playerChanged() {
        mini.update();
        sheet.update();
        if (swiping) reloadLater = true;
        else if (rows != null) rows.notifyDataSetChanged();
        else if (stack.peek() != null && stack.peek().startsWith("ep:")) reload();
    }

    private final Runnable tick = new Runnable() {
        private int n;

        @Override public void run() {
            mini.progress();
            skipBar();
            sheet.progress();
            if (!Jobs.progress.isEmpty() && ++n % 8 == 0) reload();
            Repo.main.postDelayed(this, 250);
        }
    };

    private boolean busy() {
        return player != null && player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_BUFFERING;
    }

    /** The bar at the bottom. */
    private final class Mini {
        final LinearLayout view = box(true);
        final ImageView art = cover(6);
        final TextView title = text("", 15, R.color.text, true), sub = text("", 13, R.color.dim, false);
        final ImageButton play = icon(R.drawable.ic_play, "Play", 48, 10, v -> toggle());
        final ProgressBar bar = thin();

        Mini() {
            view.setBackgroundColor(col(R.color.card));
            view.addView(bar, MATCH, dp(2));
            LinearLayout r = box(false);
            r.setPadding(dp(16), dp(8), dp(8), dp(8));
            r.addView(art, lp(dp(46), dp(46), 0));
            LinearLayout t = box(true);
            t.setPadding(dp(12), 0, dp(4), 0);
            for (TextView x : new TextView[]{title, sub}) { x.setSingleLine(); x.setEllipsize(TextUtils.TruncateAt.END); t.addView(x); }
            r.addView(t, lp(0, WRAP, 1));
            r.addView(icon(androidx.media3.session.R.drawable.media3_icon_skip_back_15, "Back 15 seconds", 48, 11, v -> { if (player != null) player.seekBack(); }));
            r.addView(play);
            r.addView(icon(androidx.media3.session.R.drawable.media3_icon_skip_forward_30, "Forward 30 seconds", 48, 11, v -> { if (player != null) player.seekForward(); }));
            view.addView(r, MATCH, WRAP);
            view.setContentDescription("Open player");
            view.setOnClickListener(v -> sheet.open(true));
            view.setVisibility(View.GONE);
        }

        void update() {
            boolean has = player != null && player.getCurrentMediaItem() != null;
            view.setVisibility(has ? View.VISIBLE : View.GONE);
            if (!has) return;
            MediaMetadata m = player.getMediaMetadata();
            title.setText(m.title);
            sub.setText(m.artist);
            artwork(art, m, false);
            boolean on = player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED && player.getPlaybackState() != Player.STATE_IDLE;
            play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
            play.setContentDescription(on ? "Pause" : "Play");
            progress();
        }

        void progress() {
            if (player == null || player.getDuration() <= 0) return;
            bar.setProgress((int) (player.getCurrentPosition() * 1000 / player.getDuration()));
            bar.setIndeterminate(false);
        }
    }

    private void artwork(ImageView v, MediaMetadata m, boolean large) {
        MediaItem i = player.getCurrentMediaItem();
        long id = PlayService.epOf(i);
        Object was = v.getTag(R.id.episode);
        if (was != null && (Long) was == id) return;
        v.setTag(R.id.episode, id);
        Repo.io.execute(() -> {
            Db.Ep e = Db.get(this).ep(id);
            if (e != null) Repo.main.post(() -> Art.into(v, e.art, large));
        });
    }

    /** The full player. Slides up over the lists; drag down to close. */
    private final class Sheet {
        final LinearLayout view;
        final ImageView art = cover(18);
        final TextView title = text("", 22, R.color.text, true), show = text("", 14, R.color.dim, false);
        final TextView about = text("", 14, R.color.text, false); // the first lines of the show notes; tap for the episode page
        final TextView chapter = text("", 14, R.color.accent, true); // the chapter playing now, when the episode has chapters
        final LinearLayout next = box(true); // Up next: the following episodes of the list that is playing
        String nextFor = "";
        TextView findIt; // "Transcript", when the episode has one
        Db.Ep cur;
        org.json.JSONArray chaps;
        long chapEp = -1;
        final TextView at = text("0:00", 13, R.color.dim, false), left = text("", 13, R.color.dim, false);
        final SeekBar seek = new SeekBar(MainActivity.this);
        final ImageButton play;
        final ProgressBar wait = new ProgressBar(MainActivity.this);
        boolean open, dragging;

        Sheet() {
            view = new LinearLayout(MainActivity.this) {
                float startX, startY;
                VelocityTracker speed;

                @Override public boolean onInterceptTouchEvent(MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { startX = e.getRawX(); startY = e.getRawY(); return false; }
                    float dy = e.getRawY() - startY;
                    return e.getActionMasked() == MotionEvent.ACTION_MOVE && !dragging && dy > dp(14) && dy > 2 * Math.abs(e.getRawX() - startX);
                }

                @Override public boolean onTouchEvent(MotionEvent e) {
                    if (speed == null) speed = VelocityTracker.obtain();
                    MotionEvent raw = MotionEvent.obtain(e);
                    raw.setLocation(e.getRawX(), e.getRawY());
                    speed.addMovement(raw);
                    raw.recycle();
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN: startY = e.getRawY(); break;
                        case MotionEvent.ACTION_MOVE: setTranslationY(Math.max(0, e.getRawY() - startY)); break;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            speed.computeCurrentVelocity(1000);
                            if (getTranslationY() > getHeight() / 4f || speed.getYVelocity() > dp(700)) close();
                            else animate().translationY(0).setDuration(180).start();
                            speed.recycle();
                            speed = null;
                            break;
                        default:
                    }
                    return true;
                }
            };
            view.setOrientation(LinearLayout.VERTICAL);
            view.setBackgroundColor(col(R.color.bg));
            view.setVisibility(View.GONE);

            LinearLayout h = box(false);
            h.setPadding(dp(8), dp(6), dp(8), 0);
            ImageButton down = icon(R.drawable.ic_back, "Close player", 48, 12, v -> close());
            down.setRotation(-90);
            h.addView(down);
            view.addView(h, MATCH, dp(56));

            FrameLayout mid = new FrameLayout(MainActivity.this) {
                @Override protected void onMeasure(int w, int hh) { // the largest square that fits
                    int side = Math.min(MeasureSpec.getSize(w) - dp(64), MeasureSpec.getSize(hh) - dp(16));
                    art.getLayoutParams().width = art.getLayoutParams().height = Math.max(dp(60), side);
                    super.onMeasure(w, hh);
                }
            };
            art.setElevation(dp(8));
            mid.addView(art, new FrameLayout.LayoutParams(dp(200), dp(200), Gravity.CENTER));
            view.addView(mid, lp(MATCH, 0, 1));

            // as in NYT Player: title, a line about it, the start of the notes, then the controls
            LinearLayout t = box(true);
            t.setPadding(dp(28), dp(16), dp(28), dp(6));
            title.setMaxLines(3);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setLineSpacing(0, 1.08f);
            t.addView(title);
            show.setMaxLines(2);
            show.setEllipsize(TextUtils.TruncateAt.END);
            show.setPadding(0, dp(6), 0, 0);
            t.addView(show);
            about.setMaxLines(2);
            about.setEllipsize(TextUtils.TruncateAt.END);
            about.setLineSpacing(0, 1.1f);
            about.setAlpha(0.85f);
            about.setPadding(0, dp(8), 0, 0);
            about.setVisibility(View.GONE);
            t.addView(about);
            chapter.setSingleLine();
            chapter.setEllipsize(TextUtils.TruncateAt.END);
            chapter.setPadding(0, dp(6), 0, 0);
            chapter.setVisibility(View.GONE);
            t.addView(chapter);
            // tap the title for the episode page: show notes, chapters, bookmarks, summary
            t.setOnClickListener(v -> {
                MediaItem i = player == null ? null : player.getCurrentMediaItem();
                if (i == null || PlayService.epOf(i) == 0) return;
                String[] p = i.mediaId.split(":", 3);
                close();
                go("ep:" + p[1] + ":" + p[2]);
            });
            t.setContentDescription("Episode details");
            view.addView(t, MATCH, WRAP);

            seek.setMax(10000);
            seek.setProgressTintList(ColorStateList.valueOf(col(R.color.accent)));
            seek.setThumbTintList(ColorStateList.valueOf(col(R.color.accent)));
            seek.setPadding(dp(28), dp(14), dp(28), dp(14));
            seek.setContentDescription("Position");
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar b, int p, boolean user) { if (user) times(target(p)); }
                @Override public void onStartTrackingTouch(SeekBar b) { dragging = true; }
                @Override public void onStopTrackingTouch(SeekBar b) {
                    dragging = false;
                    if (player != null && player.getDuration() > 0) player.seekTo(target(b.getProgress()));
                }
            });
            view.addView(seek, MATCH, WRAP);
            LinearLayout c = box(false);
            c.setPadding(dp(28), 0, dp(28), 0);
            c.addView(at, lp(0, WRAP, 1));
            c.addView(left);
            view.addView(c, MATCH, WRAP);

            LinearLayout b = box(false);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(16), dp(10), dp(16), dp(10));
            b.addView(icon(androidx.media3.session.R.drawable.media3_icon_skip_back_15, "Back 15 seconds", 64, 12, v -> { if (player != null) player.seekBack(); }));
            b.addView(new View(MainActivity.this), dp(28), 1);
            FrameLayout f = new FrameLayout(MainActivity.this);
            play = icon(R.drawable.ic_play, "Play", 80, 20, v -> toggle());
            play.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44888888), round(col(R.color.accent), 40), null));
            play.setImageTintList(ColorStateList.valueOf(col(R.color.on_accent)));
            f.addView(play, dp(80), dp(80));
            wait.setIndeterminateTintList(ColorStateList.valueOf(col(R.color.on_accent)));
            f.addView(wait, new FrameLayout.LayoutParams(dp(66), dp(66), Gravity.CENTER));
            b.addView(f, dp(80), dp(80));
            b.addView(new View(MainActivity.this), dp(28), 1);
            b.addView(icon(androidx.media3.session.R.drawable.media3_icon_skip_forward_30, "Forward 30 seconds", 64, 12, v -> { if (player != null) player.seekForward(); }));
            view.addView(b, MATCH, WRAP);
            // to the end of the ad playing now, or 30 s on; a part skipped by hand is remembered as an ad
            LinearLayout extra = box(false);
            extra.setGravity(Gravity.CENTER);
            extra.setPadding(dp(12), dp(4), dp(12), dp(14));
            extra.addView(pill("Skip ad", v -> { if (player != null) player.sendCustomCommand(PlayService.SKIP_AD, Bundle.EMPTY); }));
            extra.addView(pill("Bookmark", v -> {
                if (player == null) return;
                player.sendCustomCommand(PlayService.BOOKMARK, Bundle.EMPTY);
                toast("Bookmarked at " + Text.clock(player.getCurrentPosition()));
            }));
            findIt = pill("Transcript", v -> {
                if (cur == null) return;
                String l = list();
                close();
                go("find:" + cur.id + ":" + l);
            });
            findIt.setVisibility(View.GONE);
            extra.addView(findIt);
            view.addView(extra, MATCH, WRAP);

            next.setPadding(dp(20), 0, dp(20), dp(12));
            view.addView(next, MATCH, WRAP);
        }

        /** A light rounded button, as in NYT Player. */
        private TextView pill(String label, View.OnClickListener click) {
            TextView t = text(label, 14, R.color.text, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(16), dp(8), dp(16), dp(8));
            t.setMinHeight(dp(48));
            t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(col(R.color.track), 14), null));
            t.setOnClickListener(click);
            LinearLayout.LayoutParams p = lp(WRAP, WRAP, 0);
            p.setMarginStart(dp(4));
            p.setMarginEnd(dp(4));
            t.setLayoutParams(p);
            return t;
        }

        /** The list the episode playing was started from ("new", "next", "show:ID"…). */
        private String list() {
            MediaItem i = player == null ? null : player.getCurrentMediaItem();
            String[] p = i == null ? new String[0] : i.mediaId.split(":", 3);
            return p.length == 3 ? p[2] : "new";
        }

        /** Up next: the following two or three episodes of the list that is playing; tap one to play it. */
        private void upNext() {
            if (player == null) return;
            int at = player.getCurrentMediaItemIndex(), n = player.getMediaItemCount();
            int room = root.getHeight() > dp(780) ? 3 : 2;
            List<Integer> after = new ArrayList<>();
            for (int i = at + 1; i < n && after.size() < room; i++) after.add(i);
            String l = list();
            StringBuilder key = new StringBuilder(l);
            for (int i : after) key.append('|').append(player.getMediaItemAt(i).mediaId);
            if (key.toString().equals(nextFor)) return;
            nextFor = key.toString();
            next.removeAllViews();
            if (after.isEmpty()) return;
            String name = l.equals("new") ? "New" : l.equals("next") ? "Play queue" : l.equals("cont") ? "Continue" : l.equals("done") ? "Listened"
                    : String.valueOf(player.getMediaMetadata().artist == null ? "" : player.getMediaMetadata().artist);
            TextView h = text("Up next" + (name.isEmpty() ? "" : " · " + name), 15, R.color.text, true);
            h.setSingleLine();
            h.setEllipsize(TextUtils.TruncateAt.END);
            h.setPadding(dp(8), dp(4), dp(8), dp(4));
            next.addView(h);
            for (int i : after) {
                MediaItem it = player.getMediaItemAt(i);
                LinearLayout r = box(false);
                r.setPadding(dp(8), dp(5), dp(8), dp(5));
                ImageView c = cover(6);
                long ep = PlayService.epOf(it);
                Repo.io.execute(() -> {
                    Db.Ep e = Db.get(MainActivity.this).ep(ep);
                    if (e != null) Repo.main.post(() -> Art.into(c, e.art, false));
                });
                r.addView(c, lp(dp(40), dp(40), 0));
                LinearLayout tt = box(true);
                tt.setPadding(dp(12), 0, 0, 0);
                TextView a = text(String.valueOf(it.mediaMetadata.title), 14, R.color.text, true);
                a.setSingleLine();
                a.setEllipsize(TextUtils.TruncateAt.END);
                tt.addView(a);
                if (it.mediaMetadata.artist != null && !l.startsWith("show:")) {
                    TextView b = text(String.valueOf(it.mediaMetadata.artist), 12, R.color.dim, false);
                    b.setSingleLine();
                    b.setEllipsize(TextUtils.TruncateAt.END);
                    tt.addView(b);
                }
                r.addView(tt, lp(0, WRAP, 1));
                int index = i;
                r.setOnClickListener(v -> { if (player != null && index < player.getMediaItemCount()) { player.seekToDefaultPosition(index); player.play(); } });
                r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 10)));
                r.setContentDescription("Play next: " + a.getText());
                next.addView(r, MATCH, WRAP);
            }
        }

        private long target(int p) { return player == null ? 0 : Math.max(0, player.getDuration()) * p / seek.getMax(); }

        void open(boolean slide) {
            open = true;
            update();
            view.setVisibility(View.VISIBLE);
            view.animate().cancel();
            if (!slide) { view.setTranslationY(0); return; }
            view.setTranslationY(root.getHeight());
            view.animate().translationY(0).setDuration(260).setInterpolator(new DecelerateInterpolator(2)).start();
        }

        void close() {
            open = false;
            view.animate().translationY(root.getHeight()).setDuration(220).withEndAction(() -> { if (!open) view.setVisibility(View.GONE); }).start();
        }

        void update() {
            if (player == null) return;
            if (player.getCurrentMediaItem() == null) { if (open) close(); return; }
            MediaMetadata m = player.getMediaMetadata();
            title.setText(m.title);
            if (cur == null || cur.id != PlayService.epOf(player.getCurrentMediaItem())) show.setText(m.artist);
            artwork(art, m, true);
            long ep = PlayService.epOf(player.getCurrentMediaItem());
            if (ep != chapEp) episodeChanged(ep);
            boolean on = player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED && player.getPlaybackState() != Player.STATE_IDLE;
            play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
            play.setContentDescription(on ? "Pause" : "Play");
            wait.setVisibility(busy() ? View.VISIBLE : View.INVISIBLE);
            upNext();
            progress();
        }

        /** A new episode in the player: its chapters, and a background tinted with its cover's colour. */
        private void episodeChanged(long ep) {
            chapEp = ep;
            chaps = null;
            cur = null;
            chapter.setVisibility(View.GONE);
            about.setVisibility(View.GONE);
            findIt.setVisibility(View.GONE);
            android.content.Context app = getApplicationContext();
            Repo.io.execute(() -> {
                Db db = Db.get(app);
                Db.Ep e = db.ep(ep);
                String url = db.chapters(ep);
                int tr = db.transcriptOf(ep);
                Repo.main.post(() -> {
                    if (chapEp != ep || e == null) return;
                    cur = e;
                    show.setText(e.showTitle + (e.pub > 0 ? " · " + Text.when(e.pub) : ""));
                    String notes = e.desc == null ? "" : e.desc.replaceAll("\\s+", " ").trim();
                    about.setText(notes);
                    about.setVisibility(notes.isEmpty() ? View.GONE : View.VISIBLE);
                    findIt.setVisibility(tr > 0 ? View.VISIBLE : View.GONE);
                });
                Repo.net.execute(() -> {
                    org.json.JSONArray a = null;
                    if (url != null && !url.isEmpty()) {
                        a = chapterCache.get(url);
                        if (a == null) try {
                            String js = new String(Net.get(url, 2 << 20), StandardCharsets.UTF_8);
                            a = new org.json.JSONObject(js).getJSONArray("chapters");
                            chapterCache.put(url, a);
                            Repo.io.execute(() -> Search.chapters(Db.get(app), ep, js));
                        } catch (Exception ignored) {
                            // no chapters
                        }
                    }
                    Integer tint = null;
                    if (e != null && e.art != null && !e.art.isEmpty()) try {
                        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                        o.inSampleSize = 16;
                        android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(Art.file(app, e.art).getPath(), o);
                        if (b != null) tint = android.graphics.Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0);
                    } catch (Exception ignored) {
                        // plain background
                    }
                    org.json.JSONArray found = a;
                    Integer c = tint;
                    Repo.main.post(() -> {
                        if (chapEp != ep) return;
                        chaps = found;
                        view.setBackgroundColor(c == null ? col(R.color.bg) : mix(col(R.color.bg), c, skin.dark ? 0.26f : 0.16f));
                        progress();
                    });
                });
            });
        }

        void progress() {
            if (player == null || dragging || !open) return;
            long d = player.getDuration(), p = player.getCurrentPosition();
            String now = null;
            for (int i = 0; chaps != null && i < chaps.length(); i++) {
                org.json.JSONObject o = chaps.optJSONObject(i);
                if (o == null || !o.optBoolean("toc", true)) continue;
                if (o.optDouble("startTime", 0) * 1000 <= p) now = o.optString("title"); else break;
            }
            chapter.setVisibility(now == null || now.isEmpty() ? View.GONE : View.VISIBLE);
            if (now != null && !now.contentEquals(chapter.getText())) chapter.setText(now);
            seek.setEnabled(d > 0);
            seek.setProgress(d > 0 ? (int) (p * seek.getMax() / d) : 0);
            seek.setSecondaryProgress(d > 0 ? (int) (player.getBufferedPosition() * seek.getMax() / d) : 0);
            times(p);
        }

        private void times(long p) {
            long d = player == null ? C.TIME_UNSET : player.getDuration();
            at.setText(Text.clock(p));
            left.setText(d > 0 ? "-" + Text.clock(d - p) : "");
        }
    }

    // ---------- app updates

    private static long lastCheck;

    /** Asks GitHub for a newer build; test versions look at test builds, others at releases. */
    private void checkUpdate(boolean asked) {
        if (!asked && (BuildConfig.DEBUG || System.currentTimeMillis() - lastCheck < 10 * 60000L)) return; // debug: the emulator test
        lastCheck = System.currentTimeMillis();
        if (asked) toast("Checking for updates");
        String tag = BuildConfig.TEST ? "podcast-test-" : "podcast-";
        Repo.net.execute(() -> {
            try {
                JSONArray a = new JSONArray(new String(Net.get(TAGS + tag, 4 << 20), StandardCharsets.UTF_8));
                Pattern p = Pattern.compile("refs/tags/" + tag + "(\\d+)");
                int best = 0;
                for (int i = 0; i < a.length(); i++) {
                    Matcher m = p.matcher(a.getJSONObject(i).getString("ref"));
                    if (m.matches()) best = Math.max(best, Integer.parseInt(m.group(1)));
                }
                int n = best;
                if (n > 0) {
                    Repo.prefs(this).edit().putInt("latest", n).putLong("latest_at", System.currentTimeMillis()).apply();
                    Repo.changed(); // Settings shows it
                }
                if (n <= BuildConfig.BUILD_NUMBER && asked) Repo.main.post(() -> toast("You have the newest build"));
                if (n > BuildConfig.BUILD_NUMBER) Repo.main.post(() -> {
                    if (isFinishing() || isDestroyed() || offered == n && !asked) return;
                    offered = n;
                    skin.ask("Update available", "ChrisCast build " + n + " is ready. You have build " + BuildConfig.BUILD_NUMBER + ".", "Update now",
                            () -> startActivity(new Intent(Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/zonnestralen/trailmap/releases/download/" + tag + n + "/PodcastPlayer.apk"))), "Later");
                });
            } catch (Exception e) {
                lastCheck = 0; // no connection: ask again next time
                if (asked) Repo.main.post(() -> toast("Could not check for updates"));
            }
        });
    }
}
