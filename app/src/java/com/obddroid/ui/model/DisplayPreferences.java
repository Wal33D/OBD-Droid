package com.obddroid.ui.model;

import com.obddroid.link.value.ValueDefinition;

import java.util.Objects;

/**
 * What the user changed about how one value is shown (docs/ui-spec.md 2.4): its colour, its
 * label and the scale used by gauges and the head-up display. Every field is optional; an unset
 * field falls back to the default named in its getter. Immutable.
 *
 * <p>Whether a value is shown in the list is not kept here: that is the {@code data_items}
 * setting (ui-spec 3.2).
 */
public final class DisplayPreferences {

    /** Nothing changed: every field at its default. */
    public static final DisplayPreferences NONE = new DisplayPreferences(null, null, Double.NaN, Double.NaN);

    private final Integer colour;
    private final String label;
    private final double scaleMin;
    private final double scaleMax;

    /**
     * @param colour ARGB colour, or null for the palette colour
     * @param label label, or null or blank for the definition's label
     * @param scaleMin scale minimum in metric units, or NaN for the definition's
     * @param scaleMax scale maximum in metric units, or NaN for the definition's
     */
    public DisplayPreferences(Integer colour, String label, double scaleMin, double scaleMax) {
        this.colour = colour;
        this.label = label == null || label.trim().isEmpty() ? null : label.trim();
        this.scaleMin = finiteOrNaN(scaleMin);
        this.scaleMax = finiteOrNaN(scaleMax);
    }

    /** The chosen ARGB colour, or null to use the palette (ui-spec 2.5). */
    public Integer colour() {
        return colour;
    }

    /** The chosen label, or null to use {@link ValueDefinition#label()}. */
    public String label() {
        return label;
    }

    /** The chosen scale minimum in metric units, or NaN. */
    public double scaleMin() {
        return scaleMin;
    }

    /** The chosen scale maximum in metric units, or NaN. */
    public double scaleMax() {
        return scaleMax;
    }

    /** True when no field is set. */
    public boolean isEmpty() {
        return colour == null && label == null && Double.isNaN(scaleMin) && Double.isNaN(scaleMax);
    }

    /** The label to show: the chosen one, else the definition's, else {@code fallback}. */
    public String labelFor(ValueDefinition definition, String fallback) {
        if (label != null) {
            return label;
        }
        if (definition != null && definition.label() != null) {
            return definition.label();
        }
        return fallback;
    }

    public DisplayPreferences withColour(Integer newColour) {
        return new DisplayPreferences(newColour, label, scaleMin, scaleMax);
    }

    public DisplayPreferences withLabel(String newLabel) {
        return new DisplayPreferences(colour, newLabel, scaleMin, scaleMax);
    }

    public DisplayPreferences withScale(double min, double max) {
        return new DisplayPreferences(colour, label, min, max);
    }

    /**
     * True when the chosen scale can be stored: each end unset or finite, and when both are set,
     * the minimum below the maximum (ui-spec 3.6, UI-DISP-03) as a gauge sees them
     * ({@link ScaleRange#drawable}).
     */
    public boolean hasValidScale() {
        return Double.isNaN(scaleMin) || Double.isNaN(scaleMax) || ScaleRange.drawable(scaleMin, scaleMax);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DisplayPreferences)) {
            return false;
        }
        DisplayPreferences p = (DisplayPreferences) o;
        return Objects.equals(colour, p.colour) && Objects.equals(label, p.label)
                && Double.compare(scaleMin, p.scaleMin) == 0 && Double.compare(scaleMax, p.scaleMax) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(colour, label, scaleMin, scaleMax);
    }

    @Override
    public String toString() {
        return "DisplayPreferences{colour=" + (colour == null ? "default" : String.format(java.util.Locale.ROOT, "#%08X", colour))
                + ", label=" + label + ", scale=" + scaleMin + ".." + scaleMax + "}";
    }

    private static double finiteOrNaN(double v) {
        return Double.isInfinite(v) ? Double.NaN : v;
    }
}
