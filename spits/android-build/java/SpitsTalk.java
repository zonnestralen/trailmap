package io.github.zonnestralen.spits;

import io.github.zonnestralen.car.Tile;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** The words and numbers on the car tiles. No Android classes, so a plain Java test checks them. */
final class SpitsTalk {
    private SpitsTalk() { }

    /** A route's times, in seconds. */
    static final class Way {
        String name;
        int travel, free, usual;

        Way(String name, int travel, int free, int usual) {
            this.name = name;
            this.travel = travel;
            this.free = free > 0 ? free : travel;
            this.usual = usual;
        }

        /** Minutes more than on an empty road, like the app. */
        int delay() { return min(Math.max(0, travel - free)); }
    }

    static int min(int sec) { return Math.round(sec / 60f); }

    static String minutes(int n) { return n == 1 ? "1 minute" : n + " minutes"; }

    static String clock(long ms, TimeZone z) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.ROOT);
        f.setTimeZone(z);
        return f.format(new Date(ms));
    }

    /** "A4 · A44" is read as "A4 and A44". */
    static String road(String s) { return s.replace(" · ", " and ").replace("→", "then"); }

    /** One trip: the regular route (first in the list), and whether another is faster. */
    static Tile trip(String id, String place, boolean toWork, List<Way> ways, long now, TimeZone z) {
        Way reg = ways.get(0), best = reg;
        for (Way w : ways) if (w.travel < best.travel) best = w;
        int tm = min(reg.travel), dm = reg.delay(), gain = min(reg.travel - best.travel);
        String arrive = clock(now + reg.travel * 1000L, z);
        Tile t = new Tile(id);
        t.top = toWork ? "to " + place : "from " + place;
        t.big = tm + " min";
        t.low = "+" + dm + " min · " + arrive;
        t.color = dm < 5 ? Tile.GREEN : dm < 15 ? Tile.AMBER : Tile.RED;
        t.title = (toWork ? "To " + place : "Home from " + place) + ": " + tm + " min";
        boolean faster = gain >= 3 && !best.name.isEmpty();
        t.sub = faster ? best.name + " is " + gain + " min faster" : (reg.name.isEmpty() ? "" : reg.name + " · ") + "+" + dm + " min · arrive " + arrive;
        StringBuilder s = new StringBuilder(toWork ? "To " + place : "Home from " + place);
        if (!reg.name.isEmpty()) s.append(", via ").append(road(reg.name));
        s.append(": ").append(minutes(tm)).append(". ");
        s.append(dm < 1 ? "No delay" : minutes(dm) + " delay");
        int vs = reg.usual > 0 ? min(reg.travel - reg.usual) : 0;
        if (reg.usual > 0) s.append(vs >= 2 ? ", " + minutes(vs) + " more than usual" : vs <= -2 ? ", " + minutes(-vs) + " less than usual" : ", as usual");
        s.append(". If you leave now, you arrive at ").append(arrive).append(".");
        if (faster) s.append(" ").append(road(best.name)).append(" is ").append(minutes(gain)).append(" faster: ").append(minutes(min(best.travel))).append(".");
        else if (ways.size() > 1) s.append(" No other route is faster.");
        t.speech = s.toString();
        return t;
    }

    /** Leaving later on the regular route: at[i] in ms and travel[i] in seconds, 0 = no answer. */
    static Tile later(String place, boolean toWork, int travelNow, long[] at, int[] travel, TimeZone z) {
        int best = -1;
        for (int i = 0; i < at.length; i++) if (travel[i] > 0 && (best < 0 || travel[i] < travel[best] - 60)) best = i;
        Tile t = new Tile("later");
        String trip = toWork ? "to " + place : "from " + place;
        t.top = "leave later";
        if (best < 0) {
            t.big = "–";
            t.low = trip;
            t.title = "Leave later: no data";
            t.sub = "TomTom gave no forecast";
            t.speech = "There is no forecast for leaving later.";
            return t;
        }
        int gain = min(travelNow - travel[best]);
        String when = clock(at[best], z);
        if (gain >= 3) {
            t.big = when;
            t.low = "−" + gain + " min · " + trip;
            t.color = Tile.AMBER;
            t.title = "Leave at " + when + ": " + gain + " min less";
            t.sub = min(travel[best]) + " min instead of " + min(travelNow) + " · " + trip;
            t.speech = "Leaving later helps. The drive " + trip + " takes " + minutes(min(travelNow)) + " now, and " + minutes(min(travel[best]))
                    + " if you leave at " + when + ". That is " + minutes(gain) + " less.";
        } else {
            t.big = "now";
            t.low = trip;
            t.color = Tile.GREEN;
            t.title = "Leave now";
            t.sub = "Waiting doesn't help · " + trip;
            t.speech = "Leaving later doesn't help in the next two hours. Now is a good moment for the drive " + trip + ".";
        }
        return t;
    }
}
