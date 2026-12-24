package io.github.zonnestralen.klimaat;

import android.content.Context;
import io.github.zonnestralen.tile.TileProvider;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The condensation index of the rooms with glazing, for the Vandaag app. Uses the readings the app already has. */
public class KlimaatTile extends TileProvider {
    @Override protected JSONObject tile(Context c, boolean quiet) throws Exception {
        if (Engine.sensors(c).length() == 0) return todo("Condensation", "Add your sensors in Klimaat");
        Weather.refresh(c, null); // only asks when what it has is old
        for (int i = 0; i < 40 && Weather.busy(); i++) Thread.sleep(200);
        long now = System.currentTimeMillis();
        return tile(Engine.sensors(c), Engine.obj(c, "last"), Engine.risk(c, now), Engine.cfg(c), now);
    }

    static JSONObject tile(JSONArray sensors, JSONObject last, JSONObject risk, JSONObject cfg, long now) throws Exception {
        List<JSONObject> rooms = new ArrayList<>();
        long newest = 0;
        for (int i = 0; i < sensors.length(); i++) {
            JSONObject s = sensors.getJSONObject(i), l = last.optJSONObject(s.getString("id")), r = risk.optJSONObject(s.getString("id"));
            if (l == null || r == null) continue;
            newest = Math.max(newest, l.optLong("t"));
            JSONObject n = r.optJSONObject("night");
            int day = r.optInt("now", -1), night = n == null ? -1 : n.optInt("index", -1);
            if (day < 0 && night < 0) continue;
            rooms.add(new JSONObject().put("name", s.optString("name")).put("now", day).put("night", night).put("top", Math.max(day, night)).put("hum", l.optInt("hum")));
        }
        if (rooms.isEmpty()) return todo("Condensation", newest == 0 ? "No readings of your rooms yet" : "The temperature outside isn't known yet");
        rooms.sort((a, b) -> b.optInt("top") - a.optInt("top"));
        JSONObject w = rooms.get(0);
        int top = w.getInt("top");
        double almost = cfg.optDouble("condAlmost", 85);
        String when = w.getInt("now") >= w.getInt("night") ? "now" : "tonight";
        JSONArray rows = new JSONArray();
        for (JSONObject r : rooms)
            rows.put(new JSONObject().put("name", r.getString("name")).put("value", r.getInt("top")).put("level", level(r.getInt("top"), cfg)).put("part", Math.min(1, r.getInt("top") / 120.0)));
        boolean old = now - newest > 3 * 3600000L;
        return new JSONObject().put("label", "Condensation")
                .put("title", top >= 100 ? "Condensation " + when + ": " + w.getString("name") : top >= almost ? "Almost condensation " + when + ": " + w.getString("name") : "Windows stay dry")
                .put("text", top >= almost ? "Get the humidity there from " + w.getInt("hum") + "% to below " + Risk.below(w.getInt("hum"), top, almost) + "%" : "")
                .put("extra", old ? "The sensors were out of range since the last reading" : "").put("level", level(top, cfg)).put("rows", rows).put("at", newest);
    }

    private static String level(int index, JSONObject cfg) {
        return index >= 100 ? "bad" : index >= cfg.optDouble("condAlmost", 85) ? "warn" : "good";
    }
}
