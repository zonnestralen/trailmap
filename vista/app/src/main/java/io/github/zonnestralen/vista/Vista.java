package io.github.zonnestralen.vista;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared engine for the car screen, the Android Auto media view and the phone screen:
 * follows the location and every minute shows an aerial photo of where you are.
 */
public final class Vista {
    private static final String TAG = "Vista";
    public static final long REFRESH_MS = 60_000;
    private static final float SAME_SPOT_METERS = 40;   // no new download when you have not moved
    private static final float RENAME_METERS = 300;     // look up the place name again after this
    private static final String UA = "VistaCarApp/1.0 (Android; aerial photo of where the car is)";

    public interface Listener { void onVistaChanged(); }

    public static final class Shown {
        public final Aerial.Photo photo;
        public final Bitmap bitmap;
        public final int version;
        Shown(Aerial.Photo p, Bitmap b, int v) { photo = p; bitmap = b; version = v; }
    }

    private static Vista instance;

    public static synchronized Vista get(Context c) {
        if (instance == null) instance = new Vista(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private int users = 0;
    private boolean busy = false;

    private Location location;
    private Location shownAt;
    private Location namedAt;
    private String placeName;
    private int zoom = 0; // index in Aerial.WIDTHS_M

    private volatile Shown shown;
    private volatile String status = "Waiting for location…";
    private int version = 0;

    private final LocationListener locListener = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            boolean first = location == null;
            if (better(l, location)) location = l;
            if (first) refreshNow();
        }
        @Override public void onStatusChanged(String p, int s, Bundle b) {}
        @Override public void onProviderEnabled(String p) {}
        @Override public void onProviderDisabled(String p) {}
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refreshNow();
            main.postDelayed(this, REFRESH_MS);
        }
    };

    private Vista(Context c) { ctx = c; }

    public Shown shown() { return shown; }
    public String status() { return status; }

    public void addListener(Listener l) { listeners.addIfAbsent(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    /** Called by each screen that shows photos; the first one starts location and the timer. */
    public void start() {
        main.post(() -> {
            users++;
            if (users == 1) {
                startLocation();
                main.removeCallbacks(tick);
                main.post(tick);
            }
        });
    }

    public void stop() {
        main.post(() -> {
            users = Math.max(0, users - 1);
            if (users == 0) {
                main.removeCallbacks(tick);
                try {
                    ((LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE)).removeUpdates(locListener);
                } catch (Exception ignored) {}
            }
        });
    }

    /** Zoom out one step (and back in after the widest view), reload now and restart the one-minute timer. */
    public void next() {
        main.post(() -> {
            zoom = (zoom + 1) % Aerial.WIDTHS_M.length;
            shownAt = null;
            main.removeCallbacks(tick);
            main.post(tick);
        });
    }

    public void permissionsChanged() {
        main.post(() -> { if (users > 0) { startLocation(); refreshNow(); } });
    }

    public boolean hasLocationPermission() {
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startLocation() {
        if (!hasLocationPermission()) {
            setStatus("Open NYT Player on your phone and allow location");
            return;
        }
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        try {
            lm.removeUpdates(locListener);
            for (String p : lm.getProviders(true)) {
                if (LocationManager.PASSIVE_PROVIDER.equals(p)) continue;
                Location last = lm.getLastKnownLocation(p);
                if (better(last, location)) location = last;
                lm.requestLocationUpdates(p, 20_000, 100, locListener, Looper.getMainLooper());
            }
        } catch (SecurityException e) {
            setStatus("Open NYT Player on your phone and allow location");
        }
    }

    private static boolean better(Location a, Location b) {
        if (a == null) return false;
        if (b == null) return true;
        if (a.getTime() > b.getTime() + 60_000) return true;
        if (b.getTime() > a.getTime() + 60_000) return false;
        return a.getAccuracy() <= b.getAccuracy() || a.getTime() > b.getTime();
    }

    private void refreshNow() {
        if (busy) return;
        if (location == null) {
            setStatus(hasLocationPermission() ? "Waiting for location…" : "Open NYT Player on your phone and allow location");
            return;
        }
        final Location here = new Location(location);
        if (shown != null && shownAt != null && here.distanceTo(shownAt) < SAME_SPOT_METERS) return;
        busy = true;
        final boolean rename = namedAt == null || here.distanceTo(namedAt) > RENAME_METERS;
        final String oldName = placeName;
        final int widthM = Aerial.WIDTHS_M[zoom];
        worker.execute(() -> {
            double lat = here.getLatitude(), lon = here.getLongitude();
            boolean nl = Aerial.inNetherlands(lat, lon);
            String name = oldName;
            if (rename) {
                name = null;
                if (nl) {
                    try {
                        name = Aerial.parsePlace(new String(download(Aerial.placeUrl(lat, lon), 200_000), "UTF-8"));
                    } catch (Exception e) {
                        Log.w(TAG, "place name", e);
                    }
                }
            }
            Bitmap bmp = null;
            String credit = null;
            if (nl) {
                for (String layer : new String[]{"Actueel_orthoHR", "Actueel_ortho25"}) {
                    bmp = image(Aerial.pdokUrl(lat, lon, widthM, layer));
                    if (bmp != null && mostlyEmpty(bmp)) bmp = null; // just over the border: PDOK sends white
                    if (bmp != null) { credit = "Beeldmateriaal Nederland / PDOK"; break; }
                }
            }
            if (bmp == null) {
                bmp = image(Aerial.esriUrl(lat, lon, widthM));
                if (bmp != null) credit = "Esri World Imagery";
            }
            Aerial.Photo p = null;
            if (bmp != null) {
                saveArt(bmp);
                p = new Aerial.Photo();
                p.title = name != null ? name : Aerial.coords(lat, lon);
                p.subtitle = "Aerial view · " + (widthM >= 1000 ? (widthM / 1000.0) + " km" : widthM + " m") + " across";
                p.credit = credit;
                p.id = Aerial.coords(lat, lon);
            }
            final Aerial.Photo fp = p;
            final Bitmap fb = bmp;
            final String fn = name;
            main.post(() -> {
                busy = false;
                if (rename && (fn != null || !nl)) { placeName = fn; namedAt = here; }
                if (fp != null) {
                    shownAt = here;
                    shown = new Shown(fp, fb, ++version);
                    status = "";
                    notifyListeners();
                } else {
                    setStatus("No connection, trying again in a minute");
                }
            });
        });
    }

    /** True when most of the picture is plain white or black, i.e. outside the area PDOK covers. */
    static boolean mostlyEmpty(Bitmap b) {
        int empty = 0, n = 0;
        for (int i = 1; i < 12; i++) for (int j = 1; j < 12; j++) {
            int c = b.getPixel(b.getWidth() * i / 12, b.getHeight() * j / 12);
            int r = (c >> 16) & 255, g = (c >> 8) & 255, bl = c & 255;
            if ((r > 248 && g > 248 && bl > 248) || (r < 3 && g < 3 && bl < 3)) empty++;
            n++;
        }
        return empty > n * 0.4;
    }

    private static Bitmap image(String url) {
        try {
            byte[] img = download(url, 8_000_000);
            Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length);
            if (b == null) Log.w(TAG, "not an image: " + url);
            return b;
        } catch (Exception e) {
            Log.w(TAG, "image " + url, e);
            return null;
        }
    }

    private void setStatus(String s) {
        status = s;
        notifyListeners();
    }

    private void notifyListeners() {
        for (Listener l : listeners) {
            try { l.onVistaChanged(); } catch (Exception e) { Log.w(TAG, "listener", e); }
        }
    }

    /** Keeps a smaller JPEG copy that Android Auto's media view loads through ArtProvider. */
    private void saveArt(Bitmap bmp) {
        try {
            int w = Math.min(1024, bmp.getWidth());
            int h = Math.round(bmp.getHeight() * (w / (float) bmp.getWidth()));
            Bitmap small = Bitmap.createScaledBitmap(bmp, w, h, true);
            File tmp = new File(ctx.getFilesDir(), "current.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                small.compress(Bitmap.CompressFormat.JPEG, 85, out);
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(ArtProvider.file(ctx));
        } catch (Exception e) {
            Log.w(TAG, "saveArt", e);
        }
    }

    static byte[] download(String url, int max) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(20_000);
        c.setRequestProperty("User-Agent", UA);
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > max) throw new Exception("too large");
                }
                return bo.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }
}
