package io.github.zonnestralen.dansrooster;

import java.net.URLEncoder;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
        if (t.matches(".*(proefles|trial|open dag|cursus|course|bootcamp|rooster|timetable|break|vakantie).*") || !party && t.matches(".*(workshop|\\btry.?outs?\\b|\\bles(sen)?\\b|\\bclass(es)?\\b).*")) return "";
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
                .put("who", by).put("room", place).put("city", city).put("region", site.equals("bimhuis") ? site : region(city)).put("where", (street.isEmpty() ? place : street) + ", " + city)
                .put("price", price).put("ticket", "").put("music", music).put("url", url).put("cancelled", cancelled(title)).put("full", false).put("period", "");
    }

    /** What one site shows now replaces what it showed before. Without an answer (now is null) its saved parties stay. */
    static JSONArray merge(JSONArray old, String site, List<JSONObject> now, LocalDate today) throws JSONException {
        List<JSONObject> all = new ArrayList<>();
        for (int i = 0; i < old.length(); i++) if (now == null || !old.getJSONObject(i).getString("site").equals(site)) all.add(old.getJSONObject(i));
        if (now != null) all.addAll(now);
        all.sort((a, b) -> (a.optString("start") + a.optString("time") + a.optBoolean("sabaki") + a.optString("id")).compareTo(b.optString("start") + b.optString("time") + b.optBoolean("sabaki") + b.optString("id"))); // the organiser's own page goes first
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

    // ---------- the sites ----------
    /** Gets a page as text. */
    interface Get { String get(String url) throws Exception; }

    /** The organisers' own public pages. key, name, region, address. LatinWorld and BASH forbid automatic reading, and MingleMush, Amare and De Grote Markt refuse it, so they are not here. */
    static final String[][] SITES = {
            {"bodeguita", "La Bodeguita", "denhaag", "https://labodeguita.nl/events/"},
            {"elmonte", "El Monte Events", "denhaag", "https://el-monte-events.weticket.io/"},
            {"musicon", "Musicon", "denhaag", "https://musicon.nl/programma/categorie/salsa/"},
            {"caat", "Café Caat", "leiden", "https://leidseschouwburg-stadsgehoorzaal.nl/cafe-caat/"},
            {"nobel", "Nobel", "leiden", "https://nobel.nl/agenda"},
            {"leidselente", "Leidse Lente", "leiden", "https://galeriecafeleidselente.nl/wp-json/wp/v2/ajde_events?per_page=100&_fields=link,title,content"},
            {"bailalo", "Bailalo con Garcia", "denhaag", "https://bailalo-con-garcia.weticket.io/"},
            {"paard", "Paard", "denhaag", "https://www.paard.nl/en/event/"},
            {"salsalis", "Salsalis", "leiden", "https://salsalis.weticket.io/"},
            {"allfun", "Latin AllFun", "alphen", "https://have-fun.weticket.io/"},
            {"thursday", "Latin AllFun on Thursdays", "alphen", "https://havefun.eu/"},
            {"bimhuis", "Bimhuis", "bimhuis", "https://www.bimhuis.nl/en/salsa-panorama"}};

    /** The parties on one site. known = its saved parties. Throws when the page looks different, so that an empty agenda is never a guess. */
    static List<JSONObject> read(String key, String name, String url, JSONArray known, Get web, LocalDate today) throws Exception {
        switch (key) {
            case "bodeguita": return bodeguita(name, url, web, today);
            case "elmonte": case "salsalis": case "allfun": case "bailalo": return weticket(key, name, url, web, today);
            case "musicon": return musicon(name, url, web);
            case "caat": return caat(name, url, known, web, today);
            case "nobel": return nobel(name, url, web, today);
            case "leidselente": return leidselente(name, url, web, today);
            case "paard": return paard(name, url, web, today);
            case "bimhuis": return bimhuis(name, url, web, today);
            default: return thursday(url, web, today);
        }
    }

    private static Exception different() { return new Exception("The page looks different, so it could not be read."); }

    /** The lowest and the highest price in a text: "€ 10 to € 15". Amounts under 4 euros are service costs. */
    static String price(String text) {
        TreeSet<Double> all = new TreeSet<>();
        Matcher m = Pattern.compile("€\\s*(\\d{1,3})(?:[.,](\\d{2}))?").matcher(text);
        while (m.find()) { double d = Double.parseDouble(m.group(1) + "." + (m.group(2) == null ? "0" : m.group(2))); if (d >= 4) all.add(d); }
        return all.isEmpty() ? "" : all.size() == 1 ? euro(all.first()) : euro(all.first()) + " to " + euro(all.last());
    }

    private static String euro(double d) { return "€ " + (d == Math.rint(d) ? String.valueOf((int) d) : String.format(Locale.ROOT, "%.2f", d).replace('.', ',')); }

    private static String one(String s, String regex) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(s);
        return m.find() ? Logic.flat(m.group(1)) : "";
    }

    private static List<JSONObject> bodeguita(String name, String url, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String[] items = web.get(url).split("jet-listing-dynamic-post-\\d");
        if (items.length < 2) throw different();
        int timed = 0;
        for (int i = 1; i < items.length; i++) {
            String h = items[i].replaceFirst("(?s)(jet-engine-listing-overlay-link\").*", "$1"); // after the last party comes the rest of the page
            String title = one(h, "<h2[^>]*>(.*?)</h2>").split(" \\| ")[0].trim(), link = one(h, "href=\"([^\"]+)\"[^>]*class=\"jet-engine-listing-overlay-link\""), about = Logic.flat(h);
            Matcher m = Pattern.compile("dynamic-field__content\"[^>]*>\\s*([a-z]+) (\\d{1,2}), (\\d{4})").matcher(h);
            String city = "";
            Matcher at = Pattern.compile("google\\.com/maps/[^\"]*\"[^>]*>([^<]*)</a>").matcher(h); // the street, then the town
            while (at.find()) city = Logic.flat(at.group(1));
            String music = music(title, about);
            boolean snow = about.contains("SnowWorld"); // the one place outside the region that counts too
            if (!m.find() || music.isEmpty() || region(city).isEmpty() && !snow || link.isEmpty()) continue;
            LocalDate d = LocalDate.of(Integer.parseInt(m.group(3)), Logic.MONTHS.indexOf(m.group(1)) + 1, Integer.parseInt(m.group(2)));
            if (d.isBefore(today)) continue;
            String page = Logic.flat(web.get(link));
            Matcher t = Pattern.compile("(\\d{2}:\\d{2})\\s*[–-]\\s*(\\d{2}:\\d{2})").matcher(page);
            boolean known = t.find(); // one party without a time must not hide the others
            if (known) timed++;
            JSONObject p = party("bodeguita", title, d, known ? t.group(1) : "21:00", known ? t.group(2) : "", name, snow ? "SnowWorld" : name, snow ? "Buytenparklaan 30" : "Kettingstraat 2", snow ? "Zoetermeer" : city, price(page), music, link);
            if (snow) p.put("region", "snowworld");
            if (!known) p.put("note", "The time is not on the page yet. Their evenings usually start at 21:00. Check the page before you go.");
            out.add(p.put("cancelled", cancelled(title + " " + about)));
        }
        if (!out.isEmpty() && timed == 0) throw different();
        return out;
    }

    /** The ticket shop that several organisers use: its pages carry their data as JSON. */
    private static JSONObject props(String html) throws Exception {
        Matcher m = Pattern.compile("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
        if (!m.find()) throw different();
        return new JSONObject(m.group(1)).getJSONObject("props").getJSONObject("pageProps");
    }

    private static List<JSONObject> weticket(String key, String name, String url, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        JSONArray all = props(web.get(url)).getJSONObject("organisationWithShops").getJSONArray("upcoming_events");
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.getJSONObject(i);
            String title = e.getString("name").trim(), link = url + e.getString("slug");
            if (title.toLowerCase(Locale.ROOT).contains("combi") || e.optBoolean("is_hidden")) continue; // one ticket for two parties that are both listed
            JSONObject x = props(web.get(link)).getJSONObject("event");
            String text = Logic.flat(x.optString("long_description")), from = x.getString("first_datetime"), to = x.optString("last_datetime");
            String spot = x.optString("location_name"), where = x.isNull("address") ? spot : x.optString("address"), city = "", low = (where + " " + spot).toLowerCase(Locale.ROOT);
            for (String[] r : REGIONS) for (int k = 1; k < r.length; k++) if (city.isEmpty() && low.matches("(?s).*(^|[\\s,])" + Pattern.quote(r[k]) + "($|[\\s,]).*")) city = r[k].equals("alphen") ? "alphen aan den rijn" : r[k];
            if (city.isEmpty() && low.contains("achilles") && text.contains("Den Haag")) { city = "den haag"; where = "Pomonaplein 71"; } // Bailalo only names the korfball club
            if (city.isEmpty()) continue;
            city = city.equals("alphen aan den rijn") ? "Alphen aan den Rijn" : city.equals("den haag") ? "Den Haag" : city.substring(0, 1).toUpperCase(Locale.ROOT) + city.substring(1);
            Matcher s = Pattern.compile("([^,|]+ \\d+[a-z]?)(?=,|$)").matcher(where); // the part with a house number
            String street = s.find() ? s.group(1).trim() : key.equals("allfun") && where.contains("De Bijlen") ? "De Bijlen 4" : "", place = spot.split("\\||,")[0].trim();
            // Latin AllFun calls its own evenings salsa parties (havefun.eu)
            String music = music(title, text + (key.equals("allfun") ? " salsa" : ""));
            if (music.isEmpty() && title.toLowerCase(Locale.ROOT).contains("latin")) music = "latin";
            LocalDate d = LocalDate.parse(from.substring(0, 10));
            if (!d.isBefore(today)) out.add(party(key, title.replaceFirst("^" + name + " - ", ""), d, from.substring(11, 16), to.length() < 16 ? "" : to.substring(11, 16), name, place, street, city, price(text), music, link));
        }
        return out;
    }

    private static List<JSONObject> musicon(String name, String url, Get web) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String html = web.get(url);
        if (!html.contains("musicon.nl")) throw different();
        Matcher m = Pattern.compile("<script[^>]*ld\\+json[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
        while (m.find()) {
            String s = m.group(1).trim();
            if (!s.startsWith("[")) continue;
            JSONArray all = new JSONArray(s);
            for (int i = 0; i < all.length(); i++) {
                JSONObject e = all.getJSONObject(i);
                if (!e.optString("@type").equals("Event")) continue;
                String title = Logic.flat(e.getString("name")), text = Logic.flat(Logic.flat(e.optString("description"))), from = e.getString("startDate"), to = e.optString("endDate");
                String music = music(title, text + " salsa");
                if (music.isEmpty() || from.length() < 16) continue;
                JSONObject p = party("musicon", title, LocalDate.parse(from.substring(0, 10)), from.substring(11, 16), to.length() < 16 ? "" : to.substring(11, 16), name, name, "Soestdijksekade 345", "Den Haag", price(text.replaceAll("€(\\d+), (\\d\\d)", "€$1,$2")), music, e.optString("url", url));
                out.add(p.put("cancelled", cancelled(title) || e.optString("eventStatus").contains("Cancelled")));
            }
        }
        return out;
    }

    /** The café's own page links to its Salsa Fridays, and every Salsa Friday page links to the next one. */
    private static List<JSONObject> caat(String name, String url, JSONArray known, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        List<String> todo = new ArrayList<>();
        for (int i = 0; i < known.length(); i++) if (known.getJSONObject(i).getString("site").equals("caat")) todo.add(known.getJSONObject(i).getString("url"));
        todo.add(url);
        Set<String> seen = new LinkedHashSet<>(todo);
        todo = new ArrayList<>(seen);
        for (int i = 0; i < todo.size() && i < 7; i++) {
            String html;
            boolean start = todo.get(i).equals(url);
            try { html = web.get(todo.get(i)); } catch (Exception e) { if (start) throw e; continue; } // one evening was taken away
            if (start && !html.contains("/voorstelling/")) throw different();
            Matcher l = Pattern.compile("href=\"(https://leidseschouwburg-stadsgehoorzaal\\.nl/voorstelling/[^\"/]*salsa[^\"/]*/)\"").matcher(html);
            while (l.find()) if (seen.add(l.group(1))) todo.add(l.group(1));
            if (start) continue;
            String page = Logic.flat(html);
            Matcher m = Pattern.compile("(\\d{1,2}) (jan|feb|mrt|apr|mei|jun|jul|aug|sep|okt|nov|dec) (\\d{4}) (\\d{2})\\.(\\d{2}) ~ (\\d{2})\\.(\\d{2})").matcher(page);
            if (!m.find()) throw different();
            LocalDate d = Logic.date(Integer.parseInt(m.group(1)), m.group(2), m.group(3), 0, today);
            String head = page.substring(0, m.start());
            if (!d.isBefore(today)) out.add(party("caat", "Salsa Friday" + (d.getDayOfWeek() == DayOfWeek.FRIDAY ? "" : " on " + Logic.say(d.toString()).split(" ")[0]), d, m.group(4) + ":" + m.group(5), m.group(6) + ":" + m.group(7), name, name, "Catharinahof", "Leiden",
                    page.contains("Entree is gratis") || page.contains("Vrije inloop") ? "Free" : price(page.substring(m.end())), "salsa", todo.get(i)).put("cancelled", cancelled(head)));
        }
        return out;
    }

    // ---------- venues with all kinds of evenings ----------
    /** Words that give a Latin evening away in its title or announcement. */
    private static final Pattern LATIN = Pattern.compile("(?i)\\b(latin|latijns|salsa|bachata|merengue|reggaeton|cumbia|perreo|cuban|cubaan)|macumba|lovumba");
    /** "mix" for salsa between other Latin music, "latin" when salsa is not named. */
    private static String style(String text) { String t = text.toLowerCase(Locale.ROOT); return !t.contains("salsa") ? "latin" : t.contains("reggaeton") ? "mix" : "salsa"; }

    /** The event that a page describes for search engines, or null. */
    private static JSONObject event(String html) throws JSONException {
        Matcher m = Pattern.compile("<script[^>]*ld\\+json[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
        while (m.find()) {
            String s = m.group(1).trim();
            if (!s.contains("\"Event\"")) continue;
            JSONObject e = s.startsWith("[") ? new JSONArray(s).optJSONObject(0) : new JSONObject(s);
            if (e != null && e.optString("@type").equals("Event")) return e;
        }
        return null;
    }

    /** Day and time as "2027-01-16T22:30", also when a site writes "2026-7-4T14:00+1:00". */
    private static LocalDateTime at(String s) throws Exception {
        Matcher m = Pattern.compile("^(\\d{4})-(\\d{1,2})-(\\d{1,2})T(\\d{2}):(\\d{2})").matcher(s);
        if (!m.find()) throw different();
        return LocalDateTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)));
    }

    private static JSONObject evening(String site, String title, LocalDateTime from, LocalDateTime to, String name, String street, String city, String text, String url, boolean off) throws JSONException {
        return party(site, title, from.toLocalDate(), from.toLocalTime().toString(), to == null ? "" : to.toLocalTime().toString(), name, name, street, city, "", style(text), url).put("cancelled", off);
    }

    private static List<JSONObject> paard(String name, String url, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String[] all = web.get(url).split("<div class=\"event\" ");
        if (all.length < 2) throw different();
        for (int i = 1; i < all.length; i++) {
            String text = Logic.flat(all[i]);
            if (!all[i].startsWith("data-filter1=\"club\"") || !LATIN.matcher(text).find()) continue; // concerts are left out
            JSONObject e = event(all[i]);
            if (e == null) throw different();
            String title = Logic.flat(e.getString("name")), link = e.getString("url");
            if (title.equals(title.toUpperCase(Locale.ROOT))) title = calm(title);
            LocalDateTime from = utc(e.getString("startDate")), to = e.optString("endDate").isEmpty() ? null : utc(e.getString("endDate"));
            if (!from.toLocalDate().isBefore(today)) out.add(evening("paard", title, from, to, name, "Prinsegracht 12", "Den Haag", Logic.flat(web.get(link)), link, cancelled(text)));
        }
        return out;
    }

    /** Paard gives its times in UTC: 22:30 for a party that starts at 23:30. */
    private static LocalDateTime utc(String s) throws Exception { return at(s).atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.of("Europe/Amsterdam")).toLocalDateTime(); }

    /** "FIESTA MACUMBA" becomes "Fiesta Macumba". */
    private static String calm(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.toLowerCase(Locale.ROOT).split(" ")) if (!w.isEmpty()) b.append(b.length() > 0 ? " " : "").append(w.substring(0, 1).toUpperCase(Locale.ROOT)).append(w.substring(1));
        return b.toString();
    }

    /** Its agenda page is filled by a script; the list behind it has all evenings without their dates, and those are on the page of each evening. */
    private static List<JSONObject> leidselente(String name, String url, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String list = web.get(url).trim();
        JSONArray all = list.startsWith("[") ? new JSONArray(list) : new JSONArray();
        if (all.length() == 0) throw different();
        for (int i = 0, n = 0; i < all.length() && n < 6; i++) {
            JSONObject x = all.getJSONObject(i);
            String title = Logic.flat(x.getJSONObject("title").getString("rendered")), text = title + " " + Logic.flat(x.getJSONObject("content").getString("rendered")), link = x.getString("link");
            if (!LATIN.matcher(text).find() || !text.toLowerCase(Locale.ROOT).matches("(?s).*(party|feest|fiesta|dans|dance).*")) continue;
            n++;
            JSONObject e = event(web.get(link));
            if (e == null) throw different();
            LocalDateTime from = at(e.getString("startDate"));
            if (!from.toLocalDate().isBefore(today)) out.add(evening("leidselente", title, from, e.optString("endDate").isEmpty() ? null : at(e.getString("endDate")), name, "Haagweg 4", "Leiden", text, link, cancelled(title) || e.optString("eventStatus").contains("Cancelled")));
        }
        return out;
    }

    /** Every Latin party in Nobel, also the ones that mix salsa with reggaeton. Its Latin concerts are left out: only a party is 18+. */
    private static List<JSONObject> nobel(String name, String url, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        Matcher m = Pattern.compile("<a href=\"(/agenda/[^\"]+)\" class=\"event[ \"].*?</a>", Pattern.DOTALL).matcher(web.get(url));
        Set<String> seen = new HashSet<>();
        int all = 0;
        while (m.find()) {
            all++;
            String h = m.group(), title = one(h, "<h3[^>]*>(.*?)</h3>"), text = Logic.flat(h).toLowerCase(Locale.ROOT);
            if (!text.matches(".*(latin|salsa|bachata|kizomba|merengue|reggaeton).*") || !text.contains("18+") || !seen.add(m.group(1))) continue;
            String page = Logic.flat(web.get("https://nobel.nl" + m.group(1)));
            Matcher d = Pattern.compile("(\\d{1,2}) (" + String.join("|", Logic.MONTHS) + ") (\\d{4}) (\\d{2}:\\d{2})").matcher(page);
            if (!d.find()) throw different();
            LocalDate day = Logic.date(Integer.parseInt(d.group(1)), d.group(2), d.group(3), 0, today);
            String low = page.toLowerCase(Locale.ROOT), cost = one(page, "Prijs vanaf: (€ ?\\d+(?:,\\d{2})?)");
            if (!day.isBefore(today)) out.add(party("nobel", title, day, d.group(4), "", name, name, "Marktsteeg 8", "Leiden", cost.isEmpty() ? "" : "from " + cost, style(low), "https://nobel.nl" + m.group(1)).put("cancelled", cancelled(text)));
        }
        if (all == 0) throw different();
        return out;
    }

    /** Salsa Panorama: a concert, then dancing in the café. The Bimhuis's other concerts are not dance nights. */
    private static List<JSONObject> bimhuis(String name, String url, Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String html = web.get(url);
        if (!html.contains("Salsa Panorama")) throw different();
        String[] tiles = html.split("agenda-tile__content");
        for (int i = 1; i < tiles.length; i++) {
            String t = tiles[i], day = one(t, "dateTime=\"(\\d{4}-\\d{2}-\\d{2})\""), time = one(t, "<span>(\\d{2}:\\d{2})</span>"), link = one(t, "agenda-tile__link\" href=\"([^\"]+)\""), who = one(t, "<h3[^>]*>(.*?)</h3>");
            if (day.isEmpty() || time.isEmpty() || !link.startsWith("https://") || !t.contains("salsa-panorama") || LocalDate.parse(day).isBefore(today)) continue;
            link = link.replaceFirst("/$", ""); // with a slash the site answers 308, which Android does not follow
            String page = Logic.flat(web.get(link)), cost = page.contains("Order your tickets") ? page.substring(0, page.indexOf("Order your tickets")) : page;
            out.add(party("bimhuis", "Salsa Panorama: " + who, LocalDate.parse(day), time, "", name, name, "Piet Heinkade 3", "Amsterdam", price(cost), "salsa", link).put("cancelled", cancelled(who)).put("note", "Starts with a concert. The Cuban salsa party is in the café after it."));
        }
        return out;
    }

    // ---------- new parties, found by Sabaki ----------
    /** The open events service of sabaki.dance: every dance event around Leiden, Den Haag and Alphen. It asks for a key and for a link to its page with each event. */
    static final String[] SABAKI = {"sabaki", "Sabaki", "", "https://partner.sabaki.dance/v1/events?countryCodes=NL&lat=52.13&lng=4.46&radiusKm=25&limit=500"};

    /** The key in what was pasted: the key itself, or a link that contains it. Empty when there is none. */
    static String key(String pasted) { Matcher m = Pattern.compile("sk_[A-Za-z0-9_-]{16,}").matcher(pasted); return m.find() ? m.group() : ""; }

    static List<JSONObject> sabaki(Get web, LocalDate today) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        String next = "";
        for (int page = 0; page < 6; page++) {
            JSONObject r = new JSONObject(web.get(SABAKI[3] + (next.isEmpty() ? "" : "&cursor=" + URLEncoder.encode(next, "UTF-8"))));
            JSONArray all = r.optJSONArray("items");
            if (all == null) throw different();
            for (int i = 0; i < all.length(); i++) {
                JSONObject e = all.getJSONObject(i), p = found(e);
                if (p != null && p.getString("start").compareTo(today.toString()) >= 0) out.add(p);
            }
            next = text(r, "nextCursor");
            if (next.isEmpty()) break;
        }
        return out;
    }

    private static String text(JSONObject o, String key) { return o.isNull(key) ? "" : o.optString(key).trim(); }

    /** One event of Sabaki as a party, or null when it is no salsa or Latin party in the region. */
    private static JSONObject found(JSONObject e) throws Exception {
        String title = Logic.flat(text(e, "title")), place = Logic.flat(text(e, "locationName")), address = Logic.flat(text(e, "locationAddress")), city = text(e, "locationCity"), about = Logic.flat(text(e, "description"));
        String all = (title + " " + place + " " + address).toLowerCase(Locale.ROOT);
        if (all.matches(".*(rietschans|dos bailadores|dc dance|zumba).*")) return null; // in the timetable already
        boolean snow = all.matches(".*(snowworld|buytenparklaan).*");
        city = town(city);
        if (city.isEmpty()) city = town(address);
        if (city.isEmpty()) city = town(place);
        if (city.isEmpty() && !snow) return null;
        if (region(city).equals("denhaag") && city.toLowerCase(Locale.ROOT).matches("the hague|'s-gravenhage")) city = "Den Haag";
        String music = music(title, about + " " + e.optJSONArray("danceStyles")), type = text(e, "eventType").toLowerCase(Locale.ROOT);
        if (music.isEmpty() || type.matches(".*(class|course|workshop|lesson|bootcamp|congress).*") && !title.toLowerCase(Locale.ROOT).matches(".*(party|feest|social).*")) return null;
        LocalDateTime from = here(text(e, "startDateTime")), to = text(e, "endDateTime").isEmpty() ? null : here(text(e, "endDateTime"));
        Matcher s = Pattern.compile("([^,(]*[^\\d,(\\s][^,(]* \\d+[ -]?[a-zA-Z]?)(?=\\s*(,|\\)|$))").matcher(address.matches(".*\\d.*") ? address : place);
        String street = s.find() ? s.group(1).trim() : "";
        if (!region(place).isEmpty()) { city = place; place = ""; } // only a town is known
        title = title.replaceFirst("(?i)^[a-z]+day,? [a-z]+ \\d{1,2} [\u2013-] ", ""); // a series keeps the date of its first evening in the title
        if (place.isEmpty() || place.contains(",")) place = place.contains("(") ? place.substring(0, place.indexOf('(')).trim() : street.isEmpty() ? place.replaceFirst(",.*", "") : street;
        JSONObject p = party("sabaki", title, from.toLocalDate(), from.toLocalTime().toString().substring(0, 5), to == null || !to.isAfter(from) || to.isAfter(from.plusHours(16)) ? "" : to.toLocalTime().toString().substring(0, 5), Logic.flat(text(e, "organizerName")), snow ? "SnowWorld" : place, street, snow ? "Zoetermeer" : city, price(about), music, text(e, "eventUrl"));
        if (snow) p.put("region", "snowworld");
        if (p.getString("room").isEmpty()) p.put("room", "Place not known yet").put("where", city);
        return p.put("id", "sabaki-" + e.getString("eventId")).put("sabaki", true).put("note", "Found by Sabaki, not on an organiser's page that this app reads." + (e.optBoolean("startTimeUnconfirmed") ? " The start time is not confirmed." : "") + " Check the page before you go.");
    }

    private static LocalDateTime here(String s) { return OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.of("Europe/Amsterdam")).toLocalDateTime(); }

    /** The first town of the region that an address names, or empty. */
    private static String town(String address) {
        for (String part : address.split(",")) {
            String t = part.replaceFirst("^\\s*\\d{4}\\s?[A-Z]{2}\\s+", "").trim();
            if (!region(t).isEmpty()) return t;
        }
        return "";
    }

    /** Words that say nothing about which party it is. */
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(("salsa latin latino bachata kizomba merengue reggaeton cuban cubaanse party feest fiesta night nacht avond social dance dans dansen event edition editie special live workshop free gratis friday thursday wednesday sunday saturday monday tuesday vrijdag donderdag woensdag zondag zaterdag maandag dinsdag "
            + "new year years winter summer zomer kerst christmas the het een van der den met with and bij for from haag hague leiden alphen aan rijn noordwijk noordwijkerhout katwijk lisse nederland netherlands holland grand cafe café club bar zaal grote markt straat").split(" ")));

    private static Set<String> names(JSONObject p) {
        Set<String> out = new HashSet<>();
        for (String w : (p.optString("title") + " " + p.optString("room") + " " + p.optString("who") + " " + p.optString("where")).toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) if (w.length() > 2 && !COMMON.contains(w)) out.add(w);
        return out;
    }

    /** The same evening in the words of someone else: that day, in that town, and a name in common. */
    private static boolean twin(JSONObject a, JSONObject b) {
        if (!a.optString("start").equals(b.optString("start")) || !a.optString("region").equals(b.optString("region"))) return false;
        Set<String> n = names(a);
        n.retainAll(names(b));
        return !n.isEmpty();
    }

    // ---------- evenings that return every week ----------
    /** On and around Christmas and New Year a weekly evening is often different, so those days are left out. */
    private static boolean feast(LocalDate d) { String s = d.toString().substring(5); return s.compareTo("12-24") >= 0 && s.compareTo("12-26") <= 0 || s.equals("12-31") || s.equals("01-01"); }

    private static List<JSONObject> weekly(DayOfWeek day, LocalDate today, String key, String title, String time, String end, String by, String place, String street, String city, String price, String url) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        LocalDate d = today.with(TemporalAdjusters.nextOrSame(day));
        for (int i = 0; i < 5; i++, d = d.plusWeeks(1)) if (!feast(d)) out.add(party(key, title, d, time, end, by, place, street, city, price, "salsa", url).put("weekly", true));
        return out;
    }

    /** "Elke donderdag Latin AllFun Party 1915-2315 uur" */
    private static List<JSONObject> thursday(String url, Get web, LocalDate today) throws Exception {
        Matcher m = Pattern.compile("(?i)elke donderdag latin allfun party (\\d{2})[.:]?(\\d{2})\\s*-\\s*(\\d{2})[.:]?(\\d{2})").matcher(Logic.flat(web.get(url)));
        if (!m.find()) throw different();
        return weekly(DayOfWeek.THURSDAY, today, "thursday", "Latin AllFun Party", m.group(1) + ":" + m.group(2), m.group(3) + ":" + m.group(4), "Latin AllFun", "Lodge Alphen", "De Bijlen 4", "Alphen aan den Rijn", "", url);
    }

    /** What the app cannot read by itself: looked up by hand on December 25, 2026, and shown as such. */
    static List<JSONObject> byHand(LocalDate today) throws JSONException {
        List<JSONObject> out = new ArrayList<>(weekly(DayOfWeek.WEDNESDAY, today, "hand", "Salsa Night", "22:00", "", "De Boterwaag", "De Boterwaag", "Grote Markt 8a", "Den Haag", "Free", "https://boterwaag.nl/salsa-avonden/"));
        out.addAll(weekly(DayOfWeek.THURSDAY, today, "hand", "Latin Night", "21:00", "01:00", "Musicon", "Musicon", "Soestdijksekade 345", "Den Haag", "€ 4", "https://musicon.nl/programma/"));
        out.add(party("hand", "Leiden Cuban Salsa Party", LocalDate.of(2027, 1, 3), "16:00", "20:00", "DJ Rafi", "Grand Café De Burcht", "Burgsteeg 14", "Leiden", "€ 15", "salsa", "https://www.facebook.com/leidencubansalsaparty").put("byHand", true));
        out.add(party("hand", "Leiden Cuban Salsa Party", LocalDate.of(2027, 2, 21), "16:00", "20:00", "DJ Peluche", "Grand Café De Burcht", "Burgsteeg 14", "Leiden", "€ 15", "salsa", "https://www.facebook.com/leidencubansalsaparty").put("byHand", true).put("note", "Rueda workshop at 14:00, for people with at least half a year of experience."));
        out.add(party("hand", "Latin AllFun End of the Year Party", LocalDate.of(2026, 12, 30), "19:15", "23:15", "Latin AllFun", "Lodge Alphen", "De Bijlen 4", "Alphen aan den Rijn", "", "salsa", "https://havefun.eu/").put("byHand", true));
        out.add(party("hand", "Lovumba x MingleMush Grand Opening", LocalDate.of(2026, 12, 26), "21:00", "03:00", "Lovumba", "MingleMush", "Anna van Buerenplein 712", "Den Haag", "", "mix", "https://www.minglemush.nl/event2/lovumba-x-minglemush-grand-opening/").put("byHand", true));
        for (int i = 0; i < 3; i++) { // every first Sunday of the month
            LocalDate d = today.withDayOfMonth(1).plusMonths(i).with(TemporalAdjusters.firstInMonth(DayOfWeek.SUNDAY));
            if (!feast(d)) out.add(party("hand", "Salsa Prisiri practice matinee", d, "13:00", "16:00", "Salsa Prisiri", "Salsa Prisiri", "Het Kleine Loo 364", "Den Haag", "Free", "salsa", "https://salsaprisiri.nl/").put("byHand", true)
                    .put("note", "This afternoon returns on every first Sunday of the month. The app does not know when a month is skipped, so check with Salsa Prisiri before you go."));
        }
        return out;
    }

    /** Takes out a weekly evening when the same place announces something of its own that day. */
    static JSONArray tidy(JSONArray found, JSONArray stars) throws JSONException {
        JSONArray all = new JSONArray();
        for (int round = 0; round < 2; round++) for (int i = 0; i < found.length(); i++) { // Sabaki also knows the parties that the organisers' own pages gave already
            JSONObject p = found.getJSONObject(i);
            if (p.optBoolean("sabaki") != (round == 1)) continue;
            boolean known = false;
            if (round == 1 && !stars.toString().contains("\"" + p.getString("id") + "\"")) for (int k = 0; k < all.length() && !known; k++) known = twin(p, all.getJSONObject(k));
            if (!known) all.put(p);
        }
        Set<String> own = new HashSet<>();
        for (int i = 0; i < all.length(); i++) if (!all.getJSONObject(i).optBoolean("weekly") && !all.getJSONObject(i).optBoolean("sabaki")) own.add(all.getJSONObject(i).getString("start") + all.getJSONObject(i).getString("room"));
        JSONArray out = new JSONArray();
        for (int i = 0; i < all.length(); i++) if (!all.getJSONObject(i).optBoolean("weekly") || !own.contains(all.getJSONObject(i).getString("start") + all.getJSONObject(i).getString("room"))) out.put(all.getJSONObject(i));
        return out;
    }

    /** Starred parties that are now cancelled or gone from a site that could be read. */
    static JSONArray changes(JSONArray old, JSONArray now, JSONArray stars, LocalDate today) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.getJSONObject(i), n = null;
            if (!stars.toString().contains("\"" + o.getString("id") + "\"") || o.getString("start").compareTo(today.toString()) < 0 || o.optBoolean("cancelled")) continue;
            for (int k = 0; k < now.length(); k++) if (now.getJSONObject(k).getString("id").equals(o.getString("id"))) n = now.getJSONObject(k);
            if (n != null && !n.optBoolean("cancelled")) continue;
            out.put(new JSONObject().put("kind", "changed").put("id", n == null ? "" : o.getString("id")).put("title", o.getString("title") + (n == null ? " is no longer announced" : " is cancelled"))
                    .put("text", "It was on " + Logic.say(o.getString("start")) + " at " + o.getString("time") + (n == null ? ". It may have moved: look at the page of " + o.getString("who") + "." : ".")));
        }
        return out;
    }
}
