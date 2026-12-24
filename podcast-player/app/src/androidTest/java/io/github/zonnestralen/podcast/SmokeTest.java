package io.github.zonnestralen.podcast;

import static org.junit.Assert.*;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Walks through the app on an emulator with the real Pivot feed, and browses it the way Android Auto does. */
@RunWith(AndroidJUnit4.class)
public class SmokeTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final UiDevice d = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    private MediaBrowser browser;
    private MediaController car;

    private void shot(String n) { d.waitForIdle(2000); d.takeScreenshot(new File(c.getExternalFilesDir(null), n + ".png")); }

    private static void main(Runnable r) { InstrumentationRegistry.getInstrumentation().runOnMainSync(r); }

    private static void until(String what, int seconds, Callable<Boolean> ok) throws Exception {
        for (int i = 0; i < seconds * 4; i++) { if (ok.call()) return; Thread.sleep(250); }
        fail("Timed out: " + what);
    }

    private UiObject2 find(androidx.test.uiautomator.BySelector s) {
        UiObject2 o = d.wait(Until.findObject(s), 20000);
        assertNotNull("Not on screen: " + s, o);
        return o;
    }

    private List<MediaBrowser.MediaItem> browse(String id) throws Exception {
        CountDownLatch l = new CountDownLatch(1);
        Object[] r = new Object[1];
        main(() -> browser.subscribe(id, new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String p, List<MediaBrowser.MediaItem> k) { r[0] = k; l.countDown(); }
            @Override public void onError(String p) { l.countDown(); }
        }));
        assertTrue("No answer for " + id, l.await(20, TimeUnit.SECONDS));
        assertNotNull("Error for " + id, r[0]);
        @SuppressWarnings("unchecked") List<MediaBrowser.MediaItem> k = (List<MediaBrowser.MediaItem>) r[0];
        for (MediaBrowser.MediaItem i : k) Log.i("Smoke", id + " > " + i.getMediaId() + " | " + i.getDescription().getTitle() + " | " + i.getDescription().getSubtitle());
        main(() -> browser.unsubscribe(id));
        return k;
    }

    private long now() {
        PlaybackState s = car.getPlaybackState();
        if (s == null) return -1;
        long p = s.getPosition();
        return s.getState() == PlaybackState.STATE_PLAYING ? p + android.os.SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime() : p;
    }

    private boolean playing() { PlaybackState s = car.getPlaybackState(); return s != null && s.getState() == PlaybackState.STATE_PLAYING; }

    @Test public void everything() throws Exception {
        // Phone: first start shows the standard podcasts by themselves (no automatic downloads during the test)
        Repo.prefs(c).edit().putBoolean("auto_dl", false).commit();
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Db db = Db.get(c);
        Db.Show pivot = null;
        try {
            until("standard podcasts loaded", 300, () -> db.shows().size() == Repo.DEFAULTS.length);
        } finally {
            for (Db.Show x : db.shows()) { Log.i("Smoke", "show " + x.title + " | " + x.author + " | " + x.url); if (x.title.contains("Pivot")) pivot = x; }
        }
        assertNotNull("Pivot", pivot);
        // up to the latest three of each, from the past 60 days (a summer series has none now)
        int fresh = db.list("new", 100).size();
        Log.i("Smoke", "new: " + fresh);
        assertTrue("new " + fresh, fresh >= 2 * Repo.DEFAULTS.length && fresh <= 3 * Repo.DEFAULTS.length);
        find(By.desc("Play"));
        Thread.sleep(4000);
        shot("1-new");

        // Phone: play and open the player
        find(By.desc("Play")).click();
        find(By.desc("Open player"));

        // Car: the same path Android Auto uses
        CountDownLatch on = new CountDownLatch(1);
        main(() -> {
            browser = new MediaBrowser(c, new ComponentName(c, PlayService.class), new MediaBrowser.ConnectionCallback() {
                @Override public void onConnected() { on.countDown(); }
            }, null);
            browser.connect();
        });
        assertTrue(on.await(20, TimeUnit.SECONDS));
        main(() -> car = new MediaController(c, browser.getSessionToken()));
        until("playing", 60, this::playing);
        long a = now();
        Thread.sleep(6000);
        assertTrue("moves on", now() > a + 4000);
        find(By.desc("Open player")).click();
        Thread.sleep(2500);
        shot("2-player");

        List<MediaBrowser.MediaItem> tabs = browse(browser.getRoot());
        assertEquals(4, tabs.size()); // Up next, Continue, New, Podcasts
        List<MediaBrowser.MediaItem> shows = browse("shows");
        assertTrue(shows.get(0).isBrowsable());
        assertEquals(Repo.DEFAULTS.length, shows.size());
        List<MediaBrowser.MediaItem> eps = browse("show:" + pivot.id);
        assertTrue(eps.size() > 20);
        assertTrue(eps.get(5).isPlayable());
        assertTrue("length in the car list", String.valueOf(eps.get(5).getDescription().getSubtitle()).matches(".* (h|min).*"));
        try (InputStream in = c.getContentResolver().openInputStream(eps.get(5).getDescription().getIconUri())) {
            assertTrue(BitmapFactory.decodeStream(in).getWidth() >= 300);
        }

        // Car: buttons
        PlaybackState s = car.getPlaybackState();
        Log.i("Smoke", "custom actions " + s.getCustomActions());
        assertEquals(4, s.getCustomActions().size()); // back 15, forward 30, skip ad, bookmark
        assertTrue("next", (s.getActions() & PlaybackState.ACTION_SKIP_TO_NEXT) != 0);
        long p = now();
        main(() -> car.getTransportControls().sendCustomAction(s.getCustomActions().get(1), null));
        until("forward 30", 15, () -> now() > p + 28000);

        // Car: pick another episode, jump in it, go to the next one and return: it resumes
        String pick = eps.get(5).getMediaId();
        main(() -> car.getTransportControls().playFromMediaId(pick, null));
        until("picked episode", 40, () -> playing() && eps.get(5).getDescription().getTitle().toString().contentEquals(String.valueOf(car.getMetadata().getDescription().getTitle())));
        main(() -> car.getTransportControls().seekTo(300000));
        until("seek", 40, () -> playing() && now() > 301000);
        main(() -> car.getTransportControls().pause());
        until("pause", 10, () -> !playing());
        until("position saved", 10, () -> db.ep(PlayService.epOf(pick)).pos > 300000);
        assertEquals(2, db.list("cont", 10).size());
        main(() -> car.getTransportControls().play());
        until("play", 20, this::playing);
        // Steering wheel Next / Previous: +30 s / -15 s in the same episode, not another episode
        long w = now();
        main(() -> car.getTransportControls().skipToNext());
        until("wheel next = +30 s", 20, () -> playing() && now() > w + 28000 && now() < w + 40000
                && eps.get(5).getDescription().getTitle().toString().contentEquals(String.valueOf(car.getMetadata().getDescription().getTitle())));
        long w2 = now();
        main(() -> car.getTransportControls().skipToPrevious());
        until("wheel previous = -15 s", 20, () -> playing() && now() < w2 - 10000 && now() > w2 - 20000);
        String other = eps.get(6).getMediaId();
        main(() -> car.getTransportControls().playFromMediaId(other, null));
        until("other episode", 40, () -> playing() && now() < 200000
                && eps.get(6).getDescription().getTitle().toString().contentEquals(String.valueOf(car.getMetadata().getDescription().getTitle())));
        main(() -> car.getTransportControls().playFromMediaId(pick, null));
        until("resumes after 5:00", 40, () -> playing() && now() > 300000 && now() < 350000);

        // Play queue: an episode added while the queue plays joins it, one taken out leaves it
        long q1 = PlayService.epOf(eps.get(7).getMediaId()), q2 = PlayService.epOf(eps.get(8).getMediaId());
        db.upNext(q1, true);
        main(() -> car.getTransportControls().playFromMediaId(PlayService.id(q1, "next"), null));
        until("play queue", 40, () -> playing() && PlayService.epOf(Repo.prefs(c).getString("current", "")) == q1);
        db.upNext(q2, true);
        Repo.changed();
        until("queue grows", 15, () -> car.getQueue() != null && car.getQueue().size() == 2);
        db.upNext(q2, false);
        Repo.changed();
        until("queue shrinks", 15, () -> car.getQueue() != null && car.getQueue().size() == 1);
        db.upNext(q1, false);

        // An older episode downloaded by hand stays a month from the download, not from its date
        Db.Ep old = null;
        for (Db.Ep e : db.list("show:" + pivot.id, 300)) if (e.pub > 0 && e.pub < System.currentTimeMillis() - 40 * 86400000L) { old = e; break; }
        assertNotNull("older episode", old);
        java.nio.file.Files.write(db.file(old.id).toPath(), new byte[100]);
        db.dl(old.id, 2);
        db.clean();
        assertEquals("fresh download of an old episode stays", 2, db.ep(old.id).dl);
        assertTrue(db.file(old.id).setLastModified(System.currentTimeMillis() - 31 * 86400000L));
        db.clean();
        assertEquals("goes after a month", 0, db.ep(old.id).dl);

        // Search: whole words
        assertTrue(db.search("pivot").size() > 20);
        for (Db.Ep e : db.search("ai")) assertTrue(e.title, Text.words(e.title + " " + e.showTitle).contains(" ai "));

        // Car: voice, "play pivot"
        main(() -> car.getTransportControls().playFromSearch("pivot", new Bundle()));
        until("voice", 40, () -> playing() && PlayService.epOf(Repo.prefs(c).getString("current", "")) != PlayService.epOf(pick));
        main(() -> car.getTransportControls().pause());
        Thread.sleep(1500);

        // Phone: the other screens
        find(By.desc("Close player")).click();
        Thread.sleep(800);
        find(By.text("Continue")).click();
        Thread.sleep(2000);
        shot("3-continue");
        find(By.text("Podcasts").clickable(true)).click();
        Thread.sleep(3000);
        shot("3-podcasts");
        find(By.text(pivot.title)).click();
        Thread.sleep(2500);
        shot("4-podcast");

        // Download the shortest of some episodes
        Db.Ep small = null;
        for (Db.Ep e : db.list("show:" + pivot.id, 60)) if (e.dur > 0 && (small == null || e.dur < small.dur)) small = e;
        long id = small.id;
        db.dl(id, 1);
        Jobs.download(c);
        until("download", 150, () -> db.ep(id).dl == 2);
        assertTrue(db.file(id).length() > 1000000);

        // Ad check by comparing downloads, on that episode
        Repo.prefs(c).edit().putBoolean("ads_two", true).commit();
        db.scan(id, Ads.TWO, Db.WAIT, "Waiting", 0);
        Jobs.scan(c, false);
        until("compared", 240, () -> db.scan(id, Ads.TWO).state >= Db.DONE);
        Db.Scan two = db.scan(id, Ads.TWO);
        Log.i("Smoke", "two copies: " + two.state + " " + two.note + " ads " + db.ads(id, true, false).size());
        assertEquals(two.note, Db.DONE, two.state);

        // Episode page with the ad block, and the settings page
        d.pressBack();
        Thread.sleep(800);
        find(By.text("Podcasts").clickable(true)).click();
        Thread.sleep(800);
        find(By.text(pivot.title)).click();
        Thread.sleep(1500);
        UiObject2 list = find(By.clazz("android.widget.ListView"));
        list.scrollUntil(androidx.test.uiautomator.Direction.DOWN, Until.findObject(By.text(small.title)));
        find(By.text(small.title)).click();
        Thread.sleep(2500);
        shot("6-episode");
        d.pressBack();
        Thread.sleep(500);
        d.pressBack();
        Thread.sleep(500);
        find(By.desc("Settings")).click();
        Thread.sleep(800);
        // the settings page is longer than the screen: scroll to the ad switches
        find(By.clazz("android.widget.ScrollView")).scrollUntil(androidx.test.uiautomator.Direction.DOWN, Until.findObject(By.text("Compare two downloads")));
        find(By.text("Compare two downloads"));
        Thread.sleep(1500);
        shot("7-settings");

        // Speech check: the speech engine must load and start; a whole episode takes longer than the test allows
        Repo.prefs(c).edit().putBoolean("ads_speech", true).putBoolean("now:" + id, true).commit();
        db.scan(id, Ads.SPEECH, Db.WAIT, "Waiting", 0);
        Jobs.scan(c, false);
        try {
            until("listening", 300, () -> { Db.Scan sp = db.scan(id, Ads.SPEECH); return sp.state >= Db.DONE || sp.done > 0 || String.valueOf(sp.note).matches("Listening… [1-9].*"); });
        } finally {
            Db.Scan sp = db.scan(id, Ads.SPEECH);
            Log.i("Smoke", "speech: " + sp.state + " " + sp.note + " at " + sp.done);
        }
        assertTrue(db.scan(id, Ads.SPEECH).note, db.scan(id, Ads.SPEECH).state != Db.FAILED);

        // Search inside episodes: a transcript in the index is found, and a tap plays from just before that moment
        Db.Ep target = db.list("show:" + pivot.id, 60).get(3);
        List<Transcript.Seg> segs = new java.util.ArrayList<>();
        segs.add(new Transcript.Seg(120000, "and that is why the zebracorn valuation makes no sense at all"));
        segs.add(new Transcript.Seg(140000, "let's move on to the next topic"));
        db.said(target.id, Db.PODCAST, segs, 0);
        assertEquals(1, db.find("zebracorn valu", 0, 10).size());
        assertEquals("voice search by what was said", target.id, db.search("zebracorn").get(0).id);
        d.pressBack();
        Thread.sleep(800);
        find(By.desc("Search")).click();
        UiObject2 sq = find(By.clazz("android.widget.EditText"));
        sq.setText("zebracorn");
        d.pressEnter();
        find(By.descStartsWith("Play from 2:00"));
        Thread.sleep(1500);
        shot("5-find");
        find(By.descStartsWith("Play from 2:00")).click();
        until("plays from the moment", 40, () -> playing() && now() > 110000 && now() < 170000
                && PlayService.epOf(Repo.prefs(c).getString("current", "")) == target.id);
        // the player offers the transcript; it opens with the line playing now marked
        find(By.desc("Open player")).click();
        Thread.sleep(2000);
        shot("2-player-transcript");
        find(By.text("Transcript")).click();
        find(By.descStartsWith("Play from 2:20"));
        Thread.sleep(1500);
        shot("5-transcript");
        main(() -> car.getTransportControls().pause());

        // Search, from the Podcasts tab
        d.pressBack();
        Thread.sleep(800);
        find(By.text("Podcasts").clickable(true)).click();
        Thread.sleep(800);
        find(By.desc("Add podcast")).click();
        UiObject2 q = find(By.clazz("android.widget.EditText"));
        q.setText("hard fork");
        d.pressEnter();
        find(By.desc("Add"));
        Thread.sleep(3000);
        shot("5-search");

        // Suggested podcasts in the Podcasts tab (charts only: the test has no Claude key). Logged, not required: Apple's charts may be down.
        d.pressBack();
        Thread.sleep(800);
        long t0 = System.currentTimeMillis();
        List<Suggest.Item> sg = Suggest.get(c);
        while (sg.isEmpty() && System.currentTimeMillis() - t0 < 60000) { Thread.sleep(2000); sg = Suggest.get(c); }
        Log.i("Smoke", "suggested: " + sg.size() + (sg.isEmpty() ? "" : ", first " + sg.get(0).title + " | " + sg.get(0).reason + " | about " + sg.get(0).about.length() + " chars"));
        if (!sg.isEmpty()) {
            find(By.text("Podcasts").clickable(true)).click();
            Thread.sleep(2500);
            find(By.clazz("android.widget.ListView")).scrollUntil(androidx.test.uiautomator.Direction.DOWN, Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)suggested"))));
            find(By.clazz("android.widget.ListView")).scrollUntil(androidx.test.uiautomator.Direction.DOWN, Until.findObject(By.text("Send my podcast list to Claude")));
            find(By.text("Send my podcast list to Claude"));
            find(By.clazz("android.widget.ListView")).scroll(androidx.test.uiautomator.Direction.DOWN, 0.4f);
            Thread.sleep(1500);
            shot("8-suggested");
        }
    }
}
