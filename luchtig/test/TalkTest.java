package io.github.zonnestralen.luchtig;

import io.github.zonnestralen.car.Tile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Plain Java checks of what the car tiles say. */
public class TalkTest {
    static int bad = 0, n = 0;

    static void is(String what, Object got, Object want) {
        n++;
        if (!String.valueOf(got).equals(String.valueOf(want))) { bad++; System.out.println("FAIL " + what + ":\n  got  " + got + "\n  want " + want); }
    }

    static double[] r(double... first) {
        double[] r = new double[LuchtigTalk.QUARTERS];
        System.arraycopy(first, 0, r, 0, first.length);
        return r;
    }

    public static void main(String[] a) throws Exception {
        long t = LogicTest.T0; // 09:00
        Tile x = LuchtigTalk.rainTile("Leiderdorp", r(), t);
        is("dry", x.speech, "In Leiderdorp it stays dry for the next six hours.");
        is("dry until", x.big + " " + x.low, "dry until 15:00");
        x = LuchtigTalk.rainTile("Leiderdorp", r(0, 0, 2, 0, 2, 0, 0), t);
        is("a dry quarter does not end a shower", x.title + ", " + x.low, "Rain from 09:30, rain to 10:15");
        is("amount", x.speech, "In Leiderdorp it is dry until about 09:30. Then rain until about 10:15. In all 1.0 millimetres in six hours.");
        x = LuchtigTalk.rainTile("Leiderdorp", r(6, 6, 0, 0, 0, 0, .4), t);
        is("now, and again", x.speech, "Heavy rain in Leiderdorp now, until about 09:30. More rain follows later. In all 3.1 millimetres in six hours.");
        double[] all = new double[LuchtigTalk.QUARTERS];
        java.util.Arrays.fill(all, .5);
        is("all day", LuchtigTalk.rainTile("Leiderdorp", all, t).title, "Rain for 6 hours");
        all[23] = .5;
        for (int i = 0; i < 20; i++) all[i] = 0;
        is("still raining at the end", LuchtigTalk.rainTile("Leiderdorp", all, t).speech, "In Leiderdorp it is dry until about 14:00. Then light rain. In all 0.5 millimetres in six hours.");
        java.util.Arrays.fill(all, Double.NaN);
        try { LuchtigTalk.rainTile("Leiderdorp", all, t); is("nothing known", "a tile", "an error"); } catch (Exception e) { is("nothing known", e.getMessage(), "No rain forecast now"); }
        double[] q = LuchtigTalk.rain(LogicTest.om(8, 6, 20, 40, 1.2, 61), null, t);
        is("quarters from the forecast", q[0] + " " + q[23], "1.2 1.2");

        JSONObject om = LogicTest.om(8, 6, 32, 58, 0, 3);
        JSONArray dir = new JSONArray();
        for (int i = 0; i < 24; i++) dir.put(350);
        om.getJSONObject("hourly").put("wind_direction_10m", dir);
        x = LuchtigTalk.wind("Leiderdorp", om, t);
        is("wind", x.speech, "Wind in Leiderdorp: 5 Beaufort from the north. It won't get stronger in the next six hours. Gusts up to 58 kilometres an hour.");
        om.getJSONObject("hourly").getJSONArray("wind_speed_10m").put(9, 55);
        is("stronger later", LuchtigTalk.wind("Leiderdorp", om, t).sub, "Up to 7 Bft at 12:00");

        JSONObject cfg = new JSONObject("{\"commuteDays\":[1,2,3,4,5],\"commuteTime\":\"17:00\"}");
        long five = t + 8 * 3600;
        is("morning: this afternoon", LuchtigTalk.departure(t, cfg), five);
        is("half past four: now", LuchtigTalk.departure(five - 1800, cfg), five - 1800);
        is("on the road", LuchtigTalk.departure(five + 3600, cfg), five + 3600);
        is("evening: tomorrow", LuchtigTalk.departure(five + 4 * 3600, cfg), five + 86400);
        JSONObject d = new JSONObject().put("alert", true).put("title", "Rain and strong wind").put("text", "Rain near Rotterdam 17:05 to 17:40, 1.2 mm. Wind 7 Bft near Leiderdorp, gusts 80 km/h.").put("at", five);
        x = LuchtigTalk.drive(d, t);
        is("drive", x.speech, "Drive home, leaving at 17:00: rain and strong wind. Rain near Rotterdam 17:05 to 17:40, 1.2 millimetres. Wind 7 Beaufort near Leiderdorp, gusts 80 kilometres an hour.");
        is("tomorrow", LuchtigTalk.drive(d.put("at", five + 86400), five + 5 * 3600).sub, "Leaving next, 17:00");
        is("now", LuchtigTalk.drive(d.put("at", five), five).sub, "If you drive now");

        System.out.println(n - bad + " of " + n + " talk checks passed");
        if (bad > 0) System.exit(1);
    }
}
