package io.github.zonnestralen.podcast;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Episode summaries from Claude, with the listener's own API key (Settings).
 * Uses the transcript when the phone listened to the episode for sponsors (ads left out), otherwise the show notes.
 * Plain HTTP on purpose: the app has no other libraries for this, and one request is all it needs.
 */
final class Claude {
    private static final String URL = "https://api.anthropic.com/v1/messages";
    private static final String MODEL = "claude-opus-5-5";
    private static final int MAX_WORDS = 30000; // about three hours of talk

    static String key(Context c) {
        android.content.SharedPreferences app = Repo.prefs(c);
        String old = app.getString("claude_key", null);
        if (old != null) { // it used to be with the other settings, which Android backs up
            key(c, old.trim());
            app.edit().remove("claude_key").apply();
        }
        String k = secret(c).getString("claude_key", "");
        return k == null ? "" : k.trim();
    }

    /** Kept in a file of its own that is left out of Android's backup (see res/xml). */
    private static android.content.SharedPreferences secret(Context c) { return c.getSharedPreferences("secret", Context.MODE_PRIVATE); }

    static void key(Context c, String k) { secret(c).edit().putString("claude_key", k).apply(); }

    private static File file(Context c, long ep) {
        File d = new File(c.getFilesDir(), "summary");
        d.mkdirs();
        return new File(d, ep + ".txt");
    }

    /** The summary made earlier, or null. */
    static String saved(Context c, long ep) {
        File f = file(c, ep);
        try {
            return f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        }
    }

    static void forget(Context c, long ep) { file(c, ep).delete(); }

    /** True when a transcript exists, so the summary covers what was said and not just the show notes. */
    static boolean heard(Db db, long ep) { return db.scan(ep, Ads.SPEECH).state == Db.DONE && new File(db.file(ep).getPath() + ".words").exists(); }

    /** Asks Claude for a summary and keeps it. Runs off the main thread; throws with a message fit to show. */
    static String summarize(Context c, Db db, Db.Ep e) throws IOException {
        String key = key(c);
        if (key.isEmpty()) throw new IOException("Add your Claude API key in Settings first");
        String said = transcript(db, e.id);
        String source = said != null ? "transcript (ads taken out)" : "show notes";
        String body = said != null ? said : e.desc == null ? "" : e.desc;
        if (body.trim().length() < 80) throw new IOException("There is too little to go on: no transcript and hardly any show notes");
        String prompt = "Here is the " + source + " of the podcast episode \"" + e.title + "\" from \"" + e.showTitle + "\".\n\n<text>\n" + body + "\n</text>\n\n"
                + "Write a short summary for someone deciding whether to listen, or who wants to remember what was said. "
                + "Plain text for a phone screen: one opening sentence, then 3 to 6 lines that each start with \"• \" and name a topic and the main point made. "
                + "No headings, no markdown, no bold. Write in the language of the episode."
                + (said != null ? " The transcript was made automatically, so names may be misspelled: correct them where the context makes it clear." : "");
        String s = ask(key, prompt, null);
        if (s == null) throw new IOException("Claude declined to summarize this episode");
        s += "\n\nFrom the " + source + ".";
        Files.write(file(c, e.id).toPath(), s.getBytes(StandardCharsets.UTF_8));
        return s;
    }

    /** One question to Claude. Returns the answer's text, or null when Claude declined. format: a JSON schema for the answer, or null. */
    static String ask(String key, String prompt, JSONObject format) throws IOException {
        try {
            JSONObject out = new JSONObject().put("effort", "low");
            if (format != null) out.put("format", new JSONObject().put("type", "json_schema").put("schema", format));
            JSONObject req = new JSONObject()
                    .put("model", MODEL)
                    .put("max_tokens", 8000)
                    .put("output_config", out)
                    .put("fallbacks", "default") // another model answers if this one's safety checks decline
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", prompt)));
            JSONObject res = post(key, req);
            if ("refusal".equals(res.optString("stop_reason"))) return null;
            StringBuilder t = new StringBuilder();
            JSONArray content = res.optJSONArray("content");
            for (int i = 0; content != null && i < content.length(); i++) {
                JSONObject b = content.getJSONObject(i);
                if ("text".equals(b.optString("type"))) t.append(b.optString("text"));
            }
            String s = t.toString().trim();
            if (s.isEmpty()) throw new IOException("Claude gave no answer, try again");
            return s;
        } catch (org.json.JSONException x) {
            throw new IOException("Unexpected answer from Claude");
        }
    }

    private static JSONObject post(String key, JSONObject req) throws IOException, org.json.JSONException {
        HttpURLConnection h = (HttpURLConnection) new java.net.URL(URL).openConnection();
        try {
            h.setConnectTimeout(15000);
            h.setReadTimeout(180000);
            h.setDoOutput(true);
            h.setRequestMethod("POST");
            h.setRequestProperty("x-api-key", key);
            h.setRequestProperty("anthropic-version", "2026-10-21");
            h.setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01");
            h.setRequestProperty("content-type", "application/json");
            h.setRequestProperty("User-Agent", Net.UA);
            try (OutputStream o = h.getOutputStream()) {
                o.write(req.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = h.getResponseCode();
            String error = null;
            if (code == 401 || code == 403) throw new IOException("Claude did not accept the API key");
            if (code == 429) throw new IOException("Claude is busy or the key's limit is reached, try again later");
            if (code == 402 || code == 400 && (error = errorText(h)).contains("credit")) throw new IOException("The API account has no credit left");
            if (code != 200) throw new IOException("Claude answered " + code + errorDetail(error != null ? error : errorText(h)));
            return new JSONObject(new String(Net.bytes(h, 4 << 20), StandardCharsets.UTF_8));
        } finally {
            h.disconnect();
        }
    }

    private static String errorText(HttpURLConnection h) {
        try (java.io.InputStream in = h.getErrorStream()) {
            if (in == null) return "";
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0 && o.size() < 65536) o.write(b, 0, n);
            return o.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    private static String errorDetail(String text) {
        try {
            String m = new JSONObject(text).getJSONObject("error").optString("message");
            return m.isEmpty() ? "" : ": " + m;
        } catch (Exception e) {
            return "";
        }
    }

    /** The episode's words without the ads, or null when the phone has not transcribed it. */
    private static String transcript(Db db, long ep) throws IOException {
        File f = new File(db.file(ep).getPath() + ".words");
        if (!heard(db, ep)) return null; // also when it is only half done
        List<long[]> ads = db.ads(ep, true, true);
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
            String[] p = line.split(" ", 3);
            if (p.length < 3) continue;
            long at;
            try {
                at = Long.parseLong(p[0]);
            } catch (NumberFormatException x) {
                continue;
            }
            boolean ad = false;
            for (long[] a : ads) if (at >= a[0] && at < a[1]) { ad = true; break; }
            if (ad) continue;
            s.append(p[2]).append(' ');
            if (++n >= MAX_WORDS) break;
        }
        return n < 200 ? null : s.toString();
    }
}
