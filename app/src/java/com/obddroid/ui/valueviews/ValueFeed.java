package com.obddroid.ui.valueviews;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Carries store events for the selected values to a screen (docs/ui-spec.md 2.7). Events
 * arrive on the link's I/O thread; the feed hands them to an executor (the main thread's, on a
 * screen) and drops them there if the feed was stopped meanwhile, so nothing reaches a paused
 * screen. A cleared service is passed on as unavailable values, and so is the end of the
 * connection to the vehicle, for every selected value that is not a phone sensor's.
 */
public final class ValueFeed {

    /** Receives events on the screen's thread. */
    public interface Sink {
        void onValue(ValueKey key, DecodedValue value, long atMillis);

        /** {@code pid} may be {@link ValueStore#ANY} (a cleared service). */
        void onUnavailable(int service, int pid);
    }

    private final List<ValueKey> selected;
    private ValueStore.Subscription subscription;
    /** Touched only on the screen's thread. */
    private int generation;

    /** @param selected the values the screen shows; other values are not passed on */
    public ValueFeed(List<ValueKey> selected) {
        this.selected = new ArrayList<>(selected);
    }

    /** Starts observing; a running observation is stopped first. Call on the screen's thread. */
    public void start(ValueStore store, Executor onScreen, Sink sink) {
        stop();
        final int mine = generation;
        subscription = store.observeAll(new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                if (wanted(key)) {
                    onScreen.execute(() -> {
                        if (mine == generation) {
                            sink.onValue(key, value, atMillis);
                        }
                    });
                }
            }

            @Override
            public void onUnavailable(int service, int pid) {
                if (!wantedPid(service, pid)) {
                    return;
                }
                onScreen.execute(() -> {
                    if (mine == generation) {
                        sink.onUnavailable(service, pid);
                    }
                });
            }

            @Override
            public void onCleared(int service) {
                onUnavailable(service, ValueStore.ANY);
            }

            @Override
            public void onVehicleValuesCleared() {
                List<ValueKey> gone = vehicleValues(store);
                if (gone.isEmpty()) {
                    return;
                }
                onScreen.execute(() -> {
                    if (mine == generation) {
                        for (ValueKey k : gone) {
                            sink.onUnavailable(k.service(), k.pid());
                        }
                    }
                });
            }
        });
    }

    /** The selected values that come from the vehicle, one key for each service and PID. */
    private List<ValueKey> vehicleValues(ValueStore store) {
        List<ValueKey> out = new ArrayList<>();
        for (ValueKey k : selected) {
            ValueDefinition d = store.definition(k.service(), k.pid(), k.field());
            if (d != null && d.source() == ValueDefinition.Source.SENSOR) {
                continue;
            }
            boolean listed = false;
            for (ValueKey o : out) {
                listed |= o.service() == k.service() && o.pid() == k.pid();
            }
            if (!listed) {
                out.add(k);
            }
        }
        return out;
    }

    /** Stops observing; events already queued are dropped. Safe to call twice. */
    public void stop() {
        generation++;
        if (subscription != null) {
            subscription.cancel();
            subscription = null;
        }
    }

    /** True while observing. */
    public boolean isObserving() {
        return subscription != null;
    }

    private boolean wantedPid(int service, int pid) {
        for (ValueKey k : selected) {
            if ((service == ValueStore.ANY || k.service() == service) && (pid == ValueStore.ANY || k.pid() == pid)) {
                return true;
            }
        }
        return false;
    }

    private boolean wanted(ValueKey key) {
        for (ValueKey k : selected) {
            if (ValueSelection.matches(k, key)) {
                return true;
            }
        }
        return false;
    }
}
