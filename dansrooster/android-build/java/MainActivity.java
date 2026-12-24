package io.github.zonnestralen.dansrooster;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    /** The lesson to open, tapped on the widget; the screen collects it with tapped(). */
    static volatile String tapped = "";

    private static void note(Intent i) {
        String id = i == null ? null : i.getStringExtra(NextWidget.LESSON);
        if (id == null) return;
        tapped = id;
        i.removeExtra(NextWidget.LESSON); // not again when Android rebuilds this screen
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        note(i);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(DansroosterPlugin.class);
        if (savedInstanceState == null) note(getIntent());
        super.onCreate(savedInstanceState);
        colourBars(getResources().getConfiguration());
        // Capacitor on its own closes the app on "back"; first go back through the tabs and close settings.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView w = getBridge() == null ? null : getBridge().getWebView();
                if (w != null && w.canGoBack()) w.goBack(); else moveTaskToBack(true);
            }
        });
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        colourBars(c);
    }

    /** Gives the bars of the phone the colour of the app's own header and tabs (--card in style.css). */
    private void colourBars(Configuration c) {
        boolean dark = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int colour = dark ? 0xFF201A2B : 0xFFFFFFFF;
        getWindow().setStatusBarColor(colour);
        getWindow().setNavigationBarColor(colour);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(!dark);
        bars.setAppearanceLightNavigationBars(!dark);
    }
}
