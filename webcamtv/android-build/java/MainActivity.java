package io.github.zonnestralen.webcamtv;

import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebChromeClient;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(io.github.zonnestralen.look.Look.class);
        registerPlugin(TvPlugin.class);
        super.onCreate(savedInstanceState);
        // Android can restart the screen just as the page asks for the location. Capacitor then crashes on the old screen; the new one asks again.
        getBridge().getWebView().setWebChromeClient(new BridgeWebChromeClient(getBridge()) {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                try {
                    super.onGeolocationPermissionsShowPrompt(origin, callback);
                } catch (IllegalStateException e) {
                    callback.invoke(origin, false, false);
                }
            }
        });
        // Capacitor on its own closes the app on "back"; first close settings.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView w = getBridge() == null ? null : getBridge().getWebView();
                if (w != null && w.canGoBack()) w.goBack(); else moveTaskToBack(true);
            }
        });
    }
}
