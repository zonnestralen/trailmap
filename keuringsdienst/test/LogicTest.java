package io.github.zonnestralen.keuringsdienst;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run without arguments for the fixed cases, with --live SLUG... for NPO itself (prints what the screen gets). */
public class LogicTest {
    static int bad = 0;
    static void is(String what, Object got, Object want) { boolean ok = String.valueOf(got).equals(String.valueOf(want)); if (!ok) bad++; System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": " + got + ", not " + want)); }

    static final long NOW = 1_798_000_000L, DAY = 86400;
    static String rule(String type, long from, long till) { return "{\"subscriptionType\":\"" + type + "\",\"isStreamReady\":true,\"available\":{\"from\":" + from + ",\"till\":" + till + "}}"; }
    static JSONObject prog(String slug, String date, String... rules) {
        return new JSONObject("{\"slug\":\"" + slug + "\",\"title\":\"T " + slug + "\",\"programKey\":\"4\",\"firstBroadcastDate\":" + date + ",\"publishedDateTime\":" + date + ",\"durationInSeconds\":1570,\"synopsis\":{\"short\":null,\"long\":\"Lang\"},\"images\":[{\"role\":\"x\",\"url\":\"https://a/x\"},{\"role\":\"default\",\"url\":\"https://a/d\"}],\"restrictions\":[" + String.join(",", rules) + "]}");
    }
    static JSONObject ep(JSONObject p, boolean plus) throws Exception { return Logic.episode(p, "Seizoen 1", NOW, plus); }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) { live(a); return; }
        long past = NOW - DAY, later = NOW + 5 * DAY, end = NOW + 99 * DAY;
        JSONObject e = ep(prog("a", "" + past, rule("free", past, end), rule("premium", past, end)), true);
        is("free", e.getBoolean("plus"), false); is("minutes", e.get("min"), 26); is("picture", e.get("img"), "https://a/d"); is("a null text falls through", e.get("text"), "Lang");
        e = ep(prog("a", "" + past, rule("free", later, end), rule("premium", past, end)), true);
        is("first on Plus", e.getBoolean("plus"), true); is("free later", e.getLong("freeFrom"), later);
        is("Plus switched off", ep(prog("a", "" + past, rule("free", later, end), rule("premium", past, end)), false), null);
        is("not yet out", ep(prog("a", "" + later, rule("free", later, end)), true), null);
        is("gone", ep(prog("a", "" + past, rule("free", past - DAY, past)), true), null);
        is("without a date: when it came online", ep(prog("a", "null", rule("free", past, end)), true).getLong("date"), past);
        is("a date years ahead: when it came online", ep(prog("a", "" + (NOW + 900 * DAY), rule("free", past, end)), true).getLong("date"), past);
        is("season without a name", Logic.season(new JSONObject("{\"seasonKey\":\"28\",\"label\":null}")), "Seizoen 28");
        is("season as a year", Logic.season(new JSONObject("{\"seasonKey\":\"12\",\"label\":\"2026\"}")), "Seizoen 2026");
        is("season with a name", Logic.season(new JSONObject("{\"seasonKey\":\"14\",\"label\":\"Seizoen 13 - Europa\"}")), "Seizoen 13 - Europa");

        // a new season with one episode is filled up from the ones before, up to 20
        int[] calls = {0};
        Logic.Http h = url -> {
            calls[0]++;
            if (url.contains("series-seasons")) return "[{\"guid\":\"g3\",\"seasonKey\":\"3\"},{\"guid\":\"x\",\"seasonKey\":\"extra\"},{\"guid\":\"g2\",\"seasonKey\":\"2\"},{\"guid\":\"g1\",\"seasonKey\":\"1\"}]";
            JSONArray l = new JSONArray(); int s = url.contains("g3") ? 3 : url.contains("g2") ? 2 : 1;
            for (int i = 0; i < (s == 3 ? 1 : 25); i++) l.put(prog("s" + s + "e" + i, "" + (NOW - (4 - s) * 100 * DAY + i * DAY), rule("free", past - 999 * DAY, end)));
            return l.toString();
        };
        JSONArray l = Logic.show(h, "x y", NOW, true);
        is("20 episodes", l.length(), 20); is("newest first", l.getJSONObject(0).get("slug"), "s3e0"); is("then the season before", l.getJSONObject(1).get("slug"), "s2e24"); is("no more read than needed", calls[0], 3);

        List<JSONObject> f = Logic.fresh(new JSONArray(Arrays.asList(new JSONObject("{\"slug\":\"n\",\"title\":\"Nieuw\",\"date\":" + past + "}"), new JSONObject("{\"slug\":\"k\",\"title\":\"Bekend\",\"date\":" + past + "}"), new JSONObject("{\"slug\":\"o\",\"title\":\"Oud\",\"date\":" + (NOW - 90 * DAY) + "}"))), new HashSet<>(Arrays.asList("k")), NOW);
        is("only what is new and recent", f.size(), 1); is("notification", Logic.news(f), "Nieuwe aflevering: Nieuw");
        JSONObject t = f.get(0);
        is("notification for three", Logic.news(Arrays.asList(t, t, t)), "3 nieuwe afleveringen: Nieuw, Nieuw en Nieuw"); is("notification for five", Logic.news(Arrays.asList(t, t, t, t, t)), "5 nieuwe afleveringen: Nieuw, Nieuw, Nieuw en meer");
        System.out.println(bad == 0 ? "all passed" : bad + " failed"); System.exit(bad == 0 ? 0 : 1);
    }

    static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(); c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) NPO-FAV/1.0");
        if (c.getResponseCode() != 200) throw new Exception(url + " " + c.getResponseCode());
        return new String(c.getInputStream().readAllBytes(), "UTF-8");
    }
    static void live(String[] a) throws Exception {
        JSONObject o = new JSONObject(), eps = new JSONObject();
        for (int i = 1; i < a.length; i++) { JSONArray l = Logic.show(LogicTest::get, a[i], System.currentTimeMillis() / 1000, true); if (l.length() == 0) throw new Exception("no episodes of " + a[i]); eps.put(a[i], l); }
        JSONArray s = Logic.search(LogicTest::get, "zembla"); if (s.length() == 0) throw new Exception("search finds nothing");
        System.out.println(o.put("eps", eps).put("search", s));
    }
}
