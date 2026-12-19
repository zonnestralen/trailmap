package io.github.zonnestralen.podcast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Small HTTP helper: follows redirects (also http to https), with timeouts. */
final class Net {
    static final String UA = "PodcastPlayer/" + BuildConfig.BUILD_NUMBER + " (Android)";

    /** headers: name, value, name, value... Null values are skipped. */
    static HttpURLConnection open(String url, String... headers) throws IOException {
        URL u = new URL(url);
        for (int i = 0; i < 8; i++) {
            if (!u.getProtocol().equals("http") && !u.getProtocol().equals("https")) throw new IOException("Unsupported link");
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            for (int h = 0; h + 1 < headers.length; h += 2)
                if (headers[h + 1] != null) c.setRequestProperty(headers[h], headers[h + 1]);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String to = c.getHeaderField("Location");
                c.disconnect();
                if (to == null) throw new IOException("Broken redirect");
                u = new URL(u, to);
                continue;
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    static byte[] bytes(HttpURLConnection c, int max) throws IOException {
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) {
                o.write(b, 0, n);
                if (o.size() > max) throw new IOException("File too large");
            }
            return o.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    static byte[] get(String url, int max) throws IOException {
        HttpURLConnection c = open(url);
        if (c.getResponseCode() != 200) {
            int code = c.getResponseCode();
            c.disconnect();
            throw new IOException("Server answered " + code);
        }
        return bytes(c, max);
    }
}
