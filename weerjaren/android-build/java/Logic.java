package io.github.zonnestralen.weerjaren;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Is today's forecast near a record for this date? No Android classes, so test/LogicTest.java runs it on its own. */
final class Logic {
    private Logic() { }

    static final class Result {
        final boolean near;
        final String title, text;
        Result(boolean near, String title, String text) { this.near = near; this.title = title; this.text = text; }
    }

    static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
    // place in a date's record list: value at 2 * i, its year at 2 * i + 1 (see dateRecords in climate.js)
    private static final int TX = 0, TN = 1, RH = 2, FG = 3;

    static String deg(double tenths) { return String.format(Locale.US, "%.1f°", tenths / 10).replace("-0.0", "0.0").replace('-', '\u2212'); }
    private static String mm(double tenths) { return String.format(Locale.US, "%.0f mm", tenths / 10); }
    private static String kmh(double tenths) { return String.format(Locale.US, "%.0f km/h", tenths * .36); }

    /** day = "2026-12-23"; f = {tx, tn, rh, fg} in KNMI's tenths, NaN when unknown. */
    static Result check(JSONObject cfg, String day, double[] f) {
        int m = Integer.parseInt(day.substring(5, 7)), d = Integer.parseInt(day.substring(8, 10)), close = cfg.optInt("close", 10);
        String date = d + " " + MONTHS[m - 1], name = cfg.optString("name");
        JSONObject all = cfg.optJSONObject("records");
        JSONArray r = all == null ? null : all.optJSONArray(day.substring(5, 7) + day.substring(8, 10));
        List<String> lines = new ArrayList<>(), what = new ArrayList<>();
        boolean broken = false;
        if (r != null) for (int i = 0; i < 4; i++) {
            if (r.isNull(i * 2) || Double.isNaN(f[i])) continue;
            double rec = r.optDouble(i * 2), v = f[i];
            boolean beats = i == TN ? v < rec : v > rec, near;
            if (i == TX) near = v >= rec - close;
            else if (i == TN) near = v <= rec + close;
            else near = v >= rec * .9 && rec >= 50; // under 5 mm or 18 km/h a record says little
            if (close == 0) near = beats;
            if (!near) continue;
            broken |= beats;
            String now = i == TX ? "Up to " + deg(v) : i == TN ? "Down to " + deg(v) : i == RH ? mm(v) + " of rain" : "Average wind " + kmh(v);
            String old = (i == RH ? mm(rec) : i == FG ? kmh(rec) : deg(rec)) + " in " + r.optInt(i * 2 + 1);
            what.add(i == TX ? "warm" : i == TN ? "cold" : i == RH ? "wet" : "windy");
            lines.add(now + " expected. The record for " + date + " is " + old + ".");
        }
        if (lines.isEmpty()) {
            String t = Double.isNaN(f[TX]) ? "" : "Up to " + deg(f[TX]) + " expected";
            if (r != null && !r.isNull(0)) t += (t.isEmpty() ? "" : ", ") + "the record is " + deg(r.optDouble(0)) + " in " + r.optInt(1);
            return new Result(false, "No record in sight for " + date, t.isEmpty() ? name : t + ".");
        }
        String kind = String.join(" and ", what);
        return new Result(true, (broken ? "Record possible: " : "Close to a record: ") + kind + " " + date + " in " + name, String.join("\n", lines));
    }

    /** The month whose summary may be announced on this day, "2026-11", or null. From the 3rd, because KNMI is up to two days behind; told = the last one announced. */
    static String summary(java.util.Calendar now, String told) {
        int d = now.get(java.util.Calendar.DAY_OF_MONTH);
        if (d < 3 || d > 10) return null; // after a phone that was off for days it is still news, later it isn't
        java.util.Calendar c = (java.util.Calendar) now.clone();
        c.add(java.util.Calendar.MONTH, -1);
        String m = String.format(Locale.US, "%04d-%02d", c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1);
        return m.equals(told) ? null : m;
    }

    /** Milliseconds from now until the next time it is hour:00 in this calendar's time zone. */
    static long next(java.util.Calendar now, int hour) {
        java.util.Calendar c = (java.util.Calendar) now.clone();
        c.set(java.util.Calendar.HOUR_OF_DAY, hour); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= now.getTimeInMillis()) c.add(java.util.Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }
}
