package io.github.zonnestralen.spits;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Turns a TomTom route into a Google Maps navigation link that follows the same roads.
 * Google Maps can't take TomTom's via circles, so the stops are points on the route line itself:
 * the spot closest to each via point, or a third and two thirds along the way when there are none.
 * The same logic lives in index.html (navPoints) for the app.
 */
public class SpitsNav {
    static final String MAPS = "com.google.android.apps.maps";

    static String mapsUrl(JSONObject cfg, boolean toWork, JSONObject route, JSONArray via) {
        try {
            String dest = cfg.optString(toWork ? "workAddr" : "homeAddr", "");
            if (dest.isEmpty()) {
                JSONObject b = cfg.getJSONObject(toWork ? "work" : "home");
                dest = fmt(b.getDouble("lat"), b.getDouble("lon"));
            }
            StringBuilder wp = new StringBuilder();
            for (double[] p : points(route, via)) {
                if (wp.length() > 0) wp.append("|");
                wp.append(fmt(p[0], p[1]));
            }
            return "https://www.google.com/maps/dir/?api=1&travelmode=driving&dir_action=navigate&destination="
                    + URLEncoder.encode(dest, "UTF-8")
                    + (wp.length() > 0 ? "&waypoints=" + URLEncoder.encode(wp.toString(), "UTF-8") : "");
        } catch (Exception e) {
            return "";
        }
    }

    static String fmt(double lat, double lon) {
        return String.format(Locale.US, "%.5f,%.5f", lat, lon);
    }

    static double dist(double la1, double lo1, double la2, double lo2) {
        double r = Math.PI / 180, dl = (la2 - la1) * r, dn = (lo2 - lo1) * r;
        double h = Math.pow(Math.sin(dl / 2), 2) + Math.cos(la1 * r) * Math.cos(la2 * r) * Math.pow(Math.sin(dn / 2), 2);
        return 2 * 6371e3 * Math.asin(Math.sqrt(h));
    }

    static List<double[]> points(JSONObject route, JSONArray via) throws Exception {
        List<double[]> P = new ArrayList<>();
        JSONArray legs = route.optJSONArray("legs");
        for (int l = 0; legs != null && l < legs.length(); l++) {
            JSONArray pts = legs.getJSONObject(l).optJSONArray("points");
            for (int i = 0; pts != null && i < pts.length(); i++) {
                JSONObject q = pts.getJSONObject(i);
                P.add(new double[]{q.getDouble("latitude"), q.getDouble("longitude")});
            }
        }
        List<double[]> out = new ArrayList<>();
        if (P.size() < 2) return out;
        double[] cum = new double[P.size()];
        for (int i = 1; i < P.size(); i++)
            cum[i] = cum[i - 1] + dist(P.get(i - 1)[0], P.get(i - 1)[1], P.get(i)[0], P.get(i)[1]);
        double L = cum[cum.length - 1];
        List<Integer> idx = new ArrayList<>();
        int m = via == null ? 0 : via.length();
        if (m > 0) {
            for (int k = 0; k < m; k++) {
                JSONObject v = via.getJSONObject(k);
                double la = v.getDouble("lat"), lo = v.getDouble("lon"), bd = Double.MAX_VALUE;
                int b = -1;
                for (int i = 0; i < P.size(); i++) {
                    if (cum[i] < 2000 || cum[i] > L - 2000) continue;
                    double d = dist(P.get(i)[0], P.get(i)[1], la, lo);
                    if (d < bd) { bd = d; b = i; }
                }
                if (b >= 0 && !idx.contains(b)) idx.add(b);
            }
        } else {
            for (double f : new double[]{1 / 3.0, 2 / 3.0}) {
                for (int i = 0; i < P.size(); i++) if (cum[i] >= L * f) { if (!idx.contains(i)) idx.add(i); break; }
            }
        }
        List<Integer> moved = new ArrayList<>();
        for (int i : idx) { int j = onStretch(route, cum, i); if (!moved.contains(j)) moved.add(j); }
        Collections.sort(moved);
        for (int i = 0; i < moved.size() && i < 3; i++) out.add(P.get(moved.get(i)));
        return out;
    }

    /**
     * Google snaps a stop to the nearest road, so a stop near an exit or beside a parallel road lands on the wrong one.
     * Moves the stop to the middle of a long A/N-road stretch between two manoeuvres (within 6 km), away from junctions.
     */
    static int onStretch(JSONObject route, double[] cum, int i) {
        try {
            JSONObject g = route.optJSONObject("guidance");
            JSONArray ins = g == null ? null : g.optJSONArray("instructions");
            if (ins == null) return i;
            double L = cum[cum.length - 1];
            int[] own = null, near = null;
            double nearLen = 0;
            for (int k = 0; k + 1 < ins.length(); k++) {
                JSONObject x = ins.getJSONObject(k);
                if (!x.has("pointIndex") || !ins.getJSONObject(k + 1).has("pointIndex")) continue;
                int a = x.getInt("pointIndex"), b = ins.getJSONObject(k + 1).getInt("pointIndex");
                if (b <= a || b >= cum.length) continue;
                boolean road = false;
                JSONArray rn = x.optJSONArray("roadNumbers");
                for (int q = 0; rn != null && q < rn.length(); q++) if (rn.optString(q, "").matches("^[AN]\\d+$")) road = true;
                double len = cum[b] - cum[a];
                int m = mid(cum, a, b);
                boolean ok = cum[m] >= 2000 && cum[m] <= L - 2000;
                if (a <= i && i <= b && own == null) own = new int[]{a, b, road ? 1 : 0, ok ? 1 : 0};
                if (road && ok && len >= 1500 && cum[b] >= cum[i] - 6000 && cum[a] <= cum[i] + 6000 && len > nearLen) {
                    near = new int[]{a, b};
                    nearLen = len;
                }
            }
            if (own != null && own[2] == 1 && own[3] == 1 && cum[own[1]] - cum[own[0]] >= 3000) return mid(cum, own[0], own[1]);
            if (near != null) return mid(cum, near[0], near[1]);
            if (own != null && own[3] == 1 && cum[own[1]] - cum[own[0]] >= 1500) return mid(cum, own[0], own[1]);
        } catch (Exception ignored) { }
        return i;
    }

    static int mid(double[] cum, int a, int b) {
        double m = (cum[a] + cum[b]) / 2;
        int j = a;
        while (j < b && cum[j] < m) j++;
        return j;
    }

    /** Intent that opens the link in Google Maps, or in whatever handles it when Maps isn't installed. */
    static Intent intent(Context c, String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.getPackageManager().getPackageInfo(MAPS, 0);
            i.setPackage(MAPS);
        } catch (Exception ignored) { }
        return i;
    }
}
