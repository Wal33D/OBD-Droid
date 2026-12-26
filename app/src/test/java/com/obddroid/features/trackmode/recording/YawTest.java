package com.obddroid.features.trackmode.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.hardware.Sensor;
import android.location.Location;
import com.google.gson.Gson;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.Track;
import com.obddroid.features.trackmode.data.TrackSession;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The turning of the car that a lap records. Invented track, mounts and turns. */
public class YawTest {

    /** android.jar's Location is a stub in unit tests: this one has a position. */
    private static final class Fix extends Location {
        private final double longitude;

        Fix(double longitude) {
            super("test");
            this.longitude = longitude;
        }

        @Override
        public double getLongitude() {
            return longitude;
        }
    }

    private final LapTimingManager manager = new LapTimingManager();
    private final TelemetryRecorder recorder = new TelemetryRecorder(
            manager, () -> null, Gearing.UNKNOWN, new FakeFeed(), new FakeFeed());

    @Before
    public void startALap() {
        Track track = new Track("Invented Ring", "Nowhere");
        track.setFinishLine(new Track.TrackPoint(-1, 0));
        track.setFinishLineEnd(new Track.TrackPoint(1, 0));
        TrackSession session = new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);
        session.startSession();
        manager.startSession(track, session);
        recorder.onLocationChanged(new Fix(-0.5));
        recorder.onLocationChanged(new Fix(0.5));
        assertTrue(manager.isLapInProgress());
    }

    @After
    public void stop() {
        manager.stopSession();
    }

    private LapTime.TelemetryPoint record() {
        recorder.sample();
        List<LapTime.TelemetryPoint> points = manager.getCurrentLap().getTelemetryPoints();
        return points.get(points.size() - 1);
    }

    /**
     * What the gyroscope of a phone in this mount gives, in rad/s, while the car turns to the left,
     * lifts its nose and leans to the right, each in degrees/s.
     */
    private static float[] rotation(double tilt, double turn, double left, double noseUp, double lean) {
        float[] onAxes = GForceTest.onPhone(tilt, turn, noseUp, lean, left);
        for (int i = 0; i < 3; i++) onAxes[i] = (float) Math.toRadians(onAxes[i] / 9.81);
        return onAxes;
    }

    private void assertYaw(double tilt, double turn, double left, double noseUp, double lean) {
        recorder.onMotion(Sensor.TYPE_GRAVITY, GForceTest.onPhone(tilt, turn, 0, 0, 1));
        recorder.onMotion(Sensor.TYPE_GYROSCOPE, rotation(tilt, turn, left, noseUp, lean));
        assertEquals("tilted back " + tilt + ", turned " + turn, left, record().yaw, 0.01);
    }

    @Test
    public void theYawIsTheTurnOfTheCarHoweverThePhoneIsMounted() {
        for (int tilt = -20; tilt <= 90; tilt += 10) {
            for (int turn = -90; turn <= 90; turn += 30) {
                assertYaw(tilt, turn, 25, 0, 0);
                assertYaw(tilt, turn, -40, 0, 0);
            }
        }
    }

    @Test
    public void aBumpOrALeanIsNoTurn() {
        assertYaw(0, 0, 0, 12, 8);
        assertYaw(20, 90, 0, 12, 8);
        assertYaw(90, 0, 15, 12, 8);
    }

    @Test
    public void withoutGravityOrGyroscopeThereIsNoYaw() {
        assertNull("no sensor has reported", record().yaw);

        recorder.onMotion(Sensor.TYPE_GYROSCOPE, rotation(0, 0, 25, 0, 0));
        assertNull("which way is up is not known", record().yaw);

        recorder.onMotion(Sensor.TYPE_GRAVITY, new float[3]);
        recorder.onMotion(Sensor.TYPE_GYROSCOPE, rotation(0, 0, 25, 0, 0));
        assertNull("weightless", record().yaw);
    }

    @Test
    public void whatIsNotMeasuredIsNotStored() {
        String stored = new Gson().toJson(record());

        assertFalse(stored, stored.contains("\"yaw\""));
        assertFalse(stored, stored.contains("\"pitch\""));
        assertFalse(stored, stored.contains("\"roll\""));
    }

    @Test
    public void aLapStoredWithPitchAndRollStillLoads() {
        LapTime.TelemetryPoint point = new Gson().fromJson(
                "{\"timestamp\":5,\"yaw\":1.5,\"pitch\":0.0,\"roll\":0.0}",
                LapTime.TelemetryPoint.class);

        assertEquals(5, point.timestamp);
        assertEquals(1.5, point.yaw, 0);
    }
}
