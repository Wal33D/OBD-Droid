package com.obddroid.features.trackmode.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.obddroid.features.trackmode.detection.LapTimingManager;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;
import org.junit.Test;

/** An invented six-speed car. */
public class GearingTest {

    private static final double[] RATIOS = {3.6, 2.1, 1.4, 1.03, 0.8, 0.6};
    private static final double FINAL_DRIVE = 3.8;
    private static final Gearing CAR = new Gearing(FINAL_DRIVE, 0.3, RATIOS);

    /** 100 km/h with a tire radius of 0.3 m. */
    private static final double WHEEL_RPM_AT_100 = 884.19;

    private static float rpmAt100(double gearRatio) {
        return (float) (WHEEL_RPM_AT_100 * FINAL_DRIVE * gearRatio);
    }

    @Test
    public void theFinalDriveCounts() {
        assertEquals("100 km/h at 2000 rpm", Integer.valueOf(6), CAR.gearAt(100f, 2000f));
    }

    @Test
    public void everyGearIsFoundWithSpeedAndEngineALittleOut() {
        for (int gear = 1; gear <= RATIOS.length; gear++) {
            float rpm = rpmAt100(RATIOS[gear - 1]);
            assertEquals(Integer.valueOf(gear), CAR.gearAt(100f, rpm));
            assertEquals(Integer.valueOf(gear), CAR.gearAt(97f, rpm));
            assertEquals(Integer.valueOf(gear), CAR.gearAt(103f, rpm));
        }
    }

    @Test
    public void noGearWhileTheClutchIsOpenOrTheCarStands() {
        assertNull("idling at 100 km/h", CAR.gearAt(100f, 800f));
        assertNull("between second and third", CAR.gearAt(100f, rpmAt100(1.72)));
        assertNull(CAR.gearAt(0f, 800f));
        assertNull(CAR.gearAt(0f, 0f));
    }

    @Test
    public void noGearWithoutRatiosOrWithoutAReading() {
        assertNull(Gearing.UNKNOWN.gearAt(100f, 2000f));
        assertNull(CAR.gearAt(null, 2000f));
        assertNull(CAR.gearAt(100f, null));
    }

    private static Integer recordedGear(Gearing gearing) {
        ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(1000));
        store.put(DecodedValue.computed(0x01, 0x0C, "rpm", "Engine speed", "", 0, 2000, null));
        store.put(DecodedValue.computed(0x01, 0x0D, "speed", "Speed", "", 0, 100, null));
        TelemetryRecorder recorder = new TelemetryRecorder(new LapTimingManager(), () -> store,
                gearing, new FakeFeed(), new FakeFeed());
        recorder.sample();
        return recorder.getCurrentGear();
    }

    @Test
    public void theRecorderGivesAGearOnlyForAKnownCar() {
        assertEquals(Integer.valueOf(6), recordedGear(CAR));
        assertNull(recordedGear(Gearing.UNKNOWN));
    }
}
