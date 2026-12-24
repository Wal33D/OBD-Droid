package com.obddroid.ui.valueviews;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValuePalette;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * The selected values of a dashboard or head-up display, in hand-off order (docs/ui-spec.md
 * 2.3, 3.3, 3.4), and their feed from the {@link ValueStore}.
 *
 * <p>Store events arrive on the link's I/O thread (2.7); {@link #start} applies them on the
 * screen's thread through a {@link ValueFeed}, and {@link #stop} ends the observation so nothing
 * reaches a paused screen. Use the board on the screen's thread.
 */
public final class ValueBoard {

    /** Told on the screen's thread which rows changed. */
    public interface Listener {
        /** The row at {@code index} changed. */
        void onRowChanged(int index);
    }

    private final List<ShownValue> rows;
    private final List<String> skipped;
    private ValueFeed feed;

    private ValueBoard(List<ShownValue> rows, List<String> skipped) {
        this.rows = Collections.unmodifiableList(rows);
        this.skipped = skipped;
    }

    /**
     * Builds one row per selected value, in order, with label, colour and scale from the display
     * preferences and the definition, and the store's current reading.
     *
     * @param preferences display preferences, or null for defaults
     * @param palette colours, or null for palette colours only
     */
    public static ValueBoard open(List<String> keyTexts, ValueStore store, DisplayPreferencesStore preferences,
            ValuePalette palette) {
        ValueSelection selection = ValueSelection.resolve(keyTexts, store);
        List<ShownValue> rows = new ArrayList<>();
        for (ValueKey key : selection.keys()) {
            rows.add(row(key, store, preferences, palette));
        }
        return new ValueBoard(rows, new ArrayList<>(selection.skipped()));
    }

    static ShownValue row(ValueKey key, ValueStore store, DisplayPreferencesStore preferences, ValuePalette palette) {
        ValueDefinition definition = store.definition(key.service(), key.pid(), key.field());
        DecodedValue current = ValueSelection.current(store, key);
        String fallback = current != null && current.name() != null ? current.name() : key.toString();
        int colour = palette != null ? palette.colourFor(key) : ValuePalette.paletteColourFor(key);
        ShownValue row = new ShownValue(key, definition, preferences == null ? null : preferences.get(key), colour,
                fallback);
        if (store.isUnavailable(key.service(), key.pid())) {
            row.markUnavailable();
        } else if (current != null) {
            row.update(current);
        }
        return row;
    }

    /**
     * Brings every row up to the store's state, for a screen coming back from a pause: the
     * newest reading, or "n/a" when the store marked the PID unavailable meanwhile, or no longer
     * has the reading the row shows (the store was cleared, or the connection to the vehicle
     * ended).
     */
    public void refresh(ValueStore store) {
        for (ShownValue row : rows) {
            refresh(row, store);
        }
    }

    /** Brings one row up to the store's state; see {@link #refresh(ValueStore)}. */
    static void refresh(ShownValue row, ValueStore store) {
        ValueKey k = row.key();
        DecodedValue current = ValueSelection.current(store, k);
        if (store.isUnavailable(k.service(), k.pid()) || (current == null && row.isAvailable())) {
            row.markUnavailable();
        } else {
            row.update(current);
        }
    }

    /** The rows, in hand-off order. */
    public List<ShownValue> rows() {
        return rows;
    }

    /** Hand-off texts that named no value the store knows (shown as a short message). */
    public List<String> skipped() {
        return Collections.unmodifiableList(skipped);
    }

    /** True when there is nothing to show: the empty state. */
    public boolean isEmpty() {
        return rows.isEmpty();
    }

    /**
     * Applies a reading to the rows it belongs to; the other rows are untouched.
     *
     * @return the indexes of the rows that changed
     */
    public List<Integer> onValue(ValueKey key, DecodedValue value) {
        List<Integer> changed = new ArrayList<>(1);
        for (int i = 0; i < rows.size(); i++) {
            ShownValue row = rows.get(i);
            if (ValueSelection.matches(row.key(), key)) {
                row.update(value);
                changed.add(i);
            }
        }
        return changed;
    }

    /** A PID stopped answering: its rows show "n/a"; {@link ValueStore#ANY} matches every PID. */
    public List<Integer> onUnavailable(int service, int pid) {
        List<Integer> changed = new ArrayList<>(1);
        for (int i = 0; i < rows.size(); i++) {
            ValueKey k = rows.get(i).key();
            if ((service == ValueStore.ANY || k.service() == service) && (pid == ValueStore.ANY || k.pid() == pid)) {
                rows.get(i).markUnavailable();
                changed.add(i);
            }
        }
        return changed;
    }

    /**
     * Starts observing the store. Events are handed to {@code onScreen} and applied there; the
     * listener hears which rows changed.
     */
    public void start(ValueStore store, Executor onScreen, Listener listener) {
        stop();
        List<ValueKey> keys = new ArrayList<>(rows.size());
        for (ShownValue row : rows) {
            keys.add(row.key());
        }
        feed = new ValueFeed(keys);
        feed.start(store, onScreen, new ValueFeed.Sink() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                tell(listener, ValueBoard.this.onValue(key, value));
            }

            @Override
            public void onUnavailable(int service, int pid) {
                tell(listener, ValueBoard.this.onUnavailable(service, pid));
            }
        });
    }

    /** Stops observing; events already queued are dropped. Safe to call twice. */
    public void stop() {
        if (feed != null) {
            feed.stop();
            feed = null;
        }
    }

    /** True while observing. */
    public boolean isObserving() {
        return feed != null && feed.isObserving();
    }

    private static void tell(Listener listener, List<Integer> changed) {
        if (listener != null) {
            for (int i : changed) {
                listener.onRowChanged(i);
            }
        }
    }
}
