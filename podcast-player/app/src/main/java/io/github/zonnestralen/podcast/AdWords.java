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

    // ---------- opening ads: everything before the podcast's own opening line

    /** How far into an episode the opening line is looked for. */
    static final long OPENING_WITHIN_MS = 240000;

    /**
     * Finds where the show itself starts in each episode of one podcast, from their transcripts: the earliest stretch of four words
     * that every episode has (one may miss it when there are four or more, as the recognizer garbles words), that isn't inside a
     * sponsor ad and isn't followed by a web address within 40 s (that would be an ad that runs in every episode).
     * Returns the start in ms per episode, or -1 when unknown.
     */
    static long[] openings(List<List<Word>> eps) {
        int e = eps.size();
        long[] out = new long[e];
        java.util.Arrays.fill(out, -1);
        if (e < 2) return out;
        List<java.util.Map<String, Long>> grams = new ArrayList<>();
        java.util.Map<String, Integer> count = new java.util.HashMap<>();
        for (List<Word> w : eps) {
            List<long[]> ads = find(w);
            java.util.Map<String, Long> g = new java.util.HashMap<>();
            for (int i = 0; i + 3 < w.size() && w.get(i).start < OPENING_WITHIN_MS; i++) {
                if (inside(ads, w.get(i).start)) continue;
                String k = w.get(i).w + " " + w.get(i + 1).w + " " + w.get(i + 2).w + " " + w.get(i + 3).w;
                if (!g.containsKey(k)) g.put(k, w.get(i).start);
            }
            grams.add(g);
            for (String k : g.keySet()) count.merge(k, 1, Integer::sum);
        }
        int need = e >= 4 ? e - 1 : e;
        for (int x = 0; x < e; x++) {
            List<Word> w = eps.get(x);
            long best = -1;
            for (java.util.Map.Entry<String, Long> g : grams.get(x).entrySet()) {
                if (count.get(g.getKey()) < need) continue;
                long t = g.getValue();
                if (best >= 0 && t >= best) continue;
                if (!addressSoon(w, t, 40000)) best = t;
            }
            // the shared words can come a little after the line's start: "you're listening to <title> by <writer>, published on…"
            if (best > 0) for (int i = 0; i < w.size(); i++) {
                long t = w.get(i).start;
                if (t >= best) break;
                if (t >= best - 20000 && match(w, i, INTROS) > 0) { best = t; break; }
            }
            out[x] = best;
        }
        return out;
    }

    /** Usual first words of a show; used to find the start of its opening line. */
    static final String[] INTROS = {"you're listening to", "welcome to", "hi everyone", "hey everyone", "hello and welcome"};

    private static boolean inside(List<long[]> ads, long t) {
        for (long[] a : ads) if (t >= a[0] && t < a[1]) return true;
        return false;
    }

    private static boolean addressSoon(List<Word> w, long from, long within) {
        for (int i = 0; i < w.size(); i++) {
            long t = w.get(i).start;
            if (t < from) continue;
            if (t > from + within) break;
            if (match(w, i, CLOSERS) > 0) return true;
        }
        return false;
    }

    /** The opening ad of an episode, if the show starts late enough for there to be one. */
    static long[] openingAd(long opening) {
        return opening >= 8000 && opening <= OPENING_WITHIN_MS ? new long[]{0, Math.max(0, opening - 500)} : null;
    }

    /** Reads Vosk's result JSON objects ("result": [{"word","start","end"}]) without a JSON library. */
    static void addVosk(String json, List<Word> into, long offsetMs) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\\{[^{}]*?\"end\"\\s*:\\s*([0-9.]+)[^{}]*?\"start\"\\s*:\\s*([0-9.]+)[^{}]*?\"word\"\\s*:\\s*\"([^\"]*)\"[^{}]*\\}").matcher(json);
        while (m.find())
            into.add(new Word(m.group(3), offsetMs + Math.round(Double.parseDouble(m.group(2)) * 1000),
                    offsetMs + Math.round(Double.parseDouble(m.group(1)) * 1000)));
    }

    /** For trying it on a computer: java AdWords words.jsonl, or java AdWords --openings a.jsonl b.jsonl ... */
    public static void main(String[] args) throws Exception {
        if (args[0].equals("--openings")) {
            List<List<Word>> eps = new ArrayList<>();
            for (int i = 1; i < args.length; i++) {
                List<Word> w = new ArrayList<>();
                for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get(args[i]))) addVosk(line, w, 0);
                eps.add(w);
            }
            long[] o = openings(eps);
            for (int i = 0; i < o.length; i++) {
                StringBuilder s = new StringBuilder();
                for (Word x : eps.get(i)) if (x.start >= o[i] - 8000 && x.start < o[i] + 8000) s.append(x.start == o[i] ? "|> " : "").append(x.w).append(' ');
                System.out.println("OPENING " + args[i + 1] + " at " + o[i] / 1000 + " s: " + s);
            }
            return;
        }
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
