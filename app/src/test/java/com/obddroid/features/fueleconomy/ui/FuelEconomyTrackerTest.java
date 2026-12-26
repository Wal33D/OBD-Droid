package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

/** obd-8lk0: what the screen shows while driving, stopped and disconnected, and for another car. */
public class FuelEconomyTrackerTest {

    private static final String CAR_A = "TESTVIN0000000001";
    private static final String CAR_B = "TESTVIN0000000002";
    private static final float MPH_96_KMH = 96f * 0.621371f;

    private long now = 1_000_000L;
    private float flow = 3f;
    private final ValueStore store = new ValueStore(PidTable.standard(), () -> now);
    private final FuelEconomyDataManager averages = new FuelEconomyDataManager(() -> now);
    private final FuelEconomyTracker tracker = new FuelEconomyTracker(
            new FuelObdReader(store), (rpm, load, speed) -> flow, averages, CAR_A);

    private void put(int pid, double value) {
        store.put(DecodedValue.computed(0x01, pid, "value", "PID " + pid, "", 0, value, null));
    }

    private FuelEconomyTracker.Reading drive(int seconds, float galH) {
        flow = galH;
        for (int i = 0; i < seconds; i++) {
            now += 1000;
            put(0x0C, 2000);
            put(0x0D, 96);
            tracker.update();
        }
        return tracker.update();
    }

    @Test
    public void drivingShowsFlowAndMpg() {
        FuelEconomyTracker.Reading reading = drive(60, 3f);

        assertEquals(3f, reading.fuelFlowGalH, 0f);
        assertEquals(MPH_96_KMH / 3f, reading.instantMpg, 0.001f);
        assertEquals(MPH_96_KMH / 3f, reading.averageMpg(), 0.01f);
        assertEquals(reading.averageMpg(), reading.rangeMpg(), 0f);
    }

    @Test
    public void stoppedShowsTheIdleFlowAndNoInstantMpg() {
        FuelEconomyTracker.Reading driving = drive(60, 3f);

        put(0x0D, 0);
        put(0x0C, 750);
        flow = 0.4f;
        FuelEconomyTracker.Reading stopped = tracker.update();

        assertEquals(0.4f, stopped.fuelFlowGalH, 0f);
        assertTrue(Float.isNaN(stopped.instantMpg));
        assertEquals("the average stays", driving.averageMpg(), stopped.averageMpg(), 0.01f);
    }

    @Test
    public void engineOffShowsNoFlow() {
        put(0x0D, 0);
        put(0x0C, 0);
        assertEquals(0f, tracker.update().fuelFlowGalH, 0f);
    }

    @Test
    public void disconnectedShowsNoFlowAndNoInstantMpg() {
        drive(60, 3f);

        store.clearVehicleValues();
        FuelEconomyTracker.Reading reading = tracker.update();

        assertTrue(Float.isNaN(reading.fuelFlowGalH));
        assertTrue(Float.isNaN(reading.instantMpg));
        assertEquals("--", FuelEconomyFormat.number(reading.fuelFlowGalH, 1));
        assertEquals("--", FuelEconomyFormat.number(reading.instantMpg, 1));
        assertEquals("3.0", FuelEconomyFormat.number(3f, 1).replace(',', '.'));
    }

    @Test
    public void aSpeedThatIsNotReadAnyMoreAddsNothing() {
        drive(60, 3f);

        // The adapter hangs: the last values stay stored and only the once-a-second update runs
        flow = 1f;
        for (int i = 0; i < 120; i++) {
            now += 1000;
            tracker.update();
        }
        FuelEconomyTracker.Reading reading = drive(1, 1f);

        // One second at 1 gal/h after 59 at 3
        assertEquals(MPH_96_KMH / 3f, reading.averageMpg(), 0.5f);
    }

    @Test
    public void anotherCarStartsEmpty() {
        drive(60, 3f);
        tracker.onVehicleForgotten();
        tracker.onVin(CAR_B);

        assertTrue(Float.isNaN(new FuelEconomyTracker.Reading(0f, Float.NaN,
                averages.getHistoricalData()).averageMpg()));
        assertEquals(MPH_96_KMH / 2f, drive(60, 2f).averageMpg(), 0.01f);
    }

    @Test
    public void theSameCarKeepsItsAveragesAfterAReconnect() {
        drive(60, 3f);
        tracker.onVehicleForgotten();
        tracker.onVin(CAR_A);

        assertEquals(MPH_96_KMH / 3f, averages.getLongTermAverage(), 0.01f);
    }

    @Test
    public void aNewConnectionWithoutAVinStartsEmpty() {
        drive(60, 3f);
        tracker.onVinNotRead(); // a second read of the same connection failed
        assertTrue(averages.hasData());

        tracker.onVehicleForgotten();
        tracker.onVinNotRead();
        assertEquals(0f, averages.getLongTermAverage(), 0f);
    }

    @Test
    public void rangeFallsBackToTheOlderAverageThenTheInstantValue() {
        assertEquals(25f, reading(25f, 0f, 0f).rangeMpg(), 0f);
        assertEquals(22f, reading(25f, 0f, 22f).rangeMpg(), 0f);
        assertEquals(20f, reading(25f, 20f, 22f).rangeMpg(), 0f);
        assertTrue(Float.isNaN(reading(Float.NaN, 0f, 0f).rangeMpg()));
    }

    private static FuelEconomyTracker.Reading reading(float instant, float medium, float longTerm) {
        return new FuelEconomyTracker.Reading(1f, instant,
                new FuelEconomyDataManager.HistoricalData(medium, medium, longTerm));
    }
}
