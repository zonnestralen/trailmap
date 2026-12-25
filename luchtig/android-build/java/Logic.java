package io.github.zonnestralen.luchtig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The rules behind the alerts: run score, commute check, sunrise. No Android classes in here,
 * so it runs in a plain Java test, and the app and the notifications share the same answers.
 */
final class Logic {
    static final TimeZone AMS = TimeZone.getTimeZone("Europe/Amsterdam");
    private static final int[] BFT = {1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118}; // km/h, KNMI scale

    private Logic() { }

    static int bft(double kmh) {
        long v = Math.round(kmh);
        int b = 0;
        while (b < BFT.length && v >= BFT[b]) b++;
        return b;
    }

    // ---------- weather in a time window ----------

    /** What the weather does at one place between two moments. NaN = not known. */
    static class Win {
        double rainMm = 0, rainPeak = 0;       // total mm, highest mm/h
        boolean rainKnown = false;
        double prob = Double.NaN;              // highest chance of rain, %
        double temp = Double.NaN, feels = Double.NaN; // middle of the window
        double wind = Double.NaN, gust = Double.NaN;  // highest, km/h
        double cloud = Double.NaN;             // average low and mid-level cloud, %
        boolean slippery = false;
        String slipWhy = "";
        long rainFrom = 0, rainTo = 0;         // epoch seconds of the wet part
    }

    static double num(JSONArray a, int i) {
        return a == null || i < 0 || i >= a.length() || a.isNull(i) ? Double.NaN : a.optDouble(i, Double.NaN);
    }

    static double max(double a, double b) { return Double.isNaN(a) ? b : Double.isNaN(b) ? a : Math.max(a, b); }

    /** One place from an Open-Meteo answer (timeformat=unixtime), radar = Buienradar's two hours or null. */
    static Win window(JSONObject om, List<double[]> radar, long from, long to) {
        Win w = new Win();
        JSONObject h = om.optJSONObject("hourly");
        if (h == null) h = new JSONObject();
        JSONArray t = h.optJSONArray("time");
        int n = t == null ? 0 : t.length();
        JSONArray temp = h.optJSONArray("temperature_2m"), feels = h.optJSONArray("apparent_temperature"),
                rain = h.optJSONArray("precipitation"), prob = h.optJSONArray("precipitation_probability"),
                snow = h.optJSONArray("snowfall"), code = h.optJSONArray("weather_code"),
                dew = h.optJSONArray("dew_point_2m"), wind = h.optJSONArray("wind_speed_10m"), gust = h.optJSONArray("wind_gusts_10m");
        JSONArray low = h.optJSONArray("cloud_cover_low"), midCloud = h.optJSONArray("cloud_cover_mid");
        double clouds = 0;
        int cloudHours = 0;
        long mid = (from + to) / 2, best = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            long at = t.optLong(i);
            if (Math.abs(at - mid) < best) {
                best = Math.abs(at - mid);
                w.temp = num(temp, i);
                w.feels = num(feels, i);
            }
            if (at > from - 1800 && at < to + 1800) {
                w.wind = max(w.wind, num(wind, i));
                // Two layers cover more sky than one: only the gaps in both let light through.
                double c = 100 - (100 - num(low, i)) * (100 - num(midCloud, i)) / 100;
                if (!Double.isNaN(c)) { clouds += c; cloudHours++; }
            }
            // Sums, gusts and chances at time T cover the hour before T.
            if (at > from && at - 3600 < to) {
                w.gust = max(w.gust, num(gust, i));
                w.prob = max(w.prob, num(prob, i));
            }
        }
        if (cloudHours > 0) w.cloud = clouds / cloudHours;
        if (best > 5400) { w.temp = w.feels = Double.NaN; } // the forecast does not reach this window

        // Slippery: snow, freezing rain, or a frozen wet or frosty road.
        for (int i = 0; i < n; i++) {
            long at = t.optLong(i);
            if (at <= from - 1800 || at >= to + 3600) continue;
            int c = (int) max(num(code, i), -1);
            double tt = num(temp, i);
            if (c == 56 || c == 57 || c == 66 || c == 67) slip(w, 4, "freezing rain");
            else if (num(snow, i) > 0 || (c >= 71 && c <= 77) || c == 85 || c == 86) slip(w, 3, "snow");
            else if (tt <= 1.0) {
                double wet = 0;
                for (int k = Math.max(0, i - 5); k <= i; k++) { double r = num(rain, k); if (r > 0) wet += r; }
                if (wet >= 0.2) slip(w, 2, "wet roads can freeze");
                else if (tt <= 0 && tt - num(dew, i) <= 1.0) slip(w, 1, "frost on the road");
            }
        }

        // Rain: radar when it covers the window, otherwise the model's 15 minutes, otherwise its hours.
        if (radar != null && radar.size() > 1 && radar.get(0)[0] <= from + 600 && radar.get(radar.size() - 1)[0] >= to - 600) {
            w.rainKnown = true;
            for (double[] r : radar) if (r[0] >= from && r[0] < to) wet(w, (long) r[0], (long) r[0] + 300, r[1], 300);
        } else {
            JSONObject q = om.optJSONObject("minutely_15");
            JSONArray qt = q == null ? null : q.optJSONArray("time"), qr = q == null ? null : q.optJSONArray("precipitation");
            if (covers(qt, qr, 900, from, to)) sums(w, qt, qr, 900, from, to);
            else if (covers(t, rain, 3600, from, to)) sums(w, t, rain, 3600, from, to);
        }
        return w;
    }

    private static int slipRank(String s) {
        return s.equals("freezing rain") ? 4 : s.equals("snow") ? 3 : s.equals("wet roads can freeze") ? 2 : s.isEmpty() ? 0 : 1;
    }

    private static void slip(Win w, int rank, String why) {
        w.slippery = true;
        if (rank > slipRank(w.slipWhy)) w.slipWhy = why;
    }

    /** True when there is a value for the whole window. */
    private static boolean covers(JSONArray t, JSONArray r, int step, long from, long to) {
        long have = 0;
        for (int i = 0; t != null && i < t.length(); i++) {
            long end = t.optLong(i), over = Math.min(end, to) - Math.max(end - step, from);
            if (over > 0 && !Double.isNaN(num(r, i))) have += over;
        }
        return have >= to - from;
    }

    private static void sums(Win w, JSONArray t, JSONArray r, int step, long from, long to) {
        for (int i = 0; t != null && i < t.length(); i++) {
            long end = t.optLong(i), start = end - step;
            long over = Math.min(end, to) - Math.max(start, from);
            double mm = num(r, i);
            if (over <= 0 || Double.isNaN(mm)) continue;
            w.rainKnown = true;
            wet(w, Math.max(start, from), Math.min(end, to), mm * 3600 / step, over);
        }
    }

    private static void wet(Win w, long a, long b, double mmh, long secs) {
        if (mmh < 0.1) return; // drizzle below what radar can see
        w.rainMm += mmh * secs / 3600.0;
        w.rainPeak = Math.max(w.rainPeak, mmh);
        if (w.rainFrom == 0) w.rainFrom = a;
        w.rainTo = b;
    }

    /** Buienradar's text: "087|19:05" per 5 minutes; mm/h = 10^((value-109)/32). Returns {epoch seconds, mm/h}. */
    static List<double[]> raintext(String s, long now) {
        List<double[]> out = new ArrayList<>();
        if (s == null) return out;
        double last = 0;
        for (String line : s.split("\\r?\\n")) {
            String[] p = line.trim().split("\\|");
            if (p.length != 2 || !p[1].matches("\\d\\d:\\d\\d")) continue;
            int v;
            try { v = (int) Math.round(Double.parseDouble(p[0].replace(',', '.'))); } catch (NumberFormatException e) { continue; }
            double at;
            if (out.isEmpty()) {
                // Clock time without a date: take the moment nearest to now, so midnight goes well.
                Calendar c = Calendar.getInstance(AMS);
                c.setTimeInMillis(now * 1000);
                c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(p[1].substring(0, 2)));
                c.set(Calendar.MINUTE, Integer.parseInt(p[1].substring(3)));
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                at = c.getTimeInMillis() / 1000.0;
                if (at - now > 43200) at -= 86400;
                if (now - at > 43200) at += 86400;
            } else at = last + 300;
            last = at;
            out.add(new double[]{at, v <= 0 ? 0 : Math.pow(10, (v - 109) / 32.0)});
        }
        return out;
    }

    // ---------- run score ----------

    static JSONObject run(Win w, JSONObject cfg) throws Exception { return run(w, cfg, Double.NaN); }

    /** sun = chance of seeing the sun rise, 0 to 1, or NaN when it plays no part. */
    static JSONObject run(Win w, JSONObject cfg, double sun) throws Exception {
        JSONObject o = new JSONObject();
        if (Double.isNaN(w.temp) || Double.isNaN(w.wind) || !w.rainKnown)
            return o.put("error", "No forecast for this hour yet.");
        int drop = cfg.optInt("windDrop", 5), cap = cfg.optInt("windCap", 7);
        double lo = cfg.optDouble("feelsMin", 5), hi = cfg.optDouble("feelsMax", 18);
        double score = 10;
        JSONArray why = new JSONArray();
        // Rain weighs most: any rain in the hour costs at least 4 points.
        boolean wet = w.rainMm >= 0.05;
        if (wet) {
            double p = Math.min(8, 4 + 1.5 * w.rainPeak);
            score -= p;
            why.put(part("Rain " + mm(w.rainMm), p));
        } else if (w.prob >= 50) {
            score -= 1;
            why.put(part("Rain chance " + Math.round(w.prob) + "%", 1));
        }
        int b = bft(w.wind);
        double wp = b >= drop ? 3 + 2 * (b - drop) : b == drop - 1 ? 1 : 0;
        if (wp > 0) {
            wp = Math.min(wp, 8);
            score -= wp;
            why.put(part("Wind " + b + " Bft", wp));
        }
        double f = Double.isNaN(w.feels) ? w.temp : w.feels;
        double off = f < lo ? lo - f : f > hi ? f - hi : 0;
        if (off > 0) {
            double p = Math.min(4, off * 0.4);
            score -= p;
            if (p >= 0.25) why.put(part(f < lo ? "Cold" : "Heat", p));
        }
        if (w.slippery) {
            score -= 2;
            why.put(part("Slippery: " + w.slipWhy, 2));
        }
        // Chris's rules: cold or mostly overcast is poor running weather, whatever else is right. Seeing the sun rise
        // lifts any run by up to 3 points, also a cold one, but never past the limits for overcast and hard wind.
        double coldBelow = cfg.optDouble("coldBelow", 5);
        int overcastFrom = cfg.optInt("overcastFrom", 75);
        boolean cold = f < coldBelow, grey = w.cloud > overcastFrom;
        double bonus = cfg.optBoolean("sunBonus", true) ? sunBonus(sun) : 0;
        int most = cold && grey ? 3 : 4;
        boolean over = Math.round(score) > most;
        if (cold) {
            if (over && !grey) why.put(note("Colder than " + Math.round(coldBelow) + "°C: " + most + " at most" + (bonus > 0 ? ", before the sun" : "")));
            score = Math.min(score, most - 0.25 * (coldBelow - f)); // colder is worse
        }
        bonus = Math.min(bonus, 10 - score);
        if (bonus >= 0.05) {
            score += bonus;
            why.put(note("+" + number(bonus) + " sun at sunrise"));
        }
        if (grey) {
            if (over || Math.round(score) > most) why.put(note((cold ? "Cold and overcast" : "Overcast") + ": " + most + " at most"));
            score = Math.min(score, most);
        }
        if (b >= cap) {
            if (score > 3) why.put(note("Wind from " + cap + " Bft: 3 at most"));
            score = Math.min(score, 3);
        }
        int s = (int) Math.max(1, Math.min(10, Math.round(score)));
        String verdict = s >= 8 ? "Go!" : s >= 6 ? "Good enough." : s >= 4 ? "Only if you must." : "Skip it.";
        String line = s + "/10: " + (wet ? "rain " + mm(w.rainMm) : "dry");
        if (cold || grey) line += (b >= drop - 1 ? ", wind " + b + " Bft" : "") + (wet ? ", " : ", but ")
                + (grey ? "overcast" : "") + (cold && grey ? " and " : "") + (cold ? "feels like " + (long) Math.min(Math.round(f), Math.ceil(coldBelow) - 1) + "°C" : "");
        else line += ", " + Math.round(w.temp) + "°C, wind " + b + " Bft";
        line += (w.slippery ? ", slippery" : "") + ". " + verdict;
        return o.put("score", s).put("line", line).put("verdict", verdict).put("why", why)
                .put("temp", w.temp).put("feels", f).put("bft", b).put("rain", w.rainMm);
    }

    private static JSONObject part(String name, double points) throws Exception {
        return note(name + ": " + points(points) + " off");
    }

    private static JSONObject note(String text) throws Exception { return new JSONObject().put("text", text); }

    /** Points for the chance of seeing the sun rise: none up to 20%, all 3 from 80%. */
    static double sunBonus(double chance) {
        return Double.isNaN(chance) ? 0 : 3 * Math.max(0, Math.min(1, (chance - 0.2) / 0.6));
    }

    private static String number(double p) { return String.format(Locale.US, "%.1f", p).replace(".0", ""); }

    private static String points(double p) {
        String s = number(p);
        return s + (s.equals("1") ? " point" : " points");
    }

    static String mm(double v) {
        return v >= 9.95 ? Math.round(v) + " mm" : String.format(Locale.US, "%.1f mm", Math.max(0.1, v));
    }

    // ---------- seeing the sun rise ----------

    /** Compass direction of the sunrise, degrees: about 130 in December, 50 in June. */
    static double sunAzimuth(long sunrise, double lat) {
        double m = Math.toRadians((357.5291 + 0.98560028 * (sunrise / 86400.0 - 10957.5)) % 360);
        double l = Math.toRadians((Math.toDegrees(m) + 1.9148 * Math.sin(m) + 0.02 * Math.sin(2 * m) + 282.9372) % 360);
        double sinD = Math.sin(l) * Math.sin(Math.toRadians(23.4397));
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, sinD / Math.cos(Math.toRadians(lat))))));
    }

    /** {lat, lon} at a distance in a compass direction. */
    static double[] away(double lat, double lon, double km, double deg) {
        double a = Math.toRadians(deg);
        return new double[]{lat + km * Math.cos(a) / 111.2, lon + km * Math.sin(a) / (111.2 * Math.cos(Math.toRadians(lat)))};
    }

    /**
     * Chance of seeing the sun in the first half hour after sunrise, 0 to 1; NaN = not known.
     * A low sun shines in under the clouds: low cloud blocks it some 25 km away, mid cloud some 80 km away.
     * So the forecast is read here, at 25 km and at 80 km towards the sunrise.
     */
    static double sunChance(JSONObject here, JSONObject near, JSONObject far, long sunrise) {
        long t = sunrise + 900;
        double low = 0.4 * value(here, "cloud_cover_low", t) + 0.6 * value(near, "cloud_cover_low", t);
        double mid = 0.3 * value(near, "cloud_cover_mid", t) + 0.7 * value(far, "cloud_cover_mid", t);
        double high = value(far, "cloud_cover_high", t);
        double p = (1 - low / 100) * (1 - 0.8 * mid / 100) * (1 - (Double.isNaN(high) ? 0 : 0.3 * high / 100));
        double seen = value(here, "visibility", t); // metres
        if (seen < 1000) p *= 0.05; else if (seen < 5000) p *= 0.5; // fog, haze
        return Double.isNaN(p) ? p : Math.max(0, Math.min(1, p));
    }

    /** An hourly value at a moment, on a straight line between the hours around it. */
    private static double value(JSONObject om, String name, long at) {
        JSONObject h = om.optJSONObject("hourly");
        JSONArray t = h == null ? null : h.optJSONArray("time"), v = h == null ? null : h.optJSONArray(name);
        for (int i = 0; t != null && i + 1 < t.length(); i++) {
            long a = t.optLong(i), b = t.optLong(i + 1);
            if (at >= a && at < b) return num(v, i) + (num(v, i + 1) - num(v, i)) * (at - a) / (double) (b - a);
        }
        return Double.NaN;
    }

    static String sunText(long sunrise, double chance) {
        String s = "Sunrise " + clock(sunrise);
        if (Double.isNaN(chance)) return s;
        return s + (chance >= 0.6 ? " likely visible" : chance >= 0.3 ? " maybe visible" : " likely hidden") + " (" + percent(chance) + "%)";
    }

    /** A chance in steps of 5%, and never quite certain. */
    static long percent(double chance) { return Math.max(5, Math.min(95, Math.round(chance * 20) * 5)); }

    // ---------- the mornings ahead ----------

    /** Sunrise tomorrow, on the coming Saturday and on the coming Sunday, in order; a day that is both comes once. */
    static long[] mornings(long now, double lat, double lon) {
        long[] all = new long[3];
        int n = 0;
        for (int d = 1; d <= 7; d++) {
            Calendar c = day(now, d);
            if (d == 1 || isoDay(c) >= 6) all[n++] = sunrise(c, lat, lon);
        }
        return Arrays.copyOf(all, n);
    }

    /** Marks the best morning (score, then the chance of seeing the sun, then the first) and those three or more days off, which may still change. */
    static JSONArray compare(JSONObject[] runs, long now) throws Exception {
        JSONObject best = null;
        int scored = 0;
        long sure = day(now, 3).getTimeInMillis() / 1000 - 12 * 3600; // the start of that day, give or take a clock change
        JSONArray out = new JSONArray();
        for (JSONObject r : runs) {
            out.put(r.put("mayChange", r.optLong("at") >= sure));
            if (r.has("error")) continue;
            scored++;
            int more = best == null ? 1 : r.optInt("score") - best.optInt("score");
            if (more > 0 || more == 0 && r.optInt("sunChance") > best.optInt("sunChance")) best = r;
        }
        if (scored > 1) best.put("best", true);
        return out;
    }

    // ---------- commute ----------

    /** names and wins run in parallel: where he leaves and where he arrives. */
    static JSONObject commute(String[] names, Win[] wins, JSONObject cfg) throws Exception {
        double rainLimit = cfg.optDouble("rainMm", 0.3);
        int windLimit = cfg.optInt("windBft", 6);
        List<String> title = new ArrayList<>(), text = new ArrayList<>();
        int known = 0;
        Win rainW = null, windW = null, slipW = null;
        String rainN = "", windN = "", slipN = "";
        for (int i = 0; i < wins.length; i++) {
            Win w = wins[i];
            if (!Double.isNaN(w.wind) && !Double.isNaN(w.temp) && w.rainKnown) known++;
            if (w.rainMm >= rainLimit && (rainW == null || w.rainMm > rainW.rainMm)) { rainW = w; rainN = names[i]; }
            // Gusts count too: from two Bft above the limit they push a car around.
            if ((bft(w.wind) >= windLimit || bft(w.gust) >= windLimit + 2) && (windW == null || max(w.gust, w.wind) > max(windW.gust, windW.wind))) { windW = w; windN = names[i]; }
            if (w.slippery && (slipW == null || slipRank(w.slipWhy) > slipRank(slipW.slipWhy))) { slipW = w; slipN = names[i]; }
        }
        JSONObject o = new JSONObject();
        if (known < wins.length) return o.put("error", "No forecast for this drive yet.");
        if (slipW != null) { title.add("slippery roads"); text.add(cap(slipW.slipWhy) + " near " + slipN + ", " + Math.round(slipW.temp) + "°C."); }
        if (rainW != null) { title.add(rainW.rainPeak >= 5 ? "heavy rain" : "rain"); text.add("Rain near " + rainN + " " + clock(rainW.rainFrom) + " to " + clock(rainW.rainTo) + ", " + mm(rainW.rainMm) + "."); }
        if (windW != null) {
            title.add("strong wind");
            text.add("Wind " + bft(windW.wind) + " Bft near " + windN + (Double.isNaN(windW.gust) ? "" : ", gusts " + Math.round(windW.gust) + " km/h") + ".");
        }
        boolean alert = !title.isEmpty();
        if (!alert) text.add("No rain, strong wind or slippery roads expected.");
        return o.put("alert", alert).put("title", alert ? cap(join(title)) : "Clear drive").put("text", String.join(" ", text));
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static String join(List<String> l) {
        if (l.size() < 2) return l.isEmpty() ? "" : l.get(0);
        return String.join(", ", l.subList(0, l.size() - 1)) + " and " + l.get(l.size() - 1);
    }

    static String clock(long sec) {
        Calendar c = Calendar.getInstance(AMS);
        c.setTimeInMillis(sec * 1000);
        return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    // ---------- times ----------

    /** ISO day of the week: 1 = Monday to 7 = Sunday. */
    static int isoDay(Calendar c) { return (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1; }

    static boolean hasDay(JSONArray days, Calendar c) {
        for (int i = 0; days != null && i < days.length(); i++) if (days.optInt(i) == isoDay(c)) return true;
        return false;
    }

    static int minutes(String hhmm, int fallback) {
        try {
            String[] x = hhmm.split(":");
            int m = Integer.parseInt(x[0].trim()) * 60 + Integer.parseInt(x[1].trim());
            return m >= 0 && m < 1440 ? m : fallback;
        } catch (Exception e) { return fallback; }
    }

    /** First departure on a chosen day whose moment minus lead lies after now; 0 if no days are chosen. */
    static long nextCommute(long now, JSONObject cfg, long lead) {
        int m = minutes(cfg.optString("commuteTime", "17:00"), 1020);
        for (int d = 0; d < 8; d++) {
            Calendar c = day(now, d);
            c.set(Calendar.HOUR_OF_DAY, m / 60);
            c.set(Calendar.MINUTE, m % 60);
            long at = c.getTimeInMillis() / 1000;
            if (at - lead > now && hasDay(cfg.optJSONArray("commuteDays"), c)) return at;
        }
        return 0;
    }

    /** First sunrise after now on one of the days (null = any day); 0 if there is none. */
    static long nextSunrise(long now, double lat, double lon, JSONArray days) {
        for (int d = 0; d < 9; d++) {
            Calendar c = day(now, d);
            long at = sunrise(c, lat, lon);
            if (at > now && (days == null || hasDay(days, c))) return at;
        }
        return 0;
    }

    private static Calendar day(long now, int plus) {
        Calendar c = Calendar.getInstance(AMS);
        c.setTimeInMillis(now * 1000);
        c.add(Calendar.DAY_OF_YEAR, plus);
        c.set(Calendar.HOUR_OF_DAY, 12);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    /** Sunrise on the calendar's date (sunrise equation, good to about a minute at Dutch latitudes). */
    static long sunrise(Calendar noon, double lat, double lon) {
        double jd = Math.floor(noon.getTimeInMillis() / 86400000.0) + 2440587.5 + 0.5; // that day's 12:00 UTC
        double n = Math.round(jd - 2451545.0);
        double j = n + 0.0008 - lon / 360;
        double m = Math.toRadians((357.5291 + 0.98560028 * j) % 360);
        double c = 1.9148 * Math.sin(m) + 0.02 * Math.sin(2 * m) + 0.0003 * Math.sin(3 * m);
        double l = Math.toRadians((Math.toDegrees(m) + c + 180 + 102.9372) % 360);
        double transit = 2451545.0 + j + 0.0053 * Math.sin(m) - 0.0069 * Math.sin(2 * l);
        double sinD = Math.sin(l) * Math.sin(Math.toRadians(23.4397));
        double cosD = Math.cos(Math.asin(sinD));
        double phi = Math.toRadians(lat);
        double cosW = (Math.sin(Math.toRadians(-0.833)) - Math.sin(phi) * sinD) / (Math.cos(phi) * cosD);
        double w = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cosW))));
        return Math.round((transit - w / 360 - 2440587.5) * 86400);
    }
}
