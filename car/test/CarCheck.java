package io.github.zonnestralen.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/** Drives a car service the way Android Auto does: connect, browse, tap. Keeps the pictures. */
public final class CarCheck {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final MediaBrowser b;
    private MediaController control;
    private volatile List<MediaBrowser.MediaItem> got;

    public CarCheck(Class<?> service) throws Exception {
        MediaBrowser[] made = new MediaBrowser[1];
        main(() -> { made[0] = new MediaBrowser(c, new ComponentName(c, service), new MediaBrowser.ConnectionCallback(), null); made[0].connect(); });
        b = made[0];
        until("connection", 20, b::isConnected);
        main(() -> control = new MediaController(c, b.getSessionToken()));
        assertEquals("tabs", 1, children(b.getRoot()).size());
    }

    private static void main(Runnable r) { InstrumentationRegistry.getInstrumentation().runOnMainSync(r); }

    private static void until(String what, int sec, Callable<Boolean> ok) throws Exception {
        for (int i = 0; i < sec * 10; i++) { if (ok.call()) return; SystemClock.sleep(100); }
        throw new AssertionError("no " + what + " after " + sec + " s");
    }

    private List<MediaBrowser.MediaItem> children(String parent) throws Exception {
        got = null;
        main(() -> { b.unsubscribe(parent); b.subscribe(parent, new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String p, List<MediaBrowser.MediaItem> l) { got = new ArrayList<>(l); }
        }); });
        until("list " + parent, 90, () -> got != null);
        return got;
    }

    /** The tiles, with their pictures saved as files. */
    public List<MediaBrowser.MediaItem> tiles() throws Exception {
        List<MediaBrowser.MediaItem> l = children("tiles");
        for (MediaBrowser.MediaItem i : l) {
            assertTrue(i.isPlayable());
            Log.i("Smoke", i.getMediaId() + " | " + i.getDescription().getTitle() + " | " + i.getDescription().getSubtitle());
            assertEquals("content", i.getDescription().getIconUri().getScheme());
            try (InputStream in = c.getContentResolver().openInputStream(i.getDescription().getIconUri());
                 FileOutputStream o = new FileOutputStream(new File(c.getExternalFilesDir(null), i.getMediaId() + ".png"))) {
                Bitmap p = BitmapFactory.decodeStream(in);
                assertTrue(p.getWidth() >= 400);
                p.compress(Bitmap.CompressFormat.PNG, 100, o);
            }
        }
        return l;
    }

    private int state() { PlaybackState s = control.getPlaybackState(); return s == null ? -1 : s.getState(); }

    /** Taps a tile and waits until the expected one has been read out. */
    public void tap(String on, String id) throws Exception {
        boolean[] spoke = new boolean[1];
        long t0 = SystemClock.elapsedRealtime();
        main(() -> control.getTransportControls().playFromMediaId(on, new Bundle()));
        until("answer to a tap on " + on, 90, () -> {
            spoke[0] |= state() == PlaybackState.STATE_PLAYING;
            return control.getMetadata() != null && id.equals(control.getMetadata().getString("android.media.metadata.MEDIA_ID"))
                    && state() == PlaybackState.STATE_PAUSED && (spoke[0] || SystemClock.elapsedRealtime() - t0 > 5000);
        });
        Log.i("Smoke", "tapped " + id + ", voice " + (spoke[0] ? "worked" : "not available here"));
    }

    /** Taps a tile of an app without a voice: the details appear, nothing plays and the music keeps the sound. */
    public void show(String id) throws Exception {
        main(() -> control.getTransportControls().playFromMediaId(id, new Bundle()));
        android.media.AudioManager audio = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        for (int i = 0; i < 30; i++) {
            SystemClock.sleep(100);
            assertFalse("plays " + id, state() == PlaybackState.STATE_PLAYING || audio.isMusicActive());
        }
        assertEquals(id, control.getMetadata().getString("android.media.metadata.MEDIA_ID"));
        assertEquals(PlaybackState.STATE_PAUSED, state());
        Log.i("Smoke", "silent " + id + ": " + control.getMetadata().getString("android.media.metadata.DISPLAY_SUBTITLE"));
    }

    /** Android Auto may press Play when it connects: nothing may start talking. */
    public void quietStart() throws Exception {
        main(() -> control.getTransportControls().play());
        for (int i = 0; i < 10; i++) { SystemClock.sleep(200); assertFalse("talks at the start", state() == PlaybackState.STATE_PLAYING || state() == PlaybackState.STATE_BUFFERING); }
    }

    public void close() { main(b::disconnect); }
}
