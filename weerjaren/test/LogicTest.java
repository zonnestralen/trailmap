package io.github.zonnestralen.weerjaren;

import java.util.Calendar;
import java.util.TimeZone;
import org.json.JSONObject;

public class LogicTest {
    static int n = 0, bad = 0;
    static void is(String what, Object got, Object want) { n++; if (!String.valueOf(got).equals(String.valueOf(want))) { bad++; System.out.println("FAIL " + what + ": got " + got + ", want " + want); } }
    static final double X = Double.NaN;

    public static void main(String[] a) {
        // the real records of 23 December in Rotterdam
        String rec = "\"records\":{\"1223\":[147,1977,-101,1962,136,2020,123,1991],\"0229\":[null,0,-50,1986,20,2000,40,1990]}";
        JSONObject c = new JSONObject("{\"close\":10,\"name\":\"Rotterdam\"," + rec + "}"), strict = new JSONObject("{\"close\":0,\"name\":\"Rotterdam\"," + rec + "}");
        String d = "2026-12-23";
        is("ordinary day", Logic.check(c, d, new double[]{90, 30, 10, 50}).near, false);
        is("ordinary day, words", Logic.check(c, d, new double[]{90, 30, 10, 50}).text, "Up to 9.0° expected, the record is 14.7° in 1977.");
        Logic.Result r = Logic.check(c, d, new double[]{138, 90, 10, 50});
        is("within a degree", r.near, true);
        is("title", r.title, "Close to a record: warm 23 December in Rotterdam");
        is("text", r.text, "Up to 13.8° expected. The record for 23 December is 14.7° in 1977.");
        is("just outside", Logic.check(c, d, new double[]{136, 90, 10, 50}).near, false);
        is("record", Logic.check(c, d, new double[]{150, 90, 10, 50}).title, "Record possible: warm 23 December in Rotterdam");
        is("cold", Logic.check(c, d, new double[]{-20, -95, 0, 50}).text, "Down to \u22129.5° expected. The record for 23 December is \u221210.1° in 1962.");
        is("rain from 90%", Logic.check(c, d, new double[]{90, 30, 123, 50}).near, true);
        is("rain under 90%", Logic.check(c, d, new double[]{90, 30, 120, 50}).near, false);
        is("wind and rain", Logic.check(c, d, new double[]{90, 30, 140, 120}).title, "Record possible: wet and windy 23 December in Rotterdam");
        is("only a new record: near is not enough", Logic.check(strict, d, new double[]{146, 30, 130, 50}).near, false);
        is("only a new record", Logic.check(strict, d, new double[]{148, 30, 130, 50}).near, true);
        is("unknown figures", Logic.check(c, d, new double[]{X, X, X, X}).near, false);
        is("date without a maximum, tiny rain record", Logic.check(c, "2028-02-29", new double[]{200, 50, 20, 30}).near, false);
        is("date without records", Logic.check(c, "2026-12-24", new double[]{500, 50, 20, 30}).near, false);
        Calendar now = Calendar.getInstance(TimeZone.getTimeZone("Europe/Amsterdam")); now.clear(); now.set(2026, Calendar.MARCH, 28, 9, 0); // the clock goes forward that night
        Calendar t = (Calendar) now.clone(); t.setTimeInMillis(Logic.next(now, 8));
        is("next morning, also over summer time", t.get(Calendar.DAY_OF_MONTH) + " " + t.get(Calendar.HOUR_OF_DAY), "29 8");
        t.setTimeInMillis(Logic.next(now, 10)); is("later today", t.get(Calendar.DAY_OF_MONTH) + " " + t.get(Calendar.HOUR_OF_DAY), "28 10");
        Calendar s = Calendar.getInstance(TimeZone.getTimeZone("Europe/Amsterdam")); s.clear();
        s.set(2026, Calendar.DECEMBER, 2, 8, 0); is("summary: not before the 3rd", Logic.summary(s, ""), null);
        s.set(2026, Calendar.DECEMBER, 3, 8, 0); is("summary of November", Logic.summary(s, "2026-10"), "2026-11"); is("only once", Logic.summary(s, "2026-11"), null);
        s.set(2027, Calendar.JANUARY, 9, 8, 0); is("a week late, over the year", Logic.summary(s, "2026-11"), "2026-12");
        s.set(2027, Calendar.JANUARY, 11, 8, 0); is("too late", Logic.summary(s, "2026-11"), null);
        System.out.println((n - bad) + " of " + n + " checks passed"); if (bad > 0) System.exit(1);
    }
}
