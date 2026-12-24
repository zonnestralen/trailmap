package io.github.zonnestralen.vista;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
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
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.zonnestralen.look.Skin;

/**
 * Phone screen, laid out like ChrisCast: a header, the page in the middle, a mini player and the tabs
 * ListenList, Most read, Topics and History at the bottom. Tapping the mini player opens the full
 * player with the article's photo on a background tinted with its colour. The car screen is not changed.
 */
public class MainActivity extends Activity implements Vista.Listener {
    private static final String RELEASES = "https://api.github.com/repos/zonnestralen/trailmap/git/matching-refs/tags/vista-"
            + "?per_page=100"; // only this app's tags, so other apps' releases can't push ours off the page

    /** The shared look of all apps (look/native). These follow light or dark, so they are set in onCreate. */
    private Skin skin;
    private int BG, CARD, BAR, LINE, TEXT, DIM, ACCENT, ON, OK, WARN;
    private Typeface BOLD;
    private static final Typeface SERIF_BOLD = Typeface.create(Typeface.SERIF, Typeface.BOLD);
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** Tile colours for Topics, in the order of Nyt.TOPICS (repeats if there are more). */
    private static final int[] TILE = {
            0xFF3E7CB1, 0xFF3FA37A, 0xFFB4553F, 0xFF7A5BB5, 0xFFC0892F, 0xFF2F8C8C, 0xFFB0476E, 0xFF5D7A3A, 0xFF6B7785};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService imgIo = Executors.newSingleThreadExecutor();
    private final android.util.LruCache<String, Bitmap> images = new android.util.LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); }
    };
    private Vista vista;
    private Nyt nyt;

    // Screen parts
    private FrameLayout root;
    private LinearLayout column, box, tabs;
    private ScrollView scroll;
    private TextView pullText;
    private static final int PULL_DP = 64;
    private ImageButton back, searchBtn, settingsBtn;
    private TextView heading, updateChip;
    private Mini mini;
    private Sheet sheet;
    private TextView logView;

    /** Pages: "later", "top", "topics", "history" (the tabs), "foryou", "topic:KEY", "authors", "author:NAME", "search", "settings". */
    private final Deque<String> stack = new ArrayDeque<>();
    private boolean logOpen, chooseAuthors;

    // Update check
    private String updateUrl;
    private int updateBuild;
    private boolean checking;
    private String updateLabel;

    // The player service (the same player the car uses)
    private MediaBrowser browser;
    private MediaController controller;
    private String shownNow = "";
    private final MediaController.Callback playerCallback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState st) { playerChanged(); }
        @Override public void onMetadataChanged(MediaMetadata m) { playerChanged(); }
        @Override public void onQueueChanged(List<MediaSession.QueueItem> q) { sheet.update(); }
    };
    private final Runnable logChanged = () -> { if (logView != null) logView.setText(nyt.logText()); };
    private final Runnable tick = new Runnable() {
        private int n;
        @Override public void run() {
            mini.progress();
            sheet.progress();
            if (++n % 3 == 0 && nyt.isSearching()) refreshPage(); // follow a search as it goes
            main.postDelayed(this, 1000);
        }
    };

    // ---------- Life cycle ----------

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Skin.apply(this, base);
    }

    /** Kept when the theme changes, so Settings stays open. */
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putStringArray("stack", stack.toArray(new String[0]));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        skin = new Skin(this, 0xFF23262C, 0xFF343841, 0xFF23262C, 0xFFE9E6DF);
        BG = skin.bg; CARD = skin.card; BAR = skin.card; LINE = skin.hair; TEXT = skin.ink; DIM = skin.mute;
        ACCENT = skin.acc; ON = skin.on; OK = skin.good; WARN = skin.warn;
        BOLD = skin.bold();
        vista = Vista.get(this);
        nyt = Nyt.get(this);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(BAR);
        skin.bars();

        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        column = box(true);
        root.addView(column, MATCH, MATCH);

        LinearLayout header = box(false);
        header.setPadding(dp(8), dp(6), dp(12), 0);
        back = icon(R.drawable.ic_back, "Back", 48, 12, v -> onBackPressed());
        heading = text("", 24, TEXT);
        heading.setTypeface(skin.title());
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setPadding(dp(8), 0, dp(8), 0);
        updateChip = pill("Update", true, v -> onUpdateButton());
        updateChip.setVisibility(View.GONE);
        searchBtn = headIcon(R.drawable.ic_search, "Search", v -> go("search"));
        settingsBtn = headIcon(R.drawable.ic_settings, "Settings", v -> go("settings"));
        header.addView(back);
        header.addView(heading, lp(0, WRAP, 1));
        header.addView(updateChip);
        header.addView(searchBtn);
        header.addView(settingsBtn);
        column.addView(header, MATCH, dp(64));

        FrameLayout middle = new FrameLayout(this);
        pullText = text("", 13, DIM);
        pullText.setGravity(Gravity.CENTER);
        pullText.setAlpha(0);
        middle.addView(pullText, new FrameLayout.LayoutParams(MATCH, dp(PULL_DP), Gravity.TOP));
        scroll = new Pull();
        box = box(true);
        box.setPadding(dp(12), dp(4), dp(12), dp(24));
        scroll.addView(box, MATCH, WRAP);
        middle.addView(scroll, MATCH, MATCH);
        column.addView(middle, lp(MATCH, 0, 1));

        mini = new Mini();
        column.addView(mini.view, MATCH, WRAP);
        View rule = new View(this);
        rule.setBackgroundColor(LINE);
        column.addView(rule, MATCH, Math.max(1, dp(1) / 2));
        tabs = box(false);
        tabs.setBackgroundColor(BAR);
        tabs.setPadding(dp(4), dp(5), dp(4), dp(3));
        column.addView(tabs, MATCH, WRAP);

        sheet = new Sheet();
        root.addView(sheet.view, MATCH, MATCH);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, in) -> { insets(in); return in; });

        String[] was = b == null ? null : b.getStringArray("stack");
        if (was != null && was.length > 0) for (String x : was) stack.addLast(x);
        else { stack.push("later"); handleIntent(getIntent()); }
        show();
        TopJob.schedule(this, false);
        if (!vista.hasLocationPermission()) askLocation();
    }

    @SuppressWarnings("deprecation")
    private void insets(WindowInsets in) {
        int top, bottom, left, right;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            top = i.top; left = i.left; right = i.right;
            bottom = Math.max(i.bottom, in.getInsets(WindowInsets.Type.ime()).bottom);
        } else {
            top = in.getSystemWindowInsetTop(); bottom = in.getSystemWindowInsetBottom();
            left = in.getSystemWindowInsetLeft(); right = in.getSystemWindowInsetRight();
        }
        column.setPadding(left, top, right, bottom);
        sheet.view.setPadding(left, top, right, bottom);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
        show();
    }

    /** From the Sunday digest: open Most read. A "page" extra opens that page (used by the emulator screenshots). */
    private void handleIntent(Intent i) {
        if (i == null) return;
        if ("top".equals(i.getStringExtra(TopJob.EXTRA_SECTION))) { stack.clear(); stack.push("top"); }
        String page = i.getStringExtra("page");
        if (page != null && !page.isEmpty()) {
            stack.clear();
            boolean tab = page.equals("later") || page.equals("top") || page.equals("topics") || page.equals("history");
            stack.push(tab ? page : page.startsWith("topic:") || page.equals("foryou") || page.equals("authors") ? "topics" : "later");
            if (!tab) stack.push(page);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        nyt.addLogListener(logChanged);
        browser = new MediaBrowser(this, new ComponentName(this, VistaMediaService.class),
                new MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        if (browser == null) return;
                        controller = new MediaController(MainActivity.this, browser.getSessionToken());
                        controller.registerCallback(playerCallback);
                        playerChanged();
                    }
                }, null);
        browser.connect();
        vista.addListener(this);
        vista.start();
        vista.permissionsChanged();
        refreshPage();
        main.post(tick);
        autoCheckUpdate();
    }

    @Override protected void onStop() {
        main.removeCallbacks(tick);
        nyt.removeLogListener(logChanged);
        if (controller != null) controller.unregisterCallback(playerCallback);
        controller = null;
        if (browser != null) browser.disconnect();
        browser = null;
        vista.removeListener(this);
        vista.stop();
        super.onStop();
    }

    /** A new aerial photo: it stands in for articles without a photo of their own. */
    @Override public void onVistaChanged() {
        main.post(() -> {
            mini.update();
            sheet.update();
            if (photoView != null) photoView.invalidate();
        });
    }

    @Override public void onBackPressed() {
        if (sheet.open) { sheet.close(); return; }
        if (stack.size() > 1) { stack.pop(); show(); return; }
        super.onBackPressed();
    }

    // ---------- Navigation ----------

    private boolean home() { return stack.size() == 1; }

    private void go(String page) {
        if (page.equals(stack.peek())) return;
        stack.push(page);
        show();
    }

    private void tab(String t) {
        stack.clear();
        stack.push(t);
        show();
    }

    /** Shows the page on top of the stack, from the top. */
    private void show() {
        String p = stack.peek();
        back.setVisibility(home() ? View.GONE : View.VISIBLE);
        searchBtn.setVisibility(home() ? View.VISIBLE : View.GONE);
        settingsBtn.setVisibility(home() ? View.VISIBLE : View.GONE);
        heading.setText(title(p));
        tabs.removeAllViews();
        String at = stack.peekLast(); // the tab this page was opened from
        addTab("ListenList", R.drawable.ic_l_bookmark, "later", at);
        addTab("Most read", R.drawable.ic_l_trending, "top", at);
        addTab("Topics", R.drawable.ic_l_tag, "topics", at);
        addTab("History", R.drawable.ic_l_history, "history", at);
        build();
        scroll.scrollTo(0, 0);
    }

    private String title(String p) {
        if (p.equals("later")) return home() ? "NYT Player" : "ListenList";
        if (p.equals("top")) return "Most read";
        if (p.equals("topics")) return "Topics";
        if (p.equals("history")) return "History";
        if (p.equals("foryou")) return "Top 10 for you";
        if (p.equals("authors")) return "Authors you follow";
        if (p.equals("search")) return "Search";
        if (p.equals("settings")) return "Settings";
        if (p.startsWith("topic:")) return Nyt.topicName(p.substring(6));
        if (p.startsWith("author:")) return p.substring(7);
        return "NYT Player";
    }

    private void addTab(String name, int icon, String id, String now) {
        boolean on = id.equals(now);
        int c = on ? ACCENT : DIM;
        LinearLayout cell = box(true);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, dp(4), 0, dp(4));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(c));
        i.setPadding(dp(16), dp(3), dp(16), dp(3));
        i.setBackground(round(on ? skin.track : 0, 15));
        cell.addView(i, lp(dp(56), dp(30), 0));
        TextView t = text(name, 12, c);
        t.setTypeface(BOLD);
        t.setSingleLine();
        t.setPadding(0, dp(3), 0, 0);
        cell.addView(t, lp(WRAP, WRAP, 0));
        cell.setOnClickListener(v -> tab(id));
        cell.setSelected(on);
        cell.setContentDescription(name);
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 12)));
        tabs.addView(cell, lp(0, WRAP, 1));
    }

    /** Builds the page again, keeping the scroll position (lists change while searches run). */
    private void refreshPage() {
        if (box == null) return;
        if (getCurrentFocus() instanceof EditText) return; // don't wipe what is being typed
        int y = scroll.getScrollY();
        build();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void build() {
        box.removeAllViews();
        logView = null;
        photoView = null;
        String p = stack.peek();
        if (p.equals("later")) laterPage();
        else if (p.equals("top")) topPage();
        else if (p.equals("topics")) topicsPage();
        else if (p.equals("history")) historyPage();
        else if (p.equals("foryou")) listPage(nyt.forYou(), VistaMediaService.LIST_FORYOU, "Unheard articles from Most read, your topics and authors. Topics you listen to most come first.");
        else if (p.startsWith("topic:")) topicPage(p.substring(6));
        else if (p.equals("authors")) authorsPage();
        else if (p.startsWith("author:")) { String n = p.substring(7); listPage(nyt.authorList(n), VistaMediaService.LIST_AUTHOR + n, null); }
        else if (p.equals("search")) searchPage();
        else if (p.equals("settings")) settingsPage();
    }

    // ---------- Pull down to search again ----------

    /** What pulling down does on this page (null: nothing), and what to call it. */
    private Runnable pullAction() {
        String p = stack.peek();
        if (p == null) return null;
        if (nyt.isSearching()) return () -> Toast.makeText(this, "Already searching, one moment", Toast.LENGTH_SHORT).show();
        if (p.equals("later")) return nyt.saved().isEmpty() ? null : this::refreshSaved;
        if (p.equals("top")) return () -> search(null, true);
        if (p.equals("topics") || p.equals("foryou")) return () -> search(null, false);
        if (p.startsWith("topic:")) { String k = p.substring(6); return () -> search(k, false); }
        if (p.equals("authors") || p.startsWith("author:")) return nyt.followed().isEmpty() ? null : this::searchAuthors;
        return null;
    }

    private String pullName() {
        String p = stack.peek();
        if ("later".equals(p)) return "refresh titles and summaries";
        if ("top".equals(p)) return "search Most read again";
        if ("topics".equals(p) || "foryou".equals(p)) return "search all topics";
        if (p != null && p.startsWith("topic:")) return "search " + Nyt.topicName(p.substring(6));
        return "search your authors";
    }

    /** The page's scroll view; at the top, pulling it down past the line and letting go runs pullAction(). */
    private final class Pull extends ScrollView {
        private float y0, pull;
        private boolean pulling;

        Pull() { super(MainActivity.this); }

        private boolean starts(android.view.MotionEvent e) {
            return getScrollY() == 0 && e.getRawY() - y0 > dp(12) && pullAction() != null;
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { y0 = e.getRawY(); pulling = false; }
            else if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE && !pulling && starts(e)) { pulling = true; return true; }
            return pulling || super.onInterceptTouchEvent(e);
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            int act = e.getActionMasked();
            if (act == android.view.MotionEvent.ACTION_DOWN) { y0 = e.getRawY(); pulling = false; }
            if (!pulling) {
                if (act == android.view.MotionEvent.ACTION_MOVE && starts(e)) pulling = true;
                else return super.onTouchEvent(e);
            }
            if (act == android.view.MotionEvent.ACTION_MOVE) {
                pull = Math.max(0, (e.getRawY() - y0 - dp(12)) * 0.5f);
                pull = Math.min(pull, dp(PULL_DP) * 1.6f);
                setTranslationY(pull);
                boolean ready = pull >= dp(PULL_DP);
                pullText.setText(nyt.isSearching() ? "Already searching…" : (ready ? "↑ Let go to " : "↓ Pull to ") + pullName());
                pullText.setTextColor(ready ? ACCENT : DIM);
                pullText.setAlpha(Math.min(1f, pull / dp(PULL_DP)));
            } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                Runnable run = act == android.view.MotionEvent.ACTION_UP && pull >= dp(PULL_DP) ? pullAction() : null;
                pulling = false;
                pull = 0;
                animate().translationY(0).setDuration(180).start();
                pullText.animate().alpha(0).setDuration(180).start();
                if (run != null) { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); run.run(); }
            }
            return true;
        }
    }

    // ---------- Pages ----------

    private void laterPage() {
        List<Nyt.Article> saved = nyt.saved();
        addMixCard();
        if (saved.isEmpty()) {
            box.addView(note("Nothing saved yet. In the NYT app, tap Share › NYT Player on an article, or swipe an article right on any list here."));
            return;
        }
        int onPhone = 0, unknown = 0;
        long left = 0;
        for (Nyt.Article a : saved) {
            if (Offline.local(this, a.url) != null) onPhone++;
            if (nyt.heard(a.url)) continue;
            long d = nyt.duration(a.url);
            if (d <= 0) unknown++; else left += Math.max(0, d - nyt.position(a.url));
        }
        // "5 articles · 1 h 10 min", the length still to hear (+ if some lengths aren't known yet)
        LinearLayout head = box(true);
        head.setPadding(dp(4), dp(12), dp(4), dp(4));
        TextView big = text(count(saved.size()) + (left > 0 ? " · " + duration(left / 1000) + (unknown > 0 ? "+" : "") : ""), 17, TEXT);
        big.setTypeface(BOLD);
        head.addView(big);
        String sub = nyt.isRefreshing() ? "Refreshing titles and summaries…"
                : (onPhone > 0 ? onPhone + " on your phone · " : "") + "plays on to the next one";
        head.addView(note(sub + "\nTap to play · hold for more · swipe left to remove · pull down to refresh"));
        box.addView(head);
        for (Nyt.Article a : saved) addRow(articleRow(a, VistaMediaService.LIST_SAVED, false));
    }

    /** "Play my morning mix": what you stopped halfway, then ListenList, as long as your drive, then the headlines. */
    private void addMixCard() {
        List<Nyt.Article> mix = nyt.morningMix();
        if (mix.isEmpty() && !nyt.mixHeadlines()) return;
        LinearLayout c = box(true);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(skin.fill, 24), null));
        TextView t = text("My morning mix", 14, Color.WHITE);
        t.setTypeface(BOLD);
        c.addView(t);
        long ms = nyt.mixLength(mix);
        // the answer in large figures: how many articles
        String n = mix.isEmpty() ? "Headlines" : String.valueOf(mix.size()), unit = mix.isEmpty() ? "" : mix.size() == 1 ? " article" : " articles";
        android.text.SpannableString figure = new android.text.SpannableString(n + unit);
        if (!unit.isEmpty()) figure.setSpan(new android.text.style.RelativeSizeSpan(0.36f), n.length(), figure.length(), 0);
        TextView big = text("", mix.isEmpty() ? 44 : 72, Color.WHITE);
        big.setText(figure);
        big.setTypeface(skin.number());
        big.setLetterSpacing(-0.02f);
        big.setIncludeFontPadding(false);
        big.setPadding(0, dp(6), 0, dp(2));
        c.addView(big);
        String what = mix.isEmpty() ? "ListenList is empty, so only the headlines"
                : duration(ms / 1000) + (nyt.mixHeadlines() ? ", then the headlines" : ", ready to play");
        TextView st = text(what, 15, Color.WHITE);
        st.setTypeface(BOLD);
        c.addView(st);
        if (!mix.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < Math.min(3, mix.size()); i++) b.append(i == 0 ? "" : "\n").append(i == 0 && "Continue".equals(mix.get(0).note) ? "Continue: " : "").append(mix.get(i).title);
            if (mix.size() > 3) b.append("\nand ").append(mix.size() - 3).append(" more");
            TextView list = text(b.toString(), 14, 0xE6FFFFFF);
            list.setTypeface(Typeface.SERIF);
            list.setMaxLines(5);
            list.setEllipsize(TextUtils.TruncateAt.END);
            list.setLineSpacing(0, 1.12f);
            list.setPadding(0, dp(8), 0, 0);
            c.addView(list);
        }
        TextView play = skin.button("Play my mix", Color.WHITE, skin.dark ? 0xFF23262C : skin.fill, v -> playMix());
        play.setContentDescription("Play my morning mix");
        LinearLayout.LayoutParams bp = lp(MATCH, WRAP, 0);
        bp.topMargin = dp(14);
        c.addView(play, bp);
        LinearLayout.LayoutParams p = lp(MATCH, WRAP, 0);
        p.topMargin = dp(4);
        box.addView(c, p);
    }

    private void playMix() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        if (controller == null) { Toast.makeText(this, "The player is still starting. Tap again in a moment.", Toast.LENGTH_SHORT).show(); return; }
        controller.getTransportControls().playFromMediaId(VistaMediaService.MIX, null);
    }

    private void topPage() {
        List<Nyt.Article> top = nyt.top5();
        long t = nyt.top5Time();
        boolean busy = nyt.isSearching(), mine = nyt.isSearchingTop();
        long checked = nyt.top5Checked();
        String why = nyt.top5Why();
        String line = mine ? "Searching, about two minutes…" : t == 0 && checked == 0 ? "Not searched yet"
                : checked > t + 60_000 && !why.isEmpty() ? "Checked " + when(checked) + ": " + why + ". List from " + when(t)
                : top.size() + " with audio · found " + when(t);
        topLine(line + (mine ? "" : " · pull down to search again"), null);
        if (top.isEmpty() && !mine) box.addView(note("Pull down to find the most read articles that can be read aloud."));
        // newest first, under Today / Yesterday / This week / Earlier
        List<Nyt.Article> sorted = new java.util.ArrayList<>(top);
        sorted.sort((x, y) -> Long.compare(nyt.published(y.url), nyt.published(x.url)));
        String last = null;
        for (Nyt.Article a : sorted) {
            String d = dayName(nyt.published(a.url));
            if (!d.equals(last)) { box.addView(dayHeader(d)); last = d; }
            addRow(articleRow(a, VistaMediaService.LIST_TOP, true));
        }
    }

    private void topicsPage() {
        boolean busy = nyt.isSearching();
        String now = nyt.searchingTopic();
        topLine(now != null ? "Searching " + Nyt.topicName(now) + "…" : TopJob.statusLine(this) + " · pull down to search all", null);
        List<View> tiles = new java.util.ArrayList<>();
        List<Nyt.Article> fy = nyt.forYou();
        tiles.add(tile("Top 10 for you", R.drawable.ic_l_star, 0xFFE0A526, fy.size(), false, photoOf(fy), v -> go("foryou")));
        for (int i = 0; i < Nyt.TOPICS.length; i++) {
            String key = Nyt.TOPICS[i][0];
            int fresh = 0;
            List<Nyt.Article> l = nyt.topic(key);
            for (Nyt.Article a : l) if (!nyt.heard(a.url)) fresh++;
            tiles.add(tile(Nyt.TOPICS[i][1], R.drawable.ic_l_tag, TILE[i % TILE.length], fresh, key.equals(now), photoOf(l), v -> go("topic:" + key)));
        }
        int authorsNew = 0;
        List<Nyt.Article> byAuthors = new java.util.ArrayList<>();
        for (String n : nyt.followed()) for (Nyt.Article a : nyt.authorList(n)) { byAuthors.add(a); if (!nyt.heard(a.url)) authorsNew++; }
        byAuthors.sort((x, y) -> Long.compare(nyt.published(y.url), nyt.published(x.url)));
        tiles.add(tile("Authors", R.drawable.ic_l_person, 0xFF8E6BD6, authorsNew, nyt.isSearchingAuthors(), photoOf(byAuthors), v -> go("authors")));
        for (int i = 0; i < tiles.size(); i += 3) { // three across
            LinearLayout r = box(false);
            for (int j = i; j < i + 3; j++) {
                LinearLayout.LayoutParams p = lp(0, dp(104), 1);
                p.setMargins(dp(4), dp(4), dp(4), dp(4));
                r.addView(j < tiles.size() ? tiles.get(j) : new View(this), p);
            }
            box.addView(r, MATCH, WRAP);
        }
    }

    /** The photo of the first unheard article in a list that has one (else of any), or null. */
    private String photoOf(List<Nyt.Article> l) {
        String any = null;
        for (Nyt.Article a : l) {
            String img = nyt.image(a.url);
            if (img == null) continue;
            if (!nyt.heard(a.url)) return img;
            if (any == null) any = img;
        }
        return any;
    }

    /** A coloured tile: the newest article's photo under the topic's colour, icon, name and how many articles you haven't heard. */
    private View tile(String name, int icon, int color, int fresh, boolean searching, String photo, View.OnClickListener click) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(color, 20));
        f.setClipToOutline(true);
        if (photo != null) {
            ImageView pic = new ImageView(this);
            pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            f.addView(pic, MATCH, MATCH);
            View tint = new View(this); // the topic's colour over the photo, stronger at the bottom for the name
            tint.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                    (color & 0x00FFFFFF) | 0x8C000000, (color & 0x00FFFFFF) | 0xB3000000, (color & 0x00FFFFFF) | 0xF0000000}));
            f.addView(tint, MATCH, MATCH);
            loadImage(photo, dp(120), b -> { if (b != null) pic.setImageBitmap(b); });
        }
        f.setForeground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, round(0xFFFFFFFF, 20)));
        f.setOnClickListener(click);
        f.setContentDescription(name + ", " + (fresh == 0 ? "nothing new" : fresh + " new"));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(Color.argb(220, 255, 255, 255)));
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.START);
        ip.setMargins(dp(10), dp(10), 0, 0);
        f.addView(i, ip);
        TextView badge = text(searching ? "…" : String.valueOf(fresh), 12, searching || fresh > 0 ? color : Color.argb(170, 255, 255, 255));
        badge.setTypeface(BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(dp(24));
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        badge.setBackground(round(searching || fresh > 0 ? Color.WHITE : Color.argb(50, 0, 0, 0), 11));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
        bp.setMargins(0, dp(9), dp(9), 0);
        f.addView(badge, bp);
        TextView t = text(name, 15, Color.WHITE);
        t.setTypeface(BOLD);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setLineSpacing(0, 1.05f);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        tp.setMargins(dp(10), 0, dp(8), dp(10));
        f.addView(t, tp);
        return f;
    }

    private void topicPage(String key) {
        List<Nyt.Article> list = nyt.topic(key);
        long t = nyt.topicTime(key);
        boolean busy = nyt.isSearching(), mine = key.equals(nyt.searchingTopic());
        topLine(mine ? "Searching…" : (t == 0 ? "Not searched yet" : list.size() + " with audio · found " + when(t)) + " · pull down to search", null);
        if (list.isEmpty() && !mine) box.addView(note("Nothing yet. Pull down to search."));
        for (Nyt.Article a : list) addRow(articleRow(a, VistaMediaService.LIST_TOPIC + key, true));
    }

    private void listPage(List<Nyt.Article> list, String from, String intro) {
        if (intro != null) box.addView(note(intro));
        if (list.isEmpty()) box.addView(note("Nothing here yet. The lists fill at 4:00 and 13:00, or pull down to search now."));
        for (Nyt.Article a : list) addRow(articleRow(a, from, true));
    }

    private void historyPage() {
        addRecap();
        List<Nyt.Played> hist = nyt.history();
        if (hist.isEmpty()) { box.addView(note("Nothing played this week yet.")); return; }
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US), dhm = new SimpleDateFormat("EEE HH:mm", Locale.US);
        String last = null;
        for (Nyt.Played p : hist) {
            String d = dayName(p.when);
            if (!d.equals(last)) { box.addView(dayHeader(d)); last = d; }
            View r = articleRow(new Nyt.Article(p.title, p.url, null), VistaMediaService.LIST_HIST, false,
                    (d.equals("Today") || d.equals("Yesterday") ? hm : dhm).format(new Date(p.when)));
            addRow(r);
        }
    }

    /** Your week: listening time per topic and author (this also shapes Top 10 for you). */
    private void addRecap() {
        Nyt.Recap r = nyt.recap(0);
        Nyt.Recap last = nyt.recap(1);
        LinearLayout c = card("Your week", r.totalSec < 60 ? "Nothing listened yet this week"
                : duration(r.totalSec) + " · " + count(r.heard) + " finished");
        if (!r.topics.isEmpty()) c.addView(note("Topics: " + join(r.topics, 4)));
        if (!r.authors.isEmpty()) c.addView(note("Authors: " + join(r.authors, 3)));
        if (last.totalSec >= 60) c.addView(note("Last week: " + duration(last.totalSec) + (last.topics.isEmpty() ? "" : ", most " + last.topics.get(0)[0])));
        box.addView(c);
    }

    private void authorsPage() {
        List<String> follow = nyt.followed();
        long when = nyt.authorsTime();
        boolean busy = nyt.isSearching(), mine = nyt.isSearchingAuthors();
        topLine(mine ? "Searching…" : follow.isEmpty() ? "Pick columnists to get their new pieces"
                        : follow.size() + (follow.size() == 1 ? " author" : " authors") + (when == 0 ? "" : " · " + when(when)),
                null);
        for (String n : follow) {
            List<Nyt.Article> list = nyt.authorList(n);
            int fresh = 0;
            for (Nyt.Article a : list) if (!nyt.heard(a.url)) fresh++;
            LinearLayout r = box(false);
            r.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout col = box(true);
            TextView t = text(n, 16, TEXT);
            t.setTypeface(BOLD);
            col.addView(t);
            col.addView(text(when == 0 ? "Not searched yet" : list.isEmpty() ? "No recent pieces with audio" : count(list.size()) + (fresh > 0 ? " · " + fresh + " new" : ""), 13, DIM));
            r.addView(col, lp(0, WRAP, 1));
            ImageView chev = new ImageView(this);
            chev.setImageResource(R.drawable.ic_down);
            chev.setRotation(-90);
            chev.setImageTintList(ColorStateList.valueOf(DIM));
            r.addView(chev, dp(24), dp(24));
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, new ColorDrawable(Color.WHITE)));
            r.setOnClickListener(v -> go("author:" + n));
            addRow(r);
        }
        LinearLayout c = card(chooseAuthors ? "Choose authors" : "Follow someone new", null);
        c.setOnClickListener(v -> { chooseAuthors = !chooseAuthors; refreshPage(); });
        if (!chooseAuthors) c.addView(note("Tap to follow or unfollow columnists."));
        else {
            LinearLayout in = box(false);
            in.setPadding(0, dp(6), 0, dp(4));
            EditText name = field("Name, e.g. Paul Krugman");
            in.addView(name, lp(0, WRAP, 1));
            in.addView(pill("Follow", true, v -> {
                String t = name.getText().toString().trim();
                if (t.length() < 3) return;
                hideKeyboard(name);
                nyt.follow(t, true);
                nyt.log("Following " + t);
                refreshPage();
            }));
            c.addView(in);
            List<String> seen = nyt.seenAuthors();
            c.addView(note(seen.isEmpty() ? "Authors from the feeds appear here after a search." : "Writing in the feeds lately, most active first:"));
            for (String n : follow) if (!seen.contains(n)) seen.add(0, n);
            int shown = 0;
            for (String n : seen) {
                if (shown++ >= 40) break;
                boolean on = nyt.follows(n);
                LinearLayout r = box(false);
                r.setPadding(0, dp(6), 0, dp(2));
                r.addView(text(n, 15, TEXT), lp(0, WRAP, 1));
                r.addView(pill(on ? "Following" : "Follow", on, v -> {
                    nyt.follow(n, !on);
                    nyt.log((on ? "Unfollowed " : "Following ") + n);
                    refreshPage();
                }));
                c.addView(r);
            }
        }
        box.addView(c);
    }

    /** Search by keyword in the recent articles of all sections. */
    private void searchPage() {
        boolean running = nyt.isSearchingKeyword();
        String q = nyt.searchQuery();
        List<Nyt.Article> res = nyt.searchResults();
        LinearLayout in = box(false);
        in.setPadding(0, dp(4), 0, dp(4));
        EditText f = field("e.g. AI, Netherlands, Krugman");
        f.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        if (q != null) f.setText(q);
        Runnable go = () -> {
            String text = f.getText().toString().trim();
            if (text.isEmpty() || nyt.isSearching()) return;
            hideKeyboard(f);
            new Thread(() -> { nyt.searchKeyword(text, 8); main.post(this::refreshPage); }).start();
            main.postDelayed(this::refreshPage, 300);
        };
        f.setOnEditorActionListener((v, action, ev) -> { go.run(); return true; });
        in.addView(f, lp(0, WRAP, 1));
        in.addView(pill(running ? "Searching…" : "Search", true, nyt.isSearching() ? null : v -> go.run()));
        box.addView(in);
        if (running) box.addView(note(res.size() + " with audio so far · checking the matches one by one"));
        else if (q != null) box.addView(note(res.isEmpty() ? "No recent article with audio found for \"" + q + "\". The search covers the last few days of each section."
                : res.size() + " with audio, of " + nyt.searchMatches() + " recent articles that match"));
        else box.addView(note("Searches the recent articles of all sections for ones with audio."));
        for (Nyt.Article a : res) addRow(articleRow(a, null, true));
    }

    // ---------- Article rows ----------

    /** Rows that follow each other share one card, with a thin line between them. */
    private void addRow(View row) {
        View last = box.getChildCount() == 0 ? null : box.getChildAt(box.getChildCount() - 1);
        LinearLayout c;
        if (last != null && "rows".equals(last.getTag())) {
            c = (LinearLayout) last;
            LinearLayout.LayoutParams p = lp(MATCH, Math.max(1, dp(1) / 2), 0);
            p.leftMargin = p.rightMargin = dp(14);
            c.addView(rule(), p);
        } else {
            c = box(true);
            c.setTag("rows");
            c.setBackground(round(CARD, 20));
            c.setClipToOutline(true);
            LinearLayout.LayoutParams p = lp(MATCH, WRAP, 0);
            p.topMargin = dp(8);
            box.addView(c, p);
        }
        c.addView(row);
    }

    private View articleRow(Nyt.Article a, String list, boolean withSummary) { return articleRow(a, list, withSummary, null); }

    /**
     * One article: its photo, the title, a line with small icons (on the phone, heard, how far you got),
     * the length, section and author, optionally a two-line summary, and a round play button.
     * Tap to play (or open the player when it is playing), hold for more, swipe to add or hide.
     */
    private View articleRow(Nyt.Article a, String list, boolean withSummary, String lead) {
        boolean heard = nyt.heard(a.url);
        boolean current = a.url.equals(nowUrl());
        Swipe r = new Swipe();
        r.setGravity(Gravity.TOP);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (VistaMediaService.LIST_SAVED.equals(list)) {
            r.labels("Remove", null);
            r.onSwipe = dir -> { if (dir < 0) removeFromList(a); };
        } else {
            r.labels("Hide", nyt.isSaved(a.url) ? null : "ListenList");
            r.onSwipe = dir -> { if (dir > 0) addToList(a); else hide(a); };
        }
        View th = thumb(a.url, 64);
        LinearLayout.LayoutParams tp = lp(dp(64), dp(64), 0);
        tp.rightMargin = dp(12);
        tp.topMargin = dp(2);
        r.addView(th, tp);
        LinearLayout col = box(true);
        TextView t = text(a.title, 17, TEXT);
        t.setTypeface(SERIF_BOLD); // headlines stay in a serif, as in the newspaper
        t.setLineSpacing(0, 1.08f);
        t.setMaxLines(3);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        LinearLayout line = box(false);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(4), 0, 0);
        String len = statusIcons(line, a.url);
        StringBuilder meta = new StringBuilder();
        if (lead != null) meta.append(lead);
        for (String part : new String[]{len, section(a.url), author(a)}) {
            if (part == null || part.isEmpty()) continue;
            if (meta.length() > 0) meta.append(" · ");
            meta.append(part);
        }
        if (meta.length() > 0) {
            TextView m = text(meta.toString(), 13, DIM);
            m.setSingleLine();
            m.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(m, lp(0, WRAP, 1));
        }
        if (line.getChildCount() > 0) col.addView(line);
        if (withSummary) {
            String s = summary(a);
            if (!s.isEmpty()) {
                TextView st = text(s, 13, DIM);
                st.setMaxLines(2);
                st.setEllipsize(TextUtils.TruncateAt.END);
                st.setLineSpacing(0, 1.08f);
                st.setPadding(0, dp(4), 0, 0);
                col.addView(st);
            }
        }
        if (heard && !current) { col.setAlpha(0.55f); th.setAlpha(0.55f); }
        r.addView(col, lp(0, WRAP, 1));
        ImageButton play = icon(current && isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play,
                (current && isPlaying() ? "Pause " : "Play ") + a.title, 44, 11, v -> playOrToggle(a, list));
        play.setImageTintList(ColorStateList.valueOf(current ? ON : TEXT));
        play.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(current ? ACCENT : skin.track, 22), null));
        LinearLayout.LayoutParams pp = lp(dp(44), dp(44), 0);
        pp.leftMargin = dp(8);
        pp.topMargin = dp(10);
        r.addView(play, pp);
        r.setOnClickListener(v -> { if (current) sheet.open(true); else play(a, list); });
        r.setOnLongClickListener(v -> { menu(v, a, list); return true; });
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), current ? new ColorDrawable(skin.soft) : null, new ColorDrawable(Color.WHITE)));
        r.setContentDescription(a.title + ". Tap to play, hold for more.");
        return r;
    }

    /** The NYT section of an article, from its link (…/2026/12/21/world/europe/…): "Europe", "Magazine". */
    static String section(String url) {
        if (url == null) return "";
        Matcher m = Pattern.compile("nytimes\\.com/(?:interactive/)?\\d{4}/\\d{2}/\\d{2}/([a-z-]+)/(?:([a-z-]+)/)?").matcher(url);
        if (!m.find()) return "";
        String a = m.group(1), b = m.group(2);
        if (b != null && (a.equals("world") || a.equals("us") || a.equals("business") || a.equals("arts") || a.equals("style"))) a = b;
        switch (a) {
            case "technology": case "personaltech": return "Tech";
            case "upshot": return "The Upshot";
            case "us": return "U.S.";
            case "nyregion": return "New York";
            case "dealbook": return "DealBook";
            case "realestate": return "Real Estate";
            case "middleeast": return "Middle East";
            case "t-magazine": return "T Magazine";
            default:
                String n = a.replace('-', ' ');
                return Character.toUpperCase(n.charAt(0)) + n.substring(1);
        }
    }

    /** The author, from the feed or the article page, shortened to the first name if there are several. */
    private String author(Nyt.Article a) {
        String by = a.author;
        if (by == null || by.trim().isEmpty()) { String[] ab = nyt.about(a.url); by = ab != null ? ab[0] : null; }
        if (by == null) return "";
        by = by.replaceFirst("(?i)^by\\s+", "").trim();
        String[] names = by.split("\\s*(?:,|\\band\\b)\\s*");
        return names.length > 1 && !names[0].isEmpty() ? names[0] + " +" + (names.length - 1) : by;
    }

    // ---------- Swipes: right adds to ListenList, left hides for good (Undo for a few seconds) ----------

    private void addToList(Nyt.Article a) {
        nyt.add(a.url, a.title);
        Toast.makeText(this, "Added to ListenList", Toast.LENGTH_SHORT).show();
        refreshPage();
    }

    private void hide(Nyt.Article a) {
        nyt.setGone(a.url, true);
        refreshPage();
        undo("Hidden: " + a.title, () -> { nyt.setGone(a.url, false); refreshPage(); });
    }

    private void removeFromList(Nyt.Article a) {
        List<Nyt.Article> before = nyt.saved();
        nyt.remove(a.url);
        refreshPage();
        undo("Removed: " + a.title, () -> { // put it back in its place
            for (int i = before.size() - 1; i >= 0; i--) { Nyt.Article x = before.get(i); if (!nyt.isSaved(x.url) || x.url.equals(a.url)) nyt.add(x.url, x.title); }
            refreshPage();
        });
    }

    private TextView undoBar;
    private Runnable undoAction;
    private final Runnable undoHide = () -> { undoAction = null; if (undoBar != null) undoBar.setVisibility(View.GONE); };

    /** A bar over the bottom of the list for five seconds: tap it to take the last swipe back. */
    private void undo(String what, Runnable action) {
        if (undoBar == null) {
            undoBar = text("", 15, skin.bg);
            undoBar.setTypeface(BOLD);
            undoBar.setGravity(Gravity.CENTER_VERTICAL);
            undoBar.setSingleLine();
            undoBar.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            undoBar.setPadding(dp(18), 0, dp(18), 0);
            undoBar.setMinHeight(dp(48));
            undoBar.setBackground(round(TEXT, 14));
            undoBar.setElevation(dp(6));
            undoBar.setOnClickListener(v -> { Runnable a = undoAction; undoHide.run(); if (a != null) a.run(); });
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            p.bottomMargin = dp(150);
            p.leftMargin = p.rightMargin = dp(16);
            root.addView(undoBar, p);
        }
        undoAction = action;
        undoBar.setText(what + "  ·  UNDO");
        undoBar.setVisibility(View.VISIBLE);
        undoBar.bringToFront();
        main.removeCallbacks(undoHide);
        main.postDelayed(undoHide, 5000);
    }

    /** A list row that can be swiped sideways. While it moves, a coloured label behind it says what letting go will do. */
    private final class Swipe extends LinearLayout {
        /** Called with -1 for a swipe to the left, 1 for one to the right. */
        java.util.function.IntConsumer onSwipe;
        private String leftLabel, rightLabel; // null: that direction does nothing
        private float x0, y0, shift;
        private boolean sliding;
        private final Paint fill = new Paint(), ink = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swipe() {
            super(MainActivity.this);
            setOrientation(HORIZONTAL);
            ink.setTextSize(dp(15));
            ink.setTypeface(BOLD);
        }

        void labels(String left, String right) { leftLabel = left; rightLabel = right; }

        private void shift(float dx) {
            if (dx > 0 && rightLabel == null || dx < 0 && leftLabel == null) dx = 0;
            shift = dx;
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).setTranslationX(dx);
            invalidate();
        }

        @Override protected void dispatchDraw(Canvas c) {
            if (shift != 0) {
                boolean right = shift > 0;
                fill.setColor(right ? ACCENT : 0xFFB3261E);
                ink.setColor(right ? ON : Color.WHITE);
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

        private boolean sideways(android.view.MotionEvent e) {
            float dx = Math.abs(e.getRawX() - x0);
            return dx > dp(16) && dx > 2 * Math.abs(e.getRawY() - y0);
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (onSwipe == null) return false;
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { x0 = e.getRawX(); y0 = e.getRawY(); sliding = false; return false; }
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE && sideways(e)) {
                sliding = true;
                cancelLongPress();
                setPressed(false);
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            return false;
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (!sliding) {
                if (onSwipe != null && e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { x0 = e.getRawX(); y0 = e.getRawY(); }
                if (onSwipe != null && e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE && sideways(e)) {
                    sliding = true;
                    cancelLongPress();
                    setPressed(false);
                    getParent().requestDisallowInterceptTouchEvent(true);
                } else return super.onTouchEvent(e);
            }
            float dx = e.getRawX() - x0;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE:
                    shift(dx);
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    sliding = false;
                    if (Math.abs(shift) > getWidth() / 3f && e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                        java.util.function.IntConsumer r = onSwipe;
                        int dir = shift < 0 ? -1 : 1;
                        settle(dir * getWidth(), () -> { shift(0); r.accept(dir); });
                    } else {
                        settle(0, null);
                    }
                    break;
                default:
            }
            return true;
        }
    }

    /** ⬇ saved on the phone · ✓ heard · ◔ how far you got; returns the length ("9 min", "4 min left") or "". */
    private String statusIcons(LinearLayout line, String url) {
        long d = nyt.duration(url), p = nyt.position(url);
        boolean heard = nyt.heard(url);
        if (Offline.local(this, url) != null) line.addView(small(R.drawable.ic_on_phone, ACCENT, "On your phone"));
        if (heard) line.addView(small(R.drawable.ic_heard, OK, "Heard"));
        else if (p > 5000) {
            Pie pie = new Pie(this, d > 0 ? Math.min(1f, p / (float) d) : 0.5f);
            pie.setContentDescription("Started");
            LinearLayout.LayoutParams lp = lp(dp(14), dp(14), 0);
            lp.rightMargin = dp(6);
            line.addView(pie, lp);
        }
        return d <= 0 ? "" : !heard && p > 5000 ? minutes(d - p) + " left" : minutes(d);
    }

    private ImageView small(int res, int color, String desc) {
        ImageView i = new ImageView(this);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(color));
        i.setContentDescription(desc);
        LinearLayout.LayoutParams lp = lp(dp(15), dp(15), 0);
        lp.rightMargin = dp(6);
        i.setLayoutParams(lp);
        return i;
    }

    /** A small filled circle sector: how much of the article you heard. */
    private final class Pie extends View {
        private final float part;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Pie(Context c, float part) { super(c); this.part = part; }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), s = w / 10f;
            RectF o = new RectF(s, s, w - s, getHeight() - s);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s);
            paint.setColor(ACCENT);
            c.drawOval(o, paint);
            paint.setStyle(Paint.Style.FILL);
            c.drawArc(o, -90, 360 * part, true, paint);
        }
    }

    private void menu(View anchor, Nyt.Article a, String list) {
        PopupMenu m = new PopupMenu(this, anchor);
        boolean saved = nyt.isSaved(a.url);
        m.getMenu().add(0, 1, 0, saved ? "Remove from ListenList" : "Add to ListenList");
        m.getMenu().add(0, 2, 0, "Discuss with Claude");
        m.getMenu().add(0, 3, 0, "Read the article");
        if (!VistaMediaService.LIST_SAVED.equals(list) && !VistaMediaService.LIST_HIST.equals(list)) m.getMenu().add(0, 4, 0, "Hide for good");
        m.setOnMenuItemClickListener(it -> {
            if (it.getItemId() == 4) hide(a);
            else if (it.getItemId() == 1) {
                if (saved) nyt.remove(a.url); else nyt.add(a.url, a.title);
                Toast.makeText(this, saved ? "Removed from ListenList" : "Added to ListenList", Toast.LENGTH_SHORT).show();
                refreshPage();
            } else if (it.getItemId() == 2) discuss(a.title, a.url);
            else openLink(a.url);
            return true;
        });
        m.show();
    }

    private String summary(Nyt.Article a) {
        String s = a.summary;
        if (s == null || s.trim().isEmpty()) { String[] ab = nyt.about(a.url); s = ab != null ? ab[1] : null; }
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    // ---------- Playing (through the same player as the car) ----------

    private String nowUrl() {
        if (controller == null || controller.getMetadata() == null || controller.getPlaybackState() == null) return null;
        String id = controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        int st = controller.getPlaybackState().getState();
        if (id == null || st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE) return null;
        if (id.startsWith(VistaMediaService.HEAD)) return id.substring(VistaMediaService.HEAD.length()); // a headline being read out
        if (!id.startsWith(VistaMediaService.OPEN)) return null;
        return id.substring(VistaMediaService.OPEN.length());
    }

    private int state() { return controller == null || controller.getPlaybackState() == null ? PlaybackState.STATE_NONE : controller.getPlaybackState().getState(); }
    private boolean isPlaying() { return state() == PlaybackState.STATE_PLAYING; }
    private boolean isLoading() { int s = state(); return s == PlaybackState.STATE_BUFFERING || s == PlaybackState.STATE_CONNECTING; }

    private void playerChanged() {
        mini.update();
        sheet.update();
        String now = nowUrl() + "/" + isPlaying();
        if (!now.equals(shownNow)) { shownNow = now; refreshPage(); } // the play buttons and the highlighted row
    }

    private void play(Nyt.Article a, String list) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        if (controller == null) {
            Toast.makeText(this, "The player is still starting. Tap again in a moment.", Toast.LENGTH_SHORT).show();
            return;
        }
        Bundle ex = new Bundle();
        ex.putString("title", a.title);
        ex.putString("list", list);
        controller.getTransportControls().playFromMediaId(VistaMediaService.OPEN + a.url, ex);
    }

    private void playOrToggle(Nyt.Article a, String list) {
        if (a.url.equals(nowUrl())) toggle(); else play(a, list);
    }

    private void toggle() {
        if (controller == null) return;
        if (isPlaying()) controller.getTransportControls().pause(); else controller.getTransportControls().play();
    }

    private long position() {
        if (controller == null || controller.getPlaybackState() == null) return 0;
        PlaybackState ps = controller.getPlaybackState();
        long pos = ps.getPosition();
        if (pos < 0) return 0;
        if (ps.getState() == PlaybackState.STATE_PLAYING)
            pos += (long) ((android.os.SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime()) * ps.getPlaybackSpeed());
        return pos;
    }

    private long durationNow() {
        return controller == null || controller.getMetadata() == null ? 0 : controller.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
    }

    /** The article's photo, or else the aerial photo of where you are. Calls back on the main thread. */
    private void artFor(String url, int maxPx, java.util.function.Consumer<Bitmap> done) {
        String img = url == null ? null : nyt.image(url);
        java.util.function.Consumer<Bitmap> orAerial = b -> {
            if (b != null) { done.accept(b); return; }
            Vista.Shown s = vista.shown();
            done.accept(s == null ? null : s.bitmap);
        };
        if (img == null) orAerial.accept(null); else loadImage(img, maxPx, orAerial);
    }

    /**
     * A photo from the web, scaled down to about maxPx, kept on disk and in memory. Calls back on the
     * main thread with null if it can't be loaded; at once (same call) when it is in memory.
     */
    private void loadImage(String img, int maxPx, java.util.function.Consumer<Bitmap> done) {
        String key = img + "@" + maxPx;
        Bitmap hit = images.get(key);
        if (hit != null) { done.accept(hit); return; }
        imgIo.execute(() -> {
            Bitmap b = null;
            try {
                File dir = new File(getCacheDir(), "art");
                dir.mkdirs();
                File f = new File(dir, Integer.toHexString(img.hashCode()) + ".img");
                if (!f.exists()) {
                    byte[] bytes = Vista.download(img, 6_000_000);
                    File tmp = new File(dir, f.getName() + ".part");
                    java.nio.file.Files.write(tmp.toPath(), bytes);
                    if (!tmp.renameTo(f)) tmp.delete();
                }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                int sample = 1;
                while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                b = BitmapFactory.decodeFile(f.getPath(), o);
                if (b == null) f.delete(); // not a picture: try again another time
            } catch (Exception e) {
                nyt.log("  article photo not loaded: " + e.getMessage());
            }
            Bitmap got = b;
            main.post(() -> {
                if (got != null) images.put(key, got);
                done.accept(got);
            });
        });
    }

    /** A rounded square with the article's photo, or the first letter of its section while there is none. */
    private View thumb(String url, int sizeDp) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(skin.track, 14));
        f.setClipToOutline(true);
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        String sec = section(url);
        TextView letter = text(sec.isEmpty() ? "N" : sec.substring(0, 1), Math.round(sizeDp / 2.4f), DIM);
        letter.setTypeface(SERIF_BOLD);
        letter.setGravity(Gravity.CENTER);
        f.addView(letter, MATCH, MATCH);
        String img = nyt.image(url);
        if (img != null) {
            ImageView i = new ImageView(this);
            i.setScaleType(ImageView.ScaleType.CENTER_CROP);
            f.addView(i, MATCH, MATCH);
            loadImage(img, dp(sizeDp), b -> { if (b != null) { i.setImageBitmap(b); letter.setVisibility(View.GONE); } });
        }
        return f;
    }

    /** A small play/pause bar above the tabs; tap it for the full player. */
    private final class Mini {
        final LinearLayout view = box(true);
        final ProgressBar bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
        final ImageView art = new ImageView(MainActivity.this);
        final TextView title = text("", 15, TEXT), sub = text("", 12, DIM);
        final ImageButton play;
        String artFor = "";

        Mini() {
            view.setBackgroundColor(BAR);
            bar.setMax(1000);
            bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
            view.addView(bar, MATCH, dp(3));
            LinearLayout r = box(false);
            r.setPadding(dp(12), dp(8), dp(4), dp(8));
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackground(round(skin.track, 12));
            art.setClipToOutline(true);
            r.addView(art, dp(44), dp(44));
            LinearLayout col = box(true);
            col.setPadding(dp(12), 0, dp(4), 0);
            title.setTypeface(BOLD);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            sub.setSingleLine();
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(title);
            col.addView(sub);
            r.addView(col, lp(0, WRAP, 1));
            r.addView(skip(R.drawable.ic_rew15, "15", "Back 15 seconds", 44, v -> { if (controller != null) controller.getTransportControls().rewind(); }));
            play = icon(R.drawable.ic_play, "Play", 48, 10, v -> toggle());
            r.addView(play);
            r.addView(skip(R.drawable.ic_ff30, "30", "Forward 30 seconds", 44, v -> { if (controller != null) controller.getTransportControls().fastForward(); }));
            r.setOnClickListener(v -> sheet.open(true));
            r.setContentDescription("Open the player");
            view.addView(r);
            view.setVisibility(View.GONE);
        }

        void update() {
            String url = nowUrl();
            view.setVisibility(url == null ? View.GONE : View.VISIBLE);
            if (url == null) return;
            MediaMetadata m = controller.getMetadata();
            title.setText(m.getString(MediaMetadata.METADATA_KEY_TITLE));
            sub.setText(isLoading() ? "Loading…" : state() == PlaybackState.STATE_ERROR && controller.getPlaybackState().getErrorMessage() != null
                    ? controller.getPlaybackState().getErrorMessage() : m.getString(MediaMetadata.METADATA_KEY_ARTIST));
            play.setImageResource(isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
            play.setContentDescription(isPlaying() ? "Pause" : "Play");
            String key = url + (nyt.image(url) != null) + (vista.shown() != null ? vista.shown().version : 0);
            if (!key.equals(artFor)) { artFor = key; artFor(url, dp(88), b -> { if (url.equals(nowUrl())) art.setImageBitmap(b); }); }
            progress();
        }

        void progress() {
            if (view.getVisibility() != View.VISIBLE) return;
            long d = durationNow();
            bar.setProgress(d > 0 ? (int) (Math.min(position(), d) * 1000 / d) : 0);
        }
    }

    /** An icon with the number of seconds on it, for -15 s and +30 s. */
    private View skip(int res, String secs, String desc, int sizeDp, View.OnClickListener click) {
        FrameLayout f = new FrameLayout(this);
        ImageButton b = icon(res, desc, sizeDp, sizeDp / 6, click);
        f.addView(b, dp(sizeDp), dp(sizeDp));
        TextView n = text(secs, sizeDp >= 60 ? 11 : 8, TEXT);
        n.setTypeface(BOLD);
        n.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER);
        np.topMargin = dp(sizeDp) / 14; // the middle of the circular arrow sits a little low
        n.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        f.addView(n, np);
        return f;
    }

    /** The full player: the article's photo, title, position and the buttons, on a background tinted with the photo's colour. */
    private final class Sheet {
        final LinearLayout view = box(true);
        final ImageView art = new ImageView(MainActivity.this);
        final TextView title = text("", 22, TEXT), sub = text("", 14, DIM), about = text("", 14, TEXT),
                at = text("0:00", 13, DIM), left = text("", 13, DIM);
        final LinearLayout next = box(true);
        String nextFor = "";
        final SeekBar seek = new SeekBar(MainActivity.this);
        final ImageButton play;
        boolean open, dragging;
        String artFor = "";

        Sheet() {
            view.setBackgroundColor(BG);
            view.setVisibility(View.GONE);
            view.setClickable(true); // keep taps from reaching the lists below
            LinearLayout h = box(false);
            h.setPadding(dp(8), dp(6), dp(8), 0);
            h.addView(icon(R.drawable.ic_down, "Close player", 48, 10, v -> close()));
            view.addView(h, MATCH, dp(56));

            FrameLayout mid = new FrameLayout(MainActivity.this) {
                @Override protected void onMeasure(int w, int hh) { // as wide as fits, 4:3, and never taller than the space
                    int width = MeasureSpec.getSize(w) - dp(48), height = MeasureSpec.getSize(hh) - dp(16);
                    int aw = Math.max(dp(80), Math.min(width, height * 4 / 3));
                    art.getLayoutParams().width = aw;
                    art.getLayoutParams().height = aw * 3 / 4;
                    super.onMeasure(w, hh);
                }
            };
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackground(round(skin.track, 20));
            art.setClipToOutline(true);
            art.setElevation(dp(8));
            mid.addView(art, new FrameLayout.LayoutParams(dp(200), dp(150), Gravity.CENTER));
            view.addView(mid, lp(MATCH, 0, 1));

            LinearLayout t = box(true);
            t.setPadding(dp(28), dp(16), dp(28), dp(6));
            title.setTypeface(SERIF_BOLD);
            title.setMaxLines(3);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setLineSpacing(0, 1.08f);
            t.addView(title);
            sub.setMaxLines(2);
            sub.setPadding(0, dp(6), 0, 0);
            t.addView(sub);
            about.setMaxLines(2);
            about.setEllipsize(TextUtils.TruncateAt.END);
            about.setLineSpacing(0, 1.1f);
            about.setPadding(0, dp(8), 0, 0);
            t.addView(about);
            view.addView(t, MATCH, WRAP);

            seek.setMax(10000);
            seek.setProgressTintList(ColorStateList.valueOf(ACCENT));
            seek.setThumbTintList(ColorStateList.valueOf(ACCENT));
            seek.setPadding(dp(28), dp(14), dp(28), dp(14));
            seek.setContentDescription("Position");
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar b, int p, boolean user) { if (user) times(target(p)); }
                @Override public void onStartTrackingTouch(SeekBar b) { dragging = true; }
                @Override public void onStopTrackingTouch(SeekBar b) {
                    dragging = false;
                    if (controller != null && durationNow() > 0) controller.getTransportControls().seekTo(target(b.getProgress()));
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
            b.addView(skip(R.drawable.ic_rew15, "15", "Back 15 seconds", 64, v -> { if (controller != null) controller.getTransportControls().rewind(); }));
            View s1 = new View(MainActivity.this);
            b.addView(s1, dp(28), 1);
            play = icon(R.drawable.ic_play, "Play", 80, 20, v -> toggle());
            play.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44888888), round(ACCENT, 40), null));
            play.setImageTintList(ColorStateList.valueOf(ON));
            b.addView(play, dp(80), dp(80));
            View s2 = new View(MainActivity.this);
            b.addView(s2, dp(28), 1);
            b.addView(skip(R.drawable.ic_ff30, "30", "Forward 30 seconds", 64, v -> { if (controller != null) controller.getTransportControls().fastForward(); }));
            view.addView(b, MATCH, WRAP);

            LinearLayout extra = box(false);
            extra.setGravity(Gravity.CENTER);
            extra.setPadding(dp(12), dp(4), dp(12), dp(20));
            extra.addView(pill("💬 Discuss", false, v -> { String u = nowUrl(); if (u != null) discuss(String.valueOf(title.getText()), u); }));
            extra.addView(pill("Not for me", false, v -> { if (controller != null) controller.getTransportControls().sendCustomAction("notforme", null); }));
            extra.addView(pill("Stop", false, v -> { if (controller != null) controller.getTransportControls().stop(); close(); }));
            view.addView(extra, MATCH, WRAP);

            next.setPadding(dp(20), 0, dp(20), dp(12));
            view.addView(next, MATCH, WRAP);
        }

        /** "Up next": the next three articles of the list that is playing; tap one to play it. */
        private void upNext(String url) {
            List<MediaSession.QueueItem> q = controller == null ? null : controller.getQueue();
            List<MediaSession.QueueItem> after = new java.util.ArrayList<>();
            if (q != null) {
                int pos = -1;
                for (int i = 0; i < q.size(); i++) if ((VistaMediaService.OPEN + url).equals(q.get(i).getDescription().getMediaId())) pos = i;
                for (int i = pos + 1; pos >= 0 && i < q.size() && after.size() < 3; i++) after.add(q.get(i));
            }
            CharSequence qt = controller == null ? null : controller.getQueueTitle();
            StringBuilder key = new StringBuilder(String.valueOf(qt));
            for (MediaSession.QueueItem it : after) key.append('|').append(it.getDescription().getMediaId()).append(it.getQueueId());
            if (key.toString().equals(nextFor)) return;
            nextFor = key.toString();
            next.removeAllViews();
            if (after.isEmpty()) return;
            TextView h = text("Up next" + (qt == null || qt.length() == 0 ? "" : " · " + qt), 15, TEXT);
            h.setTypeface(BOLD);
            h.setSingleLine();
            h.setEllipsize(TextUtils.TruncateAt.END);
            h.setPadding(dp(8), dp(4), dp(8), dp(4));
            next.addView(h);
            for (MediaSession.QueueItem it : after) {
                String mid = String.valueOf(it.getDescription().getMediaId());
                String u = mid.startsWith(VistaMediaService.OPEN) ? mid.substring(VistaMediaService.OPEN.length()) : mid;
                LinearLayout r = box(false);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(8), dp(5), dp(8), dp(5));
                r.addView(thumb(u, 40), dp(40), dp(40));
                TextView tt = text(String.valueOf(it.getDescription().getTitle()), 14, TEXT);
                tt.setMaxLines(2);
                tt.setEllipsize(TextUtils.TruncateAt.END);
                tt.setPadding(dp(12), 0, 0, 0);
                r.addView(tt, lp(0, WRAP, 1));
                long id = it.getQueueId();
                r.setOnClickListener(v -> { if (controller != null) controller.getTransportControls().skipToQueueItem(id); });
                r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null, round(0xFFFFFFFF, 10)));
                r.setContentDescription("Play next: " + tt.getText());
                next.addView(r, MATCH, WRAP);
            }
        }

        private long target(int p) { return durationNow() * p / seek.getMax(); }

        void open(boolean slide) {
            if (nowUrl() == null) return;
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
            String url = nowUrl();
            if (url == null) { if (open) close(); return; }
            MediaMetadata m = controller.getMetadata();
            title.setText(m.getString(MediaMetadata.METADATA_KEY_TITLE));
            String[] ab = nyt.about(url);
            String by = ab != null && !ab[0].isEmpty() ? "By " + ab[0] : "New York Times";
            String line = isLoading() ? "Loading…" : state() == PlaybackState.STATE_ERROR && controller.getPlaybackState().getErrorMessage() != null
                    ? String.valueOf(controller.getPlaybackState().getErrorMessage()) : m.getString(MediaMetadata.METADATA_KEY_ARTIST);
            String sec = section(url);
            sub.setText((sec.isEmpty() ? "" : sec + " · ") + (line == null || line.isEmpty() ? by : by + "\n" + line));
            String sum = ab != null ? ab[1].replaceAll("\\s+", " ").trim() : "";
            about.setText(sum);
            about.setVisibility(sum.isEmpty() ? View.GONE : View.VISIBLE);
            upNext(url);
            play.setImageResource(isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
            play.setContentDescription(isPlaying() ? "Pause" : "Play");
            String key = url + (nyt.image(url) != null) + (vista.shown() != null ? vista.shown().version : 0);
            if (!key.equals(artFor)) {
                artFor = key;
                artFor(url, dp(480), bm -> {
                    if (!url.equals(nowUrl())) return;
                    art.setImageBitmap(bm);
                    view.setBackgroundColor(bm == null ? BG : mix(BG, average(bm), skin.dark ? 0.30f : 0.16f));
                });
            }
            progress();
        }

        void progress() {
            if (!open || dragging) return;
            long d = durationNow(), p = Math.min(position(), Math.max(d, 0));
            seek.setEnabled(d > 0);
            seek.setProgress(d > 0 ? (int) (p * seek.getMax() / d) : 0);
            times(p);
        }

        private void times(long p) {
            long d = durationNow();
            at.setText(clock(p));
            left.setText(d > 0 ? "-" + clock(d - p) : "");
        }
    }

    private int average(Bitmap b) {
        try { return Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0); } catch (Exception e) { return BG; }
    }

    private static int mix(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) * (1 - t) + Color.red(b) * t),
                Math.round(Color.green(a) * (1 - t) + Color.green(b) * t),
                Math.round(Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }

    // ---------- Discuss with Claude ----------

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
            skin.ask("Discuss with Claude", "Only this article is copied.\n\nIn Claude, tap New chat. If the message box still holds text from earlier shares, clear it first (Claude keeps unsent text). Then long-press the box and Paste.",
                    "Open Claude", () -> { p.edit().putBoolean("discussExplained2", true).apply(); openClaude(text, title); }, "Cancel");
        } else {
            openClaude(text, title);
        }
    }

    /** Opens the Claude app itself (not its share screen); the text is on the clipboard. */
    private void openClaude(String text, String title) {
        Intent launch = getPackageManager().getLaunchIntentForPackage("com.anthropic.claude");
        if (launch != null) {
            Toast.makeText(this, "Copied: " + title + "\nNew chat › Paste", Toast.LENGTH_LONG).show();
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else { // no Claude app: let Android offer the apps that take text
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(send, "Discuss with"));
        }
    }

    private void openLink(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { nyt.log("Could not open the link: " + e.getMessage()); }
    }

    // ---------- Searches (in the background, one at a time) ----------

    /** Most read (top), one topic (key), or all topics. */
    private void search(String key, boolean top) {
        if (nyt.isSearching()) return;
        new Thread(() -> {
            if (top) nyt.searchPopular();
            else if (key == null) nyt.searchAllTopics();
            else nyt.searchTopic(key);
            main.post(this::refreshPage);
        }).start();
        main.postDelayed(this::refreshPage, 250); // show "Searching…"
    }

    private void refreshSaved() {
        if (nyt.isSearching()) return;
        new Thread(() -> { nyt.refreshSaved(); main.post(this::refreshPage); }).start();
        main.postDelayed(this::refreshPage, 250);
    }

    private void searchAuthors() {
        if (nyt.isSearching()) return;
        new Thread(() -> { nyt.searchAuthors(); main.post(this::refreshPage); }).start();
        main.postDelayed(this::refreshPage, 250);
    }

    // ---------- Settings ----------

    private PhotoView photoView;

    private void settingsPage() {
        LinearLayout look = card("Appearance", null);
        LinearLayout.LayoutParams lkp = lp(MATCH, WRAP, 0);
        lkp.topMargin = dp(10);
        look.addView(skin.appearance(), lkp);
        look.addView(note("Automatic follows your phone. The car screen does not change."));
        box.addView(look);

        SharedPreferences ap = getSharedPreferences("app", MODE_PRIVATE);
        int mm = nyt.mixMinutes();
        LinearLayout mc = card("Morning mix", "About " + mm + " minutes");
        mc.addView(note("One tap (phone, car, or say \"play my morning mix\"): the article you stopped halfway, then ListenList in your order, until it is about this long. Only articles you picked; nothing is added for you."));
        LinearLayout len = box(false);
        len.setPadding(0, dp(8), 0, 0);
        for (int m : new int[]{20, 30, 45, 60}) len.addView(pill(m + " min", m == mm, v -> { ap.edit().putInt("mixMin", m).apply(); refreshPage(); }));
        mc.addView(len);
        mc.addView(toggleRow(ap, "mixHead", "Headlines afterwards", "Then up to 5 headlines from Top 10 for you are read out. Play this starts one, Save keeps it for tomorrow; otherwise the next follows."));
        mc.addView(toggleRow(ap, "mixIntro", "Spoken intro", "\"Good morning. Your morning mix: 4 articles, about 40 minutes.\""));
        mc.addView(toggleRow(ap, "mixCar", "Start it when the car connects", "Between 4:00 and 10:00, instead of only carrying on with the last article."));
        box.addView(mc);

        boolean pv = ap.getBoolean("preview", true);
        LinearLayout pc = card("Preview before playing", pv ? "On" : "Off",
                pill(pv ? "Turn off" : "Turn on", !pv, v -> { ap.edit().putBoolean("preview", !pv).apply(); refreshPage(); }));
        pc.addView(note("When you pick an article from a list in the car, you first hear its headline and one-line summary. Press next ⏭ to skip it; otherwise it starts. Not for ListenList or articles you already started."));
        box.addView(pc);

        LinearLayout d = card("Refresh at 4:00 and 13:00", TopJob.statusLine(this));
        d.addView(note("Every day at 4:00 and 13:00, on wifi or mobile data: Most read, all topics and your authors are searched again, one step at a time. A step that doesn't get through is tried again every 50 minutes for two and a half hours. ListenList audio is then saved on the phone over wifi, so everything is ready for the drive."));
        box.addView(d);

        LinearLayout sd = card("Sunday digest", "Sundays at 7:00");
        sd.addView(note("A notification with the most read articles you haven't heard yet. Tap it to pick what you want; nothing is added by itself."));
        box.addView(sd);

        int hidden = nyt.hiddenCount();
        LinearLayout nf = card("Not for me", hidden == 0 ? "Nothing hidden yet" : count(hidden) + " hidden",
                hidden == 0 ? null : pill("Forget all", false, v -> { nyt.resetTaste(); refreshPage(); }));
        nf.addView(note("Not for me in the player hides an article from Top 10 for you and goes to the next one. Topics and authors you skip often move down the list."));
        box.addView(nf);

        LinearLayout u = card("Updates", "You have build " + BuildConfig.BUILD_NUMBER);
        LinearLayout ur = box(false);
        ur.setPadding(0, dp(6), 0, 0);
        ur.addView(pill(updateLabel(), true, checking ? null : v -> onUpdateButton()));
        u.addView(ur);
        box.addView(u);

        // The aerial photo of where you are (the car shows it; here it is a small preview)
        Vista.Shown s = vista.shown();
        LinearLayout ph = card("Aerial photo", s != null ? s.photo.title + " · " + s.photo.distance() : vista.status());
        photoView = new PhotoView(this);
        photoView.setBackground(round(Color.BLACK, 12));
        photoView.setClipToOutline(true);
        LinearLayout.LayoutParams pp = lp(MATCH, dp(180), 0);
        pp.topMargin = dp(10);
        ph.addView(photoView, pp);
        LinearLayout pr = box(false);
        pr.setPadding(0, dp(8), 0, 0);
        pr.addView(pill("Zoom", false, v -> vista.next()));
        ph.addView(pr);
        ph.addView(note("Shown as album art in the car, and here in the player for articles without a photo of their own."));
        box.addView(ph);

        boolean loc = vista.hasLocationPermission(), bg = background();
        LinearLayout l = card("Location", "For the aerial photo of where you are", status(loc && bg, "!"));
        l.addView(note(loc && bg ? "Allowed all the time, so the photo follows you with the phone locked."
                : "Set location to \"Allow all the time\" so the photo keeps following you in the car."));
        if (!(loc && bg)) { LinearLayout r = box(false); r.setPadding(0, dp(6), 0, 0); r.addView(pill("Allow", true, v -> askLocation())); l.addView(r); }
        box.addView(l);

        boolean ov = nyt.canDrawOverlays();
        LinearLayout o = card("Display over other apps", "Optional", status(ov, "off"));
        o.addView(note("Only used when an article has no audio: then NYT Player opens it in the NYT app, also from the car."));
        if (!ov) {
            o.addView(note("Android greys this switch out for apps not installed from the Play Store. To allow it:\n"
                    + "1. Tap \"App info\" below.\n"
                    + "2. Tap ⋮ (top right) › \"Allow restricted settings\" and confirm.\n"
                    + "3. Come back, tap \"Allow\" and switch it on for NYT Player."));
            LinearLayout r = box(false);
            r.setPadding(0, dp(6), 0, 0);
            r.addView(pill("App info", false, v -> startActivity(
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));
            r.addView(pill("Allow", true, v -> startActivity(
                    new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))));
            o.addView(r);
        }
        box.addView(o);

        LinearLayout car = card("In the car", null);
        car.addView(note("Open NYT Player in Android Auto and pick a list. When the car connects, the last unfinished article carries on where you stopped, unless something else is already playing."));
        box.addView(car);

        LinearLayout logCard = card("Diagnostics", "What the app did, newest first",
                pill(logOpen ? "Hide" : "Show", false, v -> { logOpen = !logOpen; refreshPage(); }));
        if (logOpen) {
            logView = text(nyt.logText(), 12, DIM);
            logView.setTextIsSelectable(true);
            logView.setPadding(0, dp(8), 0, 0);
            logCard.addView(logView);
        }
        box.addView(logCard);
    }

    private TextView status(boolean ok, String otherwise) {
        return text(ok ? "✓" : otherwise, ok ? 18 : 14, ok ? OK : WARN);
    }

    /** Paints the current aerial photo the same way as the car screen. */
    private final class PhotoView extends View {
        private final Painter painter = new Painter();
        PhotoView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) { painter.draw(c, vista.shown(), vista.status(), null); }
    }

    // ---------- Location ----------

    private boolean background() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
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
        refreshPage();
    }

    // ---------- Updates: checked on open (at most every 10 minutes), and from Settings ----------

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
        if (BuildConfig.DEBUG) return; // debug builds (the emulator screenshots) are always "older"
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
        skin.ask("Update available", "NYT Player build " + updateBuild + " is ready. You have build " + BuildConfig.BUILD_NUMBER + ".",
                "Update now", () -> openLink(url), "Later");
    }

    private void onUpdateButton() {
        if (updateUrl != null) { openLink(updateUrl); return; }
        checkUpdate();
    }

    private void checkUpdate() {
        if (checking) return;
        checking = true;
        refreshPage();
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
                refreshPage();
                if (popupWanted) { popupWanted = false; updatePopup(); }
            });
        }).start();
    }

    // ---------- Small view helpers ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    private LinearLayout box(boolean vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!vertical) l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(skin.plain());
        return t;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private ImageButton icon(int res, String desc, int sizeDp, int padDp, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(res);
        b.setImageTintList(ColorStateList.valueOf(TEXT));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp));
        b.setContentDescription(desc);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(0xFFFFFFFF, sizeDp / 2)));
        b.setOnClickListener(click);
        b.setLayoutParams(lp(dp(sizeDp), dp(sizeDp), 0));
        return b;
    }

    /** A round button at the top of the screen. */
    private ImageButton headIcon(int res, String desc, View.OnClickListener click) {
        ImageButton b = icon(res, desc, 44, 11, click);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(skin.track, 22), null));
        LinearLayout.LayoutParams p = lp(dp(44), dp(44), 0);
        p.setMarginStart(dp(8));
        b.setLayoutParams(p);
        return b;
    }

    /** Rounded text button; primary = filled accent colour. A null listener shows it disabled. */
    private TextView pill(String label, boolean primary, View.OnClickListener l) {
        TextView t = skin.button(label, primary ? ACCENT : skin.track, primary ? ON : TEXT, null);
        t.setTextSize(15);
        if (l != null) t.setOnClickListener(l); else t.setAlpha(0.45f);
        LinearLayout.LayoutParams p = lp(WRAP, WRAP, 0);
        p.setMarginStart(dp(8));
        t.setLayoutParams(p);
        return t;
    }

    /** A setting that is on or off (default on), with a line under it. */
    private View toggleRow(SharedPreferences ap, String key, String title, String about) {
        boolean on = ap.getBoolean(key, true);
        LinearLayout r = box(false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(12), 0, 0);
        LinearLayout col = box(true);
        TextView t = text(title, 15, TEXT);
        t.setTypeface(BOLD);
        col.addView(t);
        TextView a = text(about, 13, DIM);
        a.setPadding(0, dp(2), 0, 0);
        col.addView(a);
        r.addView(col, lp(0, WRAP, 1));
        r.addView(pill(on ? "On" : "Off", on, v -> { ap.edit().putBoolean(key, !on).apply(); refreshPage(); }));
        return r;
    }

    private LinearLayout card(String title, String subtitle) { return card(title, subtitle, null); }

    private LinearLayout card(String title, String subtitle, View right) {
        LinearLayout c = box(true);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(round(CARD, 20));
        LinearLayout.LayoutParams p = lp(MATCH, WRAP, 0);
        p.topMargin = dp(12);
        c.setLayoutParams(p);
        LinearLayout h = box(false);
        LinearLayout col = box(true);
        TextView t = text(title, 17, TEXT);
        t.setTypeface(BOLD);
        col.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) { TextView st = text(subtitle, 13, DIM); st.setPadding(0, dp(2), 0, 0); col.addView(st); }
        h.addView(col, lp(0, WRAP, 1));
        if (right != null) h.addView(right);
        c.addView(h);
        return c;
    }

    /** The line at the top of a list: what it holds, with a button on the right. */
    private void topLine(String s, View right) {
        if (s == null && right == null) return;
        LinearLayout r = box(false);
        r.setPadding(dp(4), dp(4), dp(4), dp(6));
        r.addView(text(s == null ? "" : s, 13, DIM), lp(0, WRAP, 1));
        if (right != null) r.addView(right);
        box.addView(r);
    }

    private TextView dayHeader(String name) {
        TextView t = text(name, 17, TEXT);
        t.setTypeface(BOLD);
        t.setPadding(dp(4), dp(16), 0, 0);
        return t;
    }

    private TextView note(String s) {
        TextView t = text(s, 13, DIM);
        t.setPadding(0, dp(6), 0, dp(2));
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    private View rule() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(lp(MATCH, Math.max(1, dp(1) / 2), 0));
        return v;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setSingleLine(true);
        e.setTextSize(16);
        e.setTypeface(skin.plain());
        e.setBackground(round(skin.track, 14));
        e.setPadding(dp(14), 0, dp(14), 0);
        e.setMinHeight(dp(48));
        return e;
    }

    private void hideKeyboard(View v) {
        v.clearFocus();
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** "Today", "Yesterday", "This week" or "Earlier" (also when the time isn't known). */
    static String dayName(long t) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        long today = c.getTimeInMillis();
        if (t >= today) return "Today";
        if (t >= today - 86_400_000L) return "Yesterday";
        if (t >= today - 6 * 86_400_000L) return "This week";
        return "Earlier";
    }

    private static String when(long t) {
        String d = dayName(t);
        String hm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(t));
        return d.equals("Today") ? "today " + hm : d.equals("Yesterday") ? "yesterday " + hm : new SimpleDateFormat("EEE HH:mm", Locale.US).format(new Date(t));
    }

    private static String count(int n) { return n + (n == 1 ? " article" : " articles"); }

    private static String minutes(long ms) { return Math.max(1, Math.round(ms / 60000.0)) + " min"; }

    private static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + String.format(Locale.US, "%02d", s % 60);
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
}
