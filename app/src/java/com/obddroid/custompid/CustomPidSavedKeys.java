package com.obddroid.custompid;

import android.content.SharedPreferences;

import com.obddroid.connection.LiveSelection;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.telemetry.RemoteTelemetryManager;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValueKeys;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Removes what is saved under a custom PID's reserved number when the custom PID is deleted, so
 * that a custom PID given the number later does not take it over.
 *
 * @author Wal33D
 */
final class CustomPidSavedKeys {

    /**
     * Stands in a selection whose only value was deleted. An empty selection means every value;
     * this entry names none, so deleting a custom PID never makes the app read or share more.
     */
    static final String NO_VALUE = "deleted_custom_pid";

    private static final String[] SELECTIONS = {
            LiveSelection.PREF_KEY, RemoteTelemetryManager.PREF_SELECTED_ITEMS};

    private CustomPidSavedKeys() {
    }

    /**
     * Removes the number from the saved selections, and the value's label, colour and scale.
     *
     * @param settings the app's settings
     */
    static void remove(SharedPreferences settings, DisplayPreferencesStore display, int reservedPid) {
        ValueKey key = ValueKey.of(ValueStore.RESERVED_SERVICE, reservedPid, CustomPidAdapter.FIELD);
        for (String selection : SELECTIONS) {
            removeFrom(settings, selection, ValueKeys.format(key));
        }
        display.reset(key);
    }

    private static void removeFrom(SharedPreferences settings, String selection, String key) {
        Set<String> saved;
        try {
            saved = settings.getStringSet(selection, null);
        } catch (ClassCastException e) {
            return;
        }
        if (saved == null || !saved.contains(key)) {
            return;
        }
        // A copy: the set the preferences hand out must not be changed
        Set<String> kept = new LinkedHashSet<>(saved);
        kept.remove(key);
        if (kept.isEmpty()) {
            kept.add(NO_VALUE);
        }
        settings.edit().putStringSet(selection, kept).apply();
    }
}
