package io.github.zonnestralen.look;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.view.Window;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/** Gives the phone's status and navigation bar the colours of the page, also when the app forces light or dark. */
@CapacitorPlugin(name = "Look")
public class Look extends Plugin {
    @Override
    public void load() { // the colours of last time, until the page is there
        SharedPreferences p = prefs();
        if (p.contains("top")) paint(p.getInt("top", 0), p.getInt("bottom", 0), p.getBoolean("dark", false));
    }

    @PluginMethod
    public void bars(PluginCall call) {
        int top, bottom;
        try {
            top = Color.parseColor(call.getString("top", ""));
            bottom = Color.parseColor(call.getString("bottom", ""));
        } catch (IllegalArgumentException | StringIndexOutOfBoundsException e) {
            call.reject("Not a colour");
            return;
        }
        boolean dark = Boolean.TRUE.equals(call.getBoolean("dark", false));
        prefs().edit().putInt("top", top).putInt("bottom", bottom).putBoolean("dark", dark).apply();
        getActivity().runOnUiThread(() -> paint(top, bottom, dark));
        call.resolve();
    }

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences("look", Context.MODE_PRIVATE);
    }

    private void paint(int top, int bottom, boolean dark) {
        Activity a = getActivity();
        if (a == null) return;
        Window w = a.getWindow();
        w.setStatusBarColor(top);
        w.setNavigationBarColor(bottom);
        w.getDecorView().setBackgroundColor(top);
        getBridge().getWebView().setBackgroundColor(top);
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(w, w.getDecorView());
        c.setAppearanceLightStatusBars(!dark);
        c.setAppearanceLightNavigationBars(!dark);
    }
}
