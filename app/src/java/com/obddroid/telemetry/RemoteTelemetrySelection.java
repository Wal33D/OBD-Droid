package com.obddroid.services.telemetry;

import android.content.SharedPreferences;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.ValueKeys;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which values Remote Telemetry shares ({@link RemoteTelemetryManager#PREF_SELECTED_ITEMS}).
 *
 * <p>The setting holds {@link ValueKeys} strings of Service 01 values, for example
 * {@code 01/0C/rpm}. An empty selection shares every value. A value is also shared when the
 * selection names its definition's mnemonic, the form the manager matched before value keys.
 *
 * <p>Before the ValueStore, the picker saved old-engine item keys such as {@code 0C.0.0}
 * (PID in hex, byte offset, bit offset). Those never matched a value, so nothing was shared.
 * {@link #migrate} turns each into the keys of every field of that PID. When none of them names
 * a value any more, nothing is shared until the user chooses again ({@link #CHOOSE_AGAIN}).
 */
public final class RemoteTelemetrySelection {

    /** The values the picker lists and the setting can name. */
    public static final int SERVICE = 0x01;

    /**
     * Stands in a migrated selection that has no other entry left. An empty selection shares
     * every value; this entry names none, so a migration never makes the app share more. The
     * settings screen drops it when the user chooses values.
     */
    static final String CHOOSE_AGAIN = "choose_values_again";

    /** An old-engine item key: two hex digits of PID, then byte and bit offsets. */
    private static final Pattern OLD_ITEM = Pattern.compile("([0-9A-Fa-f]{2})\\.\\d+\\.\\d+");

    private RemoteTelemetrySelection() {
    }

    /** The values the picker offers, in picker order. */
    public static List<ValueDefinition> choices(ValueStore store) {
        return store.definitions(SERVICE);
    }

    /**
     * True if a value is shared under this selection: the selection is empty, or names the
     * value's mnemonic or its key (without the ECU).
     */
    public static boolean isShared(Set<String> selected, String mnemonic, ValueKey key) {
        if (selected == null || selected.isEmpty()) {
            return true;
        }
        if (mnemonic != null && !CHOOSE_AGAIN.equals(mnemonic) && selected.contains(mnemonic)) {
            return true;
        }
        return selected.contains(ValueKeys.format(ValueKey.of(key.service(), key.pid(), key.field())));
    }

    /** True if a migration left no value to share, so the user has to choose the values again. */
    static boolean mustChooseAgain(Set<String> selected) {
        return selected != null && selected.size() == 1 && selected.contains(CHOOSE_AGAIN);
    }

    /**
     * The selection with every old-engine item key replaced by the keys of all the fields of
     * that PID the store defines for {@link #SERVICE}; an old key for a PID it does not define
     * is dropped. Other entries are kept as they are. If no entry is left, the result holds
     * {@link #CHOOSE_AGAIN}: it is never empty unless the saved selection is. Returns the same
     * set if nothing changed.
     */
    public static Set<String> migrate(Set<String> saved, ValueStore store) {
        if (saved == null || saved.isEmpty()) {
            return saved;
        }
        boolean changed = false;
        Set<String> out = new LinkedHashSet<>();
        List<ValueDefinition> choices = null;
        for (String entry : saved) {
            Matcher m = entry == null ? null : OLD_ITEM.matcher(entry);
            if (m == null || !m.matches()) {
                out.add(entry);
                continue;
            }
            changed = true;
            if (choices == null) {
                choices = choices(store);
            }
            int pid = Integer.parseInt(m.group(1), 16);
            for (ValueDefinition d : choices) {
                if (d.pid() == pid) {
                    out.add(ValueKeys.format(d.key()));
                }
            }
        }
        if (out.isEmpty()) {
            out.add(CHOOSE_AGAIN);
        }
        return changed ? out : saved;
    }

    /**
     * Reads the saved selection, migrating and saving it back if it still holds old-engine
     * item keys. Never returns null.
     */
    public static Set<String> load(SharedPreferences preferences, ValueStore store) {
        Set<String> saved = preferences.getStringSet(RemoteTelemetryManager.PREF_SELECTED_ITEMS,
                Collections.emptySet());
        if (saved == null) {
            return Collections.emptySet();
        }
        Set<String> migrated = migrate(saved, store);
        if (migrated != saved) {
            preferences.edit().putStringSet(RemoteTelemetryManager.PREF_SELECTED_ITEMS, migrated).apply();
        }
        return migrated;
    }
}
