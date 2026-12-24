package io.github.zonnestralen.vandaag;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Downloads a build from GitHub and hands it to Android's own installer. Android asks for a yes the first time;
 * once Vandaag has installed an app, Android 12 and later let it update that app without asking.
 */
final class Installer {
    interface Screen {
        /** state: download (with percent), install, ask, done, failed */
        void show(String id, String state, int percent, String message);
        /** Shows Android's question; waits with it until the app is on screen. */
        void ask(Intent question);
    }

    private static final LinkedBlockingQueue<Intent> ANSWERS = new LinkedBlockingQueue<>();

    /** Hears from Android how an installation goes. */
    public static class Answer extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) { ANSWERS.add(i); }
    }

    private Installer() { }

    static void run(Context c, Apps.App a, int build, Screen s) {
        File f = new File(c.getCacheDir(), "update.apk");
        try {
            s.show(a.id, "download", 0, "");
            download(a, build, f, s);
            check(c, a, f);
            s.show(a.id, "install", 100, "");
            install(c, a, f, s);
            s.show(a.id, "done", 100, "");
        } catch (java.io.IOException e) {
            s.show(a.id, "failed", 0, "The download stopped. Check the connection and try again.");
        } catch (Exception e) {
            s.show(a.id, "failed", 0, String.valueOf(e.getMessage()));
        } finally { f.delete(); }
    }

    private static void download(Apps.App a, int build, File f, Screen s) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(a.url(build)).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        try {
            int code = h.getResponseCode();
            if (code == 404) throw new Exception("Build " + build + " is still being published. Try again in a few minutes.");
            if (code != 200) throw new Exception("GitHub answered " + code + ".");
            long size = h.getContentLengthLong(), got = 0;
            int shown = 0;
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    got += n;
                    int p = size > 0 ? (int) (got * 100 / size) : 0;
                    if (p > shown) { shown = p; s.show(a.id, "download", p, ""); }
                }
            }
            if (size > 0 && got != size) throw new java.io.IOException("incomplete");
        } finally { h.disconnect(); }
    }

    /** Only the right app, signed with the same key as Vandaag. */
    private static void check(Context c, Apps.App a, File f) throws Exception {
        PackageManager pm = c.getPackageManager();
        int flags = PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo i = pm.getPackageArchiveInfo(f.getPath(), flags), me = pm.getPackageInfo(c.getPackageName(), flags);
        if (i == null || !a.pkg.equals(i.packageName)) throw new Exception("The download is not " + a.name + ", so it was not installed.");
        Signature[] x = i.signingInfo == null ? null : i.signingInfo.getApkContentsSigners(), y = me.signingInfo.getApkContentsSigners();
        if (x == null || x.length != 1 || !x[0].equals(y[0])) throw new Exception("The download is not signed with your key, so it was not installed.");
    }

    private static void install(Context c, Apps.App a, File f, Screen s) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(a.pkg);
        p.setSize(f.length());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        boolean sent = false;
        try (PackageInstaller.Session session = pi.openSession(id)) {
            try (OutputStream out = session.openWrite("app", 0, f.length()); InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                session.fsync(out);
            }
            ANSWERS.clear();
            Intent back = new Intent(c, Answer.class).setAction("install" + id);
            // mutable, because Android adds the result to it
            session.commit(PendingIntent.getBroadcast(c, id, back, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
            sent = true;
        } finally { if (!sent) pi.abandonSession(id); }
        for (long until = System.currentTimeMillis() + 5 * 60000L; ; ) {
            Intent r = ANSWERS.poll(Math.max(0, until - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            if (r == null) { try { pi.abandonSession(id); } catch (Exception gone) { } throw new Exception("Android didn't finish the installation. Try again."); }
            if (r.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, id) != id) continue; // of an earlier one
            int status = r.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_SUCCESS) return;
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent q = r.getParcelableExtra(Intent.EXTRA_INTENT);
                if (q == null) throw new Exception("Android asked nothing. Try again.");
                s.show(a.id, "ask", 100, "");
                s.ask(q.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                continue;
            }
            throw new Exception(status == PackageInstaller.STATUS_FAILURE_ABORTED ? "Not installed: you cancelled it."
                    : status == PackageInstaller.STATUS_FAILURE_CONFLICT || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ? "Android refused this build next to the installed one."
                    : status == PackageInstaller.STATUS_FAILURE_STORAGE ? "There is not enough space on the phone."
                    : status == PackageInstaller.STATUS_FAILURE_BLOCKED ? "The phone blocked the installation." : "Android could not install it.");
        }
    }
}
