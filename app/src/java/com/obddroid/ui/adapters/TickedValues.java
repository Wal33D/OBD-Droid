package com.obddroid.ui.adapters;

import com.obddroid.link.value.ValueKey;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * The values ticked on the Live Data list. Kept by key, not by row, so a tick stays on its value
 * when the list is rebuilt and the rows move.
 */
final class TickedValues {

    private final Set<ValueKey> keys = new HashSet<>();
    private final ObdRecyclerAdapter.OnSelectionChangedListener listener;

    /** @param listener told the new count after {@link #toggle} and {@link #retain}, or null */
    TickedValues(ObdRecyclerAdapter.OnSelectionChangedListener listener) {
        this.listener = listener;
    }

    boolean contains(ValueKey key) {
        return keys.contains(key);
    }

    /** Ticks the value, or takes its tick away. */
    void toggle(ValueKey key) {
        if (!keys.remove(key)) {
            keys.add(key);
        }
        tellListener();
    }

    /** Drops the ticks of values that are no longer listed; the listener is told if there were any. */
    void retain(Collection<ValueKey> listed) {
        if (keys.retainAll(listed)) {
            tellListener();
        }
    }

    /** Drops every tick. The listener is not told: it is the one that ends the selection. */
    void clear() {
        keys.clear();
    }

    private void tellListener() {
        if (listener != null) {
            listener.onSelectionChanged(keys.size());
        }
    }
}
