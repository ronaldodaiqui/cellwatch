package io.github.ronaldodaiqui.cellwatch;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
    private static final int GREY = 0xFF91A19B, AMBER = 0xFFE0A64B;

    /** Everything the layouts show, worked out once. */
    private static final class Data {
        String whole, dec, detail, line, v, a, time;
        boolean failed;
        int timeColor;
    }

    private static Data data(Context c) {
        SharedPreferences p = WidgetStore.prefs(c);
        Data d = new Data();
        long t = p.getLong("t", 0);
        float soc = p.getFloat("soc", -1);
        int socInt = p.getInt("soc_int", -1);
        float v = p.getFloat("v", 0), a = p.getFloat("a", 0);
        String status = p.getString("status", "");
        // A "Reading…" that never finished (process killed) shouldn't stick around.
        if ("Reading…".equals(status) && System.currentTimeMillis() - p.getLong("status_t", 0) > 60_000) status = "";
        boolean reading = "Reading…".equals(status);
        d.failed = !reading && !status.isEmpty();

        if (t == 0) { d.whole = "--"; d.dec = ""; }
        else if (soc >= 0) {
            String s = String.format(Locale.US, "%.2f", soc);
            int dot = s.indexOf('.');
            d.whole = s.substring(0, dot); d.dec = s.substring(dot);
        } else { d.whole = String.valueOf(socInt); d.dec = ""; }

        d.v = t == 0 ? "" : String.format(Locale.US, "%.2f V", v);
        d.a = t == 0 ? "" : String.format(Locale.US, "%s%.1f A", a > 0.05 ? "+" : "", a);
        d.detail = t == 0 ? "No reading yet" : d.v + " · " + d.a
                + (Math.abs(a) < 0.1 ? " · idle" : a > 0 ? " · charging" : " · discharging");

        String when;
        if (t == 0) when = "";
        else if (DateUtils.isToday(t)) when = DateFormat.getTimeFormat(c).format(t);
        else when = DateFormat.format("MMM d", t) + " " + DateFormat.getTimeFormat(c).format(t);
        if (reading) d.line = "Reading…";
        else if (d.failed) d.line = status + (t == 0 ? "" : " · showing " + when);
        else d.line = t == 0 ? "Tap to read" : "At " + when + " · tap to refresh";

        // Small sizes: just the time of the reading shown, amber when the last try couldn't reach the battery.
        String shortWhen = t == 0 ? "" : DateUtils.isToday(t) ? DateFormat.getTimeFormat(c).format(t) : DateFormat.format("MMM d", t).toString();
        if (reading) d.time = "reading…";
        else if (t == 0) d.time = d.failed ? shortStatus(status) : "tap to read";
        else d.time = (d.failed ? "! " : "") + shortWhen;
        d.timeColor = d.failed ? AMBER : GREY;
        return d;
    }

    private static String shortStatus(String s) {
        if (s.startsWith("Open Ferro")) return "open app";
        if (s.startsWith("Bluetooth is off")) return "BT off";
        return "no signal";
    }

    private static RemoteViews build(Context c, Data d, int kind, PendingIntent refreshPi, PendingIntent openPi) {
        int layout = kind == FULL ? R.layout.ferro_widget : kind == WIDE ? R.layout.ferro_widget_wide : R.layout.ferro_widget_small;
        RemoteViews rv = new RemoteViews(c.getPackageName(), layout);
        rv.setTextViewText(R.id.w_soc, d.whole);
        rv.setTextViewText(R.id.w_dec, d.dec);
        rv.setOnClickPendingIntent(R.id.w_root, refreshPi);
        if (kind == FULL) {
            rv.setTextViewText(R.id.w_detail, d.detail);
            rv.setTextViewText(R.id.w_status, d.line);
            rv.setTextColor(R.id.w_status, d.failed ? AMBER : GREY);
            rv.setOnClickPendingIntent(R.id.w_open, openPi);
        } else {
            rv.setTextViewText(R.id.w_v, d.v);
            rv.setTextViewText(R.id.w_a, d.a);
            rv.setTextViewText(R.id.w_time, d.time);
            rv.setTextColor(R.id.w_time, d.timeColor);
            if (kind == TALL) {
                rv.setViewVisibility(R.id.w_v, View.VISIBLE);
                rv.setViewVisibility(R.id.w_a, View.VISIBLE);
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
        Intent refresh = new Intent(c, FerroWidget.class).setAction(ACTION_REFRESH);
        PendingIntent refreshPi = PendingIntent.getBroadcast(c, 0, refresh, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            RemoteViews rv;
            if (Build.VERSION.SDK_INT >= 31) {
                // Android 12+: hand over every size; the launcher switches as the widget is resized.
                Map<SizeF, RemoteViews> sized = new ArrayMap<>();
                sized.put(new SizeF(40f, 40f), build(c, d, SMALL, refreshPi, openPi));
                sized.put(new SizeF(40f, 100f), build(c, d, TALL, refreshPi, openPi));
                sized.put(new SizeF(100f, 40f), build(c, d, WIDE, refreshPi, openPi));
                sized.put(new SizeF(100f, 100f), build(c, d, FULL, refreshPi, openPi));
                rv = new RemoteViews(sized);
            } else {
                rv = build(c, d, kindFor(m, id), refreshPi, openPi);
            }
            m.updateAppWidget(id, rv);
        }
    }
}
