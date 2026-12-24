package io.github.zonnestralen.klimaat;

import android.content.Intent;
import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle b) {
        registerPlugin(ClimatePlugin.class);
        registerPlugin(io.github.zonnestralen.look.Look.class);
        if (b == null) remember(getIntent());
        super.onCreate(b);
        Check.schedule(this);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        remember(i);
    }

    private void remember(Intent i) {
        if (i != null && i.getStringExtra("room") != null) ClimatePlugin.openRoom = i.getStringExtra("room");
    }
}
