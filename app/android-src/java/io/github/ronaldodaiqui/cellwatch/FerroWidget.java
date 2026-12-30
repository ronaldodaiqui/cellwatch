package io.github.ronaldodaiqui.cellwatch;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.util.ArrayMap;
import android.util.SizeF;
import android.view.View;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.widget.RemoteViews;

import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Home-screen widget: shows the last reading; tap to read the battery now. Refreshes itself about every 15 minutes. */
public class FerroWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "io.github.ronaldodaiqui.cellwatch.WIDGET_REFRESH";
    private static final String WORK_NOW = "ferro-widget-now", WORK_PERIODIC = "ferro-widget-periodic";

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        render(c, m, ids);
        schedulePeriodic(c);
    }

    @Override public void onEnabled(Context c) { schedulePeriodic(c); }

    @Override public void onDisabled(Context c) { WorkManager.getInstance(c).cancelUniqueWork(WORK_PERIODIC); }

    @Override public void onReceive(Context c, Intent intent) {
        if (ACTION_REFRESH.equals(intent.getAction())) {
            refreshNow(c);
            return;
        }
        super.onReceive(c, intent);
    }

    /** One read. Repeated taps while a read is pending or running don't start another. */
    static void refreshNow(Context c) {
        WidgetStore.setStatus(c, "Reading…");
        updateAll(c);
        WorkManager.getInstance(c).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP,
                new OneTimeWorkRequest.Builder(ReadWorker.class).build());
    }

    static void schedulePeriodic(Context c) {
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(ReadWorker.class, 15, TimeUnit.MINUTES).build());
    }

    static void updateAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, FerroWidget.class));
        if (ids != null && ids.length > 0) render(c, m, ids);
    }

    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle opts) {
        render(c, m, new int[]{id});
    }

    private static final int FULL = 0, WIDE = 1, TALL = 2, SMALL = 3;
    // The app's dark palette.
    private static final int MUTED = 0xFF91A19B, AMBER = 0xFFE6B44A, TEAL = 0xFF4CC2BB, GREEN = 0xFF56C98A, RED = 0xFFF07064;

    /** Everything the layouts show, worked out once. */
    private static final class Data {
        String whole, dec, va, detail, time, timeLong;
        boolean failed, have;
        int timeColor, ringColor, icon;
        float frac;
    }

    private static Data data(Context c) {
        SharedPreferences p = WidgetStore.prefs(c);
        Data d = new Data();
        long t = p.getLong("t", 0);
        d.have = t != 0;
        float soc = p.getFloat("soc", -1);
        int socInt = p.getInt("soc_int", -1);
        float v = p.getFloat("v", 0), a = p.getFloat("a", 0);
        boolean hasTemp = p.contains("temp");
        float tempC = p.getFloat("temp", 0);
        String status = p.getString("status", "");
        // A "Reading…" that never finished (process killed) shouldn't stick around.
        if ("Reading…".equals(status) && System.currentTimeMillis() - p.getLong("status_t", 0) > 60_000) status = "";
        boolean reading = "Reading…".equals(status);
        d.failed = !reading && !status.isEmpty();

        float pct = soc >= 0 ? soc : socInt;
        if (!d.have) { d.whole = "--"; d.dec = ""; }
        else if (soc >= 0) {
            String s = String.format(Locale.US, "%.2f", soc);
            int dot = s.indexOf('.');
            d.whole = s.substring(0, dot); d.dec = s.substring(dot);
        } else { d.whole = String.valueOf(socInt); d.dec = ""; }
        d.frac = d.have ? Math.max(0f, Math.min(1f, pct / 100f)) : 0f;

        boolean charging = a >= 0.1, draining = a <= -0.1;
        d.icon = !d.have ? R.drawable.ferro_w_idle : charging ? R.drawable.ferro_w_charge : draining ? R.drawable.ferro_w_drain : R.drawable.ferro_w_idle;
        d.ringColor = !d.have ? MUTED : charging ? GREEN : pct <= 15 ? RED : pct <= 30 ? AMBER : TEAL;

        String amps = String.format(Locale.US, "%s%.1f A", a >= 0.05 ? "+" : "", a);
        String volts = String.format(Locale.US, "%.2f V", v);
        // The tall 1x2 shows amps and temperature (°F, like the app).
        String temp = hasTemp ? Math.round(tempC * 9f / 5f + 32f) + " °F" : "-- °F";
        d.va = d.have ? amps + "\n" + temp : "";
        d.detail = d.have ? amps + " · " + volts : shortStatus(status, true);

        String clock = d.have ? (DateUtils.isToday(t) ? DateFormat.getTimeFormat(c).format(t) : DateFormat.format("MMM d", t).toString()) : "";
        if (reading) { d.time = "reading…"; d.timeColor = TEAL; }
        else if (!d.have) { d.time = d.failed ? shortStatus(status, false) : "tap to read"; d.timeColor = d.failed ? AMBER : MUTED; }
        else { d.time = (d.failed ? "! " : "") + clock; d.timeColor = d.failed ? AMBER : MUTED; }
        d.timeLong = d.have && d.failed ? shortStatus(status, false) + " · " + clock : d.time;
        return d;
    }

    private static String shortStatus(String s, boolean forDetail) {
        if (s.startsWith("Open Ferro")) return forDetail ? "Open Ferro and connect once" : "open app";
        if (s.startsWith("Bluetooth is off")) return forDetail ? "Bluetooth is off" : "BT off";
        if (s.isEmpty()) return forDetail ? "Tap to read the battery" : "tap to read";
        return forDetail ? "Couldn't reach the battery" : "no signal";
    }

    /** The charge ring as an alpha mask (tinted per state by the ImageView): faint full track, solid arc for the charge. */
    private static Bitmap ringMask(float frac) {
        int px = 288;
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ALPHA_8);
        Canvas cv = new Canvas(b);
        float sw = px * 0.085f, inset = sw / 2f + 2f;
        RectF r = new RectF(inset, inset, px - inset, px - inset);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(sw);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0x2E000000);
        cv.drawOval(r, paint);
        if (frac > 0f) {
            paint.setColor(0xFF000000);
            cv.drawArc(r, -90f, Math.max(3f, 360f * frac), false, paint);
        }
        return b;
    }

    private static RemoteViews build(Context c, Data d, Bitmap ring, int kind, PendingIntent refreshPi, PendingIntent openPi) {
        int layout = kind == FULL ? R.layout.ferro_widget : kind == WIDE ? R.layout.ferro_widget_wide : R.layout.ferro_widget_small;
        RemoteViews rv = new RemoteViews(c.getPackageName(), layout);
        rv.setOnClickPendingIntent(R.id.w_root, refreshPi);
        rv.setImageViewBitmap(R.id.w_ring, ring);
        rv.setInt(R.id.w_ring, "setColorFilter", d.ringColor);
        rv.setTextViewText(R.id.w_soc, d.whole);
        rv.setTextViewText(R.id.w_time, kind == FULL || kind == WIDE ? d.timeLong : d.time);
        rv.setTextColor(R.id.w_time, d.timeColor);
        if (kind == FULL || kind == WIDE) {
            rv.setTextViewText(R.id.w_dec, d.dec);
            rv.setTextViewText(R.id.w_detail, d.detail);
            rv.setImageViewResource(R.id.w_icon, d.icon);
            rv.setInt(R.id.w_icon, "setColorFilter", d.ringColor);
            if (kind == FULL) rv.setOnClickPendingIntent(R.id.w_open, openPi);
        } else {
            rv.setTextViewText(R.id.w_dec, d.have ? d.dec + "%" : "");
            if (kind == TALL && d.have) {
                rv.setTextViewText(R.id.w_detail, d.va);
                rv.setViewVisibility(R.id.w_detail, View.VISIBLE);
            }
        }
        return rv;
    }

    /** Before Android 12 the launcher only reports the size; pick the layout from it. */
    private static int kindFor(AppWidgetManager m, int id) {
        Bundle o = m.getAppWidgetOptions(id);
        int w = o == null ? 110 : o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110);
        int h = o == null ? 40 : o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 40);
        boolean wide = w >= 100, tall = h >= 100;
        return wide && tall ? FULL : wide ? WIDE : tall ? TALL : SMALL;
    }

    private static void render(Context c, AppWidgetManager m, int[] ids) {
        Data d = data(c);
        Bitmap ring = ringMask(d.frac);
        Intent refresh = new Intent(c, FerroWidget.class).setAction(ACTION_REFRESH);
        PendingIntent refreshPi = PendingIntent.getBroadcast(c, 0, refresh, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // Remember which widgets are on the home screen, so WidgetOpenActivity can tell placing from long-press "settings".
        java.util.Set<String> known = new java.util.HashSet<>();
        for (int k : m.getAppWidgetIds(new ComponentName(c, FerroWidget.class))) known.add(String.valueOf(k));
        for (int k : ids) known.add(String.valueOf(k));
        WidgetStore.prefs(c).edit().putStringSet("known_ids", known).apply();

        for (int id : ids) {
            RemoteViews rv;
            if (Build.VERSION.SDK_INT >= 31) {
                // Android 12+: hand over every size; the launcher switches as the widget is resized.
                Map<SizeF, RemoteViews> sized = new ArrayMap<>();
                sized.put(new SizeF(40f, 40f), build(c, d, ring, SMALL, refreshPi, openPi));
                sized.put(new SizeF(40f, 100f), build(c, d, ring, TALL, refreshPi, openPi));
                sized.put(new SizeF(100f, 40f), build(c, d, ring, WIDE, refreshPi, openPi));
                sized.put(new SizeF(100f, 100f), build(c, d, ring, FULL, refreshPi, openPi));
                rv = new RemoteViews(sized);
            } else {
                rv = build(c, d, ring, kindFor(m, id), refreshPi, openPi);
            }
            m.updateAppWidget(id, rv);
        }
    }
}
