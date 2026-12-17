package com.obddroid.link.poll;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which Service 01 PIDs to poll and how often (spec 5.2, C6), with an optional focus PID that
 * is then polled exclusively. Immutable.
 *
 * <p>PIDs outside 00–FF (custom and sensor values, spec 6.4) may be listed; the poller never
 * sends them.
 */
public final class PollPlan {

    /** Default period of a PID (spec 5.2). */
    public static final long DEFAULT_PERIOD_MILLIS = 1_000L;
    /** Default period of the fast PIDs 0C (rpm), 0D (speed) and 11 (throttle) (spec 5.2). */
    public static final long FAST_PERIOD_MILLIS = 200L;
    /** No focus PID. */
    public static final int NO_FOCUS = -1;

    private final Map<Integer, Long> periods;
    private final int focusPid;
    private final long focusPeriodMillis;

    private PollPlan(Map<Integer, Long> periods, int focusPid, long focusPeriodMillis) {
        this.periods = Collections.unmodifiableMap(new LinkedHashMap<>(periods));
        this.focusPid = focusPid;
        this.focusPeriodMillis = focusPeriodMillis;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The default period of a PID: fast for 0C, 0D and 11, else one second. */
    public static long defaultPeriod(int pid) {
        return pid == 0x0C || pid == 0x0D || pid == 0x11 ? FAST_PERIOD_MILLIS : DEFAULT_PERIOD_MILLIS;
    }

    /** PIDs and their periods, in the order they were added. */
    public Map<Integer, Long> periods() {
        return periods;
    }

    /** The focus PID, or {@link #NO_FOCUS}. */
    public int focusPid() {
        return focusPid;
    }

    /** The focus PID's period; 0 polls it back to back. */
    public long focusPeriodMillis() {
        return focusPeriodMillis;
    }

    public boolean hasFocus() {
        return focusPid != NO_FOCUS;
    }

    /** This plan with a focus PID, polled back to back. */
    public PollPlan withFocus(int pid) {
        return withFocus(pid, 0L);
    }

    /** This plan with a focus PID polled every {@code periodMillis}. */
    public PollPlan withFocus(int pid, long periodMillis) {
        if (periodMillis < 0) {
            throw new IllegalArgumentException("negative period");
        }
        return new PollPlan(periods, pid, periodMillis);
    }

    /** This plan without its focus PID. */
    public PollPlan withoutFocus() {
        return new PollPlan(periods, NO_FOCUS, 0L);
    }

    @Override
    public String toString() {
        return "PollPlan" + periods + (hasFocus() ? " focus " + Integer.toHexString(focusPid) : "");
    }

    public static final class Builder {
        private final Map<Integer, Long> periods = new LinkedHashMap<>();
        private int focusPid = NO_FOCUS;
        private long focusPeriodMillis;

        /** Adds a PID with its default period. */
        public Builder add(int pid) {
            return add(pid, defaultPeriod(pid));
        }

        /** Adds a PID; {@code periodMillis} 0 means its default period. */
        public Builder add(int pid, long periodMillis) {
            if (periodMillis < 0) {
                throw new IllegalArgumentException("negative period");
            }
            periods.put(pid, periodMillis == 0 ? defaultPeriod(pid) : periodMillis);
            return this;
        }

        public Builder focus(int pid) {
            return focus(pid, 0L);
        }

        public Builder focus(int pid, long periodMillis) {
            if (periodMillis < 0) {
                throw new IllegalArgumentException("negative period");
            }
            this.focusPid = pid;
            this.focusPeriodMillis = periodMillis;
            return this;
        }

        public PollPlan build() {
            return new PollPlan(periods, focusPid, focusPeriodMillis);
        }
    }
}
