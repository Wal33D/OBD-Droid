package com.obddroid.connection;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who needs the live data polling now: the open screens that start it, and a CSV recording, which
 * only listens to it. With the last of them it stops, so a screen that closes does not end it under
 * a recording, and the end of a recording does not end it under a screen (obd-85fd).
 *
 * <p>A user is the screen or the recording itself, not its kind: a new screen can be in front
 * before Android destroys the old one, whose end is then not the new one's (obd-zfce).
 */
public final class LiveDataUsers {

    private final Supplier<ObdLink> link;
    private final Set<Object> users = Collections.newSetFromMap(new IdentityHashMap<>());

    LiveDataUsers(Supplier<ObdLink> link) {
        this.link = link;
    }

    /** @param user to be given to {@link #end} when it closes, however it closes */
    public synchronized void begin(Object user) {
        users.add(user);
    }

    /** True while a screen or a recording needs the polling, so nothing else may stop it. */
    public synchronized boolean isNeeded() {
        return !users.isEmpty();
    }

    /**
     * {@code user} is gone. Stops the polling if that was the last one. Does nothing for one that
     * is not in use, so a screen may say it both when it finishes and when it is destroyed.
     */
    public synchronized void end(Object user) {
        ObdLink current = link.get();
        if (users.remove(user) && current != null) {
            stopUnlessNeeded(current);
        }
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
}
