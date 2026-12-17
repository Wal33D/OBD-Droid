package com.obddroid.ui.valueviews;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Numbers for the gauges, the head-up display and the chart legend (docs/ui-spec.md 2.6):
 * the value's decimals, the device locale, no grouping (a gauge has little room).
 */
public final class ValueFormat {

    /** What a value that is not available shows. */
    public static final String NOT_AVAILABLE = "n/a";
    /** What a value shows before its first reading. */
    public static final String WAITING = "–";

    private ValueFormat() {
    }

    /** {@code value} with {@code decimals} digits after the separator, in {@code locale}. */
    public static String number(double value, int decimals, Locale locale) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return NOT_AVAILABLE;
        }
        int d = Math.max(0, Math.min(decimals, 6));
        NumberFormat f = NumberFormat.getNumberInstance(locale == null ? Locale.getDefault() : locale);
        f.setGroupingUsed(false);
        f.setMinimumFractionDigits(d);
        f.setMaximumFractionDigits(d);
        String text = f.format(value);
        // "-0" after rounding reads as a fault; show it as zero
        return isNegativeZero(text) ? f.format(0.0) : text;
    }

    private static boolean isNegativeZero(String text) {
        if (!text.startsWith("-") && !text.startsWith("\u2212")) {
            return false;
        }
        for (int i = 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isDigit(c) && c != '0') {
                return false;
            }
        }
        return true;
    }
}
