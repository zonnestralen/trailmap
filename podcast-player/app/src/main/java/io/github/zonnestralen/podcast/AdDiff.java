package io.github.zonnestralen.podcast;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Ad detection method 2: compares two downloads of the same episode.
 * Ads inserted at download time can differ per copy, while the show itself is byte-for-byte the same.
 * Works on MP3 frames, so times match what the player counts. Plain Java, so it can also run on a computer.
 */
final class AdDiff {
    /** Frames in a row that must match: about 0.5 s, so short stretches of silence don't count as the same. */
    static final int RUN = 20;
    /** Different parts shorter than this are ignored. */
    static final long MIN_MS = 8000;
    /** Different parts closer together than this are joined. */
    static final long JOIN_MS = 3000;

    static final class Frames {
        long[] hash = new long[4096];
        long[] startMs = new long[4096];
        int[] kbps = new int[4096];
        int n;
        long durMs;

        void add(long h, long ms, int k) {
            if (n == hash.length) {
                hash = java.util.Arrays.copyOf(hash, n * 2);
                startMs = java.util.Arrays.copyOf(startMs, n * 2);
                kbps = java.util.Arrays.copyOf(kbps, n * 2);
            }
            hash[n] = h; startMs[n] = ms; kbps[n] = k; n++;
        }

        /** Distinct bitrates, to see whether the file is constant bitrate. */
        Set<Integer> bitrates() {
            Set<Integer> s = new HashSet<>();
            for (int i = 0; i < n; i++) s.add(kbps[i]);
            return s;
        }
    }

    private static final int[][] KBPS = { // [mpeg1 ? 0 : 1][index], layer 3
            {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0},
            {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0}};
    private static final int[] RATES = {44100, 48000, 32000, 0};

    /** Reads the MP3 frames of a file: a hash of each frame's bytes and the time it starts. */
    static Frames read(File f) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 16)) {
            return read(in);
        }
    }

    static Frames read(InputStream in) throws IOException {
        Frames fr = new Frames();
        byte[] buf = new byte[8192];
        double samples = 0; // in 1/1000 s units via rate
        double ms = 0;
        // skip ID3v2 tags
        int b0 = in.read();
        int[] head = new int[4];
        int got = 0;
        if (b0 < 0) return fr;
        head[got++] = b0;
        while (got < 4) { int x = in.read(); if (x < 0) return fr; head[got++] = x; }
        while (true) {
            if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                byte[] rest = new byte[6];
                if (readFully(in, rest, 0, 6) < 6) return fr;
                int size = ((rest[2] & 0x7f) << 21) | ((rest[3] & 0x7f) << 14) | ((rest[4] & 0x7f) << 7) | (rest[5] & 0x7f);
                if ((rest[1] & 0x10) != 0) size += 10; // footer
                skip(in, size);
                got = 0;
                while (got < 4) { int x = in.read(); if (x < 0) { fr.durMs = Math.round(ms); return fr; } head[got++] = x; }
                continue;
            }
            int len = 0, spf = 0, rate = 0, kb = 0;
            if (head[0] == 0xFF && (head[1] & 0xE0) == 0xE0) {
                int ver = (head[1] >> 3) & 3; // 3 = MPEG1, 2 = MPEG2, 0 = MPEG2.5
                int layer = (head[1] >> 1) & 3; // 1 = layer 3
                int bi = (head[2] >> 4) & 15, si = (head[2] >> 2) & 3, pad = (head[2] >> 1) & 1;
                if (ver != 1 && layer == 1 && bi != 0 && bi != 15 && si != 3) {
                    boolean m1 = ver == 3;
                    kb = KBPS[m1 ? 0 : 1][bi];
                    rate = RATES[si] / (ver == 3 ? 1 : ver == 2 ? 2 : 4);
                    spf = m1 ? 1152 : 576;
                    len = (m1 ? 144000 : 72000) * kb / rate + pad;
                }
            }
            if (len < 24) { // not a frame: move on one byte
                head[0] = head[1]; head[1] = head[2]; head[2] = head[3];
                int x = in.read();
                if (x < 0) break;
                head[3] = x;
                continue;
            }
            if (buf.length < len) buf = new byte[len];
            for (int i = 0; i < 4; i++) buf[i] = (byte) head[i];
            int r = readFully(in, buf, 4, len - 4);
            if (r < len - 4) break;
            long h = 0xcbf29ce484222325L;
            for (int i = 4; i < len; i++) { h ^= buf[i] & 0xff; h *= 0x100000001b3L; } // not the header: same audio at another bitrate flag is still different
            fr.add(h, Math.round(ms), kb);
            ms += spf * 1000.0 / rate;
            got = 0;
            while (got < 4) { int x = in.read(); if (x < 0) { fr.durMs = Math.round(ms); return fr; } head[got++] = x; }
        }
        fr.durMs = Math.round(ms);
        return fr;
    }

    private static int readFully(InputStream in, byte[] b, int off, int len) throws IOException {
        int done = 0;
        while (done < len) {
            int r = in.read(b, off + done, len - done);
            if (r < 0) break;
            done += r;
        }
        return done;
    }

    private static void skip(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) { if (in.read() < 0) return; s = 1; }
            n -= s;
        }
    }

    private static long gram(long[] h, int i) {
        long x = 0;
        for (int k = 0; k < RUN; k++) x = x * 0x9E3779B97F4A7C15L + h[i + k];
        return x;
    }

    /** Parts of a that are not in b, as {startMs, endMs} pairs, in a's time. */
    static List<long[]> onlyIn(Frames a, Frames b) {
        List<long[]> out = new ArrayList<>();
        if (a.n < RUN || b.n < RUN) return out;
        Set<Long> grams = new HashSet<>(b.n * 2);
        for (int i = 0; i + RUN <= b.n; i++) grams.add(gram(b.hash, i));
        boolean[] shared = new boolean[a.n];
        for (int i = 0; i + RUN <= a.n; i++)
            if (grams.contains(gram(a.hash, i))) for (int k = 0; k < RUN; k++) shared[i + k] = true;
        long start = -1;
        for (int i = 0; i <= a.n; i++) {
            boolean s = i == a.n || shared[i];
            if (!s && start < 0) start = a.startMs[i];
            if (s && start >= 0) {
                long end = i == a.n ? a.durMs : a.startMs[i];
                add(out, start, end);
                start = -1;
            }
        }
        List<long[]> keep = new ArrayList<>();
        for (long[] p : out) if (p[1] - p[0] >= MIN_MS) keep.add(p);
        return keep;
    }

    private static void add(List<long[]> out, long s, long e) {
        if (!out.isEmpty() && s - out.get(out.size() - 1)[1] < JOIN_MS) out.get(out.size() - 1)[1] = e;
        else out.add(new long[]{s, e});
    }

    /** How much of a is also in b, 0 to 1: tells whether the comparison means anything. */
    static double overlap(Frames a, List<long[]> only) {
        if (a.durMs <= 0) return 0;
        long d = 0;
        for (long[] p : only) d += p[1] - p[0];
        return 1 - d / (double) a.durMs;
    }

    /** For trying it on a computer: java AdDiff.java a.mp3 b.mp3 */
    public static void main(String[] args) throws IOException {
        Frames a = read(new File(args[0])), b = read(new File(args[1]));
        System.out.println("A frames " + a.n + " dur " + a.durMs / 1000 + " s bitrates " + a.bitrates());
        System.out.println("B frames " + b.n + " dur " + b.durMs / 1000 + " s bitrates " + b.bitrates());
        List<long[]> ab = onlyIn(a, b), ba = onlyIn(b, a);
        System.out.println("shared " + Math.round(overlap(a, ab) * 100) + "%");
        for (long[] p : ab) System.out.println("ONLY_A " + p[0] + " " + p[1] + " (" + (p[1] - p[0]) / 1000 + " s)");
        for (long[] p : ba) System.out.println("ONLY_B " + p[0] + " " + p[1] + " (" + (p[1] - p[0]) / 1000 + " s)");
    }
}
