package io.github.zonnestralen.klimaat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.TreeMap;

/**
 * Reads the history a sensor keeps itself, over a connection. No Android classes in here: tested by test/LogicTest.java.
 *
 * TP357: request A7 = 24 hours per minute, A8 = 365 days per hour. Answer: packets of
 *   [opcode] [number, 2 bytes, from 1] [flag] 5 x [temperature x10, 2 bytes signed] [humidity], oldest first,
 *   the last record being the current minute or hour. (github.com/pasky/tp357, github.com/alexpacini/tpy357)
 * TP357S: a clock message first, then one stream CC CC 01 [length, 3 bytes] 00 records.. [checksum] 66 66,
 *   one record per minute, newest first, 20 days at most. (github.com/giovannipizzi/pytp357s)
 * All numbers are little endian.
 */
class SensorLog {
    static final long MIN = 60000L, HOUR = 60 * MIN;
    static final int S_MAX = 28800; // a TP357S does not answer a request for more

    /** A connection to one sensor. next() gives null when nothing came in time. */
    interface Link {
        void send(byte[] b) throws IOException;
        byte[] next(long ms) throws IOException;
    }

    interface Progress { void at(double part); }

    static class Sample {
        final long t; final double temp; final int hum;
        Sample(long t, double temp, int hum) { this.t = t; this.temp = temp; this.hum = hum; }
    }

    /** What came out: per minute for the recent part, per hour before that. Both oldest first. */
    static class Result {
        List<Sample> minutes = new ArrayList<>(), hours = new ArrayList<>();
        /** The sensor keeps no more than 20 days (TP357S). */
        boolean shortMemory;
        long oldest() {
            long o = Long.MAX_VALUE;
            if (!minutes.isEmpty()) o = minutes.get(0).t;
            if (!hours.isEmpty()) o = Math.min(o, hours.get(0).t);
            return o == Long.MAX_VALUE ? 0 : o;
        }
    }

    /** Tries the way that fits the name first, and the other one if the sensor doesn't answer. */
    static Result read(Link l, String name, int days, Progress p) throws IOException {
        boolean s = name != null && name.startsWith("TP357S");
        Result r = s ? readS(l, days, p) : readOld(l, days, p);
        if (r == null) r = s ? readOld(l, days, p) : readS(l, days, p);
        if (r == null) throw new IOException("the sensor gave no history");
        long from = System.currentTimeMillis() - days * 24 * HOUR;
        r.minutes.removeIf(x -> x.t < from);
        r.hours.removeIf(x -> x.t < from);
        return r;
    }

    // ---------- TP357 ----------

    private static Result readOld(Link l, int days, Progress p) throws IOException {
        Result r = new Result();
        double part = days > 1 ? 0.15 : 1;
        List<Sample> day = ask(l, 0xA7, 288, MIN, x -> p.at(x * part));
        if (day == null) return null;
        r.minutes = day;
        if (days > 1) {
            List<Sample> year = ask(l, 0xA8, 1752, HOUR, x -> p.at(part + x * (1 - part)));
            if (year == null) throw new IOException("the sensor stopped answering");
            r.hours = year;
        }
        return r;
    }

    /** Null when there is no answer at all. */
    private static List<Sample> ask(Link l, int op, int packets, long step, Progress p) throws IOException {
        long[] at = { 0 };
        TreeMap<Integer, byte[]> got = packets(l, op, packets, p, at);
        if (got.isEmpty()) return null;
        // The end of the log has to be there, or the times can't be trusted. Ask again if it is missing;
        // when it ends in the same place again, this sensor simply keeps a shorter log.
        if (got.lastKey() < packets - (got.containsKey(0) ? 1 : 0)) {
            int before = got.lastKey(), size = got.size();
            got = packets(l, op, packets, p, at);
            if (got.isEmpty() || got.lastKey() < packets - (got.containsKey(0) ? 1 : 0) && got.lastKey() != before)
                throw new IOException("the history came in incomplete (" + Math.max(size, got.size()) + " of " + packets + ")");
        }
        int lastKey = got.lastKey();
        long newest = at[0] / step * step;
        List<Sample> out = new ArrayList<>();
        for (java.util.Map.Entry<Integer, byte[]> e : got.entrySet())
            for (int i = 0; i < 5; i++) add(out, newest - ((lastKey - e.getKey()) * 5 + 4 - i) * step, e.getValue(), 4 + i * 3);
        return out;
    }

    /** One request; at[0] becomes the moment it was sent. Empty when there is no answer. */
    private static TreeMap<Integer, byte[]> packets(Link l, int op, int packets, Progress p, long[] at) throws IOException {
        while (l.next(1) != null) { } // leftovers
        int end = (op & 15) << 4 | op >> 4;
        TreeMap<Integer, byte[]> got = new TreeMap<>();
        // Two known forms of the request
        for (byte[] q : new byte[][] { { (byte) op, 1, 0, (byte) end }, { (byte) op, 0, 0, 0, 0, (byte) end } }) {
            at[0] = System.currentTimeMillis();
            l.send(q);
            long last = System.nanoTime();
            while (got.size() < packets) {
                long left = 6000 - (System.nanoTime() - last) / 1000000;
                byte[] b = left > 0 ? l.next(left) : null;
                if (b == null) break;
                if (b.length < 19 || (b[0] & 0xff) != op) continue; // its live reading comes in between
                got.put(u16(b, 1), b);
                last = System.nanoTime();
                p.at(Math.min(1, got.size() / (double) packets));
            }
            if (!got.isEmpty()) break;
        }
        return got;
    }

    // ---------- TP357S ----------

    private static Result readS(Link l, int days, Progress p) throws IOException {
        while (l.next(1) != null) { }
        l.send(clock());
        pause(1000);
        long now = System.currentTimeMillis();
        int count = Math.min(S_MAX, days * 1440);
        for (byte[] c : request(count)) { l.send(c); pause(200); }

        ByteArrayOutputStream s = new ByteArrayOutputStream();
        int size = -1;
        long last = System.nanoTime();
        while (size < 0 || s.size() < size) {
            long left = 10000 - (System.nanoTime() - last) / 1000000;
            byte[] b = left > 0 ? l.next(left) : null;
            if (b == null) break;
            boolean start = b.length >= 7 && (b[0] & 0xff) == 0xCC && (b[1] & 0xff) == 0xCC && b[2] == 1;
            if (s.size() == 0 && !start) continue;
            if (s.size() > 0 && b.length == 7 && (b[0] & 0xff) == 0xC2) continue; // live reading in between
            s.write(b, 0, b.length);
            if (size < 0) size = ((b[3] & 0xff) | (b[4] & 0xff) << 8 | (b[5] & 0xff) << 16) + 9;
            last = System.nanoTime();
            p.at(Math.min(1, s.size() / (double) size));
        }
        if (s.size() == 0) return null;
        byte[] d = s.toByteArray();
        if (d.length != size || (size - 10) % 3 != 0) throw new IOException("the history came in incomplete");
        int sum = 0;
        for (int i = 2; i < size - 3; i++) sum += d[i] & 0xff;
        if ((sum & 0xff) != (d[size - 3] & 0xff)) throw new IOException("the history came in damaged");
        Result r = new Result();
        r.shortMemory = days * 1440 > S_MAX;
        for (int i = (size - 10) / 3 - 1; i >= 0; i--) add(r.minutes, now / MIN * MIN - i * MIN, d, 7 + i * 3);
        return r;
    }

    private static byte[] clock() {
        Calendar c = Calendar.getInstance();
        byte[] b = new byte[9];
        b[0] = (byte) 0xA5;
        stamp(b, 1, c);
        b[7] = (byte) ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1); // Monday = 1
        b[8] = sum(b, 0, 8);
        return b;
    }

    static byte[][] request(int count) {
        byte[] b = new byte[18];
        b[0] = b[1] = (byte) 0xCC; b[2] = 1; b[3] = 9;
        stamp(b, 7, Calendar.getInstance());
        b[13] = (byte) count; b[14] = (byte) (count >> 8);
        b[15] = sum(b, 2, 15);
        b[16] = b[17] = 0x66;
        return new byte[][] {
            { (byte) 0xCC, (byte) 0xCC, 2, 1, 0, 0, 1, 4, 0x66, 0x66 },
            { (byte) 0xCC, (byte) 0xCC, 4, 0, 0, 0, 4, 0x66, 0x66 }, b };
    }

    private static void stamp(byte[] b, int o, Calendar c) {
        b[o] = (byte) (c.get(Calendar.YEAR) % 100); b[o + 1] = (byte) (c.get(Calendar.MONTH) + 1); b[o + 2] = (byte) c.get(Calendar.DAY_OF_MONTH);
        b[o + 3] = (byte) c.get(Calendar.HOUR_OF_DAY); b[o + 4] = (byte) c.get(Calendar.MINUTE); b[o + 5] = (byte) c.get(Calendar.SECOND);
    }

    // ---------- shared ----------

    /** Empty places in the log hold FF FF FF: no such humidity. */
    private static void add(List<Sample> out, long t, byte[] b, int o) {
        int temp = (short) u16(b, o), hum = b[o + 2] & 0xff;
        if (hum > 0 && hum <= 100 && temp >= -500 && temp <= 1000) out.add(new Sample(t, temp / 10.0, hum));
    }

    /** The samples that have nothing stored around them. have is sorted, add is oldest first. */
    static List<Sample> missing(long[] have, List<Sample> add, long near) {
        List<Sample> out = new ArrayList<>();
        long prev = Long.MIN_VALUE / 2;
        for (Sample s : add) {
            if (s.t - prev < near) continue;
            int i = Arrays.binarySearch(have, s.t);
            if (i >= 0) continue;
            i = -i - 1;
            if (i < have.length && have[i] - s.t < near || i > 0 && s.t - have[i - 1] < near) continue;
            out.add(s);
            prev = s.t;
        }
        return out;
    }

    /** Start of the oldest hole of more than 90 minutes since from, 0 if there is none. have is sorted. */
    static long hole(long[] have, long from, long now) {
        long prev = from;
        for (long t : have) {
            if (t < from) continue;
            if (t - prev > 90 * MIN) return prev;
            prev = t;
        }
        return now - prev > 90 * MIN ? prev : 0;
    }

    private static int u16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }

    private static byte sum(byte[] b, int from, int to) { int s = 0; for (int i = from; i < to; i++) s += b[i] & 0xff; return (byte) s; }

    private static void pause(long ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("stopped"); }
    }
}
