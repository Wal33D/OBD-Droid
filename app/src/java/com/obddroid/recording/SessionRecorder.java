package com.obddroid.recording;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

/**
 * Records the values of a session from a {@link ValueStore} (docs/ui-spec.md 3.9). Every value
 * that arrives between {@link #start()} and {@link #stop()} becomes a sample; time is measured
 * on the store's clock from the first value. Values with structured content (supported-PID
 * bitmaps, monitor status, fault codes) are left out: a recording holds numbers and text.
 * Thread-safe: the store calls in on the link's thread.
 */
public final class SessionRecorder {

    private final ValueStore store;
    private final long startedAtEpochMillis;
    private final ValueStore.Observer observer = new ValueStore.Observer() {
        @Override
        public void onValue(ValueKey key, DecodedValue value, long atMillis) {
            record(key, value, atMillis);
        }
    };

    private Recording.Builder builder;
    private ValueStore.Subscription subscription;
    private boolean active;
    private long firstAt = -1;

    /**
     * @param store the store to record from
     * @param startedAtEpochMillis wall-clock start time written into the recording
     */
    public SessionRecorder(ValueStore store, long startedAtEpochMillis) {
        if (store == null) {
            throw new NullPointerException("store");
        }
        this.store = store;
        this.startedAtEpochMillis = startedAtEpochMillis;
    }

    /** Starts recording; does nothing if already recording. */
    public void start() {
        synchronized (this) {
            if (active) {
                return;
            }
            builder = new Recording.Builder(startedAtEpochMillis);
            firstAt = -1;
            active = true;
        }
        ValueStore.Subscription s = store.observeAll(observer);
        synchronized (this) {
            if (active && subscription == null) {
                subscription = s;
                return;
            }
        }
        s.cancel(); // stopped (or restarted) while subscribing
    }

    public synchronized boolean isRecording() {
        return active;
    }

    /** How many samples are recorded so far. */
    public synchronized int sampleCount() {
        return builder == null ? 0 : builder.sampleCount();
    }

    /** Stops recording and returns what was recorded (empty if never started). */
    public Recording stop() {
        ValueStore.Subscription s;
        Recording.Builder b;
        synchronized (this) {
            s = subscription;
            subscription = null;
            active = false;
            b = builder == null ? new Recording.Builder(startedAtEpochMillis) : builder;
        }
        if (s != null) {
            s.cancel();
        }
        synchronized (this) {
            return b.build();
        }
    }

    private synchronized void record(ValueKey key, DecodedValue value, long atMillis) {
        if (!active) {
            return;
        }
        if (value.detail() != null) {
            return;
        }
        if (firstAt < 0) {
            firstAt = atMillis;
        }
        int channel = builder.indexOf(key);
        if (channel < 0) {
            channel = builder.channel(channelFor(key, value));
        }
        builder.sample(Math.max(0, atMillis - firstAt), channel, value.value(), value.text());
    }

    private Recording.Channel channelFor(ValueKey key, DecodedValue value) {
        ValueDefinition d = store.definition(key.service(), key.pid(), key.field());
        if (d == null) {
            return new Recording.Channel(key, value.name(), value.unit(), null, value.decimals(), null);
        }
        String unit = d.unitMetric().isEmpty() ? value.unit() : d.unitMetric();
        return new Recording.Channel(key, d.label(), unit, d.unitImperial(), d.decimals(), d.source());
    }
}
