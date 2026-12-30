package io.github.ronaldodaiqui.cellwatch;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONException;

/** Bridge from the app's page to the widget: which battery to read, and the app's own latest readings. */
@CapacitorPlugin(name = "FerroWidget")
public class FerroWidgetPlugin extends Plugin {

    @PluginMethod
    public void setDevice(PluginCall call) {
        StringBuilder rx = new StringBuilder();
        JSArray list = call.getArray("rx", new JSArray());
        try {
            for (int i = 0; i < list.length(); i++) { if (rx.length() > 0) rx.append(','); rx.append(list.getString(i)); }
        } catch (JSONException e) { call.reject("Bad rx list"); return; }
        WidgetStore.prefs(getContext()).edit()
                .putString("device_id", call.getString("id"))
                .putString("device_name", call.getString("name", ""))
                .putString("proto", call.getString("proto", "pace"))
                .putString("svc", call.getString("svc"))
                .putString("tx", call.getString("tx"))
                .putString("rx", rx.toString())
                .putBoolean("tx_nr", Boolean.TRUE.equals(call.getBoolean("txNR", true)))
                .putBoolean("flip", Boolean.TRUE.equals(call.getBoolean("flip", false)))
                .apply();
        call.resolve();
    }

    @PluginMethod
    public void pushReading(PluginCall call) {
        Double soc = call.getDouble("soc", -1.0), v = call.getDouble("v", 0.0), a = call.getDouble("a", 0.0);
        Integer socInt = call.getInt("socInt", -1);
        Double t = call.getDouble("tempC");
        WidgetStore.saveReading(getContext(), soc, socInt, v, a, t == null ? Double.NaN : t, "app");
        WidgetStore.prefs(getContext()).edit()
                .putLong("app_beat", System.currentTimeMillis())
                .putBoolean("flip", Boolean.TRUE.equals(call.getBoolean("flip", false)))
                .putString("status", "")
                .apply();
        FerroWidget.updateAll(getContext());
        call.resolve();
    }

    /** The app lost or closed its connection: let the widget read again straight away. */
    @PluginMethod
    public void appDisconnected(PluginCall call) {
        WidgetStore.prefs(getContext()).edit().putLong("app_beat", 0).apply();
        call.resolve();
    }

    @PluginMethod
    public void getLog(PluginCall call) {
        JSObject r = new JSObject();
        r.put("log", WidgetStore.prefs(getContext()).getString("log", ""));
        call.resolve(r);
    }
}
