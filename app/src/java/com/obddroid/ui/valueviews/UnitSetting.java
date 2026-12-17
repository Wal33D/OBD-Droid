package com.obddroid.ui.valueviews;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.Units;

/**
 * Watches the {@code measure_system} setting while a screen is shown, so a change applies to
 * the open screen (docs/ui-spec.md 2.6).
 */
public final class UnitSetting implements SharedPreferences.OnSharedPreferenceChangeListener {

    /** Told on the main thread when the unit system changed. */
    public interface Listener {
        void onUnitSystemChanged(Units.UnitSystem system);
    }

    private final Context appContext;
    private final Listener listener;
    private Units.UnitSystem system;
    private boolean watching;

    public UnitSetting(Context context, Listener listener) {
        appContext = context.getApplicationContext();
        this.listener = listener;
        this.system = LiveValues.unitSystem(appContext);
    }

    /** The unit system now chosen. */
    public Units.UnitSystem system() {
        return system;
    }

    /** Starts watching; tells the listener if the setting changed while not watched. */
    public void start() {
        if (!watching) {
            PreferenceManager.getDefaultSharedPreferences(appContext).registerOnSharedPreferenceChangeListener(this);
            watching = true;
        }
        refresh();
    }

    public void stop() {
        if (watching) {
            PreferenceManager.getDefaultSharedPreferences(appContext).unregisterOnSharedPreferenceChangeListener(this);
            watching = false;
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key == null || LiveValues.PREF_MEASURE_SYSTEM.equals(key)) {
            refresh();
        }
    }

    private void refresh() {
        Units.UnitSystem now = LiveValues.unitSystem(appContext);
        if (now != system) {
            system = now;
            listener.onUnitSystemChanged(now);
        }
    }
}
