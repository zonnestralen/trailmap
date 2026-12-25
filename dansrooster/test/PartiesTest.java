package io.github.zonnestralen.dansrooster;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** The rules for parties of other organisers. */
public class PartiesTest {
    static int bad = 0;
    static void is(String what, Object got, Object want) {
        boolean ok = String.valueOf(got).equals(String.valueOf(want));
        if (!ok) bad++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got " + got + ", wanted " + want));
    }
    static JSONObject p(String site, String title, String day, String place, String street, String city) {
        return Parties.party(site, title, LocalDate.parse(day), "21:00", "01:00", "Organiser", place, street, city, "€ 10", Parties.music(title, ""), "https://example.org");
    }

    static String site(String key, Parties.Get web, LocalDate today) throws Exception {
        for (String[] s : Parties.SITES) if (s[0].equals(key)) {
            JSONArray all = Parties.merge(new JSONArray(), key, Parties.read(s[0], s[1], s[3], new JSONArray(), web, today), today);
            StringBuilder b = new StringBuilder();
            for (Object o : all) { JSONObject p = (JSONObject) o; b.append(p.getString("start")).append(' ').append(p.getString("time")).append('-').append(p.getString("end")).append(" | ").append(p.getString("title")).append(" | ").append(p.getString("room")).append(" | ").append(p.getString("where")).append(" | ").append(p.getString("price")).append(" | ").append(p.getString("music")).append('\n'); }
            return b.toString().trim();
        }
        return null;
    }

    /** Saved pieces of the real pages of December 25, 2026. */
    static void pages() throws Exception {
        LocalDate day = LocalDate.of(2026, 12, 25);
        Map<String, String> m = new HashMap<>();
        String[][] f = {{"https://labodeguita.nl/events/", "bodeguita"}, {"https://el-monte-events.weticket.io/", "elmonte"}, {"https://el-monte-events.weticket.io/the-hague-salsa-night-the-latin-heart-beat-van-den-haag", "elmonte-night"}, {"https://el-monte-events.weticket.io/latin-party-the-church-winter-edition-1", "elmonte-church"},
            {"https://salsalis.weticket.io/", "salsalis"}, {"https://salsalis.weticket.io/salsalis-latin-sunday-new-year", "salsalis-newyear"}, {"https://have-fun.weticket.io/", "allfun"}, {"https://have-fun.weticket.io/latin-allfun-happy-new-year-party-1", "allfun-newyear"}, {"https://musicon.nl/programma/categorie/salsa/", "musicon"},
            {"https://leidseschouwburg-stadsgehoorzaal.nl/voorstelling/vrijmibo-salsa-friday/", "caat-sep"}, {"https://leidseschouwburg-stadsgehoorzaal.nl/voorstelling/salsa-friday-op-donderdag/", "caat-jan"}, {"https://www.bimhuis.nl/en/salsa-panorama", "bimhuis"}, {"https://www.bimhuis.nl/en/calendar/evelyn-dupuy", "bimhuis-dupuy"}, {"https://havefun.eu/", "havefun"}, {"https://nobel.nl/agenda", "nobel"}, {"https://nobel.nl/agenda/fiesta-macumba-23-jan-2027", "nobel-macumba"},
            {"https://leidseschouwburg-stadsgehoorzaal.nl/cafe-caat/", "caat"}, {"https://bailalo-con-garcia.weticket.io/", "bailalo"}, {"https://bailalo-con-garcia.weticket.io/bailalo-winter-wonderland", "bailalo-winter"}, {"https://www.paard.nl/en/event/", "paard"}, {"https://www.paard.nl/en/event/fiesta-macumba-16-1/", "paard-macumba"},
            {"https://www.minglemush.nl/events/", "minglemush"}, {"https://www.minglemush.nl/event2/lovumba-x-minglemush-grand-opening/2026-12-26/", "minglemush-lovumba"}, {"https://galeriecafeleidselente.nl/wp-json/wp/v2/ajde_events?per_page=100&_fields=link,title,content", "leidselente"}, {"https://galeriecafeleidselente.nl/events/latin-dinner-party/", "leidselente-latin"}};
        for (String[] x : f) m.put(x[0], new String(Files.readAllBytes(Paths.get("test/parties/" + x[1] + ".html")), StandardCharsets.UTF_8));
        Parties.Get web = url -> { if (m.containsKey(url)) return m.get(url); if (url.contains("friday-night-social") || url.contains("snowworld")) return m.get("8") == null ? new String(Files.readAllBytes(Paths.get("test/parties/bodeguita-8jan.html")), StandardCharsets.UTF_8) : ""; if (url.contains("sunday-social")) return m.get("https://have-fun.weticket.io/latin-allfun-happy-new-year-party-1"); throw new Exception("gone " + url); };
        for (String[] s : Parties.SITES) System.out.println("== " + s[0] + "\n" + site(s[0], web, day));
        String social = "Friday Night Social | La Bodeguita | Kettingstraat 2, Den Haag | \u20ac 10 to \u20ac 15 | salsa";
        m.put("https://labodeguita.nl/events/", m.get("https://labodeguita.nl/events/") + "<footer>Kettingstraat 2 Den Haag</footer>");
        is("La Bodeguita, with SnowWorld", site("bodeguita", web, day), "2027-01-08 21:00-01:00 | " + social + "\n2027-01-15 21:00-01:00 | " + social + "\n2027-01-22 21:00-01:00 | " + social + "\n2027-01-29 21:00-01:00 | " + social + "\n2027-02-13 21:00-01:00 | SnowWorld – Valentine’s Edition | SnowWorld | Buytenparklaan 30, Zoetermeer | \u20ac 10 to \u20ac 15 | salsa");
        is("Nobel: the party, not the concert", site("nobel", web, day), "2027-01-23 23:00- | Fiesta Macumba | Nobel | Marktsteeg 8, Leiden | from \u20ac 14,50 | mix");
        is("Bailalo, at a club that names no town", site("bailalo", web, day), "2027-01-23 20:00-00:30 | Bailalo - Winter Wonderland | HKV Achilles | Pomonaplein 71, Den Haag | \u20ac 7,50 to \u20ac 12,50 | salsa");
        is("Paard: only the Latin night, in Dutch time", site("paard", web, day), "2027-01-16 23:30-04:30 | Fiesta Macumba | Paard | Prinsegracht 12, Den Haag |  | mix");
        is("MingleMush: only the Latin night", site("minglemush", web, day), "2026-12-26 21:00-03:00 | Lovumba x MingleMush Grand Opening | MingleMush | Anna van Buerenplein 712, Den Haag |  | mix");
        is("Leidse Lente in summer", site("leidselente", web, LocalDate.of(2026, 7, 1)), "2026-07-04 14:00-02:00 | Latin Dinner Party | Leidse Lente | Haagweg 4, Leiden |  | latin");
        is("Leidse Lente now", site("leidselente", web, day), "");
        is("Salsa Prisiri: every first Sunday", Parties.byHand(day).toString().split("Prisiri practice").length, 7);
        is("El Monte", site("elmonte", web, day).split("\n")[1], "2027-01-30 20:00-00:00 | Latin Party @The Church - Winter Edition | Helenastraat 8 | Helenastraat 8, Den Haag |  | latin");
        is("Salsalis", site("salsalis", web, day), "2027-01-10 16:00-21:00 | Latin Sunday New Year | 't Poelhuys | Vivaldistraat 4, Lisse | \u20ac 7,50 to \u20ac 12,50 | salsa");
        is("Bimhuis", site("bimhuis", web, day), "2026-12-27 21:00- | Salsa Panorama: Evelyn Dupuy | Bimhuis | Piet Heinkade 3, Amsterdam | \u20ac 19 to \u20ac 23 | salsa");
        is("Caat", site("caat", web, day), "2027-01-28 18:00-21:00 | Salsa Friday on Thursday | Caf\u00e9 Caat | Catharinahof, Leiden | Free | salsa");
        is("no Thursday party on New Year's Eve", site("thursday", web, day).substring(0, 22), "2027-01-07 19:15-23:15");
        is("Musicon's live night replaces the weekly one", Parties.tidy(Parties.merge(Parties.merge(new JSONArray(), "hand", Parties.byHand(LocalDate.of(2027, 1, 25)), LocalDate.of(2027, 1, 25)), "musicon", Parties.read("musicon", "Musicon", "https://musicon.nl/programma/categorie/salsa/", new JSONArray(), web, day), LocalDate.of(2027, 1, 25))).toString().split("2027-01-28-2100").length, 1);
        for (String[] s : Parties.SITES) { String got; try { site(s[0], url -> "<html>nothing here</html>", day); got = "read"; } catch (Exception e) { got = "refused"; } is(s[0] + ": another page is not taken for an empty agenda", got, "refused"); }
    }

    static void live() throws Exception {
        for (String[] s : Parties.SITES) try { System.out.println("== " + s[0] + "\n" + site(s[0], url -> LogicTest.get(url, null), LocalDate.now())); } catch (Exception e) { bad++; System.out.println("FAIL " + s[0] + ": " + e); }
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) { live(); System.exit(bad > 0 ? 1 : 0); }
        pages();
        for (String c : new String[]{"Leiderdorp", "Lisse", "Noordwijk", "Noordwijkerhout"}) is(c, Parties.region(c), "leiden");
        is("Scheveningen", Parties.region("Scheveningen"), "denhaag");
        is("Alphen a/d Rijn", Parties.region("Alphen a/d Rijn"), "alphen");
        is("outside the region", Parties.region("Zoetermeer") + Parties.region("Amsterdam"), "");

        is("salsa in the title", Parties.music("The Hague Salsa Night", ""), "salsa");
        is("salsa in the text", Parties.music("Friday Night Social", "Salsa in one room, bachata in the other"), "salsa");
        is("general Latin", Parties.music("Latin Party @The Church", ""), "latin");
        for (String t : new String[]{"Salsa Workshop", "Proefles salsa", "Salsa cursus", "Bachata Night", "Kizomba party", "Stand-up Comedy Night"}) is("left out: " + t, Parties.music(t, ""), "");
        is("workshop with a party", Parties.music("Salsa workshop + party", ""), "salsa");

        LocalDate today = LocalDate.of(2026, 12, 25);
        JSONArray one = Parties.merge(new JSONArray(), "a", Arrays.asList(p("a", "Salsa Night", "2027-01-06", "De Zaal", "", "Den Haag"), p("a", "Salsa Night", "2026-12-23", "De Zaal", "", "Den Haag"),
                p("a", "Salsa Night", "2027-01-07", "De Zaal", "", "Amsterdam"), p("a", "Salsa party", "2027-01-08", "DC Dance", "Rietschans 67", "Leiderdorp")), today);
        is("past, far away and Dos Bailadores are left out", one.length(), 1);
        JSONArray two = Parties.merge(one, "b", Arrays.asList(p("b", "Salsa party", "2027-01-06", "de zaal", "", "Den Haag"), p("b", "Salsa party", "2027-01-05", "Strand", "", "Noordwijk")), today);
        is("a party that two organisers announce shows once", two.length() + " " + two.getJSONObject(0).getString("city"), "2 Noordwijk");
        is("without an answer the saved parties stay", Parties.merge(two, "b", null, today).length(), 2);
        is("an empty agenda clears that site only", Parties.merge(two, "b", Arrays.asList(), today).length(), 1);
        is("cancelled", p("a", "Salsa Night GEANNULEERD", "2027-01-06", "Zaal", "", "Den Haag").getBoolean("cancelled"), true);

        JSONObject data = new JSONObject().put("lessons", new JSONArray()).put("events", two);
        JSONArray stars = new JSONArray().put(two.getJSONObject(1).getString("id"));
        is("reminder for a starred party elsewhere", Logic.next(data, stars, 60, LocalDateTime.parse("2026-12-25T12:00")).at, "2027-01-06T20:00");
        two.getJSONObject(1).put("cancelled", true);
        is("no reminder once it is cancelled", Logic.next(data, stars, 60, LocalDateTime.parse("2026-12-25T12:00")), null);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad > 0 ? 1 : 0);
    }
}
