package io.github.zonnestralen.spits;

import android.content.SharedPreferences;
import io.github.zonnestralen.car.CarMediaService;
import io.github.zonnestralen.car.Tile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;

/** SpitsTracker in Android Auto: a tile per trip and one for leaving later. The direction follows the clock, like the widget. */
public class SpitsCar extends CarMediaService {
    private static final long LATER_MS = 15 * 60000L;
    private Tile later;
    private long laterAt;
    private String laterKey = "";

    @Override protected String label() { return "Traffic"; }

    @Override protected long maxAge() { return 5 * 60000L; }

    @Override protected List<Tile> load() throws Exception {
        SharedPreferences p = SpitsAlert.prefs(this);
        String raw = p.getString("config", null);
        if (raw == null) throw new Exception("Open SpitsTracker on your phone to set it up");
        JSONObject cfg = new JSONObject(raw), home = cfg.getJSONObject("home");
        String key = cfg.getString("key");
        boolean toWork = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 12;
        JSONArray trips = cfg.optJSONArray("trips");
        if (trips == null || trips.length() == 0) // settings saved by an older version: only the trip shown there
            trips = new JSONArray().put(new JSONObject().put("name", cfg.optString("workName", "work")).put("pos", cfg.getJSONObject("work"))
                    .put("routes", cfg.optJSONArray("routes")).put("main", true));
        long now = System.currentTimeMillis();
        TimeZone zone = TimeZone.getDefault();
        List<Tile> out = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<List<Future<SpitsTalk.Way>>> asked = new ArrayList<>();
            for (int i = 0; i < trips.length(); i++) {
                JSONObject t = trips.getJSONObject(i), work = t.getJSONObject("pos");
                JSONArray defs = t.optJSONArray("routes");
                List<Future<SpitsTalk.Way>> l = new ArrayList<>();
                for (int k = 0; k < Math.max(1, defs == null ? 0 : defs.length()); k++) {
                    JSONObject def = defs == null || defs.length() == 0 ? new JSONObject() : defs.getJSONObject(k);
                    l.add(pool.submit(() -> way(p, key, toWork ? home : work, toWork ? work : home, def, toWork)));
                }
                asked.add(l);
            }
            Exception failed = null;
            int mainTravel = 0;
            JSONObject main = null;
            for (int i = 0; i < trips.length(); i++) {
                List<SpitsTalk.Way> ways = new ArrayList<>();
                for (Future<SpitsTalk.Way> f : asked.get(i)) try { ways.add(f.get()); } catch (java.util.concurrent.ExecutionException e) {
                    if (e.getCause() instanceof Exception) failed = (Exception) e.getCause(); else throw e;
                }
                JSONObject t = trips.getJSONObject(i);
                if (ways.isEmpty()) continue;
                if (ways.size() == asked.get(i).size()) { // all answered, so the first is the regular route
                    SpitsTalk.Way fast = ways.get(0);
                    for (SpitsTalk.Way w : ways) if (w.travel < fast.travel) fast = w;
                    SpitsLog.add(p, toWork, t.optString("name", "work"), ways.get(0).travel, fast.travel, fast.name);
                }
                Tile tile = SpitsTalk.trip("trip" + i, t.optString("name", "work"), toWork, ways, now, zone);
                boolean isMain = t.optBoolean("main");
                out.add(isMain ? 0 : out.size(), tile);
                if (isMain) { main = t; mainTravel = ways.get(0).travel; }
            }
            if (out.isEmpty()) throw failed != null ? failed : new Exception("No route found");
            if (main != null) out.add(later(pool, p, key, home, main, toWork, mainTravel, now, zone));
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    private static long nextCall;

    /** TomTom allows five calls a second, so they start a quarter of a second apart; "too busy" gets one more try. */
    private static JSONObject ask(SharedPreferences p, String key, JSONObject a, JSONObject b, JSONArray via, boolean toWork, String extra) throws Exception {
        for (int tries = 0; ; tries++) {
            long wait;
            synchronized (SpitsCar.class) {
                long now = android.os.SystemClock.elapsedRealtime();
                nextCall = Math.max(now, nextCall) + 250;
                wait = nextCall - 250 - now;
            }
            if (wait > 0) Thread.sleep(wait);
            try {
                return SpitsWidget.route(p, key, a, b, via, toWork, extra);
            } catch (SpitsWidget.Refused x) {
                if (x.code != 429 || tries > 0) throw x;
                Thread.sleep(1500);
            }
        }
    }

    private static SpitsTalk.Way way(SharedPreferences p, String key, JSONObject a, JSONObject b, JSONObject def, boolean toWork) throws Exception {
        JSONObject r = ask(p, key, a, b, def.optJSONArray("via"), toWork, "&departAt=now&instructionsType=coded");
        String name = def.optString("name", "");
        if (name.isEmpty() || name.equals("TomTom")) name = SpitsWidget.mainRoads(r);
        JSONObject s = r.getJSONObject("summary");
        return new SpitsTalk.Way(name, s.optInt("travelTimeInSeconds"), s.optInt("noTrafficTravelTimeInSeconds"), s.optInt("historicTrafficTravelTimeInSeconds"));
    }

    /** Asks for every quarter of the next two hours, at most once per 15 minutes. */
    private Tile later(ExecutorService pool, SharedPreferences p, String key, JSONObject home, JSONObject trip, boolean toWork, int travelNow, long now, TimeZone zone) throws Exception {
        String what = trip.optString("name") + toWork;
        if (later != null && what.equals(laterKey) && now - laterAt < LATER_MS && now >= laterAt) return later;
        JSONObject work = trip.getJSONObject("pos");
        JSONArray defs = trip.optJSONArray("routes");
        JSONArray via = defs == null || defs.length() == 0 ? null : defs.getJSONObject(0).optJSONArray("via");
        long[] at = new long[8];
        List<Future<Integer>> asked = new ArrayList<>();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT);
        for (int i = 0; i < at.length; i++) {
            at[i] = (now / 900000 + 1 + i) * 900000;
            String extra = "&routeRepresentation=summaryOnly&departAt=" + java.net.URLEncoder.encode(iso.format(new Date(at[i])), "UTF-8");
            asked.add(pool.submit(() -> ask(p, key, toWork ? home : work, toWork ? work : home, via, toWork, extra).getJSONObject("summary").optInt("travelTimeInSeconds")));
        }
        int[] travel = new int[at.length];
        boolean any = false;
        for (int i = 0; i < at.length; i++) try { travel[i] = asked.get(i).get(); any |= travel[i] > 0; } catch (java.util.concurrent.ExecutionException e) { /* a gap */ }
        Tile t = SpitsTalk.later(trip.optString("name", "work"), toWork, travelNow, at, travel, zone);
        if (any) { later = t; laterAt = now; laterKey = what; }
        return t;
    }
}
