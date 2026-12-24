package io.github.zonnestralen.klimaat;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Does it help to open the window? Relative humidity says little about that: cold air at 95% can hold far less water
 * than a warm room at 60%. So this compares the water vapour itself, and works out the humidity once the room is warm
 * again. No Android classes in here: tested by test/LogicTest.java.
 */
class Air {
    /**
     * How far the room gets towards the air outside, an estimate: with the window wide open nearly all the air is new
     * after the advised time, but walls and furniture give part of the moisture back in the hours after.
     */
    static final double SHARE = 0.5;
    /** Airing is only worth it when the humidity goes down at least this much (%). */
    static final double GAIN = 5;
    static final long AHEAD = 18 * Risk.HOUR, REST = Risk.HOUR;

    /** Is there advice for this room? Not outside, and not for a fridge or a garage unless switched on. */
    static boolean on(JSONObject sensor) {
        if (sensor.optBoolean("outdoor")) return false;
        if (sensor.has("air")) return sensor.optBoolean("air");
        return !sensor.optString("name").toLowerCase(Locale.ROOT).matches(".*(koelkast|vriezer|fridge|freezer|garage).*");
    }

    /** Humidity (%) after airing, once the walls have warmed the new air to the old room temperature. */
    static double after(double in, double hum, double out, double humOut) {
        double e = hum * Rules.vapour(in);
        return Math.min(100, (e + SHARE * (humOut * Rules.vapour(out) - e)) / Rules.vapour(in));
    }

    /** How long, by the temperature outside: the colder, the faster the air changes and the sooner the walls cool. */
    static int minutes(double out) { return out < 5 ? 5 : out < 10 ? 10 : out < 16 ? 15 : 30; }

    /**
     * The advice for one room: {say, after, min, rain, index, indexAfter, better: {t, after}}.
     * say: "ok" = no need, "now", "wait" = better later, "no" = not within the coming hours.
     * risk: what Engine.risk gives for this room, null without glazing. hours: [[t, temp, humidity, rain], ...]
     */
    static JSONObject advice(double in, double hum, JSONObject risk, double out, double humOut, double[][] hours, JSONObject cfg, long now) throws JSONException {
        int index = index(risk);
        boolean need = index >= 0 ? index >= cfg.optDouble("condWatch", 70) : hum > cfg.optDouble("wet", 60);
        double after = after(in, hum, out, humOut), best = 1000, rain = 0;
        long at = 0;
        for (double[] h : hours) {
            if (h.length < 4 || Double.isNaN(h[2])) continue;
            if (h[0] > now && h[0] <= now + Risk.HOUR) rain = h[3]; // the rain of the hour before that time
            if (h[0] < now + Risk.HOUR || h[0] > now + AHEAD || !awake(cfg, (long) h[0])) continue;
            double a = after(in, hum, h[1], h[2]);
            if (a < best - 0.5) { best = a; at = (long) h[0]; } // about as good: the first one
        }
        boolean helps = hum - after >= GAIN, later = hum - best >= GAIN;
        JSONObject r = new JSONObject().put("say", !need ? "ok" : helps ? "now" : later ? "wait" : "no")
            .put("after", Math.round(after)).put("min", minutes(out)).put("rain", rain >= 0.3);
        if (index >= 0) r.put("index", index).put("indexAfter", Math.round(index * after / hum));
        if (later && best <= after - 4) r.put("better", new JSONObject().put("t", at).put("after", Math.round(best)));
        return r;
    }

    /** The higher index of now and tonight, -1 when there is none. */
    static int index(JSONObject risk) {
        if (risk == null) return -1;
        JSONObject n = risk.optJSONObject("night");
        return Math.max(risk.optInt("now", -1), n == null ? -1 : n.optInt("index", -1));
    }

    private static boolean awake(JSONObject cfg, long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        return !Rules.between(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), Rules.minutes(cfg.optString("quietFrom"), 1350), Rules.minutes(cfg.optString("quietTo"), 420));
    }

    /**
     * Worth a notification: a room close to condensation or past its humidity limit, and no clearly better moment within
     * six hours. With water on the glass right now it doesn't wait for that.
     */
    static boolean worth(JSONObject advice, JSONObject risk, double hum, double humHi, JSONObject cfg, long now) {
        if (!advice.optString("say").equals("now")) return false;
        if (!(index(risk) >= cfg.optDouble("condAlmost", 85) || hum > humHi)) return false; // humHi NaN: no limit
        JSONObject b = advice.optJSONObject("better");
        return b == null || b.optLong("t") - now > 6 * Risk.HOUR || risk != null && risk.optInt("now") >= 100;
    }

    /** rooms: {name, hum, after}, in the order to show. */
    static Rules.Event tell(List<JSONObject> rooms, int min, double out, boolean rain) {
        StringBuilder names = new StringBuilder(), text = new StringBuilder("Open the window wide for " + min + " minutes. ");
        for (int i = 0; i < rooms.size(); i++) {
            JSONObject r = rooms.get(i);
            names.append(i == 0 ? "" : i == rooms.size() - 1 ? " and " : ", ").append(r.optString("name"));
            text.append(r.optString("name")).append(": ").append(r.optInt("hum")).append("% to about ").append(r.optInt("after")).append("%. ");
        }
        return new Rules.Event("air", true, "Good moment to air " + names, text + "It is " + Rules.num(Math.round(out)) + " \u00b0C outside" + (rain ? ", with rain." : "."));
    }
}
