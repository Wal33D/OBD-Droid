package com.obddroid.connection;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

/**
 * Listener bookkeeping shared by the {@link ObdLink} implementations. Every event goes through
 * the dispatch executor (the main thread in the app, a direct executor in tests).
 */
public abstract class AbstractObdLink implements ObdLink {

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Executor dispatch;
    private volatile ConnectionState state = ConnectionState.NONE;
    private volatile ConnectionMedium medium;

    protected AbstractObdLink(Executor dispatch) {
        this.dispatch = dispatch;
    }

    @Override
    public ConnectionMedium medium() {
        return medium;
    }

    protected void setMedium(ConnectionMedium medium) {
        this.medium = medium;
    }

    @Override
    public ConnectionState state() {
        return state;
    }

    /** Records the new state and tells the listeners, unless it did not change. */
    protected void setState(ConnectionState newState) {
        if (state == newState) {
            return;
        }
        state = newState;
        dispatch.execute(() -> {
            for (Listener l : listeners) {
                l.onConnectionState(newState);
            }
        });
    }

    protected void fireDeviceName(String name) {
        dispatch.execute(() -> {
            for (Listener l : listeners) {
                l.onDeviceName(name);
            }
        });
    }

    protected void fireMessage(String text) {
        dispatch.execute(() -> {
            for (Listener l : listeners) {
                l.onMessage(text);
            }
        });
    }

    protected void fireStatus(String status) {
        dispatch.execute(() -> {
            for (Listener l : listeners) {
                l.onStatus(status);
            }
        });
    }

    protected void fireEcuAddresses(Set<Integer> addresses) {
        Set<Integer> copy = Collections.unmodifiableSet(new TreeSet<>(addresses));
        dispatch.execute(() -> {
            for (Listener l : listeners) {
                l.onEcuAddresses(copy);
            }
        });
    }

    /** Runs a result callback through the dispatch executor. */
    protected <T> void deliver(Callback<T> callback, T result) {
        if (callback != null) {
            dispatch.execute(() -> callback.onResult(result));
        }
    }

    @Override
    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    @Override
    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }
}
