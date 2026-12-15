package io.github.zonnestralen.vista;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.util.Calendar;

/** Refreshes the Top 10 once a day, from 5:00, when the phone is on wifi (unmetered). */
public class TopJob extends JobService {
    private static final int ID = 501;

    /** Schedules the next 5:00 run unless one is already pending. */
    public static void schedule(Context c, boolean force) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        if (!force && js.getPendingJob(ID) != null) return;
        Calendar next = Calendar.getInstance();
        next.set(Calendar.HOUR_OF_DAY, 5);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        if (next.getTimeInMillis() <= System.currentTimeMillis() + 60_000) next.add(Calendar.DAY_OF_YEAR, 1);
        long wait = next.getTimeInMillis() - System.currentTimeMillis();
        JobInfo job = new JobInfo.Builder(ID, new ComponentName(c, TopJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setMinimumLatency(wait)
                .setPersisted(true)
                .build();
        try { js.schedule(job); } catch (Exception e) { Nyt.get(c).log("Daily refresh not scheduled: " + e.getMessage()); }
    }

    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            Nyt nyt = Nyt.get(this);
            nyt.log("Daily refresh (5:00, wifi)");
            try { nyt.searchPopular(); nyt.searchAllTopics(); } catch (Exception e) { nyt.log("  daily refresh failed: " + e.getMessage()); }
            schedule(this, true);
            jobFinished(p, false);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        return true; // retry later (e.g. wifi lost)
    }
}
