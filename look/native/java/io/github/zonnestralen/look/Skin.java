package io.github.zonnestralen.look;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/**
 * The one look of all apps, for the apps drawn in Java (NYT Player and ChrisCast): the same colours, font and
 * light / dark / automatic choice as look.css and look.js give the web apps. Keep the numbers the same as there.
 */
public final class Skin {
    public static final String LIGHT = "light", DARK = "dark", AUTO = "auto";

    public final boolean dark;
    /** fill: the coloured block. acc: buttons and marks, with text in on. track: quiet buttons. soft: a hint of acc. */
    public final int fill, acc, on, bg, card, ink, mute, hair, track, soft, good, warn, bad;
    private final Activity app;

    public Skin(Activity a, int fillLight, int fillDark, int accLight, int accDark) {
        app = a;
        dark = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        fill = dark ? fillDark : fillLight;
        acc = dark ? accDark : accLight;
        on = dark ? 0xFF14181C : Color.WHITE;
        bg = dark ? mix(0xFF121416, fill, .10f) : mix(0xFFF4F4F2, fill, .035f);
        card = dark ? mix(0xFF1E2124, fill, .13f) : Color.WHITE;
        ink = dark ? 0xFFF1F3F4 : 0xFF171B1F;
        mute = dark ? 0xFFA6AEB5 : 0xFF5A636B;
        hair = dark ? mix(0xFF33383D, fill, .12f) : mix(0xFFE4E5E4, fill, .04f);
        track = dark ? mix(0xFF2B2F33, fill, .16f) : mix(0xFFEBECEA, fill, .06f);
        soft = dark ? mix(0xFF1E2124, acc, .16f) : mix(Color.WHITE, acc, .10f);
        good = dark ? 0xFF5FD39A : 0xFF12704A;
        warn = dark ? 0xFFFFC05C : 0xFF8D5700;
        bad = dark ? 0xFFFF8A8A : 0xFFB3261E;
    }

    /** a, moved toward b by the fraction f (fully opaque). */
    public static int mix(int a, int b, float f) {
        return Color.rgb(Math.round(Color.red(a) * (1 - f) + Color.red(b) * f),
                Math.round(Color.green(a) * (1 - f) + Color.green(b) * f),
                Math.round(Color.blue(a) * (1 - f) + Color.blue(b) * f));
    }

    // ---------- light, dark or automatic

    public static String theme(Context c) { return c.getSharedPreferences("look", Context.MODE_PRIVATE).getString("theme", AUTO); }

    public static void theme(Context c, String t) { c.getSharedPreferences("look", Context.MODE_PRIVATE).edit().putString("theme", t).apply(); }

    /** Call in attachBaseContext, after super: a chosen theme wins over the phone's setting. */
    public static void apply(Activity a, Context base) {
        String t = theme(base);
        if (t.equals(AUTO)) return;
        Configuration c = new Configuration();
        c.fontScale = 0; // 0: keep the phone's text size
        c.uiMode = t.equals(DARK) ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        a.applyOverrideConfiguration(c);
    }

    /** Dark icons in the status and navigation bar on a light screen, light ones on a dark screen. */
    @SuppressWarnings("deprecation")
    public void bars() {
        Window w = app.getWindow();
        View d = w.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = d.getWindowInsetsController();
            int both = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (c != null) c.setSystemBarsAppearance(dark ? 0 : both, both);
        } else {
            int f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
            d.setSystemUiVisibility(dark ? d.getSystemUiVisibility() & ~f : d.getSystemUiVisibility() | f);
        }
    }

    // ---------- type

    private static final Map<Integer, Typeface> faces = new HashMap<>();

    /** Archivo at a weight (100 to 900) and a width in percent (62 to 125). */
    public static synchronized Typeface font(Context c, int weight, int width) {
        int key = weight * 1000 + width;
        Typeface t = faces.get(key);
        if (t == null) {
            try {
                t = new Typeface.Builder(c.getAssets(), "archivo.ttf").setFontVariationSettings("'wght' " + weight + ", 'wdth' " + width).build();
            } catch (RuntimeException ignored) {
                // the phone's own font, below
            }
            if (t == null) t = weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
            faces.put(key, t);
        }
        return t;
    }

    public Typeface plain() { return font(app, 420, 100); }
    public Typeface bold() { return font(app, 650, 100); }
    public Typeface title() { return font(app, 800, 112); }
    public Typeface number() { return font(app, 650, 76); }

    // ---------- shared parts

    private int dp(float v) { return Math.round(v * app.getResources().getDisplayMetrics().density); }

    public GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    /** The same button everywhere: 48 high, radius 14. */
    public TextView button(String label, int back, int front, View.OnClickListener click) {
        TextView t = new TextView(app);
        t.setText(label);
        t.setTextSize(16);
        t.setTypeface(bold());
        t.setTextColor(front);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(48));
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(back, 14), round(Color.WHITE, 14)));
        t.setOnClickListener(click);
        return t;
    }

    /** Light, Dark and Automatic next to each other; a tap redraws the app. */
    public View appearance() {
        LinearLayout r = new LinearLayout(app);
        r.setBackground(round(track, 14));
        r.setPadding(dp(4), dp(4), dp(4), dp(4));
        String now = theme(app);
        String[][] all = {{LIGHT, "Light"}, {DARK, "Dark"}, {AUTO, "Automatic"}};
        for (String[] o : all) {
            boolean sel = o[0].equals(now);
            TextView t = button(o[1], sel ? acc : Color.TRANSPARENT, sel ? on : ink, v -> {
                if (o[0].equals(theme(app))) return;
                theme(app, o[0]);
                app.recreate();
            });
            t.setTextSize(15);
            t.setMinHeight(dp(44));
            t.setPadding(dp(4), 0, dp(4), 0);
            t.setSingleLine();
            t.setSelected(sel);
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        return r;
    }

    /** A pop-up at the bottom of the screen with one main button and one quiet one, such as for an update. */
    public void ask(String title, String text, String yes, Runnable run, String no) {
        if (app.isFinishing()) return;
        Dialog d = new Dialog(app, android.R.style.Theme_Material_Dialog_NoActionBar);
        LinearLayout l = new LinearLayout(app);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20), dp(22), dp(20), dp(20));
        l.setBackground(round(card, 26));
        TextView h = new TextView(app), b = new TextView(app);
        h.setText(title);
        h.setTextSize(22);
        h.setTypeface(title());
        h.setTextColor(ink);
        b.setText(text);
        b.setTextSize(16);
        b.setTypeface(plain());
        b.setTextColor(mute);
        b.setLineSpacing(0, 1.15f);
        b.setPadding(0, dp(8), 0, dp(18));
        l.addView(h);
        l.addView(b);
        l.addView(button(yes, acc, on, v -> { d.dismiss(); run.run(); }), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        l.addView(button(no, track, ink, v -> d.dismiss()), p);
        LinearLayout out = new LinearLayout(app);
        out.setPadding(dp(12), 0, dp(12), dp(12));
        out.addView(l, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        d.setContentView(out);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(.45f);
        }
        d.show();
    }
}
