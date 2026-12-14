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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared engine for the car screen, the Android Auto media view and the phone screen:
 * follows the location and every minute shows the next landscape photo taken nearby.
 */
public final class Vista {
    private static final String TAG = "Vista";
    public static final long REFRESH_MS = 60_000;
    private static final float REFETCH_METERS = 2_000;
    private static final long REFETCH_MS = 30 * 60_000;
    private static final int RECENT = 40;
    private static final String UA = "VistaCarApp/1.0 (Android; landscape photos near the car)";

    public interface Listener { void onVistaChanged(); }

    public static final class Shown {
        public final Scenery.Photo photo;
        public final Bitmap bitmap;
        public final int version;
        Shown(Scenery.Photo p, Bitmap b, int v) { photo = p; bitmap = b; version = v; }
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
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private int users = 0;
    private boolean busy = false;

    private Location location;
    private Location fetchedAt;
    private long fetchedTime;
    private List<Scenery.Photo> photos = new ArrayList<>();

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

    /** Show the next photo now and restart the one-minute timer. */
    public void next() {
        main.post(() -> {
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
            setStatus("Open Vista on your phone and allow location");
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
            setStatus("Open Vista on your phone and allow location");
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
            setStatus(hasLocationPermission() ? "Waiting for location…" : "Open Vista on your phone and allow location");
            return;
        }
        busy = true;
        final Location here = new Location(location);
        final boolean refetch = fetchedAt == null || here.distanceTo(fetchedAt) > REFETCH_METERS
                || System.currentTimeMillis() - fetchedTime > REFETCH_MS || photos.isEmpty();
        final List<String> recentCopy = new ArrayList<>(recent);
        final List<Scenery.Photo> current = photos;
        worker.execute(() -> {
            List<Scenery.Photo> list = current;
            String err = null;
            Shown result = null;
            try {
                if (refetch) {
                    String json = new String(download(Scenery.apiUrl(here.getLatitude(), here.getLongitude()), 2_000_000), "UTF-8");
                    list = Scenery.parse(json);
                }
                Scenery.Photo p = Scenery.pick(list, recentCopy);
                if (p == null) {
                    err = "No landscape photos found near here yet";
                } else {
                    byte[] img = download(p.url, 8_000_000);
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    Bitmap bmp = BitmapFactory.decodeByteArray(img, 0, img.length, o);
                    if (bmp == null) throw new Exception("could not decode image");
                    saveArt(bmp);
                    result = new Shown(p, bmp, 0);
                }
            } catch (Exception e) {
                Log.w(TAG, "refresh failed", e);
                err = "No connection, trying again in a minute";
            }
            final List<Scenery.Photo> fl = list;
            final Shown fr = result;
            final String fe = err;
            main.post(() -> {
                busy = false;
                if (fl != current) { // a new list arrived (possibly empty: nothing near here)
                    photos = fl;
                    fetchedAt = here;
                    fetchedTime = System.currentTimeMillis();
                }
                if (fr != null) {
                    recent.remove(fr.photo.fileTitle);
                    recent.addLast(fr.photo.fileTitle);
                    while (recent.size() > RECENT) recent.removeFirst();
                    shown = new Shown(fr.photo, fr.bitmap, ++version);
                    status = "";
                    notifyListeners();
                } else if (fe != null) {
                    setStatus(fe);
                }
            });
        });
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
