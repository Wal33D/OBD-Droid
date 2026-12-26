package com.obddroid.features.trackmode.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.hardware.Sensor;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import org.junit.Test;

/** Invented mounts and maneuvers. */
public class GForceTest {

    private static final double G = 9.81;

    /**
     * A phone in portrait, tilted back from upright and then turned in its own plane, both in degrees:
     * tilt 0 is upright with the screen to the driver, 90 is flat on its back.
     */
    private static float[] onPhone(double tilt, double turn, double right, double forward, double up) {
        double t = Math.toRadians(tilt);
        double x = right;
        double y = up * Math.cos(t) + forward * Math.sin(t);
        double z = up * Math.sin(t) - forward * Math.cos(t);
        double r = Math.toRadians(turn);
        return new float[] {
            (float) (G * (x * Math.cos(r) + y * Math.sin(r))),
            (float) (G * (y * Math.cos(r) - x * Math.sin(r))),
            (float) (G * z)
        };
    }

    private static void assertGForce(String mount, double tilt, double turn,
                                     double right, double forward, double up) {
        GForce g = GForce.of(onPhone(tilt, turn, right, forward, up + 1), onPhone(tilt, turn, 0, 0, 1));
        assertEquals(mount + ", lateral", right, g.lateral, 0.001);
        assertEquals(mount + ", longitudinal", forward, g.longitudinal, 0.001);
        assertEquals(mount + ", vertical", up, g.vertical, 0.001);
    }

    private static void assertRightInMount(String mount, double tilt, double turn) {
        assertGForce(mount + " at rest", tilt, turn, 0, 0, 0);
        assertGForce(mount + " braking", tilt, turn, 0, -0.9, 0);
        assertGForce(mount + " accelerating", tilt, turn, 0, 0.4, 0);
        assertGForce(mount + " in a right turn", tilt, turn, 1.1, 0, 0);
        assertGForce(mount + " in all at once", tilt, turn, -0.7, -0.5, 0.2);
    }

    @Test
    public void thePhoneMayStandLieOrLean() {
        for (int tilt = -20; tilt <= 90; tilt += 5) {
            assertRightInMount("tilted back " + tilt, tilt, 0);
        }
    }

    @Test
    public void thePhoneMayBeTurnedInItsMount() {
        assertRightInMount("a little askew", 20, 10);
        assertRightInMount("on its left side", 20, 90);
        assertRightInMount("on its right side", 20, -90);
    }

    @Test
    public void withoutGravityThereIsNoReading() {
        assertNull(GForce.of(onPhone(0, 0, 0, 0, 1), null));
        assertNull(GForce.of(onPhone(0, 0, 0, 0, 1), new float[3]));
    }

    @Test
    public void anUprightPhoneAtRestRecordsNoBraking() {
        TelemetryRecorder recorder = new TelemetryRecorder(
                new LapTimingManager(), () -> null, Gearing.UNKNOWN, new FakeFeed(), new FakeFeed());
        float[] atRest = onPhone(0, 0, 0, 0, 1);
        recorder.onMotion(Sensor.TYPE_ACCELEROMETER, atRest);
        assertNull("before the gravity sensor reports", recorder.getGForce());

        recorder.onMotion(Sensor.TYPE_GRAVITY, atRest);
        recorder.onMotion(Sensor.TYPE_ACCELEROMETER, atRest);
        assertEquals(0, recorder.getGForce().longitudinal, 0.001);
        assertEquals(0, recorder.getGForce().vertical, 0.001);
    }

    @Test
    public void aLapCountsOnlyRealGForceReadings() {
        LapTime lap = new LapTime(1, 7, 1);
        LapTime.TelemetryPoint point = new LapTime.TelemetryPoint(1, 0, 0);
        lap.addTelemetryPoint(point);
        assertNull(lap.getMaxGForce());
        assertNull(lap.getMaxBraking());

        point = new LapTime.TelemetryPoint(2, 0, 0);
        point.gForceLateral = 0.3f;
        point.gForceLongitudinal = 0.5f;
        lap.addTelemetryPoint(point);
        assertEquals(0.5, lap.getMaxGForce(), 0.001);
        assertEquals("never braked", 0, lap.getMaxBraking(), 0);

        point = new LapTime.TelemetryPoint(3, 0, 0);
        point.gForceLateral = -0.2f;
        point.gForceLongitudinal = -0.9f;
        lap.addTelemetryPoint(point);
        assertEquals(0.9, lap.getMaxGForce(), 0.001);
        assertEquals(0.9, lap.getMaxBraking(), 0.001);
    }
}
