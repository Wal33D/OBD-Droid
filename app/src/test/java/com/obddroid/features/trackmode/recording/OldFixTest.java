package com.obddroid.features.trackmode.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.location.Location;
import com.google.gson.Gson;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.Track;
import com.obddroid.features.trackmode.data.TrackSession;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** What a lap records once the GPS fixes stop (obd-nhah). Invented track, drive, values and clock. */
public class OldFixTest {

    private static final long SECOND = 1_000_000_000L;

    /** android.jar's Location is a stub in unit tests: this one has a position and 72 km/h. */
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

        @Override
        public float getSpeed() {
            return 20; // m/s
        }
    }

    private long nowNanos = 1000 * SECOND;
    private final ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(1000));
    private final LapTimingManager manager = new LapTimingManager();
    private final TelemetryRecorder recorder = new TelemetryRecorder(manager, () -> store,
            Gearing.UNKNOWN, new FakeFeed(), new FakeFeed(), () -> nowNanos);
    private final Track track = new Track("Invented Ring", "Nowhere");

    @Before
    public void startALap() {
        track.setFinishLine(new Track.TrackPoint(-1, 0));
        track.setFinishLineEnd(new Track.TrackPoint(1, 0));
        startSessionAndLap();
        vehicleGivesSpeed(3);
    }

    @After
    public void stop() {
        recorder.stopRecording();
        manager.stopSession();
    }

    private void startSessionAndLap() {
        TrackSession session = new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);
        session.startSession();
        manager.startSession(track, session);
        recorder.onLocationChanged(new Fix(-0.5));
        recorder.onLocationChanged(new Fix(0.5));
        assertTrue(manager.isLapInProgress());
    }

    private void vehicleGivesSpeed(double kmh) {
        store.put(DecodedValue.computed(0x01, 0x0D, "value", "PID 13", "", 0, kmh, null));
    }

    private LapTime.TelemetryPoint record() {
        recorder.sample();
        List<LapTime.TelemetryPoint> points = manager.getCurrentLap().getTelemetryPoints();
        return points.get(points.size() - 1);
    }

    private void assertFromGps(LapTime.TelemetryPoint point, double longitude) {
        assertEquals(longitude, point.longitude, 0);
        assertNotNull(point.latitude);
        assertEquals(72, point.speed, 0.01);
        assertNotNull(recorder.getCurrentLocation());
    }

    private void assertFromTheVehicle(LapTime.TelemetryPoint point) {
        assertNull("latitude", point.latitude);
        assertNull("longitude", point.longitude);
        assertNull("altitude", point.altitude);
        assertNull("bearing", point.bearing);
        assertNull("accuracy", point.accuracy);
        assertEquals("the vehicle's speed", 3, point.speed, 0.01);
        assertEquals(3, recorder.getCurrentSpeed(), 0.01);
        assertNull(recorder.getCurrentLocation());
    }

    @Test
    public void tenSecondsAfterTheLastFixTheVehicleSpeedTakesOver() {
        nowNanos += 10 * SECOND - 1;
        assertFromGps(record(), 0.5);

        nowNanos += 1;
        assertFromTheVehicle(record());

        recorder.onLocationChanged(new Fix(0.75));
        assertFromGps(record(), 0.75);
    }

    @Test
    public void gpsSwitchedOffDropsTheFixAtOnce() {
        assertFromGps(record(), 0.5);

        recorder.onProviderDisabled("gps");
        assertFromTheVehicle(record());
    }

    /** As when the screen is hidden and shown again. */
    @Test
    public void aRecorderThatStartsAgainKnowsNoPositionYet() {
        recorder.startRecording();
        recorder.stopRecording();
        assertNull(recorder.getCurrentLocation());
        assertNull(recorder.getCurrentSpeed());

        assertFromTheVehicle(record());
    }

    @Test
    public void aSecondSessionDoesNotBeginWithTheLastFixOfTheFirst() {
        recorder.startRecording();
        manager.stopSession();
        recorder.stopRecording();

        TrackSession second = new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);
        second.startSession();
        manager.startSession(track, second);

        recorder.sample();
        assertNull(recorder.getCurrentLocation());
        assertEquals(3, recorder.getCurrentSpeed(), 0.01);
    }

    @Test
    public void theLapsSpeedsAreThoseThatWereRead() {
        recorder.onProviderDisabled("gps");
        record();
        vehicleGivesSpeed(5);
        record();
        store.clearVehicleValues();
        assertNull("neither GPS nor the vehicle", record().speed);

        LapTime lap = manager.getCurrentLap();
        lap.completeLap();
        assertEquals(5, lap.getMaxSpeed(), 0.01);
        assertEquals(4, lap.getAvgSpeed(), 0.01);
    }

    /** As the lap table stores its points. */
    @Test
    public void noPositionSurvivesTheStoredJson() {
        recorder.onProviderDisabled("gps");
        String json = new Gson().toJson(record());

        assertFalse(json, json.contains("latitude"));
        assertNull(new Gson().fromJson(json, LapTime.TelemetryPoint.class).longitude);
    }
}
