package io.github.zonnestralen.klimaat;

/**
 * Decodes the readings a ThermoPro TP357 (and its TP35x/TP39x/TP59 relatives) broadcasts, so no
 * pairing or connection is needed. No Android classes in here: tested by test/LogicTest.java.
 *
 * The manufacturer block of the advert, company id included, is
 *   [0] 0xC2, [1..2] temperature x10 (signed, little endian), [3] humidity %, [4] low 2 bits = battery
 * which is the format Home Assistant's thermopro-ble library documents.
 */
class Thermo {
    static class Reading {
        double temp;
        int hum;
        /** 0 = nearly empty, 1 = half, 2 = full, -1 = unknown */
        int bat = -1;
    }

    static boolean isThermoPro(String name) {
        return name != null && (name.startsWith("TP34") || name.startsWith("TP35") || name.startsWith("TP39") || name.startsWith("TP59"));
    }

    /** raw = the complete advert (ScanRecord.getBytes()). Null when it holds no valid reading. */
    static Reading decode(byte[] raw) {
        if (raw == null) return null;
        int i = 0;
        while (i < raw.length) {
            int len = raw[i] & 0xff;
            if (len == 0 || i + len >= raw.length) break; // zero padding or a cut-off block
            if ((raw[i + 1] & 0xff) == 0xff) {
                Reading r = block(raw, i + 2, len - 1);
                if (r != null) return r;
            }
            i += len + 1;
        }
        return null;
    }

    private static Reading block(byte[] d, int o, int n) {
        if (n < 6 || (d[o] & 0xff) != 0xC2) return null;
        int t = (short) ((d[o + 1] & 0xff) | (d[o + 2] << 8));
        int h = d[o + 3] & 0xff;
        if (h > 100 || t < -500 || t > 1000) return null; // also catches the FF FF FF "no value" frame
        Reading r = new Reading();
        r.temp = t / 10.0;
        r.hum = h;
        int b = d[o + 4] & 3;
        r.bat = b > 2 ? -1 : b;
        return r;
    }

    static String hex(byte[] raw) {
        if (raw == null) return "";
        int n = raw.length;
        while (n > 0 && raw[n - 1] == 0) n--;
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(String.format("%02X", raw[i] & 0xff));
        return s.toString();
    }
}
