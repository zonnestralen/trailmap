package io.github.zonnestralen.vista;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Finds landscape-shaped photos near a point on Wikimedia Commons and picks the next one to show. */
public final class Scenery {

    public static final class Photo {
        public String title;      // shown as caption
        public String fileTitle;  // "File:..." on Commons, used as id
        public String url;        // scaled image (about 1600 px wide)
        public String artist;
        public String license;
        public double distKm;
        public int width, height;
        public boolean quality;   // Quality / Featured / Valued image on Commons

        public String credit() {
            String a = artist == null || artist.isEmpty() ? "Wikimedia Commons" : artist;
            return license == null || license.isEmpty() ? a : a + ", " + license;
        }

        public String distance() {
            return distKm < 1 ? Math.round(distKm * 1000) + " m away"
                    : String.format(Locale.US, "%.1f km away", distKm);
        }
    }

    /** Things that are rarely a nice view: maps, logos, interiors, documents. */
    private static final Pattern SKIP = Pattern.compile(
            "(?i)(\\bmap\\b|kaart|plattegrond|logo|wapen|coat.of.arms|diagram|interior|interieur|"
                    + "plaque|plaquette|gedenkplaat|\\bscan\\b|document|poster|drawing|tekening|"
                    + "screenshot|\\bsign\\b|verkeersbord|naambord|grafsteen|gravestone|"
                    + "\\bbus\\b|\\btram\\b|locomotive|\\btrain\\b|\\btrein\\b|aircraft|vliegtuig)");

    private static final String QUALITY_CATS = "Category:Quality images|Category:Featured pictures on Wikimedia Commons|"
            + "Category:Valued images sorted by promotion date";

    public static String apiUrl(double lat, double lon) {
        String c = String.format(Locale.US, "%.5f%%7C%.5f", lat, lon);
        return "https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2"
                + "&generator=geosearch&ggsnamespace=6&ggsprimary=all&ggslimit=100&ggsradius=10000&ggscoord=" + c
                + "&prop=imageinfo%7Ccoordinates%7Ccategories"
                + "&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiurlwidth=1600"
                + "&iiextmetadatafilter=ObjectName%7CArtist%7CLicenseShortName"
                + "&coprimary=all&colimit=max&codistancefrompoint=" + c
                + "&cllimit=max&clcategories=" + QUALITY_CATS.replace(" ", "_").replace("|", "%7C").replace(":", "%3A");
    }

    /** Parses a Commons API answer into usable landscape photos, nearest first. */
    public static List<Photo> parse(String json) throws Exception {
        List<Photo> out = new ArrayList<>();
        JSONObject q = new JSONObject(json).optJSONObject("query");
        if (q == null) return out;
        JSONArray pages = q.optJSONArray("pages");
        if (pages == null) return out;
        for (int i = 0; i < pages.length(); i++) {
            JSONObject p = pages.getJSONObject(i);
            JSONArray ii = p.optJSONArray("imageinfo");
            if (ii == null || ii.length() == 0) continue;
            JSONObject info = ii.getJSONObject(0);
            String mime = info.optString("mime");
            if (!"image/jpeg".equals(mime)) continue;
            int w = info.optInt("width"), h = info.optInt("height");
            if (w < 1200 || h <= 0 || (double) w / h < 1.25 || (double) w / h > 3.2) continue;
            String fileTitle = p.optString("title");
            if (SKIP.matcher(fileTitle).find()) continue;
            String url = info.optString("thumburl", info.optString("url"));
            if (url.isEmpty()) continue;

            Photo ph = new Photo();
            ph.fileTitle = fileTitle;
            ph.url = url;
            ph.width = w;
            ph.height = h;
            ph.distKm = 99;
            JSONArray co = p.optJSONArray("coordinates");
            if (co != null) for (int k = 0; k < co.length(); k++) {
                double d = co.getJSONObject(k).optDouble("dist", Double.NaN) / 1000.0;
                if (!Double.isNaN(d) && d < ph.distKm) ph.distKm = d;
            }
            ph.quality = p.optJSONArray("categories") != null && p.optJSONArray("categories").length() > 0;
            JSONObject meta = info.optJSONObject("extmetadata");
            String name = meta == null ? "" : stripHtml(metaValue(meta, "ObjectName"));
            if (SKIP.matcher(name).find()) continue;
            ph.title = name.isEmpty() ? niceTitle(fileTitle) : name;
            ph.artist = meta == null ? "" : stripHtml(metaValue(meta, "Artist"));
            if (ph.artist.length() > 40) ph.artist = ph.artist.substring(0, 39) + "…";
            ph.license = meta == null ? "" : stripHtml(metaValue(meta, "LicenseShortName"));
            out.add(ph);
        }
        out.sort((a, b) -> Double.compare(score(a), score(b)));
        return out;
    }

    /** Lower is better: close by, and a bonus for photos the Commons community rated highly. */
    static double score(Photo p) {
        return p.distKm - (p.quality ? 4 : 0) - Math.min(p.width / 4000.0, 1) * 0.5;
    }

    /** The best photo that was not shown recently; when all were shown, the best one again. */
    public static Photo pick(List<Photo> list, Collection<String> recent) {
        if (list == null || list.isEmpty()) return null;
        for (Photo p : list) if (!recent.contains(p.fileTitle)) return p;
        return list.get(0);
    }

    private static String metaValue(JSONObject meta, String key) {
        JSONObject o = meta.optJSONObject(key);
        return o == null ? "" : o.optString("value");
    }

    static String stripHtml(String s) {
        return s.replaceAll("<[^>]*>", "").replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&nbsp;", " ").replaceAll("\\s+", " ").trim();
    }

    static String niceTitle(String fileTitle) {
        String t = fileTitle.replaceFirst("^File:", "").replaceFirst("\\.[A-Za-z]{3,4}$", "").replace('_', ' ');
        t = t.replaceAll("\\s*[-(]?\\s*(DSC|IMG|P)[_ ]?\\d+\\)?", "").replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? "Nearby" : t;
    }

    private Scenery() {}
}
