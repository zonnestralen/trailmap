package io.github.zonnestralen.podcast;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Finds ads in downloaded episodes, by the methods switched on in Settings. Runs inside the background job. */
final class Ads {
    static final int TWO = 2, SPEECH = 3;
    static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip";
    /** Other ways of asking for the file, so the ad server picks again. */
    private static final String[] OTHER_UA = {
            "AppleCoreMedia/1.0.0.21E236 (iPhone; U; CPU OS 17_4 like Mac OS X; en_us)",
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"};

    static boolean two(Context c) { return Repo.prefs(c).getBoolean("ads_two", false); }
    static boolean speech(Context c) { return Repo.prefs(c).getBoolean("ads_speech", false); }

    /** Called when an episode has finished downloading. */
    static void downloaded(Context c, long ep) {
        Db db = Db.get(c);
        if (two(c)) db.scan(ep, TWO, Db.WAIT, "Waiting", 0);
        if (speech(c) || Search.transcribe(c) && !db.indexed(ep, Db.PHONE)) db.scan(ep, SPEECH, Db.WAIT, "Waiting for the phone to charge", 0);
    }

    interface Clock { boolean stop(); }

    /** Works through waiting checks. Returns true when something is left for later. */
    static boolean work(Context c, Clock clock, boolean charging) {
        Db db = Db.get(c);
        boolean left = false;
        if (two(c)) for (Db.Ep e : db.toScan(TWO)) {
            if (clock.stop()) return true;
            if (!compare(c, db, e, clock)) left = true;
            Repo.changed();
        }
        if (speech(c) || Search.transcribe(c)) {
            for (Db.Ep e : db.toScan(SPEECH)) {
                if (!db.english(e.show)) {
                    db.scan(e.id, SPEECH, Db.FAILED, "Only works for English podcasts", 0);
                    Repo.prefs(c).edit().remove("now:" + e.id).apply();
                    Repo.changed();
                    continue;
                }
                boolean now = Repo.prefs(c).getBoolean("now:" + e.id, false);
                if (!charging && !now) { left = true; continue; }
                if (clock.stop()) return true;
                if (!listen(c, db, e, clock)) left = true;
                Repo.changed();
            }
        }
        return left;
    }

    // ---------- method 2: compare copies

    /** False when it has to be tried again later. */
    private static boolean compare(Context c, Db db, Db.Ep e, Clock clock) {
        File mine = db.file(e.id);
        if (!mine.exists()) { db.scan(e.id, TWO, Db.FAILED, "Download is gone", 0); return true; }
        db.scan(e.id, TWO, Db.BUSY, "Comparing with another copy", 0);
        Repo.changed();
        try {
            AdDiff.Frames a = AdDiff.read(mine);
            if (a.n == 0) { db.scan(e.id, TWO, Db.FAILED, "Not an MP3 file", 0); return true; }
            List<long[]> all = new ArrayList<>();
            boolean any = false;
            for (int i = 0; i < OTHER_UA.length; i++) {
                File other = new File(mine.getPath() + ".other");
                try {
                    if (!fetch(e.url, OTHER_UA[i], other, clock)) { db.scan(e.id, TWO, Db.WAIT, "Waiting", 0); return false; }
                    AdDiff.Frames b = AdDiff.read(other);
                    List<long[]> only = AdDiff.onlyIn(a, b);
                    if (AdDiff.overlap(a, only) < 0.6) continue; // a different recording, not just different ads
                    any = true;
                    all.addAll(only);
                } finally {
                    other.delete();
                }
            }
            if (!any) { db.scan(e.id, TWO, Db.FAILED, "The copies differ too much to compare", 0); return true; }
            List<long[]> parts = join(all);
            db.ads(e.id, TWO, parts);
            db.scan(e.id, TWO, Db.DONE, parts.isEmpty() ? "No differences: the copies had the same ads" : describe(parts), 0);
            return true;
        } catch (IOException x) {
            db.scan(e.id, TWO, Db.WAIT, "Waiting: " + x.getMessage(), 0);
            return false;
        }
    }

    private static boolean fetch(String url, String ua, File to, Clock clock) throws IOException {
        HttpURLConnection h = Net.open(url, "User-Agent", ua, "Accept-Encoding", "identity", "Cache-Control", "no-cache");
        if (h.getResponseCode() != 200) { h.disconnect(); throw new IOException("server answered " + h.getResponseCode()); }
        try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            int n, k = 0;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                if (++k % 64 == 0 && clock.stop()) return false;
            }
        } finally {
            h.disconnect();
        }
        return true;
    }

    static List<long[]> join(List<long[]> l) {
        List<long[]> s = new ArrayList<>(l);
        s.sort((x, y) -> Long.compare(x[0], y[0]));
        List<long[]> out = new ArrayList<>();
        for (long[] p : s) {
            if (!out.isEmpty() && p[0] <= out.get(out.size() - 1)[1] + 2000) out.get(out.size() - 1)[1] = Math.max(p[1], out.get(out.size() - 1)[1]);
            else out.add(new long[]{p[0], p[1]});
        }
        return out;
    }

    static String describe(List<long[]> parts) {
        long t = 0;
        for (long[] p : parts) t += p[1] - p[0];
        return (parts.size() == 1 ? "1 ad" : parts.size() + " ads") + ", " + Math.max(1, Math.round(t / 1000.0)) + " s in all";
    }

    // ---------- method 3: speech recognition

    static File modelDir(Context c) { return new File(c.getFilesDir(), "speech-model"); }

    static boolean haveModel(Context c) { return new File(modelDir(c), "ready").exists(); }

    /** Downloads and unpacks the speech model (about 40 MB), once. */
    static void getModel(Context c, Clock clock) throws IOException {
        if (haveModel(c)) return;
        File dir = modelDir(c), zip = new File(c.getFilesDir(), "speech-model.zip");
        HttpURLConnection h = Net.open(MODEL_URL);
        if (h.getResponseCode() != 200) { h.disconnect(); throw new IOException("model server answered " + h.getResponseCode()); }
        try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(zip)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally {
            h.disconnect();
        }
        deleteAll(dir);
        dir.mkdirs();
        try (ZipInputStream z = new ZipInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(zip)))) {
            ZipEntry en;
            byte[] b = new byte[65536];
            String base = dir.getCanonicalPath() + File.separator;
            while ((en = z.getNextEntry()) != null) {
                String name = en.getName();
                int slash = name.indexOf('/');
                name = slash >= 0 ? name.substring(slash + 1) : name; // drop the top folder
                if (name.isEmpty()) continue;
                File f = new File(dir, name);
                if (!f.getCanonicalPath().startsWith(base)) throw new IOException("bad model file");
                if (en.isDirectory()) { f.mkdirs(); continue; }
                f.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(f)) {
                    int n;
                    while ((n = z.read(b)) > 0) out.write(b, 0, n);
                }
            }
        }
        zip.delete();
        Files.write(new File(dir, "ready").toPath(), new byte[0]);
    }

    static void deleteAll(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) deleteAll(x);
        f.delete();
    }

    private static Model model;

    /** Frees the speech model's memory when the job is done. */
    static synchronized void release() {
        if (model != null) { model.close(); model = null; }
    }

    private static synchronized Model model(Context c) throws IOException {
        if (model == null) model = new Model(modelDir(c).getPath());
        return model;
    }

    /** Transcribes in steps of a few minutes of work; returns true when the episode is done. */
    private static boolean listen(Context c, Db db, Db.Ep e, Clock clock) {
        File audio = db.file(e.id), words = new File(audio.getPath() + ".words");
        Db.Scan s = db.scan(e.id, SPEECH);
        try {
            if (!haveModel(c)) {
                db.scan(e.id, SPEECH, Db.BUSY, "Getting the speech model (40 MB)", s.done);
                Repo.changed();
                try {
                    getModel(c, clock);
                } catch (IOException x) { // no connection: later again
                    db.scan(e.id, SPEECH, Db.WAIT, "Waiting for the speech model", s.done);
                    return false;
                }
            }
            long from = s.done;
            if (from == 0) words.delete();
            else keepBefore(words, from); // stopped without warning last time: that part is done again
            db.scan(e.id, SPEECH, Db.BUSY, "Listening… " + pct(from, e.dur), from);
            Repo.changed();
            long reached;
            try (Recognizer r = new Recognizer(model(c), 16000f);
                 java.io.Writer w = new java.io.OutputStreamWriter(new FileOutputStream(words, true), StandardCharsets.UTF_8)) {
                r.setWords(true);
                reached = decode(audio, from, clock, new Sink() {
                    long base = from;
                    long last;

                    @Override public void pcm(byte[] b, int n, long atMs) {
                        if (r.acceptWaveForm(b, n)) write(w, r.getResult(), base);
                        if (atMs - last > 30000) {
                            last = atMs;
                            db.scan(e.id, SPEECH, Db.BUSY, "Listening… " + pct(atMs, e.dur), s.done);
                            Repo.changed();
                        }
                    }

                    @Override public void end() { write(w, r.getFinalResult(), base); }
                });
            }
            if (reached >= 0) { // stopped early: go on from here next time
                db.scan(e.id, SPEECH, Db.BUSY, "Listening… " + pct(reached, e.dur), reached);
                return false;
            }
            List<AdWords.Word> all = new ArrayList<>();
            for (String line : Files.readAllLines(words.toPath(), StandardCharsets.UTF_8)) {
                String[] p = line.split(" ", 3);
                if (p.length == 3) all.add(new AdWords.Word(p[2], Long.parseLong(p[0]), Long.parseLong(p[1])));
            }
            List<long[]> parts = AdWords.find(all);
            db.ads(e.id, SPEECH, parts);
            StringBuilder head = new StringBuilder();
            for (AdWords.Word x : all) if (x.start < AdWords.OPENING_WITHIN_MS) head.append(x.start).append(' ').append(x.end).append(' ').append(x.w).append('\n');
            db.opening(e.id, e.show, head.toString());
            Search.heard(db, e.id); // what was said, for search; stays after the download goes
            openings(db, e.show);
            db.scan(e.id, SPEECH, Db.DONE, parts.isEmpty() ? "No sponsor phrases heard" : describe(parts), 0);
            Repo.prefs(c).edit().remove("now:" + e.id).apply();
            return true;
        } catch (Throwable x) {
            Repo.prefs(c).edit().remove("now:" + e.id).apply();
            db.scan(e.id, SPEECH, Db.FAILED, "Failed: " + x.getMessage(), 0);
            return true;
        }
    }

    /** Drops the words from a time on, so a part that is transcribed again isn't in there twice. */
    private static void keepBefore(File words, long from) throws IOException {
        if (!words.exists()) return;
        List<String> keep = new ArrayList<>();
        for (String line : Files.readAllLines(words.toPath(), StandardCharsets.UTF_8)) {
            int sp = line.indexOf(' ');
            try {
                if (sp > 0 && Long.parseLong(line.substring(0, sp)) < from) keep.add(line);
            } catch (NumberFormatException ignored) {
                // half a line
            }
        }
        Files.write(words.toPath(), keep, StandardCharsets.UTF_8);
    }

    static final int OPENING = 4;

    /** Learns where the show itself starts from the podcast's latest transcripts, and marks what comes before as an opening ad. */
    static void openings(Db db, long show) {
        List<Object[]> l = db.openings(show, 6);
        List<List<AdWords.Word>> eps = new ArrayList<>();
        for (Object[] o : l) {
            List<AdWords.Word> w = new ArrayList<>();
            for (String line : ((String) o[1]).split("\n")) {
                String[] p = line.split(" ", 3);
                if (p.length == 3) w.add(new AdWords.Word(p[2], Long.parseLong(p[0]), Long.parseLong(p[1])));
            }
            eps.add(w);
        }
        long[] at = AdWords.openings(eps);
        for (int i = 0; i < l.size(); i++) {
            long[] ad = AdWords.openingAd(at[i]);
            List<long[]> parts = new ArrayList<>();
            if (ad != null) parts.add(ad);
            db.ads((Long) l.get(i)[0], OPENING, parts);
        }
    }

    private static String pct(long ms, long dur) {
        return dur > 0 ? Math.min(99, ms * 100 / dur) + "%" : Text.clock(ms);
    }

    /** One line per word: start end word, in ms of the episode. */
    private static void write(java.io.Writer w, String json, long base) {
        List<AdWords.Word> l = new ArrayList<>();
        AdWords.addVosk(json, l, base);
        try {
            for (AdWords.Word x : l) w.write(x.start + " " + x.end + " " + x.w + "\n");
            w.flush();
        } catch (IOException ignored) { }
    }

    interface Sink {
        void pcm(byte[] b, int n, long atMs);
        void end();
    }

    /**
     * Decodes an audio file to 16 kHz mono 16-bit PCM, starting at fromMs (counted in decoded samples, like the player does).
     * Returns -1 when it reached the end, or the time it stopped at.
     */
    static long decode(File f, long fromMs, Clock clock, Sink sink) throws IOException {
        MediaExtractor x = new MediaExtractor();
        x.setDataSource(f.getPath());
        int track = -1;
        for (int i = 0; i < x.getTrackCount(); i++)
            if (x.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("audio/")) { track = i; break; }
        if (track < 0) { x.release(); throw new IOException("no audio"); }
        x.selectTrack(track);
        MediaFormat fmt = x.getTrackFormat(track);
        MediaCodec codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        codec.configure(fmt, null, null, 0);
        codec.start();
        int rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long frames = 0; // decoded sample frames at the source rate
        double pos = 0; // resampler position in source frames
        byte[] out = new byte[64000];
        int outN = 0;
        boolean inDone = false;
        try {
            while (true) {
                if (!inDone) {
                    int i = codec.dequeueInputBuffer(10000);
                    if (i >= 0) {
                        ByteBuffer b = codec.getInputBuffer(i);
                        int n = x.readSampleData(b, 0);
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else { codec.queueInputBuffer(i, 0, n, x.getSampleTime(), 0); x.advance(); }
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 10000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat nf = codec.getOutputFormat();
                    rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    continue;
                }
                if (o < 0) continue;
                ByteBuffer b = codec.getOutputBuffer(o);
                b.position(info.offset);
                b.limit(info.offset + info.size);
                java.nio.ShortBuffer sb = b.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                int n = sb.remaining() / ch;
                short[] s = new short[n * ch];
                sb.get(s);
                codec.releaseOutputBuffer(o, false);
                long startMs = frames * 1000 / rate;
                frames += n;
                if (frames * 1000 / rate > fromMs) {
                    double step = rate / 16000.0;
                    // resample this block to 16 kHz mono, by picking the nearest frame
                    if (pos < frames - n) pos = Math.max(frames - n, fromMs * (double) rate / 1000);
                    while (pos < frames) {
                        int k = (int) (pos - (frames - n));
                        int sum = 0;
                        for (int c = 0; c < ch; c++) sum += s[k * ch + c];
                        short v = (short) (sum / ch);
                        out[outN++] = (byte) v;
                        out[outN++] = (byte) (v >> 8);
                        if (outN == out.length) { sink.pcm(out, outN, startMs); outN = 0; }
                        pos += step;
                    }
                    if (clock.stop()) { if (outN > 0) sink.pcm(out, outN, startMs); sink.end(); return frames * 1000 / rate; }
                }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            if (outN > 0) sink.pcm(out, outN, frames * 1000 / rate);
            sink.end();
            return -1;
        } finally {
            codec.stop();
            codec.release();
            x.release();
        }
    }
}
