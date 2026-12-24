package io.github.zonnestralen.luchtig;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import androidx.core.graphics.PathParser;
import org.json.JSONArray;
import org.json.JSONObject;

/** The pictures in the widget: the weather icons of the app, the rain bars and the strip with the coming hours. */
final class WidgetArt {
    private static final Path CLOUD = PathParser.createPathFromPathData("M18 44a10 10 0 0 1 1-20 14 14 0 0 1 27 3 9 9 0 0 1 0 17z"),
            MOON = PathParser.createPathFromPathData("M30 12a12 12 0 1 0 9 19 11 11 0 0 1-9-19z"), BOLT = PathParser.createPathFromPathData("M34 42l-7 10h7l-4 9 11-13h-7l4-6z");

    private WidgetArt() { }

    static Bitmap icon(int code, boolean day, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        icon(new Canvas(b), code, day, 0, 0, px);
        return b;
    }

    /** Same shapes and same choice per weather code as icon() in app.js, on a 64 by 64 grid. */
    private static void icon(Canvas c, int code, boolean day, float x, float y, float size) {
        c.save();
        c.translate(x, y);
        c.scale(size / 64, size / 64);
        boolean snow = code >= 71 && code <= 77 || code == 85 || code == 86, fog = code == 45 || code == 48, storm = code >= 95, showers = !storm && !snow && code >= 80;
        if (code <= 1) { c.translate(-3, -2); c.scale(1.42f, 1.42f); sun(c, day); }
        else if (code == 2) { sun(c, day); c.translate(4, 4); cloud(c); }
        else if (code == 3) { c.translate(0, 4); cloud(c); }
        else {
            if (showers) sun(c, day);
            cloud(c);
            Paint p = paint(0xFFF0F6FD);
            p.setStrokeCap(Paint.Cap.ROUND);
            if (fog) { p.setStrokeWidth(3); c.drawLine(14, 51, 50, 51, p); c.drawLine(20, 57, 44, 57, p); }
            else if (snow) { p.setColor(0xFFFFFFFF); for (int i = 23; i <= 43; i += 10) c.drawCircle(i, 52, 2.8f, p); }
            else if (storm) { p.setColor(0xFFF7B733); c.drawPath(BOLT, p); }
            else { p.setColor(0xFF9FD0FF); p.setStrokeWidth(3.5f); for (int i : showers ? new int[]{27, 40} : new int[]{24, 34, 44}) c.drawLine(i, 48, i - 3, 56, p); }
        }
        c.restore();
    }

    private static void sun(Canvas c, boolean day) { if (day) c.drawCircle(24, 22, 9, paint(0xFFF7B733)); else c.drawPath(MOON, paint(0xFFF3D98B)); }

    private static void cloud(Canvas c) { c.drawPath(CLOUD, paint(0xFFDCE7F2)); }

    private static Paint paint(int color) { Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(color); return p; }

    /** Per quarter of an hour: white = rain radar, lighter = forecast. u = pixels per dp, with the phone's font size. */
    static Bitmap rain(JSONObject o, int w, int h, float u) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        JSONArray a = o.optJSONArray("bars");
        int n = a == null ? 0 : a.length();
        if (n == 0) return b;
        long from = o.optLong("from"), radar = o.optLong("radarTo");
        float base = h - 17 * u, top = 4 * u, bw = w / (float) n;
        double max = 2; // so that drizzle stays small
        for (int i = 0; i < n; i++) max = Math.max(max, a.optDouble(i, 0));
        Paint p = paint(0xFFFFFFFF), text = paint(0xFFFFFFFF);
        text.setTextSize(12 * u);
        for (int i = 0; i < n; i++) {
            double v = a.optDouble(i, 0);
            long t = from + i * 900L;
            if (v >= 0.1) {
                p.setColor(t + 900 <= radar ? 0xFFFFFFFF : 0x99FFFFFF);
                float y = Math.min(base - 3 * u, (float) (base - v / max * (base - top)));
                c.drawRoundRect(new RectF(i * bw + u * .6f, y, (i + 1) * bw - u * .6f, base), 2 * u, 2 * u, p);
            }
            String s = Logic.clock(t);
            float width = text.measureText(s), x = i == 0 ? 0 : i * bw - width / 2;
            if (s.endsWith(":00") && x + width <= w && (6 * width < w * .8f || Integer.parseInt(s.substring(0, 2)) % 2 == 0)) c.drawText(s, Math.max(0, x), h - 3 * u, text);
        }
        p.setColor(0x80FFFFFF);
        c.drawRect(0, base, w, base + Math.max(1, u * .75f), p);
        return b;
    }

    /** Every two hours: the time, the icon and the temperature. */
    static Bitmap strip(JSONArray a, int w, int h, float u) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        int n = a == null ? 0 : Math.min(a.length(), Math.max(3, (int) (w / (46 * u))));
        Paint hour = paint(0xFFFFFFFF), deg = paint(0xFFFFFFFF);
        hour.setTextSize(12 * u);
        hour.setTextAlign(Paint.Align.CENTER);
        deg.setTextSize(14 * u);
        deg.setTextAlign(Paint.Align.CENTER);
        deg.setTypeface(Typeface.DEFAULT_BOLD);
        boolean low = h < 62 * u; // no room for three lines: the temperature goes beside the icon
        float size = Math.min(low ? Math.min(h - 16 * u, w / (float) Math.max(1, n) - 28 * u) : h - 34 * u, 38 * u), pair = (size + 26 * u) / 2, top = (h - size - (low ? 16 : 34) * u) / 2;
        for (int i = 0; i < n; i++) {
            JSONObject s = a.optJSONObject(i);
            float x = (i + .5f) * w / n;
            c.drawText(Logic.clock(s.optLong("t")), x, top + 12 * u, hour);
            icon(c, s.optInt("code"), s.optBoolean("day"), low ? x - pair : x - size / 2, top + 15 * u, size);
            if (low) c.drawText(Board.degrees(s.optDouble("temp")), x - pair + size + 14 * u, top + 15 * u + size / 2 + 5 * u, deg);
            else c.drawText(Board.degrees(s.optDouble("temp")), x, top + 15 * u + size + 14 * u, deg);
        }
        return b;
    }
}
