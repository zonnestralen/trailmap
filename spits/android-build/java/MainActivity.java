package io.github.zonnestralen.spits;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(SpitsPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
