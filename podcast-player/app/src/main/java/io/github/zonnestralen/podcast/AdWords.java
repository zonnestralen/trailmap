package io.github.zonnestralen.podcast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ad detection method 3, the text part: finds ads in a transcript with word times.
 * An ad starts at a sponsor phrase ("support for the show comes from") and runs on while the words keep sounding like an ad.
 * Plain Java, so it can be tried on a computer.
 */
final class AdWords {
    static final class Word {
        final String w;
        final long start, end;

        Word(String w, long start, long end) { this.w = w.toLowerCase(Locale.ROOT); this.start = start; this.end = end; }
    }

    /** Phrases that open an ad read. */
    static final String[] STARTS = {
            "support for this show comes from", "support for the show comes from", "support for pivot comes from",
            "support for this podcast comes from", "support for this episode comes from", "support comes from",
            "this episode is brought to you by", "this show is brought to you by", "this podcast is brought to you by",
            "brought to you by", "sponsored by", "this episode is sponsored", "this show is sponsored",
            "a word from our sponsor", "message from our sponsor", "after the break", "we'll be right back", "stay with us"};
    /** Words typical of ads; their density keeps an ad going. */
    static final String[] AD = {
            "code", "promo", "dot com", "slash", "offer", "free trial", "percent off", "terms apply", "visit", "sign up",
            "subscription", "subscribe", "discount", "limited time", "download", "app", "customers", "business", "today",
            "save", "deal", "shipping", "plans", "start your", "learn more", "head to", "go to", "try it", "for free"};
    /** Phrases that end an ad: the show is back. */
    static final String[] ENDS = {"we're back", "welcome back", "back to the show", "back with", "and we're back", "let's get back"};

    static final long MAX_MS = 150000, MIN_MS = 15000, WINDOW_MS = 20000;

    /** Ad parts as {startMs, endMs} pairs. */
    static List<long[]> find(List<Word> words) {
        List<long[]> out = new ArrayList<>();
        int n = words.size();
        for (int i = 0; i < n; i++) {
            int len = startsAt(words, i);
            if (len == 0) continue;
            long start = words.get(i).start;
            // "after the break" and "stay with us" come before the ad: start at the end of the phrase
            if (phraseIs(words, i, "after the break") || phraseIs(words, i, "stay with us") || phraseIs(words, i, "we'll be right back"))
                start = words.get(i + len - 1).end;
            long end = start + MIN_MS;
            int j = i + len;
            while (j < n && words.get(j).start < start + MAX_MS) {
                if (endsAt(words, j)) { end = words.get(j).start; break; }
                // keep going while the next window still sounds like an ad
                long w0 = words.get(j).start;
                int hits = 0, k = j;
                while (k < n && words.get(k).start < w0 + WINDOW_MS) { hits += adAt(words, k); k++; }
                if (hits == 0 && w0 > start + MIN_MS) { end = w0; break; }
                end = Math.max(end, words.get(Math.min(k, n) - 1).end);
                j = k;
            }
            end = Math.min(end, start + MAX_MS);
            if (!out.isEmpty() && start <= out.get(out.size() - 1)[1] + 3000) out.get(out.size() - 1)[1] = Math.max(end, out.get(out.size() - 1)[1]);
            else out.add(new long[]{start, end});
            while (i + 1 < n && words.get(i + 1).start < end) i++;
        }
        return out;
    }

    private static boolean phraseIs(List<Word> w, int i, String p) {
        String[] parts = p.split(" ");
        if (i + parts.length > w.size()) return false;
        for (int k = 0; k < parts.length; k++) if (!w.get(i + k).w.equals(parts[k])) return false;
        return true;
    }

    private static int match(List<Word> w, int i, String[] phrases) {
        for (String p : phrases) if (phraseIs(w, i, p)) return p.split(" ").length;
        return 0;
    }

    static int startsAt(List<Word> w, int i) { return match(w, i, STARTS); }
    static boolean endsAt(List<Word> w, int i) { return match(w, i, ENDS) > 0; }
    static int adAt(List<Word> w, int i) { return match(w, i, AD) > 0 ? 1 : 0; }

    /** Reads Vosk's result JSON objects ("result": [{"word","start","end"}]) without a JSON library. */
    static void addVosk(String json, List<Word> into, long offsetMs) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\\{[^{}]*?\"end\"\\s*:\\s*([0-9.]+)[^{}]*?\"start\"\\s*:\\s*([0-9.]+)[^{}]*?\"word\"\\s*:\\s*\"([^\"]*)\"[^{}]*\\}").matcher(json);
        while (m.find())
            into.add(new Word(m.group(3), offsetMs + Math.round(Double.parseDouble(m.group(2)) * 1000),
                    offsetMs + Math.round(Double.parseDouble(m.group(1)) * 1000)));
    }

    /** For trying it on a computer: java AdWords.java words.jsonl (one Vosk result per line) */
    public static void main(String[] args) throws Exception {
        List<Word> w = new ArrayList<>();
        for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get(args[0]))) addVosk(line, w, 0);
        System.out.println("words " + w.size());
        for (long[] p : find(w)) {
            StringBuilder s = new StringBuilder();
            for (Word x : w) if (x.start >= p[0] - 3000 && x.start < p[0] + 12000) s.append(x.w).append(' ');
            s.append(" ... ");
            for (Word x : w) if (x.start >= p[1] - 6000 && x.start < p[1] + 6000) s.append(x.w).append(' ');
            System.out.println("AD " + p[0] / 1000 + "-" + p[1] / 1000 + " s (" + (p[1] - p[0]) / 1000 + " s): " + s);
        }
    }
}
