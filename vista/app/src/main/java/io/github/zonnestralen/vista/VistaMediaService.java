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
 * that open in the NYT app on the phone. Android Auto lets sideloaded media apps run when
 * "Unknown sources" is on in its developer settings. Vista itself plays no sound.
 */
public class VistaMediaService extends MediaBrowserService implements Vista.Listener {
    private static final String ROOT = "root";
    private static final String ITEM = "here";
    private static final String SAVED = "nyt:saved";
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
            @Override public void onPlay() { setPlaying(true); }
            @Override public void onPlayFromMediaId(String id, Bundle extras) {
                if (id != null && id.startsWith(OPEN)) openArticle(id);
                else setPlaying(true);
            }
            @Override public void onPause() { setPlaying(false); }
            @Override public void onStop() { setPlaying(false); }
            @Override public void onSkipToNext() { vista.next(); }
        });
        setSessionToken(session.getSessionToken());
        session.setActive(true);
        setPlaying(false);
        vista.addListener(this);
        vista.start();
        onVistaChanged();
    }

    @Override public void onDestroy() {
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

    private void openArticle(String mediaId) {
        String url = mediaId.substring(OPEN.length());
        String title = titles.containsKey(mediaId) ? titles.get(mediaId) : Nyt.titleFromUrl(url);
        Nyt.get(this).openInNytApp(url, title);
        // Show what happened on the car's media screen; the sound comes from the NYT app.
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, mediaId)
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Opened in the NYT app on your phone")
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "Opened in the NYT app on your phone")
                .build());
        setPlaying(false);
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
                    .setSubtitle("Opens in the NYT app").build();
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
            for (String[] f : Nyt.FEEDS) items.add(folder(FEED + f[0], f[1], "Latest articles"));
        } else if (SAVED.equals(parentId)) {
            items.addAll(articles(Nyt.get(this).saved()));
        } else if (parentId.startsWith(FEED)) {
            result.detach();
            final String key = parentId.substring(FEED.length());
            io.execute(() -> result.sendResult(articles(Nyt.get(this).feed(key))));
            return;
        }
        result.sendResult(items);
    }
}
