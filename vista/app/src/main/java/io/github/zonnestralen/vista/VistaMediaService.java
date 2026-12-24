package io.github.zonnestralen.vista;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.media.MediaBrowserService;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The player behind NYT Player, used by Android Auto and by the phone screen alike.
 * Browsing: four tabs (For you, ListenList, Most read, Topics) with article photos, progress, day headings;
 * the Topics tab is a grid of photo tiles plus authors, Played this week, the front page and the aerial photo.
 * Playing: finds an article's read-aloud audio and plays it here; without audio it opens the NYT app.
 * Android Auto lets sideloaded media apps run when "Unknown sources" is on in its developer settings.
 */
public class VistaMediaService extends MediaBrowserService implements Vista.Listener {
    // Browse tree ids
    private static final String ROOT = "root";
    private static final String PHOTO = "here";
    private static final String SAVED = "nyt:saved";
    private static final String TOP = "nyt:top";
    private static final String HIST = "nyt:history";
    private static final String TOPIC = "nyt:topic:";
    private static final String FEED = "feed:";
    private static final String AUTHORS = "nyt:authors";
    private static final String AUTHOR = "nyt:author:";
    /** The fourth tab: topics as a grid of photo tiles, then your other lists and the aerial photo. */
    private static final String BROWSE = "nyt:browse";
    static final String OPEN = "open:";
    /** Plays the morning mix (car row, phone button, voice "morning mix"). */
    static final String MIX = "mix:morning";
    /** A headline being read out in the headline round (media id prefix). */
    static final String HEAD = "head:";

    // Lists as the phone names them in the "list" extra
    static final String LIST_SAVED = "saved", LIST_TOP = "top", LIST_TOPIC = "topic:", LIST_AUTHOR = "author:", LIST_FORYOU = "foryou", LIST_HIST = "history", LIST_MIX = "mix";
    private static final String FORYOU = "nyt:foryou";
    private static final String SHOW_TOP10 = "top10", NOT_FOR_ME = "notforme";
    /** The list the queue shows (also when nothing plays: then Top 10 for you). */
    private String queueList;

    private static final String REMOVE = "remove", BACK15 = "back15", FWD30 = "fwd30", HL_PLAY = "hlplay", HL_SAVE = "hlsave";
    private static final String GEARHEAD = "com.google.android.projection.gearhead";
    private static final String CHANNEL = "playback";
    private static final String ACT_TOGGLE = "io.github.zonnestralen.vista.TOGGLE";
    private static final String ACT_STOP = "io.github.zonnestralen.vista.STOP";
    private static final int NOTE_ID = 7;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Separate from io, so a slow article page never holds up a list the car asks for. */
    private final ExecutorService browseIo = Executors.newSingleThreadExecutor();
    /** The car's queue: the list the article came from, to scroll through and pick in the player. */
    private final List<Nyt.Article> queue = new ArrayList<>();
    /** Titles and list of each article shown in the car, by media id / url. */
    private final Map<String, String> titles = new ConcurrentHashMap<>();
    private final Map<String, String> listOf = new ConcurrentHashMap<>();

    private MediaSession session;
    private Vista vista;
    private Nyt nyt;
    private long lastCarHello = 0;
    private boolean foreground = false;

    // The article being played (all on the main thread)
    private MediaPlayer player;
    private boolean prepared;       // player may be started, paused and sought
    private boolean wantPlay;       // start as soon as it is prepared
    private boolean pausedByFocus;  // paused for a short interruption (e.g. a call); resume after it
    private String currentId, currentUrl, currentTitle, currentList;
    private String metaLine;
    private long metaDur;
    private String errorText;

    private final Runnable savePos = new Runnable() {
        @Override public void run() {
            savePosition();
            try {
                if (player != null && prepared && player.isPlaying() && currentUrl != null) { nyt.addListening(currentUrl, sourceKey(), 10); drops = 0; }
            } catch (Exception ignored) {}
            main.postDelayed(this, 10_000);
        }
    };

    // ---------- Setup ----------

    @Override public void onCreate() {
        super.onCreate();
        vista = Vista.get(this);
        nyt = Nyt.get(this);
        initTts();
        session = new MediaSession(this, "NYT Player");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (headlining) return; // the headlines are being read
                if (player != null) {
                    if (prepared) resumePlayer(); else wantPlay = true;
                } else if (previewing) {
                    return; // the headline is being read; the article follows by itself
                } else if (currentId != null && pendingAudio != null) { // paused during the preview
                    wantPlay = true;
                    startPlayer(pendingAudio);
                } else if (!resumeLast("Play")) {
                    showPhoto(true);
                }
            }
            @Override public void onPlayFromMediaId(String id, Bundle extras) {
                if (id == null) return;
                if (MIX.equals(id)) { startMix("Morning mix"); return; }
                if (!id.startsWith(OPEN)) { stopHeadlines(); stopArticle(); showPhoto(true); return; }
                String url = id.substring(OPEN.length());
                if (extras != null && extras.getString("title") != null) titles.put(id, extras.getString("title"));
                String list = extras != null && extras.containsKey("list") ? extras.getString("list") : listOf.get(url);
                openArticle(id, list);
            }
            @Override public void onPause() {
                if (headlining) { stopHeadlines(); showPhoto(false); return; }
                if (previewing) { stopPreview(); wantPlay = false; state(PlaybackState.STATE_PAUSED); return; }
                if (player == null && currentId != null) { wantPlay = false; state(PlaybackState.STATE_PAUSED); return; } // still looking for the audio
                if (player == null) { showPhoto(false); return; }
                wantPlay = false;
                pausedByFocus = false;
                if (prepared && player.isPlaying()) player.pause();
                savePosition();
                state(PlaybackState.STATE_PAUSED);
            }
            @Override public void onStop() {
                stopHeadlines();
                stopArticle();
                showPhoto(false);
            }
            @Override public void onSeekTo(long pos) { seek(pos); }
            @Override public void onRewind() { if (prepared) seek(player.getCurrentPosition() - 15_000); }
            @Override public void onFastForward() { if (prepared) seek(player.getCurrentPosition() + 30_000); }
            @Override public void onSkipToNext() { if (headlining) nextHeadline("", 1); else if (currentId == null) vista.next(); else skip(1); }
            @Override public void onSkipToPrevious() { if (headlining) nextHeadline("", -1); else if (currentId != null) skip(-1); }
            @Override public void onSkipToQueueItem(long id) {
                if (id < 0 || id >= queue.size()) return;
                Nyt.Article a = queue.get((int) id);
                titles.put(OPEN + a.url, a.title);
                openArticle(OPEN + a.url, queueList);
            }
            @Override public void onCustomAction(String action, Bundle extras) {
                if (HL_PLAY.equals(action)) playHeadline();
                else if (HL_SAVE.equals(action)) saveHeadline();
                else if (REMOVE.equals(action)) removeCurrent();
                else if (BACK15.equals(action)) onRewind();
                else if (FWD30.equals(action)) onFastForward();
                else if (NOT_FOR_ME.equals(action)) notForMe();
                else if (SHOW_TOP10.equals(action)) { queueList = LIST_FORYOU; fillQueue(nyt.forYou(), "Top 10 for you"); nyt.log("Queue: Top 10 for you"); }
            }
            @Override public void onPlayFromSearch(String query, Bundle extras) { playSearch(query); }
        });
        setSessionToken(session.getSessionToken());
        session.setActive(true);
        showPhoto(false);
        vista.addListener(this);
        vista.start();
    }

    @Override public void onDestroy() {
        savePosition();
        releasePlayer();
        try { getSystemService(NotificationManager.class).cancel(NOTE_ID); } catch (Exception ignored) {}
        vista.removeListener(this);
        vista.stop();
        session.setActive(false);
        session.release();
        io.shutdownNow();
        browseIo.shutdownNow();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    // ---------- The aerial photo (when no article is loaded) ----------

    /** Shows the photo as "now playing" art. In Android Auto, "playing" keeps it on screen. */
    private void showPhoto(boolean play) {
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                        | PlaybackState.ACTION_PLAY_FROM_SEARCH)
                .setState(play ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, play ? 1f : 0f)
                .build());
        photoMeta();
        idleQueue();
    }

    private void photoMeta() {
        Vista.Shown s = vista.shown();
        MediaMetadata.Builder m = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID, PHOTO);
        if (s != null) {
            m.putString(MediaMetadata.METADATA_KEY_TITLE, s.photo.title)
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, s.photo.title)
             .putString(MediaMetadata.METADATA_KEY_ARTIST, s.photo.distance())
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, s.photo.distance())
             .putString(MediaMetadata.METADATA_KEY_ALBUM, "Photo: " + s.photo.credit());
            art(m, s);
        } else {
            m.putString(MediaMetadata.METADATA_KEY_TITLE, "Where you are")
             .putString(MediaMetadata.METADATA_KEY_ARTIST, vista.status());
        }
        session.setMetadata(m.build());
    }

    private void art(MediaMetadata.Builder m, Vista.Shown s) {
        String uri = ArtProvider.uri(s.version).toString();
        m.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, uri)
         .putString(MediaMetadata.METADATA_KEY_ART_URI, uri)
         .putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, uri)
         .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, thumb(s.bitmap));
    }

    /** Small copy only: metadata travels over Binder, which has a 1 MB limit. */
    private static Bitmap thumb(Bitmap b) {
        int w = 320, h = Math.max(1, Math.round(b.getHeight() * (320f / b.getWidth())));
        return Bitmap.createScaledBitmap(b, w, h, true).copy(Bitmap.Config.RGB_565, false);
    }

    @Override public void onVistaChanged() {
        main.post(() -> {
            if (currentId != null) articleMeta(metaLine, metaDur); // new photo as the article's art
            else photoMeta();
            notifyChildrenChanged(ROOT);
            notifyChildrenChanged(BROWSE); // the aerial photo tile
        });
    }

    // ---------- Playing an article ----------

    /** Finds the article's audio and plays it here; if it has none, opens the article in the NYT app. */
    private void openArticle(String id, String list) {
        final String url = id.substring(OPEN.length());
        final String title = titles.containsKey(id) ? titles.get(id) : Nyt.titleFromUrl(url);
        stopHeadlines();
        drops = 0;
        earlyEnd = -1_000_000;
        savePosition();
        releasePlayer();
        currentId = id;
        currentUrl = url;
        currentTitle = title;
        currentList = list;
        queueList = list; // the queue shows the list this article was picked from
        updateQueue();
        errorText = null;
        wantPlay = true;
        nyt.setLast(url, title, list);
        nyt.addHistory(url, title, false);
        notifyChildrenChanged(HIST);
        notifyChildrenChanged(BROWSE);
        articleMeta("Finding the audio…", 0);
        state(PlaybackState.STATE_CONNECTING);
        nyt.log("Play: " + title);
        pendingAudio = null;
        final boolean preview = wantsPreview(url, list) || introText != null;
        String offline = Offline.local(this, url);
        if (offline != null) { // saved on the phone: no network needed
            nyt.log("  playing the saved copy");
            if (preview) preview(offline); else startPlayer(offline);
            return;
        }
        io.execute(() -> {
            String audio = nyt.findAudio(url);
            boolean none = audio == null && nyt.knownNoAudio(url);
            main.post(() -> {
                if (!id.equals(currentId)) return; // another article was picked meanwhile
                if (audio != null) { if (preview) preview(audio); else startPlayer(audio); return; }
                if (none) {
                    nyt.log("  this article has no audio: opening it in the NYT app");
                    nyt.openInNytApp(url, title);
                    articleMeta("No audio, so it opened in the NYT app on your phone", 0);
                    state(PlaybackState.STATE_PAUSED);
                } else {
                    fail("Couldn't reach nytimes.com. Tap play to try again.");
                }
            });
        });
    }

    private void startPlayer(String audio) {
        final String url = currentUrl;
        try {
            MediaPlayer mp = new MediaPlayer();
            player = mp;
            prepared = false;
            mp.setAudioAttributes(speech());
            mp.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(audio);
            mp.setOnPreparedListener(p -> {
                if (player != p) return;
                prepared = true;
                int dur = p.getDuration();
                nyt.setDuration(url, dur);
                long at = nyt.position(url);
                if (at > 5000 && (dur <= 0 || at < dur - 15_000)) {
                    p.seekTo((int) at);
                    nyt.log("  resuming at " + clock(at));
                }
                articleMeta(nyt.status(url), dur);
                main.removeCallbacks(savePos);
                main.postDelayed(savePos, 10_000);
                if (wantPlay) resumePlayer(); else state(PlaybackState.STATE_PAUSED);
            });
            mp.setOnCompletionListener(p -> {
                if (player != p) return;
                // A lost connection can also end the audio early: that is not "heard".
                long d = nyt.duration(url), pos = 0;
                try { pos = p.getCurrentPosition(); } catch (Exception ignored) {}
                // Ending at the same place twice means the stated length was wrong: then it is finished.
                boolean early = audio.startsWith("http") && d > 0 && pos > 0 && pos < d - 20_000 && Math.abs(pos - earlyEnd) > 15_000;
                earlyEnd = pos;
                if (early && dropped(audio)) return;
                finished();
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (player != p) return true;
                nyt.log("  playback error (" + what + "/" + extra + ")");
                if (dropped(audio)) return true;
                nyt.badAudio(url, audio); // moved or damaged: look for it again next time
                pendingAudio = null;
                fail("The audio stopped. Tap play to continue where it stopped.");
                return true;
            });
            mp.prepareAsync();
            state(PlaybackState.STATE_BUFFERING);
        } catch (Exception e) {
            nyt.log("  could not play: " + e.getMessage());
            fail("This audio could not be played.");
        }
    }

    private long earlyEnd = -1_000_000; // where the audio last stopped before its end
    private int drops; // lost connections in a row for this article

    /** The stream broke off (a tunnel, no signal): try again a few times from where it was. False = give up. */
    private boolean dropped(String audio) {
        if (!audio.startsWith("http") || drops >= 5) return false;
        final long wait = new long[]{3, 6, 12, 25, 45}[drops++] * 1000L;
        final String id = currentId;
        savePosition();
        releasePlayer();
        nyt.log("  connection lost, trying again in " + wait / 1000 + " s");
        articleMeta("Connection lost, trying again…", 0);
        state(wantPlay ? PlaybackState.STATE_CONNECTING : PlaybackState.STATE_PAUSED);
        pendingAudio = audio; // Play picks it up at once
        main.postDelayed(() -> {
            if (id != null && id.equals(currentId) && player == null && wantPlay && !previewing) startPlayer(audio);
        }, wait);
        return true;
    }

    private void resumePlayer() {
        if (player == null || !prepared) return;
        if (!focus()) {
            nyt.log("  another app is using the audio; tap play again");
            state(PlaybackState.STATE_PAUSED);
            return;
        }
        player.setVolume(1f, 1f);
        player.start();
        wantPlay = true;
        pausedByFocus = false;
        state(PlaybackState.STATE_PLAYING);
    }

    private void seek(long pos) {
        if (player == null || !prepared) return;
        long dur = player.getDuration();
        pos = Math.max(0, dur > 0 ? Math.min(pos, dur - 1000) : pos);
        player.seekTo((int) pos);
        state(player.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
        savePosition();
    }

    /** Stops with a message; the position is kept, so Play picks up where it stopped. */
    private void fail(String message) {
        savePosition();
        releasePlayer();
        errorText = message;
        articleMeta(message, 0);
        state(PlaybackState.STATE_ERROR);
    }

    /** The article ended: mark it heard. From ListenList, drop it and start the next one there. */
    private void finished() {
        String url = currentUrl;
        nyt.log("  finished");
        nyt.setHeard(url);
        nyt.addHistory(url, currentTitle, true);
        boolean fromSaved = LIST_SAVED.equals(currentList) || (currentList == null && nyt.isSaved(url));
        boolean fromMix = LIST_MIX.equals(currentList);
        if (nyt.isSaved(url)) { nyt.remove(url); nyt.log("  removed from ListenList"); }
        refreshLists();
        if (fromMix) { mixNext(url); return; }
        List<Nyt.Article> saved = nyt.saved();
        if (fromSaved && !saved.isEmpty()) { // ListenList plays on; other lists stop after each article
            Nyt.Article next = saved.get(0);
            nyt.log("Next in ListenList: " + next.title);
            titles.put(OPEN + next.url, next.title);
            openArticle(OPEN + next.url, LIST_SAVED);
            return;
        }
        stopArticle();
        showPhoto(false);
    }

    /** Ends the article: keeps its position, releases the player, removes the notification. */
    private void stopArticle() {
        savePosition();
        releasePlayer();
        boolean had = currentId != null;
        currentId = currentUrl = currentTitle = currentList = null;
        queue.clear();
        session.setQueue(null);
        errorText = null;
        if (had) {
            state(PlaybackState.STATE_STOPPED);
            refreshLists();
        }
    }

    // ---------- Preview: headline and summary first, then the article (skip with next) ----------

    private android.speech.tts.TextToSpeech tts;
    private boolean ttsReady, previewing;
    private int previewTurn;
    private String pendingAudio;

    private void initTts() {
        if (tts != null) return;
        tts = new android.speech.tts.TextToSpeech(this, status -> {
            ttsReady = status == android.speech.tts.TextToSpeech.SUCCESS;
            if (ttsReady) {
                tts.setLanguage(Locale.US);
                tts.setAudioAttributes(speech());
            }
        });
    }

    /** Only for articles you haven't started, picked from a list (not ListenList: you chose those already). */
    private boolean wantsPreview(String url, String list) {
        if (!getSharedPreferences("app", MODE_PRIVATE).getBoolean("preview", true)) return false;
        if (LIST_SAVED.equals(list) || LIST_HIST.equals(list) || LIST_MIX.equals(list) || list == null) return false;
        if (url.equals(pickedFromHeadline)) return false; // you just heard its headline
        return nyt.position(url) < 5000 && !nyt.heard(url);
    }

    private void preview(String audio) {
        pendingAudio = audio;
        if (!ttsReady || !wantPlay || !focus()) { introText = null; startPlayer(audio); return; }
        final String id = currentId;
        String[] ab = nyt.about(currentUrl);
        String summary = ab != null ? firstSentence(ab[1]) : "";
        String by = ab != null && !ab[0].isEmpty() ? ". By " + ab[0] : "";
        String len = nyt.duration(currentUrl) > 0 ? ". " + Math.max(1, Math.round(nyt.duration(currentUrl) / 60000.0)) + " minutes" : "";
        String say = currentTitle + by + len + ". " + summary;
        boolean intro = introText != null;
        if (intro) { say = introText + " " + (LIST_MIX.equals(currentList) ? "First: " + currentTitle + "." : say); introText = null; }
        previewing = true;
        articleMeta(intro ? "Morning mix · " + mixList.size() + (mixList.size() == 1 ? " article" : " articles")
                : "Preview · next ⏭ skips it, otherwise it starts", 0);
        state(PlaybackState.STATE_PLAYING);
        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
            @Override public void onStart(String u) {}
            @Override public void onDone(String u) { main.post(() -> afterPreview(u)); }
            @Override public void onError(String u) { main.post(() -> afterPreview(u)); }
        });
        int ok = tts.speak(say, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id);
        if (ok != android.speech.tts.TextToSpeech.SUCCESS) { previewing = false; startPlayer(audio); return; }
        final int turn = ++previewTurn; // if the voice never reports back, the article starts anyway
        main.postDelayed(() -> { if (turn == previewTurn) { if (previewing) tts.stop(); afterPreview(id); } }, 45_000);
    }

    private void afterPreview(String utterance) {
        if (!previewing || currentId == null || !currentId.equals(utterance)) return;
        previewing = false;
        if (pendingAudio != null && wantPlay) main.postDelayed(() -> {
            if (currentId != null && currentId.equals(utterance) && player == null && wantPlay) startPlayer(pendingAudio);
        }, 600);
    }

    private void stopPreview() {
        if (previewing && tts != null) tts.stop();
        previewing = false;
    }

    private static String firstSentence(String s) {
        if (s == null) return "";
        s = s.trim();
        int dot = s.indexOf(". ");
        return dot > 20 && dot < 240 ? s.substring(0, dot + 1) : s.length() > 240 ? s.substring(0, 240) : s;
    }

    // ---------- Morning mix ----------

    /** The mix this run plays: a snapshot taken when it starts, so it doesn't change under you. */
    private final List<Nyt.Article> mixList = new ArrayList<>();
    /** Spoken before the first article of the mix (the intro), then cleared. */
    private String introText;
    /** An article picked during the headline round: no second preview for it. */
    private String pickedFromHeadline;

    /** Starts the morning mix: what you stopped halfway, then ListenList, as long as the drive. */
    private void startMix(String why) {
        stopHeadlines();
        List<Nyt.Article> mix = nyt.morningMix();
        mixList.clear();
        mixList.addAll(mix);
        nyt.log(why + ": morning mix, " + mix.size() + " articles, " + minutes(nyt.mixLength(mix)) + " min");
        if (mix.isEmpty()) {
            stopArticle();
            if (nyt.mixHeadlines()) { startHeadlines("Your ListenList is empty."); return; }
            showPhoto(false);
            return;
        }
        long min = minutes(nyt.mixLength(mix));
        introText = nyt.mixIntro() ? greeting() + " Your morning mix: " + mix.size() + (mix.size() == 1 ? " article" : " articles")
                + ", about " + min + " minutes." : null;
        Nyt.Article first = mix.get(0);
        titles.put(OPEN + first.url, first.title);
        openArticle(OPEN + first.url, LIST_MIX);
    }

    private static String greeting() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h < 12 ? "Good morning." : h < 18 ? "Good afternoon." : "Good evening.";
    }

    private static long minutes(long ms) { return Math.max(1, Math.round(ms / 60000.0)); }

    /** After an article of the mix: the next one you haven't heard, else the headline round, else the end. */
    private void mixNext(String done) {
        boolean after = false;
        for (Nyt.Article a : mixList) {
            if (a.url.equals(done)) { after = true; continue; }
            if (after && !nyt.heard(a.url)) {
                nyt.log("Next in the mix: " + a.title);
                titles.put(OPEN + a.url, a.title);
                openArticle(OPEN + a.url, LIST_MIX);
                return;
            }
        }
        if (nyt.mixHeadlines()) startHeadlines("That was your mix.");
        else { stopArticle(); endMix("That was your morning mix."); }
    }

    // ---------- Headline round: Top 10 for you read out; you pick, nothing plays by itself ----------

    private final List<Nyt.Article> heads = new ArrayList<>();
    private int headAt = -1, headTurn;
    private boolean headlining;

    private void startHeadlines(String opening) {
        stopArticle();
        heads.clear();
        heads.addAll(nyt.headlines(mixList, 5));
        if (heads.isEmpty() || !ttsReady || !focus()) { endMix(opening + " That's all for now."); return; }
        headlining = true;
        headAt = -1;
        nyt.log("Headline round: " + heads.size() + " headlines");
        nextHeadline(opening + " Here are " + heads.size() + " headlines for you. Press Play this to hear one, or Save to keep it for later.", 1);
    }

    /** Reads the next (step 1) or previous (step -1) headline; past the last one the round ends. */
    private void nextHeadline(String prefix, int step) {
        if (!headlining) return;
        if (tts != null) tts.stop();
        headAt = Math.max(0, headAt + step);
        if (headAt >= heads.size()) { stopHeadlines(); endMix("That's all for this morning. Enjoy your day."); return; }
        Nyt.Article a = heads.get(headAt);
        String[] ab = nyt.about(a.url);
        String summary = ab != null ? firstSentence(ab[1]) : (a.summary != null ? firstSentence(android.text.Html.fromHtml(a.summary, 0).toString()) : "");
        long d = nyt.duration(a.url);
        String say = (prefix.isEmpty() ? "" : prefix + " ") + "Headline " + (headAt + 1) + ". " + a.title + ". " + summary
                + (d > 0 ? " " + minutes(d) + " minutes." : "");
        headMeta(a);
        final String id = HEAD + headAt;
        final int turn = ++headTurn;
        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
            @Override public void onStart(String u) {}
            @Override public void onDone(String u) { main.post(() -> afterHeadline(u, turn)); }
            @Override public void onError(String u) { main.post(() -> afterHeadline(u, turn)); }
        });
        if (tts.speak(say, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id) != android.speech.tts.TextToSpeech.SUCCESS) {
            stopHeadlines();
            showPhoto(false);
            return;
        }
        main.postDelayed(() -> { if (turn == headTurn && headlining) nextHeadline("", 1); }, 60_000); // the voice never reported back
    }

    /** A short pause after each headline, so there is time to press Play this or Save. */
    private void afterHeadline(String utterance, int turn) {
        if (!headlining || turn != headTurn || !(HEAD + headAt).equals(utterance)) return;
        main.postDelayed(() -> { if (headlining && turn == headTurn) nextHeadline("", 1); }, 3500);
    }

    private void headMeta(Nyt.Article a) {
        String sub = "Headline " + (headAt + 1) + " of " + heads.size() + " · " + MainActivity.section(a.url);
        MediaMetadata.Builder m = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, HEAD + a.url)
                .putString(MediaMetadata.METADATA_KEY_TITLE, a.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, a.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, sub)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Morning mix · headlines");
        String uri = ArtProvider.article(this, a.url, 720).toString();
        m.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, uri).putString(MediaMetadata.METADATA_KEY_ART_URI, uri)
         .putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, uri);
        session.setMetadata(m.build());
        PlaybackState.Builder b = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH)
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .addCustomAction(new PlaybackState.CustomAction.Builder(HL_PLAY, "Play this", R.drawable.ic_play).build())
                .addCustomAction(new PlaybackState.CustomAction.Builder(HL_SAVE, "Save to ListenList", R.drawable.ic_l_bookmark).build());
        session.setPlaybackState(b.build());
        List<MediaSession.QueueItem> q = new ArrayList<>();
        for (int i = 0; i < heads.size(); i++) {
            Nyt.Article h = heads.get(i);
            q.add(new MediaSession.QueueItem(new MediaDescription.Builder().setMediaId(OPEN + h.url).setTitle(h.title)
                    .setSubtitle(join(MainActivity.section(h.url), carLength(h.url))).setIconUri(ArtProvider.article(this, h.url, 256)).build(), i));
        }
        queue.clear();
        queue.addAll(heads);
        queueList = LIST_FORYOU;
        session.setQueue(q);
        session.setQueueTitle("Headlines");
    }

    /** "Play this": the headline you are hearing starts (no second preview). */
    private void playHeadline() {
        if (!headlining || headAt < 0 || headAt >= heads.size()) return;
        Nyt.Article a = heads.get(headAt);
        stopHeadlines();
        pickedFromHeadline = a.url;
        nyt.log("Headline round: playing " + a.title);
        titles.put(OPEN + a.url, a.title);
        openArticle(OPEN + a.url, LIST_FORYOU);
    }

    /** "Save": keeps the headline in ListenList (for tomorrow's mix) and goes on to the next one. */
    private void saveHeadline() {
        if (!headlining || headAt < 0 || headAt >= heads.size()) return;
        Nyt.Article a = heads.get(headAt);
        nyt.add(a.url, a.title);
        nyt.log("Headline round: saved " + a.title);
        refreshLists();
        nextHeadline("Saved.", 1);
    }

    private void stopHeadlines() {
        if (!headlining) return;
        headlining = false;
        headTurn++;
        if (tts != null) tts.stop();
        queue.clear();
        session.setQueue(null);
    }

    /** A closing line (if the intro is on), then the aerial photo again. */
    private void endMix(String line) {
        mixList.clear();
        showPhoto(false);
        if (nyt.mixIntro() && ttsReady && line != null && !line.trim().isEmpty() && focus()) {
            tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                @Override public void onStart(String u) {}
                @Override public void onDone(String u) { main.post(VistaMediaService.this::abandonFocus); }
                @Override public void onError(String u) { main.post(VistaMediaService.this::abandonFocus); }
            });
            tts.speak(line.trim(), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "mix:end");
        }
    }

    // ---------- Not for me ----------

    /** Where the current article came from, as a taste key: "t:AI", "a:Paul Krugman", "p:Most read". */
    private String sourceKey() {
        for (Nyt.Article a : queue) if (a.url.equals(currentUrl) && a.note != null && LIST_FORYOU.equals(queueList)) {
            return (a.author != null && a.note.equals(a.author) ? "a:" : "Popular".equals(a.note) || "Most read".equals(a.note) ? "p:" : "t:")
                    + ("Popular".equals(a.note) ? "Most read" : a.note);
        }
        String l = currentList;
        if (l == null || LIST_SAVED.equals(l)) return null;
        if (LIST_TOP.equals(l)) return "p:Most read";
        if (l.startsWith(LIST_TOPIC)) return "t:" + Nyt.topicName(l.substring(LIST_TOPIC.length()));
        if (l.startsWith(LIST_AUTHOR)) return "a:" + l.substring(LIST_AUTHOR.length());
        return null;
    }

    /** Hides this article from Top 10 for you, remembers the skip, and goes on to the next one. */
    private void notForMe() {
        if (currentUrl == null) return;
        String[] ab = nyt.about(currentUrl);
        nyt.setNotForMe(currentUrl, sourceKey(), ab != null ? ab[0] : null);
        int at = -1;
        for (int i = 0; i < queue.size(); i++) if (queue.get(i).url.equals(currentUrl)) at = i;
        if (at >= 0 && at + 1 < queue.size()) { skip(1); return; }
        stopArticle();
        showPhoto(false);
    }

    /** Voice: "play <words> on NYT Player". Plays the newest recent article with audio that matches. */
    private void playSearch(String query) {
        if (query == null || query.trim().isEmpty()) { session.getController().getTransportControls().play(); return; }
        final String q = query.trim();
        if (q.toLowerCase(Locale.US).matches(".*\\b(morning mix|my mix|the mix|mix)\\b.*")) { startMix("Voice"); return; }
        stopHeadlines();
        stopArticle();
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Searching: " + q)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Looking through recent NYT articles…").build());
        session.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_CONNECTING, 0, 0f).build());
        io.execute(() -> {
            List<Nyt.Article> found = nyt.searchKeyword(q, 1);
            main.post(() -> {
                if (currentId != null) return; // something else was started meanwhile
                if (found.isEmpty()) {
                    session.setMetadata(new MediaMetadata.Builder()
                            .putString(MediaMetadata.METADATA_KEY_TITLE, "Nothing found for " + q).build());
                    session.setPlaybackState(new PlaybackState.Builder()
                            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_FROM_SEARCH | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                            .setState(PlaybackState.STATE_ERROR, 0, 0f)
                            .setErrorMessage("No recent article with audio about \"" + q + "\"").build());
                    return;
                }
                Nyt.Article a = found.get(0);
                titles.put(OPEN + a.url, a.title);
                openArticle(OPEN + a.url, null);
            });
        });
    }

    /** Starts the last unfinished article again, where it stopped. False if there is none. */
    private boolean resumeLast(String why) {
        String url = nyt.lastUrl();
        if (url == null || nyt.heard(url)) return false;
        String title = nyt.lastTitle() != null ? nyt.lastTitle() : Nyt.titleFromUrl(url);
        String list = nyt.lastList();
        nyt.log(why + ": resuming " + title);
        titles.put(OPEN + url, title);
        openArticle(OPEN + url, list.isEmpty() ? null : list);
        return true;
    }

    private void removeCurrent() {
        if (currentUrl == null) return;
        nyt.remove(currentUrl);
        nyt.log("Removed from ListenList: " + currentTitle);
        refreshLists();
        state(player != null && prepared && player.isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
    }

    private void savePosition() {
        try {
            if (player != null && prepared && currentUrl != null) {
                long p = player.getCurrentPosition();
                if (p > 0) nyt.setPosition(currentUrl, p);
            }
        } catch (Exception ignored) {}
    }

    private void releasePlayer() {
        stopPreview();
        main.removeCallbacks(savePos);
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        prepared = false;
        pausedByFocus = false;
        abandonFocus();
        setNoisyReceiver(false);
    }

    private void articleMeta(String line, long durationMs) {
        metaLine = line;
        metaDur = durationMs;
        String sub = line;
        if (currentUrl != null && (line == null || line.isEmpty() || line.equals(nyt.status(currentUrl))))
            sub = join(MainActivity.section(currentUrl), shortAuthor(currentUrl), line);
        if (sub == null || sub.isEmpty()) sub = "New York Times";
        MediaMetadata.Builder m = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, currentId)
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, sub)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub);
        if (durationMs > 0) m.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        m.putString(MediaMetadata.METADATA_KEY_ALBUM, listName(currentList));
        String img = currentUrl == null ? null : ArtProvider.saved(this, currentUrl);
        if (img != null && ArtProvider.allowed(img)) { // the article's own photo, big
            String uri = ArtProvider.article(this, currentUrl, 720).toString();
            m.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, uri)
             .putString(MediaMetadata.METADATA_KEY_ART_URI, uri)
             .putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, uri);
        } else {
            Vista.Shown s = vista.shown(); // else the aerial photo of where you are
            if (s != null) art(m, s);
        }
        session.setMetadata(m.build());
    }

    private void state(int st) {
        long pos = PlaybackState.PLAYBACK_POSITION_UNKNOWN;
        try { if (player != null && prepared) pos = player.getCurrentPosition(); } catch (Exception ignored) {}
        PlaybackState.Builder b = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_REWIND
                        | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM
                        | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                        | PlaybackState.ACTION_PLAY_FROM_SEARCH)
                .setState(st, pos, st == PlaybackState.STATE_PLAYING ? 1f : 0f);
        if (st == PlaybackState.STATE_ERROR && errorText != null) b.setErrorMessage(errorText);
        for (int i = 0; i < queue.size(); i++) if (queue.get(i).url.equals(currentUrl)) b.setActiveQueueItemId(i);
        if (currentUrl != null && nyt.isSaved(currentUrl)) {
            b.addCustomAction(new PlaybackState.CustomAction.Builder(REMOVE, "Remove from ListenList", R.drawable.ic_remove).build());
        }
        if (currentUrl != null && !LIST_SAVED.equals(currentList) && !LIST_MIX.equals(currentList)) // the mix holds only your own picks
            b.addCustomAction(new PlaybackState.CustomAction.Builder(NOT_FOR_ME, "Not for me", R.drawable.ic_notforme).build());
        b.addCustomAction(new PlaybackState.CustomAction.Builder(SHOW_TOP10, "Top 10 for you", R.drawable.ic_top10).build());
        if (player != null && prepared) {
            b.addCustomAction(new PlaybackState.CustomAction.Builder(BACK15, "Back 15 seconds", R.drawable.ic_back15).build());
            b.addCustomAction(new PlaybackState.CustomAction.Builder(FWD30, "Forward 30 seconds", R.drawable.ic_fwd30).build());
        }
        session.setPlaybackState(b.build());
        setNoisyReceiver(st == PlaybackState.STATE_PLAYING);
        updateForeground(st);
    }

    /** The articles of the current list, as the session queue (shown in the car player). */
    private List<Nyt.Article> listArticles(String list) {
        if (LIST_MIX.equals(list)) return mixList.isEmpty() ? nyt.morningMix() : mixList;
        if (LIST_FORYOU.equals(list)) return nyt.forYou();
        if (LIST_HIST.equals(list)) {
            List<Nyt.Article> h = new ArrayList<>();
            for (Nyt.Played p : nyt.history()) h.add(new Nyt.Article(p.title, p.url, null));
            return h;
        }
        if (list == null || LIST_SAVED.equals(list)) return nyt.saved();
        if (LIST_TOP.equals(list)) return nyt.top5();
        if (list.startsWith(LIST_TOPIC)) return nyt.topic(list.substring(LIST_TOPIC.length()));
        if (list.startsWith(LIST_AUTHOR)) return nyt.authorList(list.substring(LIST_AUTHOR.length()));
        return nyt.saved();
    }

    private String listName(String list) {
        if (LIST_MIX.equals(list)) return "Morning mix";
        if (LIST_FORYOU.equals(list)) return "Top 10 for you";
        if (LIST_HIST.equals(list)) return "Played this week";
        if (list == null || LIST_SAVED.equals(list)) return "ListenList";
        if (LIST_TOP.equals(list)) return "Most read";
        if (list.startsWith(LIST_TOPIC)) return Nyt.topicName(list.substring(LIST_TOPIC.length()));
        if (list.startsWith(LIST_AUTHOR)) return list.substring(LIST_AUTHOR.length());
        return "ListenList";
    }

    /** Nothing plays: the queue shows Top 10 for you, ready to pick from in the car player. */
    private void idleQueue() {
        if (currentId != null) return;
        queueList = LIST_FORYOU;
        fillQueue(nyt.forYou(), "Top 10 for you");
    }

    private void updateQueue() {
        if (currentId == null) { idleQueue(); return; }
        List<Nyt.Article> l = new ArrayList<>(listArticles(queueList));
        boolean has = false;
        for (Nyt.Article a : l) if (a.url.equals(currentUrl)) has = true;
        if (!has) l.add(0, new Nyt.Article(currentTitle, currentUrl, null)); // e.g. from search or history
        fillQueue(l, listName(queueList));
    }

    private void fillQueue(List<Nyt.Article> l, String title) {
        queue.clear();
        queue.addAll(l);
        List<MediaSession.QueueItem> items = new ArrayList<>();
        for (int i = 0; i < l.size(); i++) {
            Nyt.Article a = l.get(i);
            String st = nyt.status(a.url);
            if (LIST_FORYOU.equals(queueList)) st = withSummary(a, st);
            items.add(new MediaSession.QueueItem(new MediaDescription.Builder().setMediaId(OPEN + a.url)
                    .setTitle(a.title).setSubtitle(st.isEmpty() ? "New York Times" : st)
                    .setIconUri(ArtProvider.article(this, a.url, 256)).build(), i));
        }
        session.setQueue(items.isEmpty() ? null : items);
        session.setQueueTitle(title);
    }

    /** Next or previous article in the current list; you pick, nothing plays by itself. */
    private void skip(int step) {
        if (queue.isEmpty()) updateQueue();
        int at = -1;
        for (int i = 0; i < queue.size(); i++) if (queue.get(i).url.equals(currentUrl)) at = i;
        int to = at + step;
        if (to >= queue.size() && LIST_MIX.equals(currentList) && nyt.mixHeadlines()) { startHeadlines(""); return; }
        if (to < 0 || to >= queue.size()) { nyt.log("  no " + (step > 0 ? "next" : "previous") + " article in " + listName(currentList)); return; }
        Nyt.Article a = queue.get(to);
        titles.put(OPEN + a.url, a.title);
        openArticle(OPEN + a.url, queueList);
    }

    private void refreshLists() {
        if (currentId != null) updateQueue();
        notifyChildrenChanged(ROOT);
        notifyChildrenChanged(FORYOU);
        notifyChildrenChanged(SAVED);
        notifyChildrenChanged(TOP);
        notifyChildrenChanged(HIST);
        notifyChildrenChanged(BROWSE);
        for (String[] t : Nyt.TOPICS) notifyChildrenChanged(TOPIC + t[0]);
        notifyChildrenChanged(AUTHORS);
        for (String n : nyt.followed()) notifyChildrenChanged(AUTHOR + n);
    }

    private static String clock(long ms) {
        return (ms / 60000) + ":" + String.format(Locale.US, "%02d", (ms / 1000) % 60);
    }

    // ---------- Audio focus, and pausing when the car or headphones disconnect ----------

    private AudioFocusRequest focusRequest;

    private static AudioAttributes speech() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    private boolean focus() {
        if (focusRequest == null) {
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(speech())
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(this::onFocusChange, main)
                    .build();
        }
        return ((AudioManager) getSystemService(AUDIO_SERVICE)).requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        if (focusRequest != null) ((AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocusRequest(focusRequest);
    }

    private void onFocusChange(int change) {
        if (headlining && (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)) {
            stopHeadlines(); // a call or another app: the round ends; the mix can be started again
            showPhoto(false);
            return;
        }
        if (previewing && (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)) {
            stopPreview(); // a call or another app: stop talking; Play starts the article itself
            wantPlay = false;
            state(PlaybackState.STATE_PAUSED);
            return;
        }
        if (player == null || !prepared) return;
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS: // another app started playing: stay paused
                if (player.isPlaying()) { player.pause(); savePosition(); }
                wantPlay = false;
                pausedByFocus = false;
                state(PlaybackState.STATE_PAUSED);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT: // a call: pause, resume afterwards
                if (player.isPlaying()) {
                    player.pause();
                    savePosition();
                    pausedByFocus = true;
                    state(PlaybackState.STATE_PAUSED);
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: // a navigation prompt: talk softly
                player.setVolume(0.25f, 0.25f);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                player.setVolume(1f, 1f);
                if (pausedByFocus) resumePlayer();
                break;
        }
    }

    private boolean noisyRegistered = false;
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (previewing || player != null && prepared && player.isPlaying()) {
                nyt.log("  audio output disconnected: paused");
                session.getController().getTransportControls().pause();
            }
        }
    };

    private void setNoisyReceiver(boolean on) {
        try {
            if (on && !noisyRegistered) {
                IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
                else registerReceiver(noisy, f);
                noisyRegistered = true;
            } else if (!on && noisyRegistered) {
                unregisterReceiver(noisy);
                noisyRegistered = false;
            }
        } catch (Exception ignored) {}
    }

    // ---------- Keep playing with the screen off (notification with Play/Pause and Stop) ----------

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACT_TOGGLE.equals(a)) {
            if (player != null && prepared && player.isPlaying()) session.getController().getTransportControls().pause();
            else session.getController().getTransportControls().play();
        } else if (ACT_STOP.equals(a)) {
            session.getController().getTransportControls().stop();
        }
        return START_NOT_STICKY;
    }

    private Notification notification(boolean playing) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Playing articles", NotificationManager.IMPORTANCE_LOW));
        }
        int imm = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent toggle = PendingIntent.getService(this, 1, new Intent(this, VistaMediaService.class).setAction(ACT_TOGGLE), imm);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, VistaMediaService.class).setAction(ACT_STOP), imm);
        PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class), imm);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(currentTitle == null ? "NYT Player" : currentTitle)
                .setContentText(currentUrl == null ? "" : nyt.status(currentUrl))
                .setContentIntent(open)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, playing ? "Pause" : "Play", toggle).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1))
                .build();
    }

    private void updateForeground(int st) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING) {
                if (!foreground) {
                    startForegroundService(new Intent(this, VistaMediaService.class));
                    foreground = true;
                }
                if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, notification(true), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                else startForeground(NOTE_ID, notification(true));
            } else if (st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_ERROR) {
                if (foreground) { stopForeground(STOP_FOREGROUND_DETACH); foreground = false; }
                if (currentId != null) nm.notify(NOTE_ID, notification(false));
            } else { // stopped
                if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; }
                nm.cancel(NOTE_ID);
                stopSelf();
            }
        } catch (Exception e) {
            nyt.log("  background playback: " + e.getClass().getSimpleName());
        }
    }

    // ---------- Browsing (Android Auto lists) ----------

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        if (GEARHEAD.equals(clientPackageName)) {
            boolean newDrive = System.currentTimeMillis() - lastCarHello > 10 * 60_000L;
            lastCarHello = System.currentTimeMillis();
            if (newDrive) main.postDelayed(this::autoStart, 3000); // once per drive
        }
        Bundle extras = new Bundle();
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);  // articles as rows with their photo
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2); // lists as tiles
        return new BrowserRoot(ROOT, extras);
    }

    /** Android Auto connected: carry on with the last unfinished article, unless something else plays. */
    private void autoStart() {
        if (currentId != null) return;
        if (((AudioManager) getSystemService(AUDIO_SERVICE)).isMusicActive()) {
            nyt.log("Car connected: other audio is playing, not starting");
            return;
        }
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (nyt.mixInCar() && h >= 4 && h < 10 && !nyt.morningMix().isEmpty()) { startMix("Car connected"); return; }
        resumeLast("Car connected");
    }

    @Override public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        if (ROOT.equals(parentId)) { result.sendResult(root()); return; }
        if (FORYOU.equals(parentId)) { result.sendResult(forYouTab()); return; }
        if (SAVED.equals(parentId)) { result.sendResult(articles(nyt.saved(), LIST_SAVED)); return; }
        if (TOP.equals(parentId)) { result.sendResult(byDay(nyt.top5(), LIST_TOP)); return; }
        if (BROWSE.equals(parentId)) { result.sendResult(browse()); return; }
        if (parentId.startsWith(TOPIC)) {
            String key = parentId.substring(TOPIC.length());
            result.sendResult(byDay(nyt.topic(key), LIST_TOPIC + key));
            return;
        }
        if (HIST.equals(parentId)) { result.sendResult(history()); return; }
        if (AUTHORS.equals(parentId)) {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            for (String n : nyt.followed()) {
                List<Nyt.Article> l = nyt.authorList(n);
                items.add(tileFolder(AUTHOR + n, n, l.isEmpty() ? "No recent pieces with audio" : count(l.size()), "authors", l));
            }
            result.sendResult(items);
            return;
        }
        if (parentId.startsWith(AUTHOR)) {
            String n = parentId.substring(AUTHOR.length());
            result.sendResult(byDay(nyt.authorList(n), LIST_AUTHOR + n));
            return;
        }
        if (parentId.startsWith(FEED)) {
            result.detach();
            final String key = parentId.substring(FEED.length());
            browseIo.execute(() -> result.sendResult(articles(nyt.feed(key), null)));
            return;
        }
        result.sendResult(new ArrayList<>());
    }

    /** Four tabs along the top of the car screen. */
    private List<MediaBrowser.MediaItem> root() {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        List<Nyt.Article> fy = nyt.forYou(), saved = nyt.saved(), top = nyt.top5();
        items.add(tab(FORYOU, "For you", fy.isEmpty() ? "Search on your phone first" : count(fy.size()) + " you haven't heard", R.drawable.ic_l_star, 1));
        items.add(tab(SAVED, "ListenList", saved.isEmpty() ? "Empty · share articles to NYT Player" : count(saved.size()) + minutes(saved), R.drawable.ic_l_bookmark, 1));
        items.add(tab(TOP, "Most read", top.isEmpty() ? "Search on your phone first" : count(top.size()) + " with audio", R.drawable.ic_l_trending, 1));
        items.add(tab(BROWSE, "Topics", "Your topics, authors and history", R.drawable.ic_l_tag, 2));
        return items;
    }

    private MediaBrowser.MediaItem tab(String id, String title, String subtitle, int icon, int playableHint) {
        Bundle ex = new Bundle();
        ex.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", playableHint);
        ex.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2);
        MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle)
                .setIconBitmap(tabBitmap(icon)).setExtras(ex).build();
        return new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private final Map<Integer, Bitmap> tabIcons = new ConcurrentHashMap<>();
    private Bitmap tabBitmap(int res) {
        Bitmap b = tabIcons.get(res);
        if (b == null) { b = ArtProvider.tabIcon(this, res); tabIcons.put(res, b); }
        return b;
    }

    /** The Topics tab: a tile per topic (its newest photo under the topic's colour), then your other lists. */
    private List<MediaBrowser.MediaItem> browse() {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        for (String[] t : Nyt.TOPICS) {
            List<Nyt.Article> l = nyt.topic(t[0]);
            int fresh = 0;
            for (Nyt.Article a : l) if (!nyt.heard(a.url)) fresh++;
            items.add(grouped(tileFolder(TOPIC + t[0], t[1], l.isEmpty() ? "Search on your phone" : fresh == 0 ? "All heard" : fresh + " new",
                    LIST_TOPIC + t[0], l), "Topics"));
        }
        List<String> follow = nyt.followed();
        if (!follow.isEmpty()) {
            List<Nyt.Article> all = new ArrayList<>();
            for (String n : follow) all.addAll(nyt.authorList(n));
            items.add(grouped(authorsFolder(follow.size() + (follow.size() == 1 ? " author · " : " authors · ") + count(all.size()), all), "More"));
        }
        List<Nyt.Article> played = new ArrayList<>();
        for (Nyt.Played p : nyt.history()) played.add(new Nyt.Article(p.title, p.url, null));
        items.add(grouped(tileFolder(HIST, "Played this week", played.isEmpty() ? "Nothing yet" : count(played.size()), LIST_HIST, played), "More"));
        for (String[] f : Nyt.FEEDS) items.add(grouped(tileFolder(FEED + f[0], f[1], "Latest, audio not checked", "feed:" + f[0], new ArrayList<>()), "More"));
        Vista.Shown s = vista.shown();
        MediaDescription.Builder d = new MediaDescription.Builder().setMediaId(PHOTO);
        Bundle ex = new Bundle();
        ex.putString(GROUP, "Where you are");
        d.setExtras(ex);
        if (s != null) d.setTitle(s.photo.title).setSubtitle("Aerial photo · " + s.photo.distance()).setIconUri(ArtProvider.uri(s.version));
        else d.setTitle("Where you are").setSubtitle(vista.status());
        items.add(new MediaBrowser.MediaItem(d.build(), MediaBrowser.MediaItem.FLAG_PLAYABLE));
        return items;
    }

    private static final String GROUP = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT";

    /** For you: the article you stopped halfway (if any, and not playing now) under "Continue", then Top 10 for you. */
    private List<MediaBrowser.MediaItem> forYouTab() {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        String last = nyt.lastUrl(), title = nyt.lastTitle();
        boolean halfway = last != null && title != null && !last.equals(currentUrl) && !nyt.heard(last) && nyt.position(last) > 30_000;
        List<Nyt.Article> fy = new ArrayList<>(nyt.forYou());
        List<Nyt.Article> mix = nyt.morningMix();
        if (!mix.isEmpty() || nyt.mixHeadlines()) { // one tap: your picks for the drive, then the headlines
            Bundle ex = new Bundle();
            ex.putString(GROUP, "Morning mix");
            String sub = mix.isEmpty() ? "ListenList is empty · headlines only"
                    : mix.size() + (mix.size() == 1 ? " article · " : " articles · ") + minutes(nyt.mixLength(mix)) + " min"
                    + (nyt.mixHeadlines() ? " · then headlines" : "");
            MediaDescription d = new MediaDescription.Builder().setMediaId(MIX).setTitle("Play my morning mix").setSubtitle(sub)
                    .setIconUri(ArtProvider.tile(this, "mix", mix)).setExtras(ex).build();
            items.add(new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_PLAYABLE));
        }
        if (halfway) {
            Nyt.Article a = new Nyt.Article(title, last, null);
            String list = nyt.lastList();
            items.add(article(a, list == null || list.isEmpty() ? null : list, join(list == null || list.isEmpty() ? "" : listName(list), rowLine(a)), "Continue"));
            fy.removeIf(x -> x.url.equals(last));
        }
        for (MediaBrowser.MediaItem it : articles(fy, LIST_FORYOU)) items.add(halfway ? grouped(it, "Top 10 for you") : it);
        return items;
    }

    /** The same item with a group heading (Android Auto puts a heading above each run of one group). */
    private static MediaBrowser.MediaItem grouped(MediaBrowser.MediaItem it, String group) {
        MediaDescription d = it.getDescription();
        Bundle ex = d.getExtras() == null ? new Bundle() : new Bundle(d.getExtras());
        ex.putString(GROUP, group);
        MediaDescription.Builder b = new MediaDescription.Builder().setMediaId(d.getMediaId()).setTitle(d.getTitle())
                .setSubtitle(d.getSubtitle()).setDescription(d.getDescription()).setExtras(ex);
        if (d.getIconUri() != null) b.setIconUri(d.getIconUri()); else b.setIconBitmap(d.getIconBitmap());
        return new MediaBrowser.MediaItem(b.build(), it.getFlags());
    }

    /** A list as a tile with a photo from it (Topics tab and authors). */
    private MediaBrowser.MediaItem tileFolder(String id, String title, String subtitle, String list, List<Nyt.Article> articles) {
        Bundle ex = new Bundle();
        ex.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1); // its articles as rows
        MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle)
                .setIconUri(ArtProvider.tile(this, list, articles)).setExtras(ex).build();
        return new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private static String count(int n) { return n + (n == 1 ? " article" : " articles"); }

    /** " · 45 min" left to hear in a list, when the lengths are known. */
    private String minutes(List<Nyt.Article> list) {
        long left = 0;
        for (Nyt.Article a : list) left += Math.max(0, nyt.duration(a.url) - nyt.position(a.url));
        return left < 60_000 ? "" : " · " + Math.round(left / 60000.0) + " min";
    }

    private MediaBrowser.MediaItem authorsFolder(String subtitle, List<Nyt.Article> pieces) {
        Bundle ex = new Bundle();
        ex.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2); // authors as tiles
        MediaDescription d = new MediaDescription.Builder().setMediaId(AUTHORS).setTitle("Authors you follow")
                .setSubtitle(subtitle).setIconUri(ArtProvider.tile(this, "authors", pieces)).setExtras(ex).build();
        return new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private MediaBrowser.MediaItem article(Nyt.Article a, String list, String subtitle) { return article(a, list, subtitle, null); }

    /**
     * One article row: its photo (or section letter), title and a line under it. Android Auto draws
     * how far you got (a bar, or a tick when heard) and a download mark for articles on the phone.
     */
    private MediaBrowser.MediaItem article(Nyt.Article a, String list, String subtitle, String group) {
        String id = OPEN + a.url;
        titles.put(id, a.title);
        if (list != null) listOf.put(a.url, list); else listOf.remove(a.url);
        Bundle ex = new Bundle();
        long d = nyt.duration(a.url), p = nyt.position(a.url);
        boolean heard = nyt.heard(a.url);
        ex.putInt("android.media.extra.PLAYBACK_STATUS", heard ? 2 : p > 5000 ? 1 : 0);
        if (!heard && p > 5000 && d > 0) ex.putDouble("androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE", Math.min(1.0, p / (double) d));
        if (Offline.local(this, a.url) != null) ex.putLong("android.media.extra.DOWNLOAD_STATUS", 2);
        if (group != null) ex.putString(GROUP, group);
        MediaDescription desc = new MediaDescription.Builder().setMediaId(id).setTitle(a.title).setSubtitle(subtitle)
                .setIconUri(ArtProvider.article(this, a.url, 256)).setExtras(ex).build();
        return new MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_PLAYABLE);
    }

    /** "Magazine · Jane Doe · 12 min left": section, first author and how long. */
    private String rowLine(Nyt.Article a) {
        return join(MainActivity.section(a.url), a.author != null && !a.author.trim().isEmpty() ? firstAuthor(a.author) : shortAuthor(a.url), carLength(a.url));
    }

    /** "12 min", or "4 min left" once started (the bar shows how far), or "Heard" (with a tick). */
    private String carLength(String url) {
        long d = nyt.duration(url), p = nyt.position(url);
        if (nyt.heard(url)) return "Heard";
        if (d <= 0) return p > 5000 ? "Started" : "";
        return Math.max(1, Math.round((p > 5000 ? d - p : d) / 60000.0)) + (p > 5000 ? " min left" : " min");
    }

    private String shortAuthor(String url) {
        String[] ab = nyt.about(url);
        return ab == null || ab[0] == null ? "" : firstAuthor(ab[0]);
    }

    private static String firstAuthor(String by) {
        by = by.replaceFirst("(?i)^by\\s+", "").trim();
        String[] names = by.split("\\s*(?:,|\\band\\b)\\s*");
        return names.length > 1 && !names[0].isEmpty() ? names[0] + " +" + (names.length - 1) : by;
    }

    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (b.length() > 0) b.append(" · ");
            b.append(p);
        }
        return b.toString();
    }

    /** Newest first, under Today / Yesterday / This week / Earlier headings. */
    private List<MediaBrowser.MediaItem> byDay(List<Nyt.Article> list, String from) {
        List<Nyt.Article> sorted = new ArrayList<>(list);
        sorted.sort((x, y) -> Long.compare(nyt.published(y.url), nyt.published(x.url)));
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        for (Nyt.Article a : sorted) {
            String line = rowLine(a);
            items.add(article(a, from, line.isEmpty() ? "New York Times" : line, MainActivity.dayName(nyt.published(a.url))));
        }
        return items;
    }

    /** Top 10 for you (test): a short summary under each headline, so you can pick in the car. */
    private String withSummary(Nyt.Article a, String st) {
        String sum = shortSummary(a);
        if (sum.isEmpty()) return st;
        return st.isEmpty() ? sum : st + " · " + sum;
    }

    private String shortSummary(Nyt.Article a) {
        String s = a.summary;
        if (s == null || s.trim().isEmpty()) { String[] ab = nyt.about(a.url); s = ab != null ? ab[1] : null; }
        if (s == null) return "";
        s = firstSentence(s).replaceAll("\\s+", " ").trim();
        if (s.length() <= 110) return s;
        int cut = s.lastIndexOf(' ', 107);
        return s.substring(0, cut > 60 ? cut : 107) + "…";
    }

    private List<MediaBrowser.MediaItem> articles(List<Nyt.Article> list, String from) {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        for (Nyt.Article a : list) {
            String st = nyt.status(a.url);
            if (LIST_FORYOU.equals(from)) { String sub = withSummary(a, join(MainActivity.section(a.url), carLength(a.url))); items.add(article(a, from, sub.isEmpty() ? "New York Times" : sub)); continue; }
            String line = rowLine(a);
            items.add(article(a, from, line.isEmpty() ? "New York Times" : line));
        }
        return items;
    }

    private List<MediaBrowser.MediaItem> history() {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        for (Nyt.Played p : nyt.history()) {
            Nyt.Article a = new Nyt.Article(p.title, p.url, null);
            items.add(article(a, LIST_HIST, join(hm.format(new Date(p.when)), rowLine(a)), MainActivity.dayName(p.when)));
        }
        return items;
    }
}
