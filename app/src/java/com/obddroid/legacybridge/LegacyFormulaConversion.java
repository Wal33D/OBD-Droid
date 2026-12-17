package com.obddroid.legacybridge;

import com.obddroid.custompid.PidFormulaParser;
import com.obddroid.ecu.Conversion;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * A custom value's formula (over A, B, C, D) as an old-engine {@link Conversion}, so the old
 * engine can show a custom value it reads. The formula is evaluated by OBD-Droid's own
 * {@link PidFormulaParser}. Formerly {@code custompid/CustomPidConversion}. Deleted with the old
 * engine (P5).
 */
final class LegacyFormulaConversion implements Conversion {

    private static final long serialVersionUID = 1L;
    private static final Logger log = Logger.getLogger(LegacyFormulaConversion.class.getName());

    private final String label;
    private final String formula;
    private final String units;

    LegacyFormulaConversion(String label, String formula, String units) {
        this.label = label;
        this.formula = formula;
        this.units = units != null ? units : "";
    }

    @Override
    public String getUnits() {
        return units;
    }

    @Override
    public String memToString(Number value, int numDecimals) {
        return String.format("%." + numDecimals + "f", memToPhys(value.longValue()));
    }

    @Override
    public String physToPhysFmtString(Number physVal, String format) {
        return String.format(format, physVal);
    }

    /** The raw value's four low bytes are A (most significant) to D. */
    @Override
    public Number memToPhys(long value) {
        int[] bytes = {
            (int) ((value >> 24) & 0xFF),
            (int) ((value >> 16) & 0xFF),
            (int) ((value >> 8) & 0xFF),
            (int) (value & 0xFF),
        };
        try {
            return PidFormulaParser.evaluate(formula, bytes);
        } catch (PidFormulaParser.FormulaException e) {
            log.warning("custom value " + label + ": " + e.getMessage());
            return 0.0;
        }
    }

    /** Not invertible in general; the raw value is passed through. */
    @Override
    public Number physToMem(Number value) {
        return value.longValue();
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "LegacyFormulaConversion[%s: %s -> %s]", label, formula, units);
    }
}
