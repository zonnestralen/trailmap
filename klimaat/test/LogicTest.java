package io.github.zonnestralen.klimaat;

import java.util.List;
import org.json.JSONObject;

/** Plain-Java checks of the decoder and the alert rules; run by klimaat.yml. */
public class LogicTest {
    static int n = 0;
    static void eq(Object a, Object b, String what) {
        n++;
        if (!String.valueOf(a).equals(String.valueOf(b))) throw new AssertionError(what + ": got " + a + ", expected " + b);
    }
    static byte[] hex(String s) {
        s = s.replace(" ", "");
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
    static Thermo.Reading r(double t, int h, int b) { Thermo.Reading r = new Thermo.Reading(); r.temp = t; r.hum = h; r.bat = b; return r; }
    static String keys(List<Rules.Event> l) { StringBuilder s = new StringBuilder(); for (Rules.Event e : l) s.append(e.on ? "+" : "-").append(e.key); return s.toString(); }

    static SensorLog.Result log(FakeSensor f, String name, int days) throws Exception { return SensorLog.read(f, name, days, p -> { if (p < 0 || p > 1) throw new AssertionError("progress " + p); }); }
    static String fail(FakeSensor f, String name) { try { log(f, name, 30); return "no error"; } catch (Exception e) { return e.getMessage(); } }
    /** Every sample has to sit at the time the sensor measured it. */
    static void right(java.util.List<SensorLog.Sample> l, long step, long now, String what) {
        long prev = 0;
        for (SensorLog.Sample s : l) {
            int age = (int) ((now / step * step - s.t) / step);
            if (s.t % step != 0 || s.t <= prev || Math.round(s.temp * 10) != FakeSensor.temp(age) || s.hum != FakeSensor.hum(age)) throw new AssertionError(what + ": wrong at age " + age);
            prev = s.t;
        }
        n++;
    }

    static void history() throws Exception {
        long MIN = 60000, H = 60 * MIN, now = System.currentTimeMillis();
        if (now % MIN > 50000) { Thread.sleep(MIN - now % MIN + 100); now = System.currentTimeMillis(); } // stay within one minute
        SensorLog.Result r = log(new FakeSensor(false), "TP357 (0001)", 400);
        eq(r.minutes.size() + " " + r.hours.size() + " " + r.shortMemory, "1439 8759 false", "TP357, everything");
        right(r.minutes, MIN, now, "minutes"); right(r.hours, H, now, "hours");
        r = log(new FakeSensor(false), "TP357 (0001)", 7);
        eq(r.hours.size() >= 166 && r.hours.size() <= 168, true, "a week of hours");
        eq(log(new FakeSensor(false), "TP357 (0001)", 1).hours.size(), 0, "one day needs no hours");
        FakeSensor f = new FakeSensor(false); f.longForm = true;
        eq(log(f, "TP357 (0001)", 1).minutes.size(), 1439, "other form of the request");
        f = new FakeSensor(false); f.drop = 100;
        r = log(f, "TP357 (0001)", 1); eq(r.minutes.size(), 1434, "a lost packet"); right(r.minutes, MIN, now, "after a lost packet");
        f = new FakeSensor(false); f.drop = 287;
        r = log(f, "TP357 (0001)", 1);
        eq(r.minutes.size(), 1439, "end missing: asks again");
        f = new FakeSensor(false); f.keeps = 100;
        r = log(f, "TP357 (0001)", 1);
        eq(r.minutes.size() + " " + Math.round(r.minutes.get(r.minutes.size() - 1).temp * 10), "499 200", "shorter log, right times");
        r = log(new FakeSensor(true), "TP357S (0001)", 30);
        eq(r.minutes.size() + " " + r.hours.size() + " " + r.shortMemory, "25000 0 true", "TP357S"); right(r.minutes, MIN, now, "TP357S");
        f = new FakeSensor(true); f.drop = 20; eq(fail(f, "TP357S (0001)"), "the history came in incomplete", "TP357S, lost packet");
        f = new FakeSensor(true); f.damage = 20; eq(fail(f, "TP357S (0001)"), "the history came in damaged", "TP357S, damaged");
        eq(log(new FakeSensor(true), "TP358 (0001)", 1).minutes.size(), 1440, "unknown name, tries both");
        eq(hexs(SensorLog.request(28800)[2]).substring(26, 30), "8070", "count, little endian");

        java.util.List<SensorLog.Sample> l = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) l.add(new SensorLog.Sample(i * MIN, 20, 50));
        StringBuilder b = new StringBuilder();
        for (SensorLog.Sample s : SensorLog.missing(new long[] { 10 * MIN, 15 * MIN, 40 * MIN }, l, 270000)) b.append(s.t / MIN).append(' ');
        eq(b.toString().trim(), "0 5 20 25 30 35 45 50 55", "fills around what is there");
        eq(SensorLog.missing(new long[0], new java.util.ArrayList<>(), 1).size(), 0, "nothing to add");
        eq(SensorLog.hole(new long[] { H, 2 * H, 6 * H }, 0, 7 * H) / H, 2, "hole");
        eq(SensorLog.hole(new long[] { H, 2 * H }, 0, 3 * H), 0, "no hole");
        eq(SensorLog.hole(new long[0], H, 5 * H) / H, 1, "nothing stored");
    }
    static Match.Sensor sensor(String id, int kind, int bat, double... v) {
        Match.Sensor s = new Match.Sensor(id, kind, bat);
        for (int i = 0; i < v.length; i += 2) s.samples.add(new double[] { v[i], v[i + 1] });
        return s;
    }
    static String found(java.util.List<Match.Sensor> l) {
        StringBuilder b = new StringBuilder();
        for (Match.Sensor s : l) b.append(s.id).append('=').append(s.room < 0 ? "-" : Match.ROOMS[s.room].name).append(s.sure ? "! " : "? ");
        return b.toString().trim();
    }

    static void risk() throws Exception {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Amsterdam"));
        long H = Risk.HOUR, D = Risk.DAY;
        eq(Math.round(Risk.index(2.8, 19, 55, -2)), 90L, "19 C, 55%, -2 C outside, old double glazing");
        eq(Math.round(Risk.index(2.8, 20, Rules.wetFrom(2.8, 20, 0), 0)), 100L, "100 is where condensation starts");
        eq(Math.round(Risk.index(2.8, 19, 55, 19, -2)), 90L, "no cooling: the same");
        eq(Math.round(Risk.index(2.8, 19, 55, 17, -2)), 98L, "a room that cools 2 degrees");
        int b = Risk.below(55, 90, 85);
        eq(b, 51, "advice"); eq(Risk.index(2.8, 19, b, -2) < 85, true, "advice holds");
        // 23 December 2026 17:30 local, then 02:00
        long now = java.time.ZonedDateTime.of(2026, 12, 23, 17, 30, 0, 0, java.time.ZoneId.of("Europe/Amsterdam")).toInstant().toEpochMilli();
        long[] n = Risk.night(now);
        eq((n[0] - now) / 60000 + " " + (n[1] - now) / 60000, "150 930", "tonight 20:00 to 09:00");
        n = Risk.night(now + 17 * H / 2);
        eq((n[1] - n[0]) / H, 7L, "in the night: until 09:00");
        n = Risk.night(now);
        double[][] f = new double[40][];
        for (int i = 0; i < 40; i++) f[i] = new double[] { now - 30 * 60000 + i * H, i == 13 ? -2 : i == 30 ? -9 : 3 };
        double[] cold = Risk.coldest(f, n);
        eq(cold[0] + " " + ((long) cold[1] - now) / 60000, "-2.0 750", "lowest of tonight only");
        eq(Risk.coldest(java.util.Arrays.copyOf(f, 10), n), null, "forecast too short");
        // A room at 19 in the evening that cools 1, 2 .. 7 degrees on the seven nights before
        java.util.List<long[]> l = new java.util.ArrayList<>();
        for (long t = now - 8 * D; t < now; t += 15 * 60000) {
            long k = (now - t + D - 1) / D; // nights ago, counted from this time of day
            l.add(new long[] { t, t - (now - k * D) > 12 * H && t - (now - k * D) < 13 * H ? 190 - 10 * k : 190 });
        }
        long[] t = new long[l.size()]; double[] v = new double[t.length];
        for (int i = 0; i < t.length; i++) { t[i] = l.get(i)[0]; v[i] = l.get(i)[1] / 10.0; }
        eq(Risk.cooling(t, v, now, n), -4.0, "the usual cooling");
        eq(Double.isNaN(Risk.cooling(new long[] { now - 1000 }, new double[] { 19 }, now, n)), true, "no nights measured yet");
        eq(Double.isNaN(Risk.cooling(new long[0], new double[0], now, n)), true, "nothing measured");
        eq(Risk.near(new long[] { 10, 20, 40 }, 28, 10) + " " + Risk.near(new long[] { 10, 20, 40 }, 60, 10) + " " + Risk.near(new long[] { 10, 20, 40 }, 45, 10), "1 -1 2", "nearest");
        JSONObject cfg = Rules.config("{\"every\":30}");
        eq(Risk.evening(cfg, 1199) + " " + Risk.evening(cfg, 1200) + " " + Risk.evening(cfg, 1379) + " " + Risk.evening(cfg, 1380) + " " + Risk.evening(cfg.put("eve", false), 1210), "false true true false false", "evening warning");
        java.util.List<JSONObject> r = new java.util.ArrayList<>();
        r.add(new JSONObject().put("name", "GYM").put("index", 90).put("hum", 55));
        Rules.Event e = Risk.warning(r, -2.2, 85);
        eq(e.title + "|" + e.text, "Almost condensation tonight: GYM|index 90, get the humidity from 55% to below 51%. Down to \u22122 \u00b0C outside. Air the room now or keep it warmer.", "one room");
        r.add(0, new JSONObject().put("name", "OFFICE").put("index", 104).put("hum", 60));
        eq(Risk.warning(r, -2.2, 85).title, "Condensation tonight: OFFICE, GYM", "two rooms");
    }

    static void air() throws Exception {
        java.time.ZoneId z = java.time.ZoneId.of("Europe/Amsterdam");
        long now = java.time.ZonedDateTime.of(2026, 12, 24, 11, 30, 0, 0, z).toInstant().toEpochMilli(), H = Risk.HOUR;
        eq(Math.round(Air.after(18.5, 75, -0.6, 91)), 50L, "cold air at 91% dries a room at 75%");
        eq(Math.round(Air.after(20, 50, 20, 50)), 50L, "the same air changes nothing");
        eq(Air.after(20, 50, 22, 80) > 60, true, "muggy air makes it worse");
        eq(Air.after(10, 90, 20, 95), 100.0, "never above 100");
        eq(Air.minutes(-3) + " " + Air.minutes(7) + " " + Air.minutes(12) + " " + Air.minutes(20), "5 10 15 30", "colder is shorter");
        eq(Air.on(new JSONObject().put("name", "GYM")) + " " + Air.on(new JSONObject().put("name", "Koelkast Keuken")) + " " + Air.on(new JSONObject().put("name", "Garage"))
            + " " + Air.on(new JSONObject().put("name", "Garage").put("air", true)) + " " + Air.on(new JSONObject().put("name", "tuin").put("outdoor", true)), "true false false true false", "which rooms");
        JSONObject cfg = Rules.config(null), wet = new JSONObject().put("now", 92).put("night", new JSONObject().put("index", 104)), dry = new JSONObject().put("now", 50);
        double[][] none = new double[0][];
        JSONObject a = Air.advice(18.5, 75, wet, -0.6, 91, none, cfg, now);
        eq(a.getString("say") + " " + a.getInt("after") + " " + a.getInt("min") + " " + a.getInt("index") + " " + a.getInt("indexAfter") + " " + a.has("better"), "now 50 5 104 69 false", "air now");
        eq(Air.advice(18.5, 50, dry, -0.6, 91, none, cfg, now).getString("say"), "ok", "low index: no need");
        eq(Air.advice(20, 66, null, 2, 90, none, cfg, now).getString("say"), "now", "no glazing: by humidity");
        eq(Air.advice(20, 58, null, 2, 90, none, cfg, now).getString("say"), "ok", "no glazing, comfortable");
        // Mild and wet until it clears up at 16:00; colder still at 03:00, but then everyone sleeps
        double[][] f = new double[24][];
        for (int i = 0; i < 24; i++) f[i] = new double[] { now - 30 * 60000 + i * H, i == 16 ? -8 : i >= 5 && i < 8 ? 4 : 16, i >= 5 && i < 8 ? 70 : 95, i == 1 ? 1.2 : 0 };
        a = Air.advice(18, 72, wet, 16, 95, f, cfg, now);
        eq(a.getString("say") + " " + (a.getJSONObject("better").getLong("t") - now) / 60000 + " " + a.getBoolean("rain"), "wait 270 true", "wait for 16:00");
        eq(Air.advice(18, 72, wet, 16, 95, java.util.Arrays.copyOf(f, 4), cfg, now).getString("say"), "no", "not today");
        a = Air.advice(18, 72, wet, 8, 95, f, cfg, now);
        eq(a.getString("say") + " " + a.has("better"), "now true", "helps now, better later");
        eq(Air.worth(a, wet, 72, Double.NaN, cfg, now), false, "no notification yet: better soon");
        eq(Air.worth(a, new JSONObject().put("now", 101), 72, Double.NaN, cfg, now), true, "wet right now: don't wait");
        a.remove("better");
        eq(Air.worth(a, wet, 72, Double.NaN, cfg, now) + " " + Air.worth(a, dry, 72, Double.NaN, cfg, now) + " " + Air.worth(a, null, 72, 70, cfg, now), "true false true", "only rooms that need it");
        java.util.List<JSONObject> l = new java.util.ArrayList<>();
        l.add(new JSONObject().put("name", "GYM").put("hum", 75).put("after", 41)); l.add(new JSONObject().put("name", "OFFICE").put("hum", 68).put("after", 44));
        Rules.Event e = Air.tell(l, 5, -0.6, false);
        eq(e.title + "|" + e.text, "Good moment to air GYM and OFFICE|Open the window wide for 5 minutes. GYM: 75% to about 41%. OFFICE: 68% to about 44%. It is \u22121 \u00b0C outside.", "notification");
    }

    static void condensation() throws Exception {
        // Chris's table: humidity at which condensation starts, room at 20 C, outside 10, 0 and -10 C
        double[] u = { 5.8, 2.8, 1.1, 0.6 };
        int[][] rh = { { 62, 37, 21 }, { 80, 63, 49 }, { 92, 83, 76 }, { 95, 90, 87 } };
        for (int i = 0; i < 4; i++) for (int j = 0; j < 3; j++) {
            double w = Rules.wetFrom(u[i], 20, 10 - 10 * j);
            eq(Math.abs(w - rh[i][j]) <= 1.5, true, "table U " + u[i] + " at " + (10 - 10 * j) + ": " + w);
        }
        JSONObject cfg = Rules.config(null), gym = new JSONObject().put("name", "GYM"), st = new JSONObject();
        eq(Rules.glass(gym, cfg) + " " + Rules.glass(new JSONObject().put("name", "Garage"), cfg) + " " + Rules.glass(new JSONObject().put("name", "GYM").put("glass", "hr"), cfg)
            + " " + Rules.glass(new JSONObject().put("name", "OFFICE").put("glass", "off"), cfg), "2.8 0.0 1.1 0.0", "glazing per room");
        // 20 C inside, 0 outside, old double glazing: wet from 63%, warn from 58%
        long t = 1000000000L, m = 60000L;
        eq(Rules.condensation(gym, cfg, st, t, r(20, 57, 2), 0), null, "below the margin");
        eq(Rules.condensation(gym, cfg, st, t, r(20, 60, 2), Double.NaN), null, "outside unknown");
        eq(Rules.condensation(gym, cfg, st, t, r(20, 60, 2), 0), null, "has to last");
        Rules.Event e = Rules.condensation(gym, cfg, st, t + 15 * m, r(20, 60, 2), 0);
        eq(e.on + " " + e.title + " " + e.text, "true GYM: windows may get wet Humidity 60%, condensation from about 63% with 0 \u00b0C outside. Air the room or heat it a little.", "warns");
        eq(Rules.condensation(gym, cfg, st, t + 30 * m, r(20, 64, 2), 0), null, "only once");
        eq(Rules.condensation(gym, cfg, st, t + 45 * m, r(20, 56, 2), 0), null, "hovering");
        eq(Rules.condensation(gym, cfg, st, t + 60 * m, r(20, 54, 2), 0).on, false, "over");
        eq(Rules.condensation(gym, cfg, st, t + 75 * m, r(20, 95, 2), 25), null, "warmer outside: never");
        Rules.condensation(gym, cfg, st, t + 90 * m, r(20, 66, 2), 0);
        e = Rules.condensation(gym, cfg, st, t + 105 * m, r(20, 66, 2), 0);
        eq(e.title, "GYM: windows are probably wet", "past the point");
        eq(Rules.condensation(gym, cfg.put("cond", false), st, t + 106 * m, r(20, 66, 2), 0).on + " " + st.has("condOn"), "false false", "switched off");
        eq(Rules.condensation(gym, cfg, st, t + 107 * m, r(20, 66, 2), 0), null, "stays off");
    }

    static void match() throws Exception {
        java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(Match.AT).atZone(java.time.ZoneId.of("Europe/Amsterdam"));
        eq(z.toLocalDateTime(), "2026-12-22T21:23", "moment of the screenshots");
        // Every sensor's log, slightly off, with readings before and after that fit another room less well
        java.util.List<Match.Sensor> l = new java.util.ArrayList<>(java.util.Arrays.asList(
            sensor("a", 0, 2, 11.0, 73, 10.9, 73), sensor("b", 0, 1, 16.3, 64, 16.2, 65), sensor("c", 0, 2, 7.4, 99),
            sensor("d", 0, 2, 16.5, 61, 16.6, 62), sensor("e", 0, 2, 10.7, 66, 10.5, 65), sensor("f", 0, 2, 14.9, 70), sensor("g", 0, 2, 6.4, 32)));
        Match.solve(l, new boolean[8]);
        eq(found(l), "a=Garage! b=OFFICE! c=tuin! d=slaapkamer! e=Koelkast Keuken! f=GYM! g=Koelkast Garage!", "all from the log");
        l = new java.util.ArrayList<>(java.util.Arrays.asList(sensor("b", 0, 2, 16.2, 64), sensor("n", 0, 2, 21.5, 45)));
        Match.solve(l, new boolean[8]);
        eq(found(l), "b=OFFICE! n=-?", "one in range, a neighbour's sensor, battery level differs");
        l = new java.util.ArrayList<>(java.util.Arrays.asList(sensor("x", 0, -1, 16.4, 62.5)));
        Match.solve(l, new boolean[8]);
        eq(found(l).endsWith("?"), true, "halfway between two rooms: doubt");
        l = new java.util.ArrayList<>(java.util.Arrays.asList(sensor("d", 2, 2, 16.0, 63), sensor("b", 2, 1, 15.7, 65), sensor("c", 2, 2, 6.1, 97), sensor("g", 2, 2, 5.0, 35)));
        Match.solve(l, new boolean[8]);
        eq(found(l), "d=slaapkamer? b=OFFICE? c=tuin? g=Koelkast Garage?", "only live readings: a suggestion, never certain");
        boolean[] taken = new boolean[8]; taken[4] = true;
        l = new java.util.ArrayList<>(java.util.Arrays.asList(sensor("d", 0, 2, 16.6, 61)));
        Match.solve(l, taken);
        eq(found(l), "d=slaapkamer!", "with OFFICE taken");
        l = new java.util.ArrayList<>(java.util.Arrays.asList(new Match.Sensor("q", 2, 2)));
        Match.solve(l, new boolean[8]);
        eq(found(l), "q=-?", "nothing measured");

        // GYM and OFFICE were swapped by hand; the limits follow the name, an extra room stays
        org.json.JSONArray have = new org.json.JSONArray("[{id:1,ble:'TP357 (1)',name:'GYM',own:{humHi:65}},{id:2,ble:'TP357 (2)',name:'office',alerts:false},{id:3,ble:'TP357 (3)',name:'Zolder'},{id:4,ble:'TP357 (4)',name:'tuin'}]".replace("id:1", "id:'1'").replace("id:2", "id:'2'").replace("id:3", "id:'3'").replace("id:4", "id:'4'"));
        java.util.Map<String, String> p = new java.util.LinkedHashMap<>(), ble = new java.util.HashMap<>();
        p.put("2", "GYM"); p.put("1", "OFFICE"); p.put("5", "Garage"); p.put("6", "tuin"); ble.put("5", "TP357 (5)"); ble.put("6", "TP357 (6)");
        org.json.JSONArray r = Match.rooms(have, p, ble);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < r.length(); i++) b.append(r.getJSONObject(i).getString("id")).append(r.getJSONObject(i).getString("name")).append(' ');
        eq(b.toString().trim(), "2GYM 6tuin 1office 5Garage 3Zolder 4TP357 (4)", "names and order");
        eq(r.getJSONObject(0).getJSONObject("own").getInt("humHi") + " " + r.getJSONObject(2).getBoolean("alerts") + " " + r.getJSONObject(2).getString("ble"), "65 false TP357 (1)", "settings follow the name");
        eq(Double.isNaN(Rules.limit(r.getJSONObject(3), Rules.config(null), "humHi")), true, "no humidity alert in the garage");
        eq(Match.rooms(r, new java.util.HashMap<>(), ble).length(), 6, "nothing new, nothing lost");
    }
    static String hexs(byte[] b) { return Thermo.hex(b); }

    public static void main(String[] a) throws Exception {
        // Adverts from the thermopro-ble test suite
        Thermo.Reading x = Thermo.decode(hex("07FFC2F1001D022C"));
        eq(x.temp + " " + x.hum + " " + x.bat, "24.1 29 2", "TP357");
        x = Thermo.decode(hex("020106 07FFC2F90010022C 0C09 5450333537202832313432 0000000000"));
        eq(x.temp + " " + x.hum, "24.9 16", "TP357 between other blocks, zero padded");
        x = Thermo.decode(hex("08FFC2EE0029220B01"));
        eq(x.temp + " " + x.hum + " " + x.bat, "23.8 41 2", "TP357S");
        x = Thermo.decode(hex("07FFC2DA0031002C"));
        eq(x.temp + " " + x.bat, "21.8 0", "nearly empty battery");
        x = Thermo.decode(hex("07FFC2FBFF5A012C"));
        eq(x.temp + " " + x.hum + " " + x.bat, "-0.5 90 1", "below zero");
        eq(Thermo.decode(hex("08FFC2FFFFFF220B01")), null, "no value frame");
        eq(Thermo.decode(hex("07FF4C001002")), null, "cut off");
        eq(Thermo.decode(hex("07FF4C00100502AA")), null, "another maker");
        eq(Thermo.decode(new byte[0]), null, "empty");
        eq(Thermo.isThermoPro("TP357 (2142)") + "" + Thermo.isThermoPro(null) + Thermo.isThermoPro("TV"), "truefalsefalse", "names");

        JSONObject cfg = Rules.config(null), room = new JSONObject("{\"name\":\"GYM\"}"), st = new JSONObject();
        long m = 60000, t = 1000 * m;
        eq(keys(Rules.check(room, cfg, st, t, r(20, 70, 2))), "", "70% is not above 70%");
        eq(keys(Rules.check(room, cfg, st, t += m, r(20, 74, 2))), "", "humidity has to last");
        eq(keys(Rules.check(room, cfg, st, t += 15 * m, r(20, 74, 2))), "+humHi", "still humid at the next check");
        eq(keys(Rules.check(room, cfg, st, t += 15 * m, r(20, 80, 2))), "", "fires once");
        eq(keys(Rules.check(room, cfg, st, t += 15 * m, r(20, 69, 2))), "", "just under: not over yet");
        eq(keys(Rules.check(room, cfg, st, t += 15 * m, r(20, 67, 2))), "-humHi", "back to normal");
        Rules.check(room, cfg, st, t += 15 * m, r(20, 75, 2));
        eq(keys(Rules.check(room, cfg, st, t += 600 * m, r(20, 75, 2))), "", "hold restarts after a gap");
        eq(keys(Rules.check(room, cfg, st, t += 15 * m, r(20, 75, 2))), "+humHi", "then fires");
        cfg.put("alerts", false);
        eq(keys(Rules.check(room, cfg, st, t += m, r(20, 75, 2))), "-humHi", "alerts off clears");

        cfg = Rules.config("{\"every\":30}");
        eq(cfg.getInt("every") + " " + cfg.getInt("wet"), "30 60", "saved over defaults");
        JSONObject out = new JSONObject("{\"name\":\"tuin\",\"outdoor\":true}");
        st = new JSONObject();
        eq(keys(Rules.check(out, cfg, st, t, r(0, 95, 2))), "", "garden: humid is normal, 0 is not below 0");
        List<Rules.Event> e = Rules.check(out, cfg, st, t += m, r(-0.4, 95, 2));
        eq(keys(e) + " " + e.get(0).title + " / " + e.get(0).text, "+tempLo tuin: \u22120.4 \u00b0C / Below your limit of 0 \u00b0C (humidity 95%)", "frost, at once");
        eq(keys(Rules.check(out, cfg, st, t += m, r(0.3, 95, 2))), "", "hovering");
        eq(keys(Rules.check(out, cfg, st, t += m, r(-0.1, 95, 2))), "", "no second buzz");
        eq(keys(Rules.check(out, cfg, st, t += m, r(0.5, 95, 0))), "-tempLo+bat", "thaw, battery low");

        room = new JSONObject("{\"name\":\"OFFICE\",\"own\":{\"humHi\":null,\"tempHi\":25.5}}");
        eq(keys(Rules.check(room, cfg, st = new JSONObject(), t, r(26, 99, 2))), "+tempHi", "own limits replace the standard ones");

        long h = 60 * m;
        eq(Rules.silent(room, cfg, st, 100 * h, 77 * h, 100 * h), null, "23 h is fine");
        eq(Rules.silent(room, cfg, st, 100 * h, 70 * h, 90 * h), null, "phone not at home");
        eq(Rules.silent(room, cfg, st, 100 * h, 70 * h, 100 * h).key, "silent", "quiet for a day");
        eq(Rules.silent(room, cfg, st, 101 * h, 70 * h, 101 * h), null, "once");
        eq(keys(Rules.check(room, cfg, st, 102 * h, r(20, 50, 2))), "-tempHi-silent", "heard again");

        eq(Rules.quiet(cfg, 23 * 60) + " " + Rules.quiet(cfg, 419) + " " + Rules.quiet(cfg, 420), "true true false", "quiet hours past midnight");
        history();
        match();
        condensation();
        risk();
        air();
        System.out.println(n + " checks passed");
    }
}
