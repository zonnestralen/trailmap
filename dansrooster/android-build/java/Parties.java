package io.github.zonnestralen.dansrooster;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Salsa parties of other organisers in the region: which ones count, where they are, and how they are kept.
 * A party has the same fields as a party in the school's timetable, so stars, reminders and the calendar work for both.
 * No Android classes, so test/PartiesTest.java runs it on its own.
 */
final class Parties {
    private Parties() { }

    private static final String[][] REGIONS = {
            {"leiden", "leiden", "leiderdorp", "oegstgeest", "voorschoten", "zoeterwoude", "katwijk", "rijnsburg", "valkenburg", "noordwijk", "noordwijkerhout", "de zilk", "lisse", "sassenheim", "warmond", "voorhout", "hillegom"},
            {"denhaag", "den haag", "the hague", "'s-gravenhage", "scheveningen", "kijkduin", "loosduinen"},
            {"alphen", "alphen aan den rijn", "alphen a/d rijn", "alphen"}};

    /** leiden, denhaag, alphen, or empty for a town outside the region. */
    static String region(String city) {
        String c = city.trim().toLowerCase(Locale.ROOT).replace('’', '\'');
        for (String[] r : REGIONS) for (int i = 1; i < r.length; i++) if (r[i].equals(c)) return r[0];
        return "";
    }

    /** "salsa" when salsa is named, "latin" when only Latin is, and empty for what is not a salsa party: lessons, and evenings with only bachata or kizomba. */
    static String music(String title, String about) {
        String t = title.toLowerCase(Locale.ROOT), all = t + " " + about.toLowerCase(Locale.ROOT);
        boolean party = t.matches(".*(party|feest|night|social|matinee|avond|sunday|friday|fiesta).*");
        if (t.matches(".*(proefles|trial|open dag|cursus|course|bootcamp|rooster|timetable|break|vakantie).*") || !party && t.matches(".*(workshop|\\bles(sen)?\\b|\\bclass(es)?\\b).*")) return "";
        if (all.matches("(?s).*(salsa|rueda|timba|\\bsbk\\b).*")) return "salsa";
        if (t.matches(".*(bachata|kizomba).*")) return "";
        return all.matches("(?s).*(latin|macumba).*") ? "latin" : "";
    }

    static boolean cancelled(String text) { return text.toLowerCase(Locale.ROOT).matches("(?s).*(geannuleerd|afgelast|cancelled|canceled|gaat niet door).*"); }

    /** One party on one date. end, price and url may be empty. */
    static JSONObject party(String site, String title, LocalDate date, String time, String end, String by, String place, String street, String city, String price, String music, String url) throws JSONException {
        String day = date.toString();
        return new JSONObject().put("id", site + "-" + day + "-" + time.replace(":", "")).put("site", site).put("kind", "party").put("away", true).put("title", title).put("raw", title)
                .put("day", date.getDayOfWeek().getValue()).put("start", day).put("dates", new JSONArray().put(day)).put("time", time).put("end", end).put("count", 1).put("single", true)
                .put("who", by).put("room", place).put("city", city).put("region", region(city)).put("where", (street.isEmpty() ? place : street) + ", " + city)
                .put("price", price).put("ticket", "").put("music", music).put("url", url).put("cancelled", cancelled(title)).put("full", false).put("period", "");
    }

    /** What one site shows now replaces what it showed before. Without an answer (now is null) its saved parties stay. */
    static JSONArray merge(JSONArray old, String site, List<JSONObject> now, LocalDate today) throws JSONException {
        List<JSONObject> all = new ArrayList<>();
        for (int i = 0; i < old.length(); i++) if (now == null || !old.getJSONObject(i).getString("site").equals(site)) all.add(old.getJSONObject(i));
        if (now != null) all.addAll(now);
        all.sort((a, b) -> (a.optString("start") + a.optString("time") + a.optString("id")).compareTo(b.optString("start") + b.optString("time") + b.optString("id")));
        JSONArray out = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (JSONObject p : all) {
            if (p.getString("start").compareTo(today.toString()) < 0 || p.getString("region").isEmpty() || p.getString("music").isEmpty()) continue;
            if (p.getString("where").toLowerCase(Locale.ROOT).contains("rietschans")) continue; // Dos Bailadores is in the timetable already
            String same = p.getString("start") + p.getString("city") + p.getString("room").toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
            if (seen.add(p.getString("id")) & seen.add(same + p.getString("time"))) out.put(p); // two organisers can announce one party
        }
        return out;
    }
}
