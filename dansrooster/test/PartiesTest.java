package io.github.zonnestralen.dansrooster;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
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

    public static void main(String[] a) {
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
