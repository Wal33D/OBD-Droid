package com.obddroid.ui.activities;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.view.View;

import androidx.lifecycle.ViewModelStore;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;
import com.obddroid.ui.MainThread;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The Live Data screen without its window, for tests: they call its onResume, onPause and onDestroy as
 * Android would, and read here what it did. The rule {@link MainThread} is needed.
 */
class LiveDataPage extends LiveDataActivity {

    private final SharedPreferences preferences = new MemoryPreferences();
    private final ViewModelStore viewModels = new ViewModelStore();
    boolean finishing;
    /** The messages said, by their text's resource. */
    final List<Integer> told = new ArrayList<>();
    /** How often the menu was to be drawn again. */
    int menuRedraws;
    /** How often a service was started. */
    int serviceStarts;
    /** The one that gets the recording's status, or null while the screen does not listen. */
    BroadcastReceiver receiver;

    LiveDataPage() {
        MainThread.attach(this);
        // Both managers keep the first phone they get
        GpsTelemetryManager.get(FakePhone.PHONE);
        SensorTelemetryManager.get(FakePhone.PHONE);
        initializeTelemetryManagers();
        menuRedraws = 0; // attach asks for one too
    }

    @Override
    public ViewModelStore getViewModelStore() {
        return viewModels;
    }

    @Override
    public boolean isFinishing() {
        return finishing;
    }

    @Override
    public Context getApplicationContext() {
        return FakePhone.PHONE;
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return preferences;
    }

    @Override
    public <T extends View> T findViewById(int id) {
        return null; // so no message is drawn
    }

    @Override
    public void invalidateOptionsMenu() {
        menuRedraws++;
    }

    @Override
    void tell(int message) {
        told.add(message);
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver added, IntentFilter filter, String permission,
                                   Handler scheduler) {
        receiver = added;
        return null;
    }

    @Override
    public void unregisterReceiver(BroadcastReceiver removed) {
        receiver = null;
    }

    @Override
    public File getExternalFilesDir(String type) {
        return new File(".");
    }

    @Override
    public ComponentName startService(Intent intent) {
        serviceStarts++;
        return null;
    }
}
