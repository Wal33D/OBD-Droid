package com.obddroid.features.fueleconomy.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager.HistoricalData;

import org.junit.Test;

/** obd-8lk0: the averages cover 5 minutes, 30 minutes and 3 hours, as distance over fuel. */
public class FuelEconomyDataManagerTest {

    private static final int MINUTE = 60;

    private long now = 1_000_000L;
    private final FuelEconomyDataManager averages = new FuelEconomyDataManager(() -> now);

    /** A reading at once and then one each second. */
    private void drive(int seconds, float speedMph, float mpg) {
        averages.addReading(now, speedMph, speedMph / mpg);
        for (int i = 0; i < seconds; i++) {
            now += 1000;
            averages.addReading(now, speedMph, speedMph / mpg);
        }
    }

    @Test
    public void eachWindowIsDistanceOverFuelInItsTime() {
        drive(10 * MINUTE, 60f, 20f);
        drive(MINUTE, 60f, 40f);

        HistoricalData history = averages.getHistoricalData();
        // 4 min at 20 and 1 at 40: 5 miles on 0.225 gal
        assertEquals(5 / 0.225, history.recentAverage, 0.2);
        // All 11 minutes: 11 miles on 0.525 gal
        assertEquals(11 / 0.525, history.mediumAverage, 0.05);
        assertEquals(11 / 0.525, history.longTermAverage, 0.05);
    }

    @Test
    public void olderDrivingLeavesTheShorterWindows() {
        drive(60 * MINUTE, 60f, 20f);
        drive(30 * MINUTE, 60f, 40f);

        HistoricalData history = averages.getHistoricalData();
        assertEquals(40f, history.recentAverage, 0.05f);
        assertEquals(40f, history.mediumAverage, 0.1f);
        assertEquals(90 / 3.75, history.longTermAverage, 0.05);

        drive(180 * MINUTE, 60f, 30f);
        assertEquals(30f, averages.getLongTermAverage(), 0.05f);
    }

    @Test
    public void fastDrivingWeighsByItsDistance() {
        drive(10 * MINUTE, 10f, 10f);
        drive(10 * MINUTE, 70f, 35f);

        // 13.33 miles on 0.5 gal, not the mean of 10 and 35
        assertEquals((80 / 6.0) / 0.5, averages.getLongTermAverage(), 0.05);
    }

    @Test
    public void moreReadingsPerSecondDoNotWeighMore() {
        drive(5 * MINUTE, 60f, 20f);
        for (int i = 0; i < 5 * MINUTE * 10; i++) {
            averages.addReading(now, 60f, 1.5f);
            averages.addReading(now, 60f, 1.5f); // the same reading again
            now += 100;
        }
        assertEquals(10 / 0.375, averages.getLongTermAverage(), 0.1);
    }

    @Test
    public void nothingIsAddedAcrossAGap() {
        drive(MINUTE, 60f, 20f);
        now += FuelEconomyDataManager.MAX_GAP_MILLIS + 1;
        drive(MINUTE, 60f, 40f);

        // 1 mile on 0.05 gal and 1 on 0.025; the gap would have added some at 20
        assertEquals(2 / 0.075, averages.getLongTermAverage(), 0.01);
    }

    @Test
    public void nothingIsAddedAcrossAStop() {
        drive(MINUTE, 60f, 20f);
        averages.pause();
        now += 8_000;
        drive(MINUTE, 60f, 40f);

        assertEquals(2 / 0.075, averages.getLongTermAverage(), 0.01);
    }

    @Test
    public void timeWithoutReadingsEmptiesTheWindows() {
        drive(10 * MINUTE, 60f, 20f);

        now += 6 * MINUTE * 1000L;
        assertEquals(0f, averages.getHistoricalData().recentAverage, 0f);
        assertEquals(20f, averages.getHistoricalData().mediumAverage, 0.01f);

        now += 3 * 60 * MINUTE * 1000L;
        assertEquals(0f, averages.getLongTermAverage(), 0f);
        assertFalse(averages.hasData());
    }

    @Test
    public void resetForgetsEverything() {
        drive(MINUTE, 60f, 20f);
        assertTrue(averages.hasData());

        averages.reset();
        assertFalse(averages.hasData());

        now += 1000;
        drive(MINUTE, 60f, 40f);
        assertEquals(40f, averages.getLongTermAverage(), 0.01f);
    }
}
