package io.github.ronaldodaiqui.cellwatch;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.atomic.AtomicBoolean;

/** Background job behind the widget: one battery read, then update the widget. Never retries on its own. */
public class ReadWorker extends Worker {
    private static final AtomicBoolean busy = new AtomicBoolean(false);
    /** While the app is connected it keeps the widget fresh itself, so the widget leaves the battery alone. */
    static final long APP_FRESH_MS = 45_000;

    public ReadWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    @NonNull @Override
    public Result doWork() {
        Context c = getApplicationContext();
        if (!busy.compareAndSet(false, true)) return Result.success();
        try {
            SharedPreferences p = WidgetStore.prefs(c);
            String address = p.getString("device_id", null);
            if (address == null || p.getString("svc", null) == null) {
                WidgetStore.setStatus(c, "Open Ferro and connect once");
                return Result.success();
            }
            if (System.currentTimeMillis() - p.getLong("app_beat", 0) < APP_FRESH_MS) {
                WidgetStore.setStatus(c, "");
                return Result.success();
            }
            if (Build.VERSION.SDK_INT >= 31 && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                WidgetStore.setStatus(c, "Open Ferro to allow Bluetooth");
                return Result.success();
            }
            BleReader.Config cfg = new BleReader.Config();
            cfg.address = address;
            cfg.proto = p.getString("proto", "pace");
            cfg.svc = p.getString("svc", null);
            cfg.tx = p.getString("tx", null);
            cfg.rx = p.getString("rx", "").split(",");
            cfg.txNoResponse = p.getBoolean("tx_nr", true);
            cfg.flip = p.getBoolean("flip", false);
            long t0 = System.currentTimeMillis();
            try {
                BleReader.Reading r = BleReader.read(c, cfg);
                WidgetStore.saveReading(c, r.socPrecise, r.socInt, r.volts, r.amps, r.tempC, "widget");
                WidgetStore.setStatus(c, "");
                WidgetStore.log(c, String.format(java.util.Locale.US, "read ok in %d ms: %d%% %.2f V %.2f A", System.currentTimeMillis() - t0, r.socInt, r.volts, r.amps));
            } catch (SecurityException e) {
                WidgetStore.setStatus(c, "Open Ferro to allow Bluetooth");
                WidgetStore.log(c, "permission: " + e.getMessage());
            } catch (Exception e) {
                WidgetStore.setStatus(c, e.getMessage() == null ? "Couldn't read the battery" : e.getMessage());
                WidgetStore.log(c, "read failed after " + (System.currentTimeMillis() - t0) + " ms: " + e.getMessage());
            }
            return Result.success();
        } finally {
            busy.set(false);
            FerroWidget.updateAll(c);
        }
    }
}
