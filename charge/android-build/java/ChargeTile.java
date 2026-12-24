package io.github.zonnestralen.charge;

import android.content.Context;
import io.github.zonnestralen.tile.TileProvider;
import org.json.JSONArray;
import org.json.JSONObject;

/** Tonight's charging advice and the coming nights, for the Vandaag app: the same plan as the app, the widget and the notification. */
public class ChargeTile extends TileProvider {
    @Override protected JSONObject tile(Context c, boolean quiet) throws Exception { return tile(Engine.compute(c, 1)); }

    static JSONObject tile(JSONObject s) throws Exception {
        JSONObject a = s.optJSONObject("advice"), b = s.optJSONObject("battery");
        if (a == null) throw new Exception(s.optString("error", "No plan yet"));
        boolean unset = b == null || b.optBoolean("unset");
        JSONArray nights = new JSONArray(), all = s.optJSONArray("nights");
        for (int i = 0; all != null && i < all.length() && i < 7; i++) {
            JSONObject n = all.getJSONObject(i);
            boolean on = n.optDouble("grid") > 0.05;
            nights.put(new JSONObject().put("name", Engine.weekday(n.getString("date")).substring(0, 2)).put("value", on ? Math.round(n.optDouble("grid")) + " kWh" : "").put("on", on));
        }
        return new JSONObject().put("label", "Charging").put("title", a.optString("title"))
                .put("value", unset ? "" : (b.optBoolean("estimated") ? "~" : "") + Math.round(b.optDouble("pct")) + "%")
                .put("text", unset ? "Enter your battery % in Charge Planner first" : a.optString("short"))
                .put("extra", s.optBoolean("stale") ? "With older prices" : "close".equals(s.optString("confidence")) ? "Close call, depends on the prices" : "")
                .put("level", a.optBoolean("charge") ? "info" : "good").put("nights", nights);
    }
}
