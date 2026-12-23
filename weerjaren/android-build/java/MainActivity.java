package io.github.zonnestralen.weerjaren;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(WeerjarenPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
