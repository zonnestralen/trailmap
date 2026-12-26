package io.github.zonnestralen.keuringsdienst;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Reads NPO Start's public answers. No Android classes, so test/LogicTest.java can run it on a computer. */
final class Logic {
    private Logic() { }

    static final String API = "https://npo.nl/start/api/domain/";
    /** Episodes kept per show, and how many seasons may be read to get there. */
    static final int KEEP = 20, SEASONS = 3;
    private static final long DAY = 86400;

    interface Http { String get(String url) throws Exception; }

    /** Android's optString turns a JSON null into the text "null". */
    static String str(JSONObject o, String key) { return o == null || o.isNull(key) ? "" : o.optString(key); }
    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }

    /** The newest episodes of a show that can be watched now, newest first. Every kind of show answers to "timebound_series", and then lists its newest season first. */
    static JSONArray show(Http h, String slug, long now, boolean plus) throws Exception {
        JSONArray seasons = new JSONArray(h.get(API + "series-seasons?includePremiumContent=true&slug=" + enc(slug) + "&type=timebound_series"));
        List<JSONObject> all = new ArrayList<>();
        Set<String> had = new HashSet<>();
        for (int i = 0, read = 0; i < seasons.length() && read < SEASONS && all.size() < KEEP; i++) {
            JSONObject s = seasons.getJSONObject(i);
            if (!str(s, "seasonKey").matches("\\d+")) continue;
            read++;
            JSONArray list = new JSONArray(h.get(API + "programs-by-season?guid=" + enc(str(s, "guid")) + "&type=timebound_series"));
            for (int j = 0; j < list.length(); j++) {
                JSONObject e = episode(list.getJSONObject(j), season(s), now, plus);
                if (e != null && had.add(e.getString("slug"))) all.add(e);
            }
        }
        Collections.sort(all, (a, b) -> Long.compare(b.optLong("date"), a.optLong("date")));
        JSONArray out = new JSONArray();
        for (JSONObject e : all.subList(0, Math.min(KEEP, all.size()))) out.put(e);
        return out;
    }

    /** "Seizoen 28", or what NPO calls it: some shows count in years. */
    static String season(JSONObject s) {
        String label = str(s, "label").trim();
        return label.isEmpty() ? "Seizoen " + str(s, "seasonKey") : label.matches("\\d+") ? "Seizoen " + label : label;
    }

    /** One episode as the screen needs it, or null when it can't be watched now. */
    static JSONObject episode(JSONObject p, String season, long now, boolean plus) throws Exception {
        boolean free = false, paid = false;
        long freeFrom = 0, since = 0;
        JSONArray rules = p.optJSONArray("restrictions");
        for (int i = 0; rules != null && i < rules.length(); i++) {
            JSONObject r = rules.getJSONObject(i), a = r.optJSONObject("available");
            if (r.has("isStreamReady") && !r.isNull("isStreamReady") && !r.optBoolean("isStreamReady")) continue;
            long from = a == null || a.isNull("from") ? 0 : a.optLong("from"), till = a == null || a.isNull("till") ? Long.MAX_VALUE : a.optLong("till");
            boolean open = from <= now && till > now, isFree = str(r, "subscriptionType").equals("free");
            if (isFree && open) free = true;
            if (isFree && from > now) freeFrom = from;
            if (!isFree && open) paid = true;
            if (open && (since == 0 || from < since)) since = from;
        }
        String slug = str(p, "slug");
        if (slug.isEmpty() || !free && !(paid && plus)) return null;
        long date = p.isNull("firstBroadcastDate") ? 0 : p.optLong("firstBroadcastDate");
        if (date == 0) date = p.isNull("publishedDateTime") ? 0 : p.optLong("publishedDateTime");
        if (date == 0 || date > now + 2 * DAY && since > 0) date = since; // NPO sometimes has no date, or one years ahead
        JSONObject syn = p.optJSONObject("synopsis"), first = null;
        String text = str(syn, "short");
        if (text.isEmpty()) text = str(syn, "long");
        if (text.isEmpty()) text = str(syn, "brief");
        JSONArray pics = p.optJSONArray("images");
        for (int i = 0; pics != null && i < pics.length(); i++) if (first == null || str(pics.getJSONObject(i), "role").equals("default")) first = pics.getJSONObject(i);
        return new JSONObject().put("slug", slug).put("title", str(p, "title")).put("season", season).put("nr", str(p, "programKey")).put("date", date)
                .put("min", Math.round(p.optInt("durationInSeconds") / 60.0)).put("text", text).put("img", str(first, "url")).put("plus", !free).put("freeFrom", free ? 0 : freeFrom);
    }

    /** Shows whose name fits the search. */
    static JSONArray search(Http h, String words) throws Exception {
        JSONObject r = new JSONObject(h.get(API + "search-collection-items?searchQuery=" + enc(words) + "&searchType=series&subscriptionType=free"));
        JSONArray items = r.optJSONArray("items"), out = new JSONArray();
        for (int i = 0; items != null && i < items.length() && out.length() < 12; i++) {
            JSONObject s = items.getJSONObject(i);
            if (str(s, "slug").isEmpty()) continue;
            JSONArray pics = s.optJSONArray("images");
            String img = "";
            for (int j = 0; pics != null && j < pics.length(); j++) if (img.isEmpty() || str(pics.getJSONObject(j), "role").equals("collection_item")) img = str(pics.getJSONObject(j), "url");
            out.put(new JSONObject().put("slug", str(s, "slug")).put("name", str(s, "title")).put("img", img).put("daily", str(s, "type").equals("timebound_daily")));
        }
        return out;
    }

    /** Episodes that were not there before. Something older than two months that comes back is no news. */
    static List<JSONObject> fresh(JSONArray eps, Set<String> known, long now) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < eps.length(); i++) {
            JSONObject e = eps.getJSONObject(i);
            if (!known.contains(e.getString("slug")) && e.optLong("date") > now - 60 * DAY) out.add(e);
        }
        return out;
    }

    /** "Fazant", or "3 nieuwe afleveringen: Fazant, Mega eieren en Cashew" */
    static String news(List<JSONObject> fresh) {
        if (fresh.size() == 1) return "Nieuwe aflevering: " + str(fresh.get(0), "title");
        StringBuilder b = new StringBuilder(fresh.size() + " nieuwe afleveringen: ");
        int n = Math.min(3, fresh.size());
        for (int i = 0; i < n; i++) b.append(i == 0 ? "" : i == n - 1 && n == fresh.size() ? " en " : ", ").append(str(fresh.get(i), "title"));
        return b.append(n < fresh.size() ? " en meer" : "").toString();
    }
}
