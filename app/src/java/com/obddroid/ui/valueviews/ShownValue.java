package com.obddroid.ui.valueviews;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.model.DisplayPreferences;
import com.obddroid.ui.model.ScaleRange;

import java.util.Locale;

/**
 * One selected value as a gauge or a head-up row shows it (docs/ui-spec.md 3.3, 3.4): label,
 * colour, scale, the text to write and where the needle points.
 *
 * <p>Numbers are kept in metric units, as the store holds them, and converted when read, so a
 * change of the unit setting applies at once (2.6). A value that is not available, or has no
 * number, shows {@link ValueFormat#NOT_AVAILABLE} and leaves the needle where it was. The chart
 * never reads display text; neither does this class. Not thread-safe: use it on the screen's
 * thread.
 */
public final class ShownValue {

    private final ValueKey key;
    private final String label;
    private final int colour;
    private final ScaleRange scale;
    private String metricUnit;
    private int decimals;

    private double number = Double.NaN;
    private boolean everSeen;
    private boolean available;

    /**
     * @param definition the value's definition, or null when the store has none
     * @param preferences the value's display preferences, or null
     * @param colour ARGB colour (ui-spec 2.5)
     * @param fallbackLabel the label when neither preferences nor definition give one
     */
    public ShownValue(ValueKey key, ValueDefinition definition, DisplayPreferences preferences, int colour,
            String fallbackLabel) {
        this.key = key;
        DisplayPreferences p = preferences == null ? DisplayPreferences.NONE : preferences;
        this.label = p.labelFor(definition, fallbackLabel == null ? key.toString() : fallbackLabel);
        this.colour = colour;
        this.scale = ScaleRange.of(p, definition);
        this.metricUnit = definition == null ? "" : nonNull(definition.unitMetric());
        this.decimals = definition == null ? 0 : definition.decimals();
    }

    public ValueKey key() {
        return key;
    }

    public String label() {
        return label;
    }

    /** ARGB. */
    public int colour() {
        return colour;
    }

    /**
     * Takes a new reading. A reading with a number moves the value (and widens a derived scale);
     * one without (not available, or text only) marks the value "n/a" and keeps the old number
     * for the needle.
     */
    public void update(DecodedValue value) {
        if (value == null) {
            return;
        }
        if (metricUnit.isEmpty() && value.unit() != null) {
            metricUnit = value.unit();
        }
        if (decimals <= 0 && value.decimals() > 0) {
            decimals = value.decimals();
        }
        if (value.hasNumber()) {
            number = value.value();
            everSeen = true;
            available = true;
            scale.include(number);
        } else {
            available = false;
            everSeen = true;
        }
    }

    /** The value stopped answering, or the store cleared it: "n/a", needle unmoved. */
    public void markUnavailable() {
        available = false;
        everSeen = true;
    }

    /** True while the latest reading had a number. */
    public boolean isAvailable() {
        return available;
    }

    /** True when the needle has a place: a number was seen and the scale has ends. */
    public boolean hasNeedle() {
        return !Double.isNaN(number) && scale.isKnown();
    }

    /** The text to write: the number, "n/a", or a dash before the first reading. */
    public String text(Units.UnitSystem system, Locale locale) {
        if (!everSeen) {
            return ValueFormat.WAITING;
        }
        if (!available) {
            return ValueFormat.NOT_AVAILABLE;
        }
        return ValueFormat.number(Units.convert(number, metricUnit, system).value, decimals, locale);
    }

    /** The unit in the chosen system, or the empty string. */
    public String unit(Units.UnitSystem system) {
        return nonNull(Units.convert(0.0, metricUnit, system).unit);
    }

    /** The lower end of the scale in the chosen system; NaN before a derived scale has a value. */
    public double scaleMin(Units.UnitSystem system) {
        return convert(scale.min(), system);
    }

    /** The upper end of the scale in the chosen system; NaN before a derived scale has a value. */
    public double scaleMax(Units.UnitSystem system) {
        return convert(scale.max(), system);
    }

    /** True when the scale comes from the preferences or the definition. */
    public boolean hasFixedScale() {
        return scale.isFixed();
    }

    /**
     * Where the needle points, in the chosen system: the last number, pinned to the ends of the
     * scale (3.3). NaN when there is no needle yet.
     */
    public double needle(Units.UnitSystem system) {
        if (!hasNeedle()) {
            return Double.NaN;
        }
        double v = convert(number, system);
        double lo = scaleMin(system);
        double hi = scaleMax(system);
        return Math.max(lo, Math.min(hi, v));
    }

    /** True when the last number lies outside the scale, so the needle is pinned. */
    public boolean isPinned() {
        return hasNeedle() && (number < scale.min() || number > scale.max());
    }

    /** The last number in metric units, or NaN. Kept while the value is "n/a". */
    public double lastNumber() {
        return number;
    }

    /** The decimals the value is written with. */
    public int decimals() {
        return decimals;
    }

    private double convert(double metric, Units.UnitSystem system) {
        if (Double.isNaN(metric)) {
            return Double.NaN;
        }
        return Units.convert(metric, metricUnit, system).value;
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
