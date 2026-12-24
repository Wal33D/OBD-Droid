package com.obddroid.ui.valueviews;

import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.model.ScaleRange;

/**
 * What the dial of one gauge card shows (docs/ui-spec.md 3.3). The grid reuses a card for
 * another value as it scrolls, so every {@link #show} sets the whole dial from the value it is
 * given: a value without a scale gets a dial without tick labels, and a value without a number
 * gets a dial without a needle. Nothing of the value the card showed before stays.
 *
 * <p>For one value the needle still stays where it was while the value is "n/a": the value keeps
 * its last number ({@link ShownValue#needle}). No views here, so plain unit tests can run it.
 * Not thread-safe: use it on the screen's thread.
 */
final class GaugeFace {

    /** The dial, as the face drives it. */
    interface Dial {
        /** The limits of the scale and its tick labels; both finite and {@code lo < hi}. */
        void scale(float lo, float hi);

        /** No scale: no tick labels. */
        void noScale();

        /** The needle, drawn at {@code at}: it glides there when {@code animate}, else it jumps. */
        void needle(float at, boolean animate);

        /** No needle. */
        void noNeedle();
    }

    private final Dial dial;
    private ValueKey key;
    private float lo = Float.NaN;
    private float hi = Float.NaN;
    private boolean needleShown;

    /** Starts as an empty dial: no scale and no needle. */
    GaugeFace(Dial dial) {
        this.dial = dial;
        dial.noScale();
        dial.noNeedle();
    }

    /**
     * Shows the value's own scale and needle, or none.
     *
     * @param animate glide to the new place; only done for the value the dial already shows, on
     *     an unchanged scale, when a needle is there to glide
     */
    void show(ShownValue v, Units.UnitSystem system, boolean animate) {
        boolean sameValue = v.key().equals(key);
        key = v.key();

        double low = v.scaleMin(system);
        double high = v.scaleMax(system);
        // decided on the float numbers the dial is given, in the units shown; false for NaN ends
        boolean scaled = ScaleRange.drawable(low, high);
        float min = (float) low;
        float max = (float) high;
        boolean rescaled = false;
        if (!scaled) {
            if (!Float.isNaN(lo)) {
                lo = Float.NaN;
                hi = Float.NaN;
                dial.noScale();
            }
        } else if (min != lo || max != hi) {
            lo = min;
            hi = max;
            rescaled = true;
            dial.scale(lo, hi);
        }

        double needle = v.needle(system);
        if (!scaled || Double.isNaN(needle)) {
            if (needleShown) {
                needleShown = false;
                dial.noNeedle();
            }
        } else {
            dial.needle((float) needle, animate && sameValue && needleShown && !rescaled);
            needleShown = true;
        }
    }
}
