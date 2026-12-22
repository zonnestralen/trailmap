package io.github.zonnestralen.klimaat;

import android.content.Context;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Keeps the state of the one-time calibration (see Match) in the preference "calib":
 * {t: last run, closed, sensors: {id: room name}, check: [{id, ble, name, temp, hum, kind}]}.
 */
class Calibration {
    static JSONObject state(Context c) throws JSONException {
        JSONObject s = Engine.obj(c, "calib");
        if (!s.has("sensors")) s.put("sensors", new JSONObject());
        if (!s.has("check")) s.put("check", new JSONArray());
        return s;
    }

    /** For the screen: the state plus what is still missing. */
    static JSONObject view(Context c) throws JSONException {
        JSONObject s = state(c);
        JSONArray missing = new JSONArray(), rooms = new JSONArray();
        boolean open = false;
        for (Match.Room r : Match.ROOMS) {
            rooms.put(new JSONObject().put("name", r.name).put("temp", r.temp).put("hum", r.hum));
            if (id(s, r.name) != null) continue;
            missing.put(r.name);
            if (!r.name.equals(Match.OPTIONAL)) open = true;
        }
        return s.put("missing", missing).put("rooms", rooms).put("at", Match.AT).put("pending", open && !s.optBoolean("closed"));
    }

    private static String id(JSONObject s, String name) {
        JSONObject m = s.optJSONObject("sensors");
        for (Iterator<String> i = m.keys(); i.hasNext(); ) { String k = i.next(); if (m.optString(k).equalsIgnoreCase(name)) return k; }
        return null;
    }

    /** One job per sensor in range that has no confirmed room yet, reaching back to the screenshots. */
    static JSONArray jobs(Context c, long now) throws JSONException {
        JSONArray out = new JSONArray();
        JSONObject known = state(c).getJSONObject("sensors");
        long day = 86400000L, back = now - Match.AT;
        int days = back < day - 5 * 60000L ? 1 : (int) (back / day) + 2;
        for (JSONObject s : Engine.nearby(c, now - 60000))
            if (!known.has(s.getString("id"))) out.put(Download.job(s, days).put("temp", s.opt("temp")).put("hum", s.opt("hum")).put("bat", s.optInt("bat", -1)));
        return out;
    }

    /** Keeps the readings around the moment of the screenshots with the job. */
    static void near(JSONObject job, SensorLog.Result r) throws JSONException {
        JSONArray a = new JSONArray();
        for (SensorLog.Sample s : r.minutes) if (Math.abs(s.t - Match.AT) <= Match.AROUND) a.put(new JSONArray().put(s.temp).put(s.hum));
        int kind = Match.LOG;
        if (a.length() == 0) {
            kind = Match.HOUR;
            for (SensorLog.Sample s : r.hours) if (s.t <= Match.AT && Match.AT - s.t < 3600000L) a.put(new JSONArray().put(s.temp).put(s.hum));
        }
        if (a.length() > 0) job.put("near", a).put("kind", kind);
    }

    /** All sensors were read: work out the rooms, set the certain ones, and keep the doubtful ones to be checked. */
    static void finish(Context c, JSONArray jobs, long now) throws JSONException {
        synchronized (Engine.class) {
            JSONObject st = state(c);
            boolean[] taken = new boolean[Match.ROOMS.length];
            for (int i = 0; i < taken.length; i++) taken[i] = id(st, Match.ROOMS[i].name) != null;
            List<Match.Sensor> l = new ArrayList<>();
            Map<String, String> ble = new LinkedHashMap<>(), sure = new LinkedHashMap<>();
            for (int i = 0; i < jobs.length(); i++) {
                JSONObject j = jobs.getJSONObject(i);
                JSONArray near = j.optJSONArray("near");
                int kind = j.optInt("kind", Match.LIVE);
                if (near == null || kind != Match.LOG) { // the app may have heard it at that moment itself
                    JSONArray own = History.get(c).read(j.getString("id"), Match.AT - Match.AROUND, 60000L), x = new JSONArray();
                    for (int k = 0; k < own.length(); k++) if (own.getJSONArray(k).getLong(0) <= Match.AT + Match.AROUND) x.put(new JSONArray().put(own.getJSONArray(k).getDouble(1)).put(own.getJSONArray(k).getDouble(4)));
                    if (x.length() > 0) { near = x; kind = Match.LOG; }
                }
                if (near == null) { kind = Match.LIVE; near = new JSONArray(); if (!j.isNull("temp")) near.put(new JSONArray().put(j.getDouble("temp")).put(j.getInt("hum"))); }
                Match.Sensor s = new Match.Sensor(j.getString("id"), kind, j.optInt("bat", -1));
                for (int k = 0; k < near.length(); k++) s.samples.add(new double[] { near.getJSONArray(k).getDouble(0), near.getJSONArray(k).getDouble(1) });
                l.add(s);
                ble.put(s.id, j.optString("ble"));
            }
            Match.solve(l, taken);
            JSONArray check = new JSONArray();
            for (Match.Sensor s : l) {
                if (s.sure) { sure.put(s.id, Match.ROOMS[s.room].name); continue; }
                JSONObject o = new JSONObject().put("id", s.id).put("ble", ble.get(s.id)).put("kind", s.kind).put("name", s.room < 0 ? "" : Match.ROOMS[s.room].name);
                double[] x = s.best != null ? s.best : s.samples.isEmpty() ? null : s.samples.get(0);
                if (x != null) o.put("temp", x[0]).put("hum", x[1]);
                check.put(o);
            }
            // Doubtful sensors that weren't in range this time stay on the list
            JSONArray before = st.getJSONArray("check");
            for (int i = 0; i < before.length(); i++) if (!ble.containsKey(before.getJSONObject(i).getString("id"))) check.put(before.getJSONObject(i));
            save(c, st.put("t", now).put("check", check));
            apply(c, sure, ble);
        }
    }

    /** Gives these sensors their room, for certain matches and for the ones the user confirmed. */
    static void apply(Context c, Map<String, String> pairs, Map<String, String> ble) throws JSONException {
        synchronized (Engine.class) {
            if (pairs.isEmpty()) return;
            JSONObject st = state(c), known = st.getJSONObject("sensors");
            JSONArray before = Engine.sensors(c), after = Match.rooms(before, pairs, ble), check = new JSONArray();
            Map<String, String> old = new LinkedHashMap<>();
            for (int i = 0; i < before.length(); i++) old.put(before.getJSONObject(i).getString("id"), before.getJSONObject(i).optString("name"));
            for (int i = 0; i < after.length(); i++) {
                JSONObject r = after.getJSONObject(i);
                if (!r.optString("name").equals(old.get(r.getString("id")))) Engine.clearAlerts(c, r.getString("id")); // other room, other limits
            }
            for (Map.Entry<String, String> p : pairs.entrySet()) {
                String was = id(st, p.getValue());
                if (was != null) known.remove(was);
                known.put(p.getKey(), p.getValue());
            }
            for (int i = 0; i < st.getJSONArray("check").length(); i++) {
                JSONObject o = st.getJSONArray("check").getJSONObject(i);
                if (!known.has(o.getString("id"))) check.put(id(st, o.optString("name")) == null ? o : o.put("name", ""));
            }
            save(c, st.put("check", check));
            Engine.saveSensors(c, after);
        }
    }

    static void close(Context c) throws JSONException { save(c, state(c).put("closed", true).put("check", new JSONArray())); }

    private static void save(Context c, JSONObject s) { Engine.prefs(c).edit().putString("calib", s.toString()).apply(); }
}
