package io.github.zonnestralen.keuringsdienst;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;

/** What the app keeps on the phone, and getting the newest episodes. The screen and the background check share it. */
final class Store {
    private Store() { }

    /** on = its episodes are in the list, tell = a notification when there is a new one */
    private static final String SHOWS = "[{\"slug\":\"keuringsdienst-van-waarde\",\"name\":\"Keuringsdienst van Waarde\",\"on\":true,\"tell\":true},{\"slug\":\"dirty-tony\",\"name\":\"Dirty Tony\",\"on\":true,\"tell\":true}]";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("npofav", Context.MODE_PRIVATE); }
    static JSONArray shows(Context c) throws Exception { return new JSONArray(prefs(c).getString("shows", SHOWS)); }
    static JSONObject eps(Context c) throws Exception { return new JSONObject(prefs(c).getString("eps", "{}")); }
    static JSONObject known(Context c) throws Exception { return new JSONObject(prefs(c).getString("known", "{}")); }
    static boolean plus(Context c) { return prefs(c).getBoolean("plus", true); }

    static synchronized void setShows(Context c, JSONArray shows) throws Exception {
        Set<String> keep = new HashSet<>();
        for (int i = 0; i < shows.length(); i++) keep.add(shows.getJSONObject(i).getString("slug"));
        prefs(c).edit().putString("shows", shows.toString()).putString("eps", only(eps(c), keep).toString()).putString("known", only(known(c), keep).toString()).apply();
    }

    private static JSONObject only(JSONObject o, Set<String> keys) throws Exception {
        JSONObject r = new JSONObject();
        for (String k : keys) if (o.has(k)) r.put(k, o.get(k));
        return r;
    }

    /** A show and what is new in it. */
    static final class News {
        final String slug, name;
        final List<JSONObject> eps;
        News(String slug, String name, List<JSONObject> eps) { this.slug = slug; this.name = name; this.eps = eps; }
    }

    /**
     * Gets the episodes of the shows in the list, or of one show. A show that fails keeps the episodes it had and
     * is named in failed; only when all of them fail is it an error. Returns what a notification was asked for.
     */
    static List<News> refresh(Context c, String one, List<String> failed) throws Exception {
        final long now = System.currentTimeMillis() / 1000;
        final boolean plus = plus(c);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Map<JSONObject, Future<JSONArray>> jobs = new LinkedHashMap<>();
        Map<JSONObject, JSONArray> got = new LinkedHashMap<>();
        Exception why = null;
        try {
            JSONArray shows = shows(c);
            for (int i = 0; i < shows.length(); i++) {
                JSONObject s = shows.getJSONObject(i);
                String slug = s.getString("slug");
                if (one.isEmpty() ? s.optBoolean("on") : one.equals(slug)) jobs.put(s, pool.submit(() -> Logic.show(Store::get, slug, now, plus)));
            }
            for (Map.Entry<JSONObject, Future<JSONArray>> j : jobs.entrySet()) try { got.put(j.getKey(), j.getValue().get()); } catch (java.util.concurrent.ExecutionException e) {
                failed.add(j.getKey().getString("name"));
                why = e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
            }
        } finally { pool.shutdownNow(); }
        if (got.isEmpty() && why != null) throw why;
        return keep(c, got, now, one.isEmpty() && failed.isEmpty(), plus);
    }

    private static synchronized List<News> keep(Context c, Map<JSONObject, JSONArray> got, long now, boolean complete, boolean plus) throws Exception {
        List<News> news = new ArrayList<>();
        JSONObject eps = eps(c), known = known(c);
        Map<String, JSONObject> still = new LinkedHashMap<>(); // a show can be removed or switched while this ran
        JSONArray shows = shows(c);
        for (int i = 0; i < shows.length(); i++) still.put(shows.getJSONObject(i).getString("slug"), shows.getJSONObject(i));
        for (Map.Entry<JSONObject, JSONArray> g : got.entrySet()) {
            String slug = g.getKey().getString("slug");
            JSONObject s = still.get(slug);
            if (s == null) continue;
            if (plus == plus(c)) eps.put(slug, g.getValue());
            JSONArray was = known.optJSONArray(slug), is = new JSONArray();
            Set<String> had = new HashSet<>();
            for (int i = 0; was != null && i < was.length(); i++) had.add(was.getString(i));
            List<JSONObject> fresh = Logic.fresh(g.getValue(), had, now);
            if (was != null && !fresh.isEmpty() && s.optBoolean("on") && s.optBoolean("tell")) news.add(new News(slug, s.getString("name"), fresh));
            for (int i = 0; i < g.getValue().length(); i++) { String e = g.getValue().getJSONObject(i).getString("slug"); is.put(e); had.remove(e); }
            for (int i = 0; was != null && i < was.length() && is.length() < 200; i++) if (had.contains(was.getString(i))) is.put(was.getString(i));
            known.put(slug, is);
        }
        SharedPreferences.Editor e = prefs(c).edit().putString("eps", eps.toString()).putString("known", known.toString());
        if (complete) e.putLong("got", now * 1000);
        e.apply();
        return news;
    }

    static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) NPO-FAV/1.0");
        try {
            if (h.getResponseCode() != 200) throw new IllegalStateException("NPO antwoordde " + h.getResponseCode() + ".");
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { h.disconnect(); }
    }

    static String say(Exception e) {
        return e instanceof IOException ? "Geen verbinding met NPO." : e instanceof IllegalStateException ? e.getMessage() : "NPO gaf een antwoord dat de app niet kent.";
    }
}
