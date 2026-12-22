package io.github.zonnestralen.klimaat;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

/** Readings stored on the phone: one row per sensor per five minutes at most, kept for 13 months. */
class History extends SQLiteOpenHelper {
    private static History one;
    static final long STEP = 5 * 60000L, KEEP = 400L * 86400000L;

    static synchronized History get(Context c) {
        if (one == null) one = new History(c.getApplicationContext());
        return one;
    }

    private History(Context c) { super(c, "history.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE r (s TEXT NOT NULL, t INTEGER NOT NULL, temp REAL NOT NULL, hum INTEGER NOT NULL, PRIMARY KEY (s, t)) WITHOUT ROWID");
    }

    @Override public void onUpgrade(SQLiteDatabase d, int a, int b) { }

    void add(String s, long t, double temp, int hum) {
        ContentValues v = new ContentValues();
        v.put("s", s); v.put("t", t); v.put("temp", temp); v.put("hum", hum);
        getWritableDatabase().insertWithOnConflict("r", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** When this sensor has readings, oldest first. */
    long[] times(String s, long from) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT t FROM r WHERE s = ? AND t >= ? ORDER BY t", new String[] { s, String.valueOf(from) })) {
            long[] a = new long[c.getCount()];
            for (int i = 0; c.moveToNext(); i++) a[i] = c.getLong(0);
            return a;
        }
    }

    /** Adds samples (oldest first) where nothing is stored within near. Returns how many. */
    int fill(String s, List<SensorLog.Sample> l, long near) {
        if (l.isEmpty()) return 0;
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            List<SensorLog.Sample> n = SensorLog.missing(times(s, l.get(0).t - near), l, near);
            for (SensorLog.Sample x : n) add(s, x.t, x.temp, x.hum);
            d.setTransactionSuccessful();
            return n.size();
        } finally { d.endTransaction(); }
    }

    void prune(long now) { getWritableDatabase().delete("r", "t < ?", new String[] { String.valueOf(now - KEEP) }); }

    void forget(String s) { getWritableDatabase().delete("r", "s = ?", new String[] { s }); }

    /** [[t, temp avg, min, max, hum avg, min, max], ...], one per time bucket that has readings. */
    JSONArray read(String s, long from, long bucket) throws JSONException {
        JSONArray a = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT avg(t), avg(temp), min(temp), max(temp), avg(hum), min(hum), max(hum) FROM r WHERE s = ? AND t >= ? GROUP BY t / " + bucket + " ORDER BY 1",
                new String[] { s, String.valueOf(from) })) {
            while (c.moveToNext()) {
                JSONArray p = new JSONArray();
                p.put(c.getLong(0));
                for (int i = 1; i < 7; i++) p.put(Math.round(c.getDouble(i) * 10) / 10.0);
                a.put(p);
            }
        }
        return a;
    }
}
