package com.obddroid.ui.valueviews;

import static com.obddroid.ui.valueviews.ValueFixtures.MAF;
import static com.obddroid.ui.valueviews.ValueFixtures.RPM;
import static com.obddroid.ui.valueviews.ValueFixtures.SPEED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.ui.model.DisplayPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The dial of a gauge card that the grid reuses for another value (docs/ui-spec.md 3.3,
 * UI-DASH-03). No device, adapter or car: the dial is a fake that records what it was told.
 */
public class GaugeFaceTest {

    private static final Units.UnitSystem METRIC = Units.UnitSystem.METRIC;
    private final ValueFixtures f = new ValueFixtures();
    private final FakeDial dial = new FakeDial();
    private final GaugeFace face = new GaugeFace(dial);
    private static final ValueDefinition RPM_DEFINITION = ValueDefinition
            .builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "value")
            .label("Engine speed").unitMetric("rpm").unitImperial("rpm").decimals(0).range(0, 8000).build();

    @Test
    public void aNewCardIsAnEmptyDial() {
        assertTrue(dial.hasNoScale());
        assertTrue(dial.hasNoNeedle());
    }

    @Test
    public void aReusedCardShowsNoNeedleForAValueWithoutANumber() {
        ValueBoard board = f.board(RPM, SPEED);
        board.onValue(RPM, ValueFixtures.reading(RPM, 6400)); // 80 % of the scale
        face.show(board.rows().get(0), METRIC, false);
        assertEquals(6400f, dial.needle, 0f);

        board.onValue(SPEED, ValueFixtures.notAvailable(SPEED));
        face.show(board.rows().get(1), METRIC, false); // the card scrolled on to the next value

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(1).text(METRIC, Locale.US));
        assertTrue("the other value's needle is gone", dial.hasNoNeedle());
        assertEquals("its own scale", 0f, dial.lo, 0f);
        assertEquals(250f, dial.hi, 0f);
    }

    @Test
    public void aReusedCardShowsNoNeedleBeforeTheFirstReading() {
        ValueBoard board = f.board(RPM, SPEED);
        board.onValue(RPM, ValueFixtures.reading(RPM, 6400));
        face.show(board.rows().get(0), METRIC, false);

        face.show(board.rows().get(1), METRIC, false);

        assertTrue(dial.hasNoNeedle());
        assertEquals(250f, dial.hi, 0f);
    }

    @Test
    public void aReusedCardDropsTheScaleForAValueWithoutOne() {
        ValueBoard board = f.board(RPM, MAF);
        board.onValue(RPM, ValueFixtures.reading(RPM, 6400));
        face.show(board.rows().get(0), METRIC, false);
        assertEquals(8000f, dial.hi, 0f);

        face.show(board.rows().get(1), METRIC, false); // no range and no reading yet

        assertTrue("the other value's limits and tick labels are gone", dial.hasNoScale());
        assertTrue(dial.hasNoNeedle());
    }

    @Test
    public void aCardThatWasEmptiedGetsScaleAndNeedleBack() {
        ValueBoard board = f.board(RPM, MAF);
        board.onValue(RPM, ValueFixtures.reading(RPM, 6400));
        face.show(board.rows().get(0), METRIC, false);
        face.show(board.rows().get(1), METRIC, false);

        face.show(board.rows().get(0), METRIC, true); // scrolled back

        assertEquals(0f, dial.lo, 0f);
        assertEquals(8000f, dial.hi, 0f);
        assertEquals(6400f, dial.needle, 0f);
        assertFalse("a needle that was not there has nothing to glide from", dial.glided);
    }

    @Test
    public void aReusedCardJumpsToTheOtherValuesNeedle() {
        ValueBoard board = f.board(RPM, SPEED);
        board.onValue(RPM, ValueFixtures.reading(RPM, 6400));
        board.onValue(SPEED, ValueFixtures.reading(SPEED, 50));
        face.show(board.rows().get(0), METRIC, false);

        face.show(board.rows().get(1), METRIC, true);

        assertEquals(50f, dial.needle, 0f);
        assertEquals(250f, dial.hi, 0f);
        assertFalse("another value's needle is no place to glide from", dial.glided);
    }

    @Test
    public void aReusedCardJumpsEvenWhenBothValuesShareAScale() {
        f.preferences.save(SPEED, DisplayPreferences.NONE.withScale(0, 8000));
        ValueBoard board = f.board(RPM, SPEED);
        board.onValue(RPM, ValueFixtures.reading(RPM, 6400));
        board.onValue(SPEED, ValueFixtures.reading(SPEED, 50));
        face.show(board.rows().get(0), METRIC, false);

        face.show(board.rows().get(1), METRIC, true);

        assertEquals(50f, dial.needle, 0f);
        assertFalse(dial.glided);
    }

    @Test
    public void theSameValueGlidesToANewNumber() {
        ValueBoard board = f.board(RPM);
        board.onValue(RPM, ValueFixtures.reading(RPM, 1000));
        face.show(board.rows().get(0), METRIC, false);

        board.onValue(RPM, ValueFixtures.reading(RPM, 3000));
        face.show(board.rows().get(0), METRIC, true);

        assertEquals(3000f, dial.needle, 0f);
        assertTrue(dial.glided);
        assertEquals("the scale is set once", 1, Collections.frequency(dial.calls, "scale 0.0 8000.0"));
    }

    @Test
    public void theSameValueGoingUnavailableLeavesTheNeedle() {
        ValueBoard board = f.board(RPM);
        board.onValue(RPM, ValueFixtures.reading(RPM, 2400));
        face.show(board.rows().get(0), METRIC, false);

        board.onValue(RPM, ValueFixtures.notAvailable(RPM));
        face.show(board.rows().get(0), METRIC, true);

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
        assertEquals(2400f, dial.needle, 0f);
        assertEquals(8000f, dial.hi, 0f);
    }

    @Test
    public void aDerivedScaleAppearsWithItsFirstNumberAndJumpsWhenItWidens() {
        ValueBoard board = f.board(MAF);
        ShownValue maf = board.rows().get(0);
        face.show(maf, METRIC, false);
        assertTrue(dial.hasNoScale());
        assertTrue(dial.hasNoNeedle());

        board.onValue(MAF, ValueFixtures.reading(MAF, 20));
        face.show(maf, METRIC, true);
        assertEquals((float) maf.scaleMin(METRIC), dial.lo, 0f);
        assertEquals((float) maf.scaleMax(METRIC), dial.hi, 0f);
        assertEquals(20f, dial.needle, 0f);
        assertFalse(dial.glided);

        board.onValue(MAF, ValueFixtures.reading(MAF, 5));
        board.onValue(MAF, ValueFixtures.reading(MAF, 60));
        face.show(maf, METRIC, true);
        assertEquals(5f, dial.lo, 0f);
        assertEquals(60f, dial.hi, 0f);
        assertEquals(60f, dial.needle, 0f);
        assertFalse("the scale moved under the needle", dial.glided);

        board.onValue(MAF, ValueFixtures.reading(MAF, 30));
        face.show(maf, METRIC, true);
        assertEquals(30f, dial.needle, 0f);
        assertTrue(dial.glided);
    }

    @Test
    public void aChangeOfUnitsSetsTheScaleAgainAndJumps() {
        ValueBoard board = f.board(SPEED);
        board.onValue(SPEED, ValueFixtures.reading(SPEED, 100));
        face.show(board.rows().get(0), METRIC, false);

        face.show(board.rows().get(0), Units.UnitSystem.IMPERIAL, true);

        assertEquals((float) (250 / Units.KM_PER_MILE), dial.hi, 0f);
        assertEquals((float) (100 / Units.KM_PER_MILE), dial.needle, 1e-3f);
        assertFalse(dial.glided);
    }

    @Test
    public void anEmptyDialIsNotEmptiedAgain() {
        ValueBoard board = f.board(MAF, SPEED);
        face.show(board.rows().get(0), METRIC, false);
        face.show(board.rows().get(0), METRIC, true);

        assertEquals(Arrays.asList("noScale", "noNeedle"), dial.calls);
    }

    // ---- obd-n9t: the dial takes float numbers, so a scale counts only as floats ----------------

    @Test
    public void aChosenScaleWhoseEndsAreOneFloatNumberIsDerivedFromTheValuesSeen() {
        // 100 and 100.000001 differ as doubles and are the same float number
        ShownValue rpm = new ShownValue(RPM, RPM_DEFINITION, new DisplayPreferences(null, null, 100, 100.000001),
                0xFF00FF00, null);
        face.show(rpm, METRIC, false);
        assertTrue("nothing seen yet", dial.hasNoScale());

        rpm.update(ValueFixtures.reading(RPM, 3000));
        face.show(rpm, METRIC, false);

        assertFalse("a scale to read the value on", dial.hasNoScale());
        assertTrue(dial.lo < 3000f && dial.hi > 3000f);
        assertEquals(3000f, dial.needle, 0f);
    }

    @Test
    public void aDerivedScaleOfTwoNearlyEqualValuesKeepsAWidth() {
        ValueBoard board = f.board(MAF);
        board.onValue(MAF, ValueFixtures.reading(MAF, 100));
        board.onValue(MAF, ValueFixtures.reading(MAF, 100.000001));

        face.show(board.rows().get(0), METRIC, false);

        assertFalse(dial.hasNoScale());
        assertTrue(dial.lo < 100f && dial.hi > 100f);
        assertEquals(100f, dial.needle, 0f);
    }

    @Test
    public void aScaleWhoseEndsMeetOnlyInTheShownUnitsIsNoScaleThere() {
        // two neighbouring float numbers in km/h that are one float number in mph
        double lo = 240;
        double hi = Math.nextUp(240f);
        assertEquals((float) (lo / Units.KM_PER_MILE), (float) (hi / Units.KM_PER_MILE), 0f);
        f.preferences.save(SPEED, DisplayPreferences.NONE.withScale(lo, hi));
        ValueBoard board = f.board(SPEED);
        board.onValue(SPEED, ValueFixtures.reading(SPEED, 240));

        face.show(board.rows().get(0), METRIC, false);
        assertFalse(dial.hasNoScale());

        face.show(board.rows().get(0), Units.UnitSystem.IMPERIAL, false);
        assertTrue(dial.hasNoScale());
        assertTrue(dial.hasNoNeedle());
    }

    @Test
    public void aScaleTooWideForFloatNumbersIsNoScale() {
        ValueBoard board = f.board(MAF);
        board.onValue(MAF, ValueFixtures.reading(MAF, -1e39)); // beyond the float range
        board.onValue(MAF, ValueFixtures.reading(MAF, 1e39));

        face.show(board.rows().get(0), METRIC, false);

        assertTrue(dial.hasNoScale());
        assertTrue(dial.hasNoNeedle());
    }

    /** Records what the face asked for; NaN stands for "none". */
    private static final class FakeDial implements GaugeFace.Dial {
        final List<String> calls = new ArrayList<>();
        float lo = 1f;      // as a real dial starts: with some scale and a needle,
        float hi = 2f;      // so the tests see the face empty it
        float needle = 1f;
        boolean glided;

        @Override
        public void scale(float lo, float hi) {
            assertTrue("a scale has two different ends in order", lo < hi);
            this.lo = lo;
            this.hi = hi;
            calls.add("scale " + lo + " " + hi);
        }

        @Override
        public void noScale() {
            lo = Float.NaN;
            hi = Float.NaN;
            calls.add("noScale");
        }

        @Override
        public void needle(float at, boolean animate) {
            assertFalse("a needle needs a scale", hasNoScale());
            assertTrue("the needle stays on the scale", at >= lo && at <= hi);
            needle = at;
            glided = animate;
            calls.add("needle " + at + (animate ? " glide" : " jump"));
        }

        @Override
        public void noNeedle() {
            needle = Float.NaN;
            calls.add("noNeedle");
        }

        boolean hasNoScale() {
            return Float.isNaN(lo) && Float.isNaN(hi);
        }

        boolean hasNoNeedle() {
            return Float.isNaN(needle);
        }
    }
}
