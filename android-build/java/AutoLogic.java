package io.github.zonnestralen.trailmap;

/**
 * Decides when a session starts and ends by heart rate, without Android dependencies, so it can be unit-tested.
 * Start: by the button (begin), or above `start` bpm for START_HOLD if automatic start is on. End: by the button (finish), or below `stop` bpm for longer than `stopDelay`;
 * the session then ends at the last reading that was not below `stop`, so the cooldown is left out.
 */
public class AutoLogic {
    public static final long START_HOLD = 2000;   // must be above the start value this long
    public static final long GAP = 5000;          // no readings for this long: the start count begins again
    public static final int NONE = 0, STARTED = 1, ENDED = 2;

    public boolean enabled = false;               // false: this app doesn't use sessions (TrailMap)
    public int start = 0, stop = 0;               // bpm, 0 = off (start off: only begin() starts a session)
    public long stopDelay = 60000;

    public boolean active = false;
    public long from = 0, to = 0;                 // the session that just started / ended
    private boolean armed = false;                // has been at `stop` or above, so it may end
    private boolean waitLow = false;              // finished by hand while still above `start`: first drop below it
    private long aboveSince = 0, belowSince = 0, lastUp = 0, lastT = 0;

    public void set(int start, int stop, long stopDelay) {
        enabled = true; this.start = start; this.stop = stop; this.stopDelay = stopDelay;
        if (stop <= 0) belowSince = 0;
    }

    /** New connection: nothing running yet. */
    public void reset() {
        active = armed = waitLow = false;
        from = to = aboveSince = belowSince = lastUp = lastT = 0;
    }

    /** The button: a session runs from now on. It can only end by itself after reaching `stop` once. */
    public void begin(long now) {
        active = true; armed = waitLow = false; from = lastUp = now; aboveSince = belowSince = 0;
    }

    /** The button: the session is over. */
    public void finish() {
        active = false; waitLow = true; aboveSince = belowSince = 0;
    }

    /** Feed one reading (with skin contact). */
    public int sample(int bpm, long now) {
        if (!enabled) return NONE;
        boolean gap = lastT > 0 && now - lastT > GAP;
        lastT = now;
        if (!active) {
            if (start <= 0) return NONE;
            if (bpm <= start) { aboveSince = 0; waitLow = false; return NONE; }
            if (waitLow) return NONE;
            if (aboveSince == 0 || gap) aboveSince = now;
            if (now - aboveSince < START_HOLD) return NONE;
            active = armed = true; from = aboveSince; lastUp = now; aboveSince = belowSince = 0;
            return STARTED;
        }
        if (stop <= 0) return NONE;
        if (bpm >= stop) { armed = true; belowSince = 0; lastUp = now; return NONE; }
        if (!armed) return NONE;
        if (belowSince == 0) { belowSince = now; return NONE; }
        return tick(now);
    }

    /** Also called on a timer, so a session still ends when the watch goes quiet after the heart rate dropped. */
    public int tick(long now) {
        if (!enabled || !active || belowSince == 0 || now - belowSince <= stopDelay) return NONE;
        active = false; to = lastUp; belowSince = aboveSince = 0;
        return ENDED;
    }
}
