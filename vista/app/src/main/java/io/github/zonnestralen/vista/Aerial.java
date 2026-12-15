package io.github.zonnestralen.vista;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Aerial photo of the spot you are at. In the Netherlands it comes from PDOK (Beeldmateriaal
 * Nederland, the national aerial photos, up to 8 cm per pixel); elsewhere, or if PDOK fails,
 * from Esri World Imagery.
 */
public final class Aerial {

    public static final class Photo {
        public String title;     // place name, e.g. "Leiderdorp"
        public String subtitle;  // e.g. "Aerial view · 800 m across"
        public String credit;    // source of the photo
        public String id;        // changes when the view changes

        public String credit() { return credit; }
        public String distance() { return subtitle; }
    }

    /** Widths of the area shown, in meters; the Zoom button steps through them. */
    public static final int[] WIDTHS_M = {800, 1600, 3200, 400};
    public static final int PX_W = 1600, PX_H = 900;

    public static boolean inNetherlands(double lat, double lon) {
        return lat > 50.70 && lat < 53.60 && lon > 3.20 && lon < 7.25;
    }

    /** Web Mercator bounding box "minx,miny,maxx,maxy" around the point; the meters are true ground meters. */
    static String bbox3857(double lat, double lon, double widthM, int pxW, int pxH) {
        double r = 6378137.0;
        double x = Math.toRadians(lon) * r;
        double y = Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2)) * r;
        double k = 1 / Math.cos(Math.toRadians(lat)); // Mercator stretch at this latitude
        double hw = widthM * k / 2, hh = hw * pxH / pxW;
        return String.format(Locale.US, "%.1f,%.1f,%.1f,%.1f", x - hw, y - hh, x + hw, y + hh);
    }

    /** PDOK WMS: the newest high-resolution national aerial photo. */
    public static String pdokUrl(double lat, double lon, double widthM, String layer) {
        return "https://service.pdok.nl/hwh/luchtfotorgb/wms/v1_0?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap"
                + "&LAYERS=" + layer + "&STYLES=&CRS=EPSG:3857&FORMAT=image/jpeg"
                + "&WIDTH=" + PX_W + "&HEIGHT=" + PX_H + "&BBOX=" + bbox3857(lat, lon, widthM, PX_W, PX_H);
    }

    /** Esri World Imagery, for outside the Netherlands. */
    public static String esriUrl(double lat, double lon, double widthM) {
        return "https://services.arcgisonline.com/arcgis/rest/services/World_Imagery/MapServer/export"
                + "?bbox=" + bbox3857(lat, lon, widthM, PX_W, PX_H).replace(",", "%2C")
                + "&bboxSR=3857&imageSR=3857&size=" + PX_W + "%2C" + PX_H + "&format=jpg&f=image";
    }

    /** PDOK Locatieserver: nearest town and road, for the caption. */
    public static String placeUrl(double lat, double lon) {
        return String.format(Locale.US,
                "https://api.pdok.nl/bzk/locatieserver/search/v3_1/reverse?lat=%.6f&lon=%.6f&rows=1&type=weg&fl=weergavenaam,straatnaam,woonplaatsnaam",
                lat, lon);
    }

    /** "A4, Leiderdorp" style name from a Locatieserver answer, or null. */
    public static String parsePlace(String json) {
        try {
            JSONArray docs = new JSONObject(json).getJSONObject("response").getJSONArray("docs");
            if (docs.length() == 0) return null;
            JSONObject d = docs.getJSONObject(0);
            String street = d.optString("straatnaam"), town = d.optString("woonplaatsnaam");
            if (!street.isEmpty() && !town.isEmpty()) return street + ", " + town;
            String w = d.optString("weergavenaam");
            return w.isEmpty() ? null : w;
        } catch (Exception e) {
            return null;
        }
    }

    public static String coords(double lat, double lon) {
        return String.format(Locale.US, "%.4f° %s, %.4f° %s", Math.abs(lat), lat >= 0 ? "N" : "S",
                Math.abs(lon), lon >= 0 ? "E" : "W");
    }

    private Aerial() {}
}
