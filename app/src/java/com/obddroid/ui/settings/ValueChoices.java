package com.obddroid.ui.settings;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.telemetry.RemoteTelemetrySelection;
import com.obddroid.ui.model.ValueKeys;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The values offered by the two "values to …" lists of the settings screen (docs/ui-spec.md 3.2):
 * {@link ValueStore#definitions(int)} of Service 01, that is every standard field except the
 * supported-PID bitmaps, then every registered definition (custom PIDs, GPS and motion values).
 *
 * <p>The lists store {@link ValueKeys} strings. No saved selection, and an empty one, mean all
 * values, as {@link RemoteTelemetrySelection} reads them; so values registered later are included
 * too, and saving a selection that holds every value (or none) removes the saved key. Old-engine
 * item keys ({@code 0C.0.0}) are read as the keys of every field of their PID, as
 * {@link RemoteTelemetrySelection#migrate} does.
 */
public final class ValueChoices {

    /** One value in the list. */
    public static final class Choice {
        private final String key;
        private final String label;
        private final String mnemonic;

        Choice(String key, String label, String mnemonic) {
            this.key = key;
            this.label = label;
            this.mnemonic = mnemonic;
        }

        /** The stored {@link ValueKeys} string. */
        public String key() {
            return key;
        }

        public String label() {
            return label;
        }
    }

    private final ValueStore store;
    private final List<Choice> choices;
    private final Set<String> keys;

    private ValueChoices(ValueStore store, List<Choice> choices) {
        this.store = store;
        this.choices = Collections.unmodifiableList(choices);
        Set<String> k = new LinkedHashSet<>();
        for (Choice c : choices) {
            k.add(c.key);
        }
        this.keys = Collections.unmodifiableSet(k);
    }

    /** The choices the store offers now. */
    public static ValueChoices of(ValueStore store) {
        List<Choice> out = new ArrayList<>();
        for (ValueDefinition d : RemoteTelemetrySelection.choices(store)) {
            String key = ValueKeys.format(d.key());
            String label = d.label();
            out.add(new Choice(key, label == null || label.trim().isEmpty() ? key : label, d.mnemonic()));
        }
        return new ValueChoices(store, out);
    }

    public List<Choice> choices() {
        return choices;
    }

    /** The stored keys of all choices, in list order. */
    public Set<String> allKeys() {
        return keys;
    }

    /**
     * The chosen values for a saved selection: all of them when nothing (or an empty set) is
     * saved; otherwise the saved values this list offers, in list order, named by key or (an
     * older form) by mnemonic, after old-engine item keys are read as the keys of their PID's
     * fields.
     *
     * @param saved the saved set, or null when nothing is saved
     */
    public Set<String> selection(Set<String> saved) {
        if (saved == null || saved.isEmpty()) {
            return keys;
        }
        Set<String> migrated = RemoteTelemetrySelection.migrate(saved, store);
        Set<String> out = new LinkedHashSet<>();
        for (Choice c : choices) {
            if (migrated.contains(c.key) || (c.mnemonic != null && migrated.contains(c.mnemonic))) {
                out.add(c.key);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /** True when the saved selection means every value. */
    public boolean isAll(Set<String> saved) {
        return selection(saved).size() == keys.size();
    }

    /**
     * The set to save for the user's choice, or null to remove the saved key because every
     * value, or none, is chosen (both mean all). Saved value keys this list does not offer now
     * (a sensor value while its sensor is off) stay saved.
     *
     * @param chosen the keys the user chose from this list
     * @param saved  the selection saved so far, or null
     */
    public Set<String> toSaved(Set<String> chosen, Set<String> saved) {
        Set<String> out = new LinkedHashSet<>();
        for (String k : keys) {
            if (chosen.contains(k)) {
                out.add(k);
            }
        }
        if (out.isEmpty() || out.size() == keys.size()) {
            return null;
        }
        if (saved != null) {
            for (String s : RemoteTelemetrySelection.migrate(saved, store)) {
                if (!keys.contains(s) && ValueKeys.tryParse(s) != null) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
