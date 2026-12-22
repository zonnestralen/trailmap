package io.github.zonnestralen.vista;

import android.app.Activity;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Test builds only. Reads NYT Player's car lists through the same MediaBrowser connection Android
 * Auto uses and draws them roughly the way Android Auto does (tabs, rows or tiles, headings,
 * progress, artwork), so the emulator check can show the car screen without a car.
 * Extras: "tab" (0-3), "open" (a list id inside the tab), "playing" (the now playing screen).
 */
public class CarPreview extends Activity {
    private static final int BG = Color.rgb(16, 18, 21), CARD = Color.rgb(32, 35, 40), DIM = Color.rgb(170, 175, 182), ACCENT = Color.rgb(102, 157, 246);
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private MediaBrowser browser;
    private LinearLayout page, tabs;
    private FrameLayout body;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(BG);
        // Android Auto's own rail on the left
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackgroundColor(Color.BLACK);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setPadding(0, dp(16), 0, dp(16));
        TextView clock = text("8:12", 16, Color.WHITE, true);
        rail.addView(clock);
        for (int i = 0; i < 4; i++) {
            View dot = new View(this);
            dot.setBackground(round(i == 2 ? ACCENT : Color.rgb(60, 64, 70), 18));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
            lp.topMargin = dp(22);
            rail.addView(dot, lp);
        }
        root.addView(rail, dp(76), MATCH);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setPadding(dp(20), dp(10), dp(20), dp(6));
        page.addView(tabs, MATCH, dp(64));
        body = new FrameLayout(this);
        page.addView(body, new LinearLayout.LayoutParams(MATCH, 0, 1));
        root.addView(page, new LinearLayout.LayoutParams(0, MATCH, 1));
        TextView tag = text("Preview of the Android Auto layout (test build)", 11, Color.argb(120, 255, 255, 255), false);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(root, MATCH, MATCH);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
        tp.setMargins(0, dp(22), dp(16), 0);
        frame.addView(tag, tp);
        setContentView(frame);
        if (android.os.Build.VERSION.SDK_INT >= 30 && getWindow().getInsetsController() != null)
            getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());

        browser = new MediaBrowser(this, new ComponentName(this, VistaMediaService.class), new MediaBrowser.ConnectionCallback() {
            @Override public void onConnected() {
                if (getIntent().getBooleanExtra("playing", false)) nowPlaying();
                else loadRoot();
            }
        }, null);
        browser.connect();
    }

    @Override protected void onNewIntent(android.content.Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (browser == null || !browser.isConnected()) return;
        if (i.getBooleanExtra("playing", false)) nowPlaying(); else loadRoot();
    }

    @Override protected void onDestroy() {
        if (browser != null) browser.disconnect();
        io.shutdownNow();
        super.onDestroy();
    }

    private void loadRoot() {
        String root = browser.getRoot();
        browser.subscribe(root, new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String id, List<MediaBrowser.MediaItem> items) {
                browser.unsubscribe(id);
                int sel = Math.min(items.size() - 1, getIntent().getIntExtra("tab", 0));
                tabs.removeAllViews();
                for (int i = 0; i < items.size(); i++) {
                    MediaDescription d = items.get(i).getDescription();
                    LinearLayout t = new LinearLayout(CarPreview.this);
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setPadding(dp(16), dp(8), dp(18), dp(8));
                    if (i == sel) t.setBackground(round(Color.argb(40, 255, 255, 255), 22));
                    ImageView ic = new ImageView(CarPreview.this);
                    ic.setImageBitmap(d.getIconBitmap());
                    ic.setAlpha(i == sel ? 1f : 0.6f);
                    t.addView(ic, dp(22), dp(22));
                    TextView tt = text(String.valueOf(d.getTitle()), 16, i == sel ? Color.WHITE : DIM, i == sel);
                    tt.setPadding(dp(8), 0, 0, 0);
                    t.addView(tt);
                    tabs.addView(t);
                }
                MediaBrowser.MediaItem tab = items.get(sel);
                String open = getIntent().getStringExtra("open");
                if (open != null) showList(open, null, getIntent().getStringExtra("title"));
                else showList(tab.getMediaId(), tab.getDescription().getExtras(), null);
            }
        });
    }

    private void showList(String id, Bundle styleFrom, String title) {
        browser.subscribe(id, new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String pid, List<MediaBrowser.MediaItem> items) {
                browser.unsubscribe(pid);
                ScrollView sv = new ScrollView(CarPreview.this);
                LinearLayout col = new LinearLayout(CarPreview.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(24), dp(4), dp(24), dp(24));
                sv.addView(col, MATCH, WRAP);
                if (title != null) col.addView(text(title, 22, Color.WHITE, true));
                int browsableHint = styleFrom == null ? 1 : styleFrom.getInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1);
                int playableHint = styleFrom == null ? 1 : styleFrom.getInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);
                String group = null;
                LinearLayout grid = null;
                int inRow = 0;
                for (MediaBrowser.MediaItem it : items) {
                    MediaDescription d = it.getDescription();
                    Bundle ex = d.getExtras();
                    String g = ex == null ? null : ex.getString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT");
                    if (g != null && !g.equals(group)) {
                        TextView h = text(g, 15, DIM, true);
                        h.setPadding(dp(4), dp(18), 0, dp(8));
                        col.addView(h);
                        group = g;
                        grid = null;
                    }
                    boolean tile = (it.isBrowsable() ? browsableHint : playableHint) == 2;
                    if (tile) {
                        if (grid == null || inRow == 5) {
                            grid = new LinearLayout(CarPreview.this);
                            col.addView(grid, MATCH, WRAP);
                            inRow = 0;
                        }
                        grid.addView(tile(d), new LinearLayout.LayoutParams(dp(150), WRAP));
                        inRow++;
                    } else {
                        grid = null;
                        col.addView(row(d, ex));
                    }
                }
                body.removeAllViews();
                body.addView(sv, MATCH, MATCH);
            }
        });
    }

    private View tile(MediaDescription d) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(6), dp(6), dp(6), dp(10));
        ImageView art = art(d, 136);
        t.addView(art, dp(136), dp(136));
        TextView a = text(String.valueOf(d.getTitle()), 15, Color.WHITE, true);
        a.setSingleLine();
        a.setEllipsize(TextUtils.TruncateAt.END);
        a.setPadding(dp(2), dp(8), 0, 0);
        t.addView(a);
        if (d.getSubtitle() != null) {
            TextView s = text(String.valueOf(d.getSubtitle()), 13, DIM, false);
            s.setSingleLine();
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setPadding(dp(2), dp(2), 0, 0);
            t.addView(s);
        }
        return t;
    }

    private View row(MediaDescription d, Bundle ex) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), dp(10), dp(16), dp(10));
        r.setBackground(round(CARD, 14));
        r.addView(art(d, 64), dp(64), dp(64));
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), 0, dp(8), 0);
        TextView t = text(String.valueOf(d.getTitle()), 18, Color.WHITE, true);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        int status = ex == null ? 0 : ex.getInt("android.media.extra.PLAYBACK_STATUS", 0);
        if (ex != null && ex.getLong("android.media.extra.DOWNLOAD_STATUS", 0) == 2) line.addView(badge(R.drawable.ic_on_phone, ACCENT));
        if (status == 2) line.addView(badge(R.drawable.ic_heard, Color.rgb(120, 200, 130)));
        if (d.getSubtitle() != null) {
            TextView s = text(String.valueOf(d.getSubtitle()), 15, DIM, false);
            s.setSingleLine();
            s.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(s);
        }
        line.setPadding(0, dp(4), 0, 0);
        c.addView(line);
        if (status == 1) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress((int) Math.round(100 * ex.getDouble("androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE", 0.3)));
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(220), dp(4));
            lp.topMargin = dp(8);
            c.addView(pb, lp);
        }
        r.addView(c, new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    private ImageView badge(int res, int color) {
        ImageView i = new ImageView(this);
        i.setImageResource(res);
        i.setImageTintList(android.content.res.ColorStateList.valueOf(color));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(16), dp(16));
        lp.rightMargin = dp(6);
        i.setLayoutParams(lp);
        return i;
    }

    private ImageView art(MediaDescription d, int sizeDp) {
        ImageView i = new ImageView(this);
        i.setScaleType(ImageView.ScaleType.CENTER_CROP);
        i.setBackground(round(CARD, 10));
        i.setClipToOutline(true);
        if (d.getIconBitmap() != null) i.setImageBitmap(d.getIconBitmap());
        else if (d.getIconUri() != null) load(d.getIconUri(), i);
        return i;
    }

    private void load(Uri u, ImageView into) {
        io.execute(() -> {
            Bitmap b = null;
            try (InputStream in = getContentResolver().openInputStream(u)) { b = BitmapFactory.decodeStream(in); } catch (Exception ignored) {}
            Bitmap got = b;
            if (got != null) main.post(() -> into.setImageBitmap(got));
        });
    }

    /** Roughly Android Auto's player: artwork left, title, line, list, the bar and the buttons. */
    private void nowPlaying() {
        tabs.removeAllViews();
        TextView back = text("‹  NYT Player", 18, Color.WHITE, true);
        tabs.addView(back);
        MediaController mc = new MediaController(this, browser.getSessionToken());
        MediaMetadata m = mc.getMetadata();
        PlaybackState st = mc.getPlaybackState();
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(40), dp(10), dp(40), dp(20));
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(round(CARD, 16));
        art.setClipToOutline(true);
        r.addView(art, dp(260), dp(260));
        if (m != null) {
            String uri = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
            if (uri != null) load(Uri.parse(uri), art);
            else if (m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null) art.setImageBitmap(m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART));
        }
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(36), 0, 0, 0);
        TextView t = text(m == null ? "" : String.valueOf(m.getString(MediaMetadata.METADATA_KEY_TITLE)), 26, Color.WHITE, true);
        t.setMaxLines(3);
        c.addView(t);
        TextView s = text(m == null ? "" : String.valueOf(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)), 17, DIM, false);
        s.setPadding(0, dp(8), 0, 0);
        c.addView(s);
        TextView al = text(m == null ? "" : String.valueOf(m.getString(MediaMetadata.METADATA_KEY_ALBUM)), 15, DIM, false);
        al.setPadding(0, dp(4), 0, 0);
        c.addView(al);
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        long dur = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        pb.setProgress(dur > 0 && st != null ? (int) (Math.max(0, st.getPosition()) * 1000 / dur) : 0);
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(6));
        lp.topMargin = dp(24);
        c.addView(pb, lp);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, dp(22), 0, 0);
        buttons.addView(button(R.drawable.ic_back15, false));
        buttons.addView(button(st != null && st.getState() == PlaybackState.STATE_PLAYING ? R.drawable.ic_pause : R.drawable.ic_play, true));
        buttons.addView(button(R.drawable.ic_fwd30, false));
        if (st != null) for (PlaybackState.CustomAction a : st.getCustomActions()) {
            if (a.getAction().equals("back15") || a.getAction().equals("fwd30")) continue;
            buttons.addView(button(a.getIcon(), false));
        }
        c.addView(buttons);
        r.addView(c, new LinearLayout.LayoutParams(0, WRAP, 1));
        body.removeAllViews();
        body.addView(r, MATCH, MATCH);
    }

    private View button(int res, boolean big) {
        ImageView i = new ImageView(this);
        i.setImageResource(res);
        i.setImageTintList(android.content.res.ColorStateList.valueOf(big ? BG : Color.WHITE));
        int size = dp(big ? 72 : 56);
        i.setPadding(size / 4, size / 4, size / 4, size / 4);
        if (big) i.setBackground(round(Color.WHITE, big ? 36 : 28));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.rightMargin = dp(18);
        i.setLayoutParams(lp);
        return i;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int color, int rDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(rDp));
        return g;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
