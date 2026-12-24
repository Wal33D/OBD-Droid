package com.obddroid.ui.valueviews;

/**
 * How a head-up row shares its width (docs/ui-spec.md 3.4): the number dominates the row and its
 * digits are never cut. The unit and the label sit in a side column that may take a share of
 * the row and no more, so a long label wraps and ends in an ellipsis instead of narrowing the
 * number; and the number's smallest text size is low enough that the longest number still fits
 * in what is left.
 *
 * <p>Plain arithmetic in dp and sp, so it runs in a JVM test. Text widths are an estimate from
 * {@link #CHAR_EM}, not a measurement; the view itself picks the size from what it measures.
 */
final class HudRowPlan {

    /** Padding at each end of a row. */
    static final float ROW_PADDING_DP = 24f;
    /** Space between the number and the side column. */
    static final float GAP_DP = 16f;
    /** The most of a row's inner width the side column (unit and label) may take. */
    static final float SIDE_SHARE = 0.4f;
    /** The side column's limit on a wide screen, where the share would be more than a label needs. */
    static final float SIDE_MAX_DP = 220f;
    /** The side column's smallest width, so short units line up down the screen. */
    static final float SIDE_MIN_DP = 96f;

    /**
     * The number's text size: the largest of these steps that fits its column. A text that does
     * not fit at the smallest step is cut, which shows a wrong reading, so that step is small:
     * small digits are still the right digits.
     */
    static final int NUMBER_MIN_SP = 8;
    static final int NUMBER_MAX_SP = 160;
    static final int NUMBER_STEP_SP = 2;
    /** Text sizes of the unit and the label. */
    static final float UNIT_SP = 28f;
    static final float LABEL_SP = 18f;

    /**
     * Width of one character of the number as a part of its text size. A bold tabular digit of
     * the system font is a little under 0.6; the sign and the separator are narrower, so
     * counting every character as a digit errs on the safe side.
     */
    static final float CHAR_EM = 0.62f;

    private static final float FALLBACK_WIDTH_DP = 360f;

    private final float fontScale;
    private final float sideMaxDp;
    private final float sideMinDp;
    private final float numberDp;

    private HudRowPlan(float fontScale, float sideMaxDp, float sideMinDp, float numberDp) {
        this.fontScale = fontScale;
        this.sideMaxDp = sideMaxDp;
        this.sideMinDp = sideMinDp;
        this.numberDp = numberDp;
    }

    /**
     * The plan for rows as wide as the screen. {@code screenWidthDp} and {@code fontScale} are
     * the configuration's; a value that is not known (zero, negative, not a number) counts as a
     * 360 dp portrait phone and as the default font size.
     */
    static HudRowPlan of(float screenWidthDp, float fontScale) {
        float width = screenWidthDp > 0 ? screenWidthDp : FALLBACK_WIDTH_DP;
        float scale = fontScale > 0 ? fontScale : 1f;
        float inner = Math.max(0f, width - 2 * ROW_PADDING_DP);
        float sideMax = Math.min(SIDE_MAX_DP, inner * SIDE_SHARE);
        float sideMin = Math.min(SIDE_MIN_DP, sideMax);
        float number = Math.max(0f, inner - GAP_DP - sideMax);
        return new HudRowPlan(scale, sideMax, sideMin, number);
    }

    /** The widest the side column gets: the limit for the unit and for the label. */
    float sideMaxDp() {
        return sideMaxDp;
    }

    /** The side column's smallest width; never more than {@link #sideMaxDp()}. */
    float sideMinDp() {
        return sideMinDp;
    }

    /** The width left for the number when the side column is at its widest. */
    float numberDp() {
        return numberDp;
    }

    /** Whether {@code text} fits the number's column at the smallest text size, by estimate. */
    boolean fits(String text) {
        return widthDp(text, NUMBER_MIN_SP) <= numberDp;
    }

    /**
     * The text size the number is expected to get for {@code text}: the largest step that fits
     * the column by estimate, or the smallest step when none does.
     */
    int numberSp(String text) {
        int best = NUMBER_MIN_SP;
        for (int sp = NUMBER_MIN_SP; sp <= NUMBER_MAX_SP; sp += NUMBER_STEP_SP) {
            if (widthDp(text, sp) > numberDp) {
                break;
            }
            best = sp;
        }
        return best;
    }

    private float widthDp(String text, int sp) {
        int chars = text == null ? 0 : text.length();
        return chars * CHAR_EM * sp * fontScale;
    }
}
