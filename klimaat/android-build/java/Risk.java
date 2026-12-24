package io.github.zonnestralen.klimaat;

import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import org.json.JSONObject;

/**
 * The condensation index of a room: 100 x the vapour in the air / the vapour at which the inside of the glass
 * gets wet. At 100 water starts to form. For now, and for the coming night with the forecast minimum outside
 * and the room cooling down as it did on recent nights. No Android classes in here: tested by test/LogicTest.java.
 */
class Risk {
    static final long HOUR = 3600000L, DAY = 24 * HOUR;

    static double index(double u, double in, double hum, double out) { return 100 * hum / Rules.wetFrom(u, in, out); }

    /** The same air (so the same vapour) once the room has cooled down to later. */
    static double index(double u, double in, double hum, double later, double out) {
        return hum * Rules.vapour(in) / Rules.vapour(Rules.pane(u, later, out));
    }

    /** The coming night: 20:00 to 09:00, or what is left of it. {from, to} */
    static long[] night(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        boolean during = c.get(Calendar.HOUR_OF_DAY) < 9;
        c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        long from = now;
        if (!during) {
            c.set(Calendar.HOUR_OF_DAY, 20);
            from = Math.max(now, c.getTimeInMillis());
            c.add(Calendar.DAY_OF_MONTH, 1);
        }
        c.set(Calendar.HOUR_OF_DAY, 9);
        return new long[] { from, c.getTimeInMillis() };
    }

    /** Lowest forecast temperature in the night: {temp, t}, or null when the forecast doesn't cover it. hours: [[t, temp], ...] */
    static double[] coldest(double[][] hours, long[] night) {
        double[] best = null;
        double last = 0;
        for (double[] h : hours) {
            last = Math.max(last, h[0]);
            if (h[0] < night[0] - HOUR || h[0] > night[1]) continue;
            if (best == null || h[1] < best[0]) best = new double[] { h[1], h[0] };
        }
        return last < night[1] - HOUR ? null : best;
    }

    /**
     * How far the room usually cools from this time of day to the lowest point of the night (0 or less): the median
     * of the last seven nights. NaN when no night was measured well enough. t is sorted.
     */
    static double cooling(long[] t, double[] temp, long now, long[] night) {
        double[] d = new double[7];
        int n = 0;
        for (int k = 1; k <= 7; k++) {
            int b = near(t, now - k * DAY, HOUR);
            if (b < 0) continue;
            double min = Double.MAX_VALUE;
            long hour = -1;
            int hours = 0;
            for (int i = 0; i < t.length; i++) {
                if (t[i] < night[0] - k * DAY || t[i] > night[1] - k * DAY) continue;
                min = Math.min(min, temp[i]);
                if (t[i] / HOUR != hour) { hour = t[i] / HOUR; hours++; }
            }
            if (hours < 1 || hours < (night[1] - night[0]) / (double) HOUR * 0.6) continue;
            d[n++] = Math.min(0, min - temp[b]);
        }
        if (n == 0) return Double.NaN;
        Arrays.sort(d, 0, n);
        return n % 2 == 1 ? d[n / 2] : (d[n / 2 - 1] + d[n / 2]) / 2;
    }

    /** Position of the reading closest to at, -1 if none is within max. t is sorted. */
    static int near(long[] t, long at, long max) {
        int i = Arrays.binarySearch(t, at);
        if (i < 0) i = -i - 1;
        if (i == t.length || i > 0 && at - t[i - 1] < t[i] - at) i--;
        return i >= 0 && Math.abs(t[i] - at) <= max ? i : -1;
    }

    /** Is it time for the evening warning? From the set time, for three hours. m = minutes since midnight. */
    static boolean evening(JSONObject cfg, int m) {
        int a = Rules.minutes(cfg.optString("eveAt"), 1200);
        return cfg.optBoolean("alerts", true) && cfg.optBoolean("eve", true) && m >= a && m < a + 180;
    }

    /** One warning for all rooms at risk tonight. rooms: {name, index, hum} from high to low, out: lowest temperature outside. */
    static Rules.Event warning(List<JSONObject> rooms, double out, double limit) { return warning(rooms, out, limit, true); }

    /** airing: false when the air outside is too damp for that to help. */
    static Rules.Event warning(List<JSONObject> rooms, double out, double limit, boolean airing) {
        boolean wet = rooms.get(0).optInt("index") >= 100;
        StringBuilder names = new StringBuilder(), text = new StringBuilder();
        for (JSONObject r : rooms) {
            names.append(names.length() == 0 ? "" : ", ").append(r.optString("name"));
            if (rooms.size() > 1) text.append(r.optString("name")).append(": ");
            text.append("index ").append(r.optInt("index")).append(", get the humidity from ").append(r.optInt("hum")).append("% to below ")
                .append(below(r.optInt("hum"), r.optInt("index"), limit)).append("%. ");
        }
        return new Rules.Event("eve", true, (wet ? "Condensation tonight: " : "Almost condensation tonight: ") + names,
            text + "Down to " + Rules.num(Math.round(out)) + " \u00b0C outside. " + (airing ? "Air the room now or keep it warmer." : "Keep the room warmer: the air outside is too damp for airing now."));
    }

    /** The humidity to stay below for an index under limit. */
    static int below(double hum, double index, double limit) { return (int) Math.floor(hum * limit / index); }
}
