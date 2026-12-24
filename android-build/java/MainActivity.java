package io.github.zonnestralen.trailmap;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import com.getcapacitor.BridgeActivity;
import java.util.ArrayList;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(LocalFilesPlugin.class);
        registerPlugin(HeartRatePlugin.class);
        registerPlugin(io.github.zonnestralen.look.Look.class);
        super.onCreate(savedInstanceState); // BridgeActivity also calls onNewIntent(getIntent()) here
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receive(intent);
    }

    /** GPX files shared to TrailMap (Share -> TrailMap) or opened with it. Files are read later, one at a time. */
    private void receive(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        // Reopened from Recents: Android hands over the original share again. Don't import it twice.
        if ((intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        ArrayList<Uri> uris = new ArrayList<>();
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            uris.add(intent.getData());
        }
        if (uris.isEmpty()) return;
        intent.setAction(null); // don't import the same files again on rotation
        LocalFilesPlugin.addShared(uris);
    }
}
