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

    /** Phrases that open an ad read. "support for the show comes from" is matched loosely, see startsAt. */
    static final String[] STARTS = {
            "this episode is brought to you by", "this show is brought to you by", "this podcast is brought to you by",
            "brought to you by", "this episode is sponsored by", "this show is sponsored by", "a word from our sponsor"};
    /** Words that close an ad read: the web address, the offer's small print. */
    static final String[] CLOSERS = {"dot com", "dotcom", "slash", "terms apply", "support the show", "where you heard about"};
    /** Phrases that end an ad: the show is back. */
    static final String[] ENDS = {"we're back", "welcome back", "back to the show", "let's get back"};

    /** Measured on Pivot: ads are 30 or 60 s, often several in a row, and end with a web address. */
    static final long AD_MS = 30000, LONGEST_AD_MS = 90000, SHORTEST_AD_MS = 15000;

    /** Ad parts as {startMs, endMs} pairs. */
    static List<long[]> find(List<Word> words) {
        List<long[]> out = new ArrayList<>();
        int n = words.size();
        int i = 0;
        while (i < n) {
            int len = startsAt(words, i);
            if (len == 0) { i++; continue; }
            long start = words.get(i).start;
            long adStart = start, closed = 0, end;
            int j = i + len;
            while (true) {
                // look through this ad: a next ad within reach joins the break; otherwise it ends after its web address
                int next = -1;
                for (; j < n && words.get(j).start < adStart + LONGEST_AD_MS; j++) {
                    if (startsAt(words, j) > 0) { next = j; break; }
                    if (endsAt(words, j)) break;
                    int c = match(words, j, CLOSERS);
                    if (c > 0) closed = words.get(Math.min(n - 1, j + c)).end; // and the word after it ("slash pivot")
                }
                if (next >= 0) { adStart = words.get(next).start; closed = 0; j = next + startsAt(words, next); continue; }
                end = closed > adStart ? closed + 500 : adStart + AD_MS;
                if (j < n && endsAt(words, j)) end = Math.min(end, words.get(j).start);
                end = Math.max(end, adStart + SHORTEST_AD_MS);
                break;
            }
            out.add(new long[]{start, end});
            while (i < n && words.get(i).start < end) i++;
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

    static int startsAt(List<Word> w, int i) {
        // "support for the show comes from", heard as "support for they shall comes from", "similarly show comes from"...
        if (w.get(i).w.equals("support") && i + 1 < w.size() && w.get(i + 1).w.equals("for"))
            for (int k = i + 2; k < Math.min(w.size() - 1, i + 7); k++)
                if (w.get(k).w.equals("comes") && w.get(k + 1).w.equals("from")) return k + 2 - i;
        if (i + 3 < w.size() && SHOW.contains(w.get(i + 1).w) && w.get(i + 2).w.equals("comes") && w.get(i + 3).w.equals("from")
                && (i == 0 || !w.get(i - 1).w.equals("support"))) return 4;
        return match(w, i, STARTS);
    }

    private static final java.util.Set<String> SHOW = new java.util.HashSet<>(java.util.Arrays.asList("show", "shell", "shall", "sure", "shower"));

    static boolean endsAt(List<Word> w, int i) { return match(w, i, ENDS) > 0; }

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
