package io.github.zonnestralen.trailmap;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import com.getcapacitor.BridgeActivity;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(LocalFilesPlugin.class);
        super.onCreate(savedInstanceState); // BridgeActivity also calls onNewIntent(getIntent()) here
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receive(intent);
    }

    /** GPX files shared to TrailMap (Share -> TrailMap) or opened with it. */
    private void receive(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        final ArrayList<Uri> uris = new ArrayList<>();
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
        intent.setAction(null); // don't import the same file again on rotation
        new Thread(() -> {
            for (Uri u : uris) {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    LocalFilesPlugin.addShared(nameOf(u), new String(out.toByteArray(), StandardCharsets.UTF_8), null);
                } catch (Exception e) {
                    LocalFilesPlugin.addShared(nameOf(u), null, String.valueOf(e.getMessage()));
                }
            }
        }).start();
    }

    private String nameOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        String p = u.getLastPathSegment();
        return p != null ? p : "shared.gpx";
    }
}
