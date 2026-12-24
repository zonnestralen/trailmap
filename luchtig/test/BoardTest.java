package io.github.zonnestralen.luchtig;

import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Plain Java checks of what the home-screen widget says. */
public class BoardTest {
    static int bad = 0, n = 0;

    static void is(String what, Object got, Object want) {
        n++;
        if (!String.valueOf(got).equals(String.valueOf(want))) { bad++; System.out.println("FAIL " + what + ":\n  got  " + got + "\n  want " + want); }
    }

    static JSONObject station(String name, double lat, double lon, Object temp, String at) throws Exception {
        return new JSONObject().put("stationname", name).put("lat", lat).put("lon", lon).put("temperature", temp).put("timestamp", at).put("windspeed", 9.0).put("winddirectiondegrees", 225);
    }

    public static void main(String[] a) throws Exception {
        long t = LogicTest.T0; // 09:00
        String day = new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date(t * 1000));

        // Where to look
        JSONObject cfg = new JSONObject("{\"locMode\":\"gps\",\"home\":{\"name\":\"Leiderdorp\",\"lat\":52.158,\"lon\":4.529}}"), seen = new JSONObject().put("lat", 51.9).put("lon", 4.5).put("t", t - 3600);
        is("the phone's place", Board.place(cfg, seen, t).optString("name"), "My location");
        is("too long ago", Board.place(cfg, seen, t + 3 * 3600).optString("name"), "Leiderdorp");
        is("never seen", Board.place(cfg, new JSONObject(), t).optString("name"), "Leiderdorp");
        is("fixed place chosen", Board.place(new JSONObject(cfg.toString()).put("locMode", "fixed"), seen, t).optString("name"), "Leiderdorp");

        // The station
        JSONArray l = new JSONArray().put(station("De Bilt", 52.10, 5.18, 5.0, day + "T09:00:00")).put(station("Voorschoten", 52.12, 4.43, 7.4, day + "T08:50:00"));
        JSONObject feed = new JSONObject().put("actual", new JSONObject().put("stationmeasurements", l));
        is("nearest station", Board.station(feed, 52.158, 4.529, t).optString("stationname"), "Voorschoten");
        l.getJSONObject(1).put("timestamp", day + "T06:00:00");
        is("an old measurement does not count", Board.station(feed, 52.158, 4.529, t).optString("stationname"), "De Bilt");
        l.getJSONObject(1).put("timestamp", day + "T09:00:00").put("temperature", JSONObject.NULL);
        is("nor one without a temperature", Board.station(feed, 52.158, 4.529, t).optString("stationname"), "De Bilt");
        is("none near", Board.station(feed, 48, 2, t), "null");
        is("no feed", Board.station(null, 52, 4, t), "null");

        // Now and the coming hours
        JSONObject dry = LogicTest.om(8, 6, 20, 40, 0, 2), wet = LogicTest.om(8, 6, 20, 40, 1.2, 61);
        JSONObject o = Board.make("Leiderdorp", dry, null, null, t);
        is("forecast only", o.optInt("temp") + " " + o.optString("facts").replaceAll(" [NESW]+$", ""), "8 Feels like 6°, 4 Bft");
        is("dry", o.optString("rain") + o.optBoolean("dry") + o.optString("total"), "Dry until at least 15:00true");
        is("strip", o.optJSONArray("strip").length() + " from " + Logic.clock(o.optJSONArray("strip").getJSONObject(0).optLong("t")), "6 from 10:00");
        o = Board.make("Leiderdorp", wet, null, station("x", 52, 4, -0.6, ""), t);
        is("measured beats forecast", o.optInt("temp") + " " + o.optString("facts"), "-1 Feels like 6°, 5 Bft SW");
        is("rain all along", o.optString("rain") + " " + o.optBoolean("dry") + " " + o.optJSONArray("bars").length(), "Rain until at least 15:00 false 24");
        List<double[]> radar = Logic.raintext("000|09:00\r\n000|09:05\r\n077|09:10\r\n077|09:15", t);
        is("radar reaches to", Logic.clock(Board.make("x", dry, radar, null, t).optLong("radarTo")), "09:20");
        try { Board.make("x", dry, null, null, t + 40 * 86400L); is("outside the forecast", "a board", "an error"); } catch (Exception e) { is("outside the forecast", e.getMessage(), "No forecast now"); }
        is("survives being saved", new JSONObject(o.toString()).optString("rain"), o.optString("rain"));

        // Rows
        JSONObject r = new JSONObject().put("at", t + 600).put("score", 4).put("line", "4/10: dry, but overcast. Skip it.");
        is("run", Board.run(r, t).optString("name") + "|" + Board.run(r, t).optString("text"), "Run 09:10|4/10, dry, but overcast");
        r.put("line", "8/10: dry, 7°C, wind 3 Bft. Go!").put("score", 8);
        is("good run", Board.run(r, t).optString("text") + Board.run(r, t).optInt("tone"), "8/10, dry, 7°C, wind 3 Bft1");
        is("no run forecast", Board.run(new JSONObject().put("error", "x"), t), "null");
        JSONObject d = new JSONObject().put("at", t + 86400).put("alert", true).put("title", "Rain and strong wind");
        is("drive on another day", Board.drive(d, t).optString("name").matches("Drive (Mon|Tue|Wed|Thu|Fri|Sat|Sun) 09:00") + Board.drive(d, t).optString("text"), "trueRain and strong wind");
        is("clear drive", Board.drive(new JSONObject().put("at", t + 60).put("title", "Clear drive"), t).optString("text"), "Clear, no rain or strong wind");
        is("minus sign", Board.degrees(-3.4) + Board.degrees(-0.4), "−3°0°");

        System.out.println((n - bad) + " of " + n + " checks passed");
        if (bad > 0) System.exit(1);
    }
}
