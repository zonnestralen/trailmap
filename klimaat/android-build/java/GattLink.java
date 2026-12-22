package io.github.zonnestralen.klimaat;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** A Bluetooth connection to one sensor, used from a background thread: every call waits for its answer. */
@SuppressLint("MissingPermission")
@SuppressWarnings("deprecation") // the older write calls work on every Android version
class GattLink implements SensorLog.Link {
    private static final UUID NOTIFY = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d2b10");
    private static final UUID WRITE = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d2b11");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final byte[] LOST = new byte[0];

    private final LinkedBlockingQueue<byte[]> in = new LinkedBlockingQueue<>();
    private final Semaphore step = new Semaphore(0);
    private volatile boolean ok, lost, wantMtu;
    /** Android's own number for what went wrong; shown to the user, since it tells the causes apart. */
    private volatile int code;
    private volatile BluetoothGatt gatt;
    private BluetoothGattCharacteristic write;

    void open(Context c, BluetoothDevice d, boolean bigPackets) throws IOException {
        // Some phones only connect reliably when asked from the main thread
        java.util.concurrent.CountDownLatch asked = new java.util.concurrent.CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            try { gatt = d.connectGatt(c, false, cb, BluetoothDevice.TRANSPORT_LE); } catch (RuntimeException ignored) { }
            asked.countDown();
        });
        try { if (!asked.await(5, TimeUnit.SECONDS)) throw new IOException("the phone is busy"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("stopped"); }
        if (gatt == null) throw new IOException("the phone could not start a connection");
        await(20000, "no connection");
        rest(300); // the sensor needs a moment before it answers
        wantMtu = bigPackets;
        if (bigPackets && gatt.requestMtu(247)) try { await(4000, ""); } catch (IOException e) { if (lost) throw e; } // optional
        wantMtu = false;
        step.drainPermits();
        if (!gatt.discoverServices()) throw new IOException("could not look inside the sensor");
        await(15000, "could not look inside the sensor");
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        BluetoothGattCharacteristic read = find(NOTIFY);
        write = find(WRITE);
        if (read == null || write == null) throw new IOException("this sensor model has no history the app can read");
        gatt.setCharacteristicNotification(read, true);
        BluetoothGattDescriptor n = read.getDescriptor(CCCD);
        if (n != null) {
            n.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            step.drainPermits();
            if (!gatt.writeDescriptor(n)) throw new IOException("the sensor refused");
            await(5000, "the sensor refused");
        }
        rest(300);
    }

    private static void rest(long ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("stopped"); }
    }

    private BluetoothGattCharacteristic find(UUID u) {
        for (BluetoothGattService s : gatt.getServices()) if (s.getCharacteristic(u) != null) return s.getCharacteristic(u);
        return null;
    }

    private void await(long ms, String why) throws IOException {
        try {
            boolean answered = step.tryAcquire(ms, TimeUnit.MILLISECONDS);
            if (!answered || !ok || lost) throw new IOException((why.isEmpty() ? "connection lost" : why) + (answered || lost ? " (code " + code + ")" : " (no answer)"));
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("stopped"); }
    }

    @Override public void send(byte[] b) throws IOException {
        if (lost) throw new IOException("connection lost (code " + code + ")");
        write.setWriteType((write.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        write.setValue(b);
        step.drainPermits();
        if (!gatt.writeCharacteristic(write)) throw new IOException("the sensor refused");
        await(5000, "the sensor refused");
    }

    @Override public byte[] next(long ms) throws IOException {
        try {
            byte[] b = in.poll(ms, TimeUnit.MILLISECONDS);
            if (b == LOST) throw new IOException("connection lost (code " + code + ")");
            return b;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("stopped"); }
    }

    void close() {
        if (gatt == null) return;
        try { gatt.disconnect(); } catch (Exception ignored) { }
        try { gatt.close(); } catch (Exception ignored) { }
        gatt = null;
    }

    private void done(int status) { code = status; ok = status == BluetoothGatt.GATT_SUCCESS; step.release(); }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) { done(status); return; }
            code = status;
            lost = true;
            in.add(LOST);
            ok = false;
            step.release();
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) { if (wantMtu) done(BluetoothGatt.GATT_SUCCESS); }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) { done(status); }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) { done(status); }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { done(status); }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { in.add(v.clone()); }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33 && c.getValue() != null) in.add(c.getValue().clone());
        }
    };
}
