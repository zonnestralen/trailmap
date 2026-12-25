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
import java.util.HashSet;
import java.util.Set;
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
        for (String keep : new String[]{"events", "sites"}) if (old.has(keep)) now.put(keep, old.get(keep)); // the parties elsewhere have their own moment
        Logic.keepStarts(old, now, breaks);
        JSONArray found = Logic.changes(old, now, stars(c), today), all = news(c), keep = new JSONArray();
        for (int i = 0; i < found.length(); i++) keep.put(found.getJSONObject(i).put("at", today.toString()));
        for (int i = 0; i < all.length() && keep.length() < 12; i++) keep.put(all.getJSONObject(i));
        prefs(c).edit().putString("data", now.toString()).putString("news", keep.toString()).apply();
        Alerts.schedule(c);
        return found;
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

    private static String http(String url, String form) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "Dansrooster (Android)");
        try {
            if (form != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                h.setRequestProperty("X-Requested-With", "XMLHttpRequest");
                try (OutputStream o = h.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
            }
            if (h.getResponseCode() != 200) throw new Exception("The school's timetable answered " + h.getResponseCode() + ".");
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { h.disconnect(); }
    }
}
