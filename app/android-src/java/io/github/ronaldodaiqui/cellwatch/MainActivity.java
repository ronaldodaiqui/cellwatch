package io.github.ronaldodaiqui.cellwatch;

import android.os.Bundle;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(FerroWidgetPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
