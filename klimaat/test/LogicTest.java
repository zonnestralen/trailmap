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
        System.out.println(n + " checks passed");
    }
}
