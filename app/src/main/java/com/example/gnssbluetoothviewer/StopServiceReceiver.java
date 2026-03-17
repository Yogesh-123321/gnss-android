package com.example.gnssbluetoothviewer;

import android.content.*;
import android.widget.Toast;

public class StopServiceReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        context.stopService(
                new Intent(context, GnssMockService.class)
        );
        Toast.makeText(context, "GNSS tracking stopped", Toast.LENGTH_SHORT).show();
    }
}
