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
    /** Last 30 min of samples {t, bpm, contact}, so the screen can catch up after being in the background. */
    private static final ArrayDeque<long[]> buf = new ArrayDeque<>();
    private long lastNote = 0;
    // zone alarm (evaluated here so it also works with the screen off)
    private final AlarmLogic alarm = new AlarmLogic();
    private String hiText = "", loText = "";
    private boolean alarmSound = true;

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
        main.removeCallbacksAndMessages(null);
        main.postDelayed(this::stopScanInternal, all ? 20000 : 12000);
        call.resolve();
    }

    @SuppressLint("MissingPermission")
    private void stopScanInternal() {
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
        if (alarmSound) beep(c > 0);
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
        long wait = Math.min(30000, 2000L * (1 + retry++));
        main.postDelayed(() -> { if (!userStopped) open(); }, wait);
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
                retry = 0;
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                main.post(() -> { closeGatt(); if (!userStopped) { state("lost"); scheduleRetry(); } });
            }
        }

        @SuppressLint("MissingPermission")
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService s = g.getService(HR_SERVICE);
            BluetoothGattCharacteristic c = s == null ? null : s.getCharacteristic(HR_MEASUREMENT);
            if (c == null) { state("noservice"); g.disconnect(); return; }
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
            while (!buf.isEmpty() && now - buf.peekFirst()[0] > 1800000) buf.removeFirst();
        }
        if (contact) checkAlarm(bpm, now);
        if (now - lastNote > 2000) {
            lastNote = now;
            int h = alarm.holding(now);
            String t = (h > 0 ? "▲ " : h < 0 ? "▼ " : "♥ ") + bpm + " bpm" + (h > 0 ? " – " + hiText : h < 0 ? " – " + loText : "") + (contact ? "" : " (no skin contact)");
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
        userStopped = true;
        main.removeCallbacksAndMessages(null);
        stopScanInternal();
        closeGatt();
        try { HrService.stop(getContext()); } catch (Exception ignored) {}
    }
}
