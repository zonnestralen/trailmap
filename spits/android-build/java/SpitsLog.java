package io.github.zonnestralen.spits;

import android.content.SharedPreferences;
import org.json.JSONArray;

/**
 * Your own measured travel times, for "Best time to leave" in the app.
 * Every live check of the widget, the car screen and the commute alert adds one line:
 * [time in seconds, "w" to work / "h" to home, trip name, regular route seconds, fastest route seconds, fastest route name].
 * Keeps the newest 3000 (about six weeks of widget checks).
 */
final class SpitsLog {
    static final String KEY = "log";
    static final int MAX = 3000;

    private SpitsLog() { }

    static synchronized void add(SharedPreferences p, boolean toWork, String trip, int regular, int best, String bestName) {
        if (regular <= 0) return;
        try {
            JSONArray old = new JSONArray(p.getString(KEY, "[]")), out = new JSONArray();
            long now = System.currentTimeMillis() / 1000;
            int from = Math.max(0, old.length() - (MAX - 1));
            for (int i = from; i < old.length(); i++) {
                JSONArray e = old.optJSONArray(i);
                if (e == null) continue;
                // one line per trip per 4 minutes: widget, alert and car often check at the same moment
                if (now - e.optLong(0) < 240 && trip.equals(e.optString(2)) && (toWork ? "w" : "h").equals(e.optString(1))) continue;
                out.put(e);
            }
            out.put(new JSONArray().put(now).put(toWork ? "w" : "h").put(trip).put(regular).put(best > 0 ? Math.min(best, regular) : regular)
                    .put(best > 0 && best < regular ? bestName : ""));
            p.edit().putString(KEY, out.toString()).apply();
        } catch (Exception ignored) { }
    }
}
