package io.github.zonnestralen.podcast;

import android.content.Context;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Fills the search index with what is said in episodes. Everything is free and stays on the phone:
 * the podcast's own transcripts and chapter files (small downloads from the feed's links), and the words
 * the phone heard itself when "Transcribe downloaded episodes" or "Listen for sponsor phrases" is on.
 */
final class Search {
    /** Each run fetches at most this many transcripts and chapter files, so a big archive is done over a few runs. */
    private static final int PER_RUN = 40;
    private static final Object busy = new Object();
    /** How far the index is, for the search page: "Getting transcripts… 12". */
    static volatile String status = "";

    static boolean transcribe(Context c) { return Repo.prefs(c).getBoolean("transcribe", false); }

    /** After the phone finished transcribing an episode: its words into the index, before the download (and the words file) go. */
    static void heard(Db db, long ep) {
        File words = new File(db.file(ep).getPath() + ".words");
        try {
            db.said(ep, Db.PHONE, words.exists() ? Transcript.words(Files.readAllLines(words.toPath(), StandardCharsets.UTF_8)) : null, 0);
        } catch (Exception e) {
            db.said(ep, Db.PHONE, null, -1);
        }
    }

    /** Chapters fetched for the episode page or the player: also into the index. */
    static void chapters(Db db, long ep, String json) {
        if (!db.indexed(ep, Db.CHAPTER)) db.said(ep, Db.CHAPTER, Transcript.chapters(json), 0);
    }

    /** One round of fetching; returns how many episodes were added. Safe to call from any background thread. */
    static int work(Context c, Ads.Clock stop) {
        synchronized (busy) {
            Db db = Db.get(c);
            int added = 0;
            try {
                for (long ep : db.heardNotIndexed()) { heard(db, ep); added++; }
                List<String[]> l = db.toIndex(Db.PODCAST, PER_RUN);
                int i = 0;
                for (String[] x : l) {
                    if (stop.stop()) return added;
                    status = "Getting transcripts… " + (++i) + " of " + l.size();
                    Repo.changed();
                    long ep = Long.parseLong(x[0]);
                    try {
                        String body = new String(Net.get(x[1], 8 << 20), StandardCharsets.UTF_8);
                        db.said(ep, Db.PODCAST, Transcript.parse(body, x[2]), 0);
                        added++;
                    } catch (Exception e) {
                        if (e instanceof java.io.FileNotFoundException) db.said(ep, Db.PODCAST, null, -1); // gone: don't ask again
                        else if (!online(c)) return added; // no connection: next time
                        else db.said(ep, Db.PODCAST, null, -1);
                    }
                }
                l = db.toIndex(Db.CHAPTER, PER_RUN);
                i = 0;
                for (String[] x : l) {
                    if (stop.stop()) return added;
                    status = "Getting chapters… " + (++i) + " of " + l.size();
                    Repo.changed();
                    long ep = Long.parseLong(x[0]);
                    try {
                        db.said(ep, Db.CHAPTER, Transcript.chapters(new String(Net.get(x[1], 2 << 20), StandardCharsets.UTF_8)), 0);
                        added++;
                    } catch (Exception e) {
                        if (!online(c)) return added;
                        db.said(ep, Db.CHAPTER, null, -1);
                    }
                }
                return added;
            } finally {
                status = "";
                Repo.changed();
            }
        }
    }

    private static boolean online(Context c) {
        android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
        return cm != null && cm.getActiveNetwork() != null;
    }
}
