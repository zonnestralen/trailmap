package io.github.zonnestralen.dansrooster;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** What the app keeps on the phone, and getting the newest timetable. The screen and the background check share it. */
final class Store {
    private Store() { }

    static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");
    static final String SITE = "https://widget.danceadmin.com", TIMETABLE = SITE + "/widget/class-schedule/dosbailadores/", INFO = SITE + "/frontend/widgets/class-schedule/ajax/get_lesson_info.php", PAGE = "https://dosbailadores.nl/lesrooster/";
    /** The break as announced in December 2026, until the school's page has been read once. */
    private static final String BREAKS = "[[\"2027-02-22\",\"2027-02-26\"]]", CFG = "{\"stars\":[],\"remind\":true,\"lead\":60,\"changes\":true,\"parties\":true}";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("dansrooster", Context.MODE_PRIVATE); }
    static JSONObject object(Context c, String key, String or) throws Exception { return new JSONObject(prefs(c).getString(key, or)); }
    static JSONObject cfg(Context c) throws Exception { return object(c, "cfg", CFG); }
    static JSONObject data(Context c) throws Exception { return object(c, "data", "{}"); }
    static JSONArray stars(Context c) throws Exception { JSONArray a = cfg(c).optJSONArray("stars"); return a == null ? new JSONArray() : a; }
    static JSONArray news(Context c) throws Exception { return new JSONArray(prefs(c).getString("news", "[]")); }

    static JSONObject lesson(Context c, String id) throws Exception {
        for (String part : new String[]{"lessons", "events"}) {
            JSONArray l = data(c).optJSONArray(part);
            if (l != null) for (int i = 0; i < l.length(); i++) if (l.getJSONObject(i).getString("id").equals(id)) return l.getJSONObject(i);
        }
        throw new Exception("This lesson is no longer on the timetable.");
    }

    /** Gets the timetable, keeps it, and returns what changed. Without a usable answer the saved timetable stays. */
    static synchronized JSONArray refresh(Context c) throws Exception {
        LocalDate today = LocalDate.now(ZONE);
        JSONObject old = data(c);
        JSONArray breaks = null;
        try { breaks = Logic.breaks(http(PAGE, null), today); } catch (Exception ignored) { } // only needed for the weeks without lessons
        if (breaks == null) breaks = old.optJSONArray("breaks");
        if (breaks == null) breaks = new JSONArray(BREAKS);

        JSONObject now = Logic.parse(http(TIMETABLE, null), breaks, today);
        if (now.getInt("all") == 0) throw new Exception("The timetable of the school looks different, so it could not be read.");
        JSONArray lessons = now.getJSONArray("lessons"), periods = now.getJSONArray("periods");
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < lessons.length(); i++) ids.add(lessons.getJSONObject(i).getString("id"));
        for (int p = 0; p < periods.length() && p < 4; p++) { // the page shows one season; ask for the others the way its own menu does
            String id = periods.getJSONObject(p).getString("id");
            if (id.equals(now.getString("period"))) continue;
            JSONObject more = Logic.parse(http(TIMETABLE, "period_filter=1&course_id=-1&style_id=-1&level_id=-1&teacher_id=-1&location_id=-1&city_title=&day_nr=-1&lang=nl&period_id=" + id), breaks, today);
            if (!more.getString("period").equals(id)) continue;
            for (int i = 0; i < more.getJSONArray("lessons").length(); i++) { JSONObject l = more.getJSONArray("lessons").getJSONObject(i); if (ids.add(l.getString("id"))) lessons.put(l); }
        }
        now.put("breaks", breaks).put("got", System.currentTimeMillis());
        for (String keep : new String[]{"events", "sites"}) if (data(c).has(keep)) now.put(keep, data(c).get(keep)); // the parties elsewhere have their own moment
        Logic.keepStarts(old, now, breaks);
        JSONArray found = Logic.changes(old, now, stars(c), today), all = news(c), keep = new JSONArray();
        for (int i = 0; i < found.length(); i++) keep.put(found.getJSONObject(i).put("at", today.toString()));
        for (int i = 0; i < all.length() && keep.length() < 12; i++) keep.put(all.getJSONObject(i));
        prefs(c).edit().putString("data", now.toString()).putString("news", keep.toString()).apply();
        Alerts.schedule(c);
        return found;
    }

    private static final long HALF_DAY = 10 * 3600_000L, HOUR = 3600_000L;

    /** Reads the organisers' pages that are due: each one about twice a day, and one that failed again after an hour. Returns what changed for starred parties. */
    static JSONArray parties(Context c) throws Exception {
        LocalDate today = LocalDate.now(ZONE);
        JSONObject data = data(c);
        JSONArray saved = data.optJSONArray("events") == null ? new JSONArray() : data.getJSONArray("events"), before = data.optJSONArray("sites") == null ? new JSONArray() : data.getJSONArray("sites"), sites = new JSONArray();
        long now = System.currentTimeMillis();
        String key = prefs(c).getString("sabaki", "");
        List<String[]> all0 = new ArrayList<>(Arrays.asList(Parties.SITES));
        if (!key.isEmpty()) all0.add(Parties.SABAKI);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Map<String, Future<List<JSONObject>>> busy = new HashMap<>();
        try {
            for (String[] s : all0) {
                JSONObject b = new JSONObject();
                for (int i = 0; i < before.length(); i++) if (before.getJSONObject(i).getString("key").equals(s[0])) b = before.getJSONObject(i);
                sites.put(new JSONObject().put("key", s[0]).put("name", s[1]).put("region", s[2]).put("ok", b.optLong("ok")).put("tried", b.optLong("tried")).put("failed", b.optBoolean("failed")));
                if (now - b.optLong("tried") > (b.optBoolean("failed") ? HOUR : HALF_DAY)) busy.put(s[0], pool.submit(() -> s == Parties.SABAKI ? Parties.sabaki(url -> http(url, null, key), today) : Parties.read(s[0], s[1], s[3], saved, url -> http(url, null), today)));
            }
            JSONArray all = Parties.merge(saved, "hand", Parties.byHand(today), today);
            if (key.isEmpty()) all = Parties.merge(all, "sabaki", new ArrayList<>(), today);
            for (int i = 0; i < sites.length(); i++) {
                JSONObject s = sites.getJSONObject(i);
                Future<List<JSONObject>> f = busy.get(s.getString("key"));
                if (f == null) continue;
                s.put("tried", now);
                try { all = Parties.merge(all, s.getString("key"), f.get(60, TimeUnit.SECONDS), today); s.put("ok", now).put("failed", false); } catch (Exception e) { s.put("failed", true).put("why", String.valueOf(e)); }
            }
            all = Parties.tidy(all, stars(c));
            synchronized (Store.class) { // the timetable may have been saved in the meantime
                JSONArray found = Parties.changes(saved, all, stars(c), today), keep = new JSONArray(), had = news(c);
                for (int i = 0; i < found.length(); i++) keep.put(found.getJSONObject(i).put("at", today.toString()));
                for (int i = 0; i < had.length() && keep.length() < 12; i++) keep.put(had.getJSONObject(i));
                prefs(c).edit().putString("data", data(c).put("events", all).put("sites", sites).toString()).putString("news", keep.toString()).apply();
                Alerts.schedule(c);
                return found;
            }
        } finally { pool.shutdownNow(); }
    }

    /** The school's own description of a lesson, and when the lesson ends. Uses the saved text without a connection. */
    static JSONObject info(Context c, String id) throws Exception {
        JSONObject l = lesson(c, id);
        String key = "info" + id, text = prefs(c).getString(key, null);
        try {
            text = Logic.text(new JSONObject(http(INFO, "lesson_id=" + URLEncoder.encode(id, "UTF-8") + "&token=dosbailadores&lang=nl")).optString("info"));
            prefs(c).edit().putString(key, text).apply();
        } catch (Exception e) { if (text == null) throw e; }
        return new JSONObject().put("text", text).put("end", Logic.end(l, text));
    }

    /** Keeps the key for Sabaki on this phone and reads its parties at once. An empty text takes the key away. */
    static void sabaki(Context c, String pasted) throws Exception {
        String key = Parties.key(pasted);
        if (key.isEmpty() && !pasted.trim().isEmpty()) throw new Exception("That does not look like a Sabaki link or key. It should contain sk_ followed by letters and numbers.");
        JSONObject data = data(c);
        JSONArray sites = data.optJSONArray("sites"), keep = new JSONArray();
        if (sites != null) for (int i = 0; i < sites.length(); i++) if (!sites.getJSONObject(i).getString("key").equals("sabaki")) keep.put(sites.getJSONObject(i));
        prefs(c).edit().putString("sabaki", key).putString("data", data.put("sites", keep).toString()).apply();
        parties(c);
        if (key.isEmpty()) return;
        sites = data(c).getJSONArray("sites");
        for (int i = 0; i < sites.length(); i++) {
            JSONObject s = sites.getJSONObject(i);
            if (!s.getString("key").equals("sabaki") || !s.optString("why").matches("(?s).*answered 40[13].*")) continue;
            prefs(c).edit().putString("sabaki", "").apply();
            parties(c);
            throw new Exception("Sabaki does not accept this key. Copy it again from sabaki.dance/developers.");
        }
    }

    private static String http(String url, String form) throws Exception { return http(url, form, ""); }

    private static String http(String url, String form, String key) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "Dansrooster (Android)");
        if (!key.isEmpty()) h.setRequestProperty("Authorization", "Bearer " + key);
        try {
            if (form != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                h.setRequestProperty("X-Requested-With", "XMLHttpRequest");
                try (OutputStream o = h.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
            }
            if (h.getResponseCode() != 200) throw new Exception("The site answered " + h.getResponseCode() + ".");
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { h.disconnect(); }
    }
}
