package com.obddroid.ui.picker;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

/**
 * {@link AdapterPickerController.UsbAccess} over {@link UsbManager}: the system dialog that
 * lets the app open one USB device. The answer arrives as a broadcast to a receiver that
 * lives only while a request is open; {@link #close()} drops it when the picker goes away.
 */
public final class AndroidUsbAccess implements AdapterPickerController.UsbAccess {

    private final Context context;
    private final String action;
    private BroadcastReceiver pending;

    public AndroidUsbAccess(Context context) {
        this.context = context;
        this.action = context.getPackageName() + ".PICKER_USB_PERMISSION";
    }

    private UsbManager manager() {
        return (UsbManager) context.getSystemService(Context.USB_SERVICE);
    }

    private UsbDevice find(DeviceSource.Attached device) {
        UsbManager m = manager();
        return m == null ? null : m.getDeviceList().get(device.deviceName);
    }

    @Override
    public boolean hasPermission(DeviceSource.Attached device) {
        UsbDevice d = find(device);
        return d != null && manager().hasPermission(d);
    }

    @Override
    public void requestPermission(DeviceSource.Attached device, final Answer answer) {
        UsbDevice d = find(device);
        if (d == null) {
            answer.onAnswer(false);
            return;
        }
        close();
        pending = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                close();
                answer.onAnswer(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false));
            }
        };
        ContextCompat.registerReceiver(context, pending, new IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        // The system fills in the granted flag, so the intent must be mutable (Android 12+),
        // and an explicit package keeps a mutable intent allowed (Android 14+).
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0;
        Intent reply = new Intent(action).setPackage(context.getPackageName());
        manager().requestPermission(d, PendingIntent.getBroadcast(context, 0, reply, flags));
    }

    /** Forgets an open request; its answer, if any comes, is ignored. */
    public void close() {
        if (pending != null) {
            try {
                context.unregisterReceiver(pending);
            } catch (IllegalArgumentException alreadyGone) {
                // unregistered by an earlier answer
            }
            pending = null;
        }
    }
}
