package io.github.zonnestralen.podcast;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.CommandButton;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** The player, shared by the phone screen, the notification, the headset and Android Auto. */
public class PlayService extends MediaLibraryService {
    private static final SessionCommand BACK = new SessionCommand("back15", Bundle.EMPTY);
    private static final SessionCommand FWD = new SessionCommand("fwd30", Bundle.EMPTY);
    static final SessionCommand SKIP_AD = new SessionCommand("skipad", Bundle.EMPTY);
    static final SessionCommand BOOKMARK = new SessionCommand("bookmark", Bundle.EMPTY);
    private static final String ROOT = "root";
    private static final int CAR_LIMIT = 100;

    private ExoPlayer player;
    private MediaLibrarySession session;
    private Db db;
    private SharedPreferences prefs;
    /** The last ad skip, for the phone screen: episode, ad start, ad end, when. Null when none. */
    static volatile long[] skipped;
    /** Ads the listener chose to hear (by episode and start), so they aren't skipped again. */
    static final java.util.Set<String> heard = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private List<long[]> ads = new ArrayList<>();
    private long adsEp;

    /** Positions saved since the queue was made, so stepping back and forth resumes correctly. */
    private final Map<Long, Long> live = new HashMap<>();
    private final Map<Long, Long> lengths = new HashMap<>();

    // ---------- ids: "e:EPISODE:LIST"

    static String id(long ep, String list) { return "e:" + ep + ":" + list; }

    static long epOf(MediaItem i) { return i == null ? 0 : epOf(i.mediaId); }

    static long epOf(String id) {
        String[] p = id.split(":", 3);
        try {
            return p.length == 3 && p[0].equals("e") ? Long.parseLong(p[1]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        db = Db.get(this);
        prefs = Repo.prefs(this);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Net.UA).setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15000).setReadTimeoutMs(20000);
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http),
                        new DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
                // Load minutes ahead, so tunnels and dead spots on the road don't interrupt playback;
                // keep the last minute too, so skipping back is instant
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(120000, 600000, 1000, 3000)
                        .setTargetBufferBytes(24 << 20).setBackBuffer(60000, true).build())
                // "Music" lets Android lower the volume for navigation prompts; "speech" would pause every time
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setSeekBackIncrementMs(15000).setSeekForwardIncrementMs(30000)
                .build();
        // Episodes are picked by hand: stop after each one; Next goes on
        player.setPauseAtEndOfMediaItems(!autoplay());
        player.addListener(events);

        DefaultMediaNotificationProvider note = new DefaultMediaNotificationProvider.Builder(this).build();
        note.setSmallIcon(R.drawable.ic_notification);
        setMediaNotificationProvider(note);

        session = new MediaLibrarySession.Builder(this, wheelSkips(player), new Library())
                .setSessionActivity(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class).putExtra("player", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setCustomLayout(buttons())
                .build();
        Repo.listeners.add(listsChanged);
        Jobs.schedule(this);
        // The car may start the app without its screen ever opening
        if (Repo.stale(this)) Repo.net.execute(() -> {
            try { Repo.firstRun(this); } catch (Exception e) { /* no network yet */ }
            Repo.refresh(this);
        });
    }

    /** The steering wheel, headset and notification Next/Previous buttons skip +30 s / -15 s within the episode
     *  instead of changing episode. The phone's own Next episode button uses seekToNextMediaItem and still changes episode. */
    private static Player wheelSkips(Player p) {
        return new ForwardingPlayer(p) {
            @Override public void seekToNext() { seekForward(); }
            @Override public void seekToPrevious() { seekBack(); }
            @Override public Commands getAvailableCommands() {
                return super.getAvailableCommands().buildUpon()
                        .addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_PREVIOUS).build();
            }
            @Override public boolean isCommandAvailable(int c) {
                return c == COMMAND_SEEK_TO_NEXT || c == COMMAND_SEEK_TO_PREVIOUS || super.isCommandAvailable(c);
            }
        };
    }

    private static ImmutableList<CommandButton> buttons() {
        return ImmutableList.of(
                new CommandButton.Builder(CommandButton.ICON_SKIP_BACK_15).setDisplayName("Back 15 seconds").setSessionCommand(BACK).build(),
                new CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30).setDisplayName("Forward 30 seconds").setSessionCommand(FWD).build(),
                new CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD).setDisplayName("Skip ad").setSessionCommand(SKIP_AD).build(),
                new CommandButton.Builder(CommandButton.ICON_BOOKMARK_UNFILLED).setDisplayName("Bookmark").setSessionCommand(BOOKMARK).build());
    }

    @Override public MediaLibrarySession onGetSession(MediaSession.ControllerInfo c) { return session; }

    @Override public void onDestroy() {
        save();
        Repo.listeners.remove(listsChanged);
        Repo.main.removeCallbacks(ticker);
        Repo.main.removeCallbacks(adCheck);
        Repo.main.removeCallbacks(retry);
        release();
        session.release();
        player.release();
        super.onDestroy();
    }

    private final Runnable listsChanged = () -> {
        for (String l : new String[]{"next", "cont", "new", "shows"}) session.notifyChildrenChanged(l, CAR_LIMIT, null);
        player.setPauseAtEndOfMediaItems(!autoplay());
        sound();
        loadAds();
        syncQueue();
    };

    /**
     * Brings the running queue up to date with the lists: an episode added to (or taken out of) the Play queue while it plays,
     * and downloads that arrived or were removed since the queue was made.
     */
    private void syncQueue() {
        MediaItem cur = player.getCurrentMediaItem();
        if (epOf(cur) == 0) return;
        String curId = cur.mediaId, list = curId.split(":", 3)[2];
        List<Long> eps = new ArrayList<>();
        for (int i = 0; i < player.getMediaItemCount(); i++) eps.add(epOf(player.getMediaItemAt(i)));
        Repo.io.execute(() -> {
            Map<Long, MediaItem> now = new HashMap<>();
            for (long ep : eps) {
                Db.Ep e = ep == epOf(curId) ? null : db.ep(ep);
                if (e != null) now.put(ep, playable(e, list));
            }
            Map<Long, MediaItem> want = new java.util.LinkedHashMap<>();
            if (list.equals("next")) for (Db.Ep e : db.list("next", CAR_LIMIT)) want.put(e.id, playable(e, list));
            Repo.main.post(() -> {
                MediaItem c = player.getCurrentMediaItem();
                if (c == null || !c.mediaId.equals(curId)) return; // moved on meanwhile
                int at = player.getCurrentMediaItemIndex();
                java.util.Set<Long> have = new java.util.HashSet<>();
                for (int i = player.getMediaItemCount() - 1; i >= 0; i--) {
                    MediaItem old = player.getMediaItemAt(i);
                    long ep = epOf(old);
                    have.add(ep);
                    if (i == at) continue;
                    if (list.equals("next") && i > at && !want.containsKey(ep)) { player.removeMediaItem(i); continue; }
                    MediaItem fresh = now.get(ep);
                    if (fresh != null && old.localConfiguration != null && !fresh.localConfiguration.uri.equals(old.localConfiguration.uri)) player.replaceMediaItem(i, fresh);
                }
                for (Map.Entry<Long, MediaItem> w : want.entrySet()) if (!have.contains(w.getKey())) player.addMediaItem(w.getValue());
            });
        });
    }

    // ---------- going on by itself after the connection was lost

    private static final long[] RETRY_S = {3, 6, 12, 25, 45, 60, 60, 60, 60, 60};
    private int retries;
    private final Runnable retry = () -> {
        if (player.getPlaybackState() == Player.STATE_IDLE && player.getPlayWhenReady() && player.getCurrentMediaItem() != null) player.prepare();
    };

    private void failed(androidx.media3.common.PlaybackException e) {
        int code = e.errorCode;
        MediaItem item = player.getCurrentMediaItem();
        long ep = epOf(item), pos = player.getCurrentPosition();
        if (ep == 0) return;
        if (code == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) { // the download was removed: stream it
            Repo.io.execute(() -> {
                Db.Ep x = db.ep(ep);
                if (x == null) return;
                if (x.dl == 2 && !db.file(ep).exists()) { db.dl(ep, 0); x.dl = 0; }
                MediaItem stream = playable(x, item.mediaId.split(":", 3)[2]);
                if ("file".equals(stream.localConfiguration.uri.getScheme())) return;
                Repo.main.post(() -> {
                    MediaItem c = player.getCurrentMediaItem();
                    if (c == null || !c.mediaId.equals(item.mediaId)) return;
                    int at = player.getCurrentMediaItemIndex();
                    player.replaceMediaItem(at, stream);
                    player.seekTo(at, pos);
                    player.prepare();
                });
            });
            return;
        }
        boolean refused = code == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS;
        boolean net = refused || code == androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                || code == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || code == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT;
        if (!net || retries >= (refused ? 2 : RETRY_S.length)) return;
        Repo.main.removeCallbacks(retry);
        Repo.main.postDelayed(retry, RETRY_S[retries++] * 1000);
    }

    // ---------- skipping ads found by the methods switched on in Settings

    private void loadAds() {
        MediaItem i = player.getCurrentMediaItem();
        long ep = epOf(i);
        // ad times belong to the downloaded file; a stream can have other ads in other places
        boolean local = i != null && i.localConfiguration != null && "file".equals(i.localConfiguration.uri.getScheme());
        boolean two = Ads.two(this), speech = Ads.speech(this);
        Repo.io.execute(() -> {
            List<long[]> l = local ? db.ads(ep, two, speech) : new ArrayList<>();
            Repo.main.post(() -> {
                if (epOf(player.getCurrentMediaItem()) != ep) return;
                adsEp = ep;
                ads = l;
                Repo.main.removeCallbacks(adCheck);
                if (!ads.isEmpty() && player.isPlaying()) Repo.main.post(adCheck);
            });
        });
    }

    private final Runnable adCheck = new Runnable() {
        @Override public void run() {
            long ep = epOf(player.getCurrentMediaItem());
            if (ep != adsEp || ads.isEmpty()) return;
            long p = player.getCurrentPosition();
            for (long[] a : ads) {
                if (p >= a[0] && p < a[1] - 1500 && !heard.contains(ep + ":" + a[0])) {
                    player.seekTo(Math.min(a[1], player.getDuration() > 0 ? player.getDuration() - 500 : a[1]));
                    skipped = new long[]{ep, a[0], a[1], System.currentTimeMillis()};
                    break;
                }
            }
            if (player.isPlaying()) Repo.main.postDelayed(this, 500);
        }
    };

    private boolean autoplay() { return prefs.getBoolean("autoplay", true); }

    /** The Skip ad button: to the end of the ad playing now, else 30 s on, remembering that part as an ad. */
    private void skipAd() {
        long ep = epOf(player.getCurrentMediaItem()), p = player.getCurrentPosition();
        if (ep == 0) return;
        if (ep == adsEp) for (long[] a : ads) if (p >= a[0] - 1000 && p < a[1]) {
            heard.remove(ep + ":" + a[0]);
            player.seekTo(a[1]);
            skipped = new long[]{ep, a[0], a[1], System.currentTimeMillis()};
            return;
        }
        long end = p + 30000;
        player.seekTo(end);
        boolean local = player.getCurrentMediaItem().localConfiguration != null && "file".equals(player.getCurrentMediaItem().localConfiguration.uri.getScheme());
        if (local) Repo.io.execute(() -> db.addAd(ep, 5, p, end)); // only the downloaded file has fixed ad places
    }

    /** Whether a position is inside a known ad, so a seek there by hand means: let me hear it. */
    private void seekedTo(long ep, long pos) {
        if (pos == ownSeek) { ownSeek = -1; return; } // smart rewind, not a choice to hear the ad
        if (ep != adsEp) return;
        for (long[] a : ads) if (pos >= a[0] && pos < a[1] - 1500) heard.add(ep + ":" + a[0]);
    }

    // ---------- remembering positions

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            save();
            retries = 0; // it plays
            Repo.main.postDelayed(this, 5000);
        }
    };

    private void save() { save(player.getCurrentMediaItem(), player.getCurrentPosition(), player.getDuration()); }

    private void save(MediaItem item, long pos, long dur) {
        long ep = epOf(item);
        if (ep == 0 || pos < 3000 || ep == marked) return;
        Long known = lengths.get(ep);
        long d = dur != C.TIME_UNSET ? dur : known != null ? known : 0;
        if (d > 0) lengths.put(ep, d);
        if (d > 0 && pos > d - 15000) {
            if (ep != ended) finished(item); // once is enough
            ended = ep;
            return;
        }
        if (ep == ended) ended = 0; // went back
        live.put(ep, pos);
        Repo.io.execute(() -> db.position(ep, pos, d));
    }

    private long ended;
    /** The playing episode when it was marked as played by hand: its place isn't saved again until Play is pressed. */
    static volatile long marked;

    private void finished(MediaItem item) {
        long ep = epOf(item);
        if (ep == 0) return;
        live.put(ep, 0L);
        Repo.io.execute(() -> { db.played(ep, true); Repo.changed(); });
    }

    // ---------- smart rewind, volume boost and voice clarity

    private long pausedAt, pausedEp, pausedPos;
    private long ownSeek = -1; // where smart rewind goes

    private static long rewind(long away) { return away > 3600000 ? 30000 : away > 300000 ? 10000 : away > 30000 ? 5000 : 0; }

    /** Where to go on in an episode picked again: the same rewind, counted from when it was last played (the car, the next day). */
    private long startOf(Db.Ep e) {
        if (e.pos <= 0 || e.last <= 0 || !prefs.getBoolean("smart_rewind", true)) return e.pos;
        return Math.max(0, e.pos - rewind(System.currentTimeMillis() - e.last));
    }

    /** After a pause, go back a little, so you pick up the thread: longer away, further back. */
    private void resumed() {
        if (pausedAt == 0 || !prefs.getBoolean("smart_rewind", true)) { pausedAt = 0; return; }
        long back = rewind(System.currentTimeMillis() - pausedAt), pos = player.getCurrentPosition();
        pausedAt = 0;
        // not when another episode, a chapter or a bookmark was chosen since
        if (epOf(player.getCurrentMediaItem()) != pausedEp || Math.abs(pos - pausedPos) > 1500) return;
        if (back > 0 && pos > back) { ownSeek = pos - back; player.seekTo(ownSeek); }
    }

    private android.media.audiofx.LoudnessEnhancer louder;
    private android.media.audiofx.Equalizer eq;
    private int effectsSession;

    /** Applies the sound settings to the player's audio session. */
    private void sound() {
        int id = player.getAudioSessionId();
        boolean boost = prefs.getBoolean("boost", false), clear = prefs.getBoolean("clarity", false);
        try {
            if (id != effectsSession) { release(); effectsSession = id; }
            if (id == C.AUDIO_SESSION_ID_UNSET) return;
            if (boost && louder == null) louder = new android.media.audiofx.LoudnessEnhancer(id);
            if (louder != null) { louder.setTargetGain(800); louder.setEnabled(boost); } // +8 dB, for a noisy car
            if (clear && eq == null) {
                eq = new android.media.audiofx.Equalizer(0, id);
                for (short b = 0; b < eq.getNumberOfBands(); b++) {
                    int hz = eq.getCenterFreq(b) / 1000;
                    short[] r = eq.getBandLevelRange();
                    // less rumble, more of the range where speech is clear
                    int lvl = hz < 150 ? -600 : hz < 400 ? -200 : hz >= 1500 && hz <= 5000 ? 500 : 0;
                    eq.setBandLevel(b, (short) Math.max(r[0], Math.min(r[1], lvl)));
                }
            }
            if (eq != null) eq.setEnabled(clear);
        } catch (RuntimeException e) {
            // some phones don't offer these effects
        }
    }

    private void release() {
        if (louder != null) { louder.release(); louder = null; }
        if (eq != null) { eq.release(); eq = null; }
    }

    private final Player.Listener events = new Player.Listener() {
        @Override public void onPlayWhenReadyChanged(boolean go, int reason) {
            if (go) { marked = 0; resumed(); }
            else if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
                    || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                pausedAt = System.currentTimeMillis();
                pausedEp = epOf(player.getCurrentMediaItem());
                pausedPos = player.getCurrentPosition();
            }
        }

        @Override public void onPlayerError(androidx.media3.common.PlaybackException e) { failed(e); }

        @Override public void onAudioSessionIdChanged(int id) { sound(); }

        @Override public void onIsPlayingChanged(boolean playing) {
            Repo.main.removeCallbacks(ticker);
            Repo.main.removeCallbacks(adCheck);
            if (playing) {
                Repo.main.postDelayed(ticker, 5000);
                if (!ads.isEmpty()) Repo.main.post(adCheck);
            } else {
                save();
                Repo.io.execute(Repo::changed);
            }
        }

        @Override public void onPositionDiscontinuity(Player.PositionInfo a, Player.PositionInfo b, int reason) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && epOf(a.mediaItem) == epOf(b.mediaItem)) seekedTo(epOf(b.mediaItem), b.positionMs);
            if (a.mediaItem == null || epOf(a.mediaItem) == epOf(b.mediaItem)) return;
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) finished(a.mediaItem);
            else save(a.mediaItem, a.positionMs, C.TIME_UNSET);
        }

        @Override public void onMediaItemTransition(MediaItem item, int reason) {
            long ep = epOf(item);
            ads = new ArrayList<>();
            retries = 0;
            ended = 0;
            marked = 0;
            loadAds();
            if (ep == 0) return;
            prefs.edit().putString("current", item.mediaId).apply();
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return; // start position already given
            Long p = live.get(ep);
            if (p == null && item.mediaMetadata.extras != null) p = item.mediaMetadata.extras.getLong("pos");
            if (p != null && p > 0) player.seekTo(p);
        }

        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_ENDED) finished(player.getCurrentMediaItem());
        }
    };

    // ---------- what the car and the phone can browse and play

    private MediaItem playable(Db.Ep e, String list) {
        Bundle x = new Bundle();
        x.putLong("pos", e.pos);
        x.putInt("android.media.extra.PLAYBACK_STATUS", e.played ? 2 : e.pos > 0 ? 1 : 0);
        if (e.dur > 0 && e.pos > 0) x.putDouble("androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE", Math.min(1, e.pos / (double) e.dur));
        if (e.dl == 2) x.putLong("android.media.extra.DOWNLOAD_STATUS", 2);
        MediaMetadata m = new MediaMetadata.Builder().setTitle(e.title).setArtist(e.showTitle)
                .setDisplayTitle(e.title) // makes the car show our subtitle (date, length) instead of the artist
                .setSubtitle((list.startsWith("show:") ? "" : e.showTitle + " · ") + Text.when(e.pub) + Text.length(e))
                .setArtworkUri(ArtProvider.ep(e)).setIsPlayable(true).setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE).setExtras(x).build();
        File f = db.file(e.id);
        return new MediaItem.Builder().setMediaId(id(e.id, list)).setMediaMetadata(m)
                .setUri(e.dl == 2 && f.exists() ? Uri.fromFile(f) : Uri.parse(e.url)).build();
    }

    private MediaItem folder(String id, String title, String sub, Uri art, int type) {
        return new MediaItem.Builder().setMediaId(id).setMediaMetadata(new MediaMetadata.Builder().setTitle(title).setSubtitle(sub)
                .setArtworkUri(art).setIsBrowsable(true).setIsPlayable(false).setMediaType(type).build()).build();
    }

    private Uri icon(String name) { return Uri.parse("android.resource://" + getPackageName() + "/drawable/" + name); }

    private MediaItem rootItem() { return folder(ROOT, "ChrisCast", null, null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED); }

    private List<MediaItem> children(String parent) {
        List<MediaItem> l = new ArrayList<>();
        if (parent.equals(ROOT)) {
            // Android Auto shows these as tabs, and has room for about four
            l.add(folder("next", "Play queue", null, icon("ic_list_next"), MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS));
            l.add(folder("cont", "Continue", null, icon("ic_list_continue"), MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS));
            l.add(folder("new", "New", null, icon("ic_list_new"), MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS));
            l.add(folder("shows", "Podcasts", null, icon("ic_list_shows"), MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS));
        } else if (parent.equals("shows")) {
            for (Db.Show s : db.shows()) l.add(folder("show:" + s.id, s.title, s.author, ArtProvider.show(s), MediaMetadata.MEDIA_TYPE_PODCAST));
        } else {
            for (Db.Ep e : db.list(parent, CAR_LIMIT)) l.add(playable(e, parent));
        }
        return l;
    }

    /** One chosen episode becomes a queue: the list it was picked from, starting at that episode. */
    private MediaSession.MediaItemsWithStartPosition queue(String mediaId) {
        long ep = epOf(mediaId);
        Db.Ep want = db.ep(ep);
        if (want == null) throw new IllegalArgumentException("Episode is gone");
        if (want.hidden) db.hide(ep, false); // swiped away once, but chosen again
        String list = mediaId.split(":", 3)[2];
        List<Db.Ep> all = db.list(list, Feed.MAX_ITEMS);
        int at = -1;
        for (int i = 0; i < all.size(); i++) if (all.get(i).id == ep) at = i;
        List<MediaItem> q = new ArrayList<>();
        int start = 0;
        if (at < 0) {
            q.add(playable(want, list));
        } else {
            for (int i = Math.max(0, at - 10); i < Math.min(all.size(), at + 40); i++) {
                if (i == at) start = q.size();
                else if (i > at && list.startsWith("show:") && (all.get(i).played || all.get(i).hidden)) continue; // go on with what you haven't heard
                q.add(playable(all.get(i), list));
            }
        }
        return new MediaSession.MediaItemsWithStartPosition(q, start, startOf(want));
    }

    private MediaSession.MediaItemsWithStartPosition last() {
        String cur = prefs.getString("current", "");
        Db.Ep e = db.ep(epOf(cur));
        if (e != null && !e.played && !e.hidden) return queue(cur);
        for (String l : new String[]{"next", "cont", "new"}) {
            List<Db.Ep> x = db.list(l, 1);
            if (!x.isEmpty()) return queue(id(x.get(0).id, l));
        }
        throw new IllegalStateException("Nothing to play yet");
    }

    /** Runs database work off the main thread. */
    private static <T> ListenableFuture<T> async(Callable<T> work) {
        SettableFuture<T> f = SettableFuture.create();
        Repo.io.execute(() -> {
            try { f.set(work.call()); } catch (Exception e) { f.setException(e); }
        });
        return f;
    }

    private static <T> List<T> page(List<T> l, int page, int size) {
        long from = (long) page * size;
        if (from >= l.size()) return new ArrayList<>();
        return l.subList((int) from, (int) Math.min(l.size(), from + size));
    }

    private final class Library implements MediaLibrarySession.Callback {
        @Override public MediaSession.ConnectionResult onConnect(MediaSession s, MediaSession.ControllerInfo c) {
            return new MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(BACK).add(FWD).add(SKIP_AD).add(BOOKMARK).build())
                    .setCustomLayout(buttons()).build();
        }

        @Override public ListenableFuture<SessionResult> onCustomCommand(MediaSession s, MediaSession.ControllerInfo c, SessionCommand cmd, Bundle args) {
            if (cmd.customAction.equals(BACK.customAction)) player.seekBack();
            else if (cmd.customAction.equals(FWD.customAction)) player.seekForward();
            else if (cmd.customAction.equals(SKIP_AD.customAction)) skipAd();
            else if (cmd.customAction.equals(BOOKMARK.customAction)) {
                long ep = epOf(player.getCurrentMediaItem()), at = player.getCurrentPosition();
                if (ep != 0) Repo.io.execute(() -> { db.bookmark(ep, at); Repo.changed(); });
            }
            else return Futures.immediateFuture(new SessionResult(SessionError.ERROR_NOT_SUPPORTED));
            return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
        }

        @Override public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(MediaLibrarySession s, MediaSession.ControllerInfo c, LibraryParams p) {
            Bundle x = new Bundle();
            x.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2); // podcasts as a grid of covers
            x.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1); // episodes as a list
            x.putBoolean("android.media.browse.SEARCH_SUPPORTED", true);
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem(), new LibraryParams.Builder().setExtras(x).build()));
        }

        @Override public ListenableFuture<LibraryResult<MediaItem>> onGetItem(MediaLibrarySession s, MediaSession.ControllerInfo c, String id) {
            return async(() -> {
                if (id.equals(ROOT)) return LibraryResult.ofItem(rootItem(), null);
                Db.Ep e = db.ep(epOf(id));
                if (e != null) return LibraryResult.ofItem(playable(e, id.split(":", 3)[2]), null);
                for (String parent : new String[]{ROOT, "shows"})
                    for (MediaItem i : children(parent)) if (i.mediaId.equals(id)) return LibraryResult.ofItem(i, null);
                return LibraryResult.ofError(SessionError.ERROR_BAD_VALUE);
            });
        }

        @Override public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(MediaLibrarySession s, MediaSession.ControllerInfo c,
                String parent, int page, int size, LibraryParams p) {
            return async(() -> LibraryResult.ofItemList(page(children(parent), page, size), p));
        }

        @Override public ListenableFuture<LibraryResult<Void>> onSearch(MediaLibrarySession s, MediaSession.ControllerInfo c, String q, LibraryParams p) {
            return async(() -> {
                int n = db.search(q).size();
                Repo.main.post(() -> s.notifySearchResultChanged(c, q, n, p));
                return LibraryResult.ofVoid();
            });
        }

        @Override public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetSearchResult(MediaLibrarySession s, MediaSession.ControllerInfo c,
                String q, int page, int size, LibraryParams p) {
            return async(() -> {
                List<MediaItem> l = new ArrayList<>();
                for (Db.Ep e : db.search(q)) l.add(playable(e, "show:" + e.show));
                return LibraryResult.ofItemList(page(l, page, size), p);
            });
        }

        @Override public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(MediaSession s, MediaSession.ControllerInfo c,
                List<MediaItem> items, int index, long pos) {
            save(); // keep the place in what was playing
            return async(() -> {
                MediaItem i = items.get(Math.max(0, Math.min(index, items.size() - 1)));
                if (epOf(i) != 0) {
                    MediaSession.MediaItemsWithStartPosition q = queue(i.mediaId);
                    // a chosen time (a chapter, a bookmark, a time in the show notes)
                    return pos != C.TIME_UNSET && pos > 0 ? new MediaSession.MediaItemsWithStartPosition(q.mediaItems, q.startIndex, pos) : q;
                }
                String q = i.requestMetadata.searchQuery; // "play Pivot" by voice
                List<Db.Ep> hit = q == null ? new ArrayList<>() : db.search(q);
                for (Db.Ep e : hit) if (!e.played) return queue(id(e.id, "show:" + e.show));
                return last();
            });
        }

        @Override public ListenableFuture<List<MediaItem>> onAddMediaItems(MediaSession s, MediaSession.ControllerInfo c, List<MediaItem> items) {
            return async(() -> {
                List<MediaItem> l = new ArrayList<>();
                for (MediaItem i : items) {
                    Db.Ep e = db.ep(epOf(i));
                    if (e != null) l.add(playable(e, i.mediaId.split(":", 3)[2]));
                }
                return l;
            });
        }

        /** The car connects, or Play is pressed on a headset: go on where you stopped. */
        @Override public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(MediaSession s, MediaSession.ControllerInfo c) {
            return async(PlayService.this::last);
        }
    }
}
