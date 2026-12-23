package io.github.zonnestralen.trailmap;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.ArrayDeque;
import java.util.ArrayList;
import com.getcapacitor.JSArray;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Live heart rate over Bluetooth LE, standard Heart Rate Service (0x180D / 0x2A37).
 * Works with a Garmin watch that has "Broadcast Heart Rate" switched on, or any BLE chest strap.
 * Events to JS: "found" {id,name,rssi}, "hr" {bpm,contact}, "state" {state,name}.
 */
@CapacitorPlugin(
    name = "HeartRate",
    permissions = {
        @Permission(alias = "ble", strings = { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT }),
        @Permission(alias = "bleOld", strings = { Manifest.permission.ACCESS_FINE_LOCATION })
    }
)
public class HeartRatePlugin extends Plugin {

    static final UUID HR_SERVICE = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb");
    static final UUID HR_MEASUREMENT = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Handler main = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private ScanCallback scanCb;
    private BluetoothGatt gatt;
    private String wantedId;       // device we keep reconnecting to
    private String wantedName = "";
    private boolean userStopped = true;
    private int retry = 0;
    private long lostSince = 0;    // no link to the watch since then, 0 = linked
    private static final long GIVE_UP = 30 * 60000L; // Pulse only: stop looking for a watch that has been gone this long
    /** Last 2 h of samples {t, bpm, contact}, so the screen can catch up after being in the background. */
    private static final ArrayDeque<long[]> buf = new ArrayDeque<>();
    private long lastNote = 0;
    // zone alarm (evaluated here so it also works with the screen off)
    private final AlarmLogic alarm = new AlarmLogic();
    private String hiText = "", loText = "";
    private boolean alarmSound = true;
    // voice prompts (spoken from here, so they also work with the screen off)
    private final VoiceLogic voice = new VoiceLogic();
    private android.speech.tts.TextToSpeech tts;
    private boolean ttsReady = false;
    private String ttsPending = null;

    // automatic session start / end (decided here so it also works with the screen off)
    private final AutoLogic auto = new AutoLogic();
    private final List<JSObject> autoEv = new ArrayList<>();   // guarded by auto; this connection only
    private long autoSeq = 0;
    private static final long MIN_SESSION = 60000;             // shorter ones are never saved, so don't ask

    private String alias() { return Build.VERSION.SDK_INT >= 31 ? "ble" : "bleOld"; }

    private BluetoothAdapter adapter() {
        BluetoothManager m = (BluetoothManager) getContext().getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    private void state(String s) {
        if (s.equals("lost")) try { HrService.update("Connection lost, reconnecting…"); } catch (Exception ignored) {}
        JSObject o = new JSObject();
        o.put("state", s);
        o.put("name", wantedName);
        notifyListeners("state", o, true);
    }

    /** Permission + Bluetooth-on check; resolves {ok, reason}. */
    private boolean ready(PluginCall call, String callback) {
        if (getPermissionState(alias()) != PermissionState.GRANTED) {
            requestPermissionForAlias(alias(), call, callback);
            return false;
        }
        BluetoothAdapter a = adapter();
        if (a == null) { call.reject("This phone has no Bluetooth"); return false; }
        if (!a.isEnabled()) { call.reject("Bluetooth is off. Switch it on and try again."); return false; }
        return true;
    }

    @PermissionCallback
    private void afterPermScan(PluginCall call) {
        if (getPermissionState(alias()) != PermissionState.GRANTED) { call.reject("Bluetooth permission was refused"); return; }
        scan(call);
    }

    @PermissionCallback
    private void afterPermConnect(PluginCall call) {
        if (getPermissionState(alias()) != PermissionState.GRANTED) { call.reject("Bluetooth permission was refused"); return; }
        connect(call);
    }

    /** Scans ~12 s for anything advertising the Heart Rate Service. Emits "found" per device. */
    @SuppressLint("MissingPermission")
    @PluginMethod
    public void scan(PluginCall call) {
        if (!ready(call, "afterPermScan")) return;
        stopScanInternal();
        scanner = adapter().getBluetoothLeScanner();
        if (scanner == null) { call.reject("Bluetooth scanner not available"); return; }
        final Set<String> seen = new HashSet<>();
        final boolean all = Boolean.TRUE.equals(call.getBoolean("all", false));
        scanCb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                if (d == null || !seen.add(d.getAddress())) return;
                String n = null;
                try { n = d.getName(); } catch (SecurityException ignored) {}
                if (n == null && r.getScanRecord() != null) n = r.getScanRecord().getDeviceName();
                boolean hr = false;
                if (r.getScanRecord() != null && r.getScanRecord().getServiceUuids() != null)
                    for (ParcelUuid u : r.getScanRecord().getServiceUuids()) if (HR_SERVICE.equals(u.getUuid())) hr = true;
                if (all && n == null && !hr) { seen.remove(d.getAddress()); return; } // skip anonymous noise
                JSObject o = new JSObject();
                o.put("hr", hr || !all);
                o.put("id", d.getAddress());
                o.put("name", n == null ? "Heart rate sensor" : n);
                o.put("rssi", r.getRssi());
                notifyListeners("found", o);
            }
            @Override public void onScanFailed(int code) { state("scanfail:" + code); }
        };
        List<ScanFilter> f = new ArrayList<>();
        if (!all) f.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(HR_SERVICE)).build());
        ScanSettings s = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        // A watch already connected to this phone (e.g. by TrailMap or Pulse) stops advertising, so list those too.
        try {
            BluetoothManager bm = (BluetoothManager) getContext().getSystemService(Context.BLUETOOTH_SERVICE);
            for (BluetoothDevice d : bm.getConnectedDevices(BluetoothProfile.GATT)) {
                if (!seen.add(d.getAddress())) continue;
                String n = null;
                try { n = d.getName(); } catch (SecurityException ignored) {}
                JSObject o = new JSObject();
                o.put("id", d.getAddress());
                o.put("name", n == null ? d.getAddress() : n);
                o.put("rssi", 0);
                o.put("connected", true);
                notifyListeners("found", o);
            }
        } catch (Exception ignored) {}
        scanner.startScan(f, s, scanCb);
        state("scanning");
        main.removeCallbacks(scanTimeout); // only the scan timer: a reconnect or voice prompt may be pending too
        main.postDelayed(scanTimeout, all ? 20000 : 12000);
        call.resolve();
    }

    private final Runnable scanTimeout = this::stopScanInternal;
    private final Runnable retryRun = () -> { if (!userStopped) open(); };

    @SuppressLint("MissingPermission")
    private void stopScanInternal() {
        main.removeCallbacks(scanTimeout);
        if (scanner != null && scanCb != null) {
            try { scanner.stopScan(scanCb); } catch (Exception ignored) {}
            state("scanstop");
        }
        scanCb = null;
    }

    /** setAlarm({hi, lo, hiText, loText, sound}) – bpm thresholds, 0 = off. */
    @PluginMethod
    public void setAlarm(PluginCall call) {
        alarm.set(call.getInt("hi", 0), call.getInt("lo", 0));
        hiText = call.getString("hiText", "");
        loText = call.getString("loText", "");
        alarmSound = Boolean.TRUE.equals(call.getBoolean("sound", true));
        call.resolve();
    }

    /** setVoice({every (minutes, 0 = off), zone (bool), bounds [Z1..Z5 lower bpm]}) */
    @PluginMethod
    public void setVoice(PluginCall call) {
        int every = call.getInt("every", 0);
        boolean zone = Boolean.TRUE.equals(call.getBoolean("zone", false));
        int[] b = new int[0];
        try {
            com.getcapacitor.JSArray a = call.getArray("bounds");
            if (a != null) { b = new int[a.length()]; for (int i = 0; i < b.length; i++) b[i] = a.getInt(i); }
        } catch (Exception ignored) {}
        synchronized (voice) { voice.set(every * 60000L, zone, b); }
        if (voice.enabled()) ttsInit();
        call.resolve();
    }

    /** setAuto({start, stop (bpm, 0 = off), delay (s)}) */
    @PluginMethod
    public void setAuto(PluginCall call) {
        synchronized (auto) { auto.set(call.getInt("start", 0), call.getInt("stop", 0), call.getInt("delay", 60) * 1000L); }
        call.resolve();
    }

    /** trainStart({t}) – the Start button: a session runs from t. No "start" event follows, the screen already knows. */
    @PluginMethod
    public void trainStart(PluginCall call) {
        synchronized (auto) { auto.begin(call.getLong("t", System.currentTimeMillis())); }
        call.resolve();
    }

    /** trainStop() – the Finish button; the screen asks whether to save. */
    @PluginMethod
    public void trainStop(PluginCall call) {
        synchronized (auto) { auto.finish(); }
        call.resolve();
    }

    /**
     * autoEvents({after}) -> {events: [...]} newer than after, oldest first:
     * {seq, type:"start", t}, {seq, type:"end", id, t, ask}, {seq, type:"answer", id, save}.
     * seq is a clock time, so it keeps rising after a restart. Answers up to `after` are forgotten.
     */
    @PluginMethod
    public void autoEvents(PluginCall call) {
        long after = call.getLong("after", 0L);
        List<JSObject> l = new ArrayList<>();
        synchronized (auto) { for (JSObject e : autoEv) if (e.optLong("seq") > after) l.add(e); }
        android.content.SharedPreferences p = HrService.prefs(getContext());
        android.content.SharedPreferences.Editor ed = p.edit();
        for (java.util.Map.Entry<String, ?> e : p.getAll().entrySet()) {
            String[] v = String.valueOf(e.getValue()).split(",");
            long seq = Long.parseLong(v[0]);
            if (seq <= after) { ed.remove(e.getKey()); continue; }
            JSObject o = new JSObject();
            o.put("seq", seq); o.put("type", "answer"); o.put("id", Long.parseLong(e.getKey().substring(1))); o.put("save", v[1].equals("1"));
            l.add(o);
        }
        ed.apply();
        java.util.Collections.sort(l, (a, b) -> Long.compare(a.optLong("seq"), b.optLong("seq")));
        JSArray a = new JSArray();
        for (JSObject e : l) a.put(e);
        JSObject r = new JSObject();
        r.put("events", a);
        call.resolve(r);
    }

    /** autoDone({id}) – answered on the screen, so the notification can go. */
    @PluginMethod
    public void autoDone(PluginCall call) {
        HrService.cancelAsk(getContext(), call.getLong("id", 0L));
        call.resolve();
    }

    /** Call with the outcome of auto.sample() / auto.tick(), while holding auto. */
    private void autoChanged(int what, long now) {
        if (what == AutoLogic.NONE) return;
        autoSeq = Math.max(autoSeq + 1, now);
        JSObject o = new JSObject();
        o.put("seq", autoSeq);
        if (what == AutoLogic.STARTED) { o.put("type", "start"); o.put("t", auto.from); }
        else {
            long dur = auto.to - auto.from;
            o.put("type", "end"); o.put("id", autoSeq); o.put("t", auto.to); o.put("ask", dur >= MIN_SESSION);
            if (dur >= MIN_SESSION) try { HrService.ask(getContext(), autoSeq, sessionText(auto.from, auto.to)); } catch (Exception ignored) {}
        }
        autoEv.add(o);
        notifyListeners("auto", new JSObject());   // the screen then asks for autoEvents
    }

    private String sessionText(long from, long to) {
        long sum = 0, n = 0, max = 0;
        synchronized (buf) { for (long[] p : buf) if (p[0] >= from && p[0] <= to && p[2] == 1 && p[1] > 0) { sum += p[1]; n++; max = Math.max(max, p[1]); } }
        long s = Math.round((to - from) / 1000.0);
        String d = s >= 3600 ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
        // over 2 h the oldest readings are gone from the buffer, so leave the average to the app
        return n == 0 || to - from > 7000000 ? d : d + " · avg " + Math.round((double) sum / n) + " · max " + max;
    }

    private final Runnable autoTick = new Runnable() {
        @Override public void run() {
            if (userStopped) return;
            long now = System.currentTimeMillis();
            synchronized (auto) { autoChanged(auto.tick(now), now); }
            main.postDelayed(this, 5000);
        }
    };

    /** speak({text}) – e.g. the "Test" button. */
    @PluginMethod
    public void speak(PluginCall call) {
        say(call.getString("text", ""));
        call.resolve();
    }

    private void ttsInit() {
        if (tts != null) return;
        tts = new android.speech.tts.TextToSpeech(getContext().getApplicationContext(), st -> {
            if (st != android.speech.tts.TextToSpeech.SUCCESS) { tts = null; return; }
            int r = tts.setLanguage(java.util.Locale.UK);
            if (r < 0) tts.setLanguage(java.util.Locale.ENGLISH);
            tts.setSpeechRate(1.05f);
            if (Build.VERSION.SDK_INT >= 21) tts.setAudioAttributes(new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
            tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { focus(false); }
                @Override @SuppressWarnings("deprecation") public void onError(String id) { focus(false); }
            });
            ttsReady = true;
            if (ttsPending != null) { String p = ttsPending; ttsPending = null; say(p); }
        });
    }

    private Object focusReq;
    /** Ducks music/podcasts while speaking, then gives the audio back. */
    @SuppressWarnings("deprecation")
    private void focus(boolean take) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusReq == null) focusReq = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();
                if (take) am.requestAudioFocus((android.media.AudioFocusRequest) focusReq);
                else am.abandonAudioFocusRequest((android.media.AudioFocusRequest) focusReq);
            } else {
                if (take) am.requestAudioFocus(null, android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                else am.abandonAudioFocus(null);
            }
        } catch (Exception ignored) {}
    }

    private void say(String text) {
        if (text == null || text.isEmpty()) return;
        if (tts == null) { ttsPending = text; ttsInit(); return; }
        if (!ttsReady) { ttsPending = text; return; }
        focus(true);
        tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "pulse" + System.currentTimeMillis());
    }

    /** orient({landscape}) – lock to landscape (either way round) or back to normal. */
    @PluginMethod
    public void orient(PluginCall call) {
        final boolean l = Boolean.TRUE.equals(call.getBoolean("landscape", false));
        final boolean p = Boolean.TRUE.equals(call.getBoolean("portrait", false));
        getActivity().runOnUiThread(() -> getActivity().setRequestedOrientation(l
            ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            : p ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
        call.resolve();
    }

    /** buzz({ms}) – short vibration, e.g. for a lap. */
    @PluginMethod
    public void buzz(PluginCall call) {
        vibrate(new long[] { 0, call.getInt("ms", 80) });
        call.resolve();
    }

    private void checkAlarm(int bpm, long now) {
        int c = alarm.sample(bpm, now);
        if (c == 0) return;
        lastNote = now; // keep the alarm text in the notification for a moment
        String msg = (c > 0 ? "▲ " + bpm + " bpm – " + hiText : "▼ " + bpm + " bpm – " + loText);
        vibrate(c > 0 ? new long[] { 0, 500, 200, 500 } : new long[] { 0, 150, 120, 150, 120, 150 });
        if (voice.enabled()) { final String w = c > 0 ? "Too high, " + bpm + ". Ease off." : "Too low, " + bpm + ". Pick it up."; main.post(() -> say(w)); }
        else if (alarmSound) beep(c > 0);
        try { HrService.update(msg); } catch (Exception ignored) {}
        JSObject o = new JSObject();
        o.put("dir", c); o.put("bpm", bpm); o.put("text", msg); o.put("t", now);
        notifyListeners("alarm", o, true);
    }

    @SuppressWarnings("deprecation")
    private void vibrate(long[] pattern) {
        try {
            android.os.Vibrator v;
            if (Build.VERSION.SDK_INT >= 31) v = ((android.os.VibratorManager) getContext().getSystemService(Context.VIBRATOR_MANAGER_SERVICE)).getDefaultVibrator();
            else v = (android.os.Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            android.os.VibrationEffect e = Build.VERSION.SDK_INT >= 26 ? android.os.VibrationEffect.createWaveform(pattern, -1) : null;
            if (Build.VERSION.SDK_INT >= 33) v.vibrate(e, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM));
            else if (Build.VERSION.SDK_INT >= 26) v.vibrate(e, new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
            else v.vibrate(pattern, -1);
        } catch (Exception ignored) {}
    }

    private void beep(boolean high) {
        try {
            final android.media.ToneGenerator tg = new android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 90);
            tg.startTone(high ? android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD : android.media.ToneGenerator.TONE_PROP_BEEP2, 700);
            main.postDelayed(tg::release, 1200);
        } catch (Exception ignored) {}
    }

    /** history({since}) -> {samples: [[t, bpm, contact], ...]} newer than since. */
    @PluginMethod
    public void history(PluginCall call) {
        long since = call.getLong("since", 0L);
        JSArray a = new JSArray();
        synchronized (buf) {
            for (long[] p : buf) if (p[0] > since) { JSArray r = new JSArray(); r.put(p[0]); r.put(p[1]); r.put(p[2] == 1); a.put(r); }
        }
        JSObject o = new JSObject();
        o.put("samples", a);
        call.resolve(o);
    }

    @PluginMethod
    public void stopScan(PluginCall call) { stopScanInternal(); call.resolve(); }

    /** connect({id, name}) – connects and keeps reconnecting until disconnect() is called. */
    @PluginMethod
    public void connect(PluginCall call) {
        String id = call.getString("id");
        if (id == null) { call.reject("No device id"); return; }
        if (!ready(call, "afterPermConnect")) return;
        stopScanInternal();
        wantedId = id;
        wantedName = call.getString("name", "");
        userStopped = false;
        retry = 0;
        lostSince = 0;
        main.removeCallbacks(retryRun);
        alarm.set(alarm.hi, alarm.lo);                       // a new session starts unarmed
        synchronized (voice) { voice.set(voice.everyMs, voice.onZone, voice.bounds); }
        synchronized (auto) { auto.reset(); autoEv.clear(); }
        main.removeCallbacks(autoTick);
        main.postDelayed(autoTick, 5000);
        if (Build.VERSION.SDK_INT >= 33 && getContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            try { getActivity().requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 4243); } catch (Exception ignored) {}
        try { HrService.update("Connecting to " + (wantedName.isEmpty() ? "watch" : wantedName) + "…"); HrService.start(getContext()); } catch (Exception ignored) {}
        open();
        call.resolve();
    }

    @SuppressLint("MissingPermission")
    private void open() {
        closeGatt();
        if (userStopped || wantedId == null) return;
        BluetoothAdapter a = adapter();
        if (a == null || !a.isEnabled()) { state("btoff"); scheduleRetry(); return; }
        BluetoothDevice d = a.getRemoteDevice(wantedId);
        state("connecting");
        gatt = Build.VERSION.SDK_INT >= 23
            ? d.connectGatt(getContext(), false, cb, BluetoothDevice.TRANSPORT_LE)
            : d.connectGatt(getContext(), false, cb);
    }

    private void scheduleRetry() {
        if (userStopped) return;
        long now = System.currentTimeMillis();
        if (lostSince == 0) lostSince = now;
        final boolean pulse; synchronized (auto) { pulse = auto.enabled; }
        if (pulse && now - lostSince > GIVE_UP) { giveUp(); return; }
        long wait = Math.min(30000, 2000L * (1 + retry++));
        main.removeCallbacks(retryRun); // never more than one reconnect pending
        main.postDelayed(retryRun, wait);
    }

    /** The watch stopped broadcasting long ago: end the search, the notification and the battery use. */
    private void giveUp() {
        userStopped = true;
        main.removeCallbacksAndMessages(null);
        stopScanInternal();
        closeGatt();
        try { HrService.stop(getContext()); } catch (Exception ignored) {}
        state("off");
    }

    @SuppressLint("MissingPermission")
    private void closeGatt() {
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
    }

    @Override
    public void load() {
        HrService.onAnswer = () -> notifyListeners("auto", new JSObject());
        // "Stop" in the notification: disconnect and tell the screen
        HrService.onStop = () -> main.post(() -> {
            userStopped = true;
            main.removeCallbacksAndMessages(null);
            stopScanInternal();
            closeGatt();
            state("off");
        });
    }

    @PluginMethod
    public void disconnect(PluginCall call) {
        userStopped = true;
        main.removeCallbacksAndMessages(null);
        stopScanInternal();
        closeGatt();
        try { HrService.stop(getContext()); } catch (Exception ignored) {}
        state("off");
        call.resolve();
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (g != gatt) return;
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                main.post(() -> { closeGatt(); if (!userStopped) { state("lost"); scheduleRetry(); } });
            }
        }

        @SuppressLint("MissingPermission")
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (g != gatt) return;
            if (status != BluetoothGatt.GATT_SUCCESS) { // flaky first connect: start over
                main.post(() -> { if (g == gatt) { closeGatt(); if (!userStopped) { state("lost"); scheduleRetry(); } } });
                return;
            }
            BluetoothGattService s = g.getService(HR_SERVICE);
            BluetoothGattCharacteristic c = s == null ? null : s.getCharacteristic(HR_MEASUREMENT);
            if (c == null) {
                main.post(() -> { if (g == gatt) { closeGatt(); if (!userStopped) { state("noservice"); retry = Math.max(retry, 14); scheduleRetry(); } } });
                return;
            }
            g.setCharacteristicNotification(c, true);
            BluetoothGattDescriptor d = c.getDescriptor(CCCD);
            if (d != null) {
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                } else {
                    d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    g.writeDescriptor(d);
                }
            }
            retry = 0;   // only now: a device without heart rate must not be retried every 2 s
            state("connected");
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { handle(v); }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33) handle(c.getValue());
        }
    };

    /** Parses a Heart Rate Measurement: flags bit0 = 16-bit value, bits1-2 = sensor contact. */
    private void handle(byte[] v) {
        if (v == null || v.length < 2) return;
        int flags = v[0] & 0xff;
        int bpm = (flags & 1) != 0 && v.length >= 3 ? ((v[1] & 0xff) | ((v[2] & 0xff) << 8)) : (v[1] & 0xff);
        boolean contact = (flags & 0x06) != 0x04; // 0b10 = supported but no contact
        long now = System.currentTimeMillis();
        synchronized (buf) {
            buf.addLast(new long[] { now, bpm, contact ? 1 : 0 });
            while (!buf.isEmpty() && now - buf.peekFirst()[0] > 7200000) buf.removeFirst();
        }
        lostSince = 0;
        if (contact && bpm > 0) {   // 0 = the watch has no reading yet
            checkAlarm(bpm, now);
            final String spoken; synchronized (voice) { spoken = voice.sample(bpm, now); }
            if (spoken != null) main.post(() -> say(spoken));
            synchronized (auto) { autoChanged(auto.sample(bpm, now), now); }
        }
        if (now - lastNote > 2000) {
            lastNote = now;
            int h = alarm.holding(now);
            String t = (h > 0 ? "▲ " : h < 0 ? "▼ " : "♥ ") + bpm + " bpm" + (h > 0 ? " – " + hiText : h < 0 ? " – " + loText : "") + (contact ? "" : " (no skin contact)");
            synchronized (auto) { if (auto.enabled && !auto.active && auto.start > 0) t += " · training starts above " + auto.start; }
            try { HrService.update(t); } catch (Exception ignored) {}
        }
        JSObject o = new JSObject();
        o.put("bpm", bpm);
        o.put("contact", contact);
        o.put("t", now);
        notifyListeners("hr", o);
    }

    @Override
    protected void handleOnDestroy() {
        try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Exception ignored) {}
        tts = null; ttsReady = false;
        userStopped = true;
        main.removeCallbacksAndMessages(null);
        stopScanInternal();
        closeGatt();
        try { HrService.stop(getContext()); } catch (Exception ignored) {}
    }
}
