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
 * Fallback for Android Auto: a "media" source whose artwork is the current photo.
 * Android Auto lets sideloaded media apps run when "Unknown sources" is on in its developer settings.
 * No sound is played.
 */
public class VistaMediaService extends MediaBrowserService implements Vista.Listener {
    private static final String ROOT = "root";
    private static final String ITEM = "here";
    private MediaSession session;
    private Vista vista;
    private boolean playing = false;

    @Override public void onCreate() {
        super.onCreate();
        vista = Vista.get(this);
        session = new MediaSession(this, "Vista");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { setPlaying(true); }
            @Override public void onPlayFromMediaId(String id, Bundle extras) { setPlaying(true); }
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

    /** Small copy only: metadata travels over Binder, which has a 1 MB limit. */
    private static Bitmap thumb(Bitmap b) {
        int w = 320, h = Math.max(1, Math.round(b.getHeight() * (320f / b.getWidth())));
        return Bitmap.createScaledBitmap(b, w, h, true).copy(Bitmap.Config.RGB_565, false);
    }

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        Bundle extras = new Bundle();
        // Ask Android Auto for big grid tiles instead of a list.
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2);
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2);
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
        }
        result.sendResult(items);
    }
}
