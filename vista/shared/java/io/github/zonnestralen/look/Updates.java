package io.github.zonnestralen.look;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * App updates for the apps drawn in Java, with the same layout and steps as Dansrooster and the other web apps
 * (update.js): it looks for a newer build at every start and every return to the app. A newer build gives a pop-up
 * at each start, and a bar at the top that stays until it is installed.
 */
public final class Updates {
    private static final String REPO = "zonnestralen/trailmap";
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final Handler main = new Handler(Looper.getMainLooper());
    // once per start of the app, also when the screen is built again (after turning the phone, for instance)
    private static boolean popped, sent, busy;
    private static String failed = "";
    private static long tried;
    private static Updates shown; // the screen that hears about an answer

    private final Activity app;
    private final Skin skin;
    private final String name, tag, file;
    private final int build;
    private final boolean online;
    private final BooleanSupplier covered;
    private final SharedPreferences saved;
    private LinearLayout bar;
    private TextView barText, barGo, button, state;
    private Dialog popup;

    /**
     * tag: releases are called tag-N. online: false in the emulator tests, which then only show what is saved.
     * covered: true while the settings, a player or something else is open, so the pop-up waits.
     */
    public Updates(Activity app, Skin skin, String name, String tag, String file, int build, boolean online, BooleanSupplier covered) {
        this.app = app;
        this.skin = skin;
        this.name = name;
        this.tag = tag;
        this.file = file;
        this.build = build;
        this.online = online;
        this.covered = covered;
        saved = app.getSharedPreferences("updates", Context.MODE_PRIVATE);
    }

    private int newest() { return saved.getInt("newest", 0); }
    private boolean newer() { return newest() > build; }
    private int dp(float v) { return Math.round(v * app.getResources().getDisplayMetrics().density); }

    // ---------- the bar at the top and the card in the settings

    public View bar() {
        bar = new LinearLayout(app);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(56));
        bar.setPadding(dp(16), dp(8), dp(8), dp(8));
        bar.setBackground(skin.round(skin.soft, 16));
        bar.setOnClickListener(v -> install());
        barText = text("", 16, skin.ink);
        barText.setTypeface(Skin.font(app, 600, 100));
        bar.addView(barText, new LinearLayout.LayoutParams(0, WRAP, 1));
        barGo = text("", 16, skin.on);
        barGo.setTypeface(Skin.font(app, 700, 100));
        barGo.setPadding(dp(16), dp(10), dp(16), dp(10));
        barGo.setBackground(skin.round(skin.acc, 12));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
        p.setMarginStart(dp(12));
        bar.addView(barGo, p);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(MATCH, WRAP);
        b.setMargins(dp(12), dp(4), dp(12), dp(8));
        bar.setLayoutParams(b);
        draw();
        return bar;
    }

    /** Adds the button and the line under it to the app's own card in the settings. */
    public void card(LinearLayout in) {
        button = skin.button("", skin.acc, skin.on, v -> { if (newer()) install(); else check(); });
        button.setTextSize(17);
        button.setMinHeight(dp(54));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(8);
        in.addView(button, p);
        state = text("", 14, skin.mute);
        state.setGravity(Gravity.CENTER);
        state.setPadding(dp(2), dp(10), dp(2), 0);
        in.addView(state, MATCH, WRAP);
        draw();
    }

    private void draw() {
        String how = "Your browser is downloading " + file + ". Open that file, then tap Update.", have = "You have build " + build + ".";
        boolean n = newer();
        if (bar != null) {
            bar.setVisibility(n ? View.VISIBLE : View.GONE);
            barText.setText(sent ? how : "Build " + newest() + " is ready");
            barGo.setText(sent ? "Again" : "Update now");
        }
        if (button == null) return;
        button.setText(n ? sent ? "Download again" : "Update now to build " + newest() : busy ? "Checking…" : "Check for updates");
        button.setEnabled(!busy);
        button.setAlpha(busy ? .6f : 1);
        state.setText(n ? sent ? how : have : busy ? have : !failed.isEmpty() ? failed + " " + have : "Up to date with build " + build + ", " + ago() + ".");
    }

    private String ago() {
        long t = saved.getLong("checked", 0), m = (System.currentTimeMillis() - t) / 60000;
        return t == 0 ? "not checked yet" : m < 1 ? "checked just now" : m < 60 ? "checked " + m + " min ago"
                : "checked " + new SimpleDateFormat("EEEE HH:mm", Locale.ENGLISH).format(new Date(t));
    }

    // ---------- the pop-up

    /** Once per start, and never on top of something that is open. Call it again when that closes. */
    public void offer() {
        if (shown != this || !newer() || popped || app.isFinishing() || app.isDestroyed() || covered.getAsBoolean()) return;
        popped = true;
        popup = new Dialog(app, android.R.style.Theme_Material_Dialog_NoActionBar);
        LinearLayout l = new LinearLayout(app);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(22), dp(18), dp(22));
        TextView h = text(name + " build " + newest() + " is ready", 26, skin.ink);
        h.setTypeface(skin.title());
        l.addView(h);
        TextView have = text("You have build " + build + ".", 14, skin.mute);
        have.setPadding(dp(2), dp(10), dp(2), 0);
        l.addView(have);
        LinearLayout news = new LinearLayout(app);
        news.setOrientation(LinearLayout.VERTICAL);
        for (String s : saved.getString("text", "").split("\n")) {
            if (!s.startsWith("- ")) continue;
            if (news.getChildCount() == 0) {
                TextView w = text("What is new", 18, skin.ink);
                w.setTypeface(Skin.font(app, 700, 100));
                w.setPadding(0, dp(18), 0, dp(4));
                news.addView(w);
            }
            LinearLayout r = new LinearLayout(app);
            r.setPadding(dp(6), dp(3), 0, dp(3));
            TextView dot = text("•", 16, skin.acc);
            dot.setPadding(0, 0, dp(8), 0);
            r.addView(dot);
            r.addView(text(s.substring(2).trim(), 16, skin.ink), new LinearLayout.LayoutParams(0, WRAP, 1));
            news.addView(r);
        }
        l.addView(news);
        TextView go = skin.button("Update now", skin.acc, skin.on, null), later = skin.button("Later", skin.track, skin.ink, v -> popup.dismiss());
        go.setTextSize(17);
        go.setMinHeight(dp(54));
        go.setOnClickListener(v -> {
            install();
            if (!sent) return;
            have.setText("Your browser is downloading " + file + ". Open that file, then tap Update.");
            news.setVisibility(View.GONE);
            go.setText("Download again");
            later.setText("Close");
        });
        for (TextView b : new TextView[]{go, later}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
            p.topMargin = dp(12);
            l.addView(b, p);
        }
        ScrollView out = new ScrollView(app); // a long list on a small screen
        out.setBackground(skin.round(skin.bg, 26));
        out.addView(l, MATCH, WRAP);
        LinearLayout edge = new LinearLayout(app);
        edge.setPadding(dp(12), 0, dp(12), dp(12));
        edge.addView(out, MATCH, WRAP);
        popup.setContentView(edge);
        Window w = popup.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(MATCH, WRAP);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(.45f);
        }
        popup.show();
    }

    private void install() {
        try {
            app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + REPO + "/releases/download/" + tag + "-" + newest() + "/" + file)));
            sent = true;
        } catch (RuntimeException e) { // no browser on the phone
            android.widget.Toast.makeText(app, "The download could not be opened.", android.widget.Toast.LENGTH_LONG).show();
        }
        draw();
    }

    // ---------- asking GitHub

    /** Call in onStart, after the screen is built. */
    public void start() {
        shown = this;
        draw();
        if (online && System.currentTimeMillis() - tried > 20000) check();
        else offer();
    }

    /** Call in onDestroy. */
    public void stop() {
        if (popup != null) popup.dismiss();
        if (shown == this) shown = null;
    }

    private void check() {
        if (busy) return;
        busy = true;
        failed = "";
        tried = System.currentTimeMillis();
        draw();
        int known = saved.getString("text", "").isEmpty() ? 0 : newest(); // its text is here already
        new Thread(() -> {
            int newest = 0;
            String text = null, problem = "";
            try {
                // All tags of this app in one call (a releases page can fill up with the other apps' builds).
                JSONArray a = new JSONArray(get("git/matching-refs/tags/" + tag + "-"));
                String start = "refs/tags/" + tag + "-";
                for (int i = 0; i < a.length(); i++) {
                    String ref = a.getJSONObject(i).optString("ref");
                    if (ref.matches("\\Q" + start + "\\E\\d{1,8}")) newest = Math.max(newest, Integer.parseInt(ref.substring(start.length())));
                }
                if (newest == 0) throw new IOException("GitHub shows no builds");
                if (newest > build && newest != known) { // only offer it once the file is really there
                    JSONObject r = new JSONObject(get("releases/tags/" + tag + "-" + newest));
                    JSONArray files = r.getJSONArray("assets");
                    for (int i = 0; i < files.length(); i++) if (file.equals(files.getJSONObject(i).optString("name"))) text = r.optString("body");
                    if (text == null) newest = 0;
                } else if (newest <= build) text = "";
            } catch (IOException e) {
                newest = 0;
                problem = "Could not check for updates. Is there a connection?";
            } catch (Exception e) {
                newest = 0;
                problem = "Could not check for updates.";
            }
            int n = newest;
            String news = text, why = problem;
            main.post(() -> {
                busy = false;
                failed = why;
                if (why.isEmpty()) {
                    SharedPreferences.Editor e = saved.edit().putLong("checked", System.currentTimeMillis());
                    if (n > 0 && n != newest()) { e.putInt("newest", n); sent = false; }
                    if (news != null) e.putString("text", news.replace("\r", ""));
                    e.apply();
                }
                Updates u = shown;
                if (u != null) { u.draw(); u.offer(); }
            });
        }).start();
    }

    private static String get(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/" + path).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("GitHub answered " + c.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            try (InputStream in = c.getInputStream()) { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
            return o.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(app);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(skin.plain());
        return t;
    }
}
