package io.github.zonnestralen.evidesnieuws;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(io.github.zonnestralen.look.Look.class);
        super.onCreate(savedInstanceState);
    }
}
