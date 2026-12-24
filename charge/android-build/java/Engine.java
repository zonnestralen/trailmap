package io.github.zonnestralen.charge;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Glue between settings, the battery level Chris enters, the price data and the planner.
 * Used by the app (through ChargePlugin), the evening notification and the widget, so they
 * always give the same advice.
 */
public final class Engine {
    static final String PREFS = "charge";
    static final TimeZone AMS = TimeZone.getTimeZone("Europe/Amsterdam");

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONObject obj(SharedPreferences p, String key) {
        try {
            String s = p.getString(key, null);
            return s == null ? new JSONObject() : new JSONObject(s);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Settings with defaults filled in. */
    static JSONObject cfg(Context c) {
        JSONObject o = obj(prefs(c), "cfg");
        try {
            def(o, "capacity", 82.5); def(o, "cons", 17.0); def(o, "km", 100.0);
            if (!o.has("days")) o.put("days", "weekdays");
            def(o, "reserve", 20.0); def(o, "limit", 90.0);
            def(o, "kw", 3.3); def(o, "eff", 90.0); def(o, "maxHours", 6.0);
            def(o, "plug", 0.5); def(o, "from", 21.0); def(o, "to", 7.0);
            def(o, "fixed", 0.0);
            def(o, "fee", 0.01652); def(o, "tax", 0.0916); def(o, "vat", 21.0);
            if (!o.has("notify")) o.put("notify", true);
            if (!o.has("notifyAt")) o.put("notifyAt", "20:00");
            if (!o.has("notifyWhen")) o.put("notifyWhen", "always");
            // Keep odd values from breaking the plan.
            clamp(o, "capacity", 10, 200); clamp(o, "cons", 5, 50); clamp(o, "km", 0, 1000);
            clamp(o, "reserve", 0, 90); clamp(o, "limit", 20, 100); clamp(o, "kw", 0.5, 50);
            clamp(o, "eff", 50, 100); clamp(o, "maxHours", 1, 24); clamp(o, "from", 0, 23); clamp(o, "to", 0, 23);
            clamp(o, "plug", 0, 20); clamp(o, "vat", 0, 50); clamp(o, "fixed", 0, 2);
            if (o.getDouble("reserve") >= o.getDouble("limit")) o.put("reserve", Math.max(0, o.getDouble("limit") - 10));
        } catch (Exception ignored) { }
        return o;
    }

    static void clamp(JSONObject o, String k, double lo, double hi) throws Exception {
        o.put(k, Math.max(lo, Math.min(hi, o.getDouble(k))));
    }

    static void def(JSONObject o, String k, double v) throws Exception {
        if (!o.has(k) || Double.isNaN(o.optDouble(k))) o.put(k, v);
    }

    static Calendar now() { return Calendar.getInstance(AMS); }

    static SimpleDateFormat fmt(String f) {
        SimpleDateFormat s = new SimpleDateFormat(f, Locale.ENGLISH);
        s.setTimeZone(AMS);
        return s;
    }

    static String day(Calendar c) { return fmt("yyyy-MM-dd").format(c.getTime()); }

    static Calendar at(Calendar base, int addDays, int hour) {
        Calendar c = (Calendar) base.clone();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_YEAR, addDays);
        c.set(Calendar.HOUR_OF_DAY, hour);
        return c;
    }

    /** Is the given date (yyyy-MM-dd) a driving day? Overrides from tapping a day win. */
    static boolean driving(JSONObject cfg, JSONObject over, Calendar d) {
        String k = day(d);
        if (over.has(k)) return over.optBoolean(k);
        if ("daily".equals(cfg.optString("days"))) return true;
        int w = d.get(Calendar.DAY_OF_WEEK);
        return w != Calendar.SATURDAY && w != Calendar.SUNDAY;
    }

    /** Window of the night that starts on the evening of `date`: [start, end). */
    static Calendar[] window(JSONObject cfg, Calendar date) {
        int from = cfg.optInt("from", 21), to = cfg.optInt("to", 7);
        Calendar s = at(date, from >= 12 ? 0 : 1, from);
        Calendar e = at(date, 1, to);
        if (!e.after(s)) e = at(date, 2, to);
        return new Calendar[]{s, e};
    }

    static double consumer(JSONObject cfg, double m) {
        double fee = cfg.optDouble("fee"), tax = cfg.optDouble("tax"), vat = 1 + cfg.optDouble("vat") / 100;
        return m >= 0 ? (m + fee + tax) * vat : m + (fee + tax) * vat;
    }

    // ---------- prices ----------

    /** mode 0: cache unless there is none, 1: refresh when stale, 2: always refresh. */
    static JSONObject prices(Context c, int mode, String[] err) {
        SharedPreferences p = prefs(c);
        JSONObject cached = obj(p, "prices");
        long fetched = cached.optLong("fetched", 0);
        boolean have = cached.has("rows");
        boolean stale = !have || stale(fetched, System.currentTimeMillis())
                || !"jeroen.nl".equals(cached.optString("src")) && System.currentTimeMillis() - fetched > 3600000L;
        if (mode == 2 || (mode == 1 && stale) || !have) {
            // Be gentle on jeroen.nl: no more than one fetch every 10 minutes, even when asked.
            long lastTry = p.getLong("lastTry", 0);
            if (mode == 2 || System.currentTimeMillis() - lastTry > 600000L || !have) {
                p.edit().putLong("lastTry", System.currentTimeMillis()).apply();
                try {
                    JSONObject fresh = Prices.keepForecast(Prices.fetch(), cached);
                    p.edit().putString("prices", fresh.toString()).remove("priceErr").apply();
                    return fresh;
                } catch (Exception e) {
                    String m = String.valueOf(e.getMessage());
                    p.edit().putString("priceErr", m).apply();
                    if (err != null) err[0] = m;
                }
            }
        }
        return have ? cached : null;
    }

    /** Fresh data matters after ~05:00 (new forecast run) and ~13:15 (tomorrow's auction prices). */
    static boolean stale(long fetched, long now) {
        if (now - fetched > 3 * 3600000L) return true;
        Calendar n = now();
        n.setTimeInMillis(now);
        for (int[] hm : new int[][]{{5, 15}, {13, 15}}) {
            Calendar b = at(n, 0, hm[0]);
            b.set(Calendar.MINUTE, hm[1]);
            if (fetched < b.getTimeInMillis() && now >= b.getTimeInMillis()) return true;
        }
        return false;
    }

    // ---------- the plan ----------

    static synchronized JSONObject compute(Context c, int mode) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences p = prefs(c);
            JSONObject cfg = cfg(c);
            JSONObject over = obj(p, "over");
            JSONObject entry = obj(p, "entry");
            JSONObject log = obj(p, "log");
            String[] err = {null};
            JSONObject pr = prices(c, mode, err);
            out.put("cfg", cfg);
            out.put("over", over);
            out.put("now", System.currentTimeMillis());
            if (err[0] != null) out.put("priceErr", err[0]);
            else if (p.getString("priceErr", null) != null) out.put("priceErr", p.getString("priceErr", null));

            double cap = cfg.optDouble("capacity");
            double commute = cfg.optDouble("km") * cfg.optDouble("cons") / 100.0;
            double limit = cap * cfg.optDouble("limit") / 100.0;
            double eff = cfg.optDouble("eff") / 100.0;
            Calendar now = now();

            // Night 0: the night in progress, or tonight.
            Calendar n0 = at(now, -1, 12);
            if (!window(cfg, n0)[1].after(now)) n0 = at(now, 0, 12);

            // Battery now: the last entry, moved forward by drives and planned charges since then.
            double soc;
            boolean estimated = false, unset = false;
            long entryAt = entry.optLong("at", 0);
            if (!entry.has("pct")) { soc = cap * 0.5; unset = true; }
            else {
                soc = cap * entry.optDouble("pct") / 100.0;
                Calendar d = Calendar.getInstance(AMS);
                d.setTimeInMillis(entryAt);
                d = at(d, -1, 12);
                List<double[]> ev = new ArrayList<>(); // [time, kWh change, isCharge]
                for (int i = 0; i < 40 && !d.after(now); i++) {
                    Calendar noon = at(d, 0, 12);
                    if (noon.getTimeInMillis() > entryAt && !noon.after(now) && driving(cfg, over, noon))
                        ev.add(new double[]{noon.getTimeInMillis(), -commute, 0});
                    Calendar[] win = window(cfg, d);
                    double planned = log.optDouble(day(d), 0);
                    if (win[1].getTimeInMillis() > entryAt && !win[1].after(now) && planned > 0)
                        ev.add(new double[]{win[1].getTimeInMillis(), planned, 1});
                    d.add(Calendar.DAY_OF_YEAR, 1);
                }
                ev.sort((a, b) -> Double.compare(a[0], b[0]));
                for (double[] e : ev) {
                    estimated = true;
                    if (e[2] == 1) soc = Math.max(soc, Math.min(limit, soc + e[1]));
                    else soc = Math.max(0, soc + e[1]);
                }
            }
            // The last finished night the estimate counts as charged: ask once whether that really happened.
            if (entry.has("pct")) {
                String ack = p.getString("ack", "");
                Calendar d = at(now, -2, 12);
                JSONObject lc = null;
                for (int i = 0; i < 3; i++, d.add(Calendar.DAY_OF_YEAR, 1)) {
                    Calendar[] win = window(cfg, d);
                    double planned = log.optDouble(day(d), 0);
                    long end = win[1].getTimeInMillis();
                    if (planned > 0.05 && end > entryAt && !win[1].after(now) && now.getTimeInMillis() - end < 20 * 3600000L
                            && !ack.equals(day(d)))
                        lc = new JSONObject().put("date", day(d)).put("kwh", planned);
                }
                if (lc != null) out.put("lastCharge", lc);
            }
            JSONObject bat = new JSONObject();
            bat.put("kwh", soc).put("pct", soc / cap * 100).put("estimated", estimated).put("unset", unset)
                    .put("entryPct", entry.optDouble("pct", Double.NaN)).put("entryAt", entryAt)
                    .put("km", soc / cfg.optDouble("cons") * 100)
                    .put("ageH", entryAt > 0 ? (System.currentTimeMillis() - entryAt) / 3600000.0 : -1);
            out.put("battery", bat);

            if (pr == null) { out.put("error", err[0] != null ? err[0] : "No price data yet"); return out; }
            JSONObject src = new JSONObject().put("name", pr.optString("src")).put("fetched", pr.optLong("fetched"))
                    .put("made", pr.optString("made")).put("forecastFrom", pr.optLong("forecastFrom"));
            out.put("source", src);
            // Old data: the refresh failed (offline?) and the cache is from earlier.
            out.put("stale", System.currentTimeMillis() - pr.optLong("fetched") > 12 * 3600000L);

            Map<String, JSONArray> rows = new HashMap<>();
            JSONArray rr = pr.getJSONArray("rows");
            for (int i = 0; i < rr.length(); i++) {
                JSONArray r = rr.getJSONArray(i);
                rows.put(r.getString(0), r);
            }

            // Build the nights that the price data covers.
            List<Planner.Night> nights = new ArrayList<>();
            List<int[]> knownCount = new ArrayList<>();
            SimpleDateFormat key = fmt("yyyy-MM-dd HH:00");
            for (int n = 0; n < 8; n++) {
                Calendar date = at(n0, n, 12);
                Calendar[] win = window(cfg, date);
                List<Integer> hrs = new ArrayList<>();
                List<double[]> ps = new ArrayList<>();
                List<Boolean> kn = new ArrayList<>();
                int expected = 0;
                for (Calendar h = (Calendar) win[0].clone(); h.before(win[1]); h.add(Calendar.HOUR_OF_DAY, 1)) {
                    if (h.getTimeInMillis() < now.getTimeInMillis() - 60000) continue; // already past
                    expected++;
                    JSONArray r = rows.get(key.format(h.getTime()));
                    if (r == null || (r.isNull(1) && r.isNull(3))) continue;
                    boolean known = !r.isNull(1);
                    double m50 = known ? r.getDouble(1) : r.getDouble(3);
                    double m10 = known ? m50 : r.isNull(2) ? m50 : r.getDouble(2);
                    double m90 = known ? m50 : r.isNull(4) ? m50 : r.getDouble(4);
                    hrs.add(h.get(Calendar.HOUR_OF_DAY));
                    ps.add(new double[]{consumer(cfg, m10), consumer(cfg, m50), consumer(cfg, m90)});
                    kn.add(known);
                }
                if (hrs.isEmpty() || (n > 0 && hrs.size() < expected * 0.6)) { if (n == 0) continue; break; }
                Planner.Night nt = new Planner.Night();
                nt.date = day(date);
                int L = hrs.size();
                nt.hour = new int[L]; nt.p10 = new double[L]; nt.p50 = new double[L]; nt.p90 = new double[L]; nt.known = new boolean[L];
                int k = 0;
                for (int i = 0; i < L; i++) {
                    nt.hour[i] = hrs.get(i);
                    nt.p10[i] = ps.get(i)[0]; nt.p50[i] = ps.get(i)[1]; nt.p90[i] = ps.get(i)[2];
                    nt.known[i] = kn.get(i);
                    if (nt.known[i]) k++;
                }
                nt.commuteAfter = driving(cfg, over, at(date, 1, 12));
                nights.add(nt);
                knownCount.add(new int[]{k, L});
            }
            if (nights.isEmpty()) { out.put("error", "The price data doesn't cover the coming nights yet"); return out; }

            Planner.Input in = new Planner.Input();
            in.capacity = cap;
            in.startKwh = soc;
            Calendar first = Calendar.getInstance(AMS);
            first.setTime(fmt("yyyy-MM-dd").parse(nights.get(0).date));
            Calendar firstStart = window(cfg, at(first, 0, 12))[0];
            Calendar today = at(now, 0, 12);
            // Today's drive still to come (before noon on a driving day, ahead of the first charge)?
            in.preUseKwh = (driving(cfg, over, today) && now.before(today) && firstStart.after(today)) ? commute : 0;
            in.commuteKwh = commute;
            in.reserveKwh = cap * cfg.optDouble("reserve") / 100.0;
            in.limitKwh = limit;
            in.kw = cfg.optDouble("kw");
            in.eff = eff;
            in.maxHours = cfg.optDouble("maxHours");
            in.plugCost = Math.max(0, cfg.optDouble("plug"));
            in.nights = nights.toArray(new Planner.Night[0]);
            Planner.Result r = Planner.plan(in);

            JSONArray arr = new JSONArray();
            JSONObject newLog = new JSONObject();
            JSONObject hist = obj(p, "hist");
            String lastStarted;
            for (int i = 0; i < r.n; i++) {
                Planner.Night nt = in.nights[i];
                Calendar date = Calendar.getInstance(AMS);
                date.setTime(fmt("yyyy-MM-dd").parse(nt.date));
                date = at(date, 0, 12);
                Calendar[] win = window(cfg, date);
                JSONObject o = new JSONObject();
                o.put("date", nt.date).put("next", day(at(date, 1, 12)))
                        .put("commute", nt.commuteAfter).put("commuteOver", over.has(day(at(date, 1, 12))))
                        .put("grid", r.grid[i]).put("batt", r.batt[i])
                        .put("cost10", r.cost10[i]).put("cost50", r.cost50[i]).put("cost90", r.cost90[i])
                        .put("avg10", r.nightAvg10[i]).put("avg50", r.nightAvg50[i]).put("avg90", r.nightAvg90[i])
                        .put("from", r.from[i]).put("to", r.to[i]).put("contiguous", r.contiguous[i])
                        .put("morningPct", r.afterCharge[i] / cap * 100).put("eveningPct", r.afterDrive[i] / cap * 100)
                        .put("known", knownCount.get(i)[0]).put("hours", knownCount.get(i)[1])
                        .put("inProgress", !now.before(win[0])).put("first", nt.date.equals(day(n0)));
                arr.put(o);
                // Remember what the plan charges each night, to estimate the battery later.
                if (now.before(win[0])) {
                    newLog.put(nt.date, r.batt[i]);
                    History.record(hist, nt.date, r.grid[i], r.batt[i], r.cost50[i], r.nightAvg50[i],
                            knownCount.get(i)[0] == knownCount.get(i)[1]);
                }
            }
            // Keep logged nights that already started (they were decided before they began).
            for (Iterator<String> it = log.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!newLog.has(k) && k.compareTo(day(at(now, -14, 12))) >= 0) newLog.put(k, log.get(k));
            }
            // The newest night that has started: night 0 once it began, else the one before it.
            lastStarted = now.before(window(cfg, n0)[0]) ? day(at(n0, -1, 12)) : day(n0);
            History.prune(hist, day(at(now, -History.KEEP_DAYS, 12)));
            p.edit().putString("log", newLog.toString()).putString("hist", hist.toString()).apply();
            out.put("months", History.months(hist, lastStarted, cfg.optDouble("cons"), cfg.optDouble("fixed", 0)));

            out.put("nights", arr);
            out.put("startPct", Math.max(0, r.startAfterPreUse) / cap * 100);
            out.put("preUse", in.preUseKwh > 0);
            JSONObject t = new JSONObject();
            t.put("grid", r.totalGrid).put("batt", r.totalBatt).put("cost10", r.total10).put("cost50", r.total50).put("cost90", r.total90)
                    .put("baseline", r.baseline50).put("ref", r.refPrice);
            out.put("totals", t);
            out.put("shortfall", r.shortfall).put("shortfallNight", r.shortfallNight);
            boolean tonight = r.grid[0] > 0.05;
            boolean lowAgrees = (r.tonightLow > 0.05) == tonight, highAgrees = (r.tonightHigh > 0.05) == tonight;
            out.put("confidence", lowAgrees && highAgrees ? "sure" : "close");
            out.put("tonightLow", r.tonightLow).put("tonightHigh", r.tonightHigh);
            out.put("advice", advice(out, cfg));
            p.edit().putString("last", out.toString()).apply();
        } catch (Exception e) {
            try { out.put("error", "Planner error: " + e); } catch (Exception ignored) { }
        }
        return out;
    }

    static String hhmm(int h) { return String.format(Locale.US, "%02d:00", h); }

    static String weekday(String date) {
        try {
            return fmt("EEEE").format(fmt("yyyy-MM-dd").parse(date));
        } catch (Exception e) {
            return date;
        }
    }

    /** One-line advice for the notification and the widget: {title, text, charge}. */
    static JSONObject advice(JSONObject s, JSONObject cfg) throws Exception {
        JSONObject a = new JSONObject();
        JSONArray ns = s.optJSONArray("nights");
        JSONObject bat = s.getJSONObject("battery");
        if (ns == null || ns.length() == 0) { a.put("title", "No plan yet").put("text", "Open Charge Planner").put("charge", false); return a; }
        JSONObject n0 = ns.getJSONObject(0);
        // Night 0 can be missing from the price data; then the first night is a later one.
        String when = n0.optBoolean("inProgress") ? "now" : n0.optBoolean("first", true) ? "tonight" : weekday(n0.optString("date")) + " night";
        String pct = (bat.optBoolean("estimated") ? "~" : "") + Math.round(bat.optDouble("pct")) + "%";
        if (n0.optDouble("grid") > 0.05) {
            String span = n0.optInt("from") >= 0 ? hhmm(n0.optInt("from")) + "–" + hhmm(n0.optInt("to")) : "";
            a.put("title", ("now".equals(when) ? "Plug in now" : "Charge " + when) + (span.isEmpty() ? "" : " · " + span));
            a.put("text", String.format(Locale.US, "Battery %s → %d%% by morning. %.0f kWh for about €%.2f (%.0f ct/kWh).",
                    pct, Math.round(n0.optDouble("morningPct")), n0.optDouble("grid"), n0.optDouble("cost50"),
                    n0.optDouble("cost50") / n0.optDouble("grid") * 100));
            a.put("short", String.format(Locale.US, "+%.0f kWh · €%.2f · to %d%%", n0.optDouble("batt"), n0.optDouble("cost50"), Math.round(n0.optDouble("morningPct"))));
            a.put("charge", true);
        } else {
            String next = null;
            JSONObject nn = null;
            for (int i = 1; i < ns.length(); i++) if (ns.getJSONObject(i).optDouble("grid") > 0.05) { nn = ns.getJSONObject(i); break; }
            if (nn != null) next = weekday(nn.optString("date")) + " night";
            a.put("title", "No need to charge " + when);
            a.put("text", "Battery " + pct + " is enough" + (next == null ? " for the coming days." :
                    String.format(Locale.US, ". Next charge: %s (%.0f ct/kWh).", next, nn.optDouble("cost50") / nn.optDouble("grid") * 100)));
            a.put("short", next == null ? "Enough for the coming days" : "Next charge: " + next);
            a.put("charge", false);
        }
        if ("close".equals(s.optString("confidence"))) a.put("text", a.getString("text") + " Close call: depends on the forecast.");
        if (s.optBoolean("shortfall")) a.put("text", a.getString("text") + (s.optInt("shortfallNight", -1) < 0
                ? " Your battery is below your reserve already." : " Range is tight: even this plan dips below your reserve."));
        if (s.optBoolean("stale")) a.put("text", a.getString("text") + " No connection to the price service: this uses older prices.");
        if (bat.optBoolean("unset")) a.put("text", "Enter your battery % first (plan assumes 50%). " + a.getString("text"));
        else if (bat.optDouble("ageH") > 72) a.put("text", a.getString("text") + " Your battery % is from " + Math.round(bat.optDouble("ageH") / 24) + " days ago: update it for a sharper plan.");
        return a;
    }

    /** The last computed state, without network (for quick reads). */
    static JSONObject last(Context c) {
        return obj(prefs(c), "last");
    }
}
