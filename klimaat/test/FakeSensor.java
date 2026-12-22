package io.github.zonnestralen.klimaat;

import java.util.ArrayDeque;

/** Answers history requests the way the two kinds of sensor do. Used by LogicTest and by the emulator's SmokeTest. */
class FakeSensor implements SensorLog.Link {
    final boolean s;
    int drop = -1;          // leave out this packet
    int damage = -1;        // change a byte in this packet
    int keeps = Integer.MAX_VALUE; // a sensor with a shorter log: this many packets
    boolean longForm;       // only answers the longer form of the request
    int temp = -1, hum = -1; // the same reading all the time
    int sent;
    private boolean clock;
    private final ArrayDeque<byte[]> out = new ArrayDeque<>();

    FakeSensor(boolean s) { this.s = s; }

    /** The reading age minutes ago, or age hours ago for the hourly log. */
    static int temp(int age) { return 200 - age % 300; }  // 20.0 down to -9.9
    static int hum(int age) { return 40 + age % 50; }

    private int t(int age) { return temp < 0 ? temp(age) : temp; }
    private int h(int age) { return hum < 0 ? hum(age) : hum; }

    private void live() { out.add(new byte[] { (byte) 0xC2, 0, 0, (byte) 200, 0, 50, 0x2C }); }

    private void put(byte[] b) {
        int n = sent++;
        if (n == drop) return;
        if (n == damage) b[b.length / 2] ^= 1;
        out.add(b);
    }

    @Override public void send(byte[] q) {
        int op = q[0] & 0xff;
        live();
        if (!s && (op == 0xA7 || op == 0xA8) && q.length == (longForm ? 6 : 4)) {
            int n = Math.min(op == 0xA7 ? 1440 : 8760, keeps == Integer.MAX_VALUE ? keeps : keeps * 5);
            for (int p = 0; p < n / 5; p++) {
                byte[] b = new byte[20];
                b[0] = q[0]; b[1] = (byte) (p + 1); b[2] = (byte) (p + 1 >> 8);
                for (int i = 0; i < 5; i++) {
                    int age = n - 1 - (p * 5 + i), o = 4 + 3 * i;
                    if (age == 7) { b[o] = b[o + 1] = b[o + 2] = (byte) 0xff; continue; } // an empty place
                    b[o] = (byte) t(age); b[o + 1] = (byte) (t(age) >> 8); b[o + 2] = (byte) h(age);
                }
                put(b);
                if (p % 40 == 0) live();
            }
            live();
        }
        if (s && op == 0xA5) clock = true;
        if (s && clock && op == 0xCC && q[2] == 1) {
            int n = Math.min((q[13] & 0xff) | (q[14] & 0xff) << 8, 25000);
            byte[] b = new byte[n * 3 + 10];
            b[0] = b[1] = (byte) 0xCC; b[2] = 1;
            int len = n * 3 + 1;
            b[3] = (byte) len; b[4] = (byte) (len >> 8); b[5] = (byte) (len >> 16);
            for (int age = 0; age < n; age++) { int o = 7 + 3 * age; b[o] = (byte) t(age); b[o + 1] = (byte) (t(age) >> 8); b[o + 2] = (byte) h(age); }
            int sum = 0;
            for (int i = 2; i < b.length - 3; i++) sum += b[i] & 0xff;
            b[b.length - 3] = (byte) sum; b[b.length - 2] = b[b.length - 1] = 0x66;
            for (int i = 0; i < b.length; i += 50) { put(java.util.Arrays.copyOfRange(b, i, Math.min(b.length, i + 50))); if (i % 5000 == 0) live(); }
        }
    }

    @Override public byte[] next(long ms) { return out.poll(); }
}
