package io.github.zonnestralen.vista;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.Xml;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NYT articles: the ListenList list (shared from the NYT app or a browser), Most read and topic
 * lists of articles with read-aloud audio, per-article progress and history, and finding the audio file.
 * Article pages are fetched plainly and slowly; if the site refuses, searching stops.
 */
public final class Nyt {
    public static final String NYT_PACKAGE = "com.nytimes.android";
    public static final String EXAMPLE = "https://www.nytimes.com/2026/12/11/opinion/mindy-kaling-glp1-ro-weight-women.html";
    private static final String TAG = "VistaNyt";
    private static final Pattern NYT_URL = Pattern.compile("https?://((www\\.|mobile\\.)?nytimes\\.com|nyti\\.ms)/[^\\s\"'<>]+");

    public static final String[][] FEEDS = {
            {"home", "NYT Front page", "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml"},
    };

    private static final String RSS = "https://rss.nytimes.com/services/xml/rss/nyt/";
    /** Chris's topics (Dec 15), favourites first: key, name, section feeds. Newest articles with audio. */
    public static final String[][] TOPICS = {
            {"ai", "AI", "Technology", "Business", "Opinion", "Science", "Upshot", "Magazine", "HomePage", "Economy", "US", "World"},
            {"tech", "Technology", "Technology", "PersonalTech"},
            {"magazine", "The Magazine", "Magazine"},
            {"world", "World & Europe", "Europe", "World"},
            {"business", "Business & economy", "Business", "Economy"},
            {"science", "Science & climate", "Science", "Climate"},
            {"health", "Health", "Health", "Well"},
            {"opinion", "Opinion", "Opinion"},
            {"upshot", "The Upshot", "Upshot"},
    };
    public static final int PER_TOPIC = 5;

    /** Topics the NYT has no section for: articles from the feeds whose title or summary matches. */
    private static final java.util.Map<String, Pattern> FILTERS = new java.util.HashMap<>();
    static {
        FILTERS.put("ai", Pattern.compile("\\b(AI|A\\.I\\.|LLMs?|OpenAI|ChatGPT|Anthropic|Nvidia|DeepMind|Altman)(?![\\w])"
                + "|(?i:artificial intelligence|chatbot|machine learning|deep learning|large language model|superintelligence|data center)"));
    }

    public static String topicName(String key) {
        for (String[] t : TOPICS) if (t[0].equals(key)) return t[1];
        return key;
    }

    /** Last list found for a topic (kept across restarts). Never searches. */
    public List<Article> topic(String key) {
        List<Article> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("topic_" + key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Article(o.optString("t"), o.optString("u"), topicName(key)));
                known(o.optString("u"), o.optString("a"));
            }
        } catch (Exception ignored) {}
        return visible(out);
    }

    public long topicTime(String key) { return prefs.getLong("topicTime_" + key, 0); }

    private volatile String searchingTopic;
    public String searchingTopic() { return searchingTopic; }

    /**
     * Blocking. Newest articles of one topic that have read-aloud audio (up to 5, checking at most 10 pages,
     * one every 4 s). Returns false if the NYT site refused 3 pages in a row (then stop searching for now).
     */
    public boolean searchTopic(String key) {
        String[] t = null;
        for (String[] x : TOPICS) if (x[0].equals(key)) t = x;
        if (t == null) return true;
        synchronized (searchLock) {
            searching = true;
            searchingTopic = key;
            try {
                log(t[1] + ": searching…");
                List<Article> out = new ArrayList<>();
                java.util.Set<String> seen = new java.util.HashSet<>();
                int checked = 0, refusedInARow = 0, feedsRead = 0;
                Pattern filter = FILTERS.get(key);
                for (int f = 2; f < t.length && out.size() < PER_TOPIC; f++) {
                    List<Article> items;
                    try { items = parseRss(Vista.download(RSS + t[f] + ".xml", 3_000_000)); noteAuthors(items); feedsRead++; }
                    catch (Exception e) { log("  feed failed: " + t[f] + " " + e.getMessage()); continue; }
                    for (Article a : items) {
                        if (out.size() >= PER_TOPIC || checked >= 10 || refusedInARow >= 3) break;
                        if (filter != null && !filter.matcher(a.title + " " + (a.summary == null ? "" : a.summary)).find()) continue;
                        if (!seen.add(a.url) || gone(a.url)) continue;
                        checked++;
                        boolean cached = audioCache.containsKey(a.url);
                        String audio = findAudio(a.url, false);
                        if (audio != null) out.add(new Article(a.title, a.url, t[1]));
                        if (!cached) {
                            if (lastCode != 200 && lastCode != 0) refusedInARow++; else refusedInARow = 0;
                            try { Thread.sleep(4000); } catch (InterruptedException ignored) {}
                        }
                    }
                }
                log(t[1] + ": checked " + checked + ", " + out.size() + " with audio"
                        + (refusedInARow >= 3 ? " (stopped: the NYT site refused 3 pages in a row)" : ""));
                if (!out.isEmpty()) {
                    JSONArray a = new JSONArray();
                    try {
                        for (Article x : out) {
                            String au = audioCache.get(x.url);
                            a.put(new JSONObject().put("t", x.title).put("u", x.url).put("a", au == null ? "" : au));
                        }
                    } catch (Exception ignored) {}
                    prefs.edit().putString("topic_" + key, a.toString()).putLong("topicTime_" + key, System.currentTimeMillis()).apply();
                }
                for (Article x : out) measure(x.url);
                return refusedInARow < 3 && feedsRead > 0; // false: refused, or no connection at all
            } finally { searching = false; searchingTopic = null; }
        }
    }

    // ---------- Authors to follow ----------

    /** "By Paul Krugman" / "Paul Krugman and Jane Doe" -> names. */
    static List<String> names(String creator) {
        List<String> out = new ArrayList<>();
        if (creator == null) return out;
        String c = creator.replaceFirst("(?i)^by\\s+", "");
        for (String n : c.split("\\s*(?:,|\\band\\b|&)\\s*")) {
            n = n.trim();
            if (n.length() > 3 && n.length() < 60 && n.contains(" ")) out.add(n);
        }
        return out;
    }

    /** Summary and author of articles seen in the feeds, for "Discuss". */
    private final java.util.Map<String, String[]> about = new java.util.concurrent.ConcurrentHashMap<>();

    /** {author, summary} of an article if a feed mentioned it, else null. */
    public String[] about(String url) {
        String[] a = about.get(url);
        if (a != null) return a;
        String s = progress().getString("about" + k(url), null);
        if (s == null) return null;
        try { JSONObject o = new JSONObject(s); return new String[]{o.optString("by"), o.optString("s")}; } catch (Exception e) { return null; }
    }

    /** Keeps the summary of an article that is on one of the lists, across restarts. */
    void keepAbout(String url) {
        String[] a = about.get(url);
        if (a == null) return;
        try { progress().edit().putString("about" + k(url), new JSONObject().put("by", a[0]).put("s", a[1]).toString()).apply(); } catch (Exception ignored) {}
    }

    private static String meta(String html, String key) {
        Matcher m = Pattern.compile("<meta[^>]+(?:name|property)=\"" + Pattern.quote(key) + "\"[^>]*content=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m.find()) return plain(m.group(1));
        m = Pattern.compile("<meta[^>]+content=\"([^\"]*)\"[^>]*(?:name|property)=\"" + Pattern.quote(key) + "\"", Pattern.CASE_INSENSITIVE).matcher(html);
        return m.find() ? plain(m.group(1)) : null;
    }

    /** Title, author and summary from the article page itself (its meta tags). */
    private void readAbout(String url, String html) {
        String title = meta(html, "og:title");
        String desc = meta(html, "description");
        if (desc == null || desc.isEmpty()) desc = meta(html, "og:description");
        String by = meta(html, "byl");
        if (by != null) by = by.replaceFirst("(?i)^by\\s+", "");
        String[] old = about.get(url);
        about.put(url, new String[]{by != null && !by.isEmpty() ? by : old != null ? old[0] : "",
                desc != null && !desc.isEmpty() ? desc : old != null ? old[1] : ""});
        if (title != null && !title.isEmpty()) titles.put(url, title);
        String img = meta(html, "og:image");
        if (img != null && img.startsWith("https://")) progress().edit().putString("img" + k(url), img).apply();
        keepAbout(url);
    }

    /** Titles read from article pages. */
    private final java.util.Map<String, String> titles = new java.util.concurrent.ConcurrentHashMap<>();

    private volatile boolean refreshing;
    public boolean isRefreshing() { return refreshing; }

    /**
     * Blocking. Reads each ListenList article page again (plainly, one every 4 s) for its
     * title, author, summary and audio link, and updates the list.
     */
    public void refreshSaved() {
        synchronized (searchLock) {
            searching = true;
            refreshing = true;
            try {
                List<Article> list = saved();
                log("Refresh: ListenList, " + list.size() + " articles");
                int ok = 0;
                for (Article a : list) {
                    audioCache.remove(a.url);
                    about.remove(a.url);
                    progress().edit().remove("about" + k(a.url)).apply();
                    findAudio(a.url, false);
                    if (lastCode == 200) ok++;
                    String t = titles.get(a.url);
                    if (t != null && !t.equals(a.title)) retitle(a.url, t);
                    String[] ab = about(a.url);
                    log("  " + (t != null ? t : a.title) + (ab != null && !ab[0].isEmpty() ? " · " + ab[0] : "") + "  (HTTP " + lastCode + ")");
                    try { Thread.sleep(4000); } catch (InterruptedException ignored) {}
                }
                log("Refresh: " + ok + " of " + list.size() + " pages read");
                Offline.schedule(ctx);
            } finally { searching = false; refreshing = false; }
        }
    }

    private synchronized void retitle(String url, String title) {
        JSONArray a = new JSONArray();
        try {
            for (Article x : saved()) a.put(new JSONObject().put("t", x.url.equals(url) ? title : x.title).put("u", x.url));
        } catch (Exception ignored) {}
        savedCache = null;
        prefs.edit().putString("saved", a.toString()).apply();
    }

    private static String plain(String html) {
        return html == null ? "" : android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
    }

    /**
     * Forgets the photo, summary, length and date of articles from more than 45 days ago that are on none of
     * the lists. Without this the file with them keeps growing, and it is rewritten every 10 s while playing.
     * How far you got, what you heard and what you hid stays. At most once a day.
     */
    synchronized void prune() {
        SharedPreferences p = progress();
        long now = System.currentTimeMillis();
        if (now - p.getLong("pruned", 0) < 86_400_000L) return;
        java.util.Set<String> keep = new java.util.HashSet<>();
        List<Article> on = new ArrayList<>(saved());
        on.addAll(top5());
        for (String[] t : TOPICS) on.addAll(topic(t[0]));
        for (String n : followed()) on.addAll(authorList(n));
        for (Article a : on) keep.add(k(a.url));
        for (Played h : history(30)) keep.add(k(h.url));
        if (lastUrl() != null) keep.add(k(lastUrl()));
        SharedPreferences.Editor e = p.edit().putLong("pruned", now);
        int n = 0;
        for (java.util.Map.Entry<String, ?> x : p.getAll().entrySet()) {
            if (!x.getKey().startsWith("pub") || !(x.getValue() instanceof Long) || now - (Long) x.getValue() < 45 * 86_400_000L) continue;
            String key = x.getKey().substring(3);
            if (keep.contains(key)) continue;
            e.remove("pub" + key).remove("img" + key).remove("about" + key).remove("d" + key);
            n++;
        }
        e.apply();
        if (n > 0) log("Cleaned up " + n + " old articles");
    }

    /** Remembers which authors write in the feeds, so they can be picked to follow. */
    synchronized void noteAuthors(List<Article> items) {
        for (Article a : items) if (a.summary != null || a.author != null) about.put(a.url, new String[]{a.author == null ? "" : a.author, plain(a.summary)});
        SharedPreferences.Editor pe = progress().edit();
        for (Article a : items) {
            Long t = PUB.get(a.url);
            if (t != null) pe.putLong("pub" + k(a.url), t);
            String im = IMGS.get(a.url);
            if (im != null && !progress().contains("img" + k(a.url))) pe.putString("img" + k(a.url), im);
        }
        pe.apply();
        try {
            JSONObject seen = new JSONObject(prefs.getString("seenAuthors", "{}"));
            for (Article a : items) for (String n : names(a.author)) seen.put(n, seen.optInt(n) + 1);
            if (seen.length() > 300) { // keep the most frequent
                List<String> keys = new ArrayList<>();
                for (java.util.Iterator<String> it = seen.keys(); it.hasNext(); ) keys.add(it.next());
                final JSONObject s = seen;
                keys.sort((x, y) -> Integer.compare(s.optInt(y), s.optInt(x)));
                JSONObject keep = new JSONObject();
                for (int i = 0; i < 200; i++) keep.put(keys.get(i), seen.optInt(keys.get(i)));
                seen = keep;
            }
            prefs.edit().putString("seenAuthors", seen.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Authors seen in the feeds, most frequent first. */
    public synchronized List<String> seenAuthors() {
        List<String> out = new ArrayList<>();
        try {
            JSONObject seen = new JSONObject(prefs.getString("seenAuthors", "{}"));
            for (java.util.Iterator<String> it = seen.keys(); it.hasNext(); ) out.add(it.next());
            final JSONObject s = seen;
            out.sort((x, y) -> s.optInt(y) != s.optInt(x) ? Integer.compare(s.optInt(y), s.optInt(x)) : x.compareTo(y));
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized List<String> followed() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("authors", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized boolean follows(String name) {
        for (String n : followed()) if (n.equalsIgnoreCase(name)) return true;
        return false;
    }

    public synchronized void follow(String name, boolean on) {
        name = name == null ? "" : name.trim();
        if (name.isEmpty()) return;
        JSONArray a = new JSONArray();
        for (String n : followed()) if (!n.equalsIgnoreCase(name)) a.put(n);
        if (on) a.put(name);
        else prefs.edit().remove("author_" + name.toLowerCase(Locale.US)).apply();
        prefs.edit().putString("authors", a.toString()).apply();
    }

    public List<Article> authorList(String name) {
        List<Article> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("author_" + name.toLowerCase(Locale.US), "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Article(o.optString("t"), o.optString("u"), name, name));
                known(o.optString("u"), o.optString("a"));
            }
        } catch (Exception ignored) {}
        return visible(out);
    }

    public long authorsTime() { return prefs.getLong("authorsTime", 0); }

    private volatile boolean searchingAuthors;
    public boolean isSearchingAuthors() { return searchingAuthors; }

    /**
     * Blocking. Reads all section feeds (plain RSS, quick), picks the pieces by followed authors and
     * checks them for audio: up to 5 per author, newest first, one page every 4 s.
     */
    /** False if the NYT site refused pages or no feed could be read (worth trying again later). */
    public boolean searchAuthors() {
        List<String> follow = followed();
        if (follow.isEmpty()) return true;
        synchronized (searchLock) {
            searching = true;
            searchingAuthors = true;
            try {
                log("Authors: reading the section feeds…");
                java.util.Set<String> feeds = allFeeds();
                java.util.Map<String, List<Article>> by = new java.util.LinkedHashMap<>();
                for (String n : follow) by.put(n, new ArrayList<>());
                java.util.Set<String> seenUrls = new java.util.HashSet<>();
                int feedsRead = 0;
                for (String feed : feeds) {
                    List<Article> items;
                    try { items = parseRss(Vista.download(feed, 3_000_000)); feedsRead++; } catch (Exception e) { continue; }
                    noteAuthors(items);
                    for (Article a : items) {
                        if (a.author == null || !seenUrls.add(a.url)) continue;
                        for (String n : follow) if (a.author.toLowerCase(Locale.US).contains(n.toLowerCase(Locale.US))) by.get(n).add(a);
                    }
                }
                int refusedInARow = 0;
                for (String n : follow) {
                    List<Article> out = new ArrayList<>();
                    int checked = 0;
                    for (Article a : by.get(n)) {
                        if (out.size() >= PER_TOPIC || checked >= 8 || refusedInARow >= 3) break;
                        checked++;
                        boolean cached = audioCache.containsKey(a.url);
                        if (findAudio(a.url, false) != null) out.add(new Article(a.title, a.url, n, n));
                        if (!cached) {
                            if (lastCode != 200 && lastCode != 0) refusedInARow++; else refusedInARow = 0;
                            try { Thread.sleep(4000); } catch (InterruptedException ignored) {}
                        }
                    }
                    log("  " + n + ": " + by.get(n).size() + " recent pieces, " + out.size() + " with audio");
                    JSONArray a = new JSONArray();
                    try {
                        for (Article x : out) {
                            String au = audioCache.get(x.url);
                            a.put(new JSONObject().put("t", x.title).put("u", x.url).put("a", au == null ? "" : au));
                        }
                    } catch (Exception ignored) {}
                    if (!out.isEmpty() || refusedInARow < 3) prefs.edit().putString("author_" + n.toLowerCase(Locale.US), a.toString()).apply();
                    for (Article x : out) measure(x.url);
                }
                if (refusedInARow >= 3) log("Authors: stopped, the NYT site refused 3 pages in a row");
                if (feedsRead == 0) { log("Authors: no connection"); return false; }
                prefs.edit().putLong("authorsTime", System.currentTimeMillis()).apply();
                return refusedInARow < 3;
            } finally { searching = false; searchingAuthors = false; }
        }
    }

    /** Every section feed the app knows (topics, front page and a few more), for authors and search. */
    static java.util.Set<String> allFeeds() {
        java.util.LinkedHashSet<String> feeds = new java.util.LinkedHashSet<>();
        for (String[] t : TOPICS) for (int f = 2; f < t.length; f++) feeds.add(RSS + t[f] + ".xml");
        for (String[] f : FEEDS) feeds.add(f[2]);
        for (String extra : new String[]{"US", "Politics", "Style", "Travel", "Movies", "Television", "Theater", "Arts", "Books", "Climate", "Well"})
            feeds.add(RSS + extra + ".xml");
        return feeds;
    }

    // ---------- Search by keyword (in the recent articles of all section feeds) ----------

    private volatile List<Article> feedItems;
    private volatile long feedItemsTime;

    /** Blocking. All recent articles from the section feeds, read at most every 15 minutes. */
    private List<Article> recentArticles() {
        if (feedItems != null && System.currentTimeMillis() - feedItemsTime < 15 * 60_000L) return feedItems;
        List<Article> all = new ArrayList<>();
        java.util.Set<String> urls = new java.util.HashSet<>();
        for (String feed : allFeeds()) {
            try {
                List<Article> items = parseRss(Vista.download(feed, 3_000_000));
                noteAuthors(items);
                for (Article a : items) if (urls.add(a.url)) all.add(a);
            } catch (Exception ignored) {}
        }
        if (!all.isEmpty()) { feedItems = all; feedItemsTime = System.currentTimeMillis(); }
        return all;
    }

    private volatile String searchQuery;
    private volatile List<Article> searchResults = new ArrayList<>();
    private volatile int searchMatches;
    public String searchQuery() { return searchQuery; }
    public List<Article> searchResults() { return searchResults; }
    public int searchMatches() { return searchMatches; }
    private volatile boolean searchingKeyword;
    public boolean isSearchingKeyword() { return searchingKeyword; }

    /**
     * Blocking. Recent articles whose title, summary or author contains every word of the query,
     * newest feeds first, checked for audio (up to 8 results, at most 12 pages, one every 4 s).
     */
    public List<Article> searchKeyword(String query, int max) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return new ArrayList<>();
        synchronized (searchLock) {
            searching = true;
            searchingKeyword = true;
            searchQuery = q;
            searchResults = new ArrayList<>();
            try {
                log("Search: " + q);
                List<Pattern> words = new ArrayList<>();
                for (String w : q.split("\\s+")) {
                    String wq = Pattern.quote(w);
                    // short words like "AI" must match as a whole word; longer ones may match a part ("Dutch" in "Dutchman")
                    words.add(Pattern.compile(w.length() <= 3 ? "(?<![\\w])" + wq + "(?![\\w])" : wq,
                            w.length() <= 3 && w.equals(w.toUpperCase(Locale.US)) ? 0 : Pattern.CASE_INSENSITIVE));
                }
                List<Article> matches = new ArrayList<>();
                for (Article a : recentArticles()) {
                    String hay = a.title + " " + (a.summary == null ? "" : a.summary) + " " + (a.author == null ? "" : a.author);
                    boolean all = true;
                    for (Pattern w : words) if (!w.matcher(hay).find()) { all = false; break; }
                    if (all) matches.add(a);
                }
                searchMatches = matches.size();
                List<Article> out = new ArrayList<>();
                int checked = 0, refusedInARow = 0;
                for (Article a : matches) {
                    if (out.size() >= max || checked >= 12 || refusedInARow >= 3) break;
                    checked++;
                    boolean cached = audioCache.containsKey(a.url);
                    if (findAudio(a.url, false) != null) {
                        out.add(new Article(a.title, a.url, "Search", a.author, a.summary));
                        searchResults = new ArrayList<>(out); // show results as they come in
                    }
                    if (!cached) {
                        if (lastCode != 200 && lastCode != 0) refusedInARow++; else refusedInARow = 0;
                        try { Thread.sleep(4000); } catch (InterruptedException ignored) {}
                    }
                }
                log("Search \"" + q + "\": " + matches.size() + " recent articles match, " + out.size() + " with audio"
                        + (refusedInARow >= 3 ? " (stopped: the NYT site refused 3 pages in a row)" : ""));
                for (Article x : out) measure(x.url);
                searchResults = out;
                return out;
            } finally { searching = false; searchingKeyword = false; }
        }
    }

    /**
     * "Top 10 for you": articles with audio you haven't heard, most read first, then your
     * favourite topics in their order, then your authors. Nothing new is searched here.
     */
    public List<Article> forYou() {
        List<Article> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        // Sources: Most read first, then topics and authors ranked by what you listen to and skip.
        List<String> keys = new ArrayList<>();
        java.util.Map<String, List<Article>> lists = new java.util.HashMap<>();
        lists.put("p:Most read", top5());
        List<String> ranked = new ArrayList<>();
        for (String[] t : TOPICS) { String k = "t:" + t[1]; ranked.add(k); lists.put(k, topic(t[0])); }
        for (String n : followed()) { String k = "a:" + n; ranked.add(k); lists.put(k, authorList(n)); }
        final java.util.Map<String, Double> score = new java.util.HashMap<>();
        for (String k : ranked) score.put(k, tasteScore(k));
        ranked.sort((x, y) -> Double.compare(score.get(y), score.get(x))); // stable: your order breaks ties
        keys.add("p:Most read");
        for (String k : ranked) if (score.get(k) > -30) keys.add(k); // skipped a lot, rarely heard: leave out
        // Take turns: the best of each list first, so one topic can't fill all ten.
        for (int round = 0; round < 10 && out.size() < 10; round++) {
            for (String k : keys) {
                if (out.size() >= 10) break;
                int taken = 0;
                for (Article a : lists.get(k)) {
                    if (taken >= (k.startsWith("p:") ? 3 : 1)) break;
                    if (heard(a.url) || notForMe(a.url) || !seen.add(a.url)) continue;
                    out.add(new Article(a.title, a.url, k.substring(2), k.startsWith("a:") ? k.substring(2) : a.author, a.summary));
                    taken++;
                }
            }
        }
        return out;
    }

    // ---------- Taste: what you listen to and what you skip ("Not for me") ----------

    private SharedPreferences taste() { return ctx.getSharedPreferences("taste", Context.MODE_PRIVATE); }

    public boolean notForMe(String url) { return taste().getBoolean("x" + k(url), false); }

    /** Hides an article from Top 10 for you and counts a skip for its topic and author. */
    public void setNotForMe(String url, String sourceKey, String author) {
        SharedPreferences t = taste();
        SharedPreferences.Editor e = t.edit().putBoolean("x" + k(url), true).putInt("hidden", t.getInt("hidden", 0) + 1);
        if (sourceKey != null) e.putInt("skip_" + sourceKey, t.getInt("skip_" + sourceKey, 0) + 1);
        if (author != null && !author.isEmpty() && (sourceKey == null || !sourceKey.equals("a:" + author)))
            e.putInt("skip_a:" + author, t.getInt("skip_a:" + author, 0) + 1);
        e.apply();
        log("Not for me: " + url.replaceFirst(".*/", "") + (sourceKey != null ? " (" + sourceKey.substring(2) + ")" : ""));
    }

    public int hiddenCount() { return taste().getInt("hidden", 0); }

    /** Forget all "Not for me" choices. */
    public void resetTaste() {
        SharedPreferences t = taste();
        SharedPreferences.Editor e = t.edit();
        for (String key : t.getAll().keySet()) if (key.startsWith("x") || key.startsWith("skip_") || key.equals("hidden")) e.remove(key);
        e.apply();
    }

    /** Minutes listened (all time) minus 8 per skip. */
    double tasteScore(String key) {
        SharedPreferences t = taste();
        return t.getLong("sec_" + key, 0) / 60.0 - 8 * t.getInt("skip_" + key, 0);
    }

    /** Called every 10 s of playback: counts listening time per source, author and week. */
    public void addListening(String url, String sourceKey, int seconds) {
        SharedPreferences t = taste();
        SharedPreferences.Editor e = t.edit();
        String week = weekId(0);
        if (sourceKey != null) {
            e.putLong("sec_" + sourceKey, t.getLong("sec_" + sourceKey, 0) + seconds);
            e.putLong("w" + week + "_" + sourceKey, t.getLong("w" + week + "_" + sourceKey, 0) + seconds);
        }
        String[] ab = about(url);
        if (ab != null && !ab[0].isEmpty()) {
            for (String n : names(ab[0])) {
                if (("a:" + n).equals(sourceKey)) continue;
                e.putLong("sec_a:" + n, t.getLong("sec_a:" + n, 0) + seconds);
                e.putLong("w" + week + "_a:" + n, t.getLong("w" + week + "_a:" + n, 0) + seconds);
            }
        }
        e.putLong("w" + week + "_total", t.getLong("w" + week + "_total", 0) + seconds);
        e.apply();
    }

    /** "2026-51" for this week (back = 0) or an earlier one. Weeks start on Monday. */
    static String weekId(int back) {
        java.util.Calendar c = java.util.Calendar.getInstance(Locale.UK);
        c.add(java.util.Calendar.WEEK_OF_YEAR, -back);
        // The week's own year: 28 Dec 2026 to 3 Jan 2027 is all week 2026-53, not split over two years.
        return c.getWeekYear() + "-" + c.get(java.util.Calendar.WEEK_OF_YEAR);
    }

    /** Start of this week (back = 0) or an earlier one: Monday 0:00. */
    static long weekStart(int back) {
        java.util.Calendar c = java.util.Calendar.getInstance(Locale.UK);
        c.set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
        c.add(java.util.Calendar.WEEK_OF_YEAR, -back);
        return c.getTimeInMillis();
    }

    public static final class Recap {
        public long totalSec;
        public int heard;
        public final List<String[]> topics = new ArrayList<>();  // name, minutes
        public final List<String[]> authors = new ArrayList<>(); // name, minutes
    }

    /** Listening of a week (back = 0: this week). */
    public Recap recap(int back) {
        Recap r = new Recap();
        String prefix = "w" + weekId(back) + "_";
        List<Object[]> t = new ArrayList<>(), a = new ArrayList<>();
        for (java.util.Map.Entry<String, ?> en : taste().getAll().entrySet()) {
            if (!en.getKey().startsWith(prefix) || !(en.getValue() instanceof Long)) continue;
            String key = en.getKey().substring(prefix.length());
            long sec = (Long) en.getValue();
            if (key.equals("total")) r.totalSec = sec;
            else if (key.startsWith("a:")) a.add(new Object[]{key.substring(2), sec});
            else if (key.startsWith("t:") || key.startsWith("p:")) t.add(new Object[]{key.substring(2), sec});
        }
        t.sort((x, y) -> Long.compare((Long) y[1], (Long) x[1]));
        a.sort((x, y) -> Long.compare((Long) y[1], (Long) x[1]));
        for (Object[] o : t) if ((Long) o[1] >= 60) r.topics.add(new String[]{(String) o[0], String.valueOf(Math.round((Long) o[1] / 60.0))});
        for (Object[] o : a) if ((Long) o[1] >= 60) r.authors.add(new String[]{(String) o[0], String.valueOf(Math.round((Long) o[1] / 60.0))});
        long from = weekStart(back), to = weekStart(back - 1); // this calendar week, like the minutes above
        for (Played p : history(30)) if (p.heard && p.when >= from && p.when < to) r.heard++;
        return r;
    }

    /** Articles played today (since midnight), newest first. */
    public List<Played> today() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0);
        List<Played> out = new ArrayList<>();
        for (Played p : history()) if (p.when >= c.getTimeInMillis()) out.add(p);
        return out;
    }

    /** Blocking. All topics, favourites first; stops early if the site starts refusing. */
    public void searchAllTopics() {
        for (String[] t : TOPICS) if (!searchTopic(t[0])) { log("Topics: stopped early, try again later"); return; }
    }

    public static final class Article {
        public final String title, url, note, author, summary;
        Article(String t, String u, String n) { this(t, u, n, null, null); }
        Article(String t, String u, String n, String by) { this(t, u, n, by, null); }
        Article(String t, String u, String n, String by, String s) { title = t; url = u; note = n; author = by; summary = s; }
    }

    private static Nyt instance;
    public static synchronized Nyt get(Context c) {
        if (instance == null) instance = new Nyt(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Runnable> logListeners = new CopyOnWriteArrayList<>();
    private final ArrayList<String> log = new ArrayList<>();

    private Nyt(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("nyt", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("seeded", false)) {
            add(EXAMPLE, null);
            prefs.edit().putBoolean("seeded", true).apply();
        }
    }

    // ---------- ListenList list ----------

    /** Finds a nytimes.com link in shared text. */
    public static String findUrl(String text) {
        if (text == null) return null;
        Matcher m = NYT_URL.matcher(text);
        if (!m.find()) return null;
        String u = m.group().replaceFirst("^http://", "https://").replace("://mobile.", "://www.");
        if (u.contains("nyti.ms/")) return u; // short link: keep as is
        int q = u.indexOf('?');
        return q > 0 ? u.substring(0, q) : u;
    }

    /** "mindy-kaling-glp1-ro-weight-women" -> "Mindy kaling glp1 ro weight women". */
    public static String titleFromUrl(String url) {
        String s = url.replaceFirst("\\.html$", "").replaceFirst(".*/", "").replace('-', ' ').trim();
        return s.isEmpty() ? url : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static final int MAX_SAVED = 60; // the audio of all of them is kept on the phone
    private List<Article> savedCache; // parsed ListenList list; cleared on every change

    // ---------- Morning mix: only what you picked, in your order, as long as the drive ----------

    /** Mix settings (prefs "app"): length in minutes, headline round, spoken intro, start when the car connects. */
    public int mixMinutes() { return ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getInt("mixMin", 45); }
    public boolean mixHeadlines() { return ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("mixHead", true); }
    public boolean mixIntro() { return ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("mixIntro", true); }
    public boolean mixInCar() { return ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("mixCar", true); }

    /**
     * The morning mix: the article you stopped halfway first, then ListenList in your own order,
     * until the mix is about as long as the drive (always at least one). Nothing is added that you
     * didn't pick; the headline round afterwards only reads headlines out for you to choose from.
     */
    public List<Article> morningMix() {
        List<Article> out = new ArrayList<>();
        long budget = mixMinutes() * 60_000L, total = 0;
        String last = lastUrl(), lastTitle = lastTitle();
        if (last != null && lastTitle != null && !heard(last) && position(last) > 30_000 && !gone(last)) {
            out.add(new Article(lastTitle, last, "Continue"));
            total += left(last);
        }
        for (Article a : saved()) {
            if (heard(a.url) || a.url.equals(last) && !out.isEmpty()) continue;
            long l = left(a.url);
            if (!out.isEmpty() && total + l > budget + 5 * 60_000L) break; // a little over is fine
            out.add(a);
            total += l;
            if (total >= budget) break;
        }
        return out;
    }

    /** Minutes still to hear; 10 if the length isn't known yet. */
    public long left(String url) {
        long d = duration(url);
        return d <= 0 ? 10 * 60_000L : Math.max(0, d - position(url));
    }

    public long mixLength(List<Article> mix) {
        long t = 0;
        for (Article a : mix) t += left(a.url);
        return t;
    }

    /** Up to n headlines from Top 10 for you that aren't in the mix, for the headline round. */
    public List<Article> headlines(List<Article> mix, int n) {
        java.util.Set<String> in = new java.util.HashSet<>();
        for (Article a : mix) in.add(a.url);
        List<Article> out = new ArrayList<>();
        for (Article a : forYou()) {
            if (out.size() >= n) break;
            if (!in.contains(a.url) && !isSaved(a.url)) out.add(a);
        }
        return out;
    }

    public synchronized List<Article> saved() {
        if (savedCache != null) return new ArrayList<>(savedCache);
        List<Article> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("saved", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Article(o.optString("t"), o.optString("u"), "Saved"));
            }
        } catch (Exception ignored) {}
        savedCache = out;
        return new ArrayList<>(out);
    }

    public synchronized boolean add(String url, String title) {
        if (url == null) return false;
        List<Article> list = saved();
        JSONArray a = new JSONArray();
        try {
            String t = title == null || title.trim().isEmpty() ? titleFromUrl(url) : title.trim();
            a.put(new JSONObject().put("t", t).put("u", url));
            for (Article x : list) if (!x.url.equals(url) && a.length() < MAX_SAVED) a.put(new JSONObject().put("t", x.title).put("u", x.url));
        } catch (Exception ignored) {}
        savedCache = null;
        prefs.edit().putString("saved", a.toString()).apply();
        keepAbout(url);
        Offline.schedule(ctx);
        return true;
    }

    public synchronized void remove(String url) {
        JSONArray a = new JSONArray();
        try {
            for (Article x : saved()) if (!x.url.equals(url)) a.put(new JSONObject().put("t", x.title).put("u", x.url));
        } catch (Exception ignored) {}
        savedCache = null;
        prefs.edit().putString("saved", a.toString()).apply();
        Offline.delete(ctx, url);
    }

    // ---------- Progress per article: position, length, heard ----------

    private SharedPreferences progress() { return ctx.getSharedPreferences("progress", Context.MODE_PRIVATE); }
    private static String k(String url) { return Integer.toHexString(url.hashCode()); }

    /** Swiped away in a list: hidden from Topics, Most read, History, Top 10 and the car for good (Undo brings it back). */
    public boolean gone(String url) { return progress().getBoolean("g" + k(url), false); }
    public void setGone(String url, boolean on) {
        if (on) progress().edit().putBoolean("g" + k(url), true).apply(); else progress().edit().remove("g" + k(url)).apply();
        log((on ? "Hidden: " : "Shown again: ") + url.replaceFirst(".*/", ""));
    }

    private List<Article> visible(List<Article> l) {
        List<Article> out = new ArrayList<>();
        for (Article a : l) if (!gone(a.url)) out.add(a);
        return out;
    }

    public long position(String url) { return progress().getLong("p" + k(url), 0); }
    public void setPosition(String url, long ms) { progress().edit().putLong("p" + k(url), ms).apply(); }
    public boolean heard(String url) { return progress().getBoolean("h" + k(url), false); }
    public void setHeard(String url) { progress().edit().putBoolean("h" + k(url), true).remove("p" + k(url)).apply(); }
    public long duration(String url) { return progress().getLong("d" + k(url), 0); }
    public void setDuration(String url, long ms) { if (ms > 0) progress().edit().putLong("d" + k(url), ms).apply(); }

    /** Blocking. Finds the audio and reads its length, if not known yet. */
    public void measure(String url) {
        keepAbout(url);
        if (duration(url) > 0) return;
        String audio = findAudio(url, false);
        if (audio == null) return;
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(audio, new java.util.HashMap<>());
            String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) setDuration(url, Long.parseLong(d));
        } catch (Exception ignored) {
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    // ---------- Last article (for auto-start in the car) and listening history ----------

    public void setLast(String url, String title, String list) {
        progress().edit().putString("lastUrl", url).putString("lastTitle", title)
                .putString("lastList", list == null ? "" : list).apply();
    }
    public String lastUrl() { return progress().getString("lastUrl", null); }
    public String lastTitle() { return progress().getString("lastTitle", null); }
    public String lastList() { return progress().getString("lastList", ""); }

    /** Adds or updates an entry: newest first, kept for 30 days. */
    public synchronized void addHistory(String url, String title, boolean heard) {
        JSONArray out = new JSONArray();
        long now = System.currentTimeMillis();
        try {
            boolean wasHeard = false;
            JSONArray a = new JSONArray(progress().getString("history", "[]"));
            for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).optString("u").equals(url)) wasHeard = a.getJSONObject(i).optBoolean("h");
            out.put(new JSONObject().put("t", title).put("u", url).put("w", now).put("h", heard || wasHeard));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.optString("u").equals(url) || now - o.optLong("w") > 30L * 86_400_000L) continue;
                out.put(o);
            }
        } catch (Exception ignored) {}
        progress().edit().putString("history", out.toString()).apply();
    }

    public static final class Played {
        public final String title, url; public final long when; public final boolean heard;
        Played(String t, String u, long w, boolean h) { title = t; url = u; when = w; heard = h; }
    }

    /** What was played in the last 7 days, newest first. */
    public List<Played> history() { return history(7); }

    /** What was played in the last few days (kept for 30), newest first. */
    public synchronized List<Played> history(int days) {
        List<Played> out = new ArrayList<>();
        long since = System.currentTimeMillis() - days * 86_400_000L;
        try {
            JSONArray a = new JSONArray(progress().getString("history", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.optLong("w") >= since && !gone(o.optString("u"))) out.add(new Played(o.optString("t"), o.optString("u"), o.optLong("w"), o.optBoolean("h")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** "12 min", "12 min · 4 min left", "12 min · heard", or "" when unknown. */
    public String status(String url) {
        long d = duration(url), p = position(url);
        String len = d > 0 ? Math.max(1, Math.round(d / 60000.0)) + " min" : "";
        String extra = heard(url) ? "heard"
                : (p > 5000 && d > 0) ? Math.max(1, Math.round((d - p) / 60000.0)) + " min left"
                : p > 5000 ? "started" : "";
        if (len.isEmpty()) return extra;
        return extra.isEmpty() ? len : len + " · " + extra;
    }

    // ---------- Section feeds (RSS) ----------

    /** Blocking: call off the main thread. */
    private static final String[] POPULAR = {
            "https://rss.nytimes.com/services/xml/rss/nyt/MostViewed.xml",
            "https://rss.nytimes.com/services/xml/rss/nyt/MostShared.xml",
            "https://rss.nytimes.com/services/xml/rss/nyt/MostEmailed.xml",
    };
    private volatile List<Article> top5;
    private volatile long top5Time;

    /** Blocking. The five most viewed NYT articles that have read-aloud audio (refreshed hourly). */
    private final Object searchLock = new Object();
    private volatile boolean searching = false;

    public boolean isSearching() { return searching; }
    /** True while Most read (not a topic) is being searched. */
    public boolean isSearchingTop() { return searching && searchingTopic == null && !searchingAuthors && !searchingKeyword; }

    /** True if the article page was read and has no audio file (as opposed to: could not be reached). */
    public boolean knownNoAudio(String url) { return NONE.equals(audioCache.get(url)); }

    /** The last Top 5 found (kept across restarts). Never searches; use searchPopular() for that. */
    public synchronized List<Article> top5() {
        if (top5 == null) {
            top5 = new ArrayList<>();
            try {
                JSONArray a = new JSONArray(prefs.getString("top5", "[]"));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    top5.add(new Article(o.optString("t"), o.optString("u"), "Popular"));
                    known(o.optString("u"), o.optString("a"));
                }
            } catch (Exception ignored) {}
            top5Time = prefs.getLong("top5Time", 0);
        }
        return visible(top5); // a copy without hidden ones: callers may add to it (the car queue does)
    }

    public long top5Time() { top5(); return top5Time; }
    /** When Most read was last searched, found anything or not, and why nothing changed ("" if it did). */
    public long top5Checked() { return prefs.getLong("top5Checked", 0); }
    public String top5Why() { return prefs.getString("top5Why", ""); }

    /**
     * Blocking, call off the main thread. Searches the most read NYT articles for ones with
     * read-aloud audio and keeps the first five. Pages are checked slowly, one at a time.
     */
    /** Whether the last Most read search got through (feeds read, not refused by the site). */
    public volatile boolean lastPopularOk = true;

    public List<Article> searchPopular() {
        synchronized (searchLock) {
            searching = true;
            try { return doSearch(); } finally { searching = false; }
        }
    }

    private List<Article> doSearch() {
        for (java.util.Map.Entry<String, String> e : audioCache.entrySet()) if (e.getValue().isEmpty()) audioCache.remove(e.getKey());
        log("Most read: searching…");
        List<Article> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int checked = 0, blocked = 0, failed = 0, mentions = 0, refusedInARow = 0;
        java.util.Map<Integer, Integer> codes = new java.util.TreeMap<>();
        for (String feed : POPULAR) {
            List<Article> items;
            try { items = parseRss(Vista.download(feed, 3_000_000)); noteAuthors(items); }
            catch (Exception e) { log("  feed failed: " + feed.replaceFirst(".*/", "") + " " + e.getMessage()); continue; }
            for (Article a : items) {
                if (out.size() >= 10 || checked >= 24 || refusedInARow >= 3) break;
                if (!seen.add(a.url) || gone(a.url)) continue;
                checked++;
                boolean cached = audioCache.containsKey(a.url);
                String audio = findAudio(a.url, false);
                if (audio != null) out.add(new Article(a.title, a.url, "Popular"));
                if (!cached) {
                    if (lastCode == 0) failed++;
                    else if (lastCode != 200) { blocked++; refusedInARow++; }
                    else refusedInARow = 0;
                    codes.merge(lastCode, 1, Integer::sum);
                    if (audio == null && lastCode == 200 && lastMentionsAudio) mentions++;
                    try { Thread.sleep(4000); } catch (InterruptedException ignored) {} // gentle: one page every few seconds
                }
            }
            if (out.size() >= 10) break;
        }
        lastPopularOk = checked > 0 && refusedInARow < 3;
        String why = !out.isEmpty() ? "" : checked == 0 ? (failed > 0 ? "no connection" : "the feeds could not be read")
                : blocked > 0 ? "the NYT site refused " + blocked + " of " + checked + " pages"
                : "no articles with audio among " + checked;
        prefs.edit().putLong("top5Checked", System.currentTimeMillis()).putString("top5Why", why).apply();
        log("Most read: checked " + checked + ", " + out.size() + " with audio. HTTP codes " + codes
                + (blocked > 0 ? ", " + blocked + " refused by the NYT site" + (refusedInARow >= 3 ? " (stopped after 3 refusals in a row)" : "") : "")
                + (failed > 0 ? ", " + failed + " no connection" : "")
                + (mentions > 0 ? ", " + mentions + " mention audio without a file link" : ""));
        if (!out.isEmpty() || top5().isEmpty()) {
            top5 = out;
            top5Time = System.currentTimeMillis();
            JSONArray a = new JSONArray();
            try {
                for (Article x : out) {
                    String au = audioCache.get(x.url);
                    a.put(new JSONObject().put("t", x.title).put("u", x.url).put("a", au == null ? "" : au));
                }
            } catch (Exception ignored) {}
            prefs.edit().putString("top5", a.toString()).putLong("top5Time", top5Time).apply();
        }
        for (Article x : out) measure(x.url);
        return top5;
    }


    public boolean isSaved(String url) {
        for (Article a : saved()) if (a.url.equals(url)) return true;
        return false;
    }

    public List<Article> feed(String key) {
        for (String[] f : FEEDS) if (f[0].equals(key)) {
            try {
                return parseRss(Vista.download(f[2], 3_000_000));
            } catch (Exception e) {
                Log.w(TAG, "feed " + key, e);
                return new ArrayList<>();
            }
        }
        return new ArrayList<>();
    }

    /** Publication times read from the feeds, by url (kept per article by noteAuthors). */
    static final java.util.Map<String, Long> PUB = new java.util.concurrent.ConcurrentHashMap<>();

    /** When an article was published (from its feed), or 0 if not known yet. */
    public long published(String url) {
        Long t = PUB.get(url);
        return t != null ? t : progress().getLong("pub" + k(url), 0);
    }

    /** The article's photo (og:image of its page), or null. */
    public String image(String url) {
        String s = progress().getString("img" + k(url), null);
        return s != null ? s : IMGS.get(url);
    }

    /** Photos named in the feeds (media:content), by url; the article page's own og:image wins. */
    static final java.util.Map<String, String> IMGS = new java.util.concurrent.ConcurrentHashMap<>();

    static List<Article> parseRss(byte[] xml) throws Exception {
        List<Article> out = new ArrayList<>();
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new ByteArrayInputStream(xml), null);
        String title = null, link = null, tag = null, creator = null, desc = null, pub = null, img = null;
        boolean inItem = false;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                tag = p.getName();
                if ("item".equals(tag)) { inItem = true; title = null; link = null; creator = null; desc = null; pub = null; img = null; }
                else if (inItem && "media:content".equals(tag) && img == null) {
                    String u = p.getAttributeValue(null, "url");
                    if (u != null && u.startsWith("https://")) img = u;
                }
            } else if (ev == XmlPullParser.TEXT && inItem && tag != null) {
                if ("title".equals(tag)) title = (title == null ? "" : title) + p.getText();
                else if ("link".equals(tag)) link = (link == null ? "" : link) + p.getText();
                else if ("description".equals(tag)) desc = (desc == null ? "" : desc) + p.getText();
                else if ("pubDate".equals(tag)) pub = (pub == null ? "" : pub) + p.getText();
                else if ("dc:creator".equals(tag) || "creator".equals(tag)) creator = (creator == null ? "" : creator) + p.getText();
            } else if (ev == XmlPullParser.END_TAG) {
                if ("item".equals(p.getName())) {
                    inItem = false;
                    String u = findUrl(link);
                    if (u != null && pub != null) {
                        try { PUB.put(u, new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).parse(pub.trim()).getTime()); }
                        catch (Exception ignored) {}
                    }
                    if (u != null && img != null) IMGS.put(u, img);
                    if (u != null && title != null && out.size() < 40)
                        out.add(new Article(title.trim(), u, null, creator == null ? null : creator.trim(), desc));
                }
                tag = null;
            }
        }
        return out;
    }

    // ---------- Opening in the NYT app ----------

    public boolean canDrawOverlays() {
        return Settings.canDrawOverlays(ctx);
    }

    /**
     * Opens an article without audio in the NYT app. From the car NYT Player is in the background,
     * which Android only allows with "Display over other apps" (a 1-pixel overlay is shown briefly).
     */
    public void openInNytApp(String url, String title) {
        log("Open: " + title);
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setPackage(NYT_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        View overlay = null;
        if (Build.VERSION.SDK_INT >= 35 && canDrawOverlays()) overlay = showTinyOverlay();
        try {
            ctx.startActivity(i);
            log("  asked Android to open the NYT app" + (canDrawOverlays() ? "" : " (no 'Display over other apps' permission: may be blocked)"));
        } catch (Exception e) {
            log("  could not open NYT app: " + e.getClass().getSimpleName() + " " + e.getMessage());
            try {
                ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                log("  opened the link without naming the NYT app instead");
            } catch (Exception e2) {
                log("  that failed too: " + e2.getMessage());
            }
        }
        final View ov = overlay;
        if (ov != null) main.postDelayed(() -> removeOverlay(ov), 3000);
    }

    private View showTinyOverlay() {
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            View v = new View(ctx);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            wm.addView(v, lp);
            return v;
        } catch (Exception e) {
            log("  overlay failed: " + e.getMessage());
            return null;
        }
    }

    private void removeOverlay(View v) {
        try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).removeView(v); } catch (Exception ignored) {}
    }

    // ---------- Finding the article's own audio file ----------

    private static final Pattern AUDIO = Pattern.compile(
            "https?:(?://|\\\\/\\\\/)[^\"'\\s<>]+?\\.(?:mp3|m4a|aac)(?:\\?[^\"'\\s<>]*)?", Pattern.CASE_INSENSITIVE);

    /** Audio file links in an article page (JSON-escaped slashes are unescaped). Best guess first. */
    static List<String> audioLinks(String html) {
        String h = html.replace("\\u002F", "/").replace("\\/", "/");
        List<String> out = new ArrayList<>();
        Matcher m = AUDIO.matcher(h);
        while (m.find()) {
            String u = m.group().replace("&amp;", "&");
            if (!out.contains(u)) out.add(u);
        }
        // Prefer NYT-hosted narration over ads or podcasts elsewhere.
        out.sort((x, y) -> Integer.compare(rank(x), rank(y)));
        return out;
    }

    private static int rank(String u) {
        String l = u.toLowerCase(Locale.US);
        if (l.contains("nyt.com") || l.contains("nytimes.com")) return l.contains("audio") || l.contains("narrat") ? 0 : 1;
        return 2;
    }

    /** Blocking. Downloads the article page and returns its audio file, or null. Logs what it saw. */
    public String findAudio(String url) { return findAudio(url, true); }

    /** Audio links found earlier, so a second play (or the Top 5 list) needs no new page download. */
    private final java.util.Map<String, String> audioCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final String NONE = "";
    private final java.util.Set<String> bad = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** An audio link kept with a list. */
    private void known(String url, String audio) {
        if (!audio.isEmpty() && !bad.contains(audio)) audioCache.putIfAbsent(url, audio);
    }

    /** This link or saved file didn't play: forget it, so the next try reads the article page again. */
    void badAudio(String url, String audio) {
        if (audio.startsWith("http")) { bad.add(audio); audioCache.remove(url); }
        else Offline.delete(ctx, url);
    }

    private volatile int lastCode;              // HTTP status of the last page check (0 = no connection)
    private volatile boolean lastMentionsAudio; // the page talks about audio


    public String findAudio(String url, boolean verbose) {
        lastCode = 0;
        lastMentionsAudio = false;
        String cached = audioCache.get(url);
        if (cached != null) {
            if (verbose) log(cached.isEmpty() ? "  (checked before: no audio)" : "  audio (found before): " + cached);
            return cached.isEmpty() ? null : cached;
        }
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            int code = c.getResponseCode();
            byte[] body;
            try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while (in != null && (n = in.read(buf)) > 0 && bo.size() < 6_000_000) bo.write(buf, 0, n);
                body = bo.toByteArray();
            }
            String html = new String(body, "UTF-8");
            List<String> links = audioLinks(html);
            lastCode = code;
            lastMentionsAudio = html.contains("\"audio") || html.contains("Listen to") || html.contains("listen to this article");
            if (code == 200) { audioCache.put(url, links.isEmpty() ? NONE : links.get(0)); readAbout(url, html); }
            if (!verbose) return links.isEmpty() ? null : links.get(0);
            log("  article page: HTTP " + code + ", " + (body.length / 1024) + " KB, "
                    + links.size() + " audio link" + (links.size() == 1 ? "" : "s")
                    + (lastMentionsAudio ? ", page mentions audio" : ""));
            for (int i = 0; i < Math.min(3, links.size()); i++) log("    " + links.get(i));
            return links.isEmpty() ? null : links.get(0);
        } catch (Exception e) {
            if (verbose) log("  article page failed: " + e.getClass().getSimpleName() + " " + e.getMessage());
            return null;
        }
    }

    // ---------- Diagnostics shown on the phone ----------

    public synchronized void log(String s) {
        Log.i(TAG, s);
        log.add(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " " + s);
        while (log.size() > 60) log.remove(0);
        for (Runnable r : logListeners) main.post(r);
    }

    public synchronized String logText() {
        StringBuilder b = new StringBuilder();
        for (int i = log.size() - 1; i >= 0; i--) b.append(log.get(i)).append('\n');
        return b.toString();
    }

    public void addLogListener(Runnable r) { logListeners.addIfAbsent(r); }
    public void removeLogListener(Runnable r) { logListeners.remove(r); }
}
