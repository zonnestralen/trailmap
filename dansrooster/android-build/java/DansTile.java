package io.github.zonnestralen.dansrooster;

import android.content.Context;
import io.github.zonnestralen.tile.TileProvider;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** The next starred lesson or party, for the Vandaag app. Reads the saved timetable, which the app itself keeps fresh. */
public class DansTile extends TileProvider {
    @Override protected JSONObject tile(Context c, boolean quiet) throws Exception {
        if (!Store.data(c).has("lessons")) Store.refresh(c); // the app was never opened
        return tile(Store.data(c), Store.stars(c), LocalDateTime.now(Store.ZONE));
    }

    static JSONObject tile(JSONObject data, JSONArray stars, LocalDateTime now) throws Exception {
        if (stars.length() == 0) return todo("Dancing", "Star a lesson in Dansrooster to see it here");
        Logic.Due d = Logic.next(data, stars, 0, now.minusMinutes(45)); // a lesson that has just started still counts
        if (d == null) return todo("Dancing", "No more dates for your lessons");
        String who = d.lesson.optString("who"), room = d.lesson.optString("room");
        JSONArray rows = new JSONArray();
        Logic.Due x = d;
        for (int i = 0; i < 2 && (x = Logic.next(data, stars, 0, x.starts)) != null; i++)
            rows.put(new JSONObject().put("name", x.lesson.optString("title")).put("value", day(x.starts.toLocalDate(), now.toLocalDate()) + " " + x.lesson.optString("time")));
        boolean today = d.starts.toLocalDate().equals(now.toLocalDate());
        return new JSONObject().put("label", day(d.starts.toLocalDate(), now.toLocalDate()))
                .put("value", d.lesson.optString("time")).put("title", d.lesson.optString("title"))
                .put("text", room + (room.isEmpty() || who.isEmpty() ? "" : ", with ") + who)
                .put("level", today ? "info" : "none").put("rows", rows);
    }

    /** Today, Tomorrow, Sunday, or Sun 3 Jan when it is a week or more away. */
    static String day(LocalDate d, LocalDate today) {
        long n = ChronoUnit.DAYS.between(today, d);
        if (n <= 0) return "Today";
        if (n == 1) return "Tomorrow";
        String[] w = Logic.say(d.toString()).split(" "); // Sunday 3 January
        return n < 7 ? w[0] : w[0].substring(0, 3) + " " + w[1] + " " + w[2].substring(0, 3);
    }
}
