package io.github.zonnestralen.podcast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns transcripts into short searchable pieces with the time they start: a podcast's own transcript
 * (Podcasting 2.0 &lt;podcast:transcript&gt;: WebVTT, SRT, JSON or HTML/plain text) or the words the phone heard.
 * Plain Java, so it is unit tested without a phone.
 */
final class Transcript {
    /** One piece: about 20 seconds of speech. at is -1 when the transcript has no times. */
    static final class Seg {
        final long at;
        final String text;

        Seg(long at, String text) { this.at = at; this.text = text; }

        @Override public String toString() { return at + " " + text; }
    }

    static final long PIECE_MS = 20000;
    static final int PIECE_CHARS = 320;

    private static final Pattern CUE = Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})\\s*-->");
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern SPEAKER = Pattern.compile("<v(?:\\.[^ >]*)?\\s+([^>]+)>");

    /** By the transcript's type (from the feed) or, when that is vague, by what the text looks like. */
    static List<Seg> parse(String body, String type) {
        if (body == null) return new ArrayList<>();
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT);
        String head = body.length() > 600 ? body.substring(0, 600) : body;
        if (t.contains("json") || head.trim().startsWith("{")) {
            List<Seg> l = json(body);
            if (!l.isEmpty()) return l;
        }
        if (t.contains("vtt") || t.contains("srt") || t.contains("subrip") || CUE.matcher(head).find()) {
            List<Seg> l = cues(body);
            if (!l.isEmpty()) return l;
        }
        return text(body);
    }

    /** WebVTT and SRT: cues with a start time, joined into pieces. */
    static List<Seg> cues(String body) {
        Joiner j = new Joiner();
        String[] lines = body.replace("\r", "").split("\n");
        long at = -1;
        StringBuilder cue = new StringBuilder();
        for (String line : lines) {
            Matcher m = CUE.matcher(line);
            if (m.find()) {
                if (at >= 0 && cue.length() > 0) j.add(at, cue.toString());
                cue.setLength(0);
                at = ms(m.group(1), m.group(2), m.group(3), m.group(4));
                continue;
            }
            String s = line.trim();
            if (s.isEmpty() || at < 0) continue;
            if (s.matches("\\d+") || s.startsWith("NOTE") || s.equals("WEBVTT")) continue; // SRT cue numbers, comments
            Matcher sp = SPEAKER.matcher(s);
            if (sp.find()) s = sp.replaceAll("$1: ");
            s = clean(TAG.matcher(s).replaceAll(""));
            if (!s.isEmpty()) cue.append(cue.length() > 0 ? " " : "").append(s);
        }
        if (at >= 0 && cue.length() > 0) j.add(at, cue.toString());
        return j.done();
    }

    /** Podcasting 2.0 JSON: {"segments":[{"startTime":1.2,"body":"…"}]}. */
    static List<Seg> json(String body) {
        Joiner j = new Joiner();
        try {
            org.json.JSONObject o = new org.json.JSONObject(body);
            org.json.JSONArray a = o.optJSONArray("segments");
            for (int i = 0; a != null && i < a.length(); i++) {
                org.json.JSONObject s = a.optJSONObject(i);
                if (s == null) continue;
                String b = clean(s.optString("body"));
                if (!b.isEmpty()) j.add(Math.round(s.optDouble("startTime", 0) * 1000), b);
            }
        } catch (Exception | LinkageError ignored) {
            // not JSON after all (or no org.json in a unit test)
        }
        return j.done();
    }

    /** HTML or plain text, without times: pieces of a few sentences. */
    static List<Seg> text(String body) {
        String s = body.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
                .replaceAll("(?i)<(br|/p|/div|/li|/h\\d)[^>]*>", "\n");
        s = TAG.matcher(s).replaceAll(" ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
        List<Seg> l = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (String part : s.split("(?<=[.!?])\\s+|\n+")) {
            String p = clean(part);
            if (p.isEmpty()) continue;
            if (b.length() > 0 && b.length() + p.length() > PIECE_CHARS) { l.add(new Seg(-1, b.toString())); b.setLength(0); }
            b.append(b.length() > 0 ? " " : "").append(p);
        }
        if (b.length() > 0) l.add(new Seg(-1, b.toString()));
        return l;
    }

    /** The phone's own transcript: "start end word" lines, in ms. */
    static List<Seg> words(List<String> lines) {
        Joiner j = new Joiner();
        for (String line : lines) {
            String[] p = line.split(" ", 3);
            if (p.length < 3) continue;
            try {
                j.add(Long.parseLong(p[0]), p[2].trim());
            } catch (NumberFormatException ignored) {
                // half a line
            }
        }
        return j.done();
    }

    /** Chapter titles, each its own piece. */
    static List<Seg> chapters(String json) {
        List<Seg> l = new ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONObject(json).getJSONArray("chapters");
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                if (o == null || !o.optBoolean("toc", true)) continue;
                String t = clean(o.optString("title"));
                if (!t.isEmpty()) l.add(new Seg(Math.round(o.optDouble("startTime", 0) * 1000), t));
            }
        } catch (Exception | LinkageError ignored) {
            // no chapters
        }
        return l;
    }

    /** Joins short bits of speech into pieces of about 20 seconds, cut at the start of a bit. */
    private static final class Joiner {
        final List<Seg> out = new ArrayList<>();
        long start = -1;
        final StringBuilder b = new StringBuilder();

        void add(long at, String s) {
            if (start >= 0 && (at - start >= PIECE_MS || b.length() >= PIECE_CHARS)) flush();
            if (start < 0) start = at;
            b.append(b.length() > 0 ? " " : "").append(s);
        }

        private void flush() {
            if (b.length() > 0) out.add(new Seg(start, b.toString()));
            b.setLength(0);
            start = -1;
        }

        List<Seg> done() { flush(); return out; }
    }

    private static long ms(String h, String m, String s, String frac) {
        String f = (frac + "00").substring(0, 3);
        return ((h == null ? 0 : Long.parseLong(h)) * 3600 + Long.parseLong(m) * 60 + Long.parseLong(s)) * 1000 + Long.parseLong(f);
    }

    private static String clean(String s) { return s == null ? "" : s.replaceAll("\\s+", " ").trim(); }

    /** The words of a search, for SQLite full-text search: each as a word start, all of them needed. */
    static String match(String q) {
        StringBuilder b = new StringBuilder();
        for (String w : q.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.isEmpty()) continue;
            b.append(b.length() > 0 ? " " : "").append(w).append('*');
        }
        return b.toString();
    }
}
