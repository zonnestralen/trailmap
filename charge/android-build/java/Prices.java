package io.github.zonnestralen.charge;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Hourly Dutch day-ahead market prices for the coming 7 days (EUR/kWh excl. VAT).
 *
 * Source 1: the jeroen.nl price forecast (known auction prices plus a p10/p50/p90 forecast),
 * read from its public MCP endpoint, which its terms allow for personal use with credit
 * "jeroen.nl" (https://jeroen.nl/api-voorwaarden, 60 calls/hour without login; we use ~3 an hour at most).
 * Source 2 (fallback): EnergyZero's known prices for today and tomorrow, with a simple forecast
 * for later days (the average hourly profile of the known days, with a wide band).
 *
 * Result format (also what is cached): {src, fetched, made, rows:[[ "yyyy-MM-dd HH:00", known|null, p10, p50, p90 ], ...]}
 */
public final class Prices {
    static final String MCP = "https://jeroen.nl/mcp";
    static final TimeZone AMS = TimeZone.getTimeZone("Europe/Amsterdam");

    public static JSONObject fetch() throws Exception {
        try {
            return fromJeroen();
        } catch (Exception e) {
            try {
                JSONObject o = fromEnergyZero();
                o.put("jeroenError", String.valueOf(e.getMessage()));
                return o;
            } catch (Exception e2) {
                throw new Exception("jeroen.nl: " + e.getMessage() + " · EnergyZero: " + e2.getMessage());
            }
        }
    }

    // ---------- jeroen.nl over MCP (JSON-RPC over HTTP, "streamable HTTP" transport) ----------

    static JSONObject fromJeroen() throws Exception {
        String[] session = {null};
        JSONObject init = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize")
                .put("params", new JSONObject().put("protocolVersion", "2025-03-26")
                        .put("capabilities", new JSONObject())
                        .put("clientInfo", new JSONObject().put("name", "charge-planner").put("version", "1")));
        rpc(init, session);
        try {
            rpc(new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"), session);
        } catch (Exception ignored) { }
        JSONObject args = new JSONObject().put("days", 7).put("resolution", "hour").put("block_hours", 6);
        JSONObject res = callTool("get_electricity_price_forecast", args, session);
        if (res == null) {
            // Tool name changed? Look it up once.
            JSONObject list = rpc(new JSONObject().put("jsonrpc", "2.0").put("id", 3).put("method", "tools/list"), session);
            JSONArray tools = list.getJSONObject("result").getJSONArray("tools");
            String name = null;
            for (int i = 0; i < tools.length(); i++) {
                String n = tools.getJSONObject(i).optString("name");
                if (n.contains("price_forecast")) { name = n; break; }
            }
            if (name == null) throw new Exception("no forecast tool");
            res = callTool(name, args, session);
            if (res == null) throw new Exception("forecast tool failed");
        }
        return parseJeroen(res);
    }

    static JSONObject callTool(String name, JSONObject args, String[] session) throws Exception {
        JSONObject req = new JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tools/call")
                .put("params", new JSONObject().put("name", name).put("arguments", args));
        JSONObject r = rpc(req, session);
        if (r.has("error")) return null;
        JSONObject result = r.getJSONObject("result");
        if (result.optBoolean("isError")) {
            JSONArray c = result.optJSONArray("content");
            String msg = c != null && c.length() > 0 ? c.getJSONObject(0).optString("text") : "tool error";
            if (msg.toLowerCase(Locale.ROOT).contains("unknown tool")) return null;
            throw new Exception(msg.length() > 160 ? msg.substring(0, 160) : msg);
        }
        JSONObject sc = result.optJSONObject("structuredContent");
        if (sc != null && sc.has("rows")) return sc;
        JSONArray content = result.getJSONArray("content");
        for (int i = 0; i < content.length(); i++) {
            JSONObject c = content.getJSONObject(i);
            if ("text".equals(c.optString("type"))) {
                String t = c.getString("text").trim();
                if (t.startsWith("{")) {
                    JSONObject o = new JSONObject(t);
                    if (o.has("rows")) return o;
                }
            }
        }
        throw new Exception("unexpected answer");
    }

    /** Sends one JSON-RPC message. Answers come as plain JSON or as a short event stream. */
    static JSONObject rpc(JSONObject msg, String[] session) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(MCP).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "application/json, text/event-stream");
        c.setRequestProperty("MCP-Protocol-Version", "2025-03-26");
        if (session[0] != null) c.setRequestProperty("Mcp-Session-Id", session[0]);
        try (OutputStream os = c.getOutputStream()) { os.write(msg.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        String sid = c.getHeaderField("Mcp-Session-Id");
        if (sid != null) session[0] = sid;
        if (!msg.has("id")) { c.disconnect(); return new JSONObject(); } // a notification: no answer
        if (code == 429) throw new Exception("rate limit, try again later");
        if (code >= 400) throw new Exception("HTTP " + code);
        String body = read(c.getInputStream());
        c.disconnect();
        String ct = String.valueOf(c.getContentType());
        if (ct.contains("event-stream") || body.startsWith("event:") || body.startsWith("data:")) {
            JSONObject last = null;
            StringBuilder data = new StringBuilder();
            for (String line : body.split("\n")) {
                line = line.replace("\r", "");
                if (line.startsWith("data:")) data.append(line.substring(5).trim());
                else if (line.isEmpty() && data.length() > 0) {
                    JSONObject o = new JSONObject(data.toString());
                    data.setLength(0);
                    if (o.has("id") && (o.has("result") || o.has("error"))) last = o;
                }
            }
            if (data.length() > 0) {
                JSONObject o = new JSONObject(data.toString());
                if (o.has("result") || o.has("error")) last = o;
            }
            if (last == null) throw new Exception("empty answer");
            return last;
        }
        return new JSONObject(body);
    }

    static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }

    /** Turns the jeroen.nl answer into our row format (only the columns we need, by name). */
    static JSONObject parseJeroen(JSONObject o) throws Exception {
        JSONArray cols = o.getJSONArray("columns");
        int iT = -1, iK = -1, i10 = -1, i50 = -1, i90 = -1;
        for (int i = 0; i < cols.length(); i++) {
            String c = cols.getString(i);
            if (c.equals("time_local")) iT = i;
            else if (c.equals("known_market_price")) iK = i;
            else if (c.equals("forecast_p10")) i10 = i;
            else if (c.equals("forecast_p50")) i50 = i;
            else if (c.equals("forecast_p90")) i90 = i;
        }
        if (iT < 0 || iK < 0 || i50 < 0) throw new Exception("unknown columns");
        JSONArray rows = o.getJSONArray("rows");
        JSONArray out = new JSONArray();
        for (int r = 0; r < rows.length(); r++) {
            JSONArray row = rows.getJSONArray(r);
            JSONArray x = new JSONArray();
            x.put(row.getString(iT));
            x.put(row.isNull(iK) ? JSONObject.NULL : row.getDouble(iK));
            double p50 = row.isNull(i50) ? Double.NaN : row.getDouble(i50);
            x.put(i10 < 0 || row.isNull(i10) ? num(p50) : row.getDouble(i10));
            x.put(num(p50));
            x.put(i90 < 0 || row.isNull(i90) ? num(p50) : row.getDouble(i90));
            if (row.isNull(iK) && Double.isNaN(p50)) continue;
            out.put(x);
        }
        if (out.length() == 0) throw new Exception("no prices");
        return new JSONObject().put("src", "jeroen.nl").put("fetched", System.currentTimeMillis())
                .put("made", o.optString("forecast_made_at_utc", "")).put("rows", out);
    }

    /**
     * jeroen.nl does not answer and only today's and tomorrow's known prices came in: keep the last real
     * forecast for the later days (up to a day and a half old), which beats a guess from two days of prices.
     */
    static JSONObject keepForecast(JSONObject fresh, JSONObject cached) throws Exception {
        if ("jeroen.nl".equals(fresh.optString("src")) || !cached.has("rows")) return fresh;
        long made = "jeroen.nl".equals(cached.optString("src")) ? cached.optLong("fetched") : cached.optLong("forecastFrom");
        if (made == 0 || System.currentTimeMillis() - made > 36 * 3600000L) return fresh;
        Map<String, JSONArray> m = new java.util.TreeMap<>(); // the keys sort by time
        for (JSONObject o : new JSONObject[]{fresh, cached, fresh}) {
            JSONArray r = o.getJSONArray("rows");
            for (int i = 0; i < r.length(); i++) {
                JSONArray x = r.getJSONArray(i), old = m.get(x.getString(0));
                // Guess first, then the real forecast over it, then the known prices over both.
                if (old == null || !x.isNull(1) || (o == cached && old.isNull(1))) m.put(x.getString(0), x);
            }
        }
        JSONArray out = new JSONArray();
        for (JSONArray x : m.values()) out.put(x);
        return fresh.put("rows", out).put("forecastFrom", made);
    }

    static Object num(double d) { return Double.isNaN(d) ? JSONObject.NULL : d; }

    // ---------- EnergyZero fallback ----------

    static JSONObject fromEnergyZero() throws Exception {
        Calendar day = Calendar.getInstance(AMS);
        day.set(Calendar.HOUR_OF_DAY, 0); day.set(Calendar.MINUTE, 0); day.set(Calendar.SECOND, 0); day.set(Calendar.MILLISECOND, 0);
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        long from = day.getTimeInMillis();
        long till = from + 2 * 86400000L - 1000;
        String url = "https://api.energyzero.nl/v1/energyprices?fromDate=" + iso.format(from) + "&tillDate=" + iso.format(till)
                + "&interval=4&usageType=1&inclBtw=false";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        if (c.getResponseCode() >= 400) throw new Exception("HTTP " + c.getResponseCode());
        JSONObject o = new JSONObject(read(c.getInputStream()));
        JSONArray p = o.getJSONArray("Prices");
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        in.setTimeZone(TimeZone.getTimeZone("UTC"));
        SimpleDateFormat local = new SimpleDateFormat("yyyy-MM-dd HH:00", Locale.US);
        local.setTimeZone(AMS);
        Map<String, Double> known = new LinkedHashMap<>();
        double[] sum = new double[24];
        int[] cnt = new int[24];
        for (int i = 0; i < p.length(); i++) {
            JSONObject e = p.getJSONObject(i);
            long t = in.parse(e.getString("readingDate").substring(0, 19)).getTime();
            String k = local.format(t);
            double v = e.getDouble("price");
            known.put(k, v);
            int h = Integer.parseInt(k.substring(11, 13));
            sum[h] += v; cnt[h]++;
        }
        if (known.isEmpty()) throw new Exception("no prices");
        JSONArray out = new JSONArray();
        for (Map.Entry<String, Double> e : known.entrySet())
            out.put(new JSONArray().put(e.getKey()).put(e.getValue()).put(e.getValue()).put(e.getValue()).put(e.getValue()));
        // Simple forecast for the remaining days: the average profile of the known days, +-40%.
        Calendar f = (Calendar) day.clone();
        f.add(Calendar.DAY_OF_YEAR, 2);
        SimpleDateFormat dk = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        dk.setTimeZone(AMS);
        for (int d = 0; d < 5; d++) {
            String date = dk.format(f.getTime());
            for (int h = 0; h < 24; h++) {
                if (cnt[h] == 0) continue;
                double m = sum[h] / cnt[h];
                double w = Math.abs(m) * 0.4 + 0.02;
                out.put(new JSONArray().put(String.format(Locale.US, "%s %02d:00", date, h)).put(JSONObject.NULL)
                        .put(m - w).put(m).put(m + w));
            }
            f.add(Calendar.DAY_OF_YEAR, 1);
        }
        return new JSONObject().put("src", "energyzero").put("fetched", System.currentTimeMillis()).put("made", "").put("rows", out);
    }
}
