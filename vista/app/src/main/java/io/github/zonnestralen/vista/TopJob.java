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
 * Background jobs: the morning refresh (from 4:00, wifi or mobile data, in short steps, retried every
 * 50 minutes until 6:30), the Sunday digest (7:00) and downloading Listen later audio (on wifi).
 */
public class TopJob extends JobService {
    private static final int DAILY = 501, DIGEST = 502;
    static final int START_HOUR = 4;          // ready before Chris leaves (5:30 to 6:00)
    private static final int RETRY_MIN = 50;  // a step that failed is tried again after this
    private static final int GIVE_UP_HOUR = 6, GIVE_UP_MIN = 30; // after this, wait for tomorrow
    private static final long SLICE_MS = 8 * 60_000L; // Android stops a job after about 10 minutes
    private static volatile boolean stopAsked;
    static final String EXTRA_SECTION = "section";

    /** Schedules the daily refresh and the Sunday digest, unless already pending. */
    public static void schedule(Context c, boolean force) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        // Plan version 2: 4:00 on any network (was 5:00, wifi only). Replace an older pending plan once.
        if (state(c).getInt("plan", 0) < 2) { force = true; state(c).edit().putInt("plan", 2).apply(); }
        if (force || js.getPendingJob(DAILY) == null) scheduleDaily(c);
        if (force || js.getPendingJob(DIGEST) == null) scheduleDigest(c);
    }

    private static void scheduleDaily(Context c) { scheduleDailyIn(c, untilNext(-1, START_HOUR)); }

    /** The refresh needs a connection, wifi or mobile data (it reads headlines and article pages, no audio). */
    private static void scheduleDailyIn(Context c, long delayMs) {
        schedule(c.getSystemService(JobScheduler.class), c, new JobInfo.Builder(DAILY, new ComponentName(c, TopJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(Math.max(0, delayMs))
                .setPersisted(true).build());
    }

    // ---------- Morning refresh, step by step ----------

    private static android.content.SharedPreferences state(Context c) { return c.getSharedPreferences("daily", MODE_PRIVATE); }
    private static String today() { return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date()); }

    /** Steps: 0 Most read, 1..n the topics, n+1 your authors. */
    private static int steps() { return Nyt.TOPICS.length + 2; }

    private static String stepName(int i) {
        if (i == 0) return "Most read";
        if (i <= Nyt.TOPICS.length) return Nyt.TOPICS[i - 1][1];
        return "Authors";
    }

    /** Runs one step; false if it should be tried again later (refused or no connection). */
    private static boolean runStep(Nyt nyt, int i) {
        if (i == 0) { nyt.searchPopular(); return nyt.lastPopularOk; }
        if (i <= Nyt.TOPICS.length) return nyt.searchTopic(Nyt.TOPICS[i - 1][0]);
        return nyt.searchAuthors();
    }

    /** When the last morning refresh finished completely (0 = never). */
    static long lastDone(Context c) { return state(c).getLong("doneAt", 0); }

    /** For the Settings panel: "Today 4:07, all done", "Today: 9 of 11 steps, trying again at 5:40"... */
    static String statusLine(Context c) {
        android.content.SharedPreferences st = state(c);
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("H:mm", java.util.Locale.US);
        long done = st.getLong("doneAt", 0);
        boolean doneToday = done > 0 && new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date(done)).equals(today());
        if (doneToday) return "Today " + hm.format(new java.util.Date(done)) + ", all up to date";
        if (today().equals(st.getString("day", ""))) {
            String s = "Today: " + st.getInt("step", 0) + " of " + steps() + " steps";
            long retry = st.getLong("retryAt", 0);
            return retry > System.currentTimeMillis() ? s + ", trying again at " + hm.format(new java.util.Date(retry)) : s;
        }
        if (done > 0) return "Last complete: " + new java.text.SimpleDateFormat("EEE H:mm", java.util.Locale.US).format(new java.util.Date(done));
        return "Not run yet";
    }

    private static boolean pastGiveUp() {
        Calendar n = Calendar.getInstance();
        int m = n.get(Calendar.HOUR_OF_DAY) * 60 + n.get(Calendar.MINUTE);
        return m >= GIVE_UP_HOUR * 60 + GIVE_UP_MIN || m < START_HOUR * 60 - 30;
    }

    /** Works through the steps not done yet today; returns when to run next (continue, retry or tomorrow). */
    private long morning(Nyt nyt) {
        android.content.SharedPreferences st = state(this);
        String day = today();
        if (!day.equals(st.getString("day", ""))) st.edit().putString("day", day).putInt("step", 0).remove("retryAt").commit();
        int step = st.getInt("step", 0);
        if (step >= steps()) return untilNext(-1, START_HOUR); // already complete today (e.g. a late extra run)
        nyt.log("Morning refresh: " + (step == 0 ? "starting" : "continuing at " + stepName(step)));
        long t0 = System.currentTimeMillis();
        boolean failed = false;
        while (step < steps()) {
            if (stopAsked || System.currentTimeMillis() - t0 > SLICE_MS) { // out of time: carry on in a new job right away
                nyt.log("Morning refresh: continuing in a moment");
                return 5_000;
            }
            boolean ok;
            try { ok = runStep(nyt, step); } catch (Exception e) { ok = false; }
            if (!ok) { failed = true; break; }
            step++;
            st.edit().putInt("step", step).commit();
        }
        if (!failed) {
            st.edit().putLong("doneAt", System.currentTimeMillis()).remove("retryAt").commit();
            nyt.log("Morning refresh: all done");
            Offline.schedule(this); // Listen later audio, on wifi
            return untilNext(-1, START_HOUR);
        } else if (!pastGiveUp()) {
            long at = System.currentTimeMillis() + RETRY_MIN * 60_000L;
            st.edit().putLong("retryAt", at).commit();
            nyt.log("Morning refresh: " + stepName(step) + " didn't get through; trying again in " + RETRY_MIN + " min");
            return RETRY_MIN * 60_000L;
        } else {
            nyt.log("Morning refresh: stopped at " + stepName(step) + "; next try tomorrow at " + START_HOUR + ":00");
            st.edit().remove("retryAt").commit();
            return untilNext(-1, START_HOUR);
        }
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
            long nextDaily = -1;
            try {
                if (id == DAILY) {
                    stopAsked = false;
                    nextDaily = morning(nyt);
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
            if (id == DAILY) scheduleDailyIn(this, nextDaily >= 0 ? nextDaily : untilNext(-1, START_HOUR));
            if (id == DIGEST) scheduleDigest(this);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        // Android stops jobs after about 10 minutes. The morning refresh saves each finished step and
        // plans a continuation itself, so no retry here; the flag makes it stop after the current step.
        if (p.getJobId() == DAILY) { stopAsked = true; return false; }
        return true;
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
