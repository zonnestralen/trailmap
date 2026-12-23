package io.github.zonnestralen.car;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser.MediaItem;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shows an app's information in Android Auto as a media app: a grid of tiles, and a tap reads one aloud or, without a voice, shows it large.
 * Android Auto only admits media apps from outside Google Play, hence this form.
 * Used by SpitsTracker and Luchtig; each gives its own tiles in load().
 */
public abstract class CarMediaService extends MediaBrowserService {
    private static final String ROOT = "root", TILES = "tiles";
    private static final int SIZE = 480;
    /** Android Auto may press Play by itself when it connects; that must not start talking. */
    private static final long QUIET_START_MS = 15000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    /** A tile as sent to the car. */
    private static final class Shown {
        Tile tile;
        Bitmap art;
        Uri uri;
    }

    // All on the main thread
    private List<Shown> shown = new ArrayList<>();
    private long loadedAt;          // elapsed time of the last good load, 0 = none
    private long loadedClock;       // the same on the clock
    private boolean loading;
    private final List<Runnable> waiting = new ArrayList<>();
    private String current;
    private boolean speaking;
    private int turn;
    private long started;

    private MediaSession session;
    private TextToSpeech tts;
    private boolean ttsReady, ttsFailed;
    private AudioManager audio;
    private AudioFocusRequest focus;

    /** The tab's name. */
    protected abstract String label();

    /** Fetches the tiles; runs in the background, may be slow, may throw. */
    protected abstract List<Tile> load() throws Exception;

    /** Whether a tap reads the tile aloud. If not, it shows the details and leaves the music alone. */
    protected boolean speaks() { return true; }

    /** How long tiles stay good, in ms. They are refreshed at this pace while the car is connected. */
    protected abstract long maxAge();

    @Override public void onCreate() {
        super.onCreate();
        started = SystemClock.elapsedRealtime();
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes voice = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        // "Transient": a podcast or music app pauses now and may go on by itself afterwards
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(voice)
                .setOnAudioFocusChangeListener(change -> { if (change < 0) hush(); }, main).build();
        if (speaks()) tts = new TextToSpeech(this, status -> main.post(() -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            ttsFailed = !ttsReady;
            if (!ttsReady) return;
            tts.setLanguage(Locale.UK);
            tts.setAudioAttributes(voice);
        }));
        if (tts != null) tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String u) { }
            @Override public void onDone(String u) { main.post(() -> said(u)); }
            @Override public void onError(String u) { main.post(() -> said(u)); }
        });
        session = new MediaSession(this, getClass().getSimpleName());
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (SystemClock.elapsedRealtime() - started < QUIET_START_MS && current == null) return;
                say(current);
            }
            @Override public void onPlayFromMediaId(String id, Bundle x) { say(id); }
            @Override public void onPlayFromSearch(String q, Bundle x) { search(q == null ? "" : q); }
            @Override public void onPause() { hush(); }
            @Override public void onStop() { hush(); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSkipToPrevious() { step(-1); }
        });
        state(PlaybackState.STATE_NONE);
        setSessionToken(session.getSessionToken());
        session.setActive(true);
        main.postDelayed(tick, maxAge());
    }

    @Override public void onDestroy() {
        hush();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (tts != null) tts.shutdown();
        session.release();
        super.onDestroy();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh(null);
            main.postDelayed(this, maxAge());
        }
    };

    // ---------- browsing

    @Override public BrowserRoot onGetRoot(String client, int uid, Bundle hints) {
        Bundle x = new Bundle();
        x.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        x.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2);
        x.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2); // tiles in a grid
        return new BrowserRoot(ROOT, x);
    }

    @Override public void onLoadChildren(String parent, Result<List<MediaItem>> result) {
        if (parent.equals(ROOT)) {
            MediaDescription d = new MediaDescription.Builder().setMediaId(TILES).setTitle(label()).build();
            result.sendResult(Collections.singletonList(new MediaItem(d, MediaItem.FLAG_BROWSABLE)));
            return;
        }
        if (!parent.equals(TILES)) { result.sendResult(new ArrayList<>()); return; }
        if (!shown.isEmpty()) { // show what is there, and refresh behind it
            result.sendResult(items());
            if (old()) refresh(null);
            return;
        }
        result.detach();
        refresh(() -> result.sendResult(items()));
    }

    private boolean old() { return loadedAt == 0 || SystemClock.elapsedRealtime() - loadedAt > maxAge(); }

    private List<MediaItem> items() {
        List<MediaItem> l = new ArrayList<>();
        for (Shown s : shown) l.add(new MediaItem(new MediaDescription.Builder().setMediaId(s.tile.id).setTitle(s.tile.title)
                .setSubtitle(s.tile.sub).setIconUri(s.uri).build(), MediaItem.FLAG_PLAYABLE));
        return l;
    }

    /** Loads the tiles again; one load at a time. then runs on the main thread when it is done, also after a failure. */
    private void refresh(Runnable then) {
        if (then != null) waiting.add(then);
        if (loading) return;
        loading = true;
        final List<Shown> before = shown;
        final boolean usable = loadedAt > 0 && SystemClock.elapsedRealtime() - loadedAt < 60 * 60000L;
        final String when = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(loadedClock));
        io.execute(() -> {
            List<Shown> l = new ArrayList<>();
            boolean ok = false;
            try {
                for (Tile t : load()) l.add(show(t));
                ok = !l.isEmpty();
            } catch (Throwable e) {
                Log.w("CarMedia", "load", e);
                l.clear();
                try {
                    String why = e.getMessage() == null || e instanceof java.io.IOException ? "No connection" : e.getMessage();
                    l.add(show(Tile.problem(why, usable ? "These numbers are from " + when : "Tap to try again")));
                } catch (Throwable never) { Log.w("CarMedia", "tile", never); }
                if (usable) for (Shown s : before) if (!s.tile.id.equals("problem")) l.add(s);
            }
            final boolean good = ok;
            main.post(() -> {
                loading = false;
                shown = l;
                if (good) { loadedAt = SystemClock.elapsedRealtime(); loadedClock = System.currentTimeMillis(); }
                List<Runnable> w = new ArrayList<>(waiting);
                waiting.clear();
                if (w.isEmpty() || !before.isEmpty()) notifyChildrenChanged(TILES);
                for (Runnable r : w) r.run();
            });
        });
    }

    private Shown show(Tile t) throws Exception {
        Shown s = new Shown();
        s.tile = t;
        s.art = t.picture instanceof Bitmap ? (Bitmap) t.picture : draw(t);
        s.uri = CarPics.save(this, t.id, s.art, System.currentTimeMillis());
        return s;
    }

    /** The picture of a tile: a line on top, the value as large as fits, and a line below. */
    private static Bitmap draw(Tile t) {
        Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF17191E);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(t.color);
        c.drawRect(0, 0, SIZE, 14, p);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setColor(0xFFC9CDD6);
        text(c, p, t.top, 46, 96);
        p.setColor(0xFFFFFFFF);
        text(c, p, t.low, 46, 420);
        p.setColor(t.color);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        text(c, p, t.big, 190, 300);
        return b;
    }

    private static void text(Canvas c, Paint p, String s, float size, float y) {
        p.setTextSize(size);
        float w = p.measureText(s), room = SIZE - 48;
        if (w > room) p.setTextSize(size * room / w);
        c.drawText(s, SIZE / 2f, y, p);
    }

    // ---------- speaking

    private Shown find(String id) {
        for (Shown s : shown) if (s.tile.id.equals(id)) return s;
        return shown.isEmpty() ? null : shown.get(0);
    }

    private void step(int by) {
        if (shown.isEmpty()) return;
        int at = shown.indexOf(find(current));
        say(shown.get(((at + by) % shown.size() + shown.size()) % shown.size()).tile.id);
    }

    /** "Play Rotterdam on SpitsTracker": the tile with that word, else the first. */
    private void search(String q) {
        String k = q.toLowerCase(Locale.ROOT).trim();
        if (shown.isEmpty()) { refresh(() -> { if (!shown.isEmpty()) search(q); }); return; }
        for (Shown s : shown) if (!k.isEmpty() && (s.tile.title + " " + s.tile.top + " " + s.tile.speech).toLowerCase(Locale.ROOT).contains(k)) { say(s.tile.id); return; }
        say(shown.get(0).tile.id);
    }

    private void say(String id) {
        int mine = ++turn;
        speaking = false;
        if (tts != null) tts.stop();
        if ((old() || "problem".equals(id)) && !(ttsFailed && !shown.isEmpty())) { // never read out old numbers as if they were new
            state(PlaybackState.STATE_BUFFERING);
            refresh(() -> { if (mine == turn) speak(id, mine, 0); });
        } else speak(id, mine, 0);
    }

    private void speak(String id, int mine, int tries) {
        Shown s = find(id);
        if (s == null) { state(PlaybackState.STATE_NONE); return; }
        current = s.tile.id;
        String from = old() && !s.tile.id.equals("problem") ? "No connection. This is from " + new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(loadedClock)) + ". " : "";
        String sub = speaks() ? s.tile.sub : from + s.tile.speech; // without a voice the full text goes on the screen
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID, s.tile.id)
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.tile.title).putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, s.tile.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, sub).putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, s.art).build());
        if (!speaks()) { state(PlaybackState.STATE_PAUSED); return; }
        if (!ttsReady) { // the voice needs a moment after the start
            if (ttsFailed || tries > 20) { state(PlaybackState.STATE_PAUSED); return; }
            state(PlaybackState.STATE_BUFFERING);
            main.postDelayed(() -> { if (mine == turn) speak(id, mine, tries + 1); }, 250);
            return;
        }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { state(PlaybackState.STATE_PAUSED); return; } // a phone call
        speaking = true;
        state(PlaybackState.STATE_PLAYING);
        if (tts.speak(from + s.tile.speech, TextToSpeech.QUEUE_FLUSH, null, "" + mine) != TextToSpeech.SUCCESS) { said("" + mine); return; }
        main.postDelayed(() -> said("" + mine), 90000); // a voice that never reports back must not keep the music away
    }

    private void said(String utterance) {
        if (speaking && utterance.equals("" + turn)) hush();
    }

    /** Stops talking and gives the sound back. The tile stays on the screen. */
    private void hush() {
        turn++;
        speaking = false;
        if (tts != null) tts.stop();
        audio.abandonAudioFocusRequest(focus);
        state(current == null ? PlaybackState.STATE_NONE : PlaybackState.STATE_PAUSED);
    }

    private void state(int s) {
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                        | PlaybackState.ACTION_PLAY_FROM_SEARCH | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(s, PlaybackState.PLAYBACK_POSITION_UNKNOWN, s == PlaybackState.STATE_PLAYING ? 1f : 0f).build());
    }
}
