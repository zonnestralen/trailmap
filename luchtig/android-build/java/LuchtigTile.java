package io.github.zonnestralen.luchtig;

import android.content.Context;
import io.github.zonnestralen.car.Tile;
import io.github.zonnestralen.tile.TileProvider;
import org.json.JSONArray;
import org.json.JSONObject;

/** Rain in the next six hours at the home place in Settings, for the Vandaag app; the same words as in the car. */
public class LuchtigTile extends TileProvider {
    @Override protected long maxAge(boolean quiet) { return (quiet ? 25 : 5) * 60000L; }

    @Override protected JSONObject tile(Context c, boolean quiet) throws Exception {
        JSONObject cfg = Engine.cfg(c), home = Engine.place(cfg, "home");
        long now = System.currentTimeMillis() / 1000;
        return tile(home.optString("name", "home"), Engine.forecast(home).getJSONObject(0), Engine.radar(home, now), now);
    }

    static JSONObject tile(String place, JSONObject om, java.util.List<double[]> radar, long now) throws Exception {
        long quarter = now - now % 900;
        double[] r = LuchtigTalk.rain(om, radar, quarter);
        Tile rain = LuchtigTalk.rainTile(place, r, quarter), wind = LuchtigTalk.wind(place, om, now);
        JSONArray v = new JSONArray();
        for (double x : r) v.put(Double.isNaN(x) ? JSONObject.NULL : Math.round(x * 10) / 10.0);
        JSONObject h = om.getJSONObject("hourly");
        JSONArray t = h.getJSONArray("time"), temp = h.optJSONArray("temperature_2m");
        String degrees = "";
        if (temp != null) for (int i = 0; i < t.length(); i++)
            if (Math.abs(t.getLong(i) - now) <= 1800 && !temp.isNull(i)) degrees = (Math.round(temp.getDouble(i)) + "°").replace('-', '\u2212');
        boolean dry = rain.color == Tile.GREEN;
        return new JSONObject().put("label", "Rain in " + place).put("title", rain.title)
                .put("text", dry ? "" : rain.sub.substring(rain.sub.lastIndexOf(" · ") + 3)).put("value", degrees)
                .put("extra", wind.title).put("level", dry ? "good" : rain.color == Tile.RED ? "bad" : "warn")
                .put("bars", new JSONObject().put("from", quarter).put("step", 900).put("unit", "mm/h").put("v", v));
    }
}
