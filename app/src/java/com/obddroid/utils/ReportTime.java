package com.obddroid.utils;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The time as a saved report writes it. */
public final class ReportTime {

    private ReportTime() {
        // Utility class
    }

    /** Local time with its offset from UTC, ISO 8601: "2026-01-02T03:04:05-05:00". */
    public static String withOffset(Date time) {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(time);
    }
}
