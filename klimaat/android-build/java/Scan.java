package io.github.zonnestralen.klimaat;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Listens for sensor adverts and hands them to the Engine. */
@SuppressLint("MissingPermission")
class Scan {
    interface Listener { void heard(String roomId); void failed(String why); }

    /** The sensors as last heard. Connecting needs this object: it knows the kind of address, which the text form doesn't. */
    private static final Map<String, BluetoothDevice> devices = new ConcurrentHashMap<>();
    private static final Map<String, Long> heardAt = new ConcurrentHashMap<>();

    static BluetoothDevice device(String id, long since) {
        Long t = heardAt.get(id);
        return t == null || t < since ? null : devices.get(id);
    }

    static void saw(BluetoothDevice d, long now) { devices.put(d.getAddress(), d); heardAt.put(d.getAddress(), now); }

    private final Context c;
    private final Listener l;
    private BluetoothLeScanner scanner;

    Scan(Context c, Listener l) { this.c = c.getApplicationContext(); this.l = l; }

    static String[] permissions() {
        return Build.VERSION.SDK_INT >= 31
            ? new String[] { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT }
            : new String[] { Manifest.permission.ACCESS_FINE_LOCATION };
    }

    /** Why scanning can't work right now, or null. */
    static String problem(Context c) {
        for (String p : permissions()) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return "permission";
        BluetoothManager m = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter a = m == null ? null : m.getAdapter();
        if (a == null) return "none";
        return a.isEnabled() ? null : "off";
    }

    /** onlyRooms: filter on the known sensors, which Android requires for a scan with the screen off. */
    String start(boolean onlyRooms) {
        String p = problem(c);
        if (p != null) return p;
        scanner = ((BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter().getBluetoothLeScanner();
        if (scanner == null) return "off";
        List<ScanFilter> f = new ArrayList<>();
        if (onlyRooms) {
            JSONArray a = Engine.sensors(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.optJSONObject(i);
                f.add(new ScanFilter.Builder().setDeviceAddress(s.optString("id")).build());
                // The name as well: some phones only match an address filter on one address type.
                if (!s.optString("ble").isEmpty()) f.add(new ScanFilter.Builder().setDeviceName(s.optString("ble")).build());
            }
        }
        try {
            scanner.startScan(f, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
            return null;
        } catch (Exception e) { return "failed"; }
    }

    void stop() {
        try { if (scanner != null) scanner.stopScan(cb); } catch (Exception ignored) { }
        scanner = null;
    }

    private final ScanCallback cb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            if (r.getScanRecord() == null) return;
            String name = r.getScanRecord().getDeviceName();
            if (name == null) try { name = r.getDevice().getName(); } catch (SecurityException ignored) { }
            String id = Engine.advert(c, r.getDevice().getAddress(), name, r.getScanRecord().getBytes(), r.getRssi(), System.currentTimeMillis());
            if (id != null || Thermo.isThermoPro(name)) saw(r.getDevice(), System.currentTimeMillis());
            if (id != null || Thermo.isThermoPro(name)) l.heard(id);
        }
        @Override public void onScanFailed(int code) { l.failed("failed " + code); }
    };
}
