package io.github.zonnestralen.weerjaren;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(WeerjarenPlugin.class);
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
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i); // opened() in the plugin reads it
        if (getBridge() != null) getBridge().eval("window.dispatchEvent(new Event('weerjaren-open'))", null); // the app can already be in front; at a cold start the page asks by itself
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        colourBars(c);
    }

    /** Gives the bars of the phone the colour of the app's own header and tabs (--card in style.css). */
    private void colourBars(Configuration c) {
        boolean dark = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int colour = dark ? 0xFF192226 : 0xFFFFFFFF;
        getWindow().setStatusBarColor(colour);
        getWindow().setNavigationBarColor(colour);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(!dark);
        bars.setAppearanceLightNavigationBars(!dark);
    }
}
