package com.obddroid.features.trackmode.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.trackmode.detection.LapTimingManager;
import org.junit.After;
import org.junit.Test;

public class TelemetryRecorderTest {

    private final FakeFeed gps = new FakeFeed();
    private final FakeFeed motion = new FakeFeed();
    private final TelemetryRecorder recorder =
            new TelemetryRecorder(new LapTimingManager(), () -> null, Gearing.UNKNOWN, gps, motion);

    @After
    public void stop() {
        recorder.stopRecording();
    }

    @Test
    public void gpsStartsOnceThePermissionIsGivenThoughTheRecorderAlreadyRuns() {
        gps.refused = true;
        assertFalse(recorder.startRecording());
        assertTrue(recorder.isRecording());

        gps.refused = false;
        assertTrue(recorder.startRecording());

        assertEquals(1, gps.starts);
        assertEquals("the motion sensors were on already", 1, motion.starts);
    }

    @Test
    public void startingARunningRecorderAsksForGpsOnlyOnce() {
        assertTrue(recorder.startRecording());
        assertTrue(recorder.startRecording());

        assertEquals(1, gps.starts);
        assertEquals(1, motion.starts);
    }

    @Test
    public void aStoppedRecorderStartsGpsAgain() {
        recorder.startRecording();
        recorder.stopRecording();
        assertFalse(gps.isOn());
        assertFalse(motion.isOn());

        assertTrue(recorder.startRecording());
        assertEquals(2, gps.starts);
    }

    @Test
    public void stoppingARecorderWhoseGpsNeverStartedLeavesGpsAlone() {
        gps.refused = true;
        recorder.startRecording();
        recorder.stopRecording();

        assertEquals(0, gps.stops);
        assertFalse(motion.isOn());
    }
}
