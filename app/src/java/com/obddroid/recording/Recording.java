package com.obddroid.recording;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The values of one session, kept so they can be saved, loaded, replayed and exported
 * (docs/ui-spec.md 3.9). A recording has channels (one per value: key, label, units, decimals)
 * and samples (time since the start, channel, number or text). Immutable; build one with
 * {@link Builder} or read one with {@link RecordingFile}.
 */
public final class Recording {

    /** One recorded value: what it is and how it is shown. */
    public static final class Channel {
        /**
         * The most decimals a channel keeps. A double holds 15 to 17 significant digits, so more
         * decimals than this show nothing new, and a very large count makes formatting a number
         * run out of memory.
         */
        public static final int MAX_DECIMALS = 15;

        private final ValueKey key;
        private final String shownLabel;
        private final String unitMetric;
        private final String unitImperial;
        private final int decimals;
        private final ValueDefinition.Source origin;

        /**
         * @param unitMetric the unit of the recorded numbers (they are metric), or empty
         * @param unitImperial the definition's imperial unit, or null
         * @param decimals how many decimals the numbers are shown with; a value outside 0 to
         *     {@link #MAX_DECIMALS} is brought to the nearer end of that range
         */
        public Channel(ValueKey key, String label, String unitMetric, String unitImperial, int decimals,
                ValueDefinition.Source source) {
            this.key = Objects.requireNonNull(key, "key");
            this.shownLabel = label == null ? key.field() : label;
            this.unitMetric = unitMetric == null ? "" : unitMetric;
            this.unitImperial = unitImperial;
            this.decimals = Math.max(0, Math.min(MAX_DECIMALS, decimals));
            this.origin = source == null ? ValueDefinition.Source.STANDARD : source;
        }

        public ValueKey key() {
            return key;
        }

        public String label() {
            return shownLabel;
        }

        public String unitMetric() {
            return unitMetric;
        }

        public String unitImperial() {
            return unitImperial;
        }

        public int decimals() {
            return decimals;
        }

        public ValueDefinition.Source source() {
            return origin;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Channel)) {
                return false;
            }
            Channel c = (Channel) o;
            return key.equals(c.key) && shownLabel.equals(c.shownLabel) && unitMetric.equals(c.unitMetric)
                    && Objects.equals(unitImperial, c.unitImperial) && decimals == c.decimals && origin == c.origin;
        }

        @Override
        public int hashCode() {
            return Objects.hash(key, shownLabel, unitMetric, unitImperial, decimals, origin);
        }

        @Override
        public String toString() {
            return key + " " + shownLabel + " [" + unitMetric + "]";
        }
    }

    /** One value at one moment. */
    public static final class Sample {
        private final long offsetMillis;
        private final int channel;
        private final double value;
        private final String text;

        /**
         * @param offsetMillis time since the start of the recording, 0 or more
         * @param channel index into {@link #channels()}
         * @param number the number in metric units, or NaN
         * @param text text form, or null; NaN with no text records "not available"
         */
        public Sample(long offsetMillis, int channel, double number, String text) {
            if (offsetMillis < 0) {
                throw new IllegalArgumentException("negative offset: " + offsetMillis);
            }
            this.offsetMillis = offsetMillis;
            this.channel = channel;
            this.value = number;
            this.text = text;
        }

        public long offsetMillis() {
            return offsetMillis;
        }

        public int channel() {
            return channel;
        }

        public double value() {
            return value;
        }

        public boolean hasNumber() {
            return !Double.isNaN(value);
        }

        public String text() {
            return text;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Sample)) {
                return false;
            }
            Sample s = (Sample) o;
            return offsetMillis == s.offsetMillis && channel == s.channel
                    && Double.compare(value, s.value) == 0 && Objects.equals(text, s.text);
        }

        @Override
        public int hashCode() {
            return Objects.hash(offsetMillis, channel, value, text);
        }

        @Override
        public String toString() {
            return "+" + offsetMillis + "ms #" + channel + "=" + (hasNumber() ? String.valueOf(value) : text);
        }
    }

    private final long startedAtEpochMillis;
    private final List<Channel> channels;
    private final List<Sample> samples;

    private Recording(long startedAtEpochMillis, List<Channel> channels, List<Sample> samples) {
        this.startedAtEpochMillis = startedAtEpochMillis;
        this.channels = Collections.unmodifiableList(new ArrayList<>(channels));
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        for (Sample s : this.samples) {
            if (s.channel < 0 || s.channel >= this.channels.size()) {
                throw new IllegalArgumentException("sample names channel " + s.channel + " of " + this.channels.size());
            }
        }
    }

    /** Wall-clock time the recording started, in milliseconds since the epoch. */
    public long startedAtEpochMillis() {
        return startedAtEpochMillis;
    }

    public List<Channel> channels() {
        return channels;
    }

    /** Samples in the order they were added (not necessarily time order). */
    public List<Sample> samples() {
        return samples;
    }

    /** Samples in time order; samples at the same time keep their recorded order. */
    public List<Sample> samplesInTimeOrder() {
        List<Sample> sorted = new ArrayList<>(samples);
        Collections.sort(sorted, (a, b) -> Long.compare(a.offsetMillis, b.offsetMillis));
        return sorted;
    }

    /** Time of the last sample, or 0 when there are none. */
    public long durationMillis() {
        long d = 0;
        for (Sample s : samples) {
            d = Math.max(d, s.offsetMillis);
        }
        return d;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Recording)) {
            return false;
        }
        Recording r = (Recording) o;
        return startedAtEpochMillis == r.startedAtEpochMillis && channels.equals(r.channels) && samples.equals(r.samples);
    }

    @Override
    public int hashCode() {
        return Objects.hash(startedAtEpochMillis, channels, samples);
    }

    /** Builds a recording. Not thread-safe. */
    public static final class Builder {
        private final long startedAtEpochMillis;
        private final List<Channel> channels = new ArrayList<>();
        private final Map<ValueKey, Integer> index = new HashMap<>();
        private final List<Sample> samples = new ArrayList<>();

        public Builder(long startedAtEpochMillis) {
            this.startedAtEpochMillis = startedAtEpochMillis;
        }

        /** Adds a channel, or returns the index of the channel already added for its key. */
        public int channel(Channel channel) {
            Integer i = index.get(channel.key());
            if (i != null) {
                return i;
            }
            channels.add(channel);
            index.put(channel.key(), channels.size() - 1);
            return channels.size() - 1;
        }

        /** The index of the channel for a key, or -1. */
        public int indexOf(ValueKey key) {
            Integer i = index.get(key);
            return i == null ? -1 : i;
        }

        public Builder sample(long offsetMillis, int channel, double value, String text) {
            samples.add(new Sample(offsetMillis, channel, value, text));
            return this;
        }

        public int sampleCount() {
            return samples.size();
        }

        public Recording build() {
            return new Recording(startedAtEpochMillis, channels, samples);
        }
    }
}
