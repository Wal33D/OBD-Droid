package com.obddroid.ui.valueviews;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Carries store events for the selected values to a screen (docs/ui-spec.md 2.7). Events
 * arrive on the link's I/O thread; the feed hands them to an executor (the main thread's, on a
 * screen) and drops them there if the feed was stopped meanwhile, so nothing reaches a paused
 * screen. A cleared service is passed on as unavailable values.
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
        });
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
