package com.obddroid.ui.model;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import java.util.logging.Level;

/**
 * Preference keys that the screens of docs/ui-spec.md share, and small readers for them. The keys
 * marked "new" in ui-spec 3.2 are named here and nowhere else: the settings screen
 * ({@code SettingKeys}), the adapter picker ({@code PickerSettings}) and the value screens
 * ({@code ScreenWindow}) take their constants from this class, so the writer and the readers
 * cannot drift apart (obd-1cy).
 */
public final class UiPreferences {

    /** Switch: hide the system bars on every screen (ui-spec 2.8). Default off. */
    public static final String KEY_IMMERSIVE = "ui_immersive_mode";

    /** Single choice: level of the app's root logger, as a {@link Level} name. Default INFO. */
    public static final String KEY_LOG_LEVEL = "logging_level";

    /** Switch: reconnect to the last adapter when the app starts. Default on. */
    public static final String KEY_AUTO_RECONNECT = "auto_reconnect_on_startup";

    private UiPreferences() {
    }

    /** The app's default preference store, the one the settings screen writes. */
    public static SharedPreferences store(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    public static boolean immersive(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean(KEY_IMMERSIVE, false);
    }

    public static boolean autoReconnect(SharedPreferences prefs) {
        return prefs == null || prefs.getBoolean(KEY_AUTO_RECONNECT, true);
    }

    /**
     * The logger level the user chose, or null when nothing is stored: the root logger then keeps
     * the level it has.
     */
    public static Level storedLogLevel(SharedPreferences prefs) {
        if (prefs == null || !prefs.contains(KEY_LOG_LEVEL)) {
            return null;
        }
        return logLevel(prefs.getString(KEY_LOG_LEVEL, null));
    }

    /**
     * The logger level a stored value names. "off", "all" and the {@link Level} names are accepted
     * in any case; anything else, or nothing stored, gives INFO.
     */
    public static Level logLevel(String stored) {
        if (stored == null || stored.trim().isEmpty()) {
            return Level.INFO;
        }
        try {
            return Level.parse(stored.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Level.INFO;
        }
    }
}
