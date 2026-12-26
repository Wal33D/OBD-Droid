package com.obddroid.features.trackmode.ui;

import java.util.Locale;

/** How Track Mode writes a reading. No reading (null) is "--", never 0 or the last number. */
public final class ReadingText {

    public static final String NONE = "--";

    private ReadingText() {
    }

    public static String of(Float reading, int decimals) {
        return reading == null ? NONE : String.format(Locale.US, "%." + decimals + "f", reading);
    }
}
