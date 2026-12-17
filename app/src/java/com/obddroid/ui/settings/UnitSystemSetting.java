package com.obddroid.ui.settings;

import com.obddroid.link.decode.Units;

/**
 * The {@code measure_system} setting (docs/ui-spec.md 2.6, 3.2): "0" metric, "1" imperial. Open
 * screens watch it so that a change shows at once.
 */
public final class UnitSystemSetting {

    /** Hears the unit system change. */
    public interface Listener {
        void onUnitSystemChanged(Units.UnitSystem system);
    }

    /** Stops a watch. */
    public interface Watch {
        void stop();
    }

    private UnitSystemSetting() {
    }

    /** The unit system stored as {@code value}; metric for anything but "1". */
    public static Units.UnitSystem fromPreference(String value) {
        return "1".equals(value) ? Units.UnitSystem.IMPERIAL : Units.UnitSystem.METRIC;
    }

    /** The stored value of a unit system. */
    public static String toPreference(Units.UnitSystem system) {
        return system == Units.UnitSystem.IMPERIAL ? "1" : "0";
    }

    /** The unit system chosen now. */
    public static Units.UnitSystem read(PreferenceValues prefs) {
        return fromPreference(prefs.getString(SettingKeys.MEASURE_SYSTEM, "0"));
    }

    /**
     * Calls {@code listener} on the thread that changed the setting each time the unit system
     * changes, until the watch is stopped. Screens post to the main thread themselves.
     */
    public static Watch watch(PreferenceValues prefs, Listener listener) {
        PreferenceValues.Listener l = new PreferenceValues.Listener() {
            private Units.UnitSystem last = read(prefs);

            @Override
            public void onPreferenceChanged(String key) {
                if (!SettingKeys.MEASURE_SYSTEM.equals(key)) {
                    return;
                }
                Units.UnitSystem now = read(prefs);
                if (now != last) {
                    last = now;
                    listener.onUnitSystemChanged(now);
                }
            }
        };
        prefs.addListener(l);
        return () -> prefs.removeListener(l);
    }
}
