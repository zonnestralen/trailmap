package io.github.zonnestralen.trailmap;

/**
 * Decides when Pulse speaks, without Android dependencies, so it can be unit-tested.
 * Two kinds of prompts: every N minutes ("142, zone 3") and on a zone change that has held for a while.
 */
public class VoiceLogic {
    public static final long ZONE_HOLD = 10000;   // new zone must hold this long before it is announced
    public static final long ZONE_GAP = 20000;    // at most one zone announcement per 20 s
    public static final long QUIET = 8000;        // skip an interval prompt right after another prompt

    public long everyMs = 0;                      // 0 = no interval prompts
    public boolean onZone = false;
    public int[] bounds = new int[0];             // lower bpm of Z1..Z5

    private int candZone = -1, spokenZone = -1;
    private long candSince = 0, lastZoneSpoken = 0, lastSpoken = 0, nextInterval = 0;

    public void set(long everyMs, boolean onZone, int[] bounds) {
        this.everyMs = everyMs; this.onZone = onZone; this.bounds = bounds == null ? new int[0] : bounds;
        candZone = -1; spokenZone = -1; lastZoneSpoken = 0; nextInterval = 0;
    }

    public boolean enabled() { return everyMs > 0 || onZone; }

    public int zoneOf(int bpm) {
        for (int k = bounds.length - 1; k >= 0; k--) if (bpm >= bounds[k]) return k + 1;
        return 0;
    }

    public static String zoneWords(int z) { return z == 0 ? "below zone 1" : "zone " + z; }

    /** Feed one reading (with skin contact). Returns the sentence to speak now, or null. */
    public String sample(int bpm, long now) {
        if (!enabled() || bounds.length == 0) return null;
        int z = zoneOf(bpm);
        if (z != candZone) { candZone = z; candSince = now; }
        if (spokenZone < 0 && now - candSince >= ZONE_HOLD) spokenZone = candZone; // first settled zone: silent
        if (nextInterval == 0) nextInterval = now + everyMs;

        if (onZone && spokenZone >= 0 && candZone != spokenZone && now - candSince >= ZONE_HOLD && now - lastZoneSpoken >= ZONE_GAP) {
            String s = (candZone > spokenZone ? "Up to " : "Down to ") + zoneWords(candZone) + ", " + bpm;
            spokenZone = candZone; lastZoneSpoken = now; lastSpoken = now;
            return s;
        }
        if (everyMs > 0 && now >= nextInterval) {
            nextInterval = now + everyMs;
            if (now - lastSpoken < QUIET) return null;
            lastSpoken = now;
            return bpm + ", " + zoneWords(z);
        }
        return null;
    }
}
