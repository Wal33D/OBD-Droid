package com.obddroid.ui.model;

import com.obddroid.link.value.ValueDefinition;

/**
 * The scale a gauge or head-up row uses for one value (docs/ui-spec.md 2.4).
 *
 * <p>Each end is the user's choice when set, else the definition's minimum or maximum. When
 * the result is not a usable range (an end unknown, both ends 0, or both equal) the range is
 * derived from the values seen: it starts at the first value and widens as values arrive. Not
 * thread-safe; use it on the screen's thread.
 */
public final class ScaleRange {

    private final boolean fixed;
    private double min;
    private double max;
    private boolean seen;

    private ScaleRange(boolean fixed, double min, double max) {
        this.fixed = fixed;
        this.min = min;
        this.max = max;
    }

    /**
     * @param preferences the value's display preferences, or null
     * @param definition the value's definition, or null if unknown
     */
    public static ScaleRange of(DisplayPreferences preferences, ValueDefinition definition) {
        double lo = Double.NaN;
        double hi = Double.NaN;
        if (preferences != null) {
            lo = preferences.scaleMin();
            hi = preferences.scaleMax();
        }
        if (Double.isNaN(lo) && definition != null) {
            lo = definition.min();
        }
        if (Double.isNaN(hi) && definition != null) {
            hi = definition.max();
        }
        boolean usable = !Double.isNaN(lo) && !Double.isNaN(hi) && !Double.isInfinite(lo)
                && !Double.isInfinite(hi) && lo < hi;
        return usable ? new ScaleRange(true, lo, hi) : new ScaleRange(false, Double.NaN, Double.NaN);
    }

    /** True when the range comes from preferences or the definition, not from values seen. */
    public boolean isFixed() {
        return fixed;
    }

    /** True when the range has ends: always for a fixed range, after the first value otherwise. */
    public boolean isKnown() {
        return fixed || seen;
    }

    /** Widens a derived range to take in a value; a fixed range and NaN values are left alone. */
    public void include(double value) {
        if (fixed || Double.isNaN(value) || Double.isInfinite(value)) {
            return;
        }
        if (!seen) {
            min = value;
            max = value;
            seen = true;
        } else {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
    }

    /** The lower end, or NaN before the first value of a derived range. */
    public double min() {
        return min == max ? min - pad(min) : min;
    }

    /** The upper end, or NaN before the first value of a derived range. */
    public double max() {
        return min == max ? max + pad(max) : max;
    }

    /** A derived range of one value still needs a width: 10 % of the value, at least 1. */
    private static double pad(double v) {
        return Math.max(1.0, Math.abs(v) * 0.1);
    }
}
