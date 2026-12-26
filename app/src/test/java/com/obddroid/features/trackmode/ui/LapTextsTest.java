package com.obddroid.features.trackmode.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.trackmode.data.LapTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Invented lap times. */
public class LapTextsTest {

    private final Locale before = Locale.getDefault();
    private final LapTexts texts = new LapTexts();

    @Before
    public void english() {
        Locale.setDefault(Locale.US);
    }

    @After
    public void restoreLocale() {
        Locale.setDefault(before);
    }

    private static LapTime lap(long millis, boolean best) {
        LapTime lap = new LapTime();
        lap.setLapTime(millis);
        lap.setPurpleLap(best);
        return lap;
    }

    private void assertNoTimes() {
        assertEquals("--:--.---", texts.current());
        assertEquals("--:--.---", texts.last());
        assertEquals("--:--.---", texts.best());
        assertEquals(Collections.emptyList(), texts.sectors());
    }

    /** obd-5xmt */
    @Test
    public void aSecondSessionBeginsWithoutTheTimesOfTheFirst() {
        assertNoTimes();
        texts.completeSector(31_250);
        texts.runLap(95_500);
        texts.completeLap(lap(95_500, true));

        texts.startSession();
        assertNoTimes();
    }

    @Test
    public void aSlowerLapIsTheLastOneButNotTheBest() {
        texts.completeLap(lap(95_500, true));
        texts.completeLap(lap(97_000, false));

        assertEquals("01:37.000", texts.last());
        assertEquals("01:35.500", texts.best());
    }

    /** obd-johl: as LapTimingManager.stopSession reports the lap in progress. */
    @Test
    public void theLapOpenAtTheEndOfTheSessionIsNotTheLastOne() {
        LapTime open = new LapTime();
        open.setStatus(LapTime.LapStatus.DNF);
        open.setValid(false);

        texts.completeLap(lap(48_000, true));
        texts.completeLap(open);

        assertEquals("00:48.000", texts.last());
        assertEquals("00:48.000", texts.best());
        assertFalse(open.isInvalidated());
    }

    @Test
    public void aFinishedLapThatDoesNotCountIsInvalidated() {
        LapTime lap = new LapTime();
        assertFalse(lap.isInvalidated());

        lap.setValid(false);
        lap.completeLap();
        assertTrue(lap.isInvalidated());
    }

    @Test
    public void theSectorsAreThoseOfTheLapInProgress() {
        texts.completeSector(31_250);
        texts.completeSector(30_000);
        assertEquals(Arrays.asList("S1: 00:31.250", "S2: 00:30.000"), texts.sectors());

        texts.startLap();
        texts.completeSector(29_000);
        assertEquals(Collections.singletonList("S1: 00:29.000"), texts.sectors());
    }
}
