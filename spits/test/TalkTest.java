package io.github.zonnestralen.spits;

import io.github.zonnestralen.car.Tile;
import java.util.Arrays;
import java.util.TimeZone;

/** Plain Java checks of what the car tiles say. */
public class TalkTest {
    static int bad = 0, n = 0;

    static void is(String what, Object got, Object want) {
        n++;
        if (!String.valueOf(got).equals(String.valueOf(want))) { bad++; System.out.println("FAIL " + what + ":\n  got  " + got + "\n  want " + want); }
    }

    static SpitsTalk.Way w(String name, int min, int free, int usual) { return new SpitsTalk.Way(name, min * 60, free * 60, usual * 60); }

    public static void main(String[] a) {
        TimeZone z = TimeZone.getTimeZone("Europe/Amsterdam");
        long t = 1798041600000L; // 2026-12-23 17:00
        Tile x = SpitsTalk.trip("trip0", "Evides", false, Arrays.asList(w("A20-A13", 52, 35, 45), w("N219-A12", 46, 38, 44)), t, z);
        is("faster", x.sub, "N219-A12 is 6 min faster");
        is("speech", x.speech, "Home from Evides, via A20-A13: 52 minutes. 17 minutes delay, 7 minutes more than usual. If you leave now, you arrive at 17:52. N219-A12 is 6 minutes faster: 46 minutes.");
        is("picture", x.top + "|" + x.big + "|" + x.low + "|" + (x.color == Tile.RED), "from Evides|52 min|+17 min · 17:52|true");
        x = SpitsTalk.trip("trip1", "ISH", true, Arrays.asList(w("N211-A4", 21, 21, 0), w("A4 · A44", 20, 20, 0)), t, z);
        is("calm", x.speech, "To ISH, via N211-A4: 21 minutes. No delay. If you leave now, you arrive at 17:21. No other route is faster.");
        is("no free flow time known", w("", 30, 0, 0).delay(), 0);
        long[] at = {t + 900000, t + 1800000, t + 2700000};
        is("later", SpitsTalk.later("Evides", false, 3120, at, new int[]{3000, 0, 2400}, z).speech,
                "Leaving later helps. The drive from Evides takes 52 minutes now, and 40 minutes if you leave at 17:45. That is 12 minutes less.");
        is("earliest of equals", SpitsTalk.later("Evides", false, 3120, at, new int[]{2410, 2400, 2390}, z).big, "17:15");
        is("no use", SpitsTalk.later("Evides", false, 3120, at, new int[]{3100, 3200, 3300}, z).title, "Leave now");
        is("no data", SpitsTalk.later("Evides", false, 3120, at, new int[3], z).title, "Leave later: no data");
        System.out.println(n - bad + " of " + n + " talk checks passed");
        if (bad > 0) System.exit(1);
    }
}
