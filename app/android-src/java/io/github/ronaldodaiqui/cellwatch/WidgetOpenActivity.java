package io.github.ronaldodaiqui.cellwatch;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;

import java.util.Set;

/**
 * The widget's "settings" entry. Launchers put it in the widget's long-press menu
 * ("Widget settings", "Settings", a pencil icon…), so it simply opens Ferro.
 * Before Android 12 launchers also run it once when the widget is placed; then it just lets the widget be added.
 */
public class WidgetOpenActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int id = getIntent() == null ? AppWidgetManager.INVALID_APPWIDGET_ID
                : getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));

        Set<String> known = WidgetStore.prefs(this).getStringSet("known_ids", null);
        boolean placing = id != AppWidgetManager.INVALID_APPWIDGET_ID && (known == null || !known.contains(String.valueOf(id)));
        if (placing) {
            FerroWidget.schedulePeriodic(this);
            FerroWidget.updateAll(this);
        } else {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        }
        finish();
    }
}
