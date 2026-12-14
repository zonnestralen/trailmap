package io.github.zonnestralen.vista;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

/** Draws the aerial photo edge to edge (cropped to fill) with a location dot and a small caption, on the car screen and the phone. */
final class Painter {
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint();
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * @param area  part of the canvas that is not covered by the car's own buttons (may be null)
     */
    void draw(Canvas c, Vista.Shown shown, String status, Rect area) {
        int w = c.getWidth(), h = c.getHeight();
        if (area == null || area.isEmpty()) area = new Rect(0, 0, w, h);
        c.drawColor(Color.rgb(16, 24, 32));
        float unit = Math.max(12f, Math.min(w, h) / 30f);

        if (shown != null && shown.bitmap != null) {
            Bitmap b = shown.bitmap;
            float scale = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
            float dw = b.getWidth() * scale, dh = b.getHeight() * scale;
            RectF dst = new RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
            c.drawBitmap(b, null, dst, img);

            // You are here: the photo is centred on your location.
            dot.setStyle(Paint.Style.FILL);
            dot.setColor(Color.argb(90, 30, 136, 229));
            c.drawCircle(w / 2f, h / 2f, unit * 1.6f, dot);
            dot.setColor(Color.WHITE);
            c.drawCircle(w / 2f, h / 2f, unit * 0.62f, dot);
            dot.setColor(Color.rgb(30, 136, 229));
            c.drawCircle(w / 2f, h / 2f, unit * 0.45f, dot);

            float boxH = unit * 4.2f;
            shade.setShader(new LinearGradient(0, h - boxH * 1.6f, 0, h, Color.TRANSPARENT,
                    Color.argb(170, 0, 0, 0), Shader.TileMode.CLAMP));
            c.drawRect(0, h - boxH * 1.6f, w, h, shade);

            float x = area.left + unit;
            float maxW = area.width() - 2 * unit;
            title.setColor(Color.WHITE);
            title.setTextSize(unit * 1.25f);
            title.setShadowLayer(unit / 4, 0, 1, Color.BLACK);
            small.setColor(Color.argb(220, 255, 255, 255));
            small.setTextSize(unit * 0.8f);
            small.setShadowLayer(unit / 4, 0, 1, Color.BLACK);
            float base = Math.min(h, area.bottom) - unit * 0.9f;
            String line2 = shown.photo.distance() + "  ·  Photo: " + shown.photo.credit();
            c.drawText(fit(line2, small, maxW), x, base, small);
            c.drawText(fit(shown.photo.title, title, maxW), x, base - unit * 1.3f, title);
            if (status != null && !status.isEmpty()) {
                c.drawText(fit(status, small, maxW), x, area.top + unit * 1.6f, small);
            }
        } else {
            title.setColor(Color.WHITE);
            title.setTextSize(unit * 1.4f);
            title.setShadowLayer(0, 0, 0, 0);
            String s = status == null || status.isEmpty() ? "Loading…" : status;
            float tw = title.measureText(s);
            c.drawText(fit(s, title, area.width() - 2 * unit),
                    Math.max(area.left + unit, area.centerX() - tw / 2), area.centerY(), title);
        }
    }

    private static String fit(String s, Paint p, float maxW) {
        if (s == null) return "";
        if (p.measureText(s) <= maxW) return s;
        int n = s.length();
        while (n > 1 && p.measureText(s, 0, n) + p.measureText("…") > maxW) n--;
        return s.substring(0, n) + "…";
    }
}
