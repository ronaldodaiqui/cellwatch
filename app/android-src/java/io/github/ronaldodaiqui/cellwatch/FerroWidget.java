package io.github.ronaldodaiqui.cellwatch;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.widget.RemoteViews;

import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.Locale;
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

    private static void render(Context c, AppWidgetManager m, int[] ids) {
        SharedPreferences p = WidgetStore.prefs(c);
        long t = p.getLong("t", 0);
        float soc = p.getFloat("soc", -1);
        int socInt = p.getInt("soc_int", -1);
        float v = p.getFloat("v", 0), a = p.getFloat("a", 0);
        String status = p.getString("status", "");
        // A "Reading…" that never finished (process killed) shouldn't stick around.
        if ("Reading…".equals(status) && System.currentTimeMillis() - p.getLong("status_t", 0) > 60_000) status = "";

        String whole, dec;
        if (t == 0) { whole = "--"; dec = ""; }
        else if (soc >= 0) {
            String s = String.format(Locale.US, "%.2f", soc);
            int dot = s.indexOf('.');
            whole = s.substring(0, dot); dec = s.substring(dot);
        } else { whole = String.valueOf(socInt); dec = ""; }

        String detail = t == 0 ? "No reading yet"
                : String.format(Locale.US, "%.2f V · %s%.1f A", v, a > 0.05 ? "+" : "", a)
                  + (Math.abs(a) < 0.1 ? " · idle" : a > 0 ? " · charging" : " · discharging");

        String when;
        if (t == 0) when = "";
        else if (DateUtils.isToday(t)) when = DateFormat.getTimeFormat(c).format(t);
        else when = DateFormat.format("MMM d", t) + " " + DateFormat.getTimeFormat(c).format(t);
        String line;
        if ("Reading…".equals(status)) line = "Reading…";
        else if (!status.isEmpty()) line = status + (t == 0 ? "" : " · showing " + when);
        else line = t == 0 ? "Tap to read" : "At " + when + " · tap to refresh";

        Intent refresh = new Intent(c, FerroWidget.class).setAction(ACTION_REFRESH);
        PendingIntent refreshPi = PendingIntent.getBroadcast(c, 0, refresh, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.ferro_widget);
            rv.setTextViewText(R.id.w_soc, whole);
            rv.setTextViewText(R.id.w_dec, dec);
            rv.setTextViewText(R.id.w_detail, detail);
            rv.setTextViewText(R.id.w_status, line);
            rv.setOnClickPendingIntent(R.id.w_root, refreshPi);
            rv.setOnClickPendingIntent(R.id.w_open, openPi);
            m.updateAppWidget(id, rv);
        }
    }
}
