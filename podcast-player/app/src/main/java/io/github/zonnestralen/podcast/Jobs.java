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
    private static final int REFRESH = 1, DOWNLOAD = 2;
    /** Percentage per episode that is downloading now. */
    static final Map<Long, Integer> progress = new ConcurrentHashMap<>();

    private volatile boolean stopDownload;

    static void schedule(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s.getPendingJob(REFRESH) == null)
            s.schedule(new JobInfo.Builder(REFRESH, new ComponentName(c, Jobs.class))
                    .setPeriodic(3 * 3600000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }

    static void download(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s.getPendingJob(DOWNLOAD) == null)
            s.schedule(new JobInfo.Builder(DOWNLOAD, new ComponentName(c, Jobs.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true)
                    .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR).build());
    }

    @Override public boolean onStartJob(JobParameters p) {
        stopDownload = false;
        new Thread(() -> {
            boolean again = false;
            try {
                if (p.getJobId() == REFRESH) Repo.refresh(this);
                else again = downloadAll();
            } catch (Exception e) {
                again = p.getJobId() == DOWNLOAD;
            }
            jobFinished(p, again);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        if (p.getJobId() == DOWNLOAD) stopDownload = true;
        return p.getJobId() == DOWNLOAD;
    }

    /** True when something is left to do later. Android allows about 10 minutes, so stop after 8. */
    private boolean downloadAll() {
        Db db = Db.get(this);
        long end = System.currentTimeMillis() + 8 * 60000L;
        boolean left = false;
        java.util.Set<Long> tried = new java.util.HashSet<>();
        while (true) {
            Db.Ep e = null;
            for (Db.Ep w : db.waiting()) if (tried.add(w.id)) { e = w; break; }
            if (e == null) return left;
            try {
                if (!fetch(db, e, end)) return true;
            } catch (Exception x) {
                left = true;
            } finally {
                progress.remove(e.id);
                Repo.changed();
            }
        }
    }

    private boolean fetch(Db db, Db.Ep e, long end) throws Exception {
        File part = db.part(e.id), tagFile = new File(part.getPath() + ".tag");
        // Continue a half file only if the server confirms that it is the same file (ads can differ per download)
        long have = part.length();
        String tag = have > 0 && tagFile.exists() ? new String(Files.readAllBytes(tagFile.toPath()), StandardCharsets.UTF_8) : null;
        if (tag == null) have = 0;
        HttpURLConnection c = Net.open(e.url, "Accept-Encoding", "identity",
                "Range", tag == null ? null : "bytes=" + have + "-", "If-Range", tag);
        int code = c.getResponseCode();
        if (code == 416) { c.disconnect(); part.delete(); tagFile.delete(); throw new java.io.IOException("restart"); }
        if (code != 200 && code != 206) { c.disconnect(); throw new java.io.IOException("Server answered " + code); }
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
                    if (stopDownload || System.currentTimeMillis() > end) return false;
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
        return true;
    }
}
