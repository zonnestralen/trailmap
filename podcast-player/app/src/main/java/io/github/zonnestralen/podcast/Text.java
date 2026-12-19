package io.github.zonnestralen.podcast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Short labels. */
final class Text {
    static String when(long t) {
        if (t <= 0) return "";
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(t);
        if (same(now, c)) return "Today";
        now.add(Calendar.DATE, -1);
        if (same(now, c)) return "Yesterday";
        now.add(Calendar.DATE, 1);
        boolean year = now.get(Calendar.YEAR) == c.get(Calendar.YEAR);
        return new SimpleDateFormat(year ? "d MMM" : "d MMM yyyy", Locale.ENGLISH).format(new Date(t));
    }

    private static boolean same(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    static String length(Db.Ep e) {
        if (e.played) return " · Played";
        if (e.dur <= 0) return "";
        return " · " + mins(e.pos > 0 ? e.left() : e.dur) + (e.pos > 0 ? " left" : "");
    }

    private static String mins(long ms) {
        long m = Math.max(1, Math.round(ms / 60000.0));
        return m < 60 ? m + " min" : m / 60 + " h" + (m % 60 > 0 ? " " + m % 60 + " min" : "");
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }
}
