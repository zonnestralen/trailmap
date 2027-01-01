package io.github.zonnestralen.webcamtv;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import androidx.mediarouter.app.MediaRouteChooserDialog;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManagerListener;

/** The screen's door to the TV: choose one, send it a message, hear what it says, stop. */
@CapacitorPlugin(name = "Tv")
public class TvPlugin extends Plugin implements SessionManagerListener<CastSession> {
    static final String NS = "urn:x-cast:io.github.zonnestralen.webcamtv";
    private CastContext cast;
    private String why = "";

    @Override
    public void load() {
        if (getContext().getString(R.string.receiver_id).isEmpty()) { why = "no-id"; return; }
        try {
            cast = CastContext.getSharedInstance(getContext());
            cast.getSessionManager().addSessionManagerListener(this, CastSession.class);
            CastSession s = session();
            if (s != null) listen(s);
        } catch (RuntimeException e) { cast = null; why = "no-play"; } // a phone without Google Play services
    }

    @Override
    protected void handleOnDestroy() { if (cast != null) cast.getSessionManager().removeSessionManagerListener(this, CastSession.class); }

    private CastSession session() {
        CastSession s = cast == null ? null : cast.getSessionManager().getCurrentCastSession();
        return s != null && s.isConnected() ? s : null;
    }

    private JSObject state(boolean connecting, boolean failed) {
        CastSession s = session();
        String name = s == null || s.getCastDevice() == null ? "" : s.getCastDevice().getFriendlyName();
        return new JSObject().put("ready", cast != null).put("why", why).put("connected", s != null).put("connecting", connecting).put("failed", failed).put("name", name);
    }

    private void listen(CastSession s) {
        try { s.setMessageReceivedCallbacks(NS, (device, ns, text) -> notifyListeners("said", new JSObject().put("text", text))); } catch (Exception e) { /* the connection just went */ }
    }

    private void on(CastSession s) { listen(s); notifyListeners("tv", state(false, false)); }
    private void off(boolean failed) { notifyListeners("tv", state(false, failed)); }

    @PluginMethod
    public void status(PluginCall call) { getActivity().runOnUiThread(() -> call.resolve(state(false, false))); }

    /** Google's own list of TVs nearby. Choosing one makes the connection. */
    @PluginMethod
    public void choose(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            if (cast == null) { call.reject("Casting is not available on this phone."); return; }
            if (session() != null) { call.resolve(); return; }
            try {
                MediaRouteChooserDialog d = new MediaRouteChooserDialog(getActivity());
                d.setRouteSelector(cast.getMergedSelector());
                d.show();
                call.resolve();
            } catch (RuntimeException e) { call.reject("The list of TVs could not be opened."); }
        });
    }

    @PluginMethod
    public void send(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            CastSession s = session();
            if (s == null) { call.reject("The TV is not connected."); return; }
            s.sendMessage(NS, call.getString("text", "")).setResultCallback(r -> { if (r.isSuccess()) call.resolve(); else call.reject("The TV did not answer."); });
        });
    }

    /** The YouTube app by name: a plain link goes wherever this phone sends YouTube links, which can be the browser, and only the app can cast. */
    @PluginMethod
    public void youtube(PluginCall call) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + Uri.encode(call.getString("id", "")))).setPackage("com.google.android.youtube");
        try { getActivity().startActivity(i); call.resolve(); } catch (ActivityNotFoundException | SecurityException e) { call.reject("no-app"); } // not installed or switched off
    }

    @PluginMethod
    public void stop(PluginCall call) {
        getActivity().runOnUiThread(() -> { if (cast != null) cast.getSessionManager().endCurrentSession(true); call.resolve(); });
    }

    @Override public void onSessionStarting(CastSession s) { notifyListeners("tv", state(true, false)); }
    @Override public void onSessionStarted(CastSession s, String id) { on(s); }
    @Override public void onSessionStartFailed(CastSession s, int error) { off(true); }
    @Override public void onSessionEnding(CastSession s) { }
    @Override public void onSessionEnded(CastSession s, int error) { off(false); }
    @Override public void onSessionResuming(CastSession s, String id) { }
    @Override public void onSessionResumed(CastSession s, boolean wasSuspended) { on(s); }
    @Override public void onSessionResumeFailed(CastSession s, int error) { off(false); }
    @Override public void onSessionSuspended(CastSession s, int reason) { off(false); }
}
