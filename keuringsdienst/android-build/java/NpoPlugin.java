package io.github.zonnestralen.keuringsdienst;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Two small doors for the web UI:
 *  get(url)  - reads NPO Start's public episode data (native, so no CORS trouble in the WebView)
 *  open(url) - opens an episode's play link in the NPO Start app (falls back to the browser)
 */
@CapacitorPlugin(name = "Npo")
public class NpoPlugin extends Plugin {
    static final String API = "https://npo.nl/start/api/domain/";
    static final String NPO_APP = "nl.uitzendinggemist";
    static final ExecutorService BG = Executors.newSingleThreadExecutor();

    @PluginMethod
    public void get(PluginCall call) {
        final String url = call.getString("url", "");
        if (!url.startsWith(API)) { call.reject("Only NPO Start data can be read"); return; }
        BG.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                c.setRequestProperty("Accept", "application/json");
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Keuringsdienst/1.0");
                int code = c.getResponseCode();
                InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                JSObject r = new JSObject();
                r.put("status", code);
                r.put("body", new String(out.toByteArray(), StandardCharsets.UTF_8));
                call.resolve(r);
            } catch (Exception e) {
                call.reject("No connection with NPO: " + e.getMessage());
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url", "");
        if (!url.startsWith("https://npo.nl/")) { call.reject("Not an NPO link"); return; }
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.setPackage(NPO_APP);
        JSObject r = new JSObject();
        try {
            getActivity().startActivity(i);
            r.put("app", true);
        } catch (ActivityNotFoundException e) {
            i.setPackage(null);
            try {
                getActivity().startActivity(i);
                r.put("app", false);
            } catch (ActivityNotFoundException e2) {
                call.reject("Nothing can open this link");
                return;
            }
        }
        call.resolve(r);
    }
}
