package io.github.zonnestralen.trailmap;

/** Zone-alarm state machine without Android dependencies, so it can be unit-tested. */
public class AlarmLogic {
    public static final long HOLD = 5000;     // must be out of range this long
    public static final long REPEAT = 30000;  // then repeat at most this often per direction
    public static final int LO_MAX = 3;       // "too low" fires at most 3x until you've been back above
    public static final int ARM_MARGIN = 3;   // "too low" arms once bpm >= lo + 3

    public int hi = 0, lo = 0;                // bpm thresholds, 0 = off
    private boolean loArmed = false;
    private int cond = 0, lastDir = 0, loCount = 0;
    private long condSince = 0, lastAlarm = 0;

    public void set(int hi, int lo) {
        this.hi = hi; this.lo = lo;
        loArmed = false; cond = 0; lastDir = 0; loCount = 0; lastAlarm = 0;
    }

    /** Feed one reading (with skin contact). Returns +1 / -1 when an alarm should fire now, else 0. */
    public int sample(int bpm, long now) {
        if (lo > 0 && bpm >= lo + ARM_MARGIN) { loArmed = true; loCount = 0; }
        int c = hi > 0 && bpm >= hi ? 1 : (lo > 0 && loArmed && bpm < lo ? -1 : 0);
        if (c != cond) { cond = c; condSince = now; return 0; }
        if (c == 0 || now - condSince < HOLD) return 0;
        if (c == lastDir && now - lastAlarm < REPEAT) return 0;
        if (c < 0 && loCount >= LO_MAX) return 0;
        lastAlarm = now; lastDir = c;
        if (c < 0) loCount++;
        return c;
    }

    /** Current out-of-range direction once it has held for HOLD, else 0 (for the notification text). */
    public int holding(long now) { return cond != 0 && now - condSince >= HOLD ? cond : 0; }
}
