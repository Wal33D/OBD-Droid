package com.obddroid.ui.rows;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.ui.model.DisplayPreferences;

import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * What one live value's row shows (ui-spec 3.8 "value row", 2.4, 2.6): its label, the value
 * text in the chosen unit system and the device locale, the unit, the value's colour and the
 * selection flag. A value that is not available shows {@link #NOT_AVAILABLE} with its unit.
 */
public final class ValueRow {

    /** Shown for a value the vehicle does not deliver. */
    public static final String NOT_AVAILABLE = "n/a";

    private final String label;
    private final String valueText;
    private final String unit;
    private final int colour;
    private final boolean selected;
    private final boolean available;

    private ValueRow(String label, String valueText, String unit, int colour, boolean selected, boolean available) {
        this.label = label;
        this.valueText = valueText;
        this.unit = unit;
        this.colour = colour;
        this.selected = selected;
        this.available = available;
    }

    /**
     * Builds the row.
     *
     * @param value           the latest value
     * @param definitionLabel the value definition's label, or null
     * @param preferences     the user's display preferences for the value, or null
     * @param colour          the value's colour ({@code ValuePalette.colourFor}, which already
     *                        honours a stored colour)
     * @param system          the unit system of the {@code measure_system} setting
     * @param selected        the row is selected in selection mode
     * @param locale          the device locale, for decimal marks
     */
    public static ValueRow of(DecodedValue value, String definitionLabel, DisplayPreferences preferences, int colour,
            Units.UnitSystem system, boolean selected, Locale locale) {
        String label = firstNonBlank(preferences != null ? preferences.label() : null, definitionLabel, value.name());
        if (value.isAvailable() && value.hasNumber()) {
            Units.Measurement m = Units.convert(value.value(), value.unit(), system);
            return new ValueRow(label, format(m.value, value.decimals(), locale), orEmpty(m.unit), colour, selected, true);
        }
        if (value.isAvailable() && value.text() != null && !value.text().trim().isEmpty()) {
            // a text value, such as a fuel system status: shown as it is, without a unit
            return new ValueRow(label, value.text(), "", colour, selected, true);
        }
        String unit = value.unit() == null ? "" : orEmpty(Units.convert(0, value.unit(), system).unit);
        return new ValueRow(label, NOT_AVAILABLE, unit, colour, selected, false);
    }

    static String format(double number, int decimals, Locale locale) {
        NumberFormat f = NumberFormat.getNumberInstance(locale);
        int places = Math.max(0, decimals);
        f.setMinimumFractionDigits(places);
        f.setMaximumFractionDigits(places);
        f.setGroupingUsed(false);
        f.setRoundingMode(RoundingMode.HALF_UP);
        return f.format(number);
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.trim().isEmpty()) {
                return c;
            }
        }
        return "";
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    public String label() {
        return label;
    }

    public String valueText() {
        return valueText;
    }

    public String unit() {
        return unit;
    }

    public int colour() {
        return colour;
    }

    public boolean selected() {
        return selected;
    }

    /** False when the row shows {@link #NOT_AVAILABLE}. */
    public boolean available() {
        return available;
    }
}
