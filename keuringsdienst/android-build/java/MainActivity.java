package io.github.zonnestralen.keuringsdienst;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(NpoPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
