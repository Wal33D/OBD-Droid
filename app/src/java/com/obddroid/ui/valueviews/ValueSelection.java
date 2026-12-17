package com.obddroid.ui.valueviews;

import android.content.Context;
import android.content.Intent;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.ValueKeys;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The selection hand-off of docs/ui-spec.md 2.3: the values chosen in Live Data travel to the
 * dashboard, the head-up display and the chart as an ordered list of {@link ValueKey} strings in
 * one intent extra. Nothing is static. The order is the order the user picked the values in; it
 * decides gauge, row, legend and colour order.
 */
public final class ValueSelection {

    /** The intent extra: an {@code ArrayList<String>} of {@link ValueKeys#format} strings. */
    public static final String EXTRA_VALUE_KEYS = "com.obddroid.extra.VALUE_KEYS";

    private final List<ValueKey> keys;
    private final List<String> skipped;

    private ValueSelection(List<ValueKey> keys, List<String> skipped) {
        this.keys = Collections.unmodifiableList(keys);
        this.skipped = Collections.unmodifiableList(skipped);
    }

    /** An intent for {@code screen} carrying {@code keys} in order. */
    public static Intent intent(Context context, Class<?> screen, List<ValueKey> keys) {
        Intent intent = new Intent(context, screen);
        intent.putStringArrayListExtra(EXTRA_VALUE_KEYS, ValueKeys.formatAll(keys));
        return intent;
    }

    /** The key strings an intent carries; empty when it carries none. */
    public static List<String> keyTexts(Intent intent) {
        if (intent == null) {
            return Collections.emptyList();
        }
        ArrayList<String> texts = intent.getStringArrayListExtra(EXTRA_VALUE_KEYS);
        return texts == null ? Collections.<String>emptyList() : texts;
    }

    /**
     * Reads the hand-off against the value store. A text that is not a key, or names a value the
     * store has neither a definition nor a value for, is skipped and listed in {@link #skipped}.
     * A key given twice is kept once, at its first place.
     */
    public static ValueSelection resolve(List<String> texts, ValueStore store) {
        List<ValueKey> keys = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Set<ValueKey> seen = new LinkedHashSet<>();
        if (texts != null) {
            for (String text : texts) {
                ValueKey key = ValueKeys.tryParse(text);
                if (key == null || store == null || !knows(store, key)) {
                    skipped.add(String.valueOf(text));
                } else if (seen.add(key)) {
                    keys.add(key);
                }
            }
        }
        return new ValueSelection(keys, skipped);
    }

    /** The values to show, in order. */
    public List<ValueKey> keys() {
        return keys;
    }

    /** The texts that named no value the store knows. */
    public List<String> skipped() {
        return skipped;
    }

    /** True when there is nothing to show: the screen then shows its empty state. */
    public boolean isEmpty() {
        return keys.isEmpty();
    }

    /** True when the store has a definition or a value for the key. */
    static boolean knows(ValueStore store, ValueKey key) {
        return store.definition(key.service(), key.pid(), key.field()) != null || current(store, key) != null;
    }

    /**
     * The newest value for a key. A key without an ECU takes the newest value of any ECU, so a
     * selection made before ECUs were known still shows values.
     */
    static DecodedValue current(ValueStore store, ValueKey key) {
        DecodedValue v = store.get(key);
        if (v == null && key.ecu() == EcuMessage.UNKNOWN_ECU) {
            v = store.latest(key.service(), key.pid(), key.field());
        }
        return v;
    }

    /** True when a value arriving under {@code arrived} belongs to the selected {@code selected}. */
    static boolean matches(ValueKey selected, ValueKey arrived) {
        if (selected.equals(arrived)) {
            return true;
        }
        return selected.ecu() == EcuMessage.UNKNOWN_ECU && selected.service() == arrived.service()
                && selected.pid() == arrived.pid() && selected.field().equals(arrived.field());
    }
}
