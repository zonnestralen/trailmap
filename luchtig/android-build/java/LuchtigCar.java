package io.github.zonnestralen.luchtig;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.Log;
import io.github.zonnestralen.car.CarMediaService;
import io.github.zonnestralen.car.Tile;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/** Luchtig in Android Auto: rain, the drive home, wind and the radar picture. Rain and wind are for the home place in Settings. */
public class LuchtigCar extends CarMediaService {
    private static final int SIZE = 640;
    private static final double SPAN = 1.7; // degrees of latitude in the radar picture
    private static final Object[][] TOWNS = {{"Amsterdam", 52.37, 4.90}, {"Rotterdam", 51.92, 4.48}, {"Den Haag", 52.08, 4.31}, {"Utrecht", 52.09, 5.12}, {"Leiden", 52.16, 4.49}, {"Alkmaar", 52.63, 4.75}, {"Breda", 51.59, 4.78}};

    @Override protected String label() { return "Weather"; }

    /** Chris's choice: silent, a tap only shows the details. */
    @Override protected boolean speaks() { return false; }

    @Override protected long maxAge() { return 10 * 60000L; }

    @Override protected List<Tile> load() throws Exception {
        JSONObject cfg = Engine.cfg(this), home = Engine.place(cfg, "home");
        String place = home.optString("name", "home");
        long now = System.currentTimeMillis() / 1000;
        List<Tile> out = new ArrayList<>();
        Exception failed = null;
        List<double[]> near = Engine.radar(home, now);
        try {
            JSONObject om = Engine.forecast(home).getJSONObject(0);
            long quarter = now - now % 900; // whole quarters, for times like 10:30
            out.add(LuchtigTalk.rainTile(place, LuchtigTalk.rain(om, near, quarter), quarter));
            out.add(LuchtigTalk.wind(place, om, now));
        } catch (Exception e) { failed = e; }
        long dep = LuchtigTalk.departure(now, cfg);
        if (dep > 0) try { out.add(Math.min(1, out.size()), LuchtigTalk.drive(Engine.commute(cfg, now, dep), now)); } catch (Exception e) { failed = e; }
        try { out.add(radar(home, near, now)); } catch (Exception e) { if (failed == null) failed = e; }
        if (out.isEmpty()) throw failed;
        if (failed != null) Log.w("CarMedia", "part of the weather is missing", failed);
        return out;
    }

    // ---------- the radar picture

    private static byte[] bytes(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(12000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("The rain radar doesn't answer");
            try (InputStream in = h.getInputStream()) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toByteArray();
            }
        } finally { h.disconnect(); }
    }

    /** Web Mercator, in radians: how far up the map a latitude is. */
    private static double my(double lat) { return Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2)); }

    private Tile radar(JSONObject home, List<double[]> near, long now) throws Exception {
        JSONObject j = new JSONObject(Engine.get("https://image-lite.buienradar.nl/3.0/metadata/RadarMapRainWebMercatorNl?history=2&forecast=2"));
        JSONArray l = j.getJSONArray("times");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String url = null;
        long at = 0;
        for (int i = 0; i < l.length(); i++) {
            JSONObject x = l.getJSONObject(i);
            long t = f.parse(x.getString("timestamp")).getTime() / 1000;
            if (url == null || Math.abs(t - now) < Math.abs(at - now)) { url = x.getString("url"); at = t; }
        }
        if (url == null || !url.matches("https://[^/]*\\.buienradar\\.nl/.*") || Math.abs(at - now) > 1800) throw new Exception("No radar now");
        byte[] png = bytes(url);
        Bitmap rain = BitmapFactory.decodeByteArray(png, 0, png.length);
        if (rain == null) throw new Exception("No radar now");
        Tile t = new Tile("radar");
        t.picture = draw(rain, home, at);
        t.title = "Rain radar " + Logic.clock(at);
        t.sub = "Around " + home.optString("name", "home");
        double soon = 0;
        long when = 0;
        if (near != null) for (double[] r : near) if (r[0] >= now - 300 && r[1] >= 0.1) { if (when == 0) when = (long) r[0]; soon = Math.max(soon, r[1]); }
        t.speech = "This is the rain radar of " + Logic.clock(at) + ". " + (near == null ? "" : when == 0 ? "No rain in " + home.optString("name") + " in the next two hours."
                : when <= now + 300 ? "It rains in " + home.optString("name") + " now." : "Rain reaches " + home.optString("name") + " at about " + Logic.clock(when) + ".");
        return t;
    }

    /** The radar over a simple map, with the home place in the middle. */
    private Bitmap draw(Bitmap rain, JSONObject home, long at) throws Exception {
        double lat = Math.max(51.4, Math.min(53, home.optDouble("lat", 52.16))), lon = Math.max(4, Math.min(6.5, home.optDouble("lon", 4.53)));
        double top = my(lat + SPAN / 2), k = SIZE / (top - my(lat - SPAN / 2)); // pixels per radian
        double left = Math.toRadians(lon) - SIZE / 2.0 / k;
        Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF14283C); // sea
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getResources().openRawResource(R.raw.map)))) {
            for (String line; (line = r.readLine()) != null; ) { // "n" Netherlands or "o" other, then "lat,lon" points
                Path path = new Path();
                String[] pts = line.substring(2).split(" ");
                for (int i = 0; i < pts.length; i++) {
                    int comma = pts[i].indexOf(',');
                    float y = (float) ((top - my(Double.parseDouble(pts[i].substring(0, comma)))) * k), x = (float) ((Math.toRadians(Double.parseDouble(pts[i].substring(comma + 1))) - left) * k);
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                p.setStyle(Paint.Style.FILL);
                p.setColor(line.startsWith("n") ? 0xFF3B4047 : 0xFF2C3036);
                c.drawPath(path, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.5f);
                p.setColor(0xFF6A717C);
                c.drawPath(path, p);
            }
        }
        // Buienradar's picture covers 0 to 10 degrees east and 49.5 to 54.8 north
        Matrix m = new Matrix();
        m.setScale((float) (Math.toRadians(10) * k / rain.getWidth()), (float) ((my(54.8) - my(49.5)) * k / rain.getHeight()));
        m.postTranslate((float) (-left * k), (float) ((top - my(54.8)) * k));
        p.setFilterBitmap(true);
        c.drawBitmap(rain, m, p);
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(24);
        for (Object[] t : TOWNS) {
            float x = (float) ((Math.toRadians((Double) t[2]) - left) * k), y = (float) ((top - my((Double) t[1])) * k);
            if (Math.hypot(x - SIZE / 2f, y - SIZE / 2f) < 40) continue; // under the marker
            p.setColor(0xFFE8EAEE);
            c.drawCircle(x, y, 4, p);
            p.setShadowLayer(4, 0, 0, 0xFF000000);
            c.drawText((String) t[0], x + 9, y + 8, p);
            p.clearShadowLayer();
        }
        p.setColor(0xFFFFFFFF);
        c.drawCircle(SIZE / 2f, SIZE / 2f, 13, p);
        p.setColor(0xFF2370CD);
        c.drawCircle(SIZE / 2f, SIZE / 2f, 9, p);
        p.setColor(0xB0000000);
        c.drawRect(0, 0, 130, 58, p);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(40);
        c.drawText(Logic.clock(at), 14, 43, p);
        p.setTextSize(18);
        p.setShadowLayer(4, 0, 0, 0xFF000000);
        c.drawText("Buienradar", SIZE - 104, SIZE - 12, p);
        return b;
    }
}
