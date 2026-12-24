package io.github.zonnestralen.weerjaren;

import android.content.Intent;
import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(WeerjarenPlugin.class);
        registerPlugin(io.github.zonnestralen.look.Look.class);
        super.onCreate(savedInstanceState);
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
}
