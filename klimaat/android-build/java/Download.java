package io.github.zonnestralen.klimaat;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Fetches the history the sensors keep themselves, one sensor after the other, and stores what the phone missed.
 * Readings that are already stored stay as they are, and old readings never raise an alert.
 */
class Download extends Thread {
    interface Host {
        /** Stop or resume the live scan: scanning and connecting at the same time slows both down. */
        void scanning(boolean on);
        void changed();
    }

    /** Opens a connection; replaced in tests. */
    interface Opener { SensorLog.Link open(Context c, BluetoothDevice d, String ble) throws IOException; void close(SensorLog.Link l); }

    static Opener opener = new Opener() {
        @Override public SensorLog.Link open(Context c, BluetoothDevice d, String ble) throws IOException {
            GattLink l = new GattLink();
            try { l.open(c, d, ble.startsWith("TP357S")); } catch (IOException e) { l.close(); throw e; }
            return l;
        }
        @Override public void close(SensorLog.Link l) { ((GattLink) l).close(); }
    };

    private static final long FRESH = 60000;
    private final Context c;
    private final Host host;
    private JSONArray jobs; // [{id, name, ble, days, step, part, added, oldest, why, short}]
    private final boolean auto;
    /** Finding out which sensor is where: looks around first, then reads every sensor it heard. */
    private final boolean calib;
    private volatile boolean cancelled;
    private volatile boolean finished;

    Download(Context c, Host host, JSONArray jobs, boolean auto) {
        super("klimaat-download");
        this.c = c.getApplicationContext();
        this.host = host;
        this.jobs = jobs;
        this.auto = auto;
        this.calib = jobs == null;
        if (calib) this.jobs = new JSONArray();
    }

    static JSONObject job(JSONObject room, int days) throws JSONException {
        return new JSONObject().put("id", room.getString("id")).put("name", room.optString("name")).put("ble", room.optString("ble")).put("days", days).put("step", "wait");
    }

    /** The rooms in range that missed readings, for the automatic download when the app opens. Tried once an hour at most. */
    static JSONArray gaps(Context c, long now) throws JSONException {
        JSONArray rooms = Engine.sensors(c), out = new JSONArray();
        JSONObject dl = Engine.obj(c, "download");
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.getJSONObject(i), d = dl.optJSONObject(r.getString("id"));
            if (Scan.device(r.getString("id"), now - FRESH) == null) continue;
            if (d != null && now - d.optLong("tried") < 3600000L) continue;
            long ok = d == null ? 0 : d.optLong("t"), day = 86400000L;
            // A sensor that was never read: only its last day. Asking for more is up to the user.
            long from = ok == 0 ? now - day : Math.max(ok, now - 20 * day);
            long hole = SensorLog.hole(History.get(c).times(r.getString("id"), from), from, now);
            if (hole > 0) out.put(job(r, now - hole <= day ? 1 : (int) ((now - hole) / day) + 1));
        }
        return out;
    }

    synchronized JSONObject progress() throws JSONException {
        return new JSONObject().put("auto", auto).put("busy", !finished).put("calib", calib).put("rooms", new JSONArray(jobs.toString()));
    }

    private void set(JSONObject j, Object... kv) {
        synchronized (this) {
            try { for (int i = 0; i < kv.length; i += 2) j.put((String) kv[i], kv[i + 1]); } catch (JSONException e) { throw new IllegalStateException(e); }
        }
        host.changed();
    }

    void cancel() { cancelled = true; interrupt(); }

    @Override public void run() {
        try {
            if (calib) look(); else await();
            host.scanning(false);
            for (int i = 0; i < jobs.length() && !cancelled; i++) one(jobs.optJSONObject(i));
            if (calib && !cancelled) Calibration.finish(c, jobs, System.currentTimeMillis());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        } finally {
            for (int i = 0; i < jobs.length(); i++) {
                String s = jobs.optJSONObject(i).optString("step");
                if (!s.equals("done") && !s.equals("fail")) set(jobs.optJSONObject(i), "step", "fail", "why", "stopped");
            }
            finished = true;
            host.scanning(true);
            host.changed();
        }
    }

    /** Gives sensors that weren't heard just now up to 25 seconds to show up. */
    private void await() {
        long end = System.currentTimeMillis() + 25000;
        while (!cancelled && System.currentTimeMillis() < end) {
            boolean all = true;
            for (int i = 0; i < jobs.length(); i++) if (Scan.device(jobs.optJSONObject(i).optString("id"), System.currentTimeMillis() - FRESH) == null) all = false;
            if (all) return;
            nap(500);
        }
    }

    /** Listens for 20 seconds, so sensors further away get their chance too. */
    private void look() throws JSONException {
        long end = System.currentTimeMillis() + look;
        while (!cancelled && System.currentTimeMillis() < end) nap(500);
        JSONArray l = Calibration.jobs(c, System.currentTimeMillis());
        synchronized (this) { jobs = l; }
        host.changed();
    }

    static long look = 20000;

    private void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { cancelled = true; } }

    private void one(JSONObject j) {
        String id = j.optString("id"), ble = j.optString("ble"), why = "";
        BluetoothDevice d = Scan.device(id, System.currentTimeMillis() - 10 * FRESH); // earlier rooms took their time
        if (d == null) { set(j, "step", "fail", "why", "out of range"); return; }
        remember(id, false, 0);
        for (int go = 0; go < (auto ? 1 : calib ? 2 : 3) && !cancelled; go++) {
            if (go > 0) nap(1500);
            set(j, "step", "connect", "part", 0);
            SensorLog.Link l = null;
            try {
                l = opener.open(c, d, ble);
                set(j, "step", "read");
                final int[] shown = { 0 };
                SensorLog.Result r = SensorLog.read(l, ble, j.optInt("days"), p -> {
                    int pct = (int) (p * 100);
                    if (pct != shown[0]) { shown[0] = pct; set(j, "part", p); }
                });
                if (calib) synchronized (this) { Calibration.near(j, r); }
                int n = History.get(c).fill(id, r.minutes, 270000L) + History.get(c).fill(id, r.hours, 30 * 60000L);
                remember(id, true, r.oldest());
                set(j, "step", "done", "part", 1, "added", n, "oldest", r.oldest(), "short", r.shortMemory);
                return;
            } catch (IOException | RuntimeException | JSONException e) {
                why = e.getMessage() == null ? e.toString() : e.getMessage();
            } finally { if (l != null) opener.close(l); }
        }
        set(j, "step", "fail", "why", cancelled ? "stopped" : why);
    }

    private void remember(String id, boolean ok, long oldest) {
        synchronized (Engine.class) {
            try {
                JSONObject all = Engine.obj(c, "download"), d = all.optJSONObject(id);
                if (d == null) d = new JSONObject();
                d.put("tried", System.currentTimeMillis());
                if (ok) { d.put("t", System.currentTimeMillis()); if (oldest > 0) d.put("oldest", d.has("oldest") ? Math.min(oldest, d.getLong("oldest")) : oldest); }
                all.put(id, d);
                Engine.prefs(c).edit().putString("download", all.toString()).apply();
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }
}
