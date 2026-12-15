package io.github.zonnestralen.vista;

import android.graphics.Bitmap;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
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
    private static final String HIST = "nyt:history";
    private static final String TOPIC = "nyt:topic:";
    private static final String GEARHEAD = "com.google.android.projection.gearhead";
    private long lastCarHello = 0;
    private static final String REMOVE = "remove";
    private String currentUrl;
    private static final String FEED = "feed:";
    private static final String OPEN = "open:";
    private final java.util.Map<String, String> titles = new java.util.concurrent.ConcurrentHashMap<>();
    /** Which list an article was picked from (SAVED or TOP), for autoplay of the next one. */
    private final java.util.Map<String, String> fromList = new java.util.concurrent.ConcurrentHashMap<>();
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable savePos = new Runnable() {
        @Override public void run() {
            savePosition();
            ticker.postDelayed(this, 10_000);
        }
    };
    private final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor();
    private MediaSession session;
    private Vista vista;
    private boolean playing = false;

    @Override public void onCreate() {
        super.onCreate();
        vista = Vista.get(this);
        session = new MediaSession(this, "NYT Player");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (player != null) { if (focus()) { player.start(); state(PlaybackState.STATE_PLAYING); } }
                else if (!resumeLast("Play")) setPlaying(true);
            }
            @Override public void onPlayFromMediaId(String id, Bundle extras) {
                if (id != null && extras != null && extras.getString("title") != null) titles.put(id, extras.getString("title"));
                if (id != null && id.startsWith(OPEN) && extras != null && extras.getString("list") != null)
                    fromList.put(id.substring(OPEN.length()), "top".equals(extras.getString("list")) ? TOP
                            : extras.getString("list").startsWith("topic:") ? "nyt:" + extras.getString("list") : SAVED);
                else if (id != null && id.startsWith(OPEN) && extras != null && extras.getString("title") != null)
                    fromList.remove(id.substring(OPEN.length())); // played from history: no autoplay after it
                if (id != null && id.startsWith(OPEN)) openArticle(id);
                else { stopAudio(); audioTitle = null; currentUrl = null; setPlaying(true); onVistaChanged(); }
            }
            @Override public void onPause() {
                if (player != null) { player.pause(); savePosition(); state(PlaybackState.STATE_PAUSED); }
                else setPlaying(false);
            }
            @Override public void onStop() {
                boolean had = player != null;
                savePosition();
                stopAudio(); audioTitle = null; currentUrl = null; setPlaying(false); onVistaChanged();
                if (had) updateForeground(PlaybackState.STATE_STOPPED);
            }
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
    }

    // ---------- Keep playing with the screen off (phone use, outside Android Auto) ----------

    private static final String CHANNEL = "playback";
    private static final String ACT_TOGGLE = "io.github.zonnestralen.vista.TOGGLE";
    private static final String ACT_STOP = "io.github.zonnestralen.vista.STOP";
    private boolean foreground = false;

    @Override public int onStartCommand(android.content.Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACT_TOGGLE.equals(a)) {
            if (player != null && player.isPlaying()) session.getController().getTransportControls().pause();
            else session.getController().getTransportControls().play();
        } else if (ACT_STOP.equals(a)) {
            session.getController().getTransportControls().stop();
        }
        return START_NOT_STICKY;
    }

    private android.app.Notification notification(boolean playing) {
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new android.app.NotificationChannel(CHANNEL, "Playing articles",
                    android.app.NotificationManager.IMPORTANCE_LOW));
        }
        int imm = android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT;
        android.app.PendingIntent toggle = android.app.PendingIntent.getService(this, 1,
                new android.content.Intent(this, VistaMediaService.class).setAction(ACT_TOGGLE), imm);
        android.app.PendingIntent stop = android.app.PendingIntent.getService(this, 2,
                new android.content.Intent(this, VistaMediaService.class).setAction(ACT_STOP), imm);
        android.app.PendingIntent open = android.app.PendingIntent.getActivity(this, 3,
                new android.content.Intent(this, MainActivity.class), imm);
        return new android.app.Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(audioTitle == null ? "NYT Player" : audioTitle)
                .setContentText("NYT · read aloud")
                .setContentIntent(open)
                .setOngoing(playing)
                .addAction(new android.app.Notification.Action.Builder(null, playing ? "Pause" : "Play", toggle).build())
                .addAction(new android.app.Notification.Action.Builder(null, "Stop", stop).build())
                .setStyle(new android.app.Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1))
                .build();
    }

    /** Called on every player state change. */
    private void updateForeground(int st) {
        try {
            if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                if (!foreground) {
                    startForegroundService(new android.content.Intent(this, VistaMediaService.class));
                    foreground = true;
                }
                if (Build.VERSION.SDK_INT >= 29) startForeground(7, notification(true), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                else startForeground(7, notification(true));
            } else if (st == PlaybackState.STATE_PAUSED && foreground) {
                stopForeground(STOP_FOREGROUND_DETACH);
                getSystemService(android.app.NotificationManager.class).notify(7, notification(false));
                foreground = false;
            } else if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_ERROR || st == PlaybackState.STATE_NONE) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                getSystemService(android.app.NotificationManager.class).cancel(7);
                foreground = false;
                stopSelf();
            }
        } catch (Exception e) {
            Nyt.get(this).log("  background playback: " + e.getClass().getSimpleName());
        }
    }

    @Override public void onDestroy() {
        try { getSystemService(android.app.NotificationManager.class).cancel(7); } catch (Exception ignored) {}
        savePosition();
        ticker.removeCallbacks(savePos);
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
        if (player != null || audioTitle != null) { // keep the article on screen, with the new photo
            if (metaId != null) articleMeta(metaId, metaTitle, metaLine, metaDur);
            notifyChildrenChanged(ROOT);
            return;
        }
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

    /** Remembers where the current article is, so it resumes there next time. */
    private void savePosition() {
        try {
            if (player != null && currentUrl != null && prepared) {
                long p = player.getCurrentPosition();
                if (p > 0) Nyt.get(this).setPosition(currentUrl, p);
            }
        } catch (Exception ignored) {}
    }

    private boolean prepared = false;

    private void stopAudio() {
        prepared = false;
        ticker.removeCallbacks(savePos);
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
        if (player != null || st == PlaybackState.STATE_STOPPED) updateForeground(st);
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

    private String metaId, metaTitle, metaLine;
    private long metaDur;

    private void articleMeta(String id, String title, String line, long durationMs) {
        metaId = id; metaTitle = title; metaLine = line; metaDur = durationMs;
        MediaMetadata.Builder m = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id)
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, line)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, line);
        if (durationMs > 0) m.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        Vista.Shown s = vista.shown(); // the aerial photo of where you are, as album art
        if (s != null) {
            String uri = ArtProvider.uri(s.version).toString();
            m.putString(MediaMetadata.METADATA_KEY_ALBUM, s.photo.title)
             .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, uri)
             .putString(MediaMetadata.METADATA_KEY_ART_URI, uri)
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, uri)
             .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, thumb(s.bitmap));
        }
        session.setMetadata(m.build());
    }

    /** Finds the article's audio and plays it here; if there is none, opens the article in the NYT app. */
    private void openArticle(String mediaId) {
        final String url = mediaId.substring(OPEN.length());
        final String title = titles.containsKey(mediaId) ? titles.get(mediaId) : Nyt.titleFromUrl(url);
        final Nyt nyt = Nyt.get(this);
        savePosition();
        stopAudio();
        audioTitle = title;
        currentUrl = url;
        articleMeta(mediaId, title, "Looking for the audio…", 0);
        state(PlaybackState.STATE_CONNECTING);
        nyt.log("Car: " + title);
        nyt.setLast(url, title, fromList.get(url));
        nyt.addHistory(url, title, false);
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
                prepared = true;
                String url = mediaId.substring(OPEN.length());
                int dur = p.getDuration();
                nyt.setDuration(url, dur);
                long at = nyt.position(url);
                if (at > 5000 && (dur <= 0 || at < dur - 15_000)) {
                    p.seekTo((int) at);
                    nyt.log("  resuming at " + (at / 60000) + ":" + String.format(java.util.Locale.US, "%02d", (at / 1000) % 60));
                }
                articleMeta(mediaId, title, "NYT · " + nyt.status(url), dur);
                ticker.removeCallbacks(savePos);
                ticker.postDelayed(savePos, 10_000);
                if (focus()) { p.start(); state(PlaybackState.STATE_PLAYING); nyt.log("  playing"); }
                else { state(PlaybackState.STATE_PAUSED); nyt.log("  audio ready, but another app holds the audio"); }
            });
            mp.setOnCompletionListener(p -> { if (player == p) finished(mediaId.substring(OPEN.length())); });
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

    /** Starts the last unfinished article again (where it stopped). False if there is none. */
    private boolean resumeLast(String why) {
        Nyt nyt = Nyt.get(this);
        String url = nyt.lastUrl();
        if (url == null || nyt.heard(url)) return false;
        String title = nyt.lastTitle() != null ? nyt.lastTitle() : Nyt.titleFromUrl(url);
        String list = nyt.lastList();
        if (!list.isEmpty()) fromList.put(url, list);
        nyt.log(why + ": resuming " + title);
        titles.put(OPEN + url, title);
        openArticle(OPEN + url);
        return true;
    }

    /** An article ended: mark it heard; from Listen later, drop it and start the next one in that list. */
    private void finished(String url) {
        Nyt nyt = Nyt.get(this);
        nyt.log("  finished");
        nyt.setHeard(url);
        nyt.addHistory(url, audioTitle != null ? audioTitle : Nyt.titleFromUrl(url), true);
        notifyChildrenChanged(HIST);
        String list = fromList.get(url);
        boolean wasSaved = nyt.isSaved(url);
        if (wasSaved) { nyt.remove(url); nyt.log("  removed from Listen later"); }
        Nyt.Article next = null;
        if (SAVED.equals(list) || (list == null && wasSaved)) {
            List<Nyt.Article> saved = nyt.saved();
            if (!saved.isEmpty()) { next = saved.get(0); list = SAVED; }
        } // Top 10 and topic lists: no autoplay, Chris picks each article himself.
        if (list != null && list.startsWith(TOPIC)) notifyChildrenChanged(list);
        notifyChildrenChanged(SAVED);
        notifyChildrenChanged(TOP);
        notifyChildrenChanged(ROOT);
        if (next == null) {
            nyt.log("  end of the list");
            stopAudio();
            state(PlaybackState.STATE_STOPPED);
            return;
        }
        nyt.log("Next: " + next.title);
        String id = OPEN + next.url;
        titles.put(id, next.title);
        fromList.put(next.url, list);
        openArticle(id);
    }

    private MediaBrowser.MediaItem folder(String id, String title, String subtitle) {
        Bundle ex = new Bundle();
        ex.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1); // articles as a list
        MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(title)
                .setSubtitle(subtitle).setExtras(ex).build();
        return new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private List<MediaBrowser.MediaItem> articles(List<Nyt.Article> list, String from) {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        Nyt nyt = Nyt.get(this);
        for (Nyt.Article a : list) {
            String id = OPEN + a.url;
            titles.put(id, a.title);
            if (from != null) fromList.put(a.url, from);
            String st = nyt.status(a.url);
            MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(a.title)
                    .setSubtitle(st.isEmpty() ? "NYT" : st).build();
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
        boolean newDrive = System.currentTimeMillis() - lastCarHello > 10 * 60_000L;
        if (GEARHEAD.equals(clientPackageName)) lastCarHello = System.currentTimeMillis();
        if (GEARHEAD.equals(clientPackageName) && newDrive) { // once per car connection
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                if (player != null || audioTitle != null) return;
                if (am.isMusicActive()) { Nyt.get(this).log("Car connected: other audio is playing, not auto-starting"); return; }
                resumeLast("Car connected");
            }, 3000);
        }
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
                d.setTitle("Aerial photo").setSubtitle(vista.status());
            }
            items.add(new MediaBrowser.MediaItem(d.build(), MediaBrowser.MediaItem.FLAG_PLAYABLE));
            int n = Nyt.get(this).saved().size();
            items.add(folder(SAVED, "NYT: Listen later", n + (n == 1 ? " article" : " articles")));
            items.add(folder(TOP, "NYT: Top 10 with audio", Nyt.get(this).top5().isEmpty() ? "Search on your phone first" : "Most read, read aloud"));
            int h = Nyt.get(this).history().size();
            items.add(folder(HIST, "NYT: Played this week", h + (h == 1 ? " article" : " articles")));
            for (String[] t : Nyt.TOPICS) {
                int c = Nyt.get(this).topic(t[0]).size();
                items.add(folder(TOPIC + t[0], t[1], c == 0 ? "Search on your phone first" : c + " with audio, newest"));
            }
            for (String[] f : Nyt.FEEDS) items.add(folder(FEED + f[0], f[1], "Latest articles"));
        } else if (SAVED.equals(parentId)) {
            items.addAll(articles(Nyt.get(this).saved(), SAVED));
        } else if (TOP.equals(parentId)) {
            items.addAll(articles(Nyt.get(this).top5(), TOP)); // searched from the phone
        } else if (parentId.startsWith(TOPIC)) {
            String key = parentId.substring(TOPIC.length());
            items.addAll(articles(Nyt.get(this).topic(key), parentId));
        } else if (HIST.equals(parentId)) {
            List<Nyt.Article> l = new ArrayList<>();
            for (Nyt.Played p : Nyt.get(this).history()) l.add(new Nyt.Article(p.title, p.url, null));
            items.addAll(articles(l, null));
        } else if (parentId.startsWith(FEED)) {
            result.detach();
            final String key = parentId.substring(FEED.length());
            io.execute(() -> result.sendResult(articles(Nyt.get(this).feed(key), null)));
            return;
        }
        result.sendResult(items);
    }
}
