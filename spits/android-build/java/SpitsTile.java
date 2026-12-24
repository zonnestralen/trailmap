package io.github.zonnestralen.spits;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.zonnestralen.tile.TileProvider;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** The trip of the widget, for the Vandaag app. Uses the widget's own check, so both together don't cost extra TomTom calls. */
public class SpitsTile extends TileProvider {
    private static final long MIN = 60000L;

    @Override protected JSONObject tile(Context c, boolean quiet) throws Exception {
        SharedPreferences p = SpitsAlert.prefs(c);
        if (p.getString("config", null) == null) return todo("Traffic", "Set up your trips in SpitsTracker");
        long now = System.currentTimeMillis(), age = now - p.getLong("at", 0);
        boolean toWork = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 12;
        boolean old = age < 0 || age > (quiet ? 25 : 4) * MIN || p.getBoolean("toWork", true) != toWork;
        if (old && !(quiet && SpitsWidget.night())) {
            CountDownLatch done = new CountDownLatch(1);
            SpitsWidget.fetch(c, null, done::countDown);
            done.await(45, TimeUnit.SECONDS);
        }
        long at = p.getLong("at", 0);
        String err = p.getString("err", null);
        if (at == 0 || err != null && now - at > 45 * MIN) throw new Exception(SpitsWidget.message(err));
        return tile(p.getBoolean("toWork", true), p.getString("toName", "work"), p.getString("via", ""), p.getInt("travel", 0), p.getInt("delay", 0), p.getInt("usual", 0),
                p.getString("alt", ""), p.getInt("altGain", 0), at, TimeZone.getDefault());
    }

    /** Times in seconds, like the widget keeps them. */
    static JSONObject tile(boolean toWork, String place, String via, int travel, int delay, int usual, String alt, int gain, long at, TimeZone z) throws Exception {
        int d = SpitsTalk.min(delay), more = usual > 0 ? SpitsTalk.min(travel - usual) : 0;
        String extra = !alt.isEmpty() ? alt + " is " + SpitsTalk.min(gain) + " min faster" : more >= 2 ? more + " min more than usual" : more <= -2 ? -more + " min less than usual" : "";
        return new JSONObject().put("label", toWork ? "To " + place : "Home from " + place)
                .put("value", SpitsTalk.min(travel) + " min")
                .put("title", d < 1 ? "No delay" : "+" + d + " min delay")
                .put("text", "Leave now, arrive " + SpitsTalk.clock(at + travel * 1000L, z) + (via.isEmpty() ? "" : " via " + via))
                .put("extra", extra).put("level", d < 5 ? "good" : d < 15 ? "warn" : "bad").put("at", at);
    }
}
