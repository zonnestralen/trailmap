package io.github.zonnestralen.dansrooster;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** java ... LogicTest [test/timetable.html] [--live] [--json out.json] */
public class LogicTest {
    static int bad = 0;
    static void is(String what, Object got, Object want) {
        boolean ok = String.valueOf(got).equals(String.valueOf(want));
        if (!ok) bad++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got " + got + ", wanted " + want));
    }
    static Map<String, JSONObject> map(JSONObject d) { Map<String, JSONObject> m = new HashMap<>(); for (Object o : d.getJSONArray("lessons")) m.put(((JSONObject) o).getString("id"), (JSONObject) o); return m; }
    static JSONObject copy(JSONObject d) { return new JSONObject(d.toString()); }

    static final LocalDate TODAY = LocalDate.of(2026, 12, 23);
    static final String PAGE = "<p><strong>Er zijn geen lessen op:<br></strong>Maandag 22 februari t/m vrijdag 26 februari 2027 (Voorjaarsvakantie).<br>De lessen schuiven door en hoeven niet ingehaald te worden!</p>";

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("--live")) { live(); System.exit(bad > 0 ? 1 : 0); }
        String html = new String(Files.readAllBytes(Paths.get(a[0])), StandardCharsets.UTF_8);
        JSONArray breaks = Logic.breaks(PAGE, TODAY);
        is("spring break", breaks, "[[\"2027-02-22\",\"2027-02-26\"]]");
        is("a break with two months and a loose day", Logic.breaks("Er zijn geen lessen op: 21 december t/m vrijdag 3 januari, maandag 5 april", LocalDate.of(2026, 11, 1)), "[[\"2026-12-21\",\"2027-01-03\"],[\"2027-04-05\",\"2027-04-05\"]]");
        is("no text about breaks", Logic.breaks("<p>Hallo</p>", TODAY), null);

        JSONObject d = Logic.parse(html, breaks, TODAY);
        Map<String, JSONObject> m = map(d);
        if (a.length > 2 && a[1].equals("--json")) Files.write(Paths.get(a[2]), d.put("breaks", breaks).toString().getBytes(StandardCharsets.UTF_8));
        int lessons = 0, parties = 0, trials = 0;
        for (JSONObject l : m.values()) switch (l.getString("kind")) { case "lesson": lessons++; break; case "party": parties++; break; default: trials++; }
        is("lessons, parties, trial evenings", lessons + " " + parties + " " + trials, "33 7 4");
        is("season", d.getJSONArray("periods").getJSONObject(0).getString("name"), "Lesseizoen en party's december 2026 t/m maart 2027");
        is("every entry is read", m.size(), d.getInt("all"));

        JSONObject s2 = m.get("8059");
        is("Salsa 2 on Monday", s2.getString("title") + "|" + s2.getInt("day") + "|" + s2.getString("time") + "|" + s2.getString("who") + "|" + s2.getString("room") + "|" + s2.getString("price"), "Salsa 2|1|19:00|Windert & Angelique|Studio 2 Black|€ 170,00");
        is("ten Mondays around the break", s2.getJSONArray("dates"), "[\"2027-01-11\",\"2027-01-18\",\"2027-01-25\",\"2027-02-01\",\"2027-02-08\",\"2027-02-15\",\"2027-03-01\",\"2027-03-08\",\"2027-03-15\",\"2027-03-22\"]");
        is("six Wednesdays, the last on 17 February as the school writes", m.get("8072").getJSONArray("dates").getString(5), "2027-02-17");
        is("Sundays are not in the break", m.get("8075").getJSONArray("dates").getString(9), "2027-03-21");
        String[][] sorted = {{"8059", "la 1 2"}, {"8065", "la 2 4"}, {"8068", "la 3 6"}, {"8073", "la 3 Plus"}, {"8079", "la 1 1 fast"}, {"8070", "cuban 2 Mid"}, {"8069", "cuban 1 Basics"}, {"8057", "rueda 1 Basics"}, {"8056", "rueda 3 Adv."}, {"8072", "lady 2 Choreo"},
            {"8047", "fusion 2 Mid 2"}, {"8044", "fusion 3 Adv."}, {"8046", "fusion 1 Beg. 3"}, {"8042", "domin 1 Basics"}, {"8043", "domin 2 3"}, {"8051", "kizomba 2 Mid 3"}, {"8055", "kizomba 1 Beg. 1"}, {"8049", "brazil 0 Open"}, {"8048", "brazil 0 Open"}, {"8050", "belly 1 Basics"}, {"8053", "belly 2 Mid+"}};
        for (String[] s : sorted) { JSONObject l = m.get(s[0]); is(l.getString("title"), l.getString("style") + " " + l.getInt("level") + " " + l.getString("short"), s[1]); }

        String[][] events = {{"8038", "Intro Cuban Salsa workshop incl. Latin Tuesday party|Early bird|2026-12-29|true"}, {"8019", "Latin Tuesday \"End of the Year\" party|Regular ticket|2026-12-29|false"}, {"8040", "Latin Tuesday party \"vroege editie\"|Early bird|2027-01-05|false"},
            {"8036", "Latin Sunday Christmas party edition|2e ronde tickets|2026-12-27|false"}, {"8015", "Gratis proeflessen/demo's||2027-01-04|false"}};
        for (String[] e : events) { JSONObject l = m.get(e[0]); is(e[0], l.getString("title") + "|" + l.getString("ticket") + "|" + l.getString("start") + "|" + l.getBoolean("workshop"), e[1]); }
        is("Sunday party is on day 7", m.get("8036").getInt("day"), 7);
        is("party without a teacher", m.get("8036").getString("who") + "|" + m.get("8036").getString("room"), "|Studio 5 Gold");

        is("a lesson somewhere else", m.get("8048").getString("who") + "|" + m.get("8048").getString("room") + "|" + m.get("8048").getString("where"), "Manodj|House of Talents|House of Talents, Leiden");
        is("a lesson at the school", s2.getString("where"), Logic.HOME);
        is("five Wednesdays in March", m.get("8049").getJSONArray("dates"), "[\"2027-03-03\",\"2027-03-10\",\"2027-03-17\",\"2027-03-24\",\"2027-03-31\"]");
        JSONObject salsa = copy(d); for (int i = salsa.getJSONArray("lessons").length() - 1; i >= 0; i--) if (salsa.getJSONArray("lessons").getJSONObject(i).optString("style").matches("fusion|domin|kizomba|brazil|belly")) salsa.getJSONArray("lessons").remove(i);
        is("the update to all styles brings no messages", Logic.changes(salsa, d, new JSONArray("[\"8059\"]"), TODAY).length(), 0);
        is("end of a lesson", Logic.end(s2, ""), "20:00");
        is("end of a long lesson", Logic.end(m.get("8079"), "6 lessen van 1,5 uur = 9 lesuren"), "22:15");
        is("end of a trial evening", Logic.end(m.get("8015"), ""), "22:15");
        is("workshop and party after it", Logic.end(m.get("8038"), "19.30 - 20.30 intro workshop 20.30 - 00.30 salsa, bachata en kizomba party"), "00:30");
        is("Latin Sunday", Logic.end(m.get("8035"), "13.30 uur deur open 14.00 uur workshop Latin Sunday van 15.00 - 19.00 uur"), "19:00");
        is("party without times", Logic.end(m.get("8036"), "gezellig"), "");
        is("description", Logic.text("<p>Salsa &ldquo;op de lijn&rdquo;<br style=\"font-size: 14px;\" />samen&nbsp;dansen</p>\n<ul><li>een</li><li>twee</li></ul><script>x</script>"), "Salsa \"op de lijn\"\nsamen dansen\n\n• een\n• twee");

        // changes
        JSONArray stars = new JSONArray("[\"8059\",\"8070\",\"8036\"]");
        is("nothing changed", Logic.changes(d, copy(d), stars, TODAY).length(), 0);
        is("first time", Logic.changes(new JSONObject(), d, stars, TODAY).length(), 0);
        JSONObject n = Logic.parse(html.replace("<strong>19:00</strong>", "<strong>19:15</strong>"), breaks, TODAY);
        JSONArray c = Logic.changes(d, n, stars, TODAY);
        is("one starred lesson moved", c.length() + c.getJSONObject(0).getString("text"), "1Now Monday at 19:15, was Monday at 19:00.");
        n = copy(d); JSONArray l = n.getJSONArray("lessons");
        for (int i = l.length() - 1; i >= 0; i--) { String id = l.getJSONObject(i).getString("id"); if (id.equals("8070")) l.remove(i); if (id.equals("8059")) l.getJSONObject(i).put("full", true).put("room", "Studio 3 Red").put("who", "Vivian"); }
        l.put(copy(m.get("8083")).put("id", "9001").put("start", "2027-01-19").put("title", "Latin Tuesday party")).put(copy(m.get("8036")).put("id", "9002").put("ticket", "Late"));
        c = Logic.changes(d, n, stars, TODAY);
        String all = c.toString();
        is("gone, changed and one new party", c.length() + " " + all.contains("Salsa Cubaans intermediate is no longer") + all.contains("Now in Studio 3 Red, was Studio 2 Black. Now with Vivian, was Windert & Angelique. You can't sign up") + all.contains("Tuesday 19 January at 21:00, "), "3 truetruetrue");
        is("season over: not reported as gone", Logic.changes(d, copy(d).put("lessons", new JSONArray().put(m.get("8061"))).put("periods", new JSONArray("[{\"id\":\"400\",\"name\":\"Voorjaar\"}]")), stars, TODAY).toString().contains("no longer"), false);
        is("next year the past course is quiet", Logic.changes(d, copy(d).put("lessons", new JSONArray().put(m.get("8061"))), stars, LocalDate.of(2027, 4, 1)).length(), 0);
        n = Logic.parse(html.replace("start 11 januari", "bezig"), breaks, TODAY); Logic.keepStarts(d, n, breaks);
        is("start kept when the site drops it", Logic.changes(d, n, stars, TODAY).length() + " " + map(n).get("8059").getJSONArray("dates").length(), "0 10");
        is("year in January", Logic.parse(html, breaks, LocalDate.of(2027, 1, 20)).getJSONArray("lessons").toString(), d.getJSONArray("lessons").toString());

        // reminders
        LocalDateTime t = LocalDateTime.of(TODAY, LocalTime.NOON);
        is("first reminder: Sunday's party", Logic.next(d, stars, 60, t).at, "2026-12-27T14:00");
        is("then Salsa 2", Logic.next(d, stars, 60, LocalDateTime.parse("2026-12-27T14:00")).at, "2027-01-11T18:00");
        is("none in the break", Logic.next(d, new JSONArray("[\"8059\"]"), 60, LocalDateTime.parse("2027-02-15T18:00")).at, "2027-03-01T18:00");
        is("due", Logic.due(d, stars, 60, LocalDateTime.parse("2027-01-11T17:59"), LocalDateTime.parse("2027-01-11T18:08")).size(), 1);
        is("too late to remind", Logic.due(d, stars, 60, LocalDateTime.parse("2027-01-11T17:59"), LocalDateTime.parse("2027-01-11T19:30")).size(), 0);
        is("no stars", Logic.next(d, new JSONArray(), 60, t), null);

        // widget
        LocalDateTime w = LocalDateTime.parse("2027-01-11T19:30");
        List<Logic.Due> next = Logic.coming(d, new JSONArray("[\"8059\",\"8068\",\"8061\"]"), w, 4);
        StringBuilder b = new StringBuilder(); for (Logic.Due x : next) b.append(x.lesson.getString("title")).append(' ').append(Logic.day(x.starts, w, true)).append("; ");
        is("coming lessons", b, "Salsa 2 Now; Salsa 6 Today; Salsa 1 beginners Tomorrow; Salsa 2 Mon 18 Jan; ");
        is("long day", Logic.day(next.get(3).starts, w, false), "Monday 18 January");
        is("place", Logic.place(next.get(3), breaks), "Studio 2 Black, lesson 2/10");
        is("drawn again when the lesson is over", Logic.redraw(next, w), "2027-01-11T20:00");
        is("drawn again at midnight", Logic.redraw(next, LocalDateTime.parse("2027-01-11T21:10")), "2027-01-12T00:00");
        is("a lesson is gone after an hour", Logic.coming(d, new JSONArray("[\"8059\"]"), LocalDateTime.parse("2027-01-11T20:00"), 1).get(0).starts, "2027-01-18T19:00");
        String sunday = null; for (JSONObject x : m.values()) if (x.getString("kind").equals("lesson") && x.getInt("day") == 7) sunday = x.getString("id");
        is("school holiday that the school does not list", Logic.place(Logic.coming(d, new JSONArray().put(sunday), LocalDateTime.parse("2027-02-20T12:00"), 1).get(0), breaks), "School holiday: check with the school");
        is("nothing starred", Logic.coming(d, new JSONArray(), w, 4).size(), 0);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad > 0 ? 1 : 0);
    }

    static String get(String url, String post) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(30000); h.setRequestProperty("User-Agent", "Dansrooster (Android)");
        if (post != null) { h.setDoOutput(true); h.setRequestProperty("X-Requested-With", "XMLHttpRequest"); h.getOutputStream().write(post.getBytes(StandardCharsets.UTF_8)); }
        System.out.println(url + " answers " + h.getResponseCode());
        try (InputStream in = h.getInputStream()) { ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] x = new byte[8192]; for (int n; (n = in.read(x)) > 0; ) b.write(x, 0, n); return b.toString("UTF-8"); }
    }

    /** Does the real site still look the way this app expects? */
    static void live() throws Exception {
        LocalDate now = LocalDate.now();
        JSONArray breaks = Logic.breaks(get("https://dosbailadores.nl/lesrooster/", null), now);
        System.out.println("breaks: " + breaks);
        JSONObject d = Logic.parse(get("https://widget.danceadmin.com/widget/class-schedule/dosbailadores/", null), breaks == null ? new JSONArray() : breaks, now);
        for (JSONObject l : map(d).values()) System.out.println(l.getString("kind") + " " + l.optString("style") + " " + l.getString("title") + " | " + l.getInt("day") + " " + l.getString("time") + " | " + l.getString("who") + " | " + l.getString("room") + " | " + l.getString("start") + " x" + l.getInt("count") + (l.getBoolean("full") ? " | full" : ""));
        is("live timetable is read completely", d.getInt("all") > 0 && d.getJSONArray("lessons").length() == d.getInt("all"), true);
        String id = d.getJSONArray("lessons").getJSONObject(0).getString("id");
        is("live description", new JSONObject(get("https://widget.danceadmin.com/frontend/widgets/class-schedule/ajax/get_lesson_info.php", "lesson_id=" + id + "&token=dosbailadores&lang=nl")).has("info"), true);
    }
}
