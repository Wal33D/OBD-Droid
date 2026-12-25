package com.obddroid.ui.valuedisplay;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.DisplayPreferences;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ScaleRange;
import com.obddroid.ui.model.ValuePalette;
import com.obddroid.ui.valueviews.ValueFormat;

import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.Locale;

/**
 * The form behind the value display editor (docs/ui-spec.md 3.6): the label, scale minimum,
 * scale maximum and colour of one value, with Save, Reset and Cancel. Plain Java, so the
 * screen's rules are tested without a device.
 *
 * <p>Every field starts from what is stored for the value. An empty field means "use the
 * default" (ui-spec 2.4): the definition's label, the definition's range (or a range derived
 * from the values seen when the definition has none) and the palette colour; the screen shows
 * those defaults as hints. The scale is typed in the unit system chosen in settings and stored
 * in metric units, as {@link DisplayPreferences} keeps it. Numbers are read and written in the
 * device locale. It also gives the text of the value's current reading (2.6). Not thread-safe;
 * use it on the screen's thread.
 */
public final class ValueDisplayEditor {

    /** Why a field was refused. */
    public enum FieldError {
        /** The text is not a number in the device locale. */
        NOT_A_NUMBER,
        /** The minimum is not below the maximum. */
        MIN_NOT_BELOW_MAX,
        /** Only one end is set and the value has no standard range to take the other from. */
        NEEDS_BOTH_ENDS
    }

    /** The outcome of {@link #validate()}: an error per scale field, or the preferences to store. */
    public static final class Validation {
        private final FieldError minError;
        private final FieldError maxError;
        private final DisplayPreferences preferences;

        Validation(FieldError minError, FieldError maxError, DisplayPreferences preferences) {
            this.minError = minError;
            this.maxError = maxError;
            this.preferences = preferences;
        }

        public boolean isValid() {
            return minError == null && maxError == null;
        }

        /** The error of the minimum field, or null. */
        public FieldError minError() {
            return minError;
        }

        /** The error of the maximum field, or null. */
        public FieldError maxError() {
            return maxError;
        }

        /** What Save would store; null when not valid. */
        public DisplayPreferences preferences() {
            return preferences;
        }
    }

    private static final int MIN_FRACTION_SHOWN = 3;

    private final ValueKey key;
    private final ValueDefinition definition;
    private final DisplayPreferencesStore store;
    private final Units.UnitSystem system;
    private final Locale locale;
    private final DisplayPreferences stored;

    private final String initialMinText;
    private final String initialMaxText;

    private String labelText;
    private String minText;
    private String maxText;
    private Integer colour;

    /**
     * @param key the value being edited
     * @param definition its definition, or null when only a value is known
     * @param store where display preferences are kept
     * @param system the unit system the scale is shown and typed in
     * @param locale the locale numbers are read and written in
     */
    public ValueDisplayEditor(ValueKey key, ValueDefinition definition, DisplayPreferencesStore store,
            Units.UnitSystem system, Locale locale) {
        if (key == null || store == null) {
            throw new NullPointerException(key == null ? "key" : "store");
        }
        this.key = key;
        this.definition = definition;
        this.store = store;
        this.system = system == null ? Units.UnitSystem.METRIC : system;
        this.locale = locale == null ? Locale.getDefault() : locale;
        this.stored = store.get(key);
        this.labelText = stored.label() == null ? "" : stored.label();
        this.initialMinText = formatScale(stored.scaleMin());
        this.initialMaxText = formatScale(stored.scaleMax());
        this.minText = initialMinText;
        this.maxText = initialMaxText;
        this.colour = stored.colour();
    }

    public ValueKey key() {
        return key;
    }

    /** The value's definition, or null. */
    public ValueDefinition definition() {
        return definition;
    }

    // ---- defaults (ui-spec 2.4) ----------------------------------------------------------------

    /** The label used when the label field is empty: the definition's, else the key's field. */
    public String defaultLabel() {
        return DisplayPreferences.NONE.labelFor(definition, key.field());
    }

    /** The palette colour, used when no colour is chosen. ARGB. */
    public int defaultColour() {
        return ValuePalette.paletteColourFor(key);
    }

    /**
     * True when the value has no usable standard range (unknown, both ends 0, or equal), so an
     * empty scale is derived from the values seen.
     */
    public boolean isDefaultScaleAutomatic() {
        return !ScaleRange.of(DisplayPreferences.NONE, definition).isFixed();
    }

    /** The standard minimum in the display unit, as the screen shows it; empty when automatic. */
    public String defaultMinText() {
        return isDefaultScaleAutomatic() ? "" : formatScale(definition.min());
    }

    /** The standard maximum in the display unit, as the screen shows it; empty when automatic. */
    public String defaultMaxText() {
        return isDefaultScaleAutomatic() ? "" : formatScale(definition.max());
    }

    /** The unit the scale fields are typed in, or the empty string. */
    public String scaleUnit() {
        String metric = definition == null ? null : definition.unitMetric();
        if (metric == null || metric.isEmpty()) {
            return "";
        }
        String unit = Units.convert(0, metric, system).unit;
        return unit == null ? "" : unit;
    }

    // ---- the form ------------------------------------------------------------------------------

    /** True when anything is stored for the value, so Reset has something to remove. */
    public boolean hasStoredPreferences() {
        return !stored.isEmpty();
    }

    public String labelText() {
        return labelText;
    }

    public void setLabelText(String text) {
        labelText = text == null ? "" : text;
    }

    /** The minimum field: empty, or a number in the display unit and the device locale. */
    public String minText() {
        return minText;
    }

    public void setMinText(String text) {
        minText = text == null ? "" : text;
    }

    /** The maximum field: empty, or a number in the display unit and the device locale. */
    public String maxText() {
        return maxText;
    }

    public void setMaxText(String text) {
        maxText = text == null ? "" : text;
    }

    /** The chosen colour, or null for the palette colour. ARGB. */
    public Integer colour() {
        return colour;
    }

    public void setColour(Integer chosen) {
        colour = chosen;
    }

    /** The colour the value is drawn in with the form as it stands. ARGB. */
    public int effectiveColour() {
        return colour != null ? colour : defaultColour();
    }

    /** The label the value is shown with, with the form as it stands. */
    public String effectiveLabel() {
        String l = labelText.trim();
        return l.isEmpty() ? defaultLabel() : l;
    }

    // ---- Save, Reset, Cancel -------------------------------------------------------------------

    /**
     * Checks the scale fields (ui-spec 3.6, UI-DISP-03): each is empty or a number in the device
     * locale; the minimum must be below the maximum, taking an empty end from the standard
     * range; when the value has no standard range, both ends must be set or neither. Below means
     * below as the float numbers a gauge draws with ({@link ScaleRange#drawable}), so 100 to
     * 100.000001 is refused like 100 to 100.
     */
    public Validation validate() {
        FieldError minError = null;
        FieldError maxError = null;
        double min = Double.NaN;
        double max = Double.NaN;
        if (!minText.trim().isEmpty()) {
            min = minText.equals(initialMinText) ? stored.scaleMin() : toMetric(parse(minText));
            if (Double.isNaN(min)) {
                minError = FieldError.NOT_A_NUMBER;
            }
        }
        if (!maxText.trim().isEmpty()) {
            max = maxText.equals(initialMaxText) ? stored.scaleMax() : toMetric(parse(maxText));
            if (Double.isNaN(max)) {
                maxError = FieldError.NOT_A_NUMBER;
            }
        }
        boolean minSet = !minText.trim().isEmpty();
        boolean maxSet = !maxText.trim().isEmpty();
        if (minError == null && maxError == null && (minSet || maxSet)) {
            boolean automatic = isDefaultScaleAutomatic();
            double lo = minSet ? min : (automatic ? Double.NaN : definition.min());
            double hi = maxSet ? max : (automatic ? Double.NaN : definition.max());
            if (Double.isNaN(lo)) {
                minError = FieldError.NEEDS_BOTH_ENDS;
            } else if (Double.isNaN(hi)) {
                maxError = FieldError.NEEDS_BOTH_ENDS;
            } else if (!ScaleRange.drawable(lo, hi)) { // as the gauge sees the ends (obd-n9t)
                if (maxSet) {
                    maxError = FieldError.MIN_NOT_BELOW_MAX;
                } else {
                    minError = FieldError.MIN_NOT_BELOW_MAX;
                }
            }
        }
        if (minError != null || maxError != null) {
            return new Validation(minError, maxError, null);
        }
        return new Validation(null, null, new DisplayPreferences(colour, labelText, min, max));
    }

    /**
     * Stores the form if it is valid; every screen listening to the store redraws the value at
     * once. Nothing is stored when it is not valid.
     */
    public Validation save() {
        Validation v = validate();
        if (v.isValid()) {
            store.save(key, v.preferences());
        }
        return v;
    }

    /** Removes everything stored for the value, so it shows with its defaults everywhere. */
    public void reset() {
        store.reset(key);
    }

    // Cancel needs no method: the form only reaches the store through save() and reset().

    // ---- the current value (ui-spec 2.6) -------------------------------------------------------

    /** The reading under the key; for a key without an ECU, the newest from any ECU. Null when none. */
    public static DecodedValue reading(ValueStore values, ValueKey key) {
        DecodedValue v = values.get(key);
        if (v == null && key.ecu() == EcuMessage.UNKNOWN_ECU) {
            v = values.latest(key.service(), key.pid(), key.field());
        }
        return v;
    }

    /**
     * The value's reading as the "now" line shows it, or null before the first reading.
     *
     * <p>A value that is not available shows "n/a": the store no longer asks for its PID because
     * it stopped answering (the last reading is still stored, and is not the current one), or the
     * vehicle marked the reading so. A number is written as the gauges write it
     * ({@link ValueFormat}): the reading's decimals, the device locale, no grouping; then the unit
     * of the chosen unit system. A text reading is shown as it is.
     */
    public String currentText(ValueStore values) {
        if (values.isUnavailable(key.service(), key.pid())) {
            return ValueFormat.NOT_AVAILABLE;
        }
        DecodedValue v = reading(values, key);
        if (v == null) {
            return null;
        }
        if (!v.hasNumber()) {
            return v.text() != null ? v.text() : ValueFormat.NOT_AVAILABLE;
        }
        Units.Measurement shown = Units.convert(v.value(), v.unit(), system);
        String number = ValueFormat.number(shown.value, v.decimals(), locale);
        return shown.unit == null || shown.unit.isEmpty() ? number : number + " " + shown.unit;
    }

    /**
     * An observer for the value's service and PID that runs {@code changed} when
     * {@link #currentText} may have a new answer: a reading of the value arrived, its PID stopped
     * answering, the store was cleared, or the connection to the vehicle ended or was replaced.
     * {@code changed} runs on the thread that changed the store (ui-spec 2.7); the screen posts
     * from it to its own.
     */
    public ValueStore.Observer currentObserver(final Runnable changed) {
        return new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey arrived, DecodedValue value, long atMillis) {
                if (arrived.field().equals(key.field())) {
                    changed.run();
                }
            }

            @Override
            public void onUnavailable(int service, int pid) {
                changed.run();
            }

            @Override
            public void onCleared(int service) {
                changed.run();
            }

            @Override
            public void onVehicleValuesCleared() {
                changed.run();
            }
        };
    }

    // ---- numbers -------------------------------------------------------------------------------

    /** A metric scale end in the display unit, formatted in the device locale; empty for NaN. */
    String formatScale(double metric) {
        if (Double.isNaN(metric) || Double.isInfinite(metric)) {
            return "";
        }
        return numberFormat().format(toDisplay(metric));
    }

    /**
     * Reads a number typed in the device locale. The whole text must be the number; grouping
     * separators are refused. Keyboards that offer only an ASCII hyphen and full stop are
     * allowed for: in a locale with another minus sign or decimal separator, those are read as
     * the locale's. NaN when it does not parse or is not finite.
     */
    double parse(String text) {
        String t = text.trim();
        if (t.isEmpty()) {
            return Double.NaN;
        }
        NumberFormat f = numberFormat();
        double v = parseWhole(f, t);
        if (Double.isNaN(v) && f instanceof DecimalFormat) {
            java.text.DecimalFormatSymbols symbols = ((DecimalFormat) f).getDecimalFormatSymbols();
            String local = t.replace('-', symbols.getMinusSign()).replace('.', symbols.getDecimalSeparator());
            if (!local.equals(t)) {
                v = parseWhole(f, local);
            }
        }
        return v;
    }

    private static double parseWhole(NumberFormat f, String t) {
        ParsePosition at = new ParsePosition(0);
        Number n = f.parse(t, at);
        if (n == null || at.getIndex() != t.length()) {
            return Double.NaN;
        }
        double v = n.doubleValue();
        return Double.isInfinite(v) ? Double.NaN : v;
    }

    private NumberFormat numberFormat() {
        NumberFormat f = NumberFormat.getNumberInstance(locale);
        f.setGroupingUsed(false);
        f.setMinimumFractionDigits(0);
        int decimals = definition == null ? 0 : Math.max(0, definition.decimals());
        f.setMaximumFractionDigits(Math.max(decimals, MIN_FRACTION_SHOWN));
        return f;
    }

    // ---- units ---------------------------------------------------------------------------------

    private String metricUnit() {
        return definition == null ? null : definition.unitMetric();
    }

    /** Metric to the display unit. Every conversion in {@link Units} is affine. */
    private double toDisplay(double metric) {
        return Units.convert(metric, metricUnit(), system).value;
    }

    /** The display unit back to metric, by inverting the affine conversion; NaN stays NaN. */
    private double toMetric(double shown) {
        if (Double.isNaN(shown)) {
            return Double.NaN;
        }
        double at0 = toDisplay(0);
        double slope = toDisplay(1) - at0;
        if (slope == 0) {
            return shown;
        }
        return (shown - at0) / slope;
    }
}
