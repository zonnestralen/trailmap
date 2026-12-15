package io.github.zonnestralen.vista;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Listen later audio kept on the phone, so tunnels and weak signal don't interrupt.
 * Downloaded on wifi only (a job with an unmetered-network constraint); removed when the
 * article leaves Listen later.
 */
final class Offline {
    static final int JOB_ID = 503;
    private static final Object lock = new Object();

    private Offline() {}

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "audio");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File file(Context c, String url) {
        return new File(dir(c), Integer.toHexString(url.hashCode()) + ".mp3");
    }

    /** The saved audio file, or null. */
    static String local(Context c, String url) {
        File f = file(c, url);
        return f.isFile() && f.length() > 10_000 ? f.getAbsolutePath() : null;
    }

    static void delete(Context c, String url) {
        try { file(c, url).delete(); } catch (Exception ignored) {}
    }

    /** Asks Android to run sync() as soon as the phone is on wifi. */
    static void schedule(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, TopJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .build());
        } catch (Exception ignored) {}
    }

    /** Blocking. Downloads missing Listen later audio and removes files no longer needed. */
    static void sync(Context c) {
        synchronized (lock) {
            Nyt nyt = Nyt.get(c);
            List<Nyt.Article> saved = nyt.saved();
            Set<String> keep = new HashSet<>();
            int got = 0, failed = 0;
            for (Nyt.Article a : saved) {
                File f = file(c, a.url);
                keep.add(f.getName());
                if (local(c, a.url) != null) continue;
                String audio = nyt.findAudio(a.url, false);
                if (audio == null) continue;
                if (fetch(audio, f)) got++; else failed++;
            }
            File[] all = dir(c).listFiles();
            if (all != null) for (File f : all) if (!keep.contains(f.getName())) f.delete();
            if (got > 0 || failed > 0) nyt.log("Offline: saved " + got + " article" + (got == 1 ? "" : "s") + " for Listen later"
                    + (failed > 0 ? ", " + failed + " failed (will retry on wifi)" : ""));
        }
    }

    private static boolean fetch(String audio, File f) {
        File tmp = new File(f.getPath() + ".part");
        try {
            HttpURLConnection con = (HttpURLConnection) new URL(audio).openConnection();
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            try {
                if (con.getResponseCode() != 200) return false;
                try (InputStream in = con.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        total += n;
                        if (total > 150_000_000L) return false; // not an article
                    }
                }
            } finally {
                con.disconnect();
            }
            return tmp.renameTo(f);
        } catch (Exception e) {
            return false;
        } finally {
            tmp.delete();
        }
    }
}
