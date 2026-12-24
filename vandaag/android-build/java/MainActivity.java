package io.github.zonnestralen.vandaag;

import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(VandaagPlugin.class);
        super.onCreate(savedInstanceState);
        // Capacitor on its own closes the app on "back"; first close the screen that is open.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView w = getBridge() == null ? null : getBridge().getWebView();
                if (w != null && w.canGoBack()) w.goBack(); else moveTaskToBack(true);
            }
        });
    }

    void bars(int colour, boolean dark) {
        getWindow().setStatusBarColor(colour);
        getWindow().setNavigationBarColor(colour);
        WindowInsetsControllerCompat b = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        b.setAppearanceLightStatusBars(!dark);
        b.setAppearanceLightNavigationBars(!dark);
    }
}
