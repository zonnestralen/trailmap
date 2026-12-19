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

    /** Phrases that open an ad read. "support for ... comes from" is also matched loosely, as the recognizer garbles the middle. */
    static final String[] STARTS = {
            "this episode is brought to you by", "this show is brought to you by", "this podcast is brought to you by",
            "brought to you by", "this episode is sponsored by", "this show is sponsored by", "a word from our sponsor"};
    /** Words typical of ads; near the end of a guessed ad they make it longer. */
    static final String[] AD = {
            "code", "promo", "dot com", "slash", "offer", "free trial", "percent off", "terms apply", "visit", "sign up",
            "discount", "limited time", "free shipping", "learn more", "head to", "go to", "for free", "today"};
    /** Phrases that end an ad: the show is back. */
    static final String[] ENDS = {"we're back", "welcome back", "back to the show", "and we're back", "let's get back"};

    /** Measured on Pivot: ads are 20 to 60 s, often several in a row. */
    static final long AD_MS = 30000, LONGEST_AD_MS = 90000, LONGEST_BREAK_MS = 240000, STEP_MS = 15000;

    /** Ad parts as {startMs, endMs} pairs. */
    static List<long[]> find(List<Word> words) {
        List<long[]> out = new ArrayList<>();
        int n = words.size();
        for (int i = 0; i < n; i++) {
            if (startsAt(words, i) == 0) continue;
            long start = words.get(i).start, adStart = start, end = start + AD_MS;
            int j = i + 1;
            for (; j < n && words.get(j).start < end && words.get(j).start < start + LONGEST_BREAK_MS; j++) {
                Word w = words.get(j);
                if (w.start > adStart + 5000 && startsAt(words, j) > 0) { adStart = w.start; end = Math.max(end, adStart + AD_MS); continue; }
                if (w.start > adStart + 5000 && endsAt(words, j)) { end = w.start; break; }
                // an ad still going: offers and web addresses just before the guessed end
                if (w.start > end - STEP_MS / 2 && adAt(words, j) > 0 && end - adStart < LONGEST_AD_MS) end = Math.min(end + STEP_MS, adStart + LONGEST_AD_MS);
            }
            end = Math.min(end, start + LONGEST_BREAK_MS);
            if (!out.isEmpty() && start <= out.get(out.size() - 1)[1] + 3000) out.get(out.size() - 1)[1] = Math.max(end, out.get(out.size() - 1)[1]);
            else out.add(new long[]{start, end});
            i = Math.max(i, j - 1);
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
        // "support for the show comes from", "support for pivot comes from", "support for they shall comes from"...
        if (w.get(i).w.equals("support") && i + 1 < w.size() && w.get(i + 1).w.equals("for"))
            for (int k = i + 2; k < Math.min(w.size() - 1, i + 7); k++)
                if (w.get(k).w.equals("comes") && w.get(k + 1).w.equals("from")) return k + 2 - i;
        return match(w, i, STARTS);
    }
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
