package com.obddroid.link;

/**
 * Source of time for every timeout in the link layer. Production code uses {@link #SYSTEM};
 * tests inject a {@link VirtualClock} so that no test ever sleeps.
 */
public interface Clock {

    /** Monotonic milliseconds. Only differences between two readings are meaningful. */
    long nowMillis();

    /** Wall-clock-independent monotonic clock backed by {@link System#nanoTime()}. */
    Clock SYSTEM = new Clock() {
        @Override
        public long nowMillis() {
            return System.nanoTime() / 1_000_000L;
        }
    };
}
