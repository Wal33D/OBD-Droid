package com.obddroid.recording;

import android.content.SharedPreferences;

/**
 * The four CSV export settings (docs/ui-spec.md 3.2, "CSV export"; 3.9): field separator, line
 * separator, quoting of text fields and the share prompt after export. Immutable.
 *
 * <p>The preference keys and stored values below are new; the settings screen (R6c) writes
 * them.
 */
public final class CsvFormat {

    /** Preference key of the field separator: {@code tab}, {@code comma} or {@code semicolon}. */
    public static final String KEY_FIELD_SEPARATOR = "csv_field_separator";
    /** Preference key of the line separator: {@code cr}, {@code lf} or {@code crlf}. */
    public static final String KEY_LINE_SEPARATOR = "csv_line_separator";
    /** Preference key of the switch that quotes every text field. */
    public static final String KEY_QUOTE_TEXT = "csv_quote_text";
    /** Preference key of the switch that offers to share the file after export. */
    public static final String KEY_SHARE_AFTER_EXPORT = "csv_share_after_export";

    /** Between fields. */
    public enum FieldSeparator {
        TAB("tab", '\t'),
        COMMA("comma", ','),
        SEMICOLON("semicolon", ';');

        /** The stored preference value. */
        public final String preferenceValue;
        public final char character;

        FieldSeparator(String preferenceValue, char character) {
            this.preferenceValue = preferenceValue;
            this.character = character;
        }

        /** The separator stored as {@code value}, or {@link #COMMA} if unknown. */
        public static FieldSeparator fromPreference(String value) {
            for (FieldSeparator s : values()) {
                if (s.preferenceValue.equals(value)) {
                    return s;
                }
            }
            return COMMA;
        }
    }

    /** At the end of each line. */
    public enum LineSeparator {
        CR("cr", "\r"),
        LF("lf", "\n"),
        CRLF("crlf", "\r\n");

        /** The stored preference value. */
        public final String preferenceValue;
        public final String text;

        LineSeparator(String preferenceValue, String text) {
            this.preferenceValue = preferenceValue;
            this.text = text;
        }

        /** The separator stored as {@code value}, or {@link #LF} if unknown. */
        public static LineSeparator fromPreference(String value) {
            for (LineSeparator s : values()) {
                if (s.preferenceValue.equals(value)) {
                    return s;
                }
            }
            return LF;
        }
    }

    /** The defaults of a fresh install: comma, LF, no quoting, no share prompt. */
    public static final CsvFormat DEFAULT = new CsvFormat(FieldSeparator.COMMA, LineSeparator.LF, false, false);

    private final FieldSeparator fieldSeparator;
    private final LineSeparator lineSeparator;
    private final boolean quoteText;
    private final boolean shareAfterExport;

    public CsvFormat(FieldSeparator fieldSeparator, LineSeparator lineSeparator, boolean quoteText,
            boolean shareAfterExport) {
        this.fieldSeparator = fieldSeparator == null ? FieldSeparator.COMMA : fieldSeparator;
        this.lineSeparator = lineSeparator == null ? LineSeparator.LF : lineSeparator;
        this.quoteText = quoteText;
        this.shareAfterExport = shareAfterExport;
    }

    /** Reads the settings; missing or unknown values give the defaults. */
    public static CsvFormat fromPreferences(SharedPreferences prefs) {
        return new CsvFormat(
                FieldSeparator.fromPreference(prefs.getString(KEY_FIELD_SEPARATOR, null)),
                LineSeparator.fromPreference(prefs.getString(KEY_LINE_SEPARATOR, null)),
                prefs.getBoolean(KEY_QUOTE_TEXT, false),
                prefs.getBoolean(KEY_SHARE_AFTER_EXPORT, false));
    }

    public FieldSeparator fieldSeparator() {
        return fieldSeparator;
    }

    public LineSeparator lineSeparator() {
        return lineSeparator;
    }

    /** True when every text field is quoted, not only those that need it. */
    public boolean quoteText() {
        return quoteText;
    }

    /** True when the app offers to share the file once the export is done. */
    public boolean shareAfterExport() {
        return shareAfterExport;
    }

    /**
     * A text field as written: quoted when {@link #quoteText()} is on, and always when it holds
     * the field separator, a double quote, CR or LF. Quotes inside are doubled.
     */
    public String textField(String text) {
        if (text == null) {
            return "";
        }
        boolean needsQuotes = quoteText || text.indexOf(fieldSeparator.character) >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0;
        if (!needsQuotes) {
            return text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }
}
