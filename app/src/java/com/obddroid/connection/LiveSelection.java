package com.obddroid.connection;

import android.content.SharedPreferences;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.telemetry.RemoteTelemetrySelection;
import com.obddroid.ui.model.ValueKeys;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The values the user chose to read: the setting "Values to read" ({@link #PREF_KEY};
 * docs/protocol-spec.md 11, docs/ui-spec.md 3.2). It decides which values the link polls and
 * which the live data list shows.
 *
 * <p>The setting is read as the settings screen reads it (com.obddroid.ui.settings.ValueChoices):
 * no saved key, and an empty one, mean every value. A saved selection names values by their
 * {@link ValueKeys} string without an ECU (for example {@code 01/0C/value}) or, an older form,
 * by the mnemonic of their definition; old-engine item keys ({@code 0C.0.0}) stand for every
 * field of their PID ({@link RemoteTelemetrySelection#migrate}). A saved selection that names
 * no known value selects nothing.
 *
 * <p>Immutable: one instance is the setting as it was when read.
 */
public final class LiveSelection {

    /** The settings key. */
    public static final String PREF_KEY = "data_items";

    private static final LiveSelection ALL = new LiveSelection(true, Collections.<String>emptySet());

    private final boolean all;
    /** The saved entries, old-engine keys replaced; unused when {@link #all}. */
    private final Set<String> entries;

    private LiveSelection(boolean all, Set<String> entries) {
        this.all = all;
        this.entries = entries;
    }

    /** Every value: what no saved selection means. */
    public static LiveSelection all() {
        return ALL;
    }

    /**
     * The selection a saved set stands for.
     *
     * @param saved the saved entries, or null when nothing is saved
     * @param store defines the values, to read old-engine item keys
     */
    public static LiveSelection of(Set<String> saved, ValueStore store) {
        if (saved == null || saved.isEmpty()) {
            return ALL;
        }
        Set<String> entries = new HashSet<>(RemoteTelemetrySelection.migrate(saved, store));
        entries.remove(null);
        return new LiveSelection(false, Collections.unmodifiableSet(entries));
    }

    /** The selection saved in the app's settings; every value if it cannot be read. */
    public static LiveSelection load(SharedPreferences preferences, ValueStore store) {
        try {
            return of(preferences.getStringSet(PREF_KEY, null), store);
        } catch (ClassCastException e) {
            return ALL;
        }
    }

    /**
     * Adds the values of a phone sensor or a custom PID to the saved selection, once for each:
     * called when it is switched on, so that its values show in the live data list without a visit
     * to the settings (docs/ui-spec.md 3.2). The first time it finds a saved selection it adds the
     * keys and sets the mark; after that it changes nothing, so a value the user then unticked
     * stays unticked. With no saved selection (every value is shown) it writes nothing and leaves
     * the mark unset.
     *
     * @param markKey the settings key, one per sensor or custom PID, that remembers the keys were
     *                added
     * @param keys    the values of the sensor or custom PID
     * @return true if this call set the mark
     */
    public static boolean offerOnce(SharedPreferences preferences, String markKey,
            Collection<ValueKey> keys) {
        Set<String> saved;
        try {
            if (preferences.getBoolean(markKey, false)) {
                return false;
            }
            saved = preferences.getStringSet(PREF_KEY, null);
        } catch (ClassCastException e) {
            return false;
        }
        if (saved == null || saved.isEmpty()) {
            return false;
        }
        // A copy: the set the preferences hand out must not be changed
        Set<String> entries = new LinkedHashSet<>(saved);
        for (ValueKey key : keys) {
            entries.add(keyText(key.service(), key.pid(), key.field()));
        }
        preferences.edit().putStringSet(PREF_KEY, entries).putBoolean(markKey, true).apply();
        return true;
    }

    /** True when nothing limits the values. */
    public boolean isAll() {
        return all;
    }

    /** True if the value this definition describes is selected. */
    public boolean includes(ValueDefinition definition) {
        if (all) {
            return true;
        }
        String mnemonic = definition.mnemonic();
        return entries.contains(keyText(definition.service(), definition.pid(), definition.field()))
                || (mnemonic != null && entries.contains(mnemonic));
    }

    /**
     * True if the value stored under this key is selected, whichever ECU sent it.
     *
     * @param store looks up the value's definition, for a selection that names its mnemonic
     */
    public boolean includes(ValueStore store, ValueKey key) {
        if (all || entries.contains(keyText(key.service(), key.pid(), key.field()))) {
            return true;
        }
        ValueDefinition d = store.definition(key.service(), key.pid(), key.field());
        return d != null && d.mnemonic() != null && entries.contains(d.mnemonic());
    }

    /**
     * The PIDs of a service with at least one selected value, among the values the store defines
     * ({@link ValueStore#definitions(int)}): the PIDs to ask the vehicle for. Custom and sensor
     * values are among them, under their reserved PID numbers.
     */
    public Set<Integer> pids(ValueStore store, int service) {
        Set<Integer> out = new LinkedHashSet<>();
        for (ValueDefinition d : store.definitions(service)) {
            if (includes(d)) {
                out.add(d.pid());
            }
        }
        return out;
    }

    private static String keyText(int service, int pid, String field) {
        return ValueKeys.format(ValueKey.of(service, pid, field));
    }

    @Override
    public String toString() {
        return all ? "all values" : entries.toString();
    }
}
