package com.obddroid.link;

/**
 * A clock that only moves when told to. The scripted transport advances it while a reader
 * waits, so timeouts can be tested without real delays.
 */
public final class VirtualClock implements Clock {

    private long now;

    public VirtualClock() {
        this(0L);
    }

    public VirtualClock(long startMillis) {
        this.now = startMillis;
    }

    @Override
    public synchronized long nowMillis() {
        return now;
    }

    /** Moves time forward. Negative amounts are ignored. */
    public synchronized void advance(long millis) {
        if (millis > 0) {
            now += millis;
        }
    }
}
