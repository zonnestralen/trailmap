package io.github.zonnestralen.vista;

import android.graphics.Bitmap;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.service.media.MediaBrowserService;

import java.util.ArrayList;
import java.util.List;

/**
 * Android Auto "media" source: the current aerial photo as artwork, plus lists of NYT articles
 * whose read-aloud audio Vista plays itself (or, without audio, opens in the NYT app).
 * Android Auto lets sideloaded media apps run when "Unknown sources" is on in its developer settings.
 */
public class VistaMediaService extends MediaBrowserService implements Vista.Listener {
    private static final String ROOT = "root";
    private static final String ITEM = "here";
    private static final String SAVED = "nyt:saved";
    private static final String TOP = "nyt:top";
    private static final String REMOVE = "remove";
    private String currentUrl;
    private static final String FEED = "feed:";
    private static final String OPEN = "open:";
    private final java.util.Map<String, String> titles = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor();
    private MediaSession session;
    private Vista vista;
    private boolean playing = false;

    @Override public void onCreate() {
        super.onCreate();
        vista = Vista.get(this);
        session = new MediaSession(this, "Vista");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (player != null) { if (focus()) { player.start(); state(PlaybackState.STATE_PLAYING); } }
                else setPlaying(true);
            }
            @Override public void onPlayFromMediaId(String id, Bundle extras) {
                if (id != null && id.startsWith(OPEN)) openArticle(id);
                else { stopAudio(); audioTitle = null; currentUrl = null; setPlaying(true); onVistaChanged(); }
            }
            @Override public void onPause() {
                if (player != null) { player.pause(); state(PlaybackState.STATE_PAUSED); }
                else setPlaying(false);
            }
            @Override public void onStop() { stopAudio(); audioTitle = null; currentUrl = null; setPlaying(false); onVistaChanged(); }
            @Override public void onSeekTo(long pos) {
                if (player != null) { player.seekTo((int) pos); state(player.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED); }
            }
            @Override public void onRewind() { if (player != null) onSeekTo(Math.max(0, player.getCurrentPosition() - 15_000)); }
            @Override public void onFastForward() { if (player != null) onSeekTo(player.getCurrentPosition() + 30_000); }
            @Override public void onCustomAction(String action, Bundle extras) { if (REMOVE.equals(action)) removeCurrent(); }
            @Override public void onSkipToNext() { if (player == null) vista.next(); else onFastForward(); }
        });
        setSessionToken(session.getSessionToken());
        session.setActive(true);
        setPlaying(false);
        vista.addListener(this);
        vista.start();
        onVistaChanged();
        io.execute(() -> Nyt.get(this).popularWithAudio()); // warm up: checking pages for audio takes a while
    }

    @Override public void onDestroy() {
        stopAudio();
        vista.removeListener(this);
        vista.stop();
        session.setActive(false);
        session.release();
        super.onDestroy();
    }

    private void setPlaying(boolean p) {
        playing = p;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(p ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, p ? 1f : 0f)
                .build());
    }

    @Override public void onVistaChanged() {
        if (player != null || audioTitle != null) { notifyChildrenChanged(ROOT); return; } // keep the article on screen
        Vista.Shown s = vista.shown();
        MediaMetadata.Builder m = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID, ITEM);
        if (s != null) {
            String uri = ArtProvider.uri(s.version).toString();
            m.putString(MediaMetadata.METADATA_KEY_TITLE, s.photo.title)
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, s.photo.title)
             .putString(MediaMetadata.METADATA_KEY_ARTIST, s.photo.distance())
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, s.photo.distance())
             .putString(MediaMetadata.METADATA_KEY_ALBUM, "Photo: " + s.photo.credit())
             .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, uri)
             .putString(MediaMetadata.METADATA_KEY_ART_URI, uri)
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, uri)
             .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, thumb(s.bitmap));
        } else {
            m.putString(MediaMetadata.METADATA_KEY_TITLE, "Vista")
             .putString(MediaMetadata.METADATA_KEY_ARTIST, vista.status());
        }
        session.setMetadata(m.build());
        notifyChildrenChanged(ROOT);
    }

    // ---------- Playing an article's audio inside Vista ----------

    private android.media.MediaPlayer player;
    private android.media.AudioFocusRequest focusRequest;
    private String audioTitle;

    private boolean focus() {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        if (focusRequest == null) {
            focusRequest = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(speech())
                    .setOnAudioFocusChangeListener(ch -> {
                        if (player == null) return;
                        if (ch == android.media.AudioManager.AUDIOFOCUS_LOSS || ch == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            if (player.isPlaying()) { player.pause(); state(PlaybackState.STATE_PAUSED); }
                        }
                    }).build();
        }
        return am.requestAudioFocus(focusRequest) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private static android.media.AudioAttributes speech() {
        return new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    private void stopAudio() {
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (focusRequest != null) {
            ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocusRequest(focusRequest);
        }
    }

    private void state(int st) {
        long pos = PlaybackState.PLAYBACK_POSITION_UNKNOWN;
        try { if (player != null) pos = player.getCurrentPosition(); } catch (Exception ignored) {}
        PlaybackState.Builder b = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(st, pos, st == PlaybackState.STATE_PLAYING ? 1f : 0f);
        if (currentUrl != null && Nyt.get(this).isSaved(currentUrl)) {
            b.addCustomAction(new PlaybackState.CustomAction.Builder(REMOVE, "Remove from Listen later", R.drawable.ic_remove).build());
        }
        session.setPlaybackState(b.build());
    }

    private void removeCurrent() {
        if (currentUrl == null) return;
        Nyt nyt = Nyt.get(this);
        nyt.remove(currentUrl);
        nyt.log("Removed from Listen later: " + audioTitle);
        notifyChildrenChanged(SAVED);
        notifyChildrenChanged(ROOT);
        state(player != null && player.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
    }

    private void articleMeta(String id, String title, String line, long durationMs) {
        MediaMetadata.Builder m = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id)
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, line)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, line);
        if (durationMs > 0) m.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        session.setMetadata(m.build());
    }

    /** Finds the article's audio and plays it here; if there is none, opens the article in the NYT app. */
    private void openArticle(String mediaId) {
        final String url = mediaId.substring(OPEN.length());
        final String title = titles.containsKey(mediaId) ? titles.get(mediaId) : Nyt.titleFromUrl(url);
        final Nyt nyt = Nyt.get(this);
        stopAudio();
        audioTitle = title;
        currentUrl = url;
        articleMeta(mediaId, title, "Looking for the audio…", 0);
        state(PlaybackState.STATE_CONNECTING);
        nyt.log("Car: " + title);
        io.execute(() -> {
            String audio = nyt.findAudio(url);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (!title.equals(audioTitle)) return; // another article was picked meanwhile
                if (audio == null) {
                    nyt.log("  no audio file found: opening the NYT app instead");
                    nyt.openInNytApp(url, title);
                    articleMeta(mediaId, title, "Opened in the NYT app on your phone", 0);
                    state(PlaybackState.STATE_PAUSED);
                    return;
                }
                playAudio(mediaId, title, audio);
            });
        });
    }

    private void playAudio(String mediaId, String title, String audio) {
        Nyt nyt = Nyt.get(this);
        try {
            android.media.MediaPlayer mp = new android.media.MediaPlayer();
            player = mp;
            mp.setAudioAttributes(speech());
            mp.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(audio);
            mp.setOnPreparedListener(p -> {
                if (player != p) return;
                articleMeta(mediaId, title, "NYT · read aloud", p.getDuration());
                if (focus()) { p.start(); state(PlaybackState.STATE_PLAYING); nyt.log("  playing in Vista"); }
                else { state(PlaybackState.STATE_PAUSED); nyt.log("  audio ready, but another app holds the audio"); }
            });
            mp.setOnCompletionListener(p -> { state(PlaybackState.STATE_STOPPED); nyt.log("  finished"); });
            mp.setOnErrorListener((p, what, extra) -> {
                nyt.log("  could not play the audio (" + what + "/" + extra + ")");
                state(PlaybackState.STATE_ERROR);
                return true;
            });
            mp.prepareAsync();
            state(PlaybackState.STATE_BUFFERING);
        } catch (Exception e) {
            nyt.log("  could not play: " + e.getMessage());
            state(PlaybackState.STATE_ERROR);
        }
    }

    private MediaBrowser.MediaItem folder(String id, String title, String subtitle) {
        Bundle ex = new Bundle();
        ex.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1); // articles as a list
        MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(title)
                .setSubtitle(subtitle).setExtras(ex).build();
        return new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private List<MediaBrowser.MediaItem> articles(List<Nyt.Article> list) {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        for (Nyt.Article a : list) {
            String id = OPEN + a.url;
            titles.put(id, a.title);
            MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(a.title)
                    .setSubtitle("NYT").build();
            items.add(new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_PLAYABLE));
        }
        return items;
    }

    /** Small copy only: metadata travels over Binder, which has a 1 MB limit. */
    private static Bitmap thumb(Bitmap b) {
        int w = 320, h = Math.max(1, Math.round(b.getHeight() * (320f / b.getWidth())));
        return Bitmap.createScaledBitmap(b, w, h, true).copy(Bitmap.Config.RGB_565, false);
    }

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        Bundle extras = new Bundle();
        // Ask Android Auto for big grid tiles instead of a list.
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2);
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1);
        return new BrowserRoot(ROOT, extras);
    }

    @Override public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        if (ROOT.equals(parentId)) {
            Vista.Shown s = vista.shown();
            MediaDescription.Builder d = new MediaDescription.Builder().setMediaId(ITEM);
            if (s != null) {
                d.setTitle(s.photo.title).setSubtitle(s.photo.distance()).setIconUri(ArtProvider.uri(s.version));
            } else {
                d.setTitle("Vista").setSubtitle(vista.status());
            }
            items.add(new MediaBrowser.MediaItem(d.build(), MediaBrowser.MediaItem.FLAG_PLAYABLE));
            int n = Nyt.get(this).saved().size();
            items.add(folder(SAVED, "NYT: Listen later", n + (n == 1 ? " article" : " articles")));
            items.add(folder(TOP, "NYT: Top 5 with audio", "Most viewed, read aloud"));
            for (String[] f : Nyt.FEEDS) items.add(folder(FEED + f[0], f[1], "Latest articles"));
        } else if (SAVED.equals(parentId)) {
            items.addAll(articles(Nyt.get(this).saved()));
        } else if (TOP.equals(parentId)) {
            result.detach();
            io.execute(() -> result.sendResult(articles(Nyt.get(this).popularWithAudio())));
            return;
        } else if (parentId.startsWith(FEED)) {
            result.detach();
            final String key = parentId.substring(FEED.length());
            io.execute(() -> result.sendResult(articles(Nyt.get(this).feed(key))));
            return;
        }
        result.sendResult(items);
    }
}
