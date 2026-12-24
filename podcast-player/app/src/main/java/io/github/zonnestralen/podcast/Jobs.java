package io.github.zonnestralen.podcast;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Background work: checks feeds every few hours, and downloads chosen episodes over wifi. */
public class Jobs extends JobService {
    private static final int REFRESH = 1, DOWNLOAD = 2, SCAN = 3, SCAN_CHARGING = 4;
    /** Percentage per episode that is downloading now. */
    static final Map<Long, Integer> progress = new ConcurrentHashMap<>();

    /** Per running job: set when Android wants it to stop (they can run side by side). */
    private final Map<Integer, java.util.concurrent.atomic.AtomicBoolean> stops = new ConcurrentHashMap<>();

    /** The episode is no longer on the server. */
    private static final class Gone extends java.io.IOException { Gone() { super("Gone"); } }

    static void schedule(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s.getPendingJob(REFRESH) == null)
            s.schedule(new JobInfo.Builder(REFRESH, new ComponentName(c, Jobs.class))
                    .setPeriodic(3 * 3600000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }

    static boolean mobile(Context c) { return Repo.prefs(c).getBoolean("mobile_dl", false); }

    /** After the mobile data setting changes: wait for the right kind of network. */
    static void downloadAgain(Context c) {
        c.getSystemService(JobScheduler.class).cancel(DOWNLOAD);
        download(c);
    }

    static void download(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s.getPendingJob(DOWNLOAD) == null)
            s.schedule(new JobInfo.Builder(DOWNLOAD, new ComponentName(c, Jobs.class))
                    .setRequiredNetworkType(mobile(c) ? JobInfo.NETWORK_TYPE_ANY : JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true)
                    .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR).build());
    }

    /** Ad checks over wifi; with charging, for the slow speech check. */
    static void scan(Context c, boolean charging) {
        int id = charging ? SCAN_CHARGING : SCAN;
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s.getPendingJob(id) == null)
            s.schedule(new JobInfo.Builder(id, new ComponentName(c, Jobs.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresCharging(charging).setPersisted(true)
                    .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR).build());
    }

    /** New episodes over wifi, if switched on in Settings. */
    static void autoDownload(Context c) {
        if (!Repo.prefs(c).getBoolean("auto_dl", true)) return;
        if (Db.get(c).autoDownload() > 0) { Repo.changed(); download(c); }
    }

    @Override public boolean onStartJob(JobParameters p) {
        int id = p.getJobId();
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        stops.put(id, stop);
        new Thread(() -> {
            boolean again = false;
            try {
                if (id == REFRESH) {
                    Repo.refresh(this);
                    long end = System.currentTimeMillis() + 4 * 60000L;
                    Search.work(this, () -> stop.get() || System.currentTimeMillis() > end);
                }
                else if (id == DOWNLOAD) again = downloadAll(stop::get);
                else again = scanAll(stop::get, id == SCAN_CHARGING);
            } catch (Throwable e) {
                again = id != REFRESH;
            }
            jobFinished(p, again);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        java.util.concurrent.atomic.AtomicBoolean stop = stops.get(p.getJobId());
        if (stop != null) stop.set(true);
        return p.getJobId() != REFRESH;
    }

    /** The two kinds of scan job share one speech model, so only one works at a time. */
    private static final java.util.concurrent.locks.ReentrantLock scanning = new java.util.concurrent.locks.ReentrantLock();

    private boolean scanAll(Ads.Clock stop, boolean charger) {
        long end = System.currentTimeMillis() + 8 * 60000L;
        android.os.BatteryManager b = getSystemService(android.os.BatteryManager.class);
        boolean left;
        if (!scanning.tryLock()) return true; // the other one is busy: later
        try {
            left = Ads.work(this, () -> stop.stop() || System.currentTimeMillis() > end, b != null && b.isCharging());
        } finally {
            Ads.release();
            scanning.unlock();
        }
        if (System.currentTimeMillis() > end || stop.stop()) return true;
        if (left && charger) return true; // something failed: again in a while
        if (left) scan(this, true); // the speech check waits for the charger
        return false;
    }

    /** True when something is left to do later. Android allows about 10 minutes, so stop after 8. */
    private boolean downloadAll(Ads.Clock stop) {
        Db db = Db.get(this);
        long end = System.currentTimeMillis() + 8 * 60000L;
        boolean left = false;
        java.util.Set<Long> tried = new java.util.HashSet<>();
        while (true) {
            Db.Ep e = null;
            for (Db.Ep w : db.waiting()) if (tried.add(w.id)) { e = w; break; }
            if (e == null) return left;
            if (getFilesDir().getUsableSpace() < 300L << 20) return true; // never fill the phone completely
            try {
                if (!fetch(db, e, end, stop)) return true;
            } catch (Gone x) {
                db.dl(e.id, 0);
            } catch (Exception x) {
                left = true;
            } finally {
                progress.remove(e.id);
                Repo.changed();
            }
        }
    }

    private boolean fetch(Db db, Db.Ep e, long end, Ads.Clock stop) throws Exception {
        File part = db.part(e.id), tagFile = new File(part.getPath() + ".tag");
        // Continue a half file only if the server confirms that it is the same file (ads can differ per download)
        long have = part.length();
        String tag = have > 0 && tagFile.exists() ? new String(Files.readAllBytes(tagFile.toPath()), StandardCharsets.UTF_8) : null;
        if (tag == null) have = 0;
        HttpURLConnection c = Net.open(e.url, "Accept-Encoding", "identity",
                "Range", tag == null ? null : "bytes=" + have + "-", "If-Range", tag);
        int code = c.getResponseCode();
        if (code == 416) { c.disconnect(); part.delete(); tagFile.delete(); throw new java.io.IOException("restart"); }
        if (code == 404 || code == 410) { c.disconnect(); throw new Gone(); }
        if (code != 200 && code != 206) { c.disconnect(); throw new java.io.IOException("Server answered " + code); }
        String type = c.getContentType();
        if (type != null && type.toLowerCase(java.util.Locale.ROOT).startsWith("text/html")) { c.disconnect(); throw new java.io.IOException("A web page, not audio"); } // a wifi sign-in page
        if (code == 200) have = 0;
        String etag = c.getHeaderField("ETag");
        if (etag != null && !etag.startsWith("W/")) Files.write(tagFile.toPath(), etag.getBytes(StandardCharsets.UTF_8));
        else tagFile.delete();
        long body = c.getContentLengthLong(), total = body > 0 ? have + body : -1;
        progress.put(e.id, 0);
        Repo.changed();
        try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part, have > 0)) {
            byte[] b = new byte[65536];
            int n, k = 0;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                have += n;
                if (total > 0) progress.put(e.id, (int) (have * 100 / total));
                if (++k % 32 == 0) {
                    if (stop.stop() || System.currentTimeMillis() > end) return false;
                    Db.Ep now = db.ep(e.id);
                    if (now == null || now.dl != 1) { part.delete(); tagFile.delete(); return true; } // cancelled
                }
            }
        } finally {
            c.disconnect();
        }
        if (total > 0 && have != total) throw new java.io.IOException("Incomplete");
        tagFile.delete();
        Db.Ep now = db.ep(e.id);
        if (now == null || now.dl != 1) { part.delete(); return true; }
        if (!part.renameTo(db.file(e.id))) throw new java.io.IOException("Could not save");
        db.dl(e.id, 2);
        Ads.downloaded(this, e.id);
        if (Ads.two(this) || Ads.speech(this)) scan(this, false);
        return true;
    }
}
