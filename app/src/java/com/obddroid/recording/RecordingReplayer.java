package com.obddroid.recording;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

/**
 * Plays a {@link Recording} back into a {@link ValueStore} in time order (docs/ui-spec.md 3.9,
 * the FILE operating mode). The caller drives the pace: call {@link #advanceTo} with the time
 * since replay began (for example from a main-thread timer), or {@link #replayAll()} to load
 * every sample at once. Nothing is sent to a vehicle.
 *
 * <p>Custom and sensor channels whose definition the store does not know are registered first,
 * so their labels and units show. Values go in as replayed values that keep the reporting ECU from
 * the channel key, so the store files them under the same key they were recorded from. Not
 * thread-safe; use it from one thread.
 */
public final class RecordingReplayer {

    private final Recording recording;
    private final ValueStore store;
    private final java.util.List<Recording.Sample> ordered;
    private int next;
    private boolean prepared;

    public RecordingReplayer(Recording recording, ValueStore store) {
        if (recording == null || store == null) {
            throw new NullPointerException(recording == null ? "recording" : "store");
        }
        this.recording = recording;
        this.store = store;
        this.ordered = recording.samplesInTimeOrder();
    }

    /**
     * Puts every sample recorded at or before {@code offsetMillis} that has not been replayed yet
     * into the store, oldest first; samples recorded at the same moment go in together.
     *
     * @return how many samples went in
     */
    public int advanceTo(long offsetMillis) {
        prepare();
        int count = 0;
        while (next < ordered.size() && ordered.get(next).offsetMillis() <= offsetMillis) {
            long at = ordered.get(next).offsetMillis();
            java.util.List<DecodedValue> batch = new java.util.ArrayList<>();
            while (next < ordered.size() && ordered.get(next).offsetMillis() == at) {
                batch.add(toValue(ordered.get(next)));
                next++;
            }
            store.putAll(batch);
            count += batch.size();
        }
        return count;
    }

    /** Puts every remaining sample into the store, in time order. */
    public int replayAll() {
        return advanceTo(Long.MAX_VALUE);
    }

    /** True when every sample has been replayed. */
    public boolean isFinished() {
        return next >= ordered.size();
    }

    /** Time of the next sample to replay, or -1 when finished. */
    public long nextOffsetMillis() {
        return isFinished() ? -1L : ordered.get(next).offsetMillis();
    }

    /** Starts again from the first sample. */
    public void rewind() {
        next = 0;
    }

    private void prepare() {
        if (prepared) {
            return;
        }
        prepared = true;
        for (Recording.Channel c : recording.channels()) {
            ValueKey k = c.key();
            if (c.source() == ValueDefinition.Source.STANDARD || !ValueStore.isReserved(k.service(), k.pid())
                    || store.definition(k.service(), k.pid(), k.field()) != null) {
                continue;
            }
            store.register(ValueDefinition.builder(c.source(), k.service(), k.pid(), k.field())
                    .label(c.label())
                    .unitMetric(c.unitMetric())
                    .unitImperial(c.unitImperial())
                    .decimals(c.decimals())
                    .build());
        }
    }

    private DecodedValue toValue(Recording.Sample s) {
        Recording.Channel c = recording.channels().get(s.channel());
        ValueKey k = c.key();
        return DecodedValue.replayed(k.service(), k.pid(), k.field(), c.label(), c.unitMetric(), c.decimals(),
                s.value(), s.text(), k.ecu());
    }
}
