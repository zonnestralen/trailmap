package io.github.zonnestralen.charge;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Charge history for the monthly cost and savings. One record per night (key: date of the evening):
 *   grid  kWh from the grid, batt kWh into the battery, cost EUR (incl. fees, tax and VAT),
 *   avg   EUR/kWh of a full night's cheapest hours (whether the plan charged or not),
 *   known all of the night's prices were auction prices when recorded,
 *   ok    true: Chris said he charged, false: he said he didn't (grid/batt/cost are then 0),
 *         missing: assumed charged as planned.
 * A record is rewritten at every plan run until its night starts, so it ends up holding the
 * last plan made before plugging in, at the known prices of that evening.
 * Pure Java (org.json only) so it can be tested on a desktop JVM.
 */
public final class History {
    static final int KEEP_DAYS = 430;

    /** Rewrites the record of a night that has not started yet. Keeps an earlier yes/no answer. */
    static void record(JSONObject hist, String date, double grid, double batt, double cost, double avg, boolean known) throws Exception {
        JSONObject old = hist.optJSONObject(date);
        JSONObject o = new JSONObject().put("grid", r3(grid)).put("batt", r3(batt)).put("cost", r3(cost)).put("known", known);
        if (!Double.isNaN(avg)) o.put("avg", r5(avg));
        if (old != null && old.has("ok")) {
            o.put("ok", old.optBoolean("ok"));
            if (!old.optBoolean("ok")) o.put("grid", 0).put("batt", 0).put("cost", 0);
        }
        hist.put(date, o);
    }

    /** Chris's answer to "Did you charge last night?". */
    static void answer(JSONObject hist, String date, boolean done) throws Exception {
        JSONObject o = hist.optJSONObject(date);
        if (o == null) o = new JSONObject();
        o.put("ok", done);
        if (!done) o.put("grid", 0).put("batt", 0).put("cost", 0);
        hist.put(date, o);
    }

    /** Drops records older than KEEP_DAYS (dates compare as text). */
    static void prune(JSONObject hist, String oldest) {
        List<String> drop = new ArrayList<>();
        for (Iterator<String> it = hist.keys(); it.hasNext(); ) {
            String k = it.next();
            if (k.compareTo(oldest) < 0) drop.add(k);
        }
        for (String k : drop) hist.remove(k);
    }

    /**
     * Per month (newest first) for the nights that have started (date <= lastStarted):
     * {month "yyyy-MM", nights, charges, grid, batt, cost, avg (mean night price of the month),
     *  baseline (same grid energy at that mean price = plugging in every night), saved,
     *  fixed (same energy at the fixed price, if set), assumed (charges not confirmed), km}.
     */
    static JSONArray months(JSONObject hist, String lastStarted, double cons, double fixedPrice) throws Exception {
        TreeMap<String, double[]> m = new TreeMap<>(); // nights, charges, grid, batt, cost, avgSum, avgN, assumed
        for (Iterator<String> it = hist.keys(); it.hasNext(); ) {
            String k = it.next();
            if (k.compareTo(lastStarted) > 0) continue;
            JSONObject o = hist.optJSONObject(k);
            if (o == null) continue;
            double[] a = m.get(k.substring(0, 7));
            if (a == null) m.put(k.substring(0, 7), a = new double[8]);
            a[0]++;
            double g = o.optDouble("grid", 0);
            if (g > 0.05) {
                a[1]++;
                a[2] += g;
                a[3] += o.optDouble("batt", 0);
                a[4] += o.optDouble("cost", 0);
                if (!o.has("ok")) a[7]++;
            }
            double avg = o.optDouble("avg", Double.NaN);
            if (!Double.isNaN(avg)) { a[5] += avg; a[6]++; }
        }
        JSONArray out = new JSONArray();
        for (String k : m.descendingKeySet()) {
            double[] a = m.get(k);
            double avg = a[6] > 0 ? a[5] / a[6] : Double.NaN;
            JSONObject o = new JSONObject().put("month", k).put("nights", (int) a[0]).put("charges", (int) a[1])
                    .put("grid", r3(a[2])).put("batt", r3(a[3])).put("cost", r3(a[4])).put("assumed", (int) a[7])
                    .put("km", cons > 0 ? Math.round(a[3] / cons * 100) : 0);
            if (!Double.isNaN(avg)) {
                o.put("avg", r5(avg)).put("baseline", r3(a[2] * avg)).put("saved", r3(a[2] * avg - a[4]));
            }
            if (fixedPrice > 0) o.put("fixed", r3(a[2] * fixedPrice));
            out.put(o);
        }
        return out;
    }

    static double r3(double v) { return Math.round(v * 1000) / 1000.0; }
    static double r5(double v) { return Double.isNaN(v) ? 0 : Math.round(v * 100000) / 100000.0; }
}
