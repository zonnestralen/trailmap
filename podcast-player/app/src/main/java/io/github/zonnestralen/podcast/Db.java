package io.github.zonnestralen.podcast;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Podcasts, episodes and listening positions. */
final class Db extends SQLiteOpenHelper {
    static final class Show {
        long id;
        String url, title, author, image;
    }

    static final class Ep {
        long id, show, pub, dur, pos;
        String title, url, image, desc, showTitle;
        boolean played, hidden;
        long last; // when it was last played
        int dl; // 0 no, 1 waiting or busy, 2 on the phone
        /** Episode artwork, else the podcast's. */
        String art;

        long left() { return dur > 0 ? Math.max(0, dur - pos) : 0; }
    }

    private static Db db;

    static synchronized Db get(Context c) {
        if (db == null) db = new Db(c.getApplicationContext());
        return db;
    }

    private final File audio;

    private Db(Context c) {
        super(c, "podcasts.db", null, 8);
        setWriteAheadLoggingEnabled(true);
        audio = new File(c.getFilesDir(), "audio");
        audio.mkdirs();
    }

    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE show(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT UNIQUE, title TEXT, author TEXT, image TEXT, etag TEXT, modified TEXT)");
        d.execSQL("CREATE TABLE ep(id INTEGER PRIMARY KEY AUTOINCREMENT, show INTEGER, guid TEXT, title TEXT, url TEXT, image TEXT, descr TEXT,"
                + " pub INTEGER, dur INTEGER DEFAULT 0, pos INTEGER DEFAULT 0, last INTEGER DEFAULT 0, played INTEGER DEFAULT 0,"
                + " fresh INTEGER DEFAULT 0, dl INTEGER DEFAULT 0, UNIQUE(show, guid))");
        d.execSQL("CREATE INDEX ep_pub ON ep(show, pub)");
        onUpgrade(d, 1, 8);
    }

    @Override public void onUpgrade(SQLiteDatabase d, int a, int b) {
        if (a < 2) {
            // auto: 1 once the automatic download has dealt with this episode, so a deleted download doesn't come back
            d.execSQL("ALTER TABLE ep ADD COLUMN auto INTEGER DEFAULT 0");
            // ad checks per episode and method (2 = two copies, 3 = speech): state, a short note, and progress for speech
            d.execSQL("CREATE TABLE scan(ep INTEGER, method INTEGER, state INTEGER, note TEXT, done INTEGER DEFAULT 0, PRIMARY KEY(ep, method))");
            d.execSQL("CREATE TABLE ad(ep INTEGER, method INTEGER, start INTEGER, stop INTEGER)");
        }
        if (a < 3) {
            // the first 4 minutes of each transcript ("start end word" lines), to learn the podcast's opening line
            d.execSQL("CREATE TABLE opening(ep INTEGER PRIMARY KEY, show INTEGER, words TEXT)");
            // the automatic download now keeps more episodes: look again at those not downloaded
            d.execSQL("UPDATE ep SET auto=0 WHERE dl=0 AND played=0");
        }
        if (a < 4) d.execSQL("CREATE TABLE upnext(ep INTEGER PRIMARY KEY, added INTEGER)");
        // hidden: swiped away; no longer in New, Play queue, Continue or Listened, and its download goes
        if (a < 5) d.execSQL("ALTER TABLE ep ADD COLUMN hidden INTEGER DEFAULT 0");
        if (a < 6) {
            d.execSQL("ALTER TABLE ep ADD COLUMN chapters TEXT"); // address of a Podcasting 2.0 chapters file
            d.execSQL("CREATE TABLE bookmark(id INTEGER PRIMARY KEY AUTOINCREMENT, ep INTEGER, pos INTEGER, made INTEGER)");
        }
        if (a < 7) {
            d.execSQL("ALTER TABLE show ADD COLUMN lang TEXT");
            d.execSQL("UPDATE show SET etag=NULL, modified=NULL"); // read every feed once more, for its language
        }
        if (a < 8) {
            // the podcast's own transcript (Podcasting 2.0): address and type
            d.execSQL("ALTER TABLE ep ADD COLUMN transcript TEXT");
            d.execSQL("ALTER TABLE ep ADD COLUMN ttype TEXT");
            // what was said in episodes, in pieces of about 20 s, for search: text, episode, start (ms, -1 unknown), source
            d.execSQL("CREATE VIRTUAL TABLE said USING fts4(body, ep, at, src, notindexed=ep, notindexed=at, notindexed=src)");
            // which episodes have been put in it, from which source, and how many pieces (0: nothing usable, -1: failed)
            d.execSQL("CREATE TABLE heard(ep INTEGER, src INTEGER, n INTEGER, made INTEGER, PRIMARY KEY(ep, src))");
            if (a > 1) d.execSQL("UPDATE show SET etag=NULL, modified=NULL"); // read every feed once more, for transcripts
        }
    }

    // ---------- search inside episodes

    /** Where a piece of text comes from: the phone's transcript, the podcast's own transcript, or a chapter title. */
    static final int PHONE = 1, PODCAST = 2, CHAPTER = 3;

    static final class Hit {
        long ep, at;
        int src;
        String snip;
    }

    /** Puts an episode's pieces from one source in the search index, in place of what was there. */
    void said(long ep, int src, List<Transcript.Seg> l, int n) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.execSQL("DELETE FROM said WHERE docid IN (SELECT docid FROM said WHERE ep=" + ep + " AND src=" + src + ")");
            if (l != null) {
                android.database.sqlite.SQLiteStatement st = d.compileStatement("INSERT INTO said(body, ep, at, src) VALUES (?,?,?,?)");
                for (Transcript.Seg x : l) {
                    st.clearBindings();
                    st.bindString(1, x.text); st.bindLong(2, ep); st.bindLong(3, x.at); st.bindLong(4, src);
                    st.executeInsert();
                }
            }
            ContentValues v = new ContentValues();
            v.put("ep", ep); v.put("src", src); v.put("n", l == null ? n : l.size()); v.put("made", System.currentTimeMillis());
            d.insertWithOnConflict("heard", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    boolean indexed(long ep, int src) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM heard WHERE ep=" + ep + " AND src=" + src, null)) { return c.moveToNext(); }
    }

    /** Episodes with a transcript or chapters file that is not in the index yet, newest first: {id, address, type}. */
    List<String[]> toIndex(int src, int limit) {
        String col = src == PODCAST ? "transcript" : "chapters";
        List<String[]> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id," + col + ",ttype FROM ep WHERE " + col + " IS NOT NULL AND " + col + "<>'' AND hidden=0"
                + " AND id NOT IN (SELECT ep FROM heard WHERE src=" + src + ") ORDER BY pub DESC LIMIT " + limit, null)) {
            while (c.moveToNext()) l.add(new String[]{c.getString(0), c.getString(1), c.getString(2)});
        }
        return l;
    }

    /** Downloaded episodes the phone has transcribed but whose words are not in the index yet. */
    List<Long> heardNotIndexed() {
        List<Long> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT ep FROM scan WHERE method=3 AND state=3"
                + " AND ep NOT IN (SELECT ep FROM heard WHERE src=" + PHONE + ")", null)) {
            while (c.moveToNext()) l.add(c.getLong(0));
        }
        return l;
    }

    /** How many episodes can be searched inside: {own transcript or phone transcript, chapters only, still to fetch}. */
    int[] coverage() {
        int[] r = new int[3];
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(DISTINCT ep) FROM heard WHERE n>0 AND src IN (1,2)", null)) { if (c.moveToNext()) r[0] = c.getInt(0); }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM heard h WHERE src=3 AND n>0 AND NOT EXISTS (SELECT 1 FROM heard g WHERE g.ep=h.ep AND g.src IN (1,2) AND g.n>0)", null)) { if (c.moveToNext()) r[1] = c.getInt(0); }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM ep WHERE hidden=0 AND transcript IS NOT NULL AND transcript<>''"
                + " AND id NOT IN (SELECT ep FROM heard WHERE src=2)", null)) { if (c.moveToNext()) r[2] = c.getInt(0); }
        return r;
    }

    /** Moments that match: in all episodes (onlyEp 0) or in one, best first in all, in time order in one. Marks around matches: \u0001 and \u0002. */
    List<Hit> find(String q, long onlyEp, int limit) {
        List<Hit> l = new ArrayList<>();
        String m = Transcript.match(q);
        if (m.isEmpty()) return l;
        String sql = "SELECT ep, at, src, snippet(said, '\u0001', '\u0002', '…', 0, 18) FROM said WHERE said MATCH ?"
                + (onlyEp > 0 ? " AND ep=" + onlyEp + " ORDER BY CAST(at AS INTEGER)" : " ORDER BY CAST(src AS INTEGER) DESC") + " LIMIT " + limit;
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{m})) {
            while (c.moveToNext()) {
                Hit h = new Hit();
                h.ep = c.getLong(0); h.at = c.getLong(1); h.src = c.getInt(2); h.snip = c.getString(3);
                l.add(h);
            }
        } catch (android.database.SQLException ignored) {
            // a search the index can't read
        }
        return l;
    }

    /** All of an episode's transcript, in time order: the podcast's own when there is one, else the phone's. */
    List<Hit> transcript(long ep) {
        List<Hit> l = new ArrayList<>();
        for (int src : new int[]{PODCAST, PHONE}) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT at, body FROM said WHERE docid IN (SELECT docid FROM said WHERE ep=" + ep + " AND src=" + src + ")"
                    + " ORDER BY CAST(at AS INTEGER), docid", null)) {
                while (c.moveToNext()) {
                    Hit h = new Hit();
                    h.ep = ep; h.at = c.getLong(0); h.src = src; h.snip = c.getString(1);
                    l.add(h);
                }
            }
            if (!l.isEmpty()) break;
        }
        return l;
    }

    /** Whether an episode has a transcript in the index: 0 none, else the source (the podcast's own first). */
    int transcriptOf(long ep) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT src FROM heard WHERE ep=" + ep + " AND src IN (1,2) AND n>0 ORDER BY src DESC", null)) {
            return c.moveToNext() ? c.getInt(0) : 0;
        }
    }

    /** Episodes whose title or show notes have all the words, titles first, newest first. */
    List<Ep> findEps(String q, int limit) {
        List<String> words = new ArrayList<>();
        for (String w : Text.words(q).trim().split(" ")) if (!w.isEmpty()) words.add(w);
        List<Ep> out = new ArrayList<>();
        if (words.isEmpty()) return out;
        StringBuilder where = new StringBuilder("e.hidden=0");
        for (String w : words) {
            String like = android.database.DatabaseUtils.sqlEscapeString("%" + w + "%");
            where.append(" AND (e.title LIKE ").append(like).append(" OR e.descr LIKE ").append(like).append(" OR s.title LIKE ").append(like).append(')');
        }
        List<Ep> inTitle = new ArrayList<>(), inNotes = new ArrayList<>();
        for (Ep e : query(where.toString(), "e.pub DESC", 400)) {
            String t = Text.words(e.title + " " + e.showTitle), all = t + Text.words(e.desc);
            boolean title = true, any = true;
            for (String w : words) {
                if (!t.contains(" " + w)) title = false;
                if (!all.contains(" " + w)) any = false;
            }
            if (title) inTitle.add(e); else if (any) inNotes.add(e);
        }
        out.addAll(inTitle);
        out.addAll(inNotes);
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    /** Whether the English speech model makes sense for a podcast (also when the feed doesn't say). */
    boolean english(long show) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT lang FROM show WHERE id=" + show, null)) {
            String l = c.moveToNext() ? c.getString(0) : null;
            return l == null || l.isEmpty() || l.toLowerCase(java.util.Locale.ROOT).startsWith("en");
        }
    }

    // ---------- bookmarks

    void bookmark(long ep, long pos) {
        ContentValues v = new ContentValues();
        v.put("ep", ep); v.put("pos", pos); v.put("made", System.currentTimeMillis());
        getWritableDatabase().insert("bookmark", null, v);
    }

    void unbookmark(long id) { getWritableDatabase().delete("bookmark", "id=" + id, null); }

    /** {id, position} of an episode's bookmarks, in time order. */
    List<long[]> bookmarks(long ep) {
        List<long[]> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,pos FROM bookmark WHERE ep=" + ep + " ORDER BY pos", null)) {
            while (c.moveToNext()) l.add(new long[]{c.getLong(0), c.getLong(1)});
        }
        return l;
    }

    String chapters(long ep) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT chapters FROM ep WHERE id=" + ep, null)) {
            return c.moveToNext() ? c.getString(0) : null;
        }
    }

    /** Queue places of episodes swiped away, for Undo. */
    private final java.util.Map<Long, Long> queuedAt = new java.util.concurrent.ConcurrentHashMap<>();

    void hide(long ep, boolean yes) {
        if (yes) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT added FROM upnext WHERE ep=" + ep, null)) {
                if (c.moveToNext()) queuedAt.put(ep, c.getLong(0));
            }
            upNext(ep, false);
        }
        getWritableDatabase().execSQL("UPDATE ep SET hidden=" + (yes ? 1 : 0) + " WHERE id=" + ep);
    }

    /** Undo of a swipe: visible again, and back in its old place in the Play queue. */
    void unhide(long ep) {
        hide(ep, false);
        Long at = queuedAt.remove(ep);
        if (at != null) getWritableDatabase().execSQL("INSERT OR IGNORE INTO upnext(ep, added) VALUES(" + ep + "," + at + ")");
    }

    // ---------- Play queue: episodes picked by hand, played one after another

    void upNext(long ep, boolean in) {
        if (in) getWritableDatabase().execSQL("INSERT OR IGNORE INTO upnext(ep, added) VALUES(" + ep + "," + System.currentTimeMillis() + ")");
        else getWritableDatabase().delete("upnext", "ep=" + ep, null);
    }

    boolean inUpNext(long ep) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM upnext WHERE ep=" + ep, null)) { return c.moveToNext(); }
    }

    void opening(long ep, long show, String words) {
        ContentValues v = new ContentValues();
        v.put("ep", ep); v.put("show", show); v.put("words", words);
        getWritableDatabase().insertWithOnConflict("opening", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Opening transcripts of a podcast's latest episodes: episode id and words. */
    List<Object[]> openings(long show, int max) {
        List<Object[]> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT o.ep,o.words FROM opening o JOIN ep e ON e.id=o.ep WHERE o.show=" + show
                + " ORDER BY e.pub DESC LIMIT " + max, null)) {
            while (c.moveToNext()) l.add(new Object[]{c.getLong(0), c.getString(1)});
        }
        return l;
    }

    // ---------- ad checks

    static final int WAIT = 1, BUSY = 2, DONE = 3, FAILED = 4;

    static final class Scan {
        long ep;
        int method, state;
        String note;
        long done;
    }

    Scan scan(long ep, int method) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT state,note,done FROM scan WHERE ep=" + ep + " AND method=" + method, null)) {
            Scan s = new Scan();
            s.ep = ep; s.method = method;
            if (c.moveToNext()) { s.state = c.getInt(0); s.note = c.getString(1); s.done = c.getLong(2); }
            return s;
        }
    }

    void scan(long ep, int method, int state, String note, long done) {
        ContentValues v = new ContentValues();
        v.put("ep", ep); v.put("method", method); v.put("state", state); v.put("note", note); v.put("done", done);
        getWritableDatabase().insertWithOnConflict("scan", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Downloaded episodes whose check by this method is waiting, newest first. */
    List<Ep> toScan(int method) {
        return query("e.dl=2 AND e.id IN (SELECT ep FROM scan WHERE method=" + method + " AND state IN (1,2))", "e.pub DESC", 50);
    }

    /** Asks for an ad check of every downloaded, unplayed episode that hasn't had one by this method. */
    void wantScans(int method) {
        getWritableDatabase().execSQL("INSERT OR IGNORE INTO scan(ep,method,state,note) SELECT id," + method + ",1,'Waiting' FROM ep WHERE dl=2 AND played=0");
    }

    void ads(long ep, int method, List<long[]> parts) {
        SQLiteDatabase d = getWritableDatabase();
        d.delete("ad", "ep=" + ep + " AND method=" + method, null);
        for (long[] p : parts) {
            ContentValues v = new ContentValues();
            v.put("ep", ep); v.put("method", method); v.put("start", p[0]); v.put("stop", p[1]);
            d.insert("ad", null, v);
        }
    }

    void addAd(long ep, int method, long start, long stop) {
        ContentValues v = new ContentValues();
        v.put("ep", ep); v.put("method", method); v.put("start", start); v.put("stop", stop);
        getWritableDatabase().insert("ad", null, v);
    }

    /** Ad parts of an episode by the given methods, joined where they overlap, in time order. */
    List<long[]> ads(long ep, boolean two, boolean speech) {
        List<long[]> l = new ArrayList<>();
        // 2: two copies, 3: sponsor phrases, 4: opening ad (found with speech), 5: marked by hand with Skip ad
        String m = " AND method IN (5" + (two ? ",2" : "") + (speech ? ",3,4" : "") + ")";
        try (Cursor c = getReadableDatabase().rawQuery("SELECT start,stop FROM ad WHERE ep=" + ep + m + " ORDER BY start", null)) {
            while (c.moveToNext()) {
                long s = c.getLong(0), e = c.getLong(1);
                if (!l.isEmpty() && s <= l.get(l.size() - 1)[1]) l.get(l.size() - 1)[1] = Math.max(e, l.get(l.size() - 1)[1]);
                else l.add(new long[]{s, e});
            }
        }
        return l;
    }

    /** Episodes to download by themselves: everything from the past week, and at least the latest three, per podcast. */
    int autoDownload() {
        SQLiteDatabase d = getWritableDatabase();
        long week = System.currentTimeMillis() - 7 * 86400000L, month = System.currentTimeMillis() - 30 * 86400000L;
        int n = 0;
        for (Show s : shows()) {
            List<Long> want = new ArrayList<>();
            try (Cursor c = d.rawQuery("SELECT id,pub,auto,dl,played+hidden FROM ep WHERE show=" + s.id + " ORDER BY pub DESC LIMIT 200", null)) {
                int k = 0;
                while (c.moveToNext()) {
                    if (k++ >= 3 && c.getLong(1) <= week || c.getLong(1) > 0 && c.getLong(1) < month) break;
                    if (c.getInt(2) == 1) continue;
                    want.add(c.getLong(0));
                    if (c.getInt(3) == 0 && c.getInt(4) == 0) {
                        d.execSQL("UPDATE ep SET dl=1 WHERE id=" + c.getLong(0));
                        n++;
                    }
                }
            }
            for (long id : want) d.execSQL("UPDATE ep SET auto=1 WHERE id=" + id);
        }
        return n;
    }

    File file(long ep) { return new File(audio, ep + ".audio"); }
    File part(long ep) { return new File(audio, ep + ".part"); }

    // ---------- podcasts

    List<Show> shows() {
        List<Show> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,url,title,author,image FROM show ORDER BY title COLLATE NOCASE", null)) {
            while (c.moveToNext()) l.add(show(c));
        }
        return l;
    }

    Show show(long id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,url,title,author,image FROM show WHERE id=" + id, null)) {
            return c.moveToNext() ? show(c) : null;
        }
    }

    private Show show(Cursor c) {
        Show s = new Show();
        s.id = c.getLong(0); s.url = c.getString(1); s.title = c.getString(2); s.author = c.getString(3); s.image = c.getString(4);
        return s;
    }

    String[] validators(long show) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT etag,modified FROM show WHERE id=" + show, null)) {
            return c.moveToNext() ? new String[]{c.getString(0), c.getString(1)} : new String[2];
        }
    }

    /** Adds or updates a podcast with its episodes. Returns its id. */
    long store(String url, Feed f, String etag, String modified) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransactionNonExclusive();
        try {
            ContentValues v = new ContentValues();
            v.put("title", f.title); v.put("author", f.author); v.put("image", f.image); v.put("lang", f.lang);
            v.put("etag", etag); v.put("modified", modified);
            long id;
            try (Cursor c = d.rawQuery("SELECT id FROM show WHERE url=?", new String[]{url})) {
                id = c.moveToNext() ? c.getLong(0) : 0;
            }
            boolean first = id == 0;
            if (first) {
                v.put("url", url);
                id = d.insertOrThrow("show", null, v);
            } else {
                d.update("show", v, "id=" + id, null);
            }
            int n = 0;
            for (Feed.Item i : f.items) {
                ContentValues e = new ContentValues();
                e.put("title", i.title); e.put("url", i.url); e.put("image", i.image); e.put("descr", i.desc); if (i.pub > 0) e.put("pub", i.pub); e.put("chapters", i.chapters);
                e.put("transcript", i.transcript); e.put("ttype", i.transcriptType);
                if (d.update("ep", e, "show=? AND guid=?", new String[]{"" + id, i.guid}) == 0) {
                    if (i.pub == 0) e.put("pub", first ? 0 : System.currentTimeMillis()); // no readable date: new since the last check
                    e.put("show", id); e.put("guid", i.guid); e.put("dur", i.durMs);
                    // a new subscription puts its 3 latest episodes in New, not the whole archive
                    e.put("fresh", !first || n < 3 ? 1 : 0);
                    d.insertWithOnConflict("ep", null, e, SQLiteDatabase.CONFLICT_IGNORE);
                }
                n++;
            }
            d.setTransactionSuccessful();
            return id;
        } finally {
            d.endTransaction();
        }
    }

    void remove(long show) {
        for (Ep e : query("e.show=" + show + " AND e.dl>0", "e.id", 10000)) dl(e.id, 0);
        SQLiteDatabase d = getWritableDatabase();
        d.execSQL("DELETE FROM scan WHERE ep IN (SELECT id FROM ep WHERE show=" + show + ")");
        d.execSQL("DELETE FROM ad WHERE ep IN (SELECT id FROM ep WHERE show=" + show + ")");
        d.delete("opening", "show=" + show, null);
        d.execSQL("DELETE FROM upnext WHERE ep IN (SELECT id FROM ep WHERE show=" + show + ")");
        d.execSQL("DELETE FROM bookmark WHERE ep IN (SELECT id FROM ep WHERE show=" + show + ")");
        d.execSQL("DELETE FROM said WHERE docid IN (SELECT docid FROM said WHERE ep IN (SELECT id FROM ep WHERE show=" + show + "))");
        d.execSQL("DELETE FROM heard WHERE ep IN (SELECT id FROM ep WHERE show=" + show + ")");
        d.delete("ep", "show=" + show, null);
        d.delete("show", "id=" + show, null);
    }

    // ---------- episodes

    private List<Ep> query(String where, String order, int limit) {
        List<Ep> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT e.id,e.show,e.title,e.url,e.image,e.descr,e.pub,e.dur,e.pos,e.played,e.dl,s.title,s.image,e.hidden,e.last"
                + " FROM ep e JOIN show s ON s.id=e.show WHERE " + where + " ORDER BY " + order + " LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                Ep e = new Ep();
                e.id = c.getLong(0); e.show = c.getLong(1); e.title = c.getString(2); e.url = c.getString(3); e.image = c.getString(4);
                e.desc = c.getString(5); e.pub = c.getLong(6); e.dur = c.getLong(7); e.pos = c.getLong(8); e.played = c.getInt(9) == 1;
                e.dl = c.getInt(10); e.showTitle = c.getString(11);
                e.art = e.image != null && !e.image.isEmpty() ? e.image : c.getString(12);
                e.hidden = c.getInt(13) == 1; e.last = c.getLong(14);
                l.add(e);
            }
        }
        return l;
    }

    /** "cont", "new" or "show:ID": the lists on the phone and in the car. */
    List<Ep> list(String list, int limit) {
        if (list.equals("next")) return query("e.hidden=0 AND e.id IN (SELECT ep FROM upnext)", "(SELECT added FROM upnext WHERE ep=e.id)", Math.min(limit, 100));
        if (list.equals("done")) return query("e.hidden=0 AND e.played=1", "e.last DESC", Math.min(limit, 100));
        if (list.equals("cont")) return query("e.hidden=0 AND e.pos>0 AND e.played=0", "e.last DESC", Math.min(limit, 50));
        if (list.equals("new"))
            return query("e.hidden=0 AND e.fresh=1 AND e.played=0 AND e.pos=0 AND e.pub>" + (System.currentTimeMillis() - 60L * 86400000), "e.pub DESC", Math.min(limit, 100));
        if (list.startsWith("show:")) return query("e.show=" + Long.parseLong(list.substring(5)), "e.pub DESC, e.id", limit);
        return new ArrayList<>();
    }

    /** Per podcast, how many episodes are in New (the badge on its cover). */
    java.util.Map<Long, Integer> newCounts() {
        java.util.Map<Long, Integer> m = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT show, COUNT(*) FROM ep WHERE hidden=0 AND fresh=1 AND played=0 AND pos=0 AND pub>"
                + (System.currentTimeMillis() - 60L * 86400000) + " GROUP BY show", null)) {
            while (c.moveToNext()) m.put(c.getLong(0), c.getInt(1));
        }
        return m;
    }

    Ep ep(long id) {
        List<Ep> l = query("e.id=" + id, "e.id", 1);
        return l.isEmpty() ? null : l.get(0);
    }

    List<Ep> waiting() { return query("e.dl=1", "e.id", 100); }

    List<Ep> search(String q) {
        String k = Text.words(q);
        if (k.trim().isEmpty()) return new ArrayList<>();
        // a podcast's name, in whole words ("AI" is not The Daily): the same name, else the longest name in what was said, else a part of a name
        Show best = null;
        int score = 0;
        for (Show s : shows()) {
            String t = Text.words(s.title);
            if (t.trim().isEmpty()) continue;
            int n = t.equals(k) ? 3000 : k.contains(t) ? 1000 + t.length() : t.contains(k) ? 1 : 0;
            if (n > score) { score = n; best = s; }
        }
        if (score >= 1000) return list("show:" + best.id, 50);
        java.util.Map<Long, Ep> found = new java.util.LinkedHashMap<>();
        if (best != null) for (Ep e : list("show:" + best.id, 30)) found.put(e.id, e);
        for (Ep e : query("e.title LIKE " + android.database.DatabaseUtils.sqlEscapeString("%" + q.trim() + "%"), "e.pub DESC", 200))
            if (found.size() < 60 && Text.words(e.title).contains(k)) found.put(e.id, e);
        // then episodes where it is in the show notes or was said ("play the one about Nvidia")
        if (found.size() < 10) for (Ep e : findEps(q, 20)) if (found.size() < 30) found.put(e.id, e);
        if (found.size() < 10) for (Hit h : find(q, 0, 60)) {
            if (found.size() >= 30) break;
            if (found.containsKey(h.ep)) continue;
            Ep e = ep(h.ep);
            if (e != null && !e.hidden) found.put(e.id, e);
        }
        return new ArrayList<>(found.values());
    }

    void position(long id, long pos, long dur) {
        ContentValues v = new ContentValues();
        v.put("pos", pos); v.put("last", System.currentTimeMillis()); v.put("played", 0);
        if (dur > 0) v.put("dur", dur);
        getWritableDatabase().update("ep", v, "id=" + id, null);
    }

    void played(long id, boolean yes) {
        if (yes) upNext(id, false);
        ContentValues v = new ContentValues();
        v.put("played", yes ? 1 : 0); v.put("pos", 0); v.put("last", System.currentTimeMillis());
        getWritableDatabase().update("ep", v, "id=" + id, null);
    }

    void dl(long id, int state) {
        ContentValues v = new ContentValues();
        v.put("dl", state);
        getWritableDatabase().update("ep", v, "id=" + id, null);
        if (state == 0) {
            file(id).delete(); part(id).delete(); new File(file(id).getPath() + ".words").delete();
            new File(part(id).getPath() + ".tag").delete();
            getWritableDatabase().delete("scan", "ep=" + id, null);
            getWritableDatabase().delete("ad", "ep=" + id, null);
        }
    }

    /** Removes downloads that are no longer needed. */
    void clean() {
        // played downloads stay three days (the Listened tab)
        for (Ep e : query("e.dl=2 AND e.played=1 AND e.last<" + (System.currentTimeMillis() - 3 * 86400000L), "e.id", 1000)) dl(e.id, 0);
        // swiped away
        for (Ep e : query("e.dl>0 AND e.hidden=1", "e.id", 1000)) dl(e.id, 0);
        // and what was downloaded more than a month ago (an older episode downloaded by hand stays that long too)
        for (Ep e : query("e.dl=2", "e.id", 10000)) {
            long at = file(e.id).lastModified();
            if (at < System.currentTimeMillis() - 30 * 86400000L) dl(e.id, 0); // also when the file is gone (0)
        }
        // comparison copies left behind when Android stopped the app halfway
        File[] left = audio.listFiles((d, n) -> n.endsWith(".other"));
        if (left != null) for (File f : left) if (f.lastModified() < System.currentTimeMillis() - 3600000L) f.delete();
    }
}
