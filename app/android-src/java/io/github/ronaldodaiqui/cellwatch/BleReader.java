package io.github.ronaldodaiqui.cellwatch;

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
import android.content.Context;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One read of the battery: connect, subscribe, send the same read-only request the app sends,
 * wait for the live block, then always disconnect and close. No retries; every wait has a limit.
 */
final class BleReader {

    static final class Reading {
        double socPrecise = -1, volts, amps;
        double tempC = Double.NaN;   // hottest battery sensor; NaN when none reported
        int socInt;
    }

    static final class Config {
        String address, proto, svc, tx;
        String[] rx;
        boolean txNoResponse, flip;
    }

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Object lock = new Object();
    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private volatile boolean dropped;
    private final CountDownLatch connected = new CountDownLatch(1);
    private final CountDownLatch discovered = new CountDownLatch(1);
    private volatile CountDownLatch descriptorDone = new CountDownLatch(1);
    private volatile CountDownLatch dataArrived = new CountDownLatch(1);

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) connected.countDown();
            else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                dropped = true;
                connected.countDown(); discovered.countDown(); descriptorDone.countDown(); dataArrived.countDown();
            }
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) { discovered.countDown(); }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) { descriptorDone.countDown(); }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v == null) return;
            synchronized (lock) { buf.write(v, 0, v.length); }
            dataArrived.countDown();
        }
    };

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    static Reading read(Context ctx, Config cfg) throws Exception {
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) throw new Exception("Bluetooth is off");
        BluetoothDevice dev = adapter.getRemoteDevice(cfg.address);
        BleReader r = new BleReader();
        BluetoothGatt gatt = Build.VERSION.SDK_INT >= 23
                ? dev.connectGatt(ctx.getApplicationContext(), false, r.callback, BluetoothDevice.TRANSPORT_LE)
                : dev.connectGatt(ctx.getApplicationContext(), false, r.callback);
        if (gatt == null) throw new Exception("Couldn't start a connection");
        try {
            if (!r.connected.await(12, TimeUnit.SECONDS) || r.dropped) throw new Exception("Out of range or busy");
            if (!gatt.discoverServices()) throw new Exception("Couldn't read the battery's services");
            if (!r.discovered.await(8, TimeUnit.SECONDS) || r.dropped) throw new Exception("Battery didn't list its services");
            BluetoothGattService svc = gatt.getService(UUID.fromString(cfg.svc));
            if (svc == null) throw new Exception("Battery service not found");
            for (String rx : cfg.rx) {
                BluetoothGattCharacteristic ch = svc.getCharacteristic(UUID.fromString(rx));
                if (ch == null) continue;
                gatt.setCharacteristicNotification(ch, true);
                BluetoothGattDescriptor d = ch.getDescriptor(CCCD);
                if (d == null) continue;
                boolean indicate = (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0;
                d.setValue(indicate ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                r.descriptorDone = new CountDownLatch(1);
                if (gatt.writeDescriptor(d)) r.descriptorDone.await(4, TimeUnit.SECONDS);
                if (r.dropped) throw new Exception("Battery disconnected");
            }
            BluetoothGattCharacteristic tx = svc.getCharacteristic(UUID.fromString(cfg.tx));
            if (tx == null) throw new Exception("Battery write channel not found");
            tx.setWriteType(cfg.txNoResponse ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            boolean shanmu = "shanmu".equals(cfg.proto);
            byte[] req = shanmu ? request(0x0000, 0x35, true) : request(0x0000, 0x3b, false);
            int wantLen = (shanmu ? 0x35 : 0x3b) * 2;
            long deadline = System.currentTimeMillis() + 5000;
            for (int attempt = 0; attempt < 2; attempt++) {
                tx.setValue(req);
                gatt.writeCharacteristic(tx);
                long until = Math.min(deadline, System.currentTimeMillis() + (attempt == 0 ? 2000 : 3000));
                while (System.currentTimeMillis() < until && !r.dropped) {
                    int[] regs = r.findFrame(wantLen);
                    if (regs != null) return decode(regs, shanmu, cfg.flip);
                    r.dataArrived = new CountDownLatch(1);
                    r.dataArrived.await(200, TimeUnit.MILLISECONDS);
                }
                if (r.dropped) throw new Exception("Battery disconnected");
            }
            throw new Exception("No reply from the battery");
        } finally {
            try { gatt.disconnect(); } catch (Exception ignored) {}
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            try { gatt.close(); } catch (Exception ignored) {}
        }
    }

    /** Modbus read-holding-registers request, with the A5 A5 prefix the Shanmu BMS expects. */
    static byte[] request(int addr, int count, boolean prefix) {
        byte[] f = {0x01, 0x03, (byte) (addr >> 8), (byte) addr, (byte) (count >> 8), (byte) count};
        int c = crc16(f, 0, f.length);
        int off = prefix ? 2 : 0;
        byte[] out = new byte[off + 8];
        if (prefix) { out[0] = (byte) 0xA5; out[1] = (byte) 0xA5; }
        System.arraycopy(f, 0, out, off, 6);
        out[off + 6] = (byte) c; out[off + 7] = (byte) (c >> 8);
        return out;
    }

    static int crc16(byte[] b, int from, int to) {
        int c = 0xFFFF;
        for (int i = from; i < to; i++) {
            c ^= (b[i] & 0xFF);
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (c >>> 1) ^ 0xA001 : c >>> 1;
        }
        return c;
    }

    /** Looks for "01 03 <len> <data> <crc>" in what has arrived so far. */
    private int[] findFrame(int wantLen) {
        byte[] b;
        synchronized (lock) { b = buf.toByteArray(); }
        for (int i = 0; i + 3 <= b.length; i++) {
            if (b[i] != 0x01 || b[i + 1] != 0x03 || (b[i + 2] & 0xFF) != wantLen) continue;
            int total = wantLen + 5;
            if (i + total > b.length) return null;
            int c = crc16(b, i, i + total - 2);
            boolean ok = (b[i + total - 2] & 0xFF) == (c & 0xFF) && (b[i + total - 1] & 0xFF) == (c >> 8);
            if (!ok && i >= 2 && (b[i - 2] & 0xFF) == 0xA5 && (b[i - 1] & 0xFF) == 0xA5) {
                int c2 = crc16(b, i - 2, i + total - 2);
                ok = (b[i + total - 2] & 0xFF) == (c2 & 0xFF) && (b[i + total - 1] & 0xFF) == (c2 >> 8);
            }
            if (!ok) continue;
            int[] regs = new int[wantLen / 2];
            for (int k = 0; k < regs.length; k++) regs[k] = ((b[i + 3 + 2 * k] & 0xFF) << 8) | (b[i + 4 + 2 * k] & 0xFF);
            return regs;
        }
        return null;
    }

    /** Same field mapping as the app (see PROTOCOL.md). */
    static Reading decode(int[] r, boolean shanmu, boolean flip) {
        Reading out = new Reading();
        if (shanmu) {
            out.amps = ((r[0] << 16) | r[1]) / 100.0;
            out.volts = (r[2] * 65536.0 + r[3]) / 100.0;
            out.socInt = r[4];
            out.tempC = hottest(r, 40, 41, false);
        } else {
            out.amps = (short) r[0] / 100.0;
            out.volts = r[1] / 100.0;
            out.socInt = r[2];
            double rem = r[4] / 100.0, full = r[5] / 100.0;
            if (full > 0 && full < 5000 && rem <= full * 1.05) out.socPrecise = Math.min(100.0, rem / full * 100.0);
            out.tempC = hottest(r, 46, 47, true);
        }
        if (flip) out.amps = -out.amps;
        return out;
    }

    /** Same as the app's Battery screen: the hottest of the battery's temperature sensors (MOSFET not included). */
    private static double hottest(int[] r, int countReg, int first, boolean pace) {
        if (countReg >= r.length) return Double.NaN;
        int n = Math.min(r[countReg], 10);
        double best = Double.NaN;
        for (int i = 0; i < n && first + i < r.length; i++) {
            int x = r[first + i];
            if (x == 0xFFFF) continue;
            double c = pace ? (short) x / 10.0 : (x - 2730) / 10.0;
            if (c < -40 || c > 120) continue;
            if (Double.isNaN(best) || c > best) best = c;
        }
        return best;
    }
}
