package io.github.zonnestralen.dansrooster;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads the DanceAdmin timetable of Dos Bailadores, works out every lesson date, and spots changes.
 * No Android classes, so test/LogicTest.java runs it on its own.
 */
final class Logic {
    private Logic() { }

    static final List<String> MONTHS = Arrays.asList("januari", "februari", "maart", "april", "mei", "juni", "juli", "augustus", "september", "oktober", "november", "december");
    private static final String MONTH = "(jan(?:uari)?|feb(?:ruari)?|maart|mrt|apr(?:il)?|mei|juni?|juli?|aug(?:ustus)?|sep(?:t(?:ember)?)?|okt(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\b\\.?";
    private static final String WEEKDAY = "(?:maandag|dinsdag|woensdag|donderdag|vrijdag|zaterdag|zondag|ma|di|wo|do|vr|za|zo)";
    private static final Pattern DATE = Pattern.compile("(\\d{1,2})\\s+" + MONTH + "(?:\\s+(\\d{4}))?", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANGE = Pattern.compile("(\\d{1,2})(?:\\s+" + MONTH + ")?(?:\\s+(\\d{4}))?\\s*(?:t/m|tot en met|-|–)\\s*(?:" + WEEKDAY + "\\s+)?(\\d{1,2})\\s+" + MONTH + "(?:\\s+(\\d{4}))?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOURS = Pattern.compile("(\\d{1,2})[.:](\\d{2})\\s*(?:uur)?\\s*(?:-|–|tot)\\s*(\\d{1,2})[.:](\\d{2})");

    // ---------- text ----------
    static String unescape(String s) {
        Matcher m = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);").matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            if (e.charAt(0) == '#') {
                try { r = new String(Character.toChars(e.charAt(1) == 'x' || e.charAt(1) == 'X' ? Integer.parseInt(e.substring(2), 16) : Integer.parseInt(e.substring(1)))); } catch (Exception x) { r = ""; }
            } else {
                switch (e) {
                    case "amp": r = "&"; break; case "lt": r = "<"; break; case "gt": r = ">"; break; case "quot": r = "\""; break;
                    case "apos": case "rsquo": case "lsquo": r = "'"; break; case "ldquo": case "rdquo": case "bdquo": r = "\""; break;
                    case "nbsp": r = " "; break; case "euro": r = "€"; break; case "ndash": case "mdash": r = "–"; break; case "hellip": r = "…"; break; case "bull": case "middot": r = "·"; break;
                    case "eacute": r = "é"; break; case "Eacute": r = "É"; break; case "egrave": r = "è"; break; case "euml": r = "ë"; break; case "iuml": r = "ï"; break;
                    case "ouml": r = "ö"; break; case "uuml": r = "ü"; break; case "aacute": r = "á"; break; case "iacute": r = "í"; break; case "oacute": r = "ó"; break; case "uacute": r = "ú"; break; case "ntilde": r = "ñ"; break;
                    default: r = m.group();
                }
            }
            m.appendReplacement(b, Matcher.quoteReplacement(r));
        }
        return m.appendTail(b).toString();
    }

    /** Plain text on one line. */
    static String flat(String html) { return unescape(html.replaceAll("<[^>]*>", " ")).replace('\u00a0', ' ').replaceAll("\\s+", " ").trim(); }

    /** Plain text that keeps its paragraphs, for the school's description of a lesson. */
    static String text(String html) {
        String s = html.replaceAll("(?is)<(script|style)\\b.*?</\\1>", "").replaceAll("\\s+", " ").replaceAll("(?i)<li[^>]*>", "\n• ").replaceAll("(?i)<br\\b[^>]*>", "\n").replaceAll("(?i)</(p|div|h[1-6]|ul|ol|tr)>", "\n\n");
        s = unescape(s.replaceAll("<[^>]*>", "")).replace('\u00a0', ' ');
        return s.replaceAll("[ \\t]*\\n[ \\t]*", "\n").replaceAll("\\n{3,}", "\n\n").replaceAll(" {2,}", " ").trim();
    }

    private static String one(String s, String regex) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(s);
        return m.find() ? flat(m.group(1)) : "";
    }

    // ---------- dates ----------
    private static int month(String m) {
        String k = m.toLowerCase(Locale.ROOT);
        if (k.startsWith("mrt")) return 3;
        for (int i = 0; i < 12; i++) if (MONTHS.get(i).startsWith(k.substring(0, 3))) return i + 1;
        return 0;
    }

    /** The site leaves out the year: take the one nearest to today, preferring a year in which the weekday fits. weekday 0 = unknown. */
    static LocalDate date(int d, String month, String year, int weekday, LocalDate today) {
        LocalDate best = null;
        long score = Long.MAX_VALUE;
        for (int y = today.getYear() - 1; y <= today.getYear() + 1; y++) {
            if (year != null && !year.isEmpty()) y = Integer.parseInt(year);
            try {
                LocalDate x = LocalDate.of(y, month(month), d);
                long s = Math.abs(ChronoUnit.DAYS.between(today, x)) + (weekday > 0 && x.getDayOfWeek().getValue() != weekday ? 400 : 0);
                if (s < score) { score = s; best = x; }
            } catch (Exception ignored) { } // 29 February in an ordinary year
            if (year != null && !year.isEmpty()) break;
        }
        return best;
    }

    /** The weeks without lessons, from the text under the timetable on dosbailadores.nl: [["2027-02-22","2027-02-26"]]. Null when that text is not there. */
    static JSONArray breaks(String html, LocalDate today) throws JSONException {
        String t = flat(html);
        int a = t.toLowerCase(Locale.ROOT).indexOf("geen lessen op");
        if (a < 0) return null;
        t = t.substring(a, Math.min(t.length(), a + 500));
        for (String stop : new String[]{"De lessen schuiven", "UITLEG"}) if (t.contains(stop)) t = t.substring(0, t.indexOf(stop));
        JSONArray out = new JSONArray();
        Matcher m = RANGE.matcher(t);
        StringBuffer rest = new StringBuffer();
        while (m.find()) {
            LocalDate to = date(Integer.parseInt(m.group(4)), m.group(5), m.group(6), 0, today);
            LocalDate from = to == null ? null : date(Integer.parseInt(m.group(1)), m.group(2) == null ? m.group(5) : m.group(2), m.group(3), 0, to);
            if (from != null && !from.isAfter(to)) out.put(new JSONArray().put(from.toString()).put(to.toString()));
            m.appendReplacement(rest, " ");
        }
        m.appendTail(rest);
        m = DATE.matcher(rest);
        while (m.find()) {
            LocalDate d = date(Integer.parseInt(m.group(1)), m.group(2), m.group(3), 0, today);
            if (d != null) out.put(new JSONArray().put(d.toString()).put(d.toString()));
        }
        return out;
    }

    private static boolean off(LocalDate d, JSONArray breaks) throws JSONException {
        for (int i = 0; i < breaks.length(); i++) {
            JSONArray b = breaks.getJSONArray(i);
            if (!d.isBefore(LocalDate.parse(b.getString(0))) && !d.isAfter(LocalDate.parse(b.getString(1)))) return true;
        }
        return false;
    }

    /** Every date of a lesson. In a week without lessons the course moves on by a week, as the school says. */
    static JSONArray dates(LocalDate start, int count, boolean single, JSONArray breaks) throws JSONException {
        JSONArray out = new JSONArray();
        if (start == null) return out;
        if (single || count < 2) return out.put(start.toString());
        LocalDate d = start;
        for (int guard = 0; out.length() < count && guard < 80; guard++, d = d.plusWeeks(1)) if (!off(d, breaks)) out.put(d.toString());
        return out;
    }

    // ---------- the timetable ----------
    static final String HOME = "Rietschans 67, 2352 BB Leiderdorp";

    /** Lessons of every style, parties and free trial evenings. */
    static JSONObject parse(String html, JSONArray breaks, LocalDate today) throws JSONException {
        JSONArray periods = new JSONArray(), lessons = new JSONArray();
        String period = "";
        Matcher m = Pattern.compile("<select[^>]*name=\"period_id\".*?</select>", Pattern.DOTALL).matcher(html);
        if (m.find()) {
            Matcher o = Pattern.compile("<option value=\"(\\d+)\"([^>]*)>(.*?)</option>", Pattern.DOTALL).matcher(m.group());
            while (o.find()) {
                periods.put(new JSONObject().put("id", o.group(1)).put("name", flat(o.group(3))));
                if (period.isEmpty() || o.group(2).contains("selected")) period = o.group(1);
            }
        }
        Map<String, String> rooms = new HashMap<>();
        m = Pattern.compile("<select[^>]*data-filter=\"location_id\".*?</select>", Pattern.DOTALL).matcher(html);
        if (m.find()) {
            Matcher o = Pattern.compile("<option value=\"(\\d+)\"[^>]*>(.*?)</option>", Pattern.DOTALL).matcher(m.group());
            while (o.find()) rooms.put(o.group(1), flat(o.group(2)));
        }
        String[] parts = html.split("<article class=\"cs-lesson");
        for (int i = 1; i < parts.length; i++) {
            JSONObject l = lesson(parts[i].split("</article>")[0], rooms, breaks, today);
            if (l != null) lessons.put(l.put("period", period));
        }
        return new JSONObject().put("periods", periods).put("period", period).put("all", parts.length - 1).put("lessons", lessons);
    }

    private static JSONObject lesson(String h, Map<String, String> rooms, JSONArray breaks, LocalDate today) throws JSONException {
        String raw = one(h, "class=\"cs-title\".*?<span>(.*?)</span>"), tag = one(h, "class=\"cs-tag\">(.*?)</span>"), id = one(h, "data-lesson-id=\"(\\d+)\""), time = one(h, "class=\"cs-time\">.*?(\\d{1,2}:\\d{2})");
        if (raw.isEmpty()) raw = one(h, "class=\"cs-title\"[^>]*>(.*?)</(?:button|div|span|h\\d)>");
        if (id.isEmpty() || raw.isEmpty() || time.isEmpty()) return null;
        if (time.length() == 4) time = "0" + time;
        String low = (raw + " " + tag).toLowerCase(Locale.ROOT), when = one(h, "class=\"cs-when\">(.*?)</div>"), meta = one(h, "class=\"cs-meta\">(.*?)</span>");
        String kind;
        if (low.contains("proefles") || low.contains("open avond") || low.contains("open dag")) kind = "trial";
        else if (low.contains("party") || low.contains("latin tuesday") || low.contains("latin sunday") || low.contains("dansavond")) kind = "party";
        else kind = (low.contains("workshop") || low.contains("bootcamp")) && !when.contains("start") ? "party" : "lesson"; // a loose date belongs with the parties

        String day = one(h, "data-day_nr=\"(\\d)\"");
        int wd = day.isEmpty() ? 0 : day.equals("0") ? 7 : Integer.parseInt(day);
        Matcher m = DATE.matcher(when);
        LocalDate start = m.find() ? date(Integer.parseInt(m.group(1)), m.group(2), m.group(3), wd, today) : null;
        m = Pattern.compile("(\\d+) les(?:sen)?\\b").matcher(when);
        int count = m.find() ? Integer.parseInt(m.group(1)) : 0;
        boolean single = !kind.equals("lesson") || count == 1;
        if (start != null && single) wd = start.getDayOfWeek().getValue();

        String room = rooms.getOrDefault(one(h, "data-location_id=\"(\\d+)\""), "").replaceFirst(" \\(.*\\)$", ""), city = one(h, "data-city_title=\"([^\"]*)\"");
        String who = room.isEmpty() ? meta : meta.startsWith(room) ? "" : meta.split(" · ")[0];
        boolean home = room.isEmpty() || room.startsWith("DC Dance"); // some lessons are somewhere else
        if (!home) room = room.split("/")[0];
        JSONObject l = new JSONObject().put("id", id).put("course", one(h, "data-course_id=\"(\\d+)\"")).put("kind", kind).put("raw", raw).put("tag", tag).put("day", wd).put("time", time)
                .put("who", who).put("room", room.replaceFirst("^DC Dance ", "").replaceFirst("^studio", "Studio")).put("count", count).put("single", single).put("where", home ? HOME : room + (city.isEmpty() ? "" : ", " + city))
                .put("price", one(h, "class=\"cs-price\">(.*?)</div>")).put("full", !h.contains("application-form")).put("start", start == null ? "" : start.toString()).put("dates", dates(start, count, single, breaks));
        if (kind.equals("lesson")) sort(l, raw, low); else event(l, raw, kind);
        return l;
    }

    private static String style(String low) {
        if (low.contains("rueda")) return "rueda";
        if (low.contains("bachata")) return low.contains("dominican") ? "domin" : "fusion";
        if (low.contains("kizomba")) return "kizomba";
        if (low.contains("zouk")) return "zouk";
        if (low.contains("samba") || low.contains("brazil") || low.matches(".*\\bax[eé]\\b.*")) return "brazil";
        if (low.contains("buikdans") || low.contains("belly")) return "belly";
        if (low.matches(".*(cubaan|cuban|casino).*")) return "cuban";
        if (low.contains("ladystyl") || low.contains("lady styl")) return "lady";
        return low.contains("salsa") ? "la" : "other";
    }

    /** Style and level of a lesson; "short" is what fits on a tile of the week view. */
    private static void sort(JSONObject l, String raw, String low) throws JSONException {
        String style = style(low);
        Matcher m = Pattern.compile("\\b(\\d)\\b").matcher(raw);
        int n = m.find() ? Integer.parseInt(m.group(1)) : 0, level;
        boolean first = low.contains("beginner") || low.contains("fundamental"), middle = low.contains("intermediate"), last = low.contains("plus") || low.contains("advanced") || low.contains("gevorderd");
        String brief;
        if (n > 0 && style.equals("la")) { level = n <= 2 ? 1 : n <= 4 ? 2 : 3; brief = String.valueOf(n); } // salsa counts from 1 to 6
        else if (middle) { level = 2; brief = "Mid" + (n > 0 ? " " + n : last ? "+" : ""); } // other styles count again within each level
        else if (last) { level = 3; brief = low.contains("plus") ? "Plus" : "Adv."; }
        else if (first) { level = 1; brief = n > 0 ? "Beg. " + n : "Basics"; }
        else if (n > 0) { level = n <= 2 ? 1 : 2; brief = String.valueOf(n); }
        else if (style.equals("lady")) { level = 2; brief = low.contains("choreo") ? "Choreo" : "Styling"; } // the school: for level 3 and up
        else { level = 0; brief = "Open"; }
        if (low.contains("versneld")) brief += " fast";
        l.put("title", raw).put("style", style).put("level", level).put("short", brief);
    }

    /** Takes the date, the ticket round and the times out of a party's title, because the app shows those on their own. */
    private static void event(JSONObject l, String raw, String kind) throws JSONException {
        String t = raw, ticket = "";
        Matcher m = Pattern.compile("(?i)[\\s-]*(\\d+e ronde tickets?|early bird|late ticket|late bird|regular ticket|regular|regulier)\\s*$").matcher(t);
        if (m.find()) { ticket = m.group(1); t = t.substring(0, m.start()); }
        Matcher h = HOURS.matcher(t);
        if (h.find()) { l.put("end", clock(h.group(3), h.group(4))); t = t.substring(0, h.start()) + t.substring(h.end()); }
        t = t.replaceFirst("(?i)^\\s*(?:" + WEEKDAY + "\\s+)?\\d{1,2}\\s+" + MONTH + "(?:\\s+\\d{4})?\\s*", "").replaceFirst("(?i)\\s*(?:" + WEEKDAY + "\\s+)?\\d{1,2}\\s+" + MONTH + "(?:\\s+\\d{4})?\\s*$", "").replaceAll("\\s+", " ").trim();
        if (kind.equals("trial")) t = t.replaceFirst("(?i)\\s*\\(open avond\\)", "").trim();
        if (!t.isEmpty()) t = t.substring(0, 1).toUpperCase(Locale.ROOT) + t.substring(1);
        l.put("title", t.isEmpty() ? raw : t).put("ticket", ticket.isEmpty() ? "" : ticket.substring(0, 1).toUpperCase(Locale.ROOT) + ticket.substring(1).toLowerCase(Locale.ROOT)).put("workshop", raw.toLowerCase(Locale.ROOT).contains("workshop"));
    }

    private static String clock(String h, String m) { return String.format(Locale.ROOT, "%02d:%s", Integer.parseInt(h) % 24, m); }

    /** When does it end? The timetable only gives a start; the description often tells more. Empty when unknown. */
    static String end(JSONObject l, String info) throws JSONException {
        if (!l.optString("end").isEmpty()) return l.optString("end");
        String t = l.getString("time");
        if (l.getString("kind").equals("lesson")) return LocalTime.parse(t).plusMinutes(Pattern.compile("van 1[,.]5 uur").matcher(info).find() ? 90 : 60).toString();
        String at = t, last = "";
        Matcher m = HOURS.matcher(info);
        while (m.find()) { // a workshop from 19.30 to 20.30, then a party from 20.30 to 00.30
            String a = clock(m.group(1), m.group(2)), b = clock(m.group(3), m.group(4));
            if (a.compareTo(at) >= 0) { last = b; at = b.compareTo(a) < 0 ? "99" : b; }
        }
        return last;
    }

    // ---------- keeping an eye on it ----------
    private static Map<String, JSONObject> byId(JSONObject data) throws JSONException {
        Map<String, JSONObject> o = new HashMap<>();
        JSONArray l = data.optJSONArray("lessons");
        if (l != null) for (int i = 0; i < l.length(); i++) o.put(l.getJSONObject(i).getString("id"), l.getJSONObject(i));
        return o;
    }

    /** Everything that can be starred: the timetable, and the parties of other organisers. */
    private static List<JSONObject> all(JSONObject data) throws JSONException {
        List<JSONObject> o = new ArrayList<>(byId(data).values());
        JSONArray p = data.optJSONArray("events");
        if (p != null) for (int i = 0; i < p.length(); i++) if (!p.getJSONObject(i).optBoolean("cancelled")) o.add(p.getJSONObject(i));
        return o;
    }

    private static Set<String> set(JSONArray a) throws JSONException {
        Set<String> s = new HashSet<>();
        if (a != null) for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
        return s;
    }

    private static final String[] DAYS = {"", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
    private static final String[] EN = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
    static String say(String iso) { LocalDate d = LocalDate.parse(iso); return DAYS[d.getDayOfWeek().getValue()] + " " + d.getDayOfMonth() + " " + EN[d.getMonthValue() - 1]; }

    private static JSONObject news(String kind, String id, String title, String text) throws JSONException { return new JSONObject().put("kind", kind).put("id", id).put("title", title).put("text", text); }

    /** Once a course runs, the site may stop showing its start; then keep what was known. */
    static void keepStarts(JSONObject old, JSONObject now, JSONArray breaks) throws JSONException {
        Map<String, JSONObject> before = byId(old);
        for (JSONObject l : byId(now).values()) {
            JSONObject o = before.get(l.getString("id"));
            if (o == null || !l.getString("start").isEmpty() || o.getString("start").isEmpty()) continue;
            int count = Math.max(l.getInt("count"), o.getInt("count"));
            l.put("start", o.getString("start")).put("count", count).put("dates", dates(LocalDate.parse(o.getString("start")), count, l.getBoolean("single"), breaks));
        }
    }

    /** What changed for the starred lessons, plus new parties and a new season. */
    static JSONArray changes(JSONObject old, JSONObject now, JSONArray stars, LocalDate today) throws JSONException {
        JSONArray out = new JSONArray();
        Map<String, JSONObject> a = byId(old), b = byId(now);
        if (a.isEmpty() || b.isEmpty()) return out;
        Set<String> seasons = new HashSet<>(), known = new HashSet<>();
        for (int i = 0; i < now.getJSONArray("periods").length(); i++) seasons.add(now.getJSONArray("periods").getJSONObject(i).getString("id"));
        for (int i = 0; i < old.getJSONArray("periods").length(); i++) known.add(old.getJSONArray("periods").getJSONObject(i).getString("id"));
        for (String id : set(stars)) {
            JSONObject o = a.get(id), n = b.get(id);
            if (o == null) continue;
            JSONArray d = o.getJSONArray("dates");
            if (d.length() > 0 && LocalDate.parse(d.getString(d.length() - 1)).isBefore(today)) continue; // it is over
            String name = o.getString("title");
            if (n == null) {
                if (seasons.contains(o.getString("period"))) out.put(news("gone", id, name + " is no longer on the timetable", "It was on " + DAYS[o.getInt("day")] + " at " + o.getString("time") + ". Ask the school what happened."));
                continue;
            }
            List<String> w = new ArrayList<>();
            boolean moved = o.getInt("day") != n.getInt("day") || !o.getString("time").equals(n.getString("time"));
            if (moved) w.add("Now " + DAYS[n.getInt("day")] + " at " + n.getString("time") + ", was " + DAYS[o.getInt("day")] + " at " + o.getString("time") + ".");
            if (!o.getString("room").equals(n.getString("room")) && !n.getString("room").isEmpty()) w.add("Now in " + n.getString("room") + (o.getString("room").isEmpty() ? "." : ", was " + o.getString("room") + "."));
            if (!o.getString("who").equals(n.getString("who")) && !n.getString("who").isEmpty()) w.add("Now with " + n.getString("who") + (o.getString("who").isEmpty() ? "." : ", was " + o.getString("who") + "."));
            if (!o.getString("start").equals(n.getString("start")) && !n.getString("start").isEmpty()) w.add((n.getBoolean("single") ? "Now on " : "Now starts ") + say(n.getString("start")) + ".");
            else if (!moved && !o.getJSONArray("dates").toString().equals(n.getJSONArray("dates").toString())) w.add("The lesson dates changed, open the lesson to see them.");
            if (n.getBoolean("full") && !o.getBoolean("full")) w.add("You can't sign up any more, so it is probably full.");
            if (!w.isEmpty()) out.put(news("changed", id, name + " changed", String.join(" ", w)));
        }
        for (int i = 0; i < now.getJSONArray("periods").length(); i++) {
            JSONObject p = now.getJSONArray("periods").getJSONObject(i);
            if (!known.isEmpty() && !known.contains(p.getString("id"))) out.put(news("season", "", "A new timetable is out", p.getString("name")));
        }
        // A next ticket round of the same party is not a new party.
        Set<String> had = new HashSet<>();
        for (JSONObject o : a.values()) if (!o.getString("kind").equals("lesson")) had.add(o.getString("start") + o.optBoolean("workshop"));
        List<JSONObject> fresh = new ArrayList<>();
        for (JSONObject n : b.values())
            if (!n.getString("kind").equals("lesson") && !a.containsKey(n.getString("id")) && !n.getString("start").isEmpty() && !LocalDate.parse(n.getString("start")).isBefore(today) && had.add(n.getString("start") + n.optBoolean("workshop"))) fresh.add(n);
        fresh.sort((x, y) -> (x.optString("start") + x.optString("time")).compareTo(y.optString("start") + y.optString("time")));
        if (fresh.size() > 3) out.put(news("party", "", fresh.size() + " new parties", "The first is " + fresh.get(0).getString("title") + " on " + say(fresh.get(0).getString("start")) + "."));
        else for (JSONObject n : fresh) out.put(news("party", n.getString("id"), "New: " + n.getString("title"), say(n.getString("start")) + " at " + n.getString("time") + (n.getString("price").isEmpty() ? "" : ", " + n.getString("price")) + "."));
        return out;
    }

    static final class Due {
        final JSONObject lesson; final LocalDateTime at, starts;
        Due(JSONObject lesson, LocalDateTime starts, int lead) { this.lesson = lesson; this.starts = starts; at = starts.minusMinutes(lead); }
    }

    /** The first reminder of a starred lesson or party after this moment, or null. */
    static Due next(JSONObject data, JSONArray stars, int lead, LocalDateTime after) throws JSONException {
        Due best = null;
        Set<String> s = set(stars);
        for (JSONObject l : all(data)) {
            if (!s.contains(l.getString("id"))) continue;
            JSONArray d = l.getJSONArray("dates");
            for (int i = 0; i < d.length(); i++) {
                Due x = new Due(l, LocalDateTime.of(LocalDate.parse(d.getString(i)), LocalTime.parse(l.getString("time"))), lead);
                if (x.at.isAfter(after) && (best == null || x.at.isBefore(best.at) || x.at.equals(best.at) && x.lesson.getString("id").compareTo(best.lesson.getString("id")) < 0)) best = x;
            }
        }
        return best;
    }

    // ---------- the widget ----------
    /** Official school holidays for region Midden, which Leiderdorp is in (rijksoverheid.nl). The breaks of the dance school itself come from its own page. */
    static final String HOLIDAYS = "[[\"2026-10-17\",\"2026-10-25\"],[\"2026-12-19\",\"2027-01-03\"],[\"2027-02-20\",\"2027-02-28\"],[\"2027-04-24\",\"2027-05-02\"],[\"2027-07-17\",\"2027-08-29\"],[\"2027-10-16\",\"2027-10-24\"],[\"2027-12-25\",\"2028-01-09\"],[\"2028-02-26\",\"2028-03-05\"],[\"2028-04-29\",\"2028-05-07\"],[\"2028-07-08\",\"2028-08-20\"]]";
    /** A lesson stays in view until an hour after its start. */
    static final int STAYS = 60;

    /** The starred lessons and parties to come, soonest first. */
    static List<Due> coming(JSONObject data, JSONArray stars, LocalDateTime now, int max) throws JSONException {
        List<Due> out = new ArrayList<>();
        Set<String> s = set(stars);
        for (JSONObject l : all(data)) if (s.contains(l.getString("id"))) {
            JSONArray d = l.getJSONArray("dates");
            for (int i = 0; i < d.length(); i++) {
                Due x = new Due(l, LocalDateTime.of(LocalDate.parse(d.getString(i)), LocalTime.parse(l.getString("time"))), 0);
                if (x.starts.plusMinutes(STAYS).isAfter(now)) out.add(x);
            }
        }
        out.sort((x, y) -> x.starts.equals(y.starts) ? x.lesson.optString("id").compareTo(y.lesson.optString("id")) : x.starts.compareTo(y.starts));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    /** When the widget has to be drawn again: a lesson starts or is over, or a new day begins. */
    static LocalDateTime redraw(List<Due> coming, LocalDateTime now) {
        LocalDateTime t = now.toLocalDate().plusDays(1).atStartOfDay();
        for (Due d : coming) for (LocalDateTime x : new LocalDateTime[]{d.starts, d.starts.plusMinutes(STAYS)}) if (x.isAfter(now) && x.isBefore(t)) t = x;
        return t;
    }

    /** "Now", "Today", "Tomorrow", "Monday 11 January" or, where there is little room, "Mon 11 Jan". */
    static String day(LocalDateTime starts, LocalDateTime now, boolean brief) {
        long n = ChronoUnit.DAYS.between(now.toLocalDate(), starts.toLocalDate());
        if (!starts.isAfter(now)) return "Now";
        if (n < 2) return n == 0 ? "Today" : "Tomorrow";
        String[] w = say(starts.toLocalDate().toString()).split(" ");
        return brief ? w[0].substring(0, 3) + " " + w[1] + " " + w[2].substring(0, 3) : String.join(" ", w);
    }

    /** "Studio 2 Black, lesson 3/10", or a warning when the school may be closed that day. */
    static String place(Due d, JSONArray breaks) throws JSONException {
        JSONObject l = d.lesson;
        JSONArray dates = l.getJSONArray("dates");
        String room = l.optString("room"), nth = "";
        if (l.getString("kind").equals("lesson") && dates.length() > 1) {
            LocalDate day = d.starts.toLocalDate();
            if (off(day, new JSONArray(HOLIDAYS)) && !off(day, breaks)) return "School holiday: check with the school";
            for (int i = 0; i < dates.length(); i++) if (dates.getString(i).equals(day.toString())) nth = "lesson " + (i + 1) + "/" + dates.length();
        }
        return room + (room.isEmpty() || nth.isEmpty() ? "" : ", ") + nth;
    }

    /** All starred lessons whose reminder falls in (from, to]. */
    static List<Due> due(JSONObject data, JSONArray stars, int lead, LocalDateTime from, LocalDateTime to) throws JSONException {
        List<Due> out = new ArrayList<>();
        Set<String> s = set(stars);
        for (JSONObject l : all(data)) if (s.contains(l.getString("id"))) {
            JSONArray d = l.getJSONArray("dates");
            for (int i = 0; i < d.length(); i++) {
                Due x = new Due(l, LocalDateTime.of(LocalDate.parse(d.getString(i)), LocalTime.parse(l.getString("time"))), lead);
                if (x.at.isAfter(from) && !x.at.isAfter(to) && x.starts.isAfter(to)) out.add(x);
            }
        }
        return out;
    }
}
