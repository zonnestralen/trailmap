package io.github.zonnestralen.podcast;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Suggested podcasts for the Podcasts tab:
 * Apple's top charts in the categories of the podcasts you follow, and, with a Claude API key,
 * Claude's picks from what you follow and finish, each with a one-line reason and checked in Apple's directory.
 * Podcasts you follow or swiped away never show.
 */
final class Suggest {
    static final class Item {
        String title, author, image, url, reason;
        String about = ""; // the podcast's own description, from its feed
        boolean claude;
    }

    private static final long DAY = 86400000L;
    private static volatile boolean busy;
    private static volatile long tried; // not more than one round per ten minutes, also when offline

    private static File file(Context c) { return new File(c.getFilesDir(), "suggested2.json"); }

    /** The suggestions made earlier, without the podcasts followed or swiped away since. Starts a new round once a day. Not for the main thread. */
    static List<Item> get(Context c) {
        List<Item> l = new ArrayList<>();
        File f = file(c);
        try {
            if (f.exists()) {
                JSONArray a = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    Item it = new Item();
                    it.title = o.optString("title");
                    it.author = o.optString("author");
                    it.image = o.optString("image");
                    it.url = o.optString("url");
                    it.reason = o.optString("reason");
                    it.claude = o.optBoolean("claude");
                    it.about = o.optString("about");
                    l.add(it);
                }
            }
        } catch (Exception ignored) {
            // made again below
        }
        SharedPreferences p = Repo.prefs(c);
        boolean keyChanged = !p.getString("suggested_key", "").equals(Claude.key(c).isEmpty() ? "" : "yes");
        if (!busy && System.currentTimeMillis() - tried > 600000 && (l.isEmpty() || keyChanged || System.currentTimeMillis() - p.getLong("suggested", 0) > DAY)) {
            busy = true;
            tried = System.currentTimeMillis();
            Repo.net.execute(() -> {
                try {
                    make(c);
                } finally {
                    busy = false;
                }
            });
        }
        return without(c, l);
    }

    /** Swiped away: never suggested again. */
    static void dismiss(Context c, Item it) {
        SharedPreferences p = Repo.prefs(c);
        Set<String> no = new HashSet<>(p.getStringSet("no_suggest", new HashSet<>()));
        no.add(it.url);
        no.add(norm(it.title));
        p.edit().putStringSet("no_suggest", no).apply();
        Repo.changed();
    }

    static void undismiss(Context c, Item it) {
        SharedPreferences p = Repo.prefs(c);
        Set<String> no = new HashSet<>(p.getStringSet("no_suggest", new HashSet<>()));
        no.remove(it.url);
        no.remove(norm(it.title));
        p.edit().putStringSet("no_suggest", no).apply();
        Repo.changed();
    }

    private static List<Item> without(Context c, List<Item> l) {
        Set<String> no = new HashSet<>(Repo.prefs(c).getStringSet("no_suggest", new HashSet<>()));
        for (Db.Show s : Db.get(c).shows()) { no.add(s.url); no.add(norm(s.title)); }
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Item it : l) {
            if (no.contains(it.url) || no.contains(norm(it.title)) || !seen.add(norm(it.title))) continue;
            out.add(it);
        }
        return out;
    }

    private static String norm(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    private static void make(Context c) {
        Db db = Db.get(c);
        List<Db.Show> shows = db.shows();
        if (shows.isEmpty()) return;
        List<Item> all = new ArrayList<>();
        boolean claudeOk = true;
        String key = Claude.key(c);
        if (!key.isEmpty()) {
            try {
                all.addAll(claude(c, key, shows));
            } catch (Exception e) {
                claudeOk = false; // charts only this time; try again next round
            }
        }
        all.addAll(charts(c, shows));
        List<Item> keep = without(c, all);
        if (keep.isEmpty()) return;
        if (keep.size() > 30) keep = new ArrayList<>(keep.subList(0, 30));
        describe(keep);
        try {
            JSONArray a = new JSONArray();
            for (Item it : keep)
                a.put(new JSONObject().put("title", it.title).put("author", it.author).put("image", it.image).put("url", it.url)
                        .put("reason", it.reason).put("claude", it.claude).put("about", it.about));
            Files.write(file(c).toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
            Repo.prefs(c).edit().putLong("suggested", claudeOk ? System.currentTimeMillis() : System.currentTimeMillis() - DAY + 3600000L)
                    .putString("suggested_key", key.isEmpty() ? "" : "yes").apply();
            Repo.changed();
        } catch (Exception ignored) {
            // try again next time
        }
    }

    /** Each podcast's own description, read from the start of its feed (a few at a time). */
    private static void describe(List<Item> l) {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
        for (Item it : l) jobs.add(pool.submit(() -> {
            try {
                java.net.HttpURLConnection h = Net.open(it.url);
                if (h.getResponseCode() != 200) { h.disconnect(); return; }
                byte[] head = new byte[0];
                try (java.io.InputStream in = h.getInputStream()) {
                    java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[16384];
                    int n;
                    while (o.size() < 200000 && (n = in.read(b)) > 0) o.write(b, 0, n);
                    head = o.toByteArray();
                } finally {
                    h.disconnect();
                }
                Feed f = Feed.about(head);
                if (f != null) it.about = f.desc.length() > 700 ? f.desc.substring(0, 700).replaceAll("\\s+\\S*$", "") + "…" : f.desc;
            } catch (Exception ignored) {
                // no description for this one
            }
        }));
        for (java.util.concurrent.Future<?> j : jobs) {
            try { j.get(30, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) { j.cancel(true); }
        }
        pool.shutdownNow();
    }

    // ---------- Apple's charts in the categories you follow

    /** {genre id, genre name} of a followed podcast, looked up once in Apple's directory. */
    private static String[] genre(Context c, Db.Show s) {
        SharedPreferences p = Repo.prefs(c);
        String k = "genre:" + s.url, have = p.getString(k, null);
        if (have != null) return have.isEmpty() ? null : have.split("\\|", 2);
        try {
            JSONArray a = new JSONObject(new String(Net.get("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=10&term=" + Uri.encode(s.title), 4 << 20),
                    StandardCharsets.UTF_8)).getJSONArray("results");
            JSONObject best = null;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.optString("feedUrl").equals(s.url)) { best = o; break; }
                if (best == null && norm(o.optString("collectionName")).equals(norm(s.title))) best = o;
            }
            String g = "";
            if (best != null) {
                JSONArray ids = best.optJSONArray("genreIds"), names = best.optJSONArray("genres");
                for (int i = 0; ids != null && i < ids.length(); i++) {
                    if (ids.optString(i).equals("26")) continue; // "Podcasts" itself
                    g = ids.optString(i) + "|" + (names != null ? names.optString(i) : best.optString("primaryGenreName"));
                    break;
                }
            }
            p.edit().putString(k, g).apply();
            return g.isEmpty() ? null : g.split("\\|", 2);
        } catch (Exception e) {
            return null; // ask again next round
        }
    }

    private static List<Item> charts(Context c, List<Db.Show> shows) {
        Map<String, String> genres = new LinkedHashMap<>();
        for (Db.Show s : shows) {
            String[] g = genre(c, s);
            if (g != null && g.length == 2) genres.put(g[0], g[1]);
        }
        List<List<Item>> per = new ArrayList<>();
        int n = 0;
        for (Map.Entry<String, String> g : genres.entrySet()) {
            if (n++ >= 4) break;
            try {
                per.add(chart(g.getKey(), g.getValue()));
            } catch (Exception ignored) {
                // that chart is not reachable now
            }
        }
        // take turns between the categories, best ranked first
        List<Item> l = new ArrayList<>();
        int each = per.isEmpty() ? 0 : Math.max(4, 12 / per.size()); // a few per category, so no one category fills the list
        for (int i = 0; i < each; i++) for (List<Item> p : per) if (i < p.size()) l.add(p.get(i));
        return l;
    }

    private static List<Item> chart(String id, String name) throws Exception {
        JSONObject feed = new JSONObject(new String(Net.get("https://itunes.apple.com/us/rss/toppodcasts/limit=25/genre=" + id + "/json", 4 << 20),
                StandardCharsets.UTF_8)).getJSONObject("feed");
        JSONArray e = feed.optJSONArray("entry");
        List<String> ids = new ArrayList<>();
        for (int i = 0; e != null && i < e.length(); i++) {
            String x = e.getJSONObject(i).getJSONObject("id").getJSONObject("attributes").optString("im:id");
            if (!x.isEmpty()) ids.add(x);
        }
        List<Item> l = new ArrayList<>();
        if (ids.isEmpty()) return l;
        JSONArray a = new JSONObject(new String(Net.get("https://itunes.apple.com/lookup?entity=podcast&id=" + String.join(",", ids), 4 << 20),
                StandardCharsets.UTF_8)).getJSONArray("results");
        Map<String, JSONObject> byId = new LinkedHashMap<>();
        for (int i = 0; i < a.length(); i++) byId.put(a.getJSONObject(i).optString("collectionId"), a.getJSONObject(i));
        for (int r = 0; r < ids.size(); r++) {
            JSONObject o = byId.get(ids.get(r));
            if (o == null || o.optString("feedUrl").isEmpty()) continue;
            Item it = new Item();
            it.title = o.optString("collectionName");
            it.author = o.optString("artistName");
            it.image = o.optString("artworkUrl600", o.optString("artworkUrl100"));
            it.url = o.optString("feedUrl");
            it.reason = "#" + (r + 1) + " in " + name;
            l.add(it);
        }
        return l;
    }

    // ---------- Claude's picks

    private static List<Item> claude(Context c, String key, List<Db.Show> shows) throws Exception {
        StringBuilder p = new StringBuilder(listening(c, shows));
        p.append("\nSuggest 8 other podcasts I would probably like, that are still publishing new episodes and are in Apple Podcasts. "
                + "Not ones I already follow. Give each one's exact name as listed in Apple Podcasts, who makes it, "
                + "and a reason of at most 12 words that refers to what I listen to.");
        JSONObject item = new JSONObject().put("type", "object").put("additionalProperties", false)
                .put("required", new JSONArray().put("title").put("author").put("reason"))
                .put("properties", new JSONObject()
                        .put("title", new JSONObject().put("type", "string"))
                        .put("author", new JSONObject().put("type", "string"))
                        .put("reason", new JSONObject().put("type", "string")));
        JSONObject schema = new JSONObject().put("type", "object").put("additionalProperties", false)
                .put("required", new JSONArray().put("podcasts"))
                .put("properties", new JSONObject().put("podcasts", new JSONObject().put("type", "array").put("items", item)));
        String answer = Claude.ask(key, p.toString(), schema);
        List<Item> l = new ArrayList<>();
        if (answer == null) return l;
        JSONArray a = new JSONObject(answer).getJSONArray("podcasts");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Item it = verify(o.optString("title"), o.optString("author"));
            if (it == null) continue; // not in Apple's directory: probably made up or gone
            it.reason = o.optString("reason");
            it.claude = true;
            l.add(it);
        }
        return l;
    }

    /** What I follow, finished lately and turned down, as text for Claude. Not for the main thread. */
    static String listening(Context c, List<Db.Show> shows) {
        Db db = Db.get(c);
        StringBuilder p = new StringBuilder("I listen to podcasts in a simple app. The podcasts I follow:\n");
        for (Db.Show s : shows) p.append("- ").append(s.title).append(s.author == null || s.author.isEmpty() ? "" : " (" + s.author + ")").append('\n');
        List<Db.Ep> heard = db.list("done", 25);
        heard.addAll(db.list("cont", 10));
        if (!heard.isEmpty()) {
            p.append("\nEpisodes I finished or started lately:\n");
            for (Db.Ep e : heard) p.append("- ").append(e.title).append(" (").append(e.showTitle).append(")\n");
        }
        Set<String> no = Repo.prefs(c).getStringSet("no_suggest", new HashSet<>());
        if (!no.isEmpty()) {
            p.append("\nSuggestions I already turned down (by name, letters only): ");
            int n = 0;
            for (String x : no) if (!x.contains("/") && n++ < 40) p.append(x).append(", ");
            p.append('\n');
        }
        return p.toString();
    }

    /** A question to paste into the Claude app: suggestions on the listener's own Claude plan, no API key needed. */
    static String askText(Context c) {
        return listening(c, Db.get(c).shows())
                + "\nSuggest 8 other podcasts I would probably like, that are still publishing new episodes. Not ones I already follow. "
                + "For each: its exact name as listed in Apple Podcasts, who makes it, a short description of 3 to 5 sentences, "
                + "and one line on why it fits what I listen to. I can then search for them by name in my app.";
    }

    /** The podcast with this name in Apple's directory, or null. */
    private static Item verify(String title, String author) {
        if (title.isEmpty()) return null;
        try {
            for (Repo.Found f : Repo.itunes("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=5&term=" + Uri.encode(title))) {
                String a = norm(f.title), b = norm(title);
                if (a.isEmpty() || !(a.equals(b) || a.startsWith(b) || b.startsWith(a))) continue;
                Item it = new Item();
                it.title = f.title;
                it.author = f.author;
                it.image = f.image;
                it.url = f.url;
                return it;
            }
        } catch (Exception ignored) {
            // not reachable now
        }
        return null;
    }
}
