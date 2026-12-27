package com.obddroid.connection;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who needs the live data polling now, so that a screen that closes does not end it under a CSV
 * recording, and the end of a recording does not end it under a screen (obd-85fd).
 */
public final class LiveDataUsers {

    /** The screens that start the polling, and the recording, which only listens to it. */
    public enum User { LIVE_DATA, FUEL_ECONOMY, TRACK_MODE, RECORDING }

    private final Supplier<ObdLink> link;
    private final Set<User> users = EnumSet.noneOf(User.class);

    LiveDataUsers(Supplier<ObdLink> link) {
        this.link = link;
    }

    public synchronized void begin(User user) {
        users.add(user);
    }

    public synchronized boolean contains(User user) {
        return users.contains(user);
    }

    /** True while a screen or a recording needs the polling, so nothing else may stop it. */
    public synchronized boolean isNeeded() {
        return !users.isEmpty();
    }

    /**
     * For what stops {@code polling} without being one of its users, as the cleanup after a service
     * does (obd-cl1l).
     *
     * @return false if the polling goes on, because someone here needs it
     */
    public synchronized boolean stopUnlessNeeded(ObdLink polling) {
        if (isNeeded()) {
            return false;
        }
        polling.stopActivity();
        return true;
    }

    /**
     * Stops the polling, unless it is still needed: a screen leaves it to a running recording, and
     * a recording to a screen that is open.
     */
    public synchronized void end(User user) {
        users.remove(user);
        boolean needed = user == User.RECORDING ? !users.isEmpty() : users.contains(User.RECORDING);
        ObdLink current = link.get();
        if (!needed && current != null) {
            current.stopActivity();
        }
    }
}
