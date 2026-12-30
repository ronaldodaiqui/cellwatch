package io.github.ronaldodaiqui.cellwatch;

import android.content.Context;
import android.content.SharedPreferences;

/** What the widget knows: the battery to read (handed over by the app) and the last reading. */
final class WidgetStore {
    private static final String PREFS = "ferro_widget";

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** A reading taken by the app or by the widget. socPrecise is -1 when the battery doesn't report amp-hours. */
    static void saveReading(Context c, double socPrecise, int socInt, double volts, double amps, double tempC, String source) {
        SharedPreferences.Editor e = prefs(c).edit();
        if (Double.isNaN(tempC)) e.remove("temp"); else e.putFloat("temp", (float) tempC);
        e
                .putFloat("soc", (float) socPrecise)
                .putInt("soc_int", socInt)
                .putFloat("v", (float) volts)
                .putFloat("a", (float) amps)
                .putLong("t", System.currentTimeMillis())
                .putString("source", source)
                .apply();
    }

    /** Short status line, e.g. "Reading…" or "Out of range". Empty clears it. */
    static void setStatus(Context c, String status) {
        prefs(c).edit().putString("status", status).putLong("status_t", System.currentTimeMillis()).apply();
    }

    static void log(Context c, String line) {
        SharedPreferences p = prefs(c);
        String old = p.getString("log", "");
        String add = android.text.format.DateFormat.format("MM-dd HH:mm:ss", System.currentTimeMillis()) + "  " + line;
        String all = old.isEmpty() ? add : old + "\n" + add;
        String[] lines = all.split("\n");
        if (lines.length > 40) {
            StringBuilder b = new StringBuilder();
            for (int i = lines.length - 40; i < lines.length; i++) { if (b.length() > 0) b.append('\n'); b.append(lines[i]); }
            all = b.toString();
        }
        p.edit().putString("log", all).apply();
    }

    private WidgetStore() {}
}
