package io.github.zonnestralen.vista;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Phone screen: the same photo, plus permission and update buttons. */
public class MainActivity extends Activity implements Vista.Listener {
    private static final String RELEASES = "https://api.github.com/repos/zonnestralen/trailmap/releases?per_page=40";
    private Vista vista;
    private PhotoView photo;
    private TextView info;
    private Button locBtn, updBtn;
    private String updateUrl;
    private android.widget.ScrollView nytPanel;
    private LinearLayout nytBox;
    private TextView nytLog;
    private final Runnable logChanged = () -> { if (nytLog != null) nytLog.setText(Nyt.get(this).logText()); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        vista = Vista.get(this);
        getWindow().setStatusBarColor(Color.BLACK);

        FrameLayout root = new FrameLayout(this);
        photo = new PhotoView(this);
        root.addView(photo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(28), dp(16), dp(8));
        top.setBackgroundColor(Color.argb(150, 0, 0, 0));

        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setTextSize(14);
        top.addView(info);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.START);
        locBtn = button("Allow location", v -> askLocation());
        Button next = button("Zoom", v -> vista.next());
        updBtn = button("Check for updates", v -> onUpdateButton());
        row.addView(locBtn);
        row.addView(next);
        row.addView(updBtn);
        top.addView(row);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(button("NYT articles", v -> toggleNyt()));
        top.addView(row2);
        root.addView(top, new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        nytPanel = new android.widget.ScrollView(this);
        nytPanel.setBackgroundColor(Color.argb(225, 0, 0, 0));
        nytPanel.setVisibility(View.GONE);
        nytBox = new LinearLayout(this);
        nytBox.setOrientation(LinearLayout.VERTICAL);
        nytBox.setPadding(dp(16), dp(8), dp(16), dp(16));
        nytPanel.addView(nytBox);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, -1);
        np.topMargin = dp(150);
        root.addView(nytPanel, np);
        setContentView(root);
        refreshInfo();
        if (!vista.hasLocationPermission()) askLocation();
    }

    private Button button(String text, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        btn.setLayoutParams(lp);
        return btn;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onStart() {
        super.onStart();
        Nyt.get(this).addLogListener(logChanged);
        if (nytPanel != null && nytPanel.getVisibility() == View.VISIBLE) buildNyt();
        vista.addListener(this);
        vista.start();
        vista.permissionsChanged();
        refreshInfo();
    }

    private void toggleNyt() {
        if (nytPanel.getVisibility() == View.VISIBLE) { nytPanel.setVisibility(View.GONE); return; }
        buildNyt();
        nytPanel.setVisibility(View.VISIBLE);
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, dp(6), 0, dp(2));
        return t;
    }

    /** NYT panel: setup, the Listen later list with test buttons, and what happened last time. */
    private void buildNyt() {
        Nyt nyt = Nyt.get(this);
        nytBox.removeAllViews();
        nytBox.addView(text("In the car: open Vista in Android Auto, then pick \"NYT: Listen later\" or a section. "
                + "Vista plays the read-aloud audio itself; if it finds none, it opens the article in the NYT app. Add articles with Share > Vista in the NYT app.", 14, Color.WHITE));
        boolean overlay = nyt.canDrawOverlays();
        nytBox.addView(text((overlay ? "✓" : "✗") + " Display over other apps (lets Vista open the NYT app while the phone is locked)", 14, Color.WHITE));
        if (!overlay) nytBox.addView(button("Allow display over other apps", v -> startActivity(
                new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))));
        nytBox.addView(button("Test: look for the audio in the first article", v -> {
            java.util.List<Nyt.Article> l = nyt.saved();
            if (l.isEmpty()) return;
            Nyt.Article a = l.get(0);
            nyt.log("Test: " + a.title);
            new Thread(() -> nyt.findAudio(a.url)).start();
        }));
        nytBox.addView(text("Listen later", 17, Color.WHITE));
        for (Nyt.Article a : nyt.saved()) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = text(a.title, 14, Color.WHITE);
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(button("Open", v -> nyt.openInNytApp(a.url, a.title)));
            r.addView(button("✕", v -> { nyt.remove(a.url); buildNyt(); }));
            nytBox.addView(r);
        }
        nytBox.addView(text("Top 5 with audio (most read)", 17, Color.WHITE));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        nytBox.addView(button("Search popular articles for audio now", v -> loadTop5(top, true)));
        nytBox.addView(top);
        loadTop5(top, false);
        nytBox.addView(text("What happened", 17, Color.WHITE));
        nytLog = text(nyt.logText(), 12, Color.LTGRAY);
        nytLog.setTextIsSelectable(true);
        nytBox.addView(nytLog);
    }

    private void loadTop5(LinearLayout top, boolean force) {
        Nyt nyt = Nyt.get(this);
        top.removeAllViews();
        top.addView(text("Searching… (checks articles one by one, can take a minute; see What happened)", 13, Color.LTGRAY));
        new Thread(() -> {
            java.util.List<Nyt.Article> list = nyt.popularWithAudio(force);
            runOnUiThread(() -> {
                top.removeAllViews();
                if (list.isEmpty()) top.addView(text("None found right now.", 13, Color.LTGRAY));
                for (Nyt.Article a : list) {
                    LinearLayout r = new LinearLayout(this);
                    r.setOrientation(LinearLayout.HORIZONTAL);
                    r.setGravity(Gravity.CENTER_VERTICAL);
                    r.addView(text(a.title, 14, Color.WHITE), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    boolean saved = nyt.isSaved(a.url);
                    Button add = button(saved ? "✓" : "+ Later", null);
                    add.setOnClickListener(v -> { nyt.add(a.url, a.title); buildNyt(); });
                    add.setEnabled(!saved);
                    r.addView(add);
                    r.addView(button("Open", v -> nyt.openInNytApp(a.url, a.title)));
                    top.addView(r);
                }
            });
        }).start();
    }

    @Override protected void onStop() {
        Nyt.get(this).removeLogListener(logChanged);
        vista.removeListener(this);
        vista.stop();
        super.onStop();
    }

    @Override public void onVistaChanged() { photo.invalidate(); }

    private boolean background() {
        return Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshInfo() {
        String s = "Vista build " + BuildConfig.BUILD_NUMBER + " · an aerial photo of where you are, updated every minute.\n";
        if (!vista.hasLocationPermission()) {
            s += "Allow location so Vista knows where you are.";
            locBtn.setText("Allow location");
            locBtn.setVisibility(View.VISIBLE);
        } else if (!background()) {
            s += "For the car screen, set location to \"Allow all the time\" (the car app runs while the phone is locked).";
            locBtn.setText("Allow all the time");
            locBtn.setVisibility(View.VISIBLE);
        } else {
            s += "Ready for Android Auto.";
            locBtn.setVisibility(View.GONE);
        }
        info.setText(s);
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
                    label = "Download build " + best;
                    url = "https://github.com/zonnestralen/trailmap/releases/download/vista-" + best + "/Vista.apk";
                } else {
                    label = "Up to date (build " + BuildConfig.BUILD_NUMBER + ")";
                }
            } catch (Exception e) {
                label = "No connection, try again";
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
