package io.github.zonnestralen.vista;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Background jobs: the daily refresh (from 5:00, on wifi), the Sunday digest (7:00) and
 * downloading Listen later audio (on wifi).
 */
public class TopJob extends JobService {
    private static final int DAILY = 501, DIGEST = 502;
    static final String EXTRA_SECTION = "section";

    /** Schedules the daily refresh and the Sunday digest, unless already pending. */
    public static void schedule(Context c, boolean force) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        if (force || js.getPendingJob(DAILY) == null) scheduleDaily(c);
        if (force || js.getPendingJob(DIGEST) == null) scheduleDigest(c);
    }

    private static void scheduleDaily(Context c) {
        schedule(c.getSystemService(JobScheduler.class), c, new JobInfo.Builder(DAILY, new ComponentName(c, TopJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setMinimumLatency(untilNext(-1, 5))
                .setPersisted(true).build());
    }

    private static void scheduleDigest(Context c) {
        schedule(c.getSystemService(JobScheduler.class), c, new JobInfo.Builder(DIGEST, new ComponentName(c, TopJob.class))
                .setMinimumLatency(untilNext(Calendar.SUNDAY, 7))
                .setPersisted(true).build());
    }

    private static void schedule(JobScheduler js, Context c, JobInfo job) {
        try { js.schedule(job); } catch (Exception e) { Nyt.get(c).log("Could not schedule a background job: " + e.getMessage()); }
    }

    /** Milliseconds until the next given hour, on the given weekday (-1 = any day). */
    private static long untilNext(int weekday, int hour) {
        Calendar next = Calendar.getInstance();
        next.set(Calendar.HOUR_OF_DAY, hour);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        long now = System.currentTimeMillis();
        while (next.getTimeInMillis() <= now + 60_000 || (weekday > 0 && next.get(Calendar.DAY_OF_WEEK) != weekday)) {
            next.add(Calendar.DAY_OF_YEAR, 1);
        }
        return next.getTimeInMillis() - now;
    }

    @Override public boolean onStartJob(JobParameters p) {
        final int id = p.getJobId();
        new Thread(() -> {
            Nyt nyt = Nyt.get(this);
            try {
                if (id == DAILY) {
                    nyt.log("Daily refresh (5:00, wifi)");
                    nyt.searchPopular();
                    nyt.searchAllTopics();
                    nyt.searchAuthors();
                    Offline.sync(this);
                } else if (id == DIGEST) {
                    digest(this);
                } else if (id == Offline.JOB_ID) {
                    Offline.sync(this);
                }
            } catch (Exception e) {
                nyt.log("Background job failed: " + e.getMessage());
            }
            jobFinished(p, false);
            // The next run (scheduling the same id replaces this finished one).
            if (id == DAILY) scheduleDaily(this);
            if (id == DIGEST) scheduleDigest(this);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        // Android stops jobs after about 10 minutes. The daily search can take longer; its thread
        // carries on as far as it can and then schedules the next day itself, so no retry here.
        return p.getJobId() != DAILY;
    }

    // ---------- Sunday digest ----------

    /** A notification with the most read articles not heard yet. Tapping it opens the list to choose from. */
    static void digest(Context c) {
        Nyt nyt = Nyt.get(c);
        List<Nyt.Article> fresh = new ArrayList<>();
        for (Nyt.Article a : nyt.top5()) if (!nyt.heard(a.url) && !nyt.isSaved(a.url)) fresh.add(a);
        if (fresh.isEmpty()) { nyt.log("Sunday digest: nothing new to suggest"); return; }
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel("digest") == null) {
            nm.createNotificationChannel(new NotificationChannel("digest", "Sunday digest", NotificationManager.IMPORTANCE_DEFAULT));
        }
        Notification.InboxStyle style = new Notification.InboxStyle();
        for (int i = 0; i < Math.min(5, fresh.size()); i++) style.addLine(fresh.get(i).title);
        if (fresh.size() > 5) style.setSummaryText("+" + (fresh.size() - 5) + " more");
        PendingIntent open = PendingIntent.getActivity(c, 4,
                new Intent(c, MainActivity.class).putExtra(EXTRA_SECTION, "top").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String title = fresh.size() + " most read " + (fresh.size() == 1 ? "article" : "articles") + " you haven't heard";
        try {
            nm.notify(9, new Notification.Builder(c, "digest")
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(fresh.get(0).title)
                    .setStyle(style)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build());
            nyt.log("Sunday digest: " + title);
        } catch (Exception e) {
            nyt.log("Sunday digest not shown: " + e.getMessage());
        }
    }
}
