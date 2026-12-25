package com.obddroid.custompid;

import android.content.SharedPreferences;

import com.obddroid.connection.LiveSelection;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.telemetry.RemoteTelemetryManager;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValueKeys;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What the app's settings hold under a custom PID's reserved number. When the custom PID is first
 * switched on its value joins a saved "Values to read" selection; when it is deleted everything
 * saved under the number is removed, so that a custom PID given the number later does not take it
 * over.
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

    /** The setting that remembers that the value was added to a saved selection. */
    static String offeredMark(int reservedPid) {
        return String.format(Locale.ROOT, "custom_pid_value_offered_%04X", reservedPid);
    }

    /**
     * Adds the value to a saved "Values to read" selection, the first time its custom PID is
     * switched on with one ({@link LiveSelection#offerOnce}).
     *
     * @return true if this call added it
     */
    static boolean offer(SharedPreferences settings, int reservedPid) {
        return LiveSelection.offerOnce(settings, offeredMark(reservedPid),
                Collections.singleton(key(reservedPid)));
    }

    private static ValueKey key(int reservedPid) {
        return ValueKey.of(ValueStore.RESERVED_SERVICE, reservedPid, CustomPidAdapter.FIELD);
    }

    /**
     * Removes the number from the saved selections, the mark that its value was added to one, and
     * the value's label, colour and scale.
     *
     * @param settings the app's settings
     */
    static void remove(SharedPreferences settings, DisplayPreferencesStore display, int reservedPid) {
        ValueKey key = key(reservedPid);
        for (String selection : SELECTIONS) {
            removeFrom(settings, selection, ValueKeys.format(key));
        }
        String mark = offeredMark(reservedPid);
        if (settings.contains(mark)) {
            settings.edit().remove(mark).apply();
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
