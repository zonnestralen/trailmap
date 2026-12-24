package io.github.zonnestralen.charge;

import android.content.Intent;
import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ChargePlugin.class);
        registerPlugin(io.github.zonnestralen.look.Look.class);
        remember(getIntent());
        super.onCreate(savedInstanceState);
        ChargeAlert.schedule(this); // the evening notification also works before settings are ever saved

    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        remember(intent);
    }

    /** The notification's "Update battery %" button opens the app straight on the battery input. */
    void remember(Intent i) {
        if (i != null && i.getBooleanExtra("battery", false))
            Engine.prefs(this).edit().putBoolean("openBattery", true).apply();
    }
}
