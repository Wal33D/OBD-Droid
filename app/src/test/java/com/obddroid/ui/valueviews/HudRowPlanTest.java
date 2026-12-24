package com.obddroid.ui.valueviews;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The widths and text sizes of a head-up row (docs/ui-spec.md 3.4): the number dominates the
 * row and its digits are never cut, however long the label is (obd-hqc, obd-dpd). Widths are in
 * dp and come from {@link HudRowPlan}'s estimate of a character's width, so nothing here is
 * measured on a screen.
 */
public class HudRowPlanTest {

    private static final float PORTRAIT_DP = 360f;
    private static final float[] FONT_SCALES = {1.0f, 1.3f};

    private static float inner(float screenDp) {
        return screenDp - 2 * HudRowPlan.ROW_PADDING_DP;
    }

    @Test
    public void aLongLabelLeavesTheNumberMoreThanHalfOfAPortraitRow() {
        HudRowPlan plan = HudRowPlan.of(PORTRAIT_DP, 1.0f);

        // what the longest label and unit can take, and what is then left for the number
        assertEquals(inner(PORTRAIT_DP) * HudRowPlan.SIDE_SHARE, plan.sideMaxDp(), 0.01f);
        assertEquals(inner(PORTRAIT_DP) - HudRowPlan.GAP_DP - plan.sideMaxDp(), plan.numberDp(), 0.01f);
        assertTrue("number " + plan.numberDp() + " dp of " + inner(PORTRAIT_DP),
                plan.numberDp() > inner(PORTRAIT_DP) / 2);
        assertTrue(plan.numberDp() > plan.sideMaxDp());
    }

    @Test
    public void besideALongLabelFourDigitsAreStillMuchLargerThanTheUnit() {
        // obd-hqc: 1250 was drawn at about 33 sp beside a 28 sp unit
        int atDefault = HudRowPlan.of(PORTRAIT_DP, 1.0f).numberSp("1250");
        int atLarge = HudRowPlan.of(PORTRAIT_DP, 1.3f).numberSp("1250");

        assertTrue("at font scale 1.0: " + atDefault + " sp", atDefault >= 2 * HudRowPlan.UNIT_SP);
        assertTrue("at font scale 1.3: " + atLarge + " sp", atLarge >= 1.5f * HudRowPlan.UNIT_SP);
    }

    @Test
    public void longNumbersFitBesideALongLabelAtFontScale1And1_3() {
        // obd-dpd: these were cut at the 24 sp floor
        for (float scale : FONT_SCALES) {
            HudRowPlan plan = HudRowPlan.of(PORTRAIT_DP, scale);
            for (String text : new String[] {"16383.75", "-40.00", "-16383.75", ValueFormat.NOT_AVAILABLE}) {
                assertTrue(text + " at font scale " + scale + " in " + plan.numberDp() + " dp", plan.fits(text));
                // and not just at the floor: such a number is still larger than the label
                assertTrue(text + " at font scale " + scale + ": " + plan.numberSp(text) + " sp",
                        plan.numberSp(text) > HudRowPlan.LABEL_SP);
            }
        }
    }

    @Test
    public void theLongestNumberFitsOnANarrowWindowWithTheLargestFont() {
        // sign, five digits, separator and the six decimals ValueFormat prints at most;
        // 320 dp is a small phone or a split window, 2.0 the largest font setting
        String longest = "-16383.123456";
        for (float scale : new float[] {1.0f, 1.3f, 2.0f}) {
            HudRowPlan plan = HudRowPlan.of(320f, scale);
            assertTrue("font scale " + scale + " in " + plan.numberDp() + " dp", plan.fits(longest));
            assertTrue(plan.numberSp(longest) >= HudRowPlan.NUMBER_MIN_SP);
        }
    }

    @Test
    public void theSizeComesFromTheStepsTheViewIsGiven() {
        HudRowPlan plan = HudRowPlan.of(PORTRAIT_DP, 1.0f);

        for (String text : new String[] {"7", "72", "1250", "16383.75", "-16383.123456"}) {
            int sp = plan.numberSp(text);
            assertTrue(text + ": " + sp, sp >= HudRowPlan.NUMBER_MIN_SP && sp <= HudRowPlan.NUMBER_MAX_SP);
            assertEquals(text + ": " + sp, 0, (sp - HudRowPlan.NUMBER_MIN_SP) % HudRowPlan.NUMBER_STEP_SP);
        }
        // a longer text is never drawn larger
        assertTrue(plan.numberSp("72") >= plan.numberSp("1250"));
        assertTrue(plan.numberSp("1250") >= plan.numberSp("16383.75"));
        // one digit on a wide screen stops at the largest size
        assertEquals(HudRowPlan.NUMBER_MAX_SP, HudRowPlan.of(1280f, 1.0f).numberSp("7"));
    }

    @Test
    public void whatDoesNotFitAtTheSmallestSizeIsReportedAsNotFitting() {
        HudRowPlan plan = HudRowPlan.of(PORTRAIT_DP, 1.3f);
        StringBuilder text = new StringBuilder();
        while (text.length() < 200) {
            text.append('8');
        }

        assertFalse(plan.fits(text.toString()));
        assertEquals(HudRowPlan.NUMBER_MIN_SP, plan.numberSp(text.toString()));
    }

    @Test
    public void aWideScreenKeepsTheLabelAtItsFixedLimit() {
        HudRowPlan plan = HudRowPlan.of(800f, 1.0f);

        assertEquals(HudRowPlan.SIDE_MAX_DP, plan.sideMaxDp(), 0.01f);
        assertEquals(HudRowPlan.SIDE_MIN_DP, plan.sideMinDp(), 0.01f);
        assertEquals(inner(800f) - HudRowPlan.GAP_DP - HudRowPlan.SIDE_MAX_DP, plan.numberDp(), 0.01f);
    }

    @Test
    public void onAVeryNarrowWindowTheSmallestSideWidthGivesWayToTheShare() {
        HudRowPlan plan = HudRowPlan.of(200f, 1.0f);

        assertEquals(inner(200f) * HudRowPlan.SIDE_SHARE, plan.sideMaxDp(), 0.01f);
        assertTrue(plan.sideMinDp() <= plan.sideMaxDp());
        // the fixed gap takes the number just under half here; it is still the wider column
        assertTrue(plan.numberDp() > plan.sideMaxDp());
    }

    @Test
    public void anUnknownWidthOrFontScaleFallsBackToAPortraitPhoneAtTheDefaultFont() {
        HudRowPlan expected = HudRowPlan.of(PORTRAIT_DP, 1.0f);

        for (HudRowPlan plan : new HudRowPlan[] {
                HudRowPlan.of(0f, 0f), HudRowPlan.of(-1f, -1f), HudRowPlan.of(Float.NaN, Float.NaN)}) {
            assertEquals(expected.sideMaxDp(), plan.sideMaxDp(), 0.01f);
            assertEquals(expected.numberDp(), plan.numberDp(), 0.01f);
            assertEquals(expected.numberSp("1250"), plan.numberSp("1250"));
        }
    }
}
