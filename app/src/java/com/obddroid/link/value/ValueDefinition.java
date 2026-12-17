package com.obddroid.link.value;

import com.obddroid.link.decode.PidField;

import java.util.Locale;
import java.util.Objects;

/**
 * What a value means and how to show it (spec 2.2, C18): label, description, units, display
 * precision, range, mnemonic and how often to poll it. Standard PIDs get theirs from the PID
 * table ({@link #fromField}); custom formulas and phone sensors register their own (C19).
 */
public final class ValueDefinition {

    /** Where a value comes from. */
    public enum Source {
        /** A J1979 PID read from the vehicle. */
        STANDARD,
        /** A user formula, evaluated by the app; never sent on the wire (spec 6.4). */
        CUSTOM,
        /** A phone sensor (GPS, accelerometer); never sent on the wire (spec 6.4). */
        SENSOR
    }

    private final Source source;
    private final int service;
    private final int pid;
    private final String field;
    private final String label;
    private final String description;
    private final String mnemonic;
    private final String unitMetric;
    private final String unitImperial;
    private final int decimals;
    private final double min;
    private final double max;
    private final long pollPeriodMillis;
    private final String formula;

    private ValueDefinition(Builder b) {
        this.source = b.source;
        this.service = b.service;
        this.pid = b.pid;
        this.field = b.field;
        this.label = b.label;
        this.description = b.description;
        this.mnemonic = b.mnemonic;
        this.unitMetric = b.unitMetric;
        this.unitImperial = b.unitImperial;
        this.decimals = b.decimals;
        this.min = b.min;
        this.max = b.max;
        this.pollPeriodMillis = b.pollPeriodMillis;
        this.formula = b.formula;
    }

    public static Builder builder(Source source, int service, int pid, String field) {
        return new Builder(source, service, pid, field);
    }

    /** The definition of one standard PID field, from the shipped table (Service 01). */
    public static ValueDefinition fromField(int service, PidField f) {
        return builder(Source.STANDARD, service, f.pid(), f.key())
                .label(f.name())
                .unitMetric(f.unit())
                .decimals(f.decimals())
                .range(f.minValue(), f.maxValue())
                .mnemonic(String.format(Locale.ROOT, "%02X_%s", f.pid(), f.key()).toUpperCase(Locale.ROOT))
                .build();
    }

    public Source source() {
        return source;
    }

    public int service() {
        return service;
    }

    public int pid() {
        return pid;
    }

    public String field() {
        return field;
    }

    public String label() {
        return label;
    }

    /** Longer text, or null. */
    public String description() {
        return description;
    }

    /** A short identifier for CSV and MQTT field names, or null. */
    public String mnemonic() {
        return mnemonic;
    }

    /** Metric unit, or the empty string. */
    public String unitMetric() {
        return unitMetric;
    }

    /** Imperial unit, or null when the unit converts by the standard table or not at all (spec 6.3). */
    public String unitImperial() {
        return unitImperial;
    }

    public int decimals() {
        return decimals;
    }

    /** Lowest expected value in metric units, or NaN if unknown. */
    public double min() {
        return min;
    }

    /** Highest expected value in metric units, or NaN if unknown. */
    public double max() {
        return max;
    }

    /** How often to poll; 0 means the poller's default (spec 5.2). */
    public long pollPeriodMillis() {
        return pollPeriodMillis;
    }

    /** The user formula text for custom values (evaluated by the app, spec 6.4), else null. */
    public String formula() {
        return formula;
    }

    public ValueKey key() {
        return ValueKey.of(service, pid, field);
    }

    @Override
    public String toString() {
        return source + " " + key() + " " + label;
    }

    public static final class Builder {
        private final Source source;
        private final int service;
        private final int pid;
        private final String field;
        private String label;
        private String description;
        private String mnemonic;
        private String unitMetric = "";
        private String unitImperial;
        private int decimals;
        private double min = Double.NaN;
        private double max = Double.NaN;
        private long pollPeriodMillis;
        private String formula;

        private Builder(Source source, int service, int pid, String field) {
            this.source = Objects.requireNonNull(source, "source");
            this.service = service;
            this.pid = pid;
            this.field = Objects.requireNonNull(field, "field");
            this.label = field;
        }

        public Builder label(String label) {
            this.label = label;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder mnemonic(String mnemonic) {
            this.mnemonic = mnemonic;
            return this;
        }

        public Builder unitMetric(String unit) {
            this.unitMetric = unit == null ? "" : unit;
            return this;
        }

        public Builder unitImperial(String unit) {
            this.unitImperial = unit;
            return this;
        }

        public Builder decimals(int decimals) {
            this.decimals = decimals;
            return this;
        }

        public Builder range(double min, double max) {
            this.min = min;
            this.max = max;
            return this;
        }

        public Builder pollPeriodMillis(long millis) {
            if (millis < 0) {
                throw new IllegalArgumentException("negative poll period");
            }
            this.pollPeriodMillis = millis;
            return this;
        }

        public Builder formula(String formula) {
            this.formula = formula;
            return this;
        }

        public ValueDefinition build() {
            return new ValueDefinition(this);
        }
    }
}
