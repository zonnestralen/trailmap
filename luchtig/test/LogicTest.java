package io.github.zonnestralen.luchtig;

import java.util.Calendar;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Plain Java checks of the alert rules: javac + java with org.json on the class path. */
public class LogicTest {
    static int bad = 0, n = 0;

    static void is(String what, Object got, Object want) {
        n++;
        if (!String.valueOf(got).equals(String.valueOf(want))) { bad++; System.out.println("FAIL " + what + ": got " + got + ", want " + want); }
    }

    static final long T0 = 1798012800L; // 2026-12-23 08:00 UTC, 09:00 in Amsterdam

    /** 24 hours of the same weather, starting 6 hours before T0. */
    static JSONObject om(double temp, double feels, double wind, double gust, double rainPerHour, int code) throws Exception {
        JSONObject h = new JSONObject();
        String[] k = {"time", "temperature_2m", "apparent_temperature", "dew_point_2m", "wind_speed_10m", "wind_gusts_10m", "precipitation", "precipitation_probability", "snowfall", "weather_code"};
        for (String x : k) h.put(x, new JSONArray());
        for (int i = -6; i < 18; i++) {
            double[] v = {T0 + i * 3600L, temp, feels, temp - 5, wind, gust, rainPerHour, 0, 0, code};
            for (int j = 0; j < k.length; j++) if (j == 0) h.getJSONArray(k[j]).put((long) v[0]); else h.getJSONArray(k[j]).put(v[j]);
        }
        return new JSONObject().put("hourly", h);
    }

    static JSONObject run(double temp, double feels, double windKmh, double rain) throws Exception {
        return Logic.run(Logic.window(om(temp, feels, windKmh, windKmh * 1.5, rain, 3), null, T0, T0 + 3600), new JSONObject());
    }

    static JSONObject drive(JSONObject a, JSONObject b, List<double[]> radar) throws Exception {
        return Logic.commute(new String[]{"Rotterdam", "Leiderdorp"},
                new Logic.Win[]{Logic.window(a, radar, T0, T0 + 3600), Logic.window(b, null, T0, T0 + 3600)}, new JSONObject());
    }

    static JSONObject sky(double low, double mid, double high, double visibility) throws Exception {
        JSONObject o = om(8, 5, 10, 15, 0, 3), h = o.getJSONObject("hourly");
        for (int i = 0; i < 24; i++) h.append("cloud_cover_low", low).append("cloud_cover_mid", mid).append("cloud_cover_high", high).append("visibility", visibility);
        return o;
    }

    static JSONObject skyFeel(double feels, double low) throws Exception {
        JSONObject o = sky(low, 0, 0, 20000);
        JSONArray f = new JSONArray();
        for (int i = 0; i < 24; i++) f.put(feels);
        o.getJSONObject("hourly").put("apparent_temperature", f);
        return o;
    }

    static JSONObject feel(double feels, double low, String cfg) throws Exception {
        return Logic.run(Logic.window(skyFeel(feels, low), null, T0, T0 + 3600), new JSONObject(cfg));
    }

    public static void main(String[] x) throws Exception {
        int[] kmh = {0, 1, 5, 6, 19, 28, 29, 38, 39, 49, 50, 61, 62, 74, 75, 118}, b = {0, 1, 1, 2, 3, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 12};
        for (int i = 0; i < kmh.length; i++) is("bft " + kmh[i], Logic.bft(kmh[i]), b[i]);

        // Run score
        is("perfect", run(7, 5, 15, 0).getString("line"), "10/10: dry, 7°C, wind 3 Bft. Go!");
        is("5 bft", run(10, 8, 30, 0).getInt("score"), 7);
        is("6 bft", run(10, 8, 40, 0).getInt("score"), 5);
        is("7 bft is 3 at most", run(12, 12, 55, 0).getInt("score"), 3);
        is("9 bft", run(12, 12, 80, 0).getInt("score") <= 3, true);
        is("a little rain costs a lot", run(10, 10, 10, 0.2).getInt("score") <= 6, true);
        is("heavy rain", run(10, 10, 10, 4).getInt("score"), 2);
        is("cold", run(-3, -8, 10, 0).getInt("score") < 7, true);
        is("hot", run(30, 31, 10, 0).getInt("score"), 6);
        for (int w = 0, last = 11; w < 100; w += 5) { int s = run(10, 10, w, 0).getInt("score"); is("never better with more wind " + w, s <= last && s >= 1, true); last = s; }
        is("no data", Logic.run(Logic.window(om(5, 5, 5, 5, 0, 1), null, T0 + 40 * 3600, T0 + 41 * 3600), new JSONObject()).has("error"), true);

        // Sunrise
        JSONObject on = new JSONObject("{\"feelsMin\":10}"), off = new JSONObject("{\"feelsMin\":10,\"sunBonus\":false}");
        Logic.Win cool = Logic.window(om(10, 5, 10, 15, 0, 3), null, T0, T0 + 3600), windy = Logic.window(om(10, 10, 40, 60, 0, 3), null, T0, T0 + 3600);
        is("5 under the best range, not poor by itself", Logic.run(cool, on).getInt("score"), 8);
        is("clear sunrise adds up to 10", Logic.run(cool, on, 1).getInt("score"), 10);
        is("maybe visible adds less", Logic.run(cool, new JSONObject("{\"feelsMin\":15}"), 0.4).getInt("score"), 7);
        String had = "";
        for (double p : new double[]{Double.NaN, 0, 0.2, 0.3, 0.5, 0.7, 0.8, 1}) had += Math.round(Logic.sunBonus(p) * 10) + " ";
        is("points for the chance of sun", had, "0 0 0 5 15 25 30 30 ");
        is("switched off", Logic.run(cool, off, 1).getInt("score"), 8);
        is("hidden sun adds nothing", Logic.run(cool, on, 0.1).getInt("score"), 8);
        is("never above 10", Logic.run(Logic.window(om(10, 10, 5, 8, 0, 3), null, T0, T0 + 3600), on, 1).getInt("score"), 10);
        is("a poor run gets it too", Logic.run(windy, on, 1).getInt("score"), Logic.run(windy, on).getInt("score") + 3);
        Logic.Win storm = Logic.window(om(10, 10, 55, 80, 0, 3), null, T0, T0 + 3600), rainy = Logic.window(om(10, 10, 10, 15, 1, 61), null, T0, T0 + 3600);
        is("hard wind stays at 3 at most", Logic.run(storm, on, 1).getInt("score") <= 3, true);
        is("rain costs the same", Logic.run(rainy, on, 1).getInt("score"), Logic.run(rainy, on).getInt("score") + 3);
        JSONObject clear = sky(0, 0, 0, 20000), low = sky(100, 0, 0, 20000);
        is("clear", Logic.sunChance(clear, clear, clear, T0), 1.0);
        is("low cloud", Logic.sunChance(low, low, clear, T0), 0.0);
        is("bank of low cloud in the east", Logic.sunChance(clear, low, clear, T0) < 0.5, true);
        is("thin high cloud", Logic.sunChance(sky(0, 0, 100, 20000), sky(0, 0, 100, 20000), sky(0, 0, 100, 20000), T0) >= 0.6, true);
        is("mid cloud far off", Logic.sunChance(clear, clear, sky(0, 100, 0, 20000), T0) < 0.5, true);
        is("fog", Logic.sunChance(sky(0, 0, 0, 300), clear, clear, T0) < 0.1, true);
        is("no cloud data", Double.isNaN(Logic.sunChance(om(1, 1, 1, 1, 0, 1), clear, clear, T0)), true);
        is("text", Logic.sunText(T0, 0.71), "Sunrise 09:00 likely visible (70%)");
        is("december azimuth", Math.abs(Logic.sunAzimuth(T0, 52.3) - 130) < 2, true);
        is("june azimuth", Math.abs(Logic.sunAzimuth(1782010800L, 52.3) - 49) < 2, true);
        is("80 km south-east", Math.round(Logic.away(52.3, 4.54, 80, 130)[0] * 100) + " " + Math.round(Logic.away(52.3, 4.54, 80, 130)[1] * 100), "5184 544");

        // Cold and overcast: poor running weather
        is("feels like 4", feel(4, 20, "{}").getString("line"), "4/10: dry, but feels like 4°C. Only if you must.");
        is("feels like 5 is fine", feel(5, 20, "{}").getInt("score"), 10);
        is("overcast", feel(10, 90, "{}").getString("line"), "4/10: dry, but overcast. Only if you must.");
        is("75% is not yet overcast", feel(10, 75, "{}").getInt("score"), 10);
        is("both", feel(4.5, 90, "{}").getString("line"), "3/10: dry, but overcast and feels like 4°C. Skip it.");
        is("both, reasons", feel(4, 90, "{\"feelsMin\":10}").getJSONArray("why").toString(), "[{\"text\":\"Cold: 2.4 points off\"},{\"text\":\"Cold and overcast: 3 at most\"}]");
        for (int t = 4, last = 5; t > -15; t--) { int s = feel(t, 0, "{}").getInt("score"); is("colder is never better " + t, s <= last && s >= 1, true); last = s; }
        is("much colder is lower", feel(-5, 0, "{}").getInt("score"), 2);
        is("other limits", feel(4, 90, "{\"coldBelow\":0,\"overcastFrom\":95}").getInt("score"), 10);
        JSONObject crisp = Logic.run(Logic.window(skyFeel(4, 0), null, T0, T0 + 3600), new JSONObject(), 1);
        is("cold but clear", crisp.getString("line"), "7/10: dry, but feels like 4°C. Good enough.");
        is("cold but clear, reasons", crisp.getJSONArray("why").toString().replaceAll("\\{\"text\":|\\}", ""), "[\"Cold: 0.4 points off\",\"Colder than 5°C: 4 at most, before the sun\",\"+3 sun at sunrise\"]");
        is("freezing but clear", Logic.run(Logic.window(skyFeel(-3, 0), null, T0, T0 + 3600), new JSONObject(), 1).getInt("score"), 5);
        is("sun cannot lift overcast", Logic.run(Logic.window(skyFeel(10, 90), null, T0, T0 + 3600), new JSONObject(), 1).getInt("score"), 4);
        is("nor cold and overcast", Logic.run(Logic.window(skyFeel(4, 90), null, T0, T0 + 3600), new JSONObject(), 1).getInt("score"), 3);
        is("thin high cloud does not count", Logic.window(sky(0, 0, 100, 20000), null, T0, T0 + 3600).cloud, 0.0);
        is("two half layers", Logic.window(sky(50, 50, 0, 20000), null, T0, T0 + 3600).cloud, 75.0);
        is("no cloud data is not overcast", run(10, 10, 10, 0).getInt("score"), 10);

        // Commute
        JSONObject ok = om(8, 5, 20, 35, 0, 3);
        is("clear", drive(ok, ok, null).getBoolean("alert"), false);
        JSONObject r = drive(om(8, 5, 20, 35, 1.2, 61), ok, null);
        is("rain title", r.getString("title"), "Rain");
        is("rain text", r.getString("text"), "Rain near Rotterdam 09:00 to 10:00, 1.2 mm.");
        r = drive(om(8, 5, 45, 85, 6, 65), om(-1, -5, 20, 30, 0.5, 66), null);
        is("everything", r.getString("title"), "Slippery roads, heavy rain and strong wind");
        is("gusts alone", drive(om(8, 5, 34, 70, 0, 3), ok, null).getString("title"), "Strong wind");
        is("frozen wet road", drive(om(0.5, -3, 10, 20, 0.1, 3), ok, null).getString("title").startsWith("Slippery"), true);
        is("no data", drive(new JSONObject(), ok, null).has("error"), true);

        // Radar text
        StringBuilder dry = new StringBuilder(), wet = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            String at = String.format("%02d:%02d", 9 + i / 12, i % 12 * 5);
            dry.append("000|").append(at).append("\r\n");
            wet.append(i < 6 ? "000|" : "109|").append(at).append("\n");
        }
        is("radar beats model", drive(om(8, 5, 20, 35, 3, 61), ok, Logic.raintext(dry.toString(), T0)).getBoolean("alert"), false);
        is("radar rain", drive(ok, ok, Logic.raintext(wet.toString(), T0)).getString("text"), "Rain near Rotterdam 09:30 to 10:00, 0.5 mm.");
        long late = T0 + 14 * 3600 + 59 * 60; // 23:59
        List<double[]> m = Logic.raintext("077|00:00\n077|00:05", late);
        is("over midnight", (long) m.get(0)[0], late + 60);
        is("mm/h", Math.round(m.get(0)[1] * 100), 10);
        is("garbage", Logic.raintext("<html>no</html>", T0).size(), 0);

        // Times: De Bilt, checked against the Python astral library, within two minutes
        String[][] sun = {{"2026-12-21", "08:45"}, {"2026-06-21", "05:19"}, {"2026-03-20", "06:43"}, {"2026-10-24", "08:20"}, {"2026-10-25", "07:22"}};
        for (String[] s : sun) {
            Calendar c = Calendar.getInstance(Logic.AMS);
            String[] d = s[0].split("-");
            c.clear();
            c.set(Integer.parseInt(d[0]), Integer.parseInt(d[1]) - 1, Integer.parseInt(d[2]), 12, 0, 0);
            String got = Logic.clock(Logic.sunrise(c, 52.1, 5.18));
            is("sunrise " + s[0] + " " + got, Math.abs(Logic.minutes(got, 0) - Logic.minutes(s[1], 0)) <= 2, true);
        }
        JSONObject cfg = new JSONObject("{\"commuteDays\":[1,2,3,4,5],\"commuteTime\":\"17:00\"}");
        long wed = T0 + 8 * 3600; // Wednesday 17:00
        is("today", Logic.nextCommute(T0, cfg, 1800), wed);
        is("at the alarm itself: tomorrow", Logic.nextCommute(wed - 1800, cfg, 1800), wed + 86400);
        is("friday evening: monday", Logic.nextCommute(wed + 2 * 86400, cfg, 1800), wed + 5 * 86400);
        is("no days", Logic.nextCommute(T0, new JSONObject("{\"commuteDays\":[]}"), 1800), 0);
        long s1 = Logic.nextSunrise(T0, 52.3, 4.54, null);
        is("sunrise is later than now", s1 > T0 && s1 < T0 + 86400, true);
        is("next one after that", Math.abs(Logic.nextSunrise(s1, 52.3, 4.54, null) - s1 - 86400) < 120, true);
        is("only saturday", Logic.isoDay(cal(Logic.nextSunrise(T0, 52.3, 4.54, new JSONArray("[6]")))), 6);

        // The mornings ahead; T0 is a Wednesday, 09:00
        String[] want = {"4 6 7", "5 6 7", "6 7", "7 6", "1 6 7", "2 6 7", "3 6 7"}; // asked on Wednesday, Thursday, ... Tuesday
        for (int d = 0; d < 7; d++) for (int h : new int[]{-8, 0, 14}) { // 01:00, 09:00 and 23:00
            long at = T0 + d * 86400L + h * 3600L, before = at;
            StringBuilder got = new StringBuilder();
            for (long s : Logic.mornings(at, 52.3, 4.54)) {
                got.append(got.length() == 0 ? "" : " ").append(Logic.isoDay(cal(s)));
                is("in order, within 8 days", s > before && s < at + 8 * 86400, true);
                before = s;
            }
            is("mornings, day " + d + " hour " + h, got, want[d]);
        }
        long summer = T0 + 94 * 86400L; // Saturday March 27 2027, the night before the clock changes
        is("clock change", Logic.clock(Logic.mornings(summer, 52.3, 4.54)[0]).startsWith("07:"), true);
        JSONObject[] m3 = new JSONObject[3];
        long[] at3 = Logic.mornings(T0, 52.3, 4.54); // Thursday, Saturday, Sunday
        int[][] sc = {{4, 90}, {7, 20}, {7, 60}};
        for (int i = 0; i < 3; i++) m3[i] = new JSONObject().put("at", at3[i]).put("score", sc[i][0]).put("sunChance", sc[i][1]);
        JSONArray cmp = Logic.compare(m3, T0);
        for (int i = 0; i < 3; i++) {
            is("best " + i, cmp.getJSONObject(i).optBoolean("best"), i == 2);
            is("may change " + i, cmp.getJSONObject(i).getBoolean("mayChange"), i > 0);
        }
        cmp = Logic.compare(new JSONObject[]{new JSONObject().put("at", at3[0]).put("error", "x"), new JSONObject().put("at", at3[1]).put("score", 5)}, T0);
        is("nothing to compare with", cmp.getJSONObject(1).has("best"), false);

        System.out.println(n - bad + " of " + n + " checks passed");
        if (bad > 0) System.exit(1);
    }

    static Calendar cal(long s) { Calendar c = Calendar.getInstance(Logic.AMS); c.setTimeInMillis(s * 1000); return c; }
}
