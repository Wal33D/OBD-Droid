package com.obddroid.ui.rows;

import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.MonitorTest;

import java.util.Locale;

/**
 * What one on-board test's row shows (ui-spec 3.8 "test row"): the test's description, and
 * once a result is known the measured value, its limits and pass or fail. The run icon is
 * shown only when running tests is supported (ui-spec 3.1; protocol-spec question 6).
 */
public final class TestRow {

    /** The result of a test. */
    public enum Verdict {
        PASSED, FAILED, NOT_COMPLETED,
        /** No result known (a Service 08 listing). */
        NONE
    }

    /** Which colour the result text takes. */
    public enum Tone {
        /** The app's "good" colour. */
        GOOD,
        /** The app's "bad" colour. */
        BAD,
        /** The ordinary text colour. */
        NEUTRAL
    }

    private final String description;
    private final String valueText;
    private final String minText;
    private final String maxText;
    private final Verdict verdict;
    private final boolean runnable;

    private TestRow(String description, String valueText, String minText, String maxText, Verdict verdict,
            boolean runnable) {
        this.description = description;
        this.valueText = valueText;
        this.minText = minText;
        this.maxText = maxText;
        this.verdict = verdict;
        this.runnable = runnable;
    }

    /** A Service 08 test the ECU lists as supported; there is no result to show. */
    public static TestRow listed(ControlTestId test, boolean canRun) {
        return new TestRow(test.name(), null, null, null, Verdict.NONE, canRun);
    }

    /** A Service 06 test with its measured value and limits. */
    public static TestRow measured(MonitorTest test, boolean canRun, Locale locale) {
        String name = test.testName() != null ? test.testName() : test.monitorName();
        Verdict v;
        switch (test.outcome()) {
            case PASSED:
                v = Verdict.PASSED;
                break;
            case FAILED:
                v = Verdict.FAILED;
                break;
            default:
                v = Verdict.NOT_COMPLETED;
                break;
        }
        return result(name, test.value(), test.min(), test.max(), test.unit(), test.decimals(), v, canRun, locale);
    }

    /**
     * A test with a result.
     *
     * @param min the lower limit, or null when there is none
     * @param max the upper limit, or null when there is none
     */
    public static TestRow result(String description, double value, Double min, Double max, String unit, int decimals,
            Verdict verdict, boolean canRun, Locale locale) {
        String suffix = unit == null || unit.isEmpty() ? "" : " " + unit;
        return new TestRow(description,
                ValueRow.format(value, decimals, locale) + suffix,
                min == null ? null : ValueRow.format(min, decimals, locale) + suffix,
                max == null ? null : ValueRow.format(max, decimals, locale) + suffix,
                verdict, canRun);
    }

    public String description() {
        return description;
    }

    /** The measured value with its unit, or null before a result is known. */
    public String valueText() {
        return valueText;
    }

    /** The lower limit with its unit, or null. */
    public String minText() {
        return minText;
    }

    /** The upper limit with its unit, or null. */
    public String maxText() {
        return maxText;
    }

    public Verdict verdict() {
        return verdict;
    }

    public boolean hasResult() {
        return verdict != Verdict.NONE;
    }

    /** Pass in the good colour, fail in the bad colour, anything else neutral. */
    public Tone tone() {
        return verdict == Verdict.PASSED ? Tone.GOOD : verdict == Verdict.FAILED ? Tone.BAD : Tone.NEUTRAL;
    }

    /** Whether the row shows its run icon. */
    public boolean showRunIcon() {
        return runnable;
    }
}
