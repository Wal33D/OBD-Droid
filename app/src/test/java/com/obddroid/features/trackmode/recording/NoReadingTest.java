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
import com.obddroid.features.trackmode.ui.ReadingText;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** What a lap records while the vehicle gives no value. Invented track, drive and values. */
public class NoReadingTest {

    /** android.jar's Location is a stub in unit tests: this one has a position and a speed. */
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

    private final ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(1000));
    private final LapTimingManager manager = new LapTimingManager();
    private final TelemetryRecorder recorder =
            new TelemetryRecorder(manager, () -> store, Gearing.UNKNOWN,
                    new FakeFeed(), new FakeFeed());
    private final TrackSession session =
            new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);

    @Before
    public void startALap() {
        Track track = new Track("Invented Ring", "Nowhere");
        track.setFinishLine(new Track.TrackPoint(-1, 0));
        track.setFinishLineEnd(new Track.TrackPoint(1, 0));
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

    private void vehicleGives(int pid, double number) {
        store.put(DecodedValue.computed(0x01, pid, "value", "PID " + pid, "", 0, number, null));
    }

    private void vehicleGivesEverything() {
        vehicleGives(0x0C, 5200);
        vehicleGives(0x11, 80);
        vehicleGives(0x04, 70);
        vehicleGives(0x05, 92);
        vehicleGives(0x0F, 31);
    }

    private LapTime.TelemetryPoint lastPoint() {
        List<LapTime.TelemetryPoint> points = manager.getCurrentLap().getTelemetryPoints();
        return points.get(points.size() - 1);
    }

    private static void assertNoObdData(LapTime.TelemetryPoint point) {
        assertNull("engine speed", point.rpm);
        assertNull("throttle", point.throttlePosition);
        assertNull("load", point.engineLoad);
        assertNull("coolant", point.coolantTemp);
        assertNull("intake air", point.intakeTemp);
        assertNull("oil, which is never read", point.oilTemp);
        assertNull("gear", point.gear);
    }

    @Test
    public void pointsAfterTheAdapterDropsHoldNoneOfTheLastValues() {
        vehicleGivesEverything();
        recorder.sample();
        assertEquals(5200, lastPoint().rpm, 0);
        assertEquals(80, lastPoint().throttlePosition, 0);
        assertEquals(92, lastPoint().coolantTemp, 0);

        store.clearVehicleValues();
        recorder.sample();

        assertNoObdData(lastPoint());
        assertNull(recorder.getCurrentRpm());
        assertEquals("GPS goes on", 72, lastPoint().speed, 0.01);
        assertEquals(5200, manager.getCurrentLap().getMaxRpm(), 0);
        assertEquals(80, manager.getCurrentLap().getMaxThrottle(), 0);
    }

    /** obd-427w: the store keeps the last reading of a PID that stopped answering. */
    @Test
    public void aPidThatStopsAnsweringIsNotRecordedUntilItAnswersAgain() {
        vehicleGivesEverything();
        recorder.sample();
        store.markUnavailable(0x01, 0x0C);
        store.markUnavailable(0x01, 0x05);
        recorder.sample();

        assertNull(lastPoint().rpm);
        assertNull(lastPoint().coolantTemp);
        assertEquals("--", ReadingText.of(recorder.getCurrentRpm(), 0));
        assertEquals("the others go on", 80, lastPoint().throttlePosition, 0);

        vehicleGives(0x0C, 4800);
        recorder.sample();
        assertEquals(4800, lastPoint().rpm, 0);
        assertNull(lastPoint().coolantTemp);
    }

    @Test
    public void oneValueThatGoesDoesNotTakeTheOthersWithIt() {
        vehicleGives(0x05, 92);
        recorder.sample();

        assertNull(lastPoint().rpm);
        assertEquals(92, lastPoint().coolantTemp, 0);
    }

    @Test
    public void beforeTheFirstReadingALapHoldsNoZeros() {
        recorder.sample();

        assertNoObdData(lastPoint());
        assertNull(manager.getCurrentLap().getMaxRpm());
        assertNull(manager.getCurrentLap().getMaxThrottle());
    }

    @Test
    public void aRealZeroIsAReading() {
        vehicleGives(0x0C, 0);
        vehicleGives(0x11, 0);
        recorder.sample();

        assertEquals(0, lastPoint().rpm, 0);
        assertEquals(0, manager.getCurrentLap().getMaxThrottle(), 0);
        assertEquals("0", ReadingText.of(recorder.getCurrentRpm(), 0));
    }

    @Test
    public void theSessionHasAHighestEngineSpeedOnlyIfOneWasRead() {
        LapTime silent = session.startNewLap();
        session.completeLap();
        session.endSession();
        assertNull(silent.getMaxRpm());
        assertNull(session.getMaxRpm());

        LapTime.TelemetryPoint point = new LapTime.TelemetryPoint(1, 0, 0);
        point.rpm = 4100f;
        session.startNewLap().addTelemetryPoint(point);
        session.completeLap();
        session.endSession();
        assertEquals(4100, session.getMaxRpm(), 0);
    }

    /** As the lap table stores its points. */
    @Test
    public void noReadingSurvivesTheStoredJson() {
        recorder.sample();
        String json = new Gson().toJson(lastPoint());
        assertFalse(json, json.contains("rpm"));
        assertNoObdData(new Gson().fromJson(json, LapTime.TelemetryPoint.class));

        vehicleGivesEverything();
        recorder.sample();
        LapTime.TelemetryPoint stored = new Gson().fromJson(
                new Gson().toJson(lastPoint()), LapTime.TelemetryPoint.class);
        assertNotNull(stored.rpm);
        assertEquals(5200, stored.rpm, 0);
    }

    @Test
    public void theScreenShowsDashesForNoReading() {
        assertEquals("--", ReadingText.of(recorder.getCurrentRpm(), 0));
        assertEquals("72", ReadingText.of(recorder.getCurrentSpeed(), 0));
    }
}
