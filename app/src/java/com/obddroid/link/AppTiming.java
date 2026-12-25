package com.obddroid.link;

/**
 * App-side adaptive timing (spec 4.4, quirk Q-10): with {@code ATAT0} the app sets the
 * adapter's reply wait {@code ATST hh} (hh × 4 ms) itself.
 *
 * <ul>
 *   <li>After a {@code NO DATA} on a PID that answered before, the wait is doubled (up to
 *       {@code FF}) and sent before the next request.</li>
 *   <li>After every {@value #SAMPLES} answers it is lowered toward the slowest observed reply
 *       plus a margin, never below {@code 05} (20 ms).</li>
 *   <li>A reset puts the adapter back on its default, but the car is still the same: a value
 *       other than the default is sent again ({@link #onAdapterReset}).</li>
 * </ul>
 * The observed time includes the adapter's own wait after the last ECU frame, so in practice
 * it lowers the value only when the adapter answers faster than its current setting.
 */
final class AppTiming {

    static final int MIN_ATST = 0x05;
    static final int DEFAULT_ATST = 0x32;
    static final int MAX_ATST = 0xFF;
    static final int SAMPLES = 10;
    static final long MARGIN_MILLIS = 25;

    private int current = DEFAULT_ATST;
    private int pending = -1;
    private long worstMillis;
    private int samples;

    /** The {@code ATST} value in effect. */
    int current() {
        return current;
    }

    /** The adapter's reply wait in milliseconds. */
    long adapterTimeoutMillis() {
        return current * 4L;
    }

    void onAnswer(long elapsedMillis) {
        worstMillis = Math.max(worstMillis, elapsedMillis);
        if (++samples < SAMPLES) {
            return;
        }
        int target = (int) Math.ceil((worstMillis + MARGIN_MILLIS) / 4.0);
        target = Math.max(MIN_ATST, Math.min(MAX_ATST, target));
        samples = 0;
        worstMillis = 0;
        if (target < current) {
            current = target;
            pending = target;
        }
    }

    void onNoDataAfterAnswer() {
        int raised = Math.min(MAX_ATST, current * 2);
        samples = 0;
        worstMillis = 0;
        if (raised > current) {
            current = raised;
            pending = raised;
        }
    }

    /** The adapter is back on {@link #DEFAULT_ATST}: any other value has to be sent again. */
    void onAdapterReset() {
        pending = current == DEFAULT_ATST ? -1 : current;
    }

    /** The value to send before the next request, or -1; clears it. */
    int takePending() {
        int p = pending;
        pending = -1;
        return p;
    }
}
